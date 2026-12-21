package com.ks.expense.core

/**
 * Layer 2 of the zero-duplicate guard (D73): which of [incoming] are here already.
 *
 * A record that is known by identity (its id or `sync_id`) is a duplicate, whatever was edited since.
 * The rest are compared by fingerprint, counting occurrences: two identical expenses in a file against
 * one in the app give one new one, and against none give two.
 */
object Dedup {
    data class Result<T>(val new: List<T>, val duplicates: List<T>)

    /**
     * [existing] maps each stored record's key to its fingerprint. [sameAs] gives the key of the stored
     * record an incoming one is by identity, or null.
     */
    fun <T, K> split(
        incoming: List<T>,
        existing: Map<K, String>,
        sameAs: (T) -> K?,
        fingerprint: (T) -> String,
    ): Result<T> {
        val free = existing.toMutableMap()
        val known = BooleanArray(incoming.size)
        // Identity first, so that a fingerprint match never takes the record another row is known to be.
        incoming.forEachIndexed { i, item ->
            val key = sameAs(item)
            if (key != null && key in existing) {
                known[i] = true
                free.remove(key)
            }
        }
        val counts = free.values.groupingBy { it }.eachCount().toMutableMap()
        val new = mutableListOf<T>()
        val duplicates = mutableListOf<T>()
        incoming.forEachIndexed { i, item ->
            val print = fingerprint(item)
            val left = counts[print] ?: 0
            when {
                known[i] -> duplicates += item
                left > 0 -> {
                    counts[print] = left - 1
                    duplicates += item
                }
                else -> new += item
            }
        }
        return Result(new, duplicates)
    }

    /** A note as it is compared: trimmed, runs of spaces as one, without case. */
    fun note(text: String?): String = text.orEmpty().trim().replace(Regex("\\s+"), " ").lowercase()
}
