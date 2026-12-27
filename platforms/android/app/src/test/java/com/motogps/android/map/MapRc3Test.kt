package com.motogps.android.map

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MapRc3Test {
    @get:Rule val tmp = TemporaryFolder()
    private fun context(): Context = mock(Context::class.java).also {
        `when`(it.filesDir).thenReturn(tmp.root)
    }
    private val first = "3,50,0,123,0|45000000,8000000,45000200,80000200|45000000,8000000,1;45000100,80000100,2;45000200,80000200,3"
    private val geometry = first.replace("45000100,80000100,2", "45000120,80000080,2")
    private val speed = first.replace("3,50,", "3,70,")
    private val layer = first.replace("3,50,0,123,0", "3,50,1,123,0")
    private val nodes = first.replace("80000100,2", "80000100,4")
    private val ring = first.replace("3,50,0,123,0", "3,50,0,123,1")

    @Test fun overlappingZipRawAndCheckpointOnlyRemoveExactRows() {
        val c = context()
        val maps = HybridMapRepository.getSharedMapsDir(c)
        val packs = File(maps, ".osm_packages").apply { mkdirs() }
        val tile = GatewayRoadTiles.tileFor(45.0, 8.0)
        val manifest = """{"format":"motomap","version":4,"zoom":15,"topology":"osm-node-ids-base36","junction":"osm-junction-way-v4"}"""
        fun zip(name: String, vararg rows: String) {
            ZipOutputStream(File(packs,name).outputStream()).use { z ->
                for ((entry, contents) in listOf("motomap_v4.json" to manifest,
                    "tile_${tile.key}.motomap" to rows.joinToString("\n"))) {
                    z.putNextEntry(ZipEntry(entry)); z.write(contents.toByteArray()); z.closeEntry()
                }
            }
        }
        zip("a.motomap.zip", first, geometry)
        zip("b.motomap.zip", first, speed)
        File(maps,"raw.motomap").writeText(listOf(first,layer,nodes).joinToString("\n"))
        val parts = File(maps,"test_parts").apply { mkdirs() }
        File(parts,"tile_${tile.key}.motomap").writeText(listOf(first,ring).joinToString("\n"))
        val repo = HybridMapRepository(c)
        fun query() = repo.loadFromRegionalFiles(44_995_000,7_995_000,45_005_000,8_005_000)
        val cold = query()
        assertEquals(6,cold.size)
        assertTrue(cold.any { it.maxSpeedKph == 70 })
        assertTrue(cold.any { it.layer == 1 })
        assertTrue(cold.any { it.nodeIds[1] == 4L })
        assertTrue(cold.any { it.junctionKind == 1 })
        assertEquals(2,cold.map { it.points }.distinct().size)
        assertEquals(cold.toSet(),query().toSet())
    }

    @Test fun cacheCoverageAndReaderAgreeForEmptyCorruptAndValidRows() {
        val c = context()
        val maps = HybridMapRepository.getSharedMapsDir(c)
        val base = GatewayRoadTiles.tileFor(45.0, 8.0)
        val tile = OpenFreeMapRouteCorridor.Tile(base.x/2,base.y/2)
        val f = File(maps,tile.filename)
        val repo = HybridMapRepository(c)
        fun query() = repo.loadFromRegionalFiles(44_995_000,7_995_000,45_005_000,8_005_000)
        val row = "3,50|45000000,8000000,45000100,80000100|45000000,8000000;45000100,80000100"
        for (invalid in listOf("", "roads", "# comment", row+"\ntruncated", row.replace("45000100,80000100|","45000999,80000100|"))) {
            f.writeText(invalid)
            assertNull(OpenFreeMapCachedTile.read(f))
            assertEquals(listOf(tile),OpenFreeMapRouteCorridor.missing(c,listOf(tile)))
            assertTrue(query().isEmpty())
        }
        f.writeText(row+"\n")
        assertTrue(OpenFreeMapRouteCorridor.missing(c,listOf(tile)).isEmpty())
        assertEquals(1,query().size)
        assertNull(query().single().osmWayId)
    }
}
