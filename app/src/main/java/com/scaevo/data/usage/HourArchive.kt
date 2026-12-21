package com.scaevo.data.usage

import android.content.Context
import android.util.AtomicFile
import com.scaevo.data.db.entity.DailyUsageStat
import dagger.hilt.android.qualifiers.ApplicationContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HourArchive @Inject constructor(@ApplicationContext context: Context) {
    private val directory = File(context.noBackupFilesDir, "hours")

    @Synchronized
    fun save(day: Long, hours: Map<String, LongArray>) {
        val json = JSONObject()
        hours.forEach { (pkg, values) -> json.put(pkg, JSONArray(values.toList())) }
        val raw = json.toString().toByteArray()
        // Keep a day independently readable. Older installations wrote plain JSON.
        val bytes = if (raw.size < 512) raw else ByteArrayOutputStream().use { buffer ->
            GZIPOutputStream(buffer).use { it.write(raw) }
            buffer.toByteArray().takeIf { it.size < raw.size } ?: raw
        }
        val file = AtomicFile(File(directory, "$day.json"))
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
    }

    @Synchronized
    fun read(day: Long, apps: List<DailyUsageStat>): Map<String, LongArray>? = runCatching {
        val bytes = AtomicFile(File(directory, "$day.json")).readFully()
        val text = if (bytes.firstOrNull() == 0x1f.toByte())
            GZIPInputStream(bytes.inputStream()).bufferedReader().use { it.readText() }
        else bytes.decodeToString()
        val json = JSONObject(text)
        apps.associate { app ->
            val values = json.getJSONArray(app.packageName)
            val bins = LongArray(24) { values.getLong(it) }
            require(values.length() == 24 && bins.all { it >= 0 } && bins.sum() == app.totalForegroundMs)
            app.packageName to bins
        }
    }.getOrNull()
}
