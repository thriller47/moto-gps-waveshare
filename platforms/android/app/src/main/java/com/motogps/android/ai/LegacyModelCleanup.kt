package com.motogps.android.ai

import android.content.Context
import android.util.Log
import androidx.work.WorkManager
import java.io.File
import java.util.concurrent.TimeUnit

/** Remove only the two known files written by the retired model downloader. */
internal object LegacyModelCleanup {
    private const val TAG = "LegacyModelCleanup"
    private const val PREFS = "motonlu_migration"
    private const val KEY = "legacy_model_removed_v1"
    private val retiredFiles = listOf("gemma-4-E2B-it.litertlm", "gemma-4-E2B-it.litertlm.tmp")

    @Synchronized fun run(context: Context) {
        try {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (prefs.getBoolean(KEY, false)) return
            // Cancel persisted WorkManager requests before deleting their outputs.
            WorkManager.getInstance(context).cancelUniqueWork("moto_ai_gemma4_model_download")
                .result.get(10, TimeUnit.SECONDS)
            val directory = context.getExternalFilesDir("models") ?: return
            if (deleteRetiredFiles(directory)) {
                prefs.edit().putBoolean(KEY, true).apply()
                Log.i(TAG, "Retired model files removed; NLU assets and navigation data preserved")
            } else {
                Log.w(TAG, "Retired model cleanup incomplete; will retry on next launch")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Retired model cleanup deferred", e)
        }
    }

    internal fun deleteRetiredFiles(directory: File): Boolean {
        var success = true
        for (name in retiredFiles) {
            val target = File(directory, name)
            // Do not traverse directories, and never delete any other file.
            if (target.exists() && (!target.isFile || !target.delete())) success = false
        }
        return success
    }
}
