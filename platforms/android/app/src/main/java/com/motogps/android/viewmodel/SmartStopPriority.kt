package com.motogps.android.viewmodel

/** Geometric shortlist preference, never a substitute for the real road budget gate. */
internal object SmartStopPriority {
    fun tier(crossMetres: Double): Int = if (crossMetres <= 150.0) 0 else 1

    /** Preserve score order inside each tier; reserve a bounded fallback when possible. */
    fun <T> shortlist(ranked: List<T>, limit: Int, cross: (T) -> Double): List<T> {
        require(limit >= 0)
        val (near,far)=ranked.partition { tier(cross(it))==0 }
        val reserve=minOf(2,far.size,limit)
        val nearCount=minOf(near.size,limit-reserve)
        return near.take(nearCount)+far.take(limit-nearCount)
    }
}
