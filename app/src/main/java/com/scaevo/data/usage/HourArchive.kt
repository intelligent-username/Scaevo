package com.scaevo.data.usage

import android.content.Context
import android.util.AtomicFile
import com.scaevo.data.db.entity.DailyUsageStat
import dagger.hilt.android.qualifiers.ApplicationContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HourArchive @Inject constructor(@ApplicationContext context: Context) {
    private val directory = File(context.noBackupFilesDir, "hours")

    @Synchronized
    fun save(day: Long, hours: Map<String, LongArray>) {
        val json = JSONObject()
        hours.forEach { (pkg, values) -> json.put(pkg, JSONArray(values.toList())) }
        val file = AtomicFile(File(directory, "$day.json"))
        val stream = file.startWrite()
        try {
            stream.write(json.toString().toByteArray())
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
    }

    @Synchronized
    fun read(day: Long, apps: List<DailyUsageStat>): Map<String, LongArray>? = runCatching {
        val json = JSONObject(AtomicFile(File(directory, "$day.json")).readFully().decodeToString())
        apps.associate { app ->
            val values = json.getJSONArray(app.packageName)
            val bins = LongArray(24) { values.getLong(it) }
            require(bins.sum() == app.totalForegroundMs)
            app.packageName to bins
        }
    }.getOrNull()
}
