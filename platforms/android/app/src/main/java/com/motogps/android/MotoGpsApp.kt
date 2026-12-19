package com.motogps.android

import android.app.Application
import android.content.Context
import com.motogps.android.diagnostics.DiagnosticLog
import com.motogps.android.map.next.Mn08Shadow
import org.osmdroid.config.Configuration

class MotoGpsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DiagnosticLog.init(this)
        Mn08Shadow.init(this)
        try {
            Configuration.getInstance().userAgentValue = packageName
            Configuration.getInstance().load(this, getSharedPreferences("${packageName}_preferences", Context.MODE_PRIVATE))
        } catch (_: Exception) {}
    }
}
