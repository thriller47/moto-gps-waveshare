package com.motogps.android.ai

import com.motogps.android.routing.RoutePreferences
import com.motogps.android.routing.RouteStyle

/** Deliberate, reviewable change to stored defaults, not a route command. */
data class C7ProfileChange(val style: RouteStyle? = null, val avoidHighways: Boolean? = null) {
    fun summary(): String = when {
        style != null -> "Profilo predefinito: " + C7ProfilePolicy.label(style)
        avoidHighways == true -> "Evita autostrade nei prossimi itinerari"
        else -> "Consenti autostrade nei prossimi itinerari"
    }

    fun applyTo(base: RoutePreferences): RoutePreferences {
        val selected = style ?: base.style
        val avoid = avoidHighways ?: base.avoidHighways
        val effective = when {
            avoidHighways == false && selected == RouteStyle.SECONDARY -> RouteStyle.FASTEST
            avoidHighways == true && selected == RouteStyle.SHORTEST -> RouteStyle.SECONDARY
            else -> selected
        }
        return base.copy(style=effective, avoidHighways=avoid,
            preferHighways=if(avoidHighways != null) false else base.preferHighways)
    }
}

object C7ProfilePolicy {
    fun label(style: RouteStyle): String = when(style) {
        RouteStyle.FASTEST -> "Rapido"
        RouteStyle.SHORTEST -> "Breve"
        RouteStyle.SECONDARY -> "Strade secondarie"
        RouteStyle.TOURING -> "Touring moto"
        RouteStyle.PANORAMIC -> "Panoramico"
    }

    fun parse(text: String): C7ProfileChange? {
        val s=C7Runtime.normalizedInput(text)
        val m=Regex("""^(?:imposta(?: come predefinito)?|seleziona|usa come predefinito|usa(?= (?:il )?(?:profilo|percorso) )) (?:il |le )?(?:profilo |percorso )?(touring(?: moto)?|panoramico|(?:(?:piu|più) )?rapido|(?:(?:piu|più) )?breve|strade secondarie)$""").matchEntire(s)
        if(m != null) {
            val style=when(m.groupValues[1]) {
                "touring","touring moto" -> RouteStyle.TOURING
                "panoramico" -> RouteStyle.PANORAMIC
                "strade secondarie" -> RouteStyle.SECONDARY
                "breve","piu breve","più breve" -> RouteStyle.SHORTEST
                else -> RouteStyle.FASTEST
            }
            return C7ProfileChange(style=style)
        }
        if(Regex("""^(?:da ora|da oggi|d ora in poi) (?:evita|escludi|niente) (?:le )?autostrad[ae]$""").matches(s))
            return C7ProfileChange(avoidHighways=true)
        if(Regex("""^(?:da ora|da oggi|d ora in poi) (?:consenti|usa pure) (?:le )?autostrade$""").matches(s))
            return C7ProfileChange(avoidHighways=false)
        return null
    }

    /** Unspoken preferences inherit; explicit requests apply only to this trip. */
    fun forRoute(base: RoutePreferences,intent: AiRouteIntent,explicit:Set<String>): RoutePreferences {
        var next=base
        if ("curvy_level" in explicit) {
            next=next.copy(style=RouteStyle.TOURING,curveLevel=when(intent.curvyLevel) {
                CurvyLevel.LOW -> 0; CurvyLevel.MEDIUM -> 2; CurvyLevel.HIGH -> 3
            })
        }
        if ("avoid_highways" in explicit) {
            next=C7ProfileChange(avoidHighways=intent.avoidHighways).applyTo(next)
        }
        if ("asphalt_only" in explicit && intent.asphaltOnly)
            next = next.copy(excludeUnpaved = true)
        // SHORTEST ignores penalties in the existing Valhalla contract.
        if (next.style==RouteStyle.SHORTEST && next.avoidHighways)
            next=next.copy(style=RouteStyle.SECONDARY)
        return next
    }
}
