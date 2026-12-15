package com.temoogin.temo

import android.content.Context
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** What one source answered, and why it did not. */
data class SourceOutcome(
    val id: String,
    val label: String,
    val items: List<SimilarItem>,
    val error: String?
)

/**
 * Asks every reachable source for the same query at the same time, each on its own
 * thread with its own deadline, so one slow site cannot hold the screen and one
 * failing site cannot empty it. The table decides who is asked; this only runs it.
 */
object SimilarFanout {

    private const val SOURCE_TIMEOUT_SEC = 25L
    private const val POOL = 4

    fun run(
        context: Context,
        category: SimilarCategory,
        query: String,
        limit: Int = 15,
        skip: Set<String> = emptySet(),
        named: String = ""
    ): List<SourceOutcome> {
        if (query.isBlank()) return emptyList()
        val rows = SimilarSources.forCategory(context, category)
            .filter { it.reachable && it.searchable }
            .filter { it.id !in skip }
        if (rows.isEmpty()) return emptyList()
        val pool = Executors.newFixedThreadPool(minOf(POOL, rows.size))
        return try {
            val futures = rows.map { row ->
                row to pool.submit(Callable { ask(row, query, limit) })
            }
            futures.map { (row, future) ->
                try {
                    val items = future.get(SOURCE_TIMEOUT_SEC, TimeUnit.SECONDS)
                        .filter { named.isBlank() || carries(it, named) }
                    SourceOutcome(row.id, row.label, items, null)
                } catch (t: Throwable) {
                    SourceOutcome(row.id, row.label, emptyList(), t.message ?: t.javaClass.simpleName)
                }
            }
        } finally {
            pool.shutdownNow()
        }
    }

    /**
     * Whether a row actually carries the name it was searched for. A site's search is
     * fuzzy and hands back scenes that have nothing to do with the name; those are
     * exactly what a same-performer list must not show.
     */
    private fun carries(item: SimilarItem, name: String): Boolean {
        val wanted = name.trim().lowercase()
        if (wanted.isEmpty()) return true
        return item.title.lowercase().contains(wanted) ||
            item.channel.lowercase().contains(wanted) ||
            item.extra.lowercase().contains(wanted)
    }

    private fun ask(row: SimilarSource, query: String, limit: Int): List<SimilarItem> =
        when {
            row.kind == "engine" && !row.prefix.isNullOrBlank() ->
                SimilarVideos.searchWith(row.prefix, query, limit, "temo-similar-" + row.id)
            row.kind == "http" -> SimilarHttp.handlers[row.id]?.invoke(query, limit) ?: emptyList()
            else -> emptyList()
        }
}
