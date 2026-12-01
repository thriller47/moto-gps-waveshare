package com.motogps.android.ai

/**
 * Deterministic interpretation of unqualified, affirmative fuel requests.
 * Match the entire normalized utterance, never a keyword inside a route.
 * No fuzzy spelling, place names, negation, conditions or multiple requests.
 */
internal object NluSimpleService {
    private val fuel = Regex(
        "(?:per favore )?(?:" +
            "(?:mi serve|mi occorre|ho bisogno di) (?:benzina|carburante|gasolio|un benzinaio|un distributore(?: di benzina| di carburante)?)" +
            "|(?:devo|vorrei|voglio) fare (?:benzina|rifornimento|il pieno)" +
            "|(?:cerca|cercami|trova|trovami|mostrami) (?:un |il )?(?:benzinaio|distributore(?: di benzina| di carburante)?|stazione di servizio)" +
            ")(?: (?:vicino|qui vicino|vicino a me|nelle vicinanze|intorno a me|nei dintorni|più vicino))?(?: per favore| grazie)?"
    )

    fun match(normalized: String): String? =
        if (fuel.matches(normalized)) "fuel" else null
}
