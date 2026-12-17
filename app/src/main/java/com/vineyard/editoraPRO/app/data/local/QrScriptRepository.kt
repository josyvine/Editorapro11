package com.vineyard.editoraPRO.app.data.local

import android.content.Context
import com.vineyard.editoraPRO.app.data.model.SavedQrScriptEntry
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Disk-backed repository persisting generated QR script presets cleanly inside
 * internal app storage (outside SharedPreferences) with atomic writes and
 * hash-based deduplication.
 */
class QrScriptRepository(context: Context) {

    private val appContext = context.applicationContext
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val lock = Any()

    private val storageFile: File
        get() = File(File(appContext.filesDir, "qr_scripts").apply { mkdirs() }, "qr_entries_v1.json")

    fun loadAll(): List<SavedQrScriptEntry> = synchronized(lock) {
        loadInternal()
    }

    fun saveOrGetExisting(entry: SavedQrScriptEntry): List<SavedQrScriptEntry> = synchronized(lock) {
        val current = loadInternal()
        val duplicate = current.firstOrNull {
            it.payloadHash.isNotBlank() && it.payloadHash == entry.payloadHash
        }
        if (duplicate != null) {
            return@synchronized current
        }
        val updated = (listOf(entry) + current).take(MAX_STORED_QR_ENTRIES)
        writeInternal(updated)
        updated
    }

    fun deleteById(id: String): List<SavedQrScriptEntry> = synchronized(lock) {
        val current = loadInternal()
        val updated = current.filterNot { it.id == id }
        if (updated.size != current.size) {
            writeInternal(updated)
        }
        updated
    }

    private fun loadInternal(): List<SavedQrScriptEntry> {
        val file = storageFile
        if (!file.exists() || file.length() <= 0L) return emptyList()
        return runCatching {
            val raw = file.readText(Charsets.UTF_8)
            json.decodeFromString<List<SavedQrScriptEntry>>(raw)
        }.getOrDefault(emptyList())
    }

    private fun writeInternal(entries: List<SavedQrScriptEntry>) {
        val target = storageFile
        val temp = File(target.parentFile, "${target.name}.tmp")
        runCatching {
            temp.writeText(json.encodeToString(entries), Charsets.UTF_8)
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
        }.onFailure {
            runCatching { if (temp.exists()) temp.delete() }
        }
    }

    companion object {
        private const val MAX_STORED_QR_ENTRIES = 60
    }
}