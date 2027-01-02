package com.motogps.android

import android.Manifest
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.motogps.android.diagnostics.DiagnosticLog
import com.motogps.android.diagnostics.ReplayTraceRecorder
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.motogps.android.ble.MotoBLEManager
import com.motogps.android.location.LocationForegroundService
import com.motogps.android.ui.MotoChatDarkColorScheme
import com.motogps.android.ui.MotoChatTypography
import com.motogps.android.ui.MotoChatShapes
import com.motogps.android.ui.NavigationScreen
import com.motogps.android.viewmodel.MotoAiTestViewModel
import com.motogps.android.viewmodel.MotoAiTestViewModelFactory
import com.motogps.android.viewmodel.NavigationViewModel
import com.motogps.android.viewmodel.NavigationViewModelFactory
import com.motogps.android.viewmodel.NavigationReconnectPolicy

class MainActivity : ComponentActivity(), SensorEventListener {
    private lateinit var bleManager: MotoBLEManager
    private lateinit var sensorManager: SensorManager
    private var rotationVectorSensor: Sensor? = null
    private var accelerometerSensor: Sensor? = null
    private var magnetometerSensor: Sensor? = null

    private val gravity = FloatArray(3)
    private val geomagnetic = FloatArray(3)
    private var hasGravity = false
    private var hasGeomagnetic = false

    private var lastSentHeading = -1f
    private var lastSentHeadingTime = 0L
    private var lastBackPressTime = 0L
    private val rotationMatrix = FloatArray(9)
    private val inclinationMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)
    private var displayProfileSupported by mutableStateOf(false)
    private var displayIsolationSupported by mutableStateOf(false)
    private var stationaryBenchSupported by mutableStateOf(false)
    private var dualCoreSupported by mutableStateOf(false)
    private var autoBenchmarkSupported by mutableStateOf(false)
    private var displayProfileStatus by mutableStateOf("Profilo non verificato")
    private var displayProfileMetrics by mutableStateOf("")
    private var displayProfileKey = -1
    private var diagnosticMode by mutableStateOf(0)
    private var renderModeRequested by mutableStateOf(0)
    private var replayRecording by mutableStateOf(ReplayTraceRecorder.isRecording())
    private val diagnosticTimeoutHandler = Handler(Looper.getMainLooper())
    private var requestedDiagnosticMode = 0
    private val diagnosticRefresh = object : Runnable {
        override fun run() {
            if (!replayRecording || requestedDiagnosticMode == 0) return
            if (bleManager.setDiagnosticMode(requestedDiagnosticMode)) {
                diagnosticMode = requestedDiagnosticMode
                DiagnosticLog.event("ESP32_DIAG_REFRESH",
                    "mode=$requestedDiagnosticMode")
                // Firmware logging is capped at ~60 minutes. Renew it early.
                diagnosticTimeoutHandler.postDelayed(this, 45L * 60L * 1000L)
            } else {
                diagnosticMode = 0
                // The GPS trace continues. Try again when BLE comes back.
                diagnosticTimeoutHandler.postDelayed(this, 60_000L)
            }
        }
    }

    /** Start/stop GPS replay independently; include ESP32 events if available. */
    private fun setCompleteDiagnosticMode(mode: Int) {
        if (mode == 0) {
            ReplayTraceRecorder.stop()
            replayRecording = false
            bleManager.setDiagnosticMode(0)
            diagnosticMode = 0
            requestedDiagnosticMode = 0
            diagnosticTimeoutHandler.removeCallbacks(diagnosticRefresh)
            DiagnosticLog.event("FULL_DIAGNOSTICS", "stopped")
            return
        }
        if (mode !in 1..2) return
        try {
            ReplayTraceRecorder.start(this)
            replayRecording = ReplayTraceRecorder.isRecording()
            requestedDiagnosticMode = mode
            // No BLE dependency for local capture. Reconnect callback can
            // enable the requested device level during this same session.
            val deviceStarted = bleManager.setDiagnosticMode(mode)
            diagnosticMode = if (deviceStarted) mode else 0
            diagnosticTimeoutHandler.removeCallbacks(diagnosticRefresh)
            diagnosticTimeoutHandler.postDelayed(diagnosticRefresh,
                if (deviceStarted) 45L * 60L * 1000L else 60_000L)
            DiagnosticLog.event("FULL_DIAGNOSTICS",
                "started mode=$mode esp32=$deviceStarted")
        } catch (e: Exception) {
            bleManager.setDiagnosticMode(0)
            ReplayTraceRecorder.stop()
            replayRecording = false
            diagnosticMode = 0
            requestedDiagnosticMode = 0
            Toast.makeText(this, "Diagnostica non avviata: ${e.message}",
                Toast.LENGTH_LONG).show()
        }
    }

    private fun exportDiagnostics(androidOnly: Boolean = false) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val file = if (androidOnly) {
                    // Local rolling logs are always recorded. No GPS replay
                    // or BLE session is required or stopped by this export.
                    DiagnosticLog.exportZip(androidOnly = true)
                } else {
                    // Freeze both streams before exporting a consistent snapshot.
                    withContext(Dispatchers.Main) { setCompleteDiagnosticMode(0) }
                    DiagnosticLog.exportCompleteZip(this@MainActivity)
                }
                val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.diagnostics", file)
                withContext(Dispatchers.Main) {
                    if (!isFinishing && !isDestroyed) {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "application/zip"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(Intent.createChooser(send, "Esporta diagnostica Moto GPS"))
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    if (!isFinishing && !isDestroyed) {
                        Toast.makeText(this@MainActivity, "Esportazione non riuscita: ${e.message}",
                            Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private val viewModel: NavigationViewModel by viewModels {
        // Keep the same BLE manager as the retained ViewModel across rotation.
        NavigationViewModelFactory(applicationContext)
    }

    private val aiTestViewModel: MotoAiTestViewModel by viewModels {
        MotoAiTestViewModelFactory(applicationContext)
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun hasBlePermissions(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_ADMIN) == PackageManager.PERMISSION_GRANTED
        }

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        val locationGranted = hasLocationPermission()
        val bleGranted = hasBlePermissions()
        if (locationGranted) {
            startLocationUpdates()
        }
        if (bleGranted && !bleManager.hasActiveConnectionOrScan()) {
            bleManager.startScan()
        }
        if (!locationGranted || !bleGranted) {
            val missing = buildList {
                if (!locationGranted) add("GPS")
                if (!bleGranted) add("Bluetooth")
            }.joinToString(" e ")
            Toast.makeText(this, "Permessi $missing non concessi: alcune funzioni sono limitate", Toast.LENGTH_LONG).show()
        }
    }

    private val importElevationLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importElevation(this, uri)
    }

    private val importTouristLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importTouristIndex(this, uri)
    }

    private val importSpeedPackLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importSpeedPack(this, uri)
    }

    private val importRoadIndexLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importRoadDnaIndex(this, uri)
    }

    private val importUnifiedPackLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importUnifiedOfflinePack(this, uri)
    }

    private val importOsmPackLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importOsmRoadPack(this, uri)
    }

    private val importPhotonLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importPhotonIndex(this, uri)
    }

    private val importValhallaGraphLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importValhallaGraph(this, uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DiagnosticLog.event("ACTIVITY_SCREEN",
            "create orientation=${resources.configuration.orientation} restored=${savedInstanceState != null}")
        // One-way upgrade: retire the previous model without touching any navigation data.
        lifecycleScope.launch(Dispatchers.IO) {
            com.motogps.android.ai.LegacyModelCleanup.run(applicationContext)
        }

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager

        rotationVectorSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (rotationVectorSensor == null) {
            accelerometerSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            magnetometerSensor = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
        }

        bleManager = viewModel.bleManager.apply {
            onConnectionStateChange = { state ->
                DiagnosticLog.event("BLE_LINK", state)
                viewModel.setConnectionState(state)
                displayProfileMetrics = ""
                displayProfileKey = -1
                displayProfileSupported = NavigationReconnectPolicy.isReady(state) &&
                    bleManager.supportsDisplayProfile()
                displayIsolationSupported = displayProfileSupported && bleManager.supportsDisplayIsolation()
                stationaryBenchSupported = displayProfileSupported && bleManager.supportsStationaryBench()
                dualCoreSupported = displayProfileSupported && bleManager.supportsDualCore()
                autoBenchmarkSupported = displayProfileSupported && bleManager.supportsAutoBenchmark()
                if (displayProfileSupported) {
                    displayProfileStatus = "Verifica profilo in corso"
                    bleManager.requestDisplayProfile()
                } else {
                    displayProfileStatus = "In attesa di ESP32 compatibile"
                }
                if (!NavigationReconnectPolicy.isReady(state)) {
                    diagnosticTimeoutHandler.removeCallbacks(diagnosticRefresh)
                    diagnosticMode = 0
                } else if (replayRecording && requestedDiagnosticMode != 0) {
                    diagnosticTimeoutHandler.removeCallbacks(diagnosticRefresh)
                    diagnosticTimeoutHandler.post(diagnosticRefresh)
                }
            }
            onDeviceCommandReceived = { command ->
                if (command.kind == com.motogps.android.jni.MotoBLEProtocolCodec.COMMAND_DISPLAY_STATUS &&
                    com.motogps.android.jni.MotoBLEProtocolCodec.validDisplayProfile(command.x, command.y, command.page)) {
                    val paced = (command.y and 2) != 0
                    val early = (command.y and 1) != 0
                    val core1 = (command.y and 4) != 0
                    val teOff = (command.y and 8) != 0
                    val stationaryBench = (command.y and 16) != 0
                    val dualCore = (command.y and 32) != 0
                    val fineDirtyTiles = (command.y and 64) != 0
                    val compactDirtyTiles = (command.y and 128) != 0
                    val autoBenchmark = (command.y and 256) != 0
                    displayProfileKey = command.x * 2 + (command.y and 1) +
                        (if (paced) 256 else 0) + (if (core1) 512 else 0) + (if (teOff) 1024 else 0) + (if (stationaryBench) 2048 else 0) + (if (dualCore) 4096 else 0) + (if (fineDirtyTiles) 8192 else 0) + (if (compactDirtyTiles) 16384 else 0) + (if (autoBenchmark) 32768 else 0)
                    displayProfileStatus = "${command.x} MHz richiesti · " +
                        (if (teOff) "TE OFF" else if (early) "TE inizio VBlank" else "TE fine VBlank") +
                        (if (paced) " · 2 TE" else " · cadenza originale") +
                        (if (dualCore) " · Dual Core (LVGL1 / NAV0)" else if (core1) " · CPU1" else " · CPU auto") +
                        (if (autoBenchmark) " · BENCHMARK AUTO" else if (stationaryBench) " · TEST DA FERMO" else "") +
                        (if (compactDirtyTiles) " · Dirty 8×8 compatta" else if (fineDirtyTiles) " · Dirty 8×8" else " · Dirty 4×4")
                    DiagnosticLog.event("DISPLAY_PROFILE", "confirmed_mhz=${command.x} early_te=$early paced=$paced core1=$core1 te_off=$teOff stationary_bench=$stationaryBench dual_core=$dualCore fine_dirty_tiles=$fineDirtyTiles compact_dirty_tiles=$compactDirtyTiles auto_benchmark=$autoBenchmark uptime_ms=${command.eventTimeMs}")
                } else {
                    viewModel.handleDeviceCommand(command)
                }
            }
            onDiagnosticBatchReceived = { records ->
                DiagnosticLog.esp32Batch(records)
                val sample = records.lastOrNull { it.event == 8 && it.values.size == 5 }
                if (sample != null) {
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed && sample.values[0] == displayProfileKey) {
                            displayProfileMetrics = java.lang.String.format(java.util.Locale.ITALY,
                                "%.1f FPS · render %.1f / %.1f ms medio/max",
                                sample.values[1] / 1000.0, sample.values[2] / 1000.0,
                                sample.values[3] / 1000.0)
                        }
                    }
                }
            }
            onConnectionError = { errorMsg ->
                DiagnosticLog.event("BLE_ERROR", errorMsg)
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        Toast.makeText(this@MainActivity, errorMsg, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }

        viewModel.loadRoutePreferences(this)
        displayProfileSupported = bleManager.supportsDisplayProfile()
        displayIsolationSupported = bleManager.supportsDisplayIsolation()
        stationaryBenchSupported = bleManager.supportsStationaryBench()
        dualCoreSupported = bleManager.supportsDualCore()
        autoBenchmarkSupported = bleManager.supportsAutoBenchmark()
        renderModeRequested = bleManager.renderModeRequested()
        if (displayProfileSupported) bleManager.requestDisplayProfile()
        viewModel.loadSpeedPackDiagnostic(this)
        viewModel.loadSavedCircularTours(this)
        viewModel.loadTourSession(this)

        // BLE must exist before the foreground GPS service can initialize the
        // ViewModel through its first location update on an already-running app.
        lifecycleScope.launch {
            LocationForegroundService.locationFlow.collect { location ->
                if (!isFinishing && !isDestroyed) {
                    viewModel.updateDeviceLocation(location, context = this@MainActivity)
                }
            }
        }


        // Double-tap Back button to exit
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val routePreview = viewModel.routePreview.value
                if (routePreview != null) {
                    viewModel.clearRoutePreview()
                } else {
                    val now = System.currentTimeMillis()
                    if (now - lastBackPressTime < 2000) {
                        finish()
                    } else {
                        lastBackPressTime = now
                        Toast.makeText(this@MainActivity, "Premi ancora per uscire", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        })

        aiTestViewModel.bindShadowPreferences(viewModel.defaultRoutePreferences)
        setContent {
            var coffeeTimeoutMinutes by remember {
                mutableStateOf(bleManager.getCoffeeTimeoutMinutes())
            }
            val connectionState = viewModel.connectionState.collectAsState().value
            val isLoading = viewModel.isLoading.collectAsState().value
            val searchResults = viewModel.searchResults.collectAsState().value
            val errorMessage = viewModel.errorMessage.collectAsState().value
            val routePreview = viewModel.routePreview.collectAsState().value
            val routeOptions = viewModel.routeOptions.collectAsState().value
            val routeWaypoints = viewModel.routeWaypoints.collectAsState().value
            val pausedTour = viewModel.pausedTour.collectAsState().value
            val circularMandatoryStops = viewModel.circularMandatoryStops.collectAsState().value
            val savedCircularTours = viewModel.savedCircularTours.collectAsState().value
            val nextWaypointToSkip = viewModel.nextWaypointToSkip.collectAsState().value
            val activeRouteOverview = viewModel.activeRouteOverview.collectAsState().value
            val activeItineraryDraft = viewModel.activeItineraryDraft.collectAsState().value
            val activeItineraryBusy = viewModel.activeItineraryBusy.collectAsState().value
            val activeItineraryError = viewModel.activeItineraryError.collectAsState().value
            val smartStops = viewModel.smartStops.collectAsState().value
            val waypointSearchResults = viewModel.waypointSearchResults.collectAsState().value
            val waypointSearching = viewModel.waypointSearching.collectAsState().value
            val waypointSearchError = viewModel.waypointSearchError.collectAsState().value
            val routingSource = viewModel.routingSource.collectAsState().value
            val routePreviewError = viewModel.routePreviewError.collectAsState().value
            val routeAccessIssue = viewModel.routeAccessIssue.collectAsState().value
            val routePreferences = viewModel.routePreferences.collectAsState().value
            val defaultRoutePreferences = viewModel.defaultRoutePreferences.collectAsState().value
            val selectedRouteIndex = viewModel.selectedRouteIndex.collectAsState().value
            val previewElevation = viewModel.routePreviewElevation.collectAsState().value
            val previewElevationLoading =
                viewModel.routePreviewElevationLoading.collectAsState().value
            val roadDnaSummary = viewModel.roadDnaSummary.collectAsState().value
            val roadDnaLoading = viewModel.roadDnaLoading.collectAsState().value
            val roadDnaError = viewModel.roadDnaError.collectAsState().value
            val roadDnaOnline = viewModel.roadDnaOnline.collectAsState().value
            val roadDnaOnlineLoading = viewModel.roadDnaOnlineLoading.collectAsState().value
            val roadDnaOnlineError = viewModel.roadDnaOnlineError.collectAsState().value
            val roadDnaZoneFocus = viewModel.roadDnaZoneFocus.collectAsState().value
            val roadDnaNearbyCenter = viewModel.roadDnaNearbyCenter.collectAsState().value
            val roadDnaZoneOffline =
                viewModel.roadDnaZoneOffline.collectAsState().value
            val roadDnaZone = viewModel.roadDnaZone.collectAsState().value
            val roadDnaZoneLoading = viewModel.roadDnaZoneLoading.collectAsState().value
            val roadDnaZoneError = viewModel.roadDnaZoneError.collectAsState().value
            val roadDnaAreaAccesses =
                viewModel.roadDnaAreaAccesses.collectAsState().value
            val roadDnaAreaAccessLoading =
                viewModel.roadDnaAreaAccessLoading.collectAsState().value
            val roadDnaAreaAccessError =
                viewModel.roadDnaAreaAccessError.collectAsState().value
            val roadDnaDetails = viewModel.roadDnaDetails.collectAsState().value
            val roadDnaDetailsLoading = viewModel.roadDnaDetailsLoading.collectAsState().value
            val geoapifyConfigured = viewModel.geoapifyConfigured.collectAsState().value
            val opentripmapConfigured = viewModel.opentripmapConfigured.collectAsState().value
            val roadDnaKeyStatus = viewModel.roadDnaKeyStatus.collectAsState().value
            val roadDnaKeyBusy = viewModel.roadDnaKeyBusy.collectAsState().value
            val isNavigating = viewModel.isNavigating.collectAsState().value
            val freeNavigation = viewModel.freeNavigation.collectAsState().value
            val hasArrived = viewModel.hasArrived.collectAsState().value
            val currentLocation = viewModel.currentLocation.collectAsState().value
            val downloadStatus = viewModel.downloadStatus.collectAsState().value
            val downloadProgress = viewModel.downloadProgress.collectAsState().value
            val isDownloadingMap = viewModel.isDownloadingMap.collectAsState().value
            val photonInstalledBytes = viewModel.photonInstalledBytes.collectAsState().value
            val roadDnaInstalledBytes = viewModel.roadDnaInstalledBytes.collectAsState().value
            val speedPackBytes = viewModel.speedPackBytes.collectAsState().value
            val speedPackDiagnostic = viewModel.speedPackDiagnostic.collectAsState().value
            val speedPackDeviceEnabled = viewModel.speedPackDeviceEnabled.collectAsState().value
            val speedPackDiagnosticStatus = viewModel.speedPackDiagnosticStatus.collectAsState().value
            val speedPackPreview = viewModel.speedPackPreview.collectAsState().value
            val roadIndexBytes = viewModel.roadIndexBytes.collectAsState().value
            val elevationInstalledBytes = viewModel.elevationInstalledBytes.collectAsState().value
            val photonImporting = viewModel.photonImporting.collectAsState().value
            val photonStatus = viewModel.photonStatus.collectAsState().value
            val valhallaInstalledBytes = viewModel.valhallaInstalledBytes.collectAsState().value
            val valhallaImporting = viewModel.valhallaImporting.collectAsState().value
            val valhallaStatus = viewModel.valhallaStatus.collectAsState().value
            val aiTestUiState = aiTestViewModel.uiState.collectAsState().value

            LaunchedEffect(viewModel, aiTestViewModel) {
                viewModel.voiceLocation.collect { fix ->
                    if (fix != null) aiTestViewModel.updateCurrentLocation(fix.first, fix.second)
                }
            }

            var mapsUpdateTrigger by remember { mutableStateOf(0) }
            val savedMaps = viewModel.savedMaps.collectAsState().value
            LaunchedEffect(mapsUpdateTrigger) {
                viewModel.refreshSavedMaps(this@MainActivity)
            }

            if (errorMessage != null) {
                LaunchedEffect(errorMessage) {
                    Toast.makeText(this@MainActivity, errorMessage, Toast.LENGTH_SHORT).show()
                    viewModel.clearError()
                }
            }

            MaterialTheme(
                colorScheme = MotoChatDarkColorScheme,
                typography = MotoChatTypography,
                shapes = MotoChatShapes
            ) {
                val voiceFailure = viewModel.voiceRouteError.collectAsState().value
                if (voiceFailure != null && !isNavigating) {
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = viewModel::dismissVoiceRouteError,
                        title = { androidx.compose.material3.Text("Itinerario non disponibile") },
                        text = { androidx.compose.material3.Text(voiceFailure) },
                        confirmButton = { androidx.compose.material3.TextButton(onClick = viewModel::dismissVoiceRouteError) {
                            androidx.compose.material3.Text("Chiudi")
                        } })
                }
                NavigationScreen(
                    onAiVoiceChoice = aiTestViewModel::chooseVoiceOption,
                    onExportDiagnostics = { exportDiagnostics() },
                    onExportAndroidLogs = { exportDiagnostics(androidOnly = true) },
                    displayProfileSupported = displayProfileSupported,
                    displayIsolationSupported = displayIsolationSupported,
                    stationaryBenchSupported = stationaryBenchSupported,
                    dualCoreSupported = dualCoreSupported,
                    autoBenchmarkSupported = autoBenchmarkSupported,
                    displayProfileStatus = displayProfileStatus,
                    displayProfileMetrics = displayProfileMetrics,
                    onDisplayProfileQuery = {
                        if (bleManager.requestDisplayProfile())
                            displayProfileStatus = "Verifica profilo in corso"
                    },
                    onDisplayProfileApply = { teOff, stationaryBench, autoBenchmark ->
                        if (bleManager.requestDisplayProfile(30, false, false, true, teOff, stationaryBench, true, false, false, autoBenchmark))
                            displayProfileStatus = if (autoBenchmark) "Benchmark auto richiesto · leggi seriale; riconnessione dopo il test" else "Richiesta inviata · attesa riavvio e riconnessione"
                        else displayProfileStatus = "Richiesta non inviata"
                    },
                    replayRecording = replayRecording,
                    diagnosticMode = diagnosticMode,
                    renderModeRequested = renderModeRequested,
                    onRenderModeRequested = { mode ->
                        bleManager.setRenderModeRequested(mode)
                        renderModeRequested = mode
                    },
                    onUnifiedDiagnosticModeChange = { mode -> setCompleteDiagnosticMode(mode) },
                    aiTestUiState = aiTestUiState,
                    c7RequiredStop = viewModel.c7RequiredStop.collectAsState().value,
                    onAiNluModeChange = { aiTestViewModel.setC7Enabled(it) },
                    onAiStartVoiceSheet = { contextual -> aiTestViewModel.startVoiceSheetFlow(contextual = contextual) },
                    onAiStopVoiceRecording = { aiTestViewModel.stopVoiceRecordingAndProcess() },
                    onAiDismissVoiceSheet = { aiTestViewModel.dismissVoiceSheet() },
                    onAiRetryVoiceModelInit = { contextual ->
                        aiTestViewModel.startVoiceSheetFlow(forceRetryInit = true, contextual = contextual)
                    },
                    onAiSelectPoiCandidate = { index -> aiTestViewModel.selectServicePoi(index) },
                    onAiSelectRouteComparison = { index -> aiTestViewModel.selectRouteComparisonOption(index) },
                    onAiInitialize = { aiTestViewModel.initializeModel() },
                    onAiResetSession = { aiTestViewModel.resetSession() },
                    onAiPromptChange = { prompt -> aiTestViewModel.updatePrompt(prompt) },
                    onAiSendPrompt = { aiTestViewModel.sendPrompt() },
                    onAiCancelInference = { aiTestViewModel.cancelInference() },
                    onAiRefreshModel = { aiTestViewModel.refreshModelAvailability() },
                    onAiToggleVoice = { aiTestViewModel.toggleVoiceRecording() },
                    onAiCancelVoice = { aiTestViewModel.cancelAudioRecording() },
                    onAiAudioPermissionDenied = { aiTestViewModel.onAudioPermissionDenied() },
                    onAiCheckWeather = { aiTestViewModel.checkRouteWeatherManual() },
                    onAiApplyRouteIntent = { intent, preselectedDna, selectedServicePoi, selectedComparisonOption, c7 ->
                        viewModel.applyAiRouteIntent(this@MainActivity, intent, preselectedDna, selectedServicePoi, selectedComparisonOption,c7)
                    },
                    onSearch = { query ->
                        viewModel.searchDestination(query)
                    },
                    onCircularTour = { distanceKm, orientation ->
                        viewModel.previewCircularTour(distanceKm, orientation)
                    },
                    onRoadDnaExplorer = { distanceKm, orientation, profile, useIndex ->
                        viewModel.previewRoadDnaExplorer(distanceKm, orientation, profile, useIndex)
                    },
                    onConnectRequest = {
                        checkPermissionsAndScan(forceScan = true)
                    },
                    connectionState = connectionState,
                    coffeeTimeoutMinutes = coffeeTimeoutMinutes,
                    onCoffeeTimeoutChange = { minutes ->
                        bleManager.setCoffeeTimeoutMinutes(minutes)
                        coffeeTimeoutMinutes = bleManager.getCoffeeTimeoutMinutes()
                    },
                    isLoading = isLoading,
                    searchResults = searchResults,
                    routePreview = routePreview,
                    routeOptions = routeOptions,
                    routeWaypoints = routeWaypoints,
                    pausedTour = pausedTour,
                    onPauseTour = { viewModel.pauseTour() },
                    onPreviewResumeTour = { viewModel.previewResumeTour() },
                    onDiscardPausedTour = { viewModel.discardPausedTour() },
                    circularMandatoryStops = circularMandatoryStops,
                    savedCircularTours = savedCircularTours,
                    onSaveCircularTour = { title -> viewModel.saveCurrentCircularTour(this@MainActivity, title) },
                    onOpenSavedCircularTour = { tour, fromCurrent -> viewModel.openSavedCircularTour(tour, fromCurrent) },
                    onDeleteSavedCircularTour = { id -> viewModel.removeSavedCircularTour(this@MainActivity, id) },
                    onAddCircularMandatoryStop = { viewModel.addCircularMandatoryStop(it) },
                    onRemoveCircularMandatoryStop = { viewModel.removeCircularMandatoryStop(it) },
                    onMoveCircularMandatoryStop = { idx, dir -> viewModel.moveCircularMandatoryStop(idx, dir) },
                    nextWaypointToSkip = nextWaypointToSkip,
                    onSkipNextWaypoint = { viewModel.skipNextWaypoint() },
                    activeRouteOverview = activeRouteOverview,
                    activeItineraryDraft = activeItineraryDraft,
                    activeItineraryBusy = activeItineraryBusy,
                    activeItineraryError = activeItineraryError,
                    onOpenActiveItinerary = { viewModel.openActiveItinerary() },
                    onCloseActiveItinerary = { viewModel.closeActiveItinerary() },
                    onAddActiveWaypoint = { viewModel.addActiveWaypoint(it) },
                    onRemoveActiveWaypoint = { viewModel.removeActiveWaypoint(it) },
                    onMoveActiveWaypoint = { index, direction -> viewModel.moveActiveWaypoint(index, direction) },
                    onReplaceActiveDestination = { viewModel.replaceActiveDestination(it) },
                    onApplyActiveItinerary = { viewModel.applyActiveItinerary() },
                    smartStops = smartStops,
                    onSmartStopSearch = { viewModel.searchSmartStops(it) },
                    onSmartStopSelect = { viewModel.selectSmartStop(it) },
                    onSmartStopCancel = { viewModel.cancelSmartStops() },
                    waypointSearchResults = waypointSearchResults,
                    waypointSearching = waypointSearching,
                    waypointSearchError = waypointSearchError,
                    onSearchWaypoint = { viewModel.searchWaypoint(it) },
                    onAddWaypoint = { viewModel.addRouteWaypoint(it) },
                    onRemoveWaypoint = { viewModel.removeRouteWaypoint(it) },
                    onMoveWaypoint = { index, offset ->
                        viewModel.moveRouteWaypoint(index, offset)
                    },
                    routingSource = routingSource,
                    routePreviewError = routePreviewError,
                    routeAccessIssue = routeAccessIssue,
                    onSearchRouteAccesses = { viewModel.searchRouteAccesses() },
                    onConfirmRouteAccess = { roadside, access ->
                        viewModel.confirmRouteAccess(roadside, access)
                    },
                    routePreferences = routePreferences,
                    defaultRoutePreferences = defaultRoutePreferences,
                    onRoutePreferencesChange = {
                        viewModel.updateRoutePreferences(this@MainActivity, it)
                    },
                    selectedRouteIndex = selectedRouteIndex,
                    previewElevation = previewElevation,
                    previewElevationLoading = previewElevationLoading,
                    onPreviewElevationRequest = {
                        viewModel.requestRoutePreviewElevation()
                    },
                    roadDnaSummary = roadDnaSummary,
                    roadDnaLoading = roadDnaLoading,
                    roadDnaError = roadDnaError,
                    onRoadDnaAnalyze = { viewModel.analyzeSelectedRoadDna() },
                    roadDnaOnline = roadDnaOnline,
                    roadDnaOnlineLoading = roadDnaOnlineLoading,
                    roadDnaOnlineError = roadDnaOnlineError,
                    roadDnaDetails = roadDnaDetails,
                    roadDnaDetailsLoading = roadDnaDetailsLoading,
                    onRoadDnaOnlineSearch = { categoryId ->
                        viewModel.searchRoadDnaOnline(categoryId)
                    },
                    onRoadDnaDetails = { viewModel.loadRoadDnaDetails(it) },
                    roadDnaZoneFocus = roadDnaZoneFocus,
                    roadDnaNearbyCenter = roadDnaNearbyCenter,
                    roadDnaZone = roadDnaZone,
                    roadDnaZoneOffline = roadDnaZoneOffline,
                    roadDnaZoneLoading = roadDnaZoneLoading,
                    roadDnaZoneError = roadDnaZoneError,
                    onTouristZoneSearch = { center, radius, category, trip ->
                        if (center == null) viewModel.searchRoadDnaAroundMe(radius, category, trip)
                        else viewModel.searchRoadDnaZone(center.first, center.second, radius, category, trip)
                    },
                    onRoadDnaZoneSearch = { lat, lon, radius, category ->
                        viewModel.searchRoadDnaZone(lat, lon, radius, category)
                    },
                    onRoadDnaZoneClear = { viewModel.clearRoadDnaZone() },
                    onRoadDnaNearbySearch = { radius, category ->
                        viewModel.searchRoadDnaAroundMe(radius, category)
                    },
                    roadDnaAreaAccesses = roadDnaAreaAccesses,
                    roadDnaAreaAccessLoading = roadDnaAreaAccessLoading,
                    roadDnaAreaAccessError = roadDnaAreaAccessError,
                    onRoadDnaAreaAccessSearch = {
                        viewModel.searchRoadDnaAreaAccesses(it)
                    },
                    onRoadDnaAreaAccessClear = {
                        viewModel.clearRoadDnaAreaAccesses()
                    },
                    geoapifyConfigured = geoapifyConfigured,
                    opentripmapConfigured = opentripmapConfigured,
                    roadDnaKeyStatus = roadDnaKeyStatus,
                    roadDnaKeyBusy = roadDnaKeyBusy,
                    onSaveRoadDnaKey = { provider, value ->
                        viewModel.saveRoadDnaKey(provider, value)
                    },
                    onDeleteRoadDnaKey = { viewModel.deleteRoadDnaKey(it) },
                    onTestRoadDnaKey = { viewModel.testRoadDnaKey(it) },
                    isNavigating = isNavigating,
                    hasArrived = hasArrived,
                    localRenderFrame = viewModel.localRenderFrame,
                    freeNavigation = freeNavigation,
                    freeRenderFrame = viewModel.freeRenderFrame,
                    onStartFreeNavigation = { viewModel.startFreeNavigation(this@MainActivity) },
                    onStopFreeNavigation = { viewModel.stopFreeNavigation() },
                    onDownloadFreeArea = { viewModel.downloadOpenFreeMapFreeArea(this@MainActivity) },
                    currentLocation = currentLocation,
                    savedMaps = savedMaps,
                    onRouteOptionSelect = { index ->
                        viewModel.selectRouteOption(index)
                    },
                    onRouteSelected = { place ->
                        viewModel.previewRoute(place)
                    },
                    onStartNavigation = { place ->
                        viewModel.startNavigation(place)
                    },
                    onCorridorTileCount = {
                        viewModel.corridorTileCount(this@MainActivity)
                    },
                    onDownloadCorridor = {
                        viewModel.downloadOpenFreeMapCorridor(this@MainActivity)
                    },
                    onStopNavigation = {
                        viewModel.stopNavigation()
                    },
                    onBackToSearch = {
                        viewModel.clearRoutePreview()
                    },
                    onImportUnifiedPack = {
                        importUnifiedPackLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                    },
                    onImportOsmPack = {
                        importOsmPackLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                    },
                    onDeleteOpenFreeMap = { fileName ->
                        viewModel.deleteOpenFreeMapCache(this@MainActivity,fileName)
                    },
                    onDeleteMap = { fileName ->
                        viewModel.deleteSavedMap(this@MainActivity, fileName)
                        mapsUpdateTrigger++
                    },
                    downloadStatus = downloadStatus,
                    downloadProgress = downloadProgress,
                    isDownloadingMap = isDownloadingMap,
                    photonInstalledBytes = photonInstalledBytes,
                    roadDnaInstalledBytes = roadDnaInstalledBytes,
                    speedPackBytes = speedPackBytes,
                    speedPackDiagnostic = speedPackDiagnostic,
                    speedPackDeviceEnabled = speedPackDeviceEnabled,
                    onSpeedPackDeviceEnabledChange = { viewModel.setSpeedPackDeviceEnabled(this@MainActivity,it) },
                    speedPackDiagnosticStatus = speedPackDiagnosticStatus,
                    speedPackPreview = speedPackPreview,
                    onSpeedPackPreviewAnalyze = { viewModel.analyzeSelectedSpeedPack() },
                    onSpeedPackDiagnosticChange = { viewModel.setSpeedPackDiagnostic(this@MainActivity, it) },
                    onImportSpeedPack = { importSpeedPackLauncher.launch(arrayOf("*/*")) },
                    roadIndexBytes = roadIndexBytes,
                    onImportRoadIndex = { importRoadIndexLauncher.launch(arrayOf("*/*")) },
                    elevationInstalledBytes = elevationInstalledBytes,
                    onImportElevation = { importElevationLauncher.launch(arrayOf("application/zip", "*/*")) },
                    onImportTourist = { importTouristLauncher.launch(arrayOf("*/*")) },
                    photonImporting = photonImporting,
                    photonStatus = photonStatus,
                    onImportPhoton = {
                        importPhotonLauncher.launch(arrayOf(
                            "application/x-sqlite3", "application/octet-stream", "*/*"
                        ))
                    },
                    onDeletePhoton = { viewModel.deletePhotonIndex(this@MainActivity) },
                    valhallaInstalledBytes = valhallaInstalledBytes,
                    valhallaImporting = valhallaImporting,
                    valhallaStatus = valhallaStatus,
                    onImportValhalla = {
                        importValhallaGraphLauncher.launch(
                            arrayOf("application/zstd", "application/x-zstd", "application/x-tar", "application/octet-stream", "*/*")
                        )
                    },
                    onCancelValhalla = { viewModel.cancelValhallaImport() },
                    onDeleteValhalla = { viewModel.deleteValhallaGraph(this@MainActivity) },
                    onCancelDownload = {
                        viewModel.cancelMapDownload()
                    },
                    onRefreshMaps = {
                        viewModel.refreshSavedMaps(this@MainActivity)
                    }
                )
            }
        }

        checkPermissionsAndScan()
    }

    private fun checkPermissionsAndScan(forceScan: Boolean = false) {
        val permissions = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions.add(Manifest.permission.BLUETOOTH_SCAN)
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            permissions.add(Manifest.permission.BLUETOOTH)
            permissions.add(Manifest.permission.BLUETOOTH_ADMIN)
        }

        val missingPermissions = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (hasLocationPermission()) {
            startLocationUpdates()
        }
        if (hasBlePermissions() && (forceScan || !bleManager.hasActiveConnectionOrScan())) {
            bleManager.startScan()
        }
        if (missingPermissions.isNotEmpty()) {
            requestPermissionLauncher.launch(missingPermissions.toTypedArray())
        }
    }

    private fun startLocationUpdates() {
        // Only the foreground service registers with LocationManager. The
        // Activity previously registered a SECOND GPS+network listener, so
        // competing callbacks could overwrite a good GPS fix with a coarse
        // network fix and teleport the ESP32 map origin for ~3 seconds.
        val serviceIntent = Intent(this, LocationForegroundService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }
    }

    override fun onDestroy() {
        DiagnosticLog.event("ACTIVITY_SCREEN",
            "destroy config_change=$isChangingConfigurations finishing=$isFinishing")
        val vm = viewModel
        bleManager.onConnectionError = null
        // The ViewModel owns BLE across rotation; keep logging without retaining UI.
        bleManager.onDiagnosticBatchReceived = { records -> DiagnosticLog.esp32Batch(records) }
        bleManager.onConnectionStateChange = { state ->
            DiagnosticLog.event("BLE_LINK", state)
            vm.setConnectionState(state)
        }
        bleManager.onDeviceCommandReceived = { command -> vm.handleDeviceCommand(command) }
        diagnosticTimeoutHandler.removeCallbacks(diagnosticRefresh)
        if (isFinishing) {
            stopService(Intent(this, LocationForegroundService::class.java))
        }
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        viewModel.setFreeMapForeground(true)
        registerSensors()
    }

    override fun onPause() {
        viewModel.setFreeMapForeground(false)
        super.onPause()
        unregisterSensors()
    }

    private fun registerSensors() {
        rotationVectorSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        } ?: run {
            accelerometerSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
            magnetometerSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        }
    }

    private fun unregisterSensors() {
        sensorManager.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null) return
        var azimuthDeg: Float? = null

        if (event.sensor.type == Sensor.TYPE_ROTATION_VECTOR) {
            SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
            SensorManager.getOrientation(rotationMatrix, orientationAngles)
            val azimuthRad = orientationAngles[0]
            azimuthDeg = ((Math.toDegrees(azimuthRad.toDouble()).toFloat() % 360f) + 360f) % 360f
        } else if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            System.arraycopy(event.values, 0, gravity, 0, 3)
            hasGravity = true
        } else if (event.sensor.type == Sensor.TYPE_MAGNETIC_FIELD) {
            System.arraycopy(event.values, 0, geomagnetic, 0, 3)
            hasGeomagnetic = true
        }

        if (azimuthDeg == null && hasGravity && hasGeomagnetic) {
            if (SensorManager.getRotationMatrix(rotationMatrix, inclinationMatrix, gravity, geomagnetic)) {
                SensorManager.getOrientation(rotationMatrix, orientationAngles)
                val azimuthRad = orientationAngles[0]
                azimuthDeg = ((Math.toDegrees(azimuthRad.toDouble()).toFloat() % 360f) + 360f) % 360f
            }
        }

        if (azimuthDeg != null) {
            val now = System.currentTimeMillis()
            val deltaDeg = if (lastSentHeading < 0f) 360f else kotlin.math.abs(((azimuthDeg - lastSentHeading + 540f) % 360f) - 180f)
            if (deltaDeg >= 1.5f || now - lastSentHeadingTime >= 150L) {
                lastSentHeading = azimuthDeg
                lastSentHeadingTime = now
                viewModel.updateDeviceHeading(azimuthDeg)
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
