package com.ks.expense.transactions

/** Longest text an amount field takes: more than the largest amount with its separators. */
const val AMOUNT_LENGTH = 30

/** At most [limit] characters, never half of one: an emoji takes two places in a text. */
fun String.limited(limit: Int): String = when {
    length <= limit -> this
    this[limit - 1].isHighSurrogate() -> substring(0, limit - 1)
    else -> substring(0, limit)
}
