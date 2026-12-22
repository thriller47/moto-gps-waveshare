package com.motogps.android.location

import android.annotation.SuppressLint
import android.Manifest
import android.content.pm.PackageManager
import com.motogps.android.diagnostics.DiagnosticLog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

open class LocationForegroundService : Service(), LocationListener {
    companion object {
        const val CHANNEL_ID = "MotoGPS_Location_Channel"
        const val NOTIFICATION_ID = 1001

        private val _locationFlow = MutableSharedFlow<Location>(
            replay = 1,
            extraBufferCapacity = 64,
            onBufferOverflow = BufferOverflow.DROP_OLDEST
        )
        val locationFlow: SharedFlow<Location> = _locationFlow.asSharedFlow()

        var onLocationUpdate: ((Location) -> Unit)? = null
    }

    // Request high-rate real GNSS fixes; Android may deliver fewer if the chip cannot.
    private val gpsIntervalMs = 200L
    private val networkFallbackIntervalMs = 1000L
    private var locationManager: LocationManager? = null
    private var hasGpsFix = false
    private var lastGpsFixTime = 0L

    // Owned by this service instance. Lifecycle and location callbacks run on the main looper.
    private val registered = mutableSetOf<String>()
    private var seeded = false
    private var fineAccess: Boolean? = null
    private var destroyed = false

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        try {
            createNotificationChannel()
        } catch (_: Exception) {}
    }

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Moto GPS")
                .setContentText("Servizio di localizzazione attivo")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                    )
                } catch (e: SecurityException) {
                    Log.w("LocationForegroundService", "SecurityException starting foreground with CONNECTED_DEVICE; falling back to LOCATION", e)
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                    )
                }
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            // Stop cleanly on real Android foreground-service restrictions (API 31+
            // background start denial or denied LOCATION foreground permission),
            // while keeping stubbed JVM unit tests working without Robolectric.
            if (e is SecurityException ||
                e.javaClass.name == "android.app.ForegroundServiceStartNotAllowedException") {
                Log.e("LocationForegroundService", "Foreground service start denied; stopping cleanly", e)
                stopSelf()
                return START_NOT_STICKY
            }
            Log.e("LocationForegroundService", "Failed to start foreground service", e)
        }

        startLocationUpdates()
        return START_STICKY
    }

    private fun dispatchLocation(location: Location) {
        _locationFlow.tryEmit(location)
        onLocationUpdate?.invoke(location)
    }

    private fun trace(action: String) {
        DiagnosticLog.event("GPS_LISTENERS", "$action gps=${LocationManager.GPS_PROVIDER in registered} net=${LocationManager.NETWORK_PROVIDER in registered}")
    }

    private fun detach(reason: String) {
        if (registered.isNotEmpty()) {
            try {
                locationManager?.removeUpdates(this)
            } catch (e: Exception) {
                trace("detach_failed type=${e.javaClass.simpleName}")
            }
        }
        registered.clear()
        hasGpsFix = false
        seeded = false
        trace(reason)
    }

    @SuppressLint("MissingPermission")
    private fun register(mgr: LocationManager, provider: String, enabledCallback: Boolean = false) {
        if (destroyed || provider in registered) return
        val gps = provider == LocationManager.GPS_PROVIDER
        if (!gps && provider != LocationManager.NETWORK_PROVIDER) return
        try {
            // Subscribe also when temporarily disabled so the next enable is observable.
            if (!enabledCallback && !mgr.isProviderEnabled(provider) && provider !in mgr.allProviders.orEmpty()) return
            mgr.requestLocationUpdates(provider, if (gps) gpsIntervalMs else networkFallbackIntervalMs,
                if (gps) 0f else 1f, this)
            registered.add(provider)
            trace("register provider=$provider")
        } catch (e: Exception) {
            // A network registration failure must not tear down GPS, or vice versa.
            trace("register_failed provider=$provider type=${e.javaClass.simpleName}")
            Log.w("LocationForegroundService", "Failed to register $provider", e)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        if (destroyed) return
        val mgr = locationManager ?: (getSystemService(Context.LOCATION_SERVICE) as? LocationManager)
            ?.also { locationManager = it } ?: return
        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            detach("permission_denied")
            fineAccess = null
            return
        }
        if (fineAccess != null && fineAccess != fine) detach("permission_changed")
        fineAccess = fine
        if (!seeded) {
            val gps = runCatching { mgr.getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull()
            val net = runCatching { mgr.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) }.getOrNull()
            selectBestLocation(gps,net)?.let { last ->
                if (last.provider == LocationManager.GPS_PROVIDER) {
                    val ageMs = (currentElapsedRealtimeNanos() - last.elapsedRealtimeNanos) / 1_000_000L
                    if (ageMs in 0 until 5_000L) {
                        hasGpsFix = true
                        lastGpsFixTime = currentElapsedRealtime()
                    }
                }
                try { dispatchLocation(last) } catch (e: Exception) {
                    trace("seed_failed type=${e.javaClass.simpleName}")
                }
            }
            seeded = true
        }
        if (registered.isNotEmpty()) trace("reuse")
        register(mgr, LocationManager.GPS_PROVIDER)
        register(mgr, LocationManager.NETWORK_PROVIDER)
    }

    private fun selectBestLocation(gps: Location?, net: Location?): Location? {
        if (gps == null) return net
        if (net == null) return gps
        val gpsNs = gps.elapsedRealtimeNanos
        val netNs = net.elapsedRealtimeNanos
        val timeDiffMs = if (gpsNs > 0L && netNs > 0L) {
            (netNs - gpsNs) / 1_000_000L
        } else {
            net.time - gps.time
        }
        // Prefer GPS unless network is significantly fresher and GPS is stale (> 60s)
        if (timeDiffMs > 60_000L) {
            return net
        }
        if (gps.hasAccuracy() && net.hasAccuracy() && gps.accuracy <= net.accuracy) {
            return gps
        }
        return if (gps.time >= net.time) gps else net
    }

    override fun onLocationChanged(location: Location) {
        if (destroyed) return
        if (location.provider == LocationManager.GPS_PROVIDER) {
            hasGpsFix = true
            lastGpsFixTime = currentElapsedRealtime()
            dispatchLocation(location)
        } else {
            // Only use network fallback if no GPS fix received in the last 5 seconds.
            val now = currentElapsedRealtime()
            if (!hasGpsFix || now - lastGpsFixTime > 5_000L) {
                dispatchLocation(location)
            }
        }
    }

    protected open fun currentElapsedRealtime(): Long = SystemClock.elapsedRealtime()
    protected open fun currentElapsedRealtimeNanos(): Long = SystemClock.elapsedRealtimeNanos()

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderEnabled(provider: String) {
        if (destroyed) return
        trace("enabled provider=$provider")
        locationManager?.let { register(it, provider, enabledCallback = true) }
    }

    override fun onProviderDisabled(provider: String) {
        // Android retains the subscription while a provider is switched off.
        trace("disabled provider=$provider")
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        destroyed = true
        detach("destroy")
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Moto GPS Navigation Service",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }
}
