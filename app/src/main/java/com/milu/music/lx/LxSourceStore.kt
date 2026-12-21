package com.milu.music.lx

import android.content.Context
import android.util.Log
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

internal data class LxSourceEntry(
    val id: String,
    val name: String,
    val code: String,
    val enabled: Boolean = true,
)

internal sealed interface LxImportResult {
    data class Imported(val count: Int) : LxImportResult
    data object Invalid : LxImportResult
}

internal enum class LxHealthStatus { Unknown, Testing, Ok, Failed }

internal data class LxSourceHealth(
    val status: LxHealthStatus = LxHealthStatus.Unknown,
    val detail: String = "",
    val checkedAt: Long = 0L,
)

/** Stores imported LX Music custom source scripts in app-private storage. */
internal class LxSourceStore(context: Context) {
    private val file = File(File(context.filesDir, LX_DIRECTORY), FILE_NAME)
    private val _sources = MutableStateFlow(load())
    val sources: StateFlow<List<LxSourceEntry>> = _sources.asStateFlow()
    private val _health = MutableStateFlow<Map<String, LxSourceHealth>>(emptyMap())
    val health: StateFlow<Map<String, LxSourceHealth>> = _health.asStateFlow()

    fun setHealth(id: String, health: LxSourceHealth) {
        _health.value = _health.value + (id to health)
    }

    private fun clearHealth(id: String) {
        _health.value = _health.value - id
    }

    fun importText(fileName: String, rawText: String): LxImportResult {
        if (rawText.length > MAX_IMPORT_CHARS) return LxImportResult.Invalid
        val entries = parseEntries(fileName, rawText)
        if (entries.isEmpty()) return LxImportResult.Invalid
        val merged = _sources.value.toMutableList()
        for (entry in entries) {
            val existingIndex = merged.indexOfFirst { it.name == entry.name }
            if (existingIndex >= 0) {
                merged[existingIndex] = entry.copy(id = merged[existingIndex].id, enabled = true)
                clearHealth(merged[existingIndex].id)
            } else {
                merged.add(entry)
            }
        }
        persist(merged)
        return LxImportResult.Imported(entries.size)
    }

    fun setEnabled(id: String, enabled: Boolean) {
        persist(_sources.value.map { if (it.id == id) it.copy(enabled = enabled) else it })
    }

    fun remove(id: String) {
        clearHealth(id)
        persist(_sources.value.filterNot { it.id == id })
    }

    fun removeMany(ids: Set<String>) {
        if (ids.isEmpty()) return
        _health.value = _health.value.filterKeys { it !in ids }
        persist(_sources.value.filterNot { it.id in ids })
    }

    fun clear() {
        _health.value = emptyMap()
        persist(emptyList())
    }

    fun enabledSources(): List<LxSourceEntry> =
        _sources.value.filter { it.enabled && it.code.isNotBlank() }

    private fun persist(list: List<LxSourceEntry>) {
        _sources.value = list
        try {
            file.parentFile?.mkdirs()
            val scripts = JSONArray()
            list.forEach { entry ->
                scripts.put(
                    JSONObject()
                        .put("id", entry.id)
                        .put("name", entry.name)
                        .put("code", entry.code)
                        .put("enabled", entry.enabled),
                )
            }
            val text = JSONObject().put("version", 1).put("scripts", scripts).toString()
            val tmp = File(file.parentFile, "$FILE_NAME.tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(text, Charsets.UTF_8)
                tmp.delete()
            }
        } catch (failure: Throwable) {
            Log.e(TAG, "Could not save LX sources", failure)
        }
    }

    private fun load(): List<LxSourceEntry> {
        return try {
            if (!file.isFile) return emptyList()
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val scripts = root.optJSONArray("scripts") ?: return emptyList()
            buildList {
                for (index in 0 until scripts.length()) {
                    val item = scripts.optJSONObject(index) ?: continue
                    val code = item.optString("code")
                    if (code.isBlank()) continue
                    val name = item.optString("name").ifBlank { jsSourceName("", code) }
                    val id = item.optString("id").ifBlank { UUID.randomUUID().toString() }
                    add(LxSourceEntry(id, name, code, item.optBoolean("enabled", true)))
                }
            }
        } catch (failure: Throwable) {
            Log.e(TAG, "Could not read LX sources", failure)
            emptyList()
        }
    }

    private fun parseEntries(fileName: String, rawText: String): List<LxSourceEntry> {
        val text = rawText.removePrefix("﻿").trim()
        if (text.isEmpty()) return emptyList()
        if (text.startsWith("{") || text.startsWith("[")) {
            val parsed = runCatching { parseJsonEntries(text) }.getOrNull()
            if (!parsed.isNullOrEmpty()) return parsed
        }
        return listOf(LxSourceEntry(UUID.randomUUID().toString(), jsSourceName(fileName, text), text))
    }

    private fun parseJsonEntries(text: String): List<LxSourceEntry> {
        val out = ArrayList<LxSourceEntry>()
        if (text.startsWith("[")) {
            collectArray(JSONArray(text), out)
            return out
        }
        val root = JSONObject(text)
        val scripts = root.optJSONArray("scripts")
            ?: root.optJSONArray("sources")
            ?: root.optJSONArray("data")
        if (scripts != null) {
            collectArray(scripts, out)
        } else {
            collectObject(root, out)
        }
        return out
    }

    private fun collectArray(array: JSONArray, out: MutableList<LxSourceEntry>) {
        for (index in 0 until array.length()) {
            array.optJSONObject(index)?.let { collectObject(it, out) }
        }
    }

    private fun collectObject(item: JSONObject, out: MutableList<LxSourceEntry>) {
        val code = item.optString("code")
            .ifBlank { item.optString("script") }
            .ifBlank { item.optString("content") }
        if (code.isBlank()) return
        val name = item.optString("name").ifBlank { jsSourceName("", code) }
        out.add(LxSourceEntry(UUID.randomUUID().toString(), name, code))
    }

    private fun jsSourceName(fileName: String, code: String): String {
        val header = code.take(2000)
        val fromHeader = NAME_REGEX.find(header)?.groupValues?.getOrNull(1)
            ?.trim()
            ?.trimEnd('*', '/')
            ?.trim()
        if (!fromHeader.isNullOrBlank()) return fromHeader.take(80)
        val base = fileName.substringAfterLast('/')
            .substringAfterLast('\\')
            .substringBeforeLast('.')
            .trim()
        return base.ifBlank { "LX 音源" }.take(80)
    }

    private companion object {
        const val TAG = "MeloxLx"
        const val LX_DIRECTORY = "lx_sources"
        const val FILE_NAME = "sources.json"
        const val MAX_IMPORT_CHARS = 8 * 1024 * 1024
        val NAME_REGEX = Regex("""@name\s+([^\r\n*]+)""")
    }
}
