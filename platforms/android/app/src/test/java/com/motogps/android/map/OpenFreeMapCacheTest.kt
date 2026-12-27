package com.motogps.android.map

import org.junit.Test
import java.io.File
import java.nio.file.Files

class OpenFreeMapCacheTest {
    @Test fun deleteSingleAndClearNeverTouchOtherAssets() {
        val dir=Files.createTempDirectory("ofmcache").toFile()
        try {
            val a=File(dir,"ofm_trial_14_1_2.motomap").apply { writeText("a") }
            val b=File(dir,"ofm_trial_14_3_4.motomap").apply { writeText("b") }
            val keep=listOf("tile_15_1_2.motomap","italy.motomap.zip","photon.json","valhalla_tiles.tar",
                "ofm_trial_14_1_2.motomap.tmp","ofm_trial_14_99999_1.motomap").map { File(dir,it).apply { writeText("keep") } }
            val held=File(dir,".mn11-packages").apply { mkdir() }
            val v4=File(held,"italy.motomap.zip").apply { writeText("v4") }
            check(OpenFreeMapCache.remove(dir,"../"+a.name)==OpenFreeMapCache.Removal(0,1))
            check(OpenFreeMapCache.remove(dir,a.name)==OpenFreeMapCache.Removal(1,0) && !a.exists() && b.exists())
            check(OpenFreeMapCache.remove(dir,null)==OpenFreeMapCache.Removal(1,0) && !b.exists())
            check(keep.all { it.readText()=="keep" } && v4.readText()=="v4")
        } finally { dir.deleteRecursively() }
    }

    @Test fun failedDeletionIsReportedAndOtherTilesAreStillRemoved() {
        val dir=Files.createTempDirectory("ofmcache").toFile()
        try {
            val keep=File(dir,"safe.json").apply { writeText("keep") }
            val link=File(dir,"ofm_trial_14_1_2.motomap")
            // Windows without Developer Mode may disallow creating symlinks.
            // A directory at a valid tile basename exercises the same fail-closed
            // deletion and partial-result contract on that host.
            val linked=runCatching { Files.createSymbolicLink(link.toPath(),keep.toPath()) }.isSuccess
            if(!linked) check(link.mkdir())
            val tile=File(dir,"ofm_trial_14_2_3.motomap").apply { writeText("tile") }
            check(OpenFreeMapCache.remove(dir,null)==OpenFreeMapCache.Removal(1,1))
            check(keep.readText()=="keep" && link.exists() && !tile.exists())
        } finally { dir.deleteRecursively() }
    }
}
