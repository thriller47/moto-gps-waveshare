package com.motogps.android.ai

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LegacyModelCleanupTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun removesOnlyRetiredModelFilesAndIsIdempotent() {
        val dir = folder.newFolder("models")
        val model = dir.resolve("gemma-4-E2B-it.litertlm").apply { writeText("old") }
        val partial = dir.resolve("gemma-4-E2B-it.litertlm.tmp").apply { writeText("partial") }
        val other = dir.resolve("keep.sqlite").apply { writeText("navigation") }
        assertTrue(LegacyModelCleanup.deleteRetiredFiles(dir))
        assertFalse(model.exists())
        assertFalse(partial.exists())
        assertEquals("navigation", other.readText())
        assertTrue(LegacyModelCleanup.deleteRetiredFiles(dir))
    }

    @Test fun neverRecursivelyDeletesDirectories() {
        val dir = folder.newFolder("models")
        val unexpected = dir.resolve("gemma-4-E2B-it.litertlm").apply { mkdir() }
        val keep = unexpected.resolve("keep").apply { writeText("data") }
        assertFalse(LegacyModelCleanup.deleteRetiredFiles(dir))
        assertEquals("data", keep.readText())
    }
}
