package com.motogps.android.map.next

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class Mn07GeometryTest {
    @Test fun exactScalarClipping() {
        val rng=Random(708)
        val extreme=listOf(-180000000,-90000000,-1,0,1,90000000,180000000)
        val boxes=listOf(MnBox(-1,-1,1,1),MnBox(0,0,0,0),
            MnBox(-180000000,-90000000,180000000,90000000),MnBox(9,11,10,12))
        for (box in boxes) for (x in extreme) for (y in extreme.filter { it in -90000000..90000000 }) {
            val a=MnPoint(x,y,1);val b=MnPoint(-x,-y,Long.MAX_VALUE)
            assertEquals(hit(a,b,box),hitScalar(a,b,box))
            assertEquals(hit(b,a,box),hitScalar(b,a,box))
            assertEquals(hit(a,a,box),hitScalar(a,a,box))
        }
        repeat(100000) {
            val x=rng.nextInt(-179000000,179000000)
            val y=rng.nextInt(-89000000,89000000)
            val a=MnPoint(x+rng.nextInt(-10000,10001),y+rng.nextInt(-10000,10001),1)
            val b=MnPoint(x+rng.nextInt(-10000,10001),y+rng.nextInt(-10000,10001),2)
            val box=MnBox(x-rng.nextInt(0,10000),y-rng.nextInt(0,10000),
                x+rng.nextInt(0,10000),y+rng.nextInt(0,10000))
            assertEquals(hit(a,b,box),hitScalar(a,b,box))
            assertEquals(hit(b,a,box),hitScalar(b,a,box))
        }
    }

    @Test fun exactKeysAndDeduplication() {
        val a=MnPoint(10,20,1);val b=MnPoint(11,20,2);val c=MnPoint(11,20,3)
        val attrs=MnAttrs(3,50,false,0,2,true)
        val box=MnBox(10,20,11,21)
        val old=HashSet<String>();val typed=HashSet<MnSegmentKey>()
        fun add(way: Long,p: List<MnPoint>,at: MnAttrs) {
            addSegments(old,way,p,at,box)
            addStructuredSegments(typed,way,p,at,box)
        }
        add(512,listOf(a,b),attrs)
        add(512,listOf(b,a),attrs)
        assertEquals(1,typed.size)
        assertEquals("523acfb26701c2623ad5ee06217e9a5d61bf017c9294225de17fa7637216cf4f",digest(canonicalKeys(typed)))
        add(512,listOf(a,c),attrs)
        add(513,listOf(a,b),attrs)
        add(512,listOf(a,b),attrs.copy(layer=1))
        add(512,listOf(a,b),attrs.copy(speed=60))
        add(512,listOf(a,b),attrs.copy(junction=1))
        add(512,listOf(a,b),attrs.copy(cls=2))
        add(512,listOf(a,b),attrs.copy(known=true,replaces=false))
        assertEquals(7,typed.size)
        assertEquals(old,canonicalKeys(typed))
        assertEquals(typed.size,canonicalKeys(typed).size)
    }

    @Test fun randomizedMergedExactness() {
        val rng=Random(707)
        val old=HashSet<String>();val typed=HashSet<MnSegmentKey>()
        val box=MnBox(-100,-100,100,100)
        repeat(2500) {
            val way=rng.nextLong(1,Long.MAX_VALUE)
            val attrs=MnAttrs(rng.nextInt(4),rng.nextInt(5,141),rng.nextBoolean(),
                rng.nextInt(-9,10),rng.nextInt(3),rng.nextBoolean())
            val points=List(rng.nextInt(2,20)) {
                MnPoint(rng.nextInt(-200,201),rng.nextInt(-200,201),rng.nextLong(1,Long.MAX_VALUE))
            }
            for(p in listOf(points,points.asReversed())) {
                addSegments(old,way,p,attrs,box)
                addStructuredSegments(typed,way,p,attrs,box)
            }
        }
        assertEquals(old,canonicalKeys(typed))
        assertEquals(old.size,typed.size)
        assertEquals(digest(old),digest(canonicalKeys(typed)))
    }
}
