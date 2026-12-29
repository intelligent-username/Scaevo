package com.scaevo.blocking

internal enum class Tint(val label: String, val rgb: Int, val strength: Int) {
    White("White", 0xFFFFFF, 24),
    Gray("Gray", 0x808080, 58),
    Red("Red", 0xDA3838, 20),
    Amber("Amber", 0xF29B20, 22),
    Blue("Blue", 0x3470CC, 18)
}

internal data class ColorFilter(val rgb: Int, val strength: Int) {
    constructor(tint: Tint, strength: Int = tint.strength) : this(tint.rgb, strength)
    init { require(strength in opacityRange && rgb in 0..0xFFFFFF) }
    val argb get() = ((strength * 255 / 100) shl 24) or rgb
    val hex get() = rgb.toString(16).uppercase().padStart(6, '0')

    companion object {
        val opacityRange = 10..100
    }
}

internal data class ColorStage(
    val minutes: Int, val filter: ColorFilter, val enabled: Boolean = true,
    val targets: Set<String>? = null // null means all budgeted apps
)

internal data class ColorRules(
    val enabled: Boolean = false,
    val always: Set<String> = emptySet(),
    val base: ColorFilter = ColorFilter(Tint.Gray),
    val first: ColorStage = ColorStage(15, ColorFilter(Tint.White)),
    val second: ColorStage = ColorStage(5, ColorFilter(Tint.Gray))
) {
    val valid get() = first.minutes in 1..1440 && second.minutes in 1..1440 &&
        (!first.enabled || !second.enabled || first.minutes > second.minutes)

    val thresholds: List<Int> get() = if (!enabled) emptyList() else
        listOf(first, second).filter { it.enabled }.map { it.minutes }

    // With shared thresholds the smallest remaining budget always has the most urgent stage.
    fun resolve(pkg: String, category: String?, remainingMs: Long?): ColorFilter? {
        if (!enabled || !valid) return null
        fun Set<String>.matches() = pkg in this || (category != null && category in this)
        if (remainingMs != null) {
            if (remainingMs <= 0) return null
            fun ColorStage.applies() = enabled && remainingMs <= minutes * 60_000L && targets?.matches() != false
            if (second.applies()) return second.filter
            if (first.applies()) return first.filter
        }
        return base.takeIf { always.matches() }
    }

    fun encode(): Set<String> = buildSet {
        fun ColorFilter.value() = "#$hex:$strength"
        fun ColorStage.value() = "$enabled:$minutes:${filter.value()}"
        add("active:$enabled")
        add("first:${first.value()}")
        add("second:${second.value()}")
        add("base:${base.value()}")
        always.forEach { add("always:$it") }
        fun scope(key: String, stage: ColorStage) {
            stage.targets?.let { ids ->
                add("$key:")
                ids.forEach { add("$key:$it") }
            }
        }
        scope("one", first)
        scope("two", second)
    }

    companion object {
        fun decode(entries: Set<String>): ColorRules {
            val defaults = ColorRules()
            val always = mutableSetOf<String>()
            var base: ColorFilter? = null
            val legacy = mutableMapOf<String, ColorFilter>()
            var first = defaults.first
            var second = defaults.second
            for (entry in entries) {
                val parts = entry.split(':', limit = if (entry.startsWith("target:")) 4 else 5)
                fun filter(index: Int): ColorFilter? {
                    val token = parts.getOrNull(index) ?: return null
                    val rgb = when {
                        token == "Soft" -> 0x909090 // Keep the old preset as a custom color.
                        token.length == 7 && token.startsWith('#') -> token.drop(1).toIntOrNull(16)
                        else -> Tint.entries.find { it.name == token }?.rgb
                    } ?: return null
                    val strength = parts.getOrNull(index + 1)?.toIntOrNull() ?: return null
                    if (strength !in 5..ColorFilter.opacityRange.last || rgb !in 0..0xFFFFFF) return null
                    return ColorFilter(rgb, strength.coerceAtLeast(ColorFilter.opacityRange.first))
                }
                when (parts.first()) {
                    "target" -> {
                        val target = parts.getOrNull(3)?.takeIf { it.isNotBlank() } ?: continue
                        legacy[target] = filter(1) ?: continue
                    }
                    "base" -> base = filter(1)
                    "always" -> entry.substringAfter(':', "").takeIf { it.isNotBlank() }?.let(always::add)
                    "first", "second" -> {
                        val minutes = parts.getOrNull(2)?.toIntOrNull() ?: continue
                        val stage = ColorStage(minutes, filter(3) ?: continue, parts[1] == "true")
                        if (parts.first() == "first") first = stage else second = stage
                    }
                }
            }
            fun scope(key: String) = if ("$key:" !in entries) null else entries.mapNotNullTo(mutableSetOf()) {
                if (it.startsWith("$key:")) it.substringAfter(':').takeIf(String::isNotBlank) else null
            }
            // Legacy preferences are unordered. Keep every selection and use the most common tint.
            val shared = base ?: legacy.toSortedMap().values.groupingBy { it }.eachCount()
                .maxByOrNull { it.value }?.key ?: defaults.base
            return ColorRules("active:true" in entries, always + legacy.keys, shared,
                first.copy(targets = scope("one")), second.copy(targets = scope("two")))
                .takeIf { it.valid } ?: defaults
        }
    }
}
