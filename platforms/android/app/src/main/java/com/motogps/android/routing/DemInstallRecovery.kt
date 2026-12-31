package com.motogps.android.routing

import java.io.File
import java.io.IOException

/** Recover only sibling directories from our own interrupted DEM swap. */
internal object DemInstallRecovery {
    fun recover(active: File, staging: File, backup: File) {
        if (listOf(active, staging, backup).any { it.exists() && !it.isDirectory })
            throw IOException("Cartelle DEM non valide: recupero manuale necessario")
        if (backup.exists() && !active.exists() && !backup.renameTo(active))
            throw IOException("Impossibile recuperare il DEM precedente")
        if (backup.exists() && active.isDirectory && !backup.deleteRecursively())
            throw IOException("Impossibile rimuovere il backup DEM precedente")
        if (staging.exists() && !staging.deleteRecursively())
            throw IOException("Impossibile rimuovere l'importazione DEM incompleta")
    }
}
