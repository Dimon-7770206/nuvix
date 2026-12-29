package com.nuvix.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class SavedTextEntry(
    val id: Long,
    val text: String,
    val timestampMs: Long
)

class TextHistoryStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadEntries(): List<SavedTextEntry> {
        val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val text = obj.optString("text", "")
                    if (text.isNotEmpty()) {
                        add(
                            SavedTextEntry(
                                id = obj.optLong("id", i.toLong()),
                                text = text,
                                timestampMs = obj.optLong("timestamp", 0L)
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun addEntry(text: String): List<SavedTextEntry> {
        val trimmed = text.trimEnd()
        if (trimmed.isEmpty()) return loadEntries()

        val now = System.currentTimeMillis()
        val existing = loadEntries()
            .filterNot { it.text == trimmed } // підіймаємо дублікат нагору замість копіювання

        val updated = (listOf(SavedTextEntry(id = now, text = trimmed, timestampMs = now)) + existing)
            .take(MAX_ENTRIES)

        saveEntries(updated)
        return updated
    }

    fun deleteEntry(id: Long): List<SavedTextEntry> {
        val updated = loadEntries().filterNot { it.id == id }
        saveEntries(updated)
        return updated
    }

    fun clearAll(): List<SavedTextEntry> {
        prefs.edit().remove(KEY_HISTORY).apply()
        return emptyList()
    }

    private fun saveEntries(entries: List<SavedTextEntry>) {
        val array = JSONArray()
        entries.forEach { entry ->
            val obj = JSONObject()
                .put("id", entry.id)
                .put("text", entry.text)
                .put("timestamp", entry.timestampMs)
            array.put(obj)
        }
        prefs.edit().putString(KEY_HISTORY, array.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "nuvix_history_prefs"
        private const val KEY_HISTORY = "saved_texts"
        private const val MAX_ENTRIES = 50
    }
}
