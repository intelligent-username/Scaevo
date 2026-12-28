package com.scaevo.data.settings

import com.scaevo.blocking.categorySymbols
import com.scaevo.blocking.decodeWindow
import com.scaevo.focus.parseBackupCredit
import java.io.FilterInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader

internal const val MAX_BACKUP_BYTES = 16_777_216
internal const val CREDIT_FIELD = "creditBalanceMs"
private const val MAX_DAYS = 32_768
private const val MAX_APPS = 8_192
private const val MAX_ROWS = 150_000
private const val MAX_RULES = 32_768
private const val MAX_DAY_MS = 90_000_000L
private const val MAX_HOUR_MS = 7_200_000L
private val packagePattern = Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)*")
private val ruleId = Regex("@?[A-Za-z0-9_.-]+")

internal data class BackupRow(val pkg: String, val label: String, val ms: Long, val visits: Int, val bins: LongArray?)
internal data class BackupDay(val date: Long, val apps: List<BackupRow>, val unlocks: Int?, val blocks: Int?)
internal data class BackupData(
    val days: List<BackupDay>, val rules: Map<String, String>, val appearance: Appearance, val credit: Long?
)

private class LimitedInput(source: InputStream) : FilterInputStream(source) {
    private var left = MAX_BACKUP_BYTES

    override fun read(): Int = super.read().also { if (it >= 0) consume(1) }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        super.read(buffer, offset, minOf(left + 1, length)).also { if (it > 0) consume(it) }

    private fun consume(count: Int) {
        left -= count
        require(left >= 0) { "Backup exceeds 16 MiB" }
    }
}

/** Follow the fixed v1 grammar directly. No recursive descent into arbitrary JSON values. */
private class BackupReader(private val input: Reader) {
    private var next = input.read()
    private var rows = 0

    private fun pop(): Char {
        require(next >= 0) { "Incomplete backup" }
        val char = next.toChar()
        next = input.read()
        return char
    }

    private fun space() {
        while (next == 32 || next == 9 || next == 10 || next == 13) pop()
    }

    private fun take(char: Char): Boolean {
        space()
        if (next != char.code) return false
        pop()
        return true
    }

    private fun expect(char: Char) = require(take(char)) { "Invalid backup structure" }

    private fun escaped(): Char = when (val c = pop()) {
        '"', '\\', '/' -> c
        'b' -> '\b'
        'f' -> '\u000c'
        'n' -> '\n'
        'r' -> '\r'
        't' -> '\t'
        'u' -> {
            var number = 0
            repeat(4) {
                val digit = pop()
                require(digit in "0123456789abcdefABCDEF")
                number = number * 16 + digit.digitToInt(16)
            }
            number.toChar()
        }
        else -> throw IllegalArgumentException("Invalid escape")
    }

    private fun string(limit: Int): String = buildString {
        expect('"')
        while (next != '"'.code) {
            val c = pop()
            require(c >= ' ' && length < limit)
            val decoded = if (c == '\\') escaped() else c
            require(decoded.isLowSurrogate() == (lastOrNull()?.isHighSurrogate() == true))
            append(decoded)
        }
        require(lastOrNull()?.isHighSurrogate() != true)
        pop()
    }

    private fun number(max: Long = Long.MAX_VALUE): Long {
        space()
        if (next == '0'.code) {
            pop()
            return 0
        }
        require(next in 49..57) { "Expected a non-negative integer" }
        var value = 0L
        while (next in 48..57) {
            val digit = pop() - '0'
            require(value < max / 10 || value == max / 10 && digit <= max % 10)
            value = value * 10 + digit
        }
        return value
    }

    private fun boolean(): Boolean {
        space()
        val value = next == 't'.code
        for (char in value.toString()) require(pop() == char)
        return value
    }

    private fun fields(limit: Int, read: (String) -> Unit) {
        expect('{')
        if (take('}')) return
        val keys = hashSetOf<String>()
        do {
            require(keys.size < limit)
            val key = string(300)
            require(keys.add(key)) { "Duplicate backup field" }
            expect(':')
            read(key)
        } while (take(','))
        expect('}')
    }

    private fun array(limit: Int, read: (Int) -> Unit): Int {
        expect('[')
        if (take(']')) return 0
        var size = 0
        do {
            require(size < limit) { "Too many backup entries" }
            read(size++)
        } while (take(','))
        expect(']')
        return size
    }

    private fun row(packages: MutableSet<String>, totals: LongArray): BackupRow {
        require(++rows <= MAX_ROWS)
        expect('[')
        val pkg = string(255)
        require(packagePattern.matches(pkg) && packages.add(pkg))
        expect(',')
        val label = string(4096).take(256).dropLastWhile { it.isHighSurrogate() }
        expect(',')
        val ms = number(MAX_DAY_MS)
        require(ms > 0)
        expect(',')
        val visits = number(100_000).toInt()
        val bins = if (take(',')) LongArray(24).also { values ->
            val size = array(24) { index ->
                values[index] = number(MAX_HOUR_MS)
                totals[index] += values[index]
                require(totals[index] <= MAX_HOUR_MS)
            }
            require(size == 24 && values.sum() == ms)
        } else null
        expect(']')
        return BackupRow(pkg, label, ms, visits, bins)
    }

    private fun day(today: Long, dates: MutableSet<Long>): BackupDay {
        var date: Long? = null
        var unlocks: Int? = null
        var blocks: Int? = null
        var apps: List<BackupRow>? = null
        fields(4) { key ->
            when (key) {
                "date" -> date = number().also { require(it < today && dates.add(it)) }
                "unlocks" -> unlocks = number(100_000).toInt()
                "blocks" -> blocks = number(100_000).toInt()
                "apps" -> apps = buildList<BackupRow> {
                    val packages = hashSetOf<String>()
                    val totals = LongArray(24)
                    array(MAX_APPS) { add(row(packages, totals)) }
                    require(sumOf { it.ms } <= MAX_DAY_MS)
                }
                else -> throw IllegalArgumentException("Unknown day field")
            }
        }
        return BackupDay(requireNotNull(date), requireNotNull(apps), unlocks, blocks)
    }

    private fun readBackupAppearance(): Appearance {
        var value = Appearance()
        fields(9) { key ->
            value = when (key) {
                "mode" -> value.copy(mode = AppearanceMode.valueOf(string(32)))
                "palette" -> value.copy(palette = Palette.valueOf(string(32)))
                "graph" -> value.copy(graph = MainGraph.valueOf(string(32)))
                "density" -> value.copy(density = DensityMode.valueOf(string(32)))
                "reducedMotion" -> value.copy(reducedMotion = boolean())
                "weeklyLaunch" -> value.copy(weeklyLaunch = boolean())
                "mondayStart" -> value.copy(mondayStart = boolean())
                "showAppNames" -> value.copy(showAppNames = boolean())
                "listCategories" -> value.copy(listCategories = boolean())
                else -> throw IllegalArgumentException("Unknown appearance field")
            }
            if (key == "mode") explicitMode = true
        }
        return value
    }

    private var explicitMode = false

    fun backup(today: Long): BackupData {
        var version: Long? = null
        var days: List<BackupDay>? = null
        var rules: Map<String, String>? = null
        var dark: Boolean? = null
        var appearance = Appearance()
        var credit: Long? = null
        fields(6) { key ->
            when (key) {
                "scaevo" -> version = number()
                "days" -> days = buildList {
                    val dates = hashSetOf<Long>()
                    array(MAX_DAYS) { add(day(today, dates)) }
                }
                "rules" -> rules = readRules()
                "dark" -> dark = boolean()
                "appearance" -> appearance = readBackupAppearance()
                CREDIT_FIELD -> credit = parseBackupCredit(true, number())
                else -> throw IllegalArgumentException("Unknown backup field")
            }
        }
        finish()
        require(version == 1L) { "Unsupported backup version" }
        if (!explicitMode) appearance = appearance.copy(mode = appearanceMode(null, dark))
        return BackupData(requireNotNull(days), requireNotNull(rules), appearance, credit)
    }

    private fun finish() {
        space()
        require(next == -1) { "Trailing backup data" }
    }

    private fun readRules(): Map<String, String> = buildMap {
        fields(MAX_RULES) { key -> put(key, string(if (key.startsWith("preset:")) 524_288 else 512)) }
        forEach { (key, value) -> validateRule(key, value, this) }
    }

    fun preset(target: (String) -> Unit) {
        var count = 0
        fields(3) { key ->
            count++
            when (key) {
                "name" -> require(string(80).isNotBlank())
                "minutes" -> require(number(1440) > 0)
                "targets" -> {
                    val seen = hashSetOf<String>()
                    val size = array(MAX_APPS) {
                        val id = string(300)
                        require(seen.add(id))
                        target(id)
                    }
                    require(size > 0)
                }
                else -> throw IllegalArgumentException("Unknown preset field")
            }
        }
        require(count == 3)
        finish()
    }
}

private fun validateRule(key: String, value: String, rules: Map<String, String>) {
    val id = key.substringAfter(':', "")
    fun pkg(name: String) = name.length <= 255 && packagePattern.matches(name)
    fun category(name: String) = name.startsWith('@') && "name:$name" in rules
    fun target(name: String) = require(category(name) || pkg(name))
    if (key != "delay") require(ruleId.matches(id))
    when (key.substringBefore(':')) {
        "delay" -> require(key == "delay" && value.length == 1 && value[0] in '0'..'7')
        "protect" -> require(id in setOf("category", "focus", "exclude") && value in setOf("0", "1"))
        "name" -> require(category(id) && value.isNotBlank() && value.length <= 60)
        "icon" -> require(category(id) && value in categorySymbols)
        "category" -> require(pkg(id) && category(value))
        "exclude" -> require(pkg(id) && value in setOf("0", "1"))
        "limit" -> {
            target(id)
            require(value.all { it in '0'..'9' } && value.toInt() in 0..1440)
        }
        "relax" -> { target(id); require(value == "1") }
        "window" -> {
            val window = decodeWindow(value)
            target(window.target)
            require(value.substringAfter('|').all { it in "0123456789,|" })
            require(value.count { it == ',' } + 1 == window.weekdays.size)
        }
        "preset" -> BackupReader(value.reader()).preset(::target)
        else -> throw IllegalArgumentException("Unknown rule")
    }
}

internal fun validateBackup(input: InputStream, today: Long): BackupData {
    val reader = InputStreamReader(LimitedInput(input), Charsets.UTF_8.newDecoder()).buffered()
    return BackupReader(reader).backup(today)
}
