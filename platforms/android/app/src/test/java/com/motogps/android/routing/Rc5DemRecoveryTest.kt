package com.motogps.android.routing

import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class Rc5DemRecoveryTest {
    private fun fixture(block: (File, File, File) -> Unit) {
        val parent = Files.createTempDirectory("moto-dem-test").toFile()
        try {
            block(File(parent, "elevation"), File(parent, "elevation.import"), File(parent, "elevation.previous"))
        } finally { parent.deleteRecursively() }
    }
    @Test fun interruptedSwapRestoresPreviousBeforeDiscardingStaging() = fixture { active, staging, backup ->
        check(backup.mkdir()); File(backup, "old").writeText("old")
        check(staging.mkdir()); File(staging, "incomplete").writeText("partial")
        DemInstallRecovery.recover(active, staging, backup)
        assertEquals("old", File(active, "old").readText())
        assertFalse(staging.exists()); assertFalse(backup.exists())
    }
    @Test fun completedSwapPreservesActiveAndCleansPrevious() = fixture { active, staging, backup ->
        check(active.mkdir()); File(active, "new").writeText("new")
        check(backup.mkdir()); File(backup, "old").writeText("old")
        DemInstallRecovery.recover(active, staging, backup)
        assertEquals("new", File(active, "new").readText()); assertFalse(backup.exists())
    }
    @Test fun ambiguousFileIsNotRemoved() = fixture { active, staging, backup ->
        backup.writeText("unexpected")
        try { DemInstallRecovery.recover(active, staging, backup); fail("must reject non-directory") }
        catch (_: IOException) { assertEquals("unexpected", backup.readText()); assertFalse(active.exists()) }
    }
}
