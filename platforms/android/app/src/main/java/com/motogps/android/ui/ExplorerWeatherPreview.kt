package com.motogps.android.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.motogps.android.viewmodel.ExplorerWeather
import com.motogps.android.viewmodel.RouteOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** One state per ordered route list, shared by cards and detailed dialog. */
internal class RouteWeatherUiState(val plans: List<ExplorerWeather.Plan>) {
    val start = System.currentTimeMillis() / 1000
    var hours by mutableIntStateOf(0)
    var loading by mutableStateOf(false)
    var error by mutableStateOf(false)
    var forecast by mutableStateOf<ExplorerWeather.Forecast?>(null)
    var request by mutableIntStateOf(0)
        private set
    var force = false
        private set
    val departure get() = start + hours * 3600L
    val valid get() = plans.isNotEmpty() && plans.all { it.samples.isNotEmpty() }
    val profiles by derivedStateOf { forecast?.profiles(departure).orEmpty() }
    val best by derivedStateOf { ExplorerWeather.leastPrecipitation(profiles) }
    fun load(force: Boolean) {
        if (loading || !valid) return
        this.force = force
        loading = true
        error = false
        request++
    }
}

@Composable
internal fun rememberRouteWeather(options: List<RouteOption>): RouteWeatherUiState {
    val context = LocalContext.current.applicationContext
    val state = remember(options) {
        RouteWeatherUiState(ExplorerWeather.plans(options))
    }
    LaunchedEffect(state, state.request) {
        if (state.request == 0) return@LaunchedEffect
        try {
            state.forecast = withContext(Dispatchers.IO) {
                ExplorerWeather.fetch(context, state.plans, state.force)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            state.error = true
            state.forecast = null
        } finally {
            state.loading = false
        }
    }
    return state
}

@Composable
internal fun RouteWeatherPreview(state: RouteWeatherUiState) {
    if (state.plans.isEmpty()) return
    var open by remember(state) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { state.load(state.forecast != null || state.error) },
                enabled = !state.loading && state.valid, modifier = Modifier.weight(1f)) {
                Text(if (state.forecast == null) "Carica meteo" else "Aggiorna meteo")
            }
            OutlinedButton(onClick = { open = true }, modifier = Modifier.weight(1f)) {
                Text("Dettagli meteo")
            }
        }
        if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (!state.valid || state.error)
            Text("Meteo non disponibile · itinerari invariati", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error)
        state.forecast?.let {
            Text("Partenza " + weatherTime(state.departure) + " · " +
                (if (it.cached) "Cache " else "Meteo ") + weatherTime(it.fetchedAt),
                style = MaterialTheme.typography.labelSmall, color = MotoChatColors.TextMuted)
        }
        if (state.forecast == null && !state.loading)
            Text("Carica meteo invia le coordinate campionate a Open-Meteo.",
                style = MaterialTheme.typography.labelSmall, color = MotoChatColors.TextMuted)
    }
    if (open) RouteWeatherDialog(state) { open = false }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RouteWeatherIndicators(profile: ExplorerWeather.Profile, best: Boolean = false) {
    val values = profile.readings
    if (values.isEmpty()) {
        Text("Meteo n.d.", style = MaterialTheme.typography.bodySmall, color = MotoChatColors.TextMuted)
        return
    }
    val warnings = profile.warnings
    val ice = ExplorerWeather.Warning.ICE in warnings
    val freezing = ExplorerWeather.Warning.FREEZING_PRECIPITATION in warnings
    val coldWet = ExplorerWeather.Warning.COLD_PRECIPITATION in warnings
    val storm = ExplorerWeather.Warning.STORM in warnings
    val snow = ExplorerWeather.Warning.SNOW in warnings
    val wind = ExplorerWeather.Warning.WIND in warnings
    val cold = ExplorerWeather.Warning.COLD in warnings
    val temperatures = String.format(Locale.ITALY, "%.1f / %.1f °C",
        values.minOf { it.temperature }, values.maxOf { it.temperature })
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("🌡 " + temperatures + " · 🌧 " + profile.maxProbability!!.roundToInt() +
            "% max · 💨 " + profile.maxGust!!.roundToInt() + " km/h",
            style = MaterialTheme.typography.bodySmall)
        val apparent = values.mapNotNull { it.apparent }
        if (apparent.size == profile.points.size)
            Text("Percepita: " + String.format(Locale.ITALY, "%.1f / %.1f °C",
                apparent.minOrNull()!!, apparent.maxOrNull()!!),
                style = MaterialTheme.typography.labelSmall, color = MotoChatColors.TextMuted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (freezing) WeatherFlag("⚠ Precipitazioni gelate", Color(0xFFEB7777))
            if (coldWet) WeatherFlag("⚠ Freddo + precipitazioni", Color(0xFFEB7777))
            if (storm) WeatherFlag("⛈ Temporali", Color(0xFFEB7777))
            if (ice) WeatherFlag("❄ Possibile ghiaccio", Color(0xFF82BFFF))
            else if (cold) WeatherFlag("🌡 Freddo", Color(0xFFD9A441))
            if (snow) WeatherFlag("🌨 Neve", Color(0xFF82BFFF))
            if (wind) WeatherFlag("💨 Raffiche forti", Color(0xFFD9A441))
            if (best) WeatherFlag("↓ Prob. precipitazioni max minore", MotoChatColors.Green)
        }
        if (!profile.complete)
            Text("Meteo parziale: " + values.size + "/" + profile.points.size + " campioni",
                style = MaterialTheme.typography.labelSmall, color = MotoChatColors.TextMuted)
    }
}

@Composable
private fun WeatherFlag(label: String, tint: Color) {
    Surface(shape = RoundedCornerShape(8.dp), color = tint.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.65f))) {
        Text(label, Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall, color = tint)
    }
}

@Composable
private fun RouteWeatherDialog(state: RouteWeatherUiState, close: () -> Unit) {
    var expanded by remember { mutableStateOf(setOf<Int>()) }
    val hours = state.hours
    val departure = state.departure
    val profiles = state.profiles
    val best = state.best
    val valid = state.valid
    val loading = state.loading
    val error = state.error
    val forecast = state.forecast
    AlertDialog(
        modifier = Modifier.fillMaxWidth(0.95f),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        shape = RoundedCornerShape(24.dp),
        containerColor = MotoChatColors.Surface,
        onDismissRequest = close,
        title = { Text(if (state.plans.size == 1) "Meteo percorso" else "Meteo itinerari") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 500.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Partenza prevista", style = MaterialTheme.typography.titleSmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (h in listOf(0, 1, 2, 3, 6)) {
                        FilterChip(selected = hours == h, onClick = { state.hours = h },
                            label = { Text(if (h == 0) "Ora" else "+$h h") })
                    }
                }
                Text("Partenza: " + weatherTime(departure), style = MaterialTheme.typography.bodySmall)
                Text("Per il meteo vengono inviate a Open-Meteo solo le coordinate campionate dei percorsi.",
                    style = MaterialTheme.typography.bodySmall, color = MotoChatColors.TextMuted)
                OutlinedButton(onClick = { state.load(forecast != null || error) }, enabled = !loading && valid,
                    modifier = Modifier.fillMaxWidth()) {
                    Text(if (forecast == null) "Carica previsioni" else "Aggiorna previsioni")
                }
                if (!valid) Text("Geometria non utilizzabile per il meteo.", color = MaterialTheme.colorScheme.error)
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (error) Text("Meteo non disponibile. Gli itinerari offline restano utilizzabili.",
                    color = MaterialTheme.colorScheme.error)
                forecast?.let {
                    Text((if (it.cached) "Dati in cache · " else "Scaricati · ") + weatherTime(it.fetchedAt),
                        style = MaterialTheme.typography.labelSmall, color = MotoChatColors.TextMuted)
                }
                for ((index, profile) in profiles.withIndex()) {
                    Surface(shape = RoundedCornerShape(14.dp), color = MotoChatColors.SurfaceRaised) {
                        Column(Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(profile.name, style = MaterialTheme.typography.titleSmall)
                            RouteWeatherIndicators(profile, index == best)
                            val values = profile.readings
                            if (values.isNotEmpty()) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    for (point in profile.points) {
                                        val p = point.reading?.probability
                                        val color = when {
                                            p == null -> MotoChatColors.Outline
                                            p >= 60 -> androidx.compose.ui.graphics.Color(0xFF4389CE)
                                            p >= 30 -> androidx.compose.ui.graphics.Color(0xFFD9A441)
                                            else -> MotoChatColors.Green
                                        }
                                        Surface(Modifier.weight(1f).height(8.dp),
                                            shape = RoundedCornerShape(2.dp), color = color) {}
                                    }
                                }
                            }
                            TextButton(onClick = { expanded = if (index in expanded) expanded - index else expanded + index }) {
                                Text(if (index in expanded) "Nascondi profilo" else "Mostra profilo")
                            }
                            if (index in expanded) for (point in profile.points) {
                                val r = point.reading
                                Text(String.format(Locale.ITALY, "%.0f km · %s", point.sample.km, weatherTime(point.eta)),
                                    style = MaterialTheme.typography.labelMedium)
                                Text(if (r == null) "Dati non disponibili" else
                                    String.format(Locale.ITALY, "%s · %.0f °C · %.0f%% · %.1f mm/h · vento %.0f km/h da %.0f° · raffiche %.0f km/h",
                                        weatherLabel(r.code), r.temperature, r.probability, r.precipitation, r.wind, r.direction, r.gust),
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                if (profiles.isNotEmpty()) Text("Profilo: verde <30%, ambra 30–59%, blu ≥60%, grigio senza dati. " +
                    "Orari stimati in proporzione alla distanza e alla durata Valhalla, senza soste. " +
                    "Previsioni orarie indicative, non garanzia di sicurezza o condizioni della strada.",
                    style = MaterialTheme.typography.bodySmall, color = MotoChatColors.TextMuted)
                Text("Indicatori: freddo <5 °C; possibile ghiaccio ≤0 °C; freddo con precipitazioni ≤3 °C; raffiche ≥40 km/h. " +
                    "La temperatura dell'aria non è quella dell'asfalto; la percepita non considera la velocità della moto.",
                    style = MaterialTheme.typography.bodySmall, color = MotoChatColors.TextMuted)
                Text("Dati meteorologici: Open-Meteo.com (CC BY 4.0). API gratuita per uso non commerciale.",
                    style = MaterialTheme.typography.labelSmall, color = MotoChatColors.TextMuted)
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Chiudi") } }
    )
}

private fun weatherTime(epoch: Long): String =
    DateTimeFormatter.ofPattern("dd/MM HH:mm", Locale.ITALY).withZone(ZoneId.systemDefault())
        .format(Instant.ofEpochSecond(epoch))

private fun weatherLabel(code: Int): String = when (code) {
    0 -> "Sereno"
    1, 2 -> "Parzialmente nuvoloso"
    3 -> "Coperto"
    45, 48 -> "Nebbia"
    51, 53, 55, 56, 57 -> "Pioviggine"
    61, 63, 65, 66, 67, 80, 81, 82 -> "Pioggia"
    71, 73, 75, 77, 85, 86 -> "Neve"
    95, 96, 99 -> "Temporale"
    else -> "Meteo n.d."
}
