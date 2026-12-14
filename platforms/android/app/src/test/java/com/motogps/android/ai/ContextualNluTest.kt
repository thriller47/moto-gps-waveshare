package com.motogps.android.ai

import com.motogps.android.viewmodel.PlaceSearchResult
import com.motogps.android.viewmodel.SmartStopKind
import com.motogps.android.viewmodel.SmartStopRequest
import com.motogps.android.viewmodel.SmartStopWhen
import org.junit.Assert.*
import org.junit.Test

class ContextualNluTest {
    private fun stop(text: String) = (ContextualNlu.parse(text) as ContextualRouteCommand.FindStop).request

    @Test fun timingAndDeviationAreSeparate() {
        assertEquals(SmartStopRequest(SmartStopKind.COFFEE, SmartStopWhen.TIME, 30, 5, 10),
            stop("Aggiungi una sosta per il caffè tra mezz'ora, senza allungare il percorso di più di cinque minuti"))
        assertEquals(SmartStopRequest(SmartStopKind.FUEL, SmartStopWhen.DISTANCE, 80, 7, 3),
            stop("Cerca un distributore tra ottanta chilometri, deviazione massima 7 minuti e 3 km"))
        assertEquals(SmartStopRequest(SmartStopKind.COFFEE, SmartStopWhen.TIME, 90, 10, 4),
            stop("Prendiamo un caffè tra un'ora e mezza, massimo 4 km"))
        assertEquals(25, stop("Fermiamoci a prendere un caffè tra venticinque minuti").value)
    }

    @Test fun userRegressionTappaMeansServiceStop() {
        for (phrase in listOf(
            "aggiungi una tappa per un caffe tra 15 minuti",
            "Aggiungi una tappa per un caffè tra quindici minuti",
            "Inserisci una tappa intermedia per un caffè fra un quarto d'ora",
            "Aggiungi una sosta per un caffè tra 15 minuti"
        )) {
            assertEquals(phrase, SmartStopRequest(SmartStopKind.COFFEE, SmartStopWhen.TIME, 15, 10, 10),
                stop(phrase))
        }
        assertEquals(ContextualRouteCommand.FindPlace("Limone Piemonte"),
            ContextualNlu.parse("Aggiungi una tappa per Limone Piemonte"))
    }

    @Test fun midpointAndSoonUseExplicitDefaults() {
        assertEquals(SmartStopRequest(SmartStopKind.VIEWPOINT, SmartStopWhen.HALF, 0, 10, 10),
            stop("Cerca un belvedere a metà percorso"))
        assertEquals(SmartStopKind.FOOD, stop("Pranziamo a metà strada").kind)
        assertEquals(SmartStopRequest(SmartStopKind.FUEL, SmartStopWhen.SOON, 0, 10, 10),
            stop("Prima facciamo benzina"))
        assertEquals(SmartStopWhen.SOON, stop("Cerca un distributore lungo il percorso").timing)
    }

    @Test fun geographicalTextIsRestoredAndNeverSelectedAutomatically() {
        assertEquals(ContextualRouteCommand.FindPlace("Limone Piemonte"),
            ContextualNlu.parse("Passiamo anche da Limone Piemonte"))
        assertEquals(ContextualRouteCommand.FindPlace("Saint-Martin-Vésubie"),
            ContextualNlu.parse("Aggiungi una tappa a Saint-Martin-Vésubie"))
        assertEquals(ContextualRouteCommand.FindPlace("Alba", true),
            ContextualNlu.parse("Cambia destinazione con Alba"))
        assertEquals(ContextualRouteCommand.Remove(ContextualRouteCommand.StopSelector.Next),
            ContextualNlu.parse("Salta la prossima tappa"))
        assertEquals(ContextualRouteCommand.Move(3, -1), ContextualNlu.parse("Sposta tappa tre su"))
    }

    @Test fun invalidNegatedOrCompoundCommandsDoNotFallThrough() {
        listOf(
            "Non fermiamoci per un caffè",
            "Aggiungi una sosta per il caffè tra 30 minuti poi benzina",
            "Aggiungi un bar tra 3,5 km",
            "Cerca benzina tra 600 km",
            "Cerca un distributore deviazione massima 0 minuti",
            "Cerca un bar massimo 5 minuti e 7 minuti",
            "Cerca un caffè tra 30 minuti senza fermarsi",
            "Togli la tappa 99",
            "Portami a Torino",
            "Passiamo da Alba poi Cuneo"
        ).forEach { input ->
            assertThrows(input, IllegalArgumentException::class.java) { ContextualNlu.parse(input) }
        }
    }

    @Test fun numberedAndNamedStopsResolveOnlyInsidePendingList() {
        val p = PlaceSearchResult("Alba", "", "", 44.69, 8.03)
        val q = PlaceSearchResult("Bra", "", "", 44.70, 7.85)
        val pending = listOf(p, q)
        assertEquals(0, ContextualNlu.resolve(ContextualRouteCommand.StopSelector.Next, pending, 2))
        assertEquals(1, ContextualNlu.resolve(ContextualRouteCommand.StopSelector.Number(4), pending, 2))
        assertEquals(1, ContextualNlu.resolve(ContextualRouteCommand.StopSelector.Name("BRA"), pending, 2))
        assertThrows(IllegalArgumentException::class.java) {
            ContextualNlu.resolve(ContextualRouteCommand.StopSelector.Number(2), pending, 2)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ContextualNlu.resolve(ContextualRouteCommand.StopSelector.Name("Alba"), listOf(p,p), 2)
        }
    }
}
