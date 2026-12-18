package com.motogps.android.map.next

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Two DEBUG-only formats for repeatable comparison; no live navigation use. */
internal enum class MnFormat(val schema: String, val version: Int, val dbName: String,
                            val specName: String, val reportName: String) {
    GRID("mn05c-exact-grid-1",2,"italy-v7.mn05c.sqlite","mn05c-report.json","mn06-report.json"),
    COMPACT("mn05d-compact-grid-1",3,"italy-v7.mn05d.sqlite","mn05d-report.json","mn05d-android-report.json")
}

internal const val MN05D_GEOMETRY="e6-id-delta-varint-1"
internal const val MN05D_ATTRS="packed-attrs-1"
internal const val MN05D_BASELINE="e972f481e177e590dfeaa2adf17111a024e2b7d0bfd2a2b4b69f8be1e5d404a3"

internal fun unpackMnAttrs(value: Int, replaces: Boolean): MnAttrs {
    require(value in 0 until (1 shl 18)) { "Invalid packed MN05d attributes" }
    return MnAttrs(value and 3, (value ushr 2) and 255, ((value ushr 10) and 1)==1,
        ((value ushr 11) and 31)-9, (value ushr 16) and 3, replaces)
}

/** Unsigned 64-bit varint stored in a Long bit pattern, including the sign bit. */
private class MnVarint(private val data: ByteArray) {
    private var pos=0
    fun remaining()=data.size-pos
    fun read(): Long {
        var value=0L
        for(i in 0..9) {
            require(pos<data.size) { "Truncated MN05d varint" }
            val b=data[pos++].toInt() and 255
            require(i!=9 || b<=1) { "MN05d varint overflow" }
            value=value or ((b and 127).toLong() shl (i*7))
            if(b<128) {
                require(i==0 || b!=0) { "Noncanonical MN05d varint" }
                return value
            }
        }
        error("MN05d varint overflow")
    }
    fun signed(): Long {
        val n=read()
        return (n ushr 1) xor -(n and 1L)
    }
}

internal fun decodeMn05d(data: ByteArray): List<MnPoint> {
    require(data.size in 7..3000004)
    val input=MnVarint(data)
    val count=input.read()
    require(count in 2L..150000L && input.remaining()>=3*count) { "Invalid MN05d point count" }
    val out=ArrayList<MnPoint>(count.toInt())
    var x=0L;var y=0L;var id=0L
    repeat(count.toInt()) {
        x=Math.addExact(x,input.signed())
        y=Math.addExact(y,input.signed())
        id=Math.addExact(id,input.signed())
        require(x in -180000000L..180000000L && y in -90000000L..90000000L)
        out.add(MnPoint(x.toInt(),y.toInt(),id))
    }
    require(input.remaining()==0) { "Trailing MN05d geometry bytes" }
    return out
}

internal fun decodeMn05c(data: ByteArray): List<MnPoint> {
    require(data.size in 32..2400000 && data.size%16==0)
    val b=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
    val out=ArrayList<MnPoint>(data.size/16)
    while(b.hasRemaining()) out.add(MnPoint(b.int,b.int,b.long))
    return out
}
