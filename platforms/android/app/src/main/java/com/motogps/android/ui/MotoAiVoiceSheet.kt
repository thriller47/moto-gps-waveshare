package com.motogps.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.motogps.android.ai.AiDnaSelection
import com.motogps.android.ai.AiModelState
import com.motogps.android.ai.AiPoiSelection
import com.motogps.android.ai.AiRouteComparison
import com.motogps.android.ai.AiRouteIntent
import com.motogps.android.ai.MotoAiRouteMapper
import com.motogps.android.ai.MotoAiRouteParser
import com.motogps.android.ai.RouteComparisonOption
import com.motogps.android.viewmodel.AiVoicePhase
import com.motogps.android.viewmodel.MotoAiTestUiState
import com.motogps.android.viewmodel.PlaceSearchResult

/**
 * Custom microphone icon rendered on Compose Canvas to stay strictly within `material-icons-core`.
 */
@Composable
internal fun MicrophoneGlyph(
    tint: Color,
    modifier: Modifier = Modifier.size(22.dp)
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val strokeWidth = w * 0.11f
        val capsuleW = w * 0.34f
        val capsuleH = h * 0.46f
        val capsuleLeft = (w - capsuleW) / 2f
        val capsuleTop = h * 0.08f
        drawRoundRect(
            color = tint,
            topLeft = Offset(capsuleLeft, capsuleTop),
            size = Size(capsuleW, capsuleH),
            cornerRadius = CornerRadius(capsuleW / 2f, capsuleW / 2f)
        )
        val arcLeft = w * 0.22f
        val arcTop = h * 0.26f
        val arcW = w * 0.56f
        val arcH = h * 0.44f
        drawArc(
            color = tint,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(arcLeft, arcTop),
            size = Size(arcW, arcH),
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
        )
        drawLine(
            color = tint,
            start = Offset(w / 2f, arcTop + arcH),
            end = Offset(w / 2f, h * 0.88f),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.32f, h * 0.88f),
            end = Offset(w * 0.68f, h * 0.88f),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
    }
}

/**
 * Glove-friendly (>= 56dp) high-contrast Dark Touring AI microphone button embedded in the
 * main search bar when not navigating.
 */
@Composable
fun AiVoiceSearchButton(
    modelState: AiModelState,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val containerColor: Color
    val borderColor: Color
    val glyphColor: Color
    when (modelState) {
        AiModelState.Ready -> {
            containerColor = MotoChatColors.Green
            borderColor = MotoChatColors.Green
            glyphColor = MotoChatColors.OnGreen
        }
        AiModelState.Idle, AiModelState.Initializing -> {
            containerColor = MotoChatColors.GreenSoft
            borderColor = MotoChatColors.Green
            glyphColor = MotoChatColors.Green
        }
        AiModelState.NotDownloaded -> {
            containerColor = MotoChatColors.SurfaceRaised
            borderColor = MotoChatColors.Warning
            glyphColor = MotoChatColors.Warning
        }
        is AiModelState.Error -> {
            containerColor = MotoChatColors.SurfaceRaised
            borderColor = MotoChatColors.Error
            glyphColor = MotoChatColors.Error
        }
    }

    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .size(56.dp)
            .semantics { contentDescription = "Ricerca vocale AI" },
        shape = RoundedCornerShape(28.dp),
        border = BorderStroke(1.5.dp, borderColor),
        contentPadding = PaddingValues(0.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = containerColor,
            contentColor = glyphColor,
            disabledContainerColor = MotoChatColors.Surface,
            disabledContentColor = MotoChatColors.TextMuted
        )
    ) {
        MicrophoneGlyph(tint = glyphColor, modifier = Modifier.size(24.dp))
    }
}

@Composable
internal fun AiIntentSummaryRow(
    label: String,
    value: String,
    valueColor: Color = MotoChatColors.Text
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MotoChatColors.TextMuted
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            modifier = Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.titleSmall,
            color = valueColor,
            textAlign = TextAlign.End
        )
    }
}

/**
 * Shared Dark Touring route intent + Road/Tourist DNA + residual weather warning
 * summary rendered by both [MotoAiVoiceSheet] and diagnostic [MotoAiTestScreen].
 */
@Composable
internal fun AiDnaStopsBlock(
    parsedIntent: AiRouteIntent,
    dnaSelection: AiDnaSelection?,
    isSelectingDna: Boolean,
    selectedServicePoi: PlaceSearchResult? = null,
    poiSelection: AiPoiSelection? = null,
    overrideAvoidHighways: Boolean? = null,
    effectiveProfile: com.motogps.android.routing.RoutePreferences? = null
) {
    val effectiveStopLocation = if ((parsedIntent.isIntermediatePoiStop && !parsedIntent.destination.isNullOrBlank()) ||
        parsedIntent.isRoundTripPoiStop
    ) {
        poiSelection?.stopLocationQuery ?: MotoAiRouteMapper.effectivePoiStopLocation(parsedIntent)
    } else {
        null
    }
    if (effectiveStopLocation != null && !parsedIntent.destination.isNullOrBlank()) {
        val stopHeader = poiSelection?.stopHeaderLabel ?: if (effectiveStopLocation.equals("MIDPOINT", ignoreCase = true)) {
            "Sosta a metà strada → ${parsedIntent.destination}"
        } else {
            "Sosta a $effectiveStopLocation → ${parsedIntent.destination}"
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = MotoChatColors.GreenSoft,
            border = BorderStroke(1.dp, MotoChatColors.Green.copy(alpha = 0.5f))
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    "ITINERARIO CON SOSTA INTERMEDIA",
                    style = MaterialTheme.typography.labelSmall,
                    color = MotoChatColors.Green
                )
                Text(
                    stopHeader,
                    style = MaterialTheme.typography.titleSmall,
                    color = MotoChatColors.Text
                )
            }
        }
    }

    val remainingWaypoints = if ((parsedIntent.isIntermediatePoiStop || parsedIntent.isRoundTripPoiStop) &&
        effectiveStopLocation != null
    ) {
        parsedIntent.waypoints.filterNot {
            MotoAiRouteMapper.matchesStopLocationQuery(it, effectiveStopLocation)
        }
    } else {
        parsedIntent.waypoints
    }

    if (parsedIntent.isIntermediatePoiStop && !parsedIntent.destination.isNullOrBlank()) {
        val stopValue = if (selectedServicePoi != null) {
            val distancePart = selectedServicePoi.distanceLabel.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
            "${selectedServicePoi.name}$distancePart"
        } else {
            val catLabel = parsedIntent.poiCategory?.let {
                MotoAiRouteParser.poiCategoryDisplayLabel(it)
            } ?: "POI"
            val where = if (effectiveStopLocation.equals("MIDPOINT", ignoreCase = true)) {
                "a metà strada"
            } else {
                effectiveStopLocation ?: "lungo il percorso"
            }
            "$catLabel ($where)"
        }
        AiIntentSummaryRow(
            label = "Sosta POI intermedia",
            value = stopValue,
            valueColor = MotoChatColors.Green
        )
        if (remainingWaypoints.isNotEmpty()) {
            AiIntentSummaryRow(
                label = "Passando da",
                value = remainingWaypoints.joinToString(" → "),
                valueColor = MotoChatColors.Text
            )
        }
        AiIntentSummaryRow(
            label = "Destinazione finale",
            value = parsedIntent.destination,
            valueColor = MotoChatColors.Text
        )
        val firstLegName = selectedServicePoi?.name
            ?: parsedIntent.poiCategory?.let { MotoAiRouteParser.poiCategoryDisplayLabel(it) }
            ?: "Sosta"
        val orderedLegs = buildList {
            add(firstLegName)
            addAll(remainingWaypoints)
            add(parsedIntent.destination)
        }.joinToString(" → ")
        AiIntentSummaryRow(
            label = "Ordine percorso",
            value = orderedLegs,
            valueColor = MotoChatColors.Green
        )
    } else {
        val directNamedPoi = !parsedIntent.isRoundTrip && parsedIntent.poiCategory != null &&
            !parsedIntent.isIntermediatePoiStop && !parsedIntent.destination.isNullOrBlank()
        if (directNamedPoi) {
            AiIntentSummaryRow(label = "Centro ricerca", value = parsedIntent.destination.orEmpty(),
                valueColor = MotoChatColors.Text)
        }
        val destinationLabel = when {
            directNamedPoi -> selectedServicePoi?.name ?: "Seleziona un servizio"
            parsedIntent.destination != null -> parsedIntent.destination
            parsedIntent.isRoundTrip -> "Partenza GPS (anello)"
            selectedServicePoi != null -> selectedServicePoi.name
            parsedIntent.poiCategory != null ->
                "${MotoAiRouteParser.poiCategoryDisplayLabel(parsedIntent.poiCategory)} nelle vicinanze"
            else -> "Non specificata"
        }
        AiIntentSummaryRow(
            label = "Destinazione",
            value = destinationLabel,
            valueColor = if ((directNamedPoi || parsedIntent.destination == null) && selectedServicePoi != null) {
                MotoChatColors.Green
            } else {
                MotoChatColors.Text
            }
        )
        if (selectedServicePoi != null && !directNamedPoi && (parsedIntent.destination != null || parsedIntent.isRoundTrip)) {
            val distancePart = selectedServicePoi.distanceLabel.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
            AiIntentSummaryRow(
                label = if (parsedIntent.isRoundTrip) "Sosta POI a metà giro" else "Sosta POI",
                value = "${selectedServicePoi.name}$distancePart",
                valueColor = MotoChatColors.Green
            )
        }
        if (remainingWaypoints.isNotEmpty()) {
            AiIntentSummaryRow(
                label = "Passando da",
                value = remainingWaypoints.joinToString(" → "),
                valueColor = MotoChatColors.Text
            )
        }
    }
    AiIntentSummaryRow(
        label = "Tipo giro",
        value = when {
            parsedIntent.isRoundTrip && parsedIntent.poiCategory != null -> "Giro ad anello con sosta POI"
            parsedIntent.isRoundTrip -> "Giro ad anello"
            parsedIntent.isIntermediatePoiStop -> "Viaggio con sosta intermedia"
            else -> "Destinazione diretta"
        }
    )
    if (effectiveProfile != null) {
        AiIntentSummaryRow(label="Profilo viaggio",value=com.motogps.android.ai.C7ProfilePolicy.label(effectiveProfile.style))
    }
    AiIntentSummaryRow(
        label = "Livello Curve",
        value = if (effectiveProfile != null) effectiveProfile.curveLevel.toString() else if (parsedIntent.preferHairpins) {
            "${parsedIntent.curvyLevel.labelIt} · Tornanti"
        } else {
            parsedIntent.curvyLevel.labelIt
        },
        valueColor = MotoChatColors.Green
    )
    val effectiveAvoidHighways = effectiveProfile?.let { it.avoidHighways || it.style == com.motogps.android.routing.RouteStyle.SECONDARY } ?: overrideAvoidHighways ?: parsedIntent.avoidHighways
    AiIntentSummaryRow(
        label = "Autostrade",
        value = if (effectiveAvoidHighways) (if (effectiveProfile != null) "Da evitare (preferenza)" else "No (evitate)") else "Sì (consentite)",
        valueColor = if (effectiveAvoidHighways) MotoChatColors.Warning else MotoChatColors.Green
    )
    if(parsedIntent.targetDistanceKm!=null) {
        AiIntentSummaryRow(label="Distanza obiettivo",value="${parsedIntent.targetDistanceKm} km (indicativa)")
    } else {
        AiIntentSummaryRow(
            label = if (parsedIntent.isRoundTrip) "Durata max" else "Soglia tempo",
            value = parsedIntent.maxDurationMin?.let { "$it min" } ?: "Non specificata"
        )
    }
    if (parsedIntent.avoidBadWeather) {
        AiIntentSummaryRow(
            label = "Filtro maltempo",
            value = "Attivo (Open-Meteo)",
            valueColor = MotoChatColors.Green
        )
    }

    if (isSelectingDna) {
        Text(
            "Ricerca tratti RoadDNA...",
            style = MaterialTheme.typography.bodySmall,
            color = MotoChatColors.Green
        )
        LinearProgressIndicator(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp),
            color = MotoChatColors.Green,
            trackColor = MotoChatColors.Surface
        )
    }

    if (dnaSelection?.weatherOfflineNotice != null) {
        Surface(
            color = MotoChatColors.Surface,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, MotoChatColors.Warning.copy(alpha = 0.5f))
        ) {
            Text(
                dnaSelection.weatherOfflineNotice,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MotoChatColors.Warning
            )
        }
    }

    val residualText = dnaSelection?.weatherResidualWarning?.takeIf { it.isNotBlank() }
    if (residualText != null) {
        val isCritical = residualText.startsWith("Rischio", ignoreCase = true)
        val alertColor = if (isCritical) MotoChatColors.Error else MotoChatColors.Warning
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = alertColor.copy(alpha = 0.12f),
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, alertColor.copy(alpha = 0.6f))
        ) {
            Text(
                residualText,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelMedium,
                color = alertColor
            )
        }
    }

    run {
        dnaSelection?.curvySegment?.let { seg ->
            AiIntentSummaryRow(
                label = "Tratto DNA",
                value = if (parsedIntent.preferHairpins && seg.hairpins > 0) {
                    "${seg.name} (${seg.hairpins} tornanti)"
                } else {
                    "${seg.name} (${seg.bends} curve)"
                },
                valueColor = MotoChatColors.Green
            )
        }
        dnaSelection?.touristPoi?.let { poi ->
            AiIntentSummaryRow(
                label = "Sosta DNA",
                value = "${poi.name} (${poi.category})",
                valueColor = MotoChatColors.OnGreenSoft
            )
        }
    }

}

/**
 * Shared Dark Touring side-by-side comparison cards for "Senza autostrada" vs "Con autostrada"
 * when a conditional time threshold (`maxDurationMin`) yields >= 5 minutes of savings.
 */
@Composable
internal fun AiHighwayComparisonSection(
    routeComparison: AiRouteComparison?,
    isComparingRoutes: Boolean,
    enabled: Boolean,
    onSelectOption: (Int) -> Unit
) {
    if (isComparingRoutes) {
        Text(
            "Confronto percorso con e senza autostrada su Valhalla...",
            style = MaterialTheme.typography.bodySmall,
            color = MotoChatColors.Green
        )
        LinearProgressIndicator(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp),
            color = MotoChatColors.Green,
            trackColor = MotoChatColors.Surface
        )
        return
    }

    val comparison = routeComparison ?: return
    val withHw = comparison.withHighwaysOption ?: return
    val noHw = comparison.noHighwaysOption
    val noHwSelected = comparison.selectedIndex == 0
    val withHwSelected = comparison.selectedIndex == 1

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            onClick = { onSelectOption(0) },
            enabled = enabled,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 72.dp)
                .alpha(if (noHwSelected) 1f else 0.65f),
            shape = RoundedCornerShape(14.dp),
            color = if (noHwSelected) MotoChatColors.SurfaceHigh else MotoChatColors.Surface,
            border = BorderStroke(
                width = if (noHwSelected) 2.dp else 1.dp,
                color = if (noHwSelected) MotoChatColors.Green else MotoChatColors.Outline
            )
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    "Senza autostrada",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (noHwSelected) MotoChatColors.Green else MotoChatColors.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${noHw.durationMinutes} min",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MotoChatColors.Text,
                    maxLines = 1
                )
                Text(
                    "${noHw.distanceKm} km",
                    style = MaterialTheme.typography.bodySmall,
                    color = MotoChatColors.TextMuted,
                    maxLines = 1
                )
                if (noHw.exceedsMaxDuration) {
                    Text(
                        "Sfora i ${comparison.maxDurationMin} min",
                        style = MaterialTheme.typography.labelSmall,
                        color = MotoChatColors.Warning,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Surface(
            onClick = { onSelectOption(1) },
            enabled = enabled,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 72.dp)
                .alpha(if (withHwSelected) 1f else 0.65f),
            shape = RoundedCornerShape(14.dp),
            color = if (withHwSelected) MotoChatColors.SurfaceHigh else MotoChatColors.Surface,
            border = BorderStroke(
                width = if (withHwSelected) 2.dp else 1.dp,
                color = if (withHwSelected) MotoChatColors.Green else MotoChatColors.Outline
            )
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Con autostrada",
                        modifier = Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (withHwSelected) MotoChatColors.Green else MotoChatColors.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.width(4.dp))
                    Surface(
                        color = MotoChatColors.GreenSoft,
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, MotoChatColors.Green.copy(alpha = 0.55f))
                    ) {
                        Text(
                            "Più veloce",
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MotoChatColors.OnGreenSoft,
                            maxLines = 1
                        )
                    }
                }
                Text(
                    "${withHw.durationMinutes} min",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MotoChatColors.Text,
                    maxLines = 1
                )
                Text(
                    "${withHw.distanceKm} km · -${withHw.savedMinutesVsAlternative} min",
                    style = MaterialTheme.typography.bodySmall,
                    color = MotoChatColors.OnGreenSoft,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Shared Dark Touring candidate picker for up to 4 offline `poi_places` matches
 * (`restaurant`, `bar`, `cafe`, `hotel`, `fuel`), pre-selecting index 0 (closest).
 */
@Composable
internal fun AiPoiSelectionSection(
    poiCategory: String?,
    poiSelection: AiPoiSelection?,
    isSearchingPoi: Boolean,
    enabled: Boolean,
    onSelectCandidate: (Int) -> Unit
) {
    if (poiCategory == null && poiSelection == null && !isSearchingPoi) return

    if (isSearchingPoi) {
        val categoryLabel = poiCategory?.let {
            MotoAiRouteParser.poiCategoryDisplayLabel(it).lowercase()
        } ?: "punti di interesse"
        Text(
            "Ricerca $categoryLabel offline in poi_places...",
            style = MaterialTheme.typography.bodySmall,
            color = MotoChatColors.Green
        )
        LinearProgressIndicator(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp),
            color = MotoChatColors.Green,
            trackColor = MotoChatColors.Surface
        )
        return
    }

    if (poiSelection == null) return

    if (poiSelection.candidates.isEmpty()) {
        val errorText = poiSelection.errorMessage
            ?: MotoAiRouteParser.poiCategoryNotFoundMessage(poiSelection.category)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MotoChatColors.Warning.copy(alpha = 0.12f),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, MotoChatColors.Warning.copy(alpha = 0.6f))
        ) {
            Text(
                errorText,
                modifier = Modifier.padding(12.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MotoChatColors.Warning
            )
        }
        return
    }

    val headerText = when {
        poiSelection.isIntermediateStop && !poiSelection.stopHeaderLabel.isNullOrBlank() ->
            "${poiSelection.stopHeaderLabel.uppercase()} · ${MotoAiRouteParser.poiCategoryDisplayLabel(poiSelection.category).uppercase()}"
        !poiSelection.centerLabel.isNullOrBlank() ->
            "${MotoAiRouteParser.poiCategoryDisplayLabel(poiSelection.category).uppercase()} VICINO A ${poiSelection.centerLabel.uppercase()}"
        else ->
            "${MotoAiRouteParser.poiCategoryDisplayLabel(poiSelection.category).uppercase()} NELLE VICINANZE"
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            headerText,
            style = MaterialTheme.typography.labelSmall,
            color = MotoChatColors.Green
        )

        poiSelection.candidates.take(4).forEachIndexed { index, candidate ->
            val selected = index == poiSelection.selectedIndex
            Surface(
                onClick = { onSelectCandidate(index) },
                enabled = enabled,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp),
                shape = RoundedCornerShape(12.dp),
                color = if (selected) MotoChatColors.GreenSoft else MotoChatColors.Surface,
                border = BorderStroke(
                    width = if (selected) 1.5.dp else 1.dp,
                    color = if (selected) MotoChatColors.Green else MotoChatColors.Outline
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (selected) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .background(MotoChatColors.Green, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = null,
                                tint = MotoChatColors.OnGreen,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .border(1.5.dp, MotoChatColors.Outline, CircleShape)
                        )
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = candidate.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = MotoChatColors.Text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val detailLine = candidate.address.ifBlank { candidate.displayArea }
                        if (detailLine.isNotBlank()) {
                            Text(
                                text = detailLine,
                                style = MaterialTheme.typography.labelSmall,
                                color = MotoChatColors.TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (candidate.distanceLabel.isNotBlank()) {
                        Text(
                            text = candidate.distanceLabel,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (selected) MotoChatColors.Green else MotoChatColors.TextMuted
                        )
                    }
                }
            }
        }
    }
}

/**
 * Shared secondary on-demand "Controlla meteo" CTA + deterministic Open-Meteo summary card.
 */
@Composable
internal fun AiWeatherCheckSection(
    isCheckingWeather: Boolean,
    weatherError: String?,
    weatherBriefing: String?,
    weatherCompactSummary: String?,
    enabled: Boolean,
    onCheckWeather: () -> Unit
) {
    OutlinedButton(
        onClick = onCheckWeather,
        enabled = !isCheckingWeather && enabled,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, MotoChatColors.Outline),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = MotoChatColors.Surface,
            contentColor = MotoChatColors.Green
        )
    ) {
        if (isCheckingWeather) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = MotoChatColors.Green
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(
            if (isCheckingWeather) "Controllo meteo..." else "Controlla meteo",
            style = MaterialTheme.typography.labelMedium
        )
    }

    if (!weatherError.isNullOrBlank()) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = MotoChatColors.Surface,
            border = BorderStroke(1.dp, MotoChatColors.Warning.copy(alpha = 0.45f))
        ) {
            Text(
                weatherError,
                modifier = Modifier.padding(10.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MotoChatColors.Warning
            )
        }
    } else if (!weatherBriefing.isNullOrBlank()) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = MotoChatColors.Surface,
            border = BorderStroke(1.dp, MotoChatColors.Outline)
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    "BRIEFING METEO PRELIMINARE",
                    style = MaterialTheme.typography.labelSmall,
                    color = MotoChatColors.Green
                )
                Text(
                    "Stima sui punti disponibili, non sull'intero itinerario. Verifica il meteo dopo il calcolo della rotta.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MotoChatColors.TextMuted
                )
                Text(
                    weatherBriefing,
                    style = MaterialTheme.typography.bodySmall,
                    color = MotoChatColors.Text
                )
                weatherCompactSummary?.takeIf { it != weatherBriefing }?.let { raw ->
                    Text(
                        raw,
                        style = MaterialTheme.typography.labelSmall,
                        color = MotoChatColors.TextMuted
                    )
                }
            }
        }
    }
}

/**
 * Reusable Dark Touring ModalBottomSheet delivering hands-free voice AI route planning directly
 * on the main map screen, with continuous multi-segment STT buffering and no manual Stop button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MotoAiVoiceSheet(
    state: MotoAiTestUiState,
    isNavigating: Boolean,
    micPermissionMissing: Boolean,
    onRequestMicPermission: () -> Unit,
    onTouristSearch: (com.motogps.android.viewmodel.TouristZone, Boolean) -> Unit = { _, _ -> },
    touristGeo: Boolean = false,
    touristTrip: Boolean = false,
    onVoiceChoice: (String, PlaceSearchResult?, Boolean) -> Unit = { _,_,_ -> },
    onRetryVoice: () -> Unit,
    onRetryModelInit: () -> Unit,
    onStopAndSendVoice: () -> Unit,
    onCancelVoiceOrInference: () -> Unit,
    onSelectPoiCandidate: (Int) -> Unit = {},
    onSelectRouteComparison: (Int) -> Unit = {},
    onCheckWeather: () -> Unit,
    onOpenOfflineMaps: () -> Unit,
    onStartRoute: (AiRouteIntent, AiDnaSelection?, PlaceSearchResult?, RouteComparisonOption?) -> Unit,
    onDismiss: () -> Unit,
    c7EffectivePreferences: com.motogps.android.routing.RoutePreferences? = null,
    canSaveC7Profile: Boolean = false,
    onSaveC7Profile: (com.motogps.android.ai.C7ProfileChange) -> Unit = {},
    contextualMode: Boolean = false,
    onContextualCommand: (com.motogps.android.ai.ContextualRouteCommand) -> Unit = {}
) {
    val latestOnCancel by rememberUpdatedState(onCancelVoiceOrInference)
    val latestHasActiveSession by rememberUpdatedState(
        state.isRecordingAudio ||
            state.voicePhase == AiVoicePhase.LISTENING ||
            state.voicePhase == AiVoicePhase.WAITING_FOR_MODEL ||
            state.voicePhase == AiVoicePhase.PLANNING ||
            state.isGenerating
    )
    DisposableEffect(Unit) {
        onDispose {
            if (latestHasActiveSession) {
                latestOnCancel()
            }
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val landscape = androidx.compose.ui.platform.LocalConfiguration.current.let {
        it.screenWidthDp > it.screenHeightDp && it.screenWidthDp >= 480
    }
    ModalBottomSheet(
        sheetMaxWidth = if (landscape) 760.dp else 640.dp,
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MotoChatColors.Surface,
        contentColor = MotoChatColors.Text,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = {
            BottomSheetDefaults.DragHandle(color = MotoChatColors.Outline)
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 600.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (contextualMode) "BERTINO · COMANDI ITINERARIO (SI4)" else "COMANDI VOCALI · BERTINO V7.2",
                    style = MaterialTheme.typography.labelSmall,
                    color = MotoChatColors.Green
                )
                val (badgeLabel, badgeColor) = when {
                    state.isRecordingAudio -> "IN ASCOLTO" to MotoChatColors.Error
                    state.voicePhase == AiVoicePhase.WAITING_FOR_MODEL ||
                        state.modelState == AiModelState.Initializing -> "AVVIO" to MotoChatColors.Warning
                    state.modelState == AiModelState.NotDownloaded -> "ASSENTE" to MotoChatColors.Warning
                    state.modelState is AiModelState.Error -> "ERRORE" to MotoChatColors.Error
                    state.modelState == AiModelState.Ready -> "PRONTO" to MotoChatColors.Green
                    else -> "IDLE" to MotoChatColors.TextMuted
                }
                Surface(
                    color = MotoChatColors.SurfaceRaised,
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.5f))
                ) {
                    Text(
                        badgeLabel,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeColor
                    )
                }
            }

            val parsedIntent = state.parsedIntent.takeUnless { contextualMode }
            val contextualCommand = state.contextualCommand.takeIf { contextualMode && state.voicePhase == AiVoicePhase.READY }
            if (parsedIntent != null && state.nluReview.isNotEmpty()) {
                Text("Verifica preferenze: " + state.nluReview.joinToString(" · "),
                    color = MotoChatColors.Warning, style = MaterialTheme.typography.bodySmall)
            }
            val modelError = (state.modelState as? AiModelState.Error)?.message

            when {
                micPermissionMissing -> {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MotoChatColors.SurfaceRaised,
                        border = BorderStroke(1.dp, MotoChatColors.Warning.copy(alpha = 0.6f))
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                "Permesso microfono necessario",
                                style = MaterialTheme.typography.titleMedium,
                                color = MotoChatColors.Text
                            )
                            Text(
                                "Abilita l'accesso al microfono (RECORD_AUDIO) per dettare la destinazione o il giro ad anello.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MotoChatColors.TextMuted
                            )
                            Button(
                                onClick = onRequestMicPermission,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 56.dp),
                                shape = RoundedCornerShape(28.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MotoChatColors.Green,
                                    contentColor = MotoChatColors.OnGreen
                                )
                            ) {
                                Text("Concedi permesso microfono", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }

                state.modelState == AiModelState.NotDownloaded -> {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MotoChatColors.SurfaceRaised,
                        border = BorderStroke(1.dp, MotoChatColors.Warning.copy(alpha = 0.6f))
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                "Modello AI non scaricato",
                                style = MaterialTheme.typography.titleMedium,
                                color = MotoChatColors.Warning
                            )
                            Text(
                                "Bundle BERTino assente. Installa un APK compilato con gli asset motonlu.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MotoChatColors.TextMuted
                            )
                            Button(
                                onClick = onOpenOfflineMaps,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 56.dp),
                                shape = RoundedCornerShape(28.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MotoChatColors.Green,
                                    contentColor = MotoChatColors.OnGreen
                                )
                            ) {
                                Text("Mappe offline", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }

                state.voicePhase == AiVoicePhase.LISTENING || state.isRecordingAudio -> {
                    val maxDurationSec = state.voiceMaxDurationSeconds.coerceAtLeast(1)
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MotoChatColors.Error.copy(alpha = 0.12f),
                        border = BorderStroke(1.5.dp, MotoChatColors.Error.copy(alpha = 0.7f))
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                MicrophoneGlyph(tint = MotoChatColors.Error, modifier = Modifier.size(28.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "In ascolto...",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MotoChatColors.Text
                                    )
                                    Text(
                                        "${state.recordingSeconds}s / ${maxDurationSec}s · brevi pause ok, invio automatico",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MotoChatColors.Error
                                    )
                                }
                            }
                            LinearProgressIndicator(
                                progress = {
                                    (state.recordingSeconds.toFloat() / maxDurationSec)
                                        .coerceIn(0f, 1f)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp),
                                color = MotoChatColors.Error,
                                trackColor = MotoChatColors.Surface
                            )
                            if (state.livePartialTranscript.isNotBlank()) {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    color = MotoChatColors.Surface,
                                    border = BorderStroke(1.dp, MotoChatColors.Outline)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            "TRASCRIZIONE LIVE",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MotoChatColors.Green
                                        )
                                        Text(
                                            state.livePartialTranscript,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MotoChatColors.Text
                                        )
                                    }
                                }
                            } else {
                                Text(
                                    "Es. \"Portami a Cuneo... no aspetta, andiamo ad Alba\", \"Giro ad anello di 2 ore con sosta caffè a metà strada\", oppure \"Trovami un ristorante qui vicino\"",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MotoChatColors.TextMuted
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onCancelVoiceOrInference,
                                    modifier = Modifier.heightIn(min = 56.dp),
                                    shape = RoundedCornerShape(28.dp),
                                    border = BorderStroke(1.dp, MotoChatColors.Outline)
                                ) {
                                    Text("Annulla", style = MaterialTheme.typography.labelMedium)
                                }
                                Button(
                                    onClick = onStopAndSendVoice,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 56.dp),
                                    shape = RoundedCornerShape(28.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MotoChatColors.Green,
                                        contentColor = MotoChatColors.OnGreen
                                    )
                                ) {
                                    Text("Invia comando", style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                }

                state.voicePhase == AiVoicePhase.WAITING_FOR_MODEL ||
                    state.voicePhase == AiVoicePhase.PLANNING ||
                    state.isGenerating -> {
                    val progressLabel = if (state.voicePhase == AiVoicePhase.WAITING_FOR_MODEL) {
                        if(state.c7Enabled) "Avvio C7..." else "Avvio BERTino..."
                    } else {
                        if(state.c7Enabled) "C7 interpreta il comando..." else "BERTino interpreta il comando..."
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MotoChatColors.SurfaceRaised,
                        border = BorderStroke(1.dp, MotoChatColors.Green.copy(alpha = 0.5f))
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                progressLabel,
                                style = MaterialTheme.typography.titleMedium,
                                color = MotoChatColors.Green
                            )
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp),
                                color = MotoChatColors.Green,
                                trackColor = MotoChatColors.Surface
                            )
                            val activeTranscript = state.rawSttTranscript?.takeIf { it.isNotBlank() }
                                ?: state.recognizedText?.takeIf { it.isNotBlank() }
                            if (activeTranscript != null) {
                                Text(
                                    "\"$activeTranscript\"",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MotoChatColors.Text
                                )
                            } else {
                                Text(
                                    if (state.voicePhase == AiVoicePhase.WAITING_FOR_MODEL) {
                                        "Audio acquisito: attendo il caricamento automatico del modello..."
                                    } else {
                                        "Estrazione tappe, POI offline, preferenze curve e meteo..."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MotoChatColors.TextMuted
                                )
                            }
                            OutlinedButton(
                                onClick = onCancelVoiceOrInference,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp),
                                shape = RoundedCornerShape(26.dp),
                                border = BorderStroke(1.dp, MotoChatColors.Error.copy(alpha = 0.6f)),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = MotoChatColors.Error
                                )
                            ) {
                                Text("Ferma", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }

                parsedIntent == null && (modelError != null || !state.errorMessage.isNullOrBlank() ||
                    !state.parseError.isNullOrBlank() || state.voicePhase == AiVoicePhase.ERROR) -> {
                    val errorDisplay = modelError ?: state.errorMessage ?: state.parseError
                        ?: "Impossibile elaborare la richiesta vocale"
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MotoChatColors.SurfaceRaised,
                        border = BorderStroke(1.dp, MotoChatColors.Error.copy(alpha = 0.6f))
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                "Si è verificato un problema",
                                style = MaterialTheme.typography.titleMedium,
                                color = MotoChatColors.Error
                            )
                            Text(
                                errorDisplay,
                                style = MaterialTheme.typography.bodySmall,
                                color = MotoChatColors.Text
                            )
                            if (state.c7Enabled && state.sttHypotheses.isNotEmpty()) {
                                Text("STT: ${state.sttHypotheses.first()}", style = MaterialTheme.typography.bodySmall)
                                VoiceRecovery(state,contextualMode,onVoiceChoice)
                            }
                            Button(
                                onClick = {
                                    if (state.modelState is AiModelState.Error) {
                                        onRetryModelInit()
                                    } else {
                                        onRetryVoice()
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 56.dp),
                                shape = RoundedCornerShape(28.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MotoChatColors.Green,
                                    contentColor = MotoChatColors.OnGreen
                                )
                            ) {
                                Text("Riprova", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }

                state.touristZone != null && !contextualMode -> {
                    TouristZoneConfirmation(state.touristZone, isNavigating, touristGeo, touristTrip, onTouristSearch)
                    OutlinedButton(onClick = onRetryVoice, modifier = Modifier.fillMaxWidth()) { Text("Riprova") }
                }
                state.c7ProfileChange != null && !contextualMode -> {
                    val change = state.c7ProfileChange
                    Text(change.summary(), style = MaterialTheme.typography.titleMedium)
                    Text("Modifica i prossimi itinerari. Non avvia la navigazione.")
                    Button(onClick = { onSaveC7Profile(change) },
                        enabled = canSaveC7Profile && !isNavigating,
                        modifier = Modifier.fillMaxWidth()) { Text("Salva profilo") }
                    OutlinedButton(onClick = onRetryVoice, modifier = Modifier.fillMaxWidth()) { Text("Riprova") }
                }
                contextualCommand != null -> {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MotoChatColors.SurfaceRaised,
                        border = BorderStroke(1.dp, MotoChatColors.Outline)
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("TESTO RICONOSCIUTO", style = MaterialTheme.typography.labelSmall,
                                color = MotoChatColors.Green)
                            Text(state.recognizedText.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                            Text("COMANDO INTERPRETATO", style = MaterialTheme.typography.labelSmall,
                                color = MotoChatColors.Green)
                            Text(contextualCommand.summary(), style = MaterialTheme.typography.titleMedium)
                            Text("Il comando opera sulle tappe dell'editor. Non avvia un nuovo viaggio.",
                                style = MaterialTheme.typography.bodySmall, color = MotoChatColors.TextMuted)
                            Button(onClick = { onContextualCommand(contextualCommand) },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                                Text("Conferma comando")
                            }
                            OutlinedButton(onClick = onRetryVoice, modifier = Modifier.fillMaxWidth()) {
                                Text("Riprova")
                            }
                        }
                    }
                }

                parsedIntent != null && state.placeValidationError != null -> {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MotoChatColors.SurfaceRaised,
                        border = BorderStroke(1.5.dp, MotoChatColors.Error)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                "Destinazione non disponibile",
                                style = MaterialTheme.typography.titleMedium,
                                color = MotoChatColors.Error
                            )
                            Text(
                                state.placeValidationError.orEmpty(),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MotoChatColors.Text
                            )
                            VoiceRecovery(state,contextualMode,onVoiceChoice)
                            Text(
                                "Riprova pronunciando il nome di una città, paese o passo vicino.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MotoChatColors.TextMuted
                            )
                            Button(
                                onClick = onRetryVoice,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp),
                                shape = RoundedCornerShape(28.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MotoChatColors.Green,
                                    contentColor = MotoChatColors.OnGreen
                                )
                            ) {
                                MicrophoneGlyph(tint = MotoChatColors.OnGreen, modifier = Modifier.size(24.dp))
                                Spacer(Modifier.width(10.dp))
                                Text("Riprova", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }

                parsedIntent != null -> {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MotoChatColors.SurfaceRaised,
                        border = BorderStroke(1.dp, MotoChatColors.Outline)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    "TESTO RICONOSCIUTO",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MotoChatColors.Green
                                )
                                val displayedTranscript = state.rawSttTranscript?.takeIf { it.isNotBlank() }
                                    ?: state.recognizedText?.takeIf { it.isNotBlank() }
                                    ?: parsedIntent.rawSttTranscript?.takeIf { it.isNotBlank() }
                                    ?: parsedIntent.transcript?.takeIf { it.isNotBlank() }
                                    ?: parsedIntent.destination
                                    ?: "Giro ad anello personalizzato"
                                Text(
                                    displayedTranscript,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MotoChatColors.Text
                                )
                                if (state.c7Enabled && state.rawSttTranscript != null &&
                                    state.recognizedText != null && state.recognizedText != state.rawSttTranscript) {
                                    Text("Alternativa utilizzata: ${state.recognizedText}",
                                        style = MaterialTheme.typography.labelSmall, color = MotoChatColors.Green)
                                }
                                (state.placeValidation as? com.motogps.android.ai.AiPlaceValidation.Resolved)?.let { places ->
                                    (places.waypoints + listOfNotNull(places.destination)).forEach { place ->
                                        if (place.displayArea.isNotBlank()) Text(place.name + " · " + place.displayArea,
                                            style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                            IconButton(
                                onClick = onRetryVoice,
                                enabled = !state.isCheckingWeather,
                                modifier = Modifier
                                    .size(48.dp)
                                    .semantics { contentDescription = "Ripeti richiesta vocale" }
                            ) {
                                MicrophoneGlyph(tint = MotoChatColors.Green, modifier = Modifier.size(22.dp))
                            }
                        }
                    }

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MotoChatColors.SurfaceRaised,
                        border = BorderStroke(1.5.dp, MotoChatColors.Green)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val selectedServicePoi = state.poiSelection?.selectedPlace
                            val selectedComparisonOption = state.routeComparison
                                ?.takeIf { it.hasComparison }
                                ?.selectedOption

                            if (!state.routePlacesResolved && parsedIntent.hasRouteTarget) {
                                Text("Verifica destinazione e tappe nelle mappe...",
                                    style = MaterialTheme.typography.bodyMedium, color = MotoChatColors.Text)
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(),
                                    color = MotoChatColors.Green, trackColor = MotoChatColors.Surface)
                            }

                            state.c7RouteContext?.bareTarget?.let {
                                Text("Località da confermare: " + it.name + " · " + it.displayArea,
                                    style = MaterialTheme.typography.bodyMedium)
                            }
                            state.c7RouteContext?.requiredStop?.let {
                                Text("Sosta richiesta: " + com.motogps.android.ai.ContextualRouteCommand.FindStop(it).summary(),
                                    color = MotoChatColors.Green, style = MaterialTheme.typography.bodyMedium)
                            }
                            AiDnaStopsBlock(
                                parsedIntent = parsedIntent,
                                dnaSelection = state.dnaSelection,
                                isSelectingDna = state.isSelectingDna,
                                selectedServicePoi = selectedServicePoi,
                                poiSelection = state.poiSelection,
                                overrideAvoidHighways = selectedComparisonOption?.avoidHighways,
                                effectiveProfile = c7EffectivePreferences
                            )

                            AiPoiSelectionSection(
                                poiCategory = parsedIntent.poiCategory,
                                poiSelection = state.poiSelection,
                                isSearchingPoi = state.isSearchingPoi,
                                enabled = !isNavigating && !state.isCheckingWeather,
                                onSelectCandidate = onSelectPoiCandidate
                            )

                            AiWeatherCheckSection(
                                isCheckingWeather = state.isCheckingWeather,
                                weatherError = state.weatherError,
                                weatherBriefing = state.weatherBriefing,
                                weatherCompactSummary = state.weatherCompactSummary,
                                enabled = parsedIntent.hasRouteTarget && state.routePlacesResolved &&
                                    !state.isGenerating && !state.isRecordingAudio,
                                onCheckWeather = onCheckWeather
                            )

                            if (isNavigating) {
                                Text(
                                    "Termina prima la navigazione attiva per avviare un nuovo percorso.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MotoChatColors.Warning
                                )
                            }

                            if (!parsedIntent.hasRouteTarget) {
                                Text("Nessuna richiesta di navigazione valida. Riprova indicando una meta o un giro.",
                                    style = MaterialTheme.typography.bodySmall, color = MotoChatColors.Warning)
                            } else if (parsedIntent.isRoundTrip && parsedIntent.deferredService && selectedServicePoi == null &&
                                state.poiSelection?.errorMessage == null && !state.isSearchingPoi
                            ) {
                                Text("La sosta verrà cercata lungo il percorso calcolato.",
                                    style = MaterialTheme.typography.bodySmall, color = MotoChatColors.Green)
                            }

                            AiHighwayComparisonSection(
                                routeComparison = state.routeComparison,
                                isComparingRoutes = state.isComparingRoutes,
                                enabled = !isNavigating && !state.isCheckingWeather,
                                onSelectOption = onSelectRouteComparison
                            )

                            val missingPoiTarget = parsedIntent.poiCategory != null &&
                                !parsedIntent.isRoundTrip &&
                                selectedServicePoi == null

                            Button(
                                onClick = {
                                    if (state.routePlacesResolved) onStartRoute(
                                        parsedIntent,
                                        state.dnaSelection,
                                        selectedServicePoi,
                                        selectedComparisonOption
                                    )
                                },
                                enabled = parsedIntent.hasRouteTarget && state.routePlacesResolved && !isNavigating &&
                                    !state.isSelectingDna &&
                                    !state.isSearchingPoi &&
                                    !state.isComparingRoutes &&
                                    !state.isCheckingWeather &&
                                    !missingPoiTarget,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 56.dp),
                                shape = RoundedCornerShape(28.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MotoChatColors.Green,
                                    contentColor = MotoChatColors.OnGreen
                                )
                            ) {
                                Icon(Icons.Default.Place, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text(if(state.c7RouteContext?.requiredStop != null) "Calcola percorso e cerca sosta" else "Avvia percorso", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun VoiceRecovery(state: MotoAiTestUiState, contextual: Boolean,
    choose: (String,PlaceSearchResult?,Boolean) -> Unit) {
    if (!state.c7Enabled || state.isGenerating) return
    if (state.placeOptions.isNotEmpty()) {
        state.placeOptions.forEach { place ->
            OutlinedButton(onClick = { choose(state.placeQuery,place,contextual) },
                modifier = Modifier.fillMaxWidth()) {
                Text(place.name + " · " + place.displayArea + " · " +
                    "%.4f, %.4f".format(java.util.Locale.ROOT,place.latitude,place.longitude))
            }
        }
    } else {
        state.voiceOptions.filterNot { it.equals(state.recognizedText,true) }.take(2).forEach { option ->
            OutlinedButton(onClick = { choose(option,null,contextual) },
                modifier = Modifier.fillMaxWidth()) { Text(option) }
        }
    }
}

@Composable
internal fun TouristZoneConfirmation(
    zone: com.motogps.android.viewmodel.TouristZone,
    isNavigating: Boolean,
    touristGeo: Boolean,
    touristTrip: Boolean,
    onTouristSearch: (com.motogps.android.viewmodel.TouristZone, Boolean) -> Unit
) {
    val option = com.motogps.android.viewmodel.RoadDnaCategories.get(zone.category)
    val location = zone.center?.let { listOf(it.name, it.displayArea)
        .filter { s -> s.isNotBlank() }.joinToString(" · ") } ?: "Posizione GPS"
    Text(option.title + " · " + location, style = MaterialTheme.typography.titleMedium)
    val geo = touristGeo && option.geo.isNotEmpty()
    val trip = touristTrip && com.motogps.android.viewmodel.RoadDnaCategories.usesOpenTripMap(zone.category)
    Text(if (geo) "MotoPack e Geoapify (invio del centro di ricerca)."
        else "Ricerca locale MotoPack.")
    if (trip) {
        Button(onClick = { onTouristSearch(zone, true) }, enabled = !isNavigating,
            modifier = Modifier.fillMaxWidth()) { Text("Cerca anche con OpenTripMap (max 2 km)") }
    }
    Button(onClick = { onTouristSearch(zone, false) }, enabled = !isNavigating,
        modifier = Modifier.fillMaxWidth()) { Text(if (geo) "Cerca con MotoPack e Geoapify" else "Cerca offline") }
}
