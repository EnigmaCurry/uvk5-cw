package com.enigmacurry.uvk5_cw

/** When the callsign is due: at least every 10 minutes, and at the end. Times in milliseconds. */
data class IdClock(val lastId: Long? = null, val firstSince: Long? = null) {
    fun sent(identified: Boolean, at: Long) =
        if (identified) IdClock(lastId = at) else copy(firstSince = firstSince ?: at)

    /** Milliseconds left, or null if nothing has been sent since the callsign. */
    fun left(now: Long): Long? = firstSince?.let { (lastId ?: it).coerceAtLeast(it - LIMIT) + LIMIT - now }

    companion object { const val LIMIT = 10 * 60_000L }
}
