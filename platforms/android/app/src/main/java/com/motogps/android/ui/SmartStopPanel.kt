package com.motogps.android.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.motogps.android.viewmodel.*
import java.util.Locale
import kotlin.math.abs

/** SI2 pilot inside the active itinerary draft. No immediate navigation
 * mutation, no online POI queries, no automatic stop acceptance. */
@Composable
internal fun SmartStopPanel(
    state: SmartStopUiState,
    enabled: Boolean,
    onSearch: (SmartStopRequest) -> Unit,
    onSelect: (SmartStopCandidate) -> Unit,
    onCancel: () -> Unit,
    onShowMap: () -> Unit = {},
    planning: Boolean = false,
    lockedRequest: SmartStopRequest? = null
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val memory = remember(context) { StopMemory(context) }
    var kind by rememberSaveable { mutableStateOf(SmartStopKind.COFFEE) }
    var timing by rememberSaveable { mutableStateOf(SmartStopWhen.TIME) }
    var target by rememberSaveable { mutableStateOf("45") }
    var extraMin by rememberSaveable { mutableStateOf(memory.read(kind).minutes.toString()) }
    var extraKm by rememberSaveable { mutableStateOf(memory.read(kind).km.toString()) }
    // A contextual text/voice request opens the same form with its actual parameters.
    var source by remember { mutableStateOf<SmartStopRequest?>(null) }
    LaunchedEffect(state.request,lockedRequest) {
        (lockedRequest ?: state.request)?.let { request ->
            source = request
            kind = request.kind
            timing = request.timing
            target = if (request.value > 0) request.value.toString()
                else if (request.timing == SmartStopWhen.DISTANCE) "50" else "45"
            extraMin = request.maxExtraMinutes.toString()
            extraKm = request.maxExtraKm.toString()
        }
    }
    val editable = enabled && !state.loading
    val fieldsEditable = editable && lockedRequest == null
    val focus = LocalFocusManager.current
    val validTarget = when(timing) {
        SmartStopWhen.TIME -> target.toIntOrNull()?.let { it in 1..600 } == true
        SmartStopWhen.DISTANCE -> target.toIntOrNull()?.let { it in 1..500 } == true
        else -> true
    }
    val current = lockedRequest ?: source?.takeIf { it.kind == kind }
    val radius = current?.radiusKm ?: StopLimits.defaults(kind).radius
    val valid = (timing != SmartStopWhen.LOCATION || lockedRequest?.anchor != null) && validTarget && extraMin.toIntOrNull()?.let { it in 1..60 } == true &&
        extraKm.toIntOrNull()?.let { it in 1..50 } == true
    Surface(color = MotoChatColors.SurfaceRaised, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Soste intelligenti offline", style = MaterialTheme.typography.titleMedium)
            Text(if (planning) "Valhalla confronta percorsi dalla partenza prevista, conservando l'ordine delle tappe. La sosta verrà verificata anche all'avvio."
                else "Cerca da fermo. Valhalla confronta percorsi completi dalla posizione attuale, conservando l'ordine delle altre tappe.",
                style = MaterialTheme.typography.bodySmall, color = MotoChatColors.TextMuted)
            SmartStopChoice(kind.label, SmartStopKind.entries.map { it.label }, fieldsEditable) {
                source = null
                kind = SmartStopKind.entries[it]
                extraMin = memory.read(kind).minutes.toString()
                extraKm = memory.read(kind).km.toString()
                onCancel()
            }
            if (kind.tourist.isNotEmpty()) {
                Text("Le soste stradali sono indicative. Controlla la mappa prima di confermare. Parcheggio e accesso pedonale non verificati.",
                    style = MaterialTheme.typography.bodySmall)
            } else if (kind == SmartStopKind.HOTEL) {
                Text("Alloggi nell’indice offline. Verifica apertura e disponibilità prima di partire.",
                    style = MaterialTheme.typography.bodySmall)
            }
            val manualTimings = SmartStopWhen.entries.filterNot { it == SmartStopWhen.LOCATION }
            val timingLabel = lockedRequest?.anchor?.let { "Raggi 1, 3 e 5 km dal centro di ${it.name}" } ?: timing.label
            SmartStopChoice(timingLabel, manualTimings.map { it.label }, fieldsEditable) {
                timing = manualTimings[it]
                target = if (timing == SmartStopWhen.DISTANCE) "50" else "45"
                onCancel()
            }
            if (timing == SmartStopWhen.TIME || timing == SmartStopWhen.DISTANCE) {
                OutlinedTextField(value = target, onValueChange = { target = it.filter(Char::isDigit).take(3); onCancel() },
                    label = { Text(if(timing==SmartStopWhen.TIME) "Minuti di guida" else "Km di guida") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true, enabled = fieldsEditable, modifier = Modifier.fillMaxWidth())
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = extraMin,
                    onValueChange = { extraMin = it.filter(Char::isDigit).take(2); onCancel() },
                    label = { Text("Extra max min") }, singleLine = true, enabled = editable && current?.fixedMinutes != true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f))
                OutlinedTextField(value = extraKm,
                    onValueChange = { extraKm = it.filter(Char::isDigit).take(2); onCancel() },
                    label = { Text("Extra max km") }, singleLine = true, enabled = editable && current?.fixedKm != true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f))
            }
            if (timing != SmartStopWhen.LOCATION) Text("Ricerca fino a $radius km dal percorso")
            if (current?.fixedMinutes != true && current?.fixedKm != true) {
                var saved by remember(kind,extraKm,extraMin) { mutableStateOf(false) }
                TextButton(enabled = editable && valid && !saved, onClick = {
                    memory.save(kind,extraKm.toInt(),extraMin.toInt())
                    saved = true
                }) { Text(if (saved) "Limiti salvati" else "Memorizza limiti per " + kind.label) }
            }
            if (state.loading) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("Verifica dei candidati con Valhalla offline…", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = onCancel, enabled = enabled,
                    modifier = Modifier.fillMaxWidth()) { Text("Annulla ricerca") }
            } else {
                Button(onClick = {
                    focus.clearFocus(force = true)
                    val base = lockedRequest ?: SmartStopRequest(kind,timing,
                        if (timing == SmartStopWhen.TIME || timing == SmartStopWhen.DISTANCE) target.toInt() else 0,
                        fixedMinutes=current?.fixedMinutes == true, fixedKm=current?.fixedKm == true)
                    onSearch(base.copy(maxExtraMinutes=extraMin.toInt(),maxExtraKm=extraKm.toInt(),radiusKm=radius))
                }, enabled = editable && valid, modifier = Modifier.fillMaxWidth()) {
                    Text("Cerca soste")
                }
            }
            state.error?.let { Text(it,color = MaterialTheme.colorScheme.error,style = MaterialTheme.typography.bodySmall) }
            state.result?.let { result ->
                current?.let { active ->
                    val next = active.wider()
                    if (active != next && extraKm == active.maxExtraKm.toString() && extraMin == active.maxExtraMinutes.toString()) {
                        OutlinedButton(onClick = { onSearch(next) }, enabled = editable,
                            modifier = Modifier.fillMaxWidth()) {
                            Text("Amplia ricerca · max +${next.maxExtraKm} km · +${next.maxExtraMinutes} min" +
                                if (next.anchor == null) " · raggio ${next.radiusKm} km" else "")
                        }
                    }
                }
                result.radiusKm?.let { radius ->
                    Text("Deviazione rispetto al passaggio in centro · ricerca entro $radius km",
                        style = MaterialTheme.typography.bodySmall)
                }
                Text("Riferimento offline: " + String.format(Locale.ITALY,"%.1f km",result.baselineDistanceM/1000.0) +
                    " · " + (result.baselineSeconds/60) + " min",
                    style = MaterialTheme.typography.bodySmall)
                Text("${result.tested} tentativi Valhalla · ${result.candidates.size} compatibili",
                    style = MaterialTheme.typography.labelMedium)
                if (result.candidates.isEmpty()) Text("Nessuna sosta trovata entro i limiti nel campione esaminato.",
                    style = MaterialTheme.typography.bodySmall)
                if (planning && lockedRequest?.anchor != null) result.centreOnly?.let { fallback ->
                    OutlinedButton(onClick = { onSelect(fallback) }, enabled = editable,
                        modifier = Modifier.fillMaxWidth()) {
                        Text("Conferma solo la tappa a ${fallback.place.name} senza servizio")
                    }
                }
                if (result.candidates.isNotEmpty()) {
                    OutlinedButton(onClick = onShowMap, enabled = editable,
                        modifier = Modifier.fillMaxWidth()) { Text("Mostra soste sulla mappa") }
                }
                result.candidates.forEachIndexed { index, candidate ->
                    HorizontalDivider()
                    Text("${index + 1}. ${candidate.place.name}", style = MaterialTheme.typography.titleSmall)
                    Text("Fra " + String.format(Locale.ITALY,"%.1f km",candidate.arrivalDistanceM/1000.0) +
                        " · circa " + ((candidate.arrivalSeconds+30)/60) + " min di guida",
                        style = MaterialTheme.typography.bodySmall)
                    val seconds = candidate.extraSeconds
                    val minutes = abs(seconds) / 60
                    val remainder = abs(seconds) % 60
                    val signedTime = (if(seconds<0) "-" else "+") + minutes + " min " + remainder + " s"
                    Text("Differenza totale: " + signedTime + " · " +
                        String.format(Locale.ITALY,"%+.1f km",candidate.extraDistanceM/1000.0),
                        style = MaterialTheme.typography.bodySmall)
                    Button(onClick = { onSelect(candidate) }, enabled = editable,
                        modifier = Modifier.fillMaxWidth()) { Text(if (planning) "Aggiungi al percorso" else "Aggiungi alla bozza") }
                }
                Text(if (planning) "Il percorso viene verificato prima dell'inserimento e di nuovo all'avvio. Orari e accessi privati non verificati."
                    else "Applica modifiche verifica nuovamente tutti i limiti prima di sostituire l'itinerario. Orari e accessi privati non verificati.",
                    style = MaterialTheme.typography.bodySmall, color = MotoChatColors.TextMuted)
            }
        }
    }
}

@Composable
private fun SmartStopChoice(label: String, options: List<String>, enabled: Boolean, onSelect: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        OutlinedButton(onClick = { expanded = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text(label + "  ▾")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEachIndexed { index, value ->
                DropdownMenuItem(text = { Text(value) }, onClick = { expanded = false; onSelect(index) })
            }
        }
    }
}
