package com.motogps.android.map.next

import org.junit.Assert.*
import org.junit.Test

class Mn06GeometryTest {
    @Test fun exactGridBoundaries() {
        assertEquals(listOf(0), gridCells(MnBox(-180000000,-90000000,-180000000,-90000000)))
        assertEquals(listOf(0,1,9001,9002),gridCells(MnBox(-179980001,-89980001,-179980000,-89980000)))
        assertEquals(listOf(18000*9001+9000),gridCells(MnBox(180000000,90000000,180000000,90000000)))
        assertNull(gridCells(MnBox(-180000000,-90000000,180000000,90000000)))
    }
    @Test fun exactOracleDigest() {
        val a=MnPoint(10,20,1);val b=MnPoint(11,20,2)
        val attrs=MnAttrs(3,50,false,0,2,true)
        val box=MnBox(10,20,11,21)
        val out=HashSet<String>()
        addSegments(out,512,listOf(a,b),attrs,box)
        addSegments(out,512,listOf(b,a),attrs,box)
        assertEquals(1,out.size)
        assertEquals("523acfb26701c2623ad5ee06217e9a5d61bf017c9294225de17fa7637216cf4f",digest(out))
    }
    @Test fun lineIntersectionNotJustBoundingBox() {
        val a=MnPoint(0,0,1);val b=MnPoint(20,20,2)
        assertTrue(hit(a,b,MnBox(9,9,10,10)))
        assertFalse(hit(a,b,MnBox(9,11,10,12)))
    }
    @Test fun differentNodeIdsAtIdenticalCoordinatesAreNotMerged() {
        val a=MnPoint(10,20,1);val b=MnPoint(11,20,2);val c=MnPoint(11,20,3)
        val attrs=MnAttrs(3,50,false,0,2,true)
        assertNotEquals(segmentLine(512,a,b,attrs),segmentLine(512,a,c,attrs))
    }
}
