package com.motogps.android.map.next

import java.nio.ByteBuffer
import java.nio.ByteOrder

internal enum class MnTransport { TEXT, BINARY }

// Lazy decoding is essential: a mismatched graph record can be wholly
// replaced by MN05d. Never demand aligned IDs before membership/suppression.
internal interface MnRawRecord {
    val way: Long
    fun points(): List<MnPoint>
}

private data class TextRecord(override val way: Long,val ids: String,val coordinates: List<String>): MnRawRecord {
    override fun points(): List<MnPoint> {
        val nodeIds=ids.split(',').filter { it.isNotEmpty() }.map { it.toLong() }
        check(nodeIds.size==coordinates.size) { "Unexpected unaligned graph node IDs" }
        return coordinates.mapIndexed { i,s ->
            val xy=s.split(',');require(xy.size==2);MnPoint(xy[0].toInt(),xy[1].toInt(),nodeIds[i])
        }
    }
}

internal fun parseMnText(text: String): List<MnRawRecord> =
    text.lineSequence().filter { it.isNotEmpty() }.map { line ->
        val f=line.split('\t');require(f.size>=4)
        TextRecord(f[0].toLong(),f[1],f.subList(2,f.size))
    }.toList()

private const val MAX_RECORDS=50000
private const val MAX_IDS=300000
private const val MAX_POINTS=150000
private const val MAX_BYTES=8+16*MAX_RECORDS+8*MAX_IDS+8*MAX_POINTS
private class BinaryRecord(override val way: Long,private val buffer: ByteBuffer,
                           private val idStart: Int,private val idCount: Int,
                           private val xyStart: Int,private val pointCount: Int): MnRawRecord {
    override fun points(): List<MnPoint> {
        check(idCount==pointCount) { "Unexpected unaligned graph node IDs" }
        val pts=ArrayList<MnPoint>(pointCount)
        for(i in 0 until pointCount) {
            val xy=xyStart+8*i
            pts.add(MnPoint(buffer.getInt(xy),buffer.getInt(xy+4),buffer.getLong(idStart+8*i)))
        }
        return pts
    }
    // Untimed raw audit includes unaligned/absent IDs that are later suppressed.
    fun appendText(out: StringBuilder) {
        out.append(way).append('\t')
        for(i in 0 until idCount)out.append(buffer.getLong(idStart+8*i).toULong().toString()).append(',')
        for(i in 0 until pointCount) {
            val xy=xyStart+8*i
            out.append('\t').append(buffer.getInt(xy)).append(',').append(buffer.getInt(xy+4))
        }
        out.append('\n')
    }
}
private fun parseBinaryRecords(data: ByteArray): List<BinaryRecord> {
    require(data.size in 8..MAX_BYTES) { "MN07 binary size cap" }
    val buffer=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
    require(buffer.getInt()==0x37304e4d) { "MN07 magic/version mismatch" }
    val records=buffer.getInt()
    require(records in 0..MAX_RECORDS && records.toLong()*16<=buffer.remaining()) { "MN07 record count" }
    val out=ArrayList<BinaryRecord>(records)
    var totalIds=0;var totalPoints=0
    repeat(records) {
        require(buffer.remaining()>=16) { "Truncated MN07 header" }
        val way=buffer.getLong();val ids=buffer.getInt();val points=buffer.getInt()
        require(way>0 && ids in 0..MAX_IDS-totalIds && points in 2..MAX_POINTS-totalPoints) {
            "MN07 invalid record/count cap"
        }
        val bytes=8*(ids.toLong()+points)
        require(bytes<=buffer.remaining()) { "Truncated MN07 payload" }
        val idStart=buffer.position();val xyStart=idStart+8*ids
        buffer.position(xyStart+8*points)
        totalIds+=ids;totalPoints+=points
        out.add(BinaryRecord(way,buffer,idStart,ids,xyStart,points))
    }
    require(!buffer.hasRemaining()) { "Trailing MN07 bytes" }
    return out
}
internal fun parseMnBinary(data: ByteArray): List<MnRawRecord> = parseBinaryRecords(data)
internal fun mnBinaryToText(data: ByteArray): String = buildString {
    for(r in parseBinaryRecords(data))r.appendText(this)
}
