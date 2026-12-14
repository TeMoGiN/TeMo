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
        limit: Int = 15
    ): List<SourceOutcome> {
        if (query.isBlank()) return emptyList()
        val rows = SimilarSources.forCategory(context, category)
            .filter { it.reachable && it.searchable }
        if (rows.isEmpty()) return emptyList()
        val pool = Executors.newFixedThreadPool(minOf(POOL, rows.size))
        return try {
            val futures = rows.map { row ->
                row to pool.submit(Callable { ask(row, query, limit) })
            }
            futures.map { (row, future) ->
                try {
                    val items = future.get(SOURCE_TIMEOUT_SEC, TimeUnit.SECONDS)
                    SourceOutcome(row.id, row.label, items, null)
                } catch (t: Throwable) {
                    SourceOutcome(row.id, row.label, emptyList(), t.message ?: t.javaClass.simpleName)
                }
            }
        } finally {
            pool.shutdownNow()
        }
    }

    private fun ask(row: SimilarSource, query: String, limit: Int): List<SimilarItem> =
        when {
            row.kind == "engine" && !row.prefix.isNullOrBlank() ->
                SimilarVideos.searchWith(row.prefix, query, limit, "temo-similar-" + row.id)
            row.kind == "http" && row.id == "deezer" -> SimilarHttp.deezer(query, limit)
            row.kind == "http" && row.id == "itunes" -> SimilarHttp.itunes(query, limit)
            row.kind == "http" && row.id == "imdb" -> SimilarHttp.imdb(query, limit)
            else -> emptyList()
        }
}
