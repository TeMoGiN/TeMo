package com.temoogin.temo

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class HistoryItem(
    val title: String,
    val path: String,
    val sizeBytes: Long,
    val dateMs: Long
)

/** Tiny history store (SharedPreferences + JSON). No database, no tracking. */
object HistoryStore {
    private const val PREFS = "temo_history"
    private const val KEY_ITEMS = "items"
    private const val MAX_ITEMS = 50

    fun load(context: Context): List<HistoryItem> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ITEMS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                HistoryItem(
                    title = o.optString("title"),
                    path = o.optString("path"),
                    sizeBytes = o.optLong("size"),
                    dateMs = o.optLong("date")
                )
            }.filter { it.path.isNotBlank() }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun add(context: Context, item: HistoryItem) {
        val items = (listOf(item) + load(context)).distinctBy { it.path }.take(MAX_ITEMS)
        save(context, items)
    }

    fun remove(context: Context, path: String) {
        save(context, load(context).filter { it.path != path })
    }

    fun clear(context: Context) {
        save(context, emptyList())
    }

    private fun save(context: Context, items: List<HistoryItem>) {
        val arr = JSONArray()
        for (item in items) {
            arr.put(
                JSONObject().apply {
                    put("title", item.title)
                    put("path", item.path)
                    put("size", item.sizeBytes)
                    put("date", item.dateMs)
                }
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_ITEMS, arr.toString()).apply()
    }
}
