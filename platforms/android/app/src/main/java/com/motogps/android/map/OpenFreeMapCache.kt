package com.motogps.android.map

import java.io.File

/** Only finalized z14 OpenFreeMap road tiles, never packs or arbitrary files. */
internal object OpenFreeMapCache {
    private val pattern = Regex("""ofm_trial_14_(\d{1,5})_(\d{1,5})\.motomap""")
    fun isTileName(name: String): Boolean {
        val m=pattern.matchEntire(name) ?: return false
        return m.groupValues.drop(1).all { it.toInt() in 0 until 16384 }
    }

    data class Removal(val removed: Int, val failed: Int)
    fun remove(dir: File, name: String?): Removal {
        if (name != null && !isTileName(name)) return Removal(0,1)
        val files = if (name != null) listOf(File(dir,name))
            else dir.listFiles()?.filter { isTileName(it.name) } ?: return Removal(0,1)
        var removed=0
        var failed=0
        for (file in files) {
            val ok=runCatching {
                // Refuse symlinks even when their target is another cache file.
                file.isFile && file.canonicalFile == File(dir.canonicalFile,file.name) && file.delete()
            }.getOrDefault(false)
            if (ok) removed++ else failed++
        }
        return Removal(removed,failed)
    }
}
