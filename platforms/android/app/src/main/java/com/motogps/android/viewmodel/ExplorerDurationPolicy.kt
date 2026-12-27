package com.motogps.android.viewmodel

/** Duration is an explicit user budget. Do not lose a feasible alternative
 * to ranking or diversity, and never mark an over-budget route feasible. */
internal object ExplorerDurationPolicy {
    fun <T> within(items: List<T>, maxMinutes: Int?, seconds: (T) -> Long): List<T> =
        if (maxMinutes == null) items else items.filter { seconds(it) <= maxMinutes * 60L }

    fun <T> takeKeepingFeasible(items: List<T>, limit: Int, maxMinutes: Int?,
                                seconds: (T) -> Long): List<T> {
        require(limit > 0)
        val top = items.take(limit)
        if (maxMinutes == null || within(top, maxMinutes, seconds).isNotEmpty()) return top
        val feasible = within(items, maxMinutes, seconds).firstOrNull() ?: return top
        return top.take(limit - 1) + feasible
    }
}

/** Replanning the same preview keeps its cap, including during pending/error
 * states with no options. New searches and opened tours reset the cap. */
internal class PreviewDurationBudget {
    private var cap: Int? = null
    fun begin(maxMinutes: Int?) { cap = maxMinutes }
    fun clear() { cap = null }
    fun forReplan(sameDestination: Boolean): Int? = cap.takeIf { sameDestination }
}
