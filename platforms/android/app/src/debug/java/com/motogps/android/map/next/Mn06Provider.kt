package com.motogps.android.map.next

import android.database.sqlite.SQLiteDatabase
import com.motogps.android.map.MapRoadSegment
import java.io.File
import java.security.MessageDigest
import kotlin.math.max
import kotlin.math.min

internal data class MnBox(val w: Int, val s: Int, val e: Int, val n: Int)
// The integer grid is only a candidate index; clipping and IDs stay exact.
internal fun gridCells(box: MnBox, cap: Int = 400): List<Int>? {
    require(box.w in -180000000..box.e && box.e <= 180000000 &&
            box.s in -90000000..box.n && box.n <= 90000000)
    val x0 = (box.w + 180000000) / 20000
    val x1 = (box.e + 180000000) / 20000
    val y0 = (box.s + 90000000) / 20000
    val y1 = (box.n + 90000000) / 20000
    if ((x1-x0+1).toLong() * (y1-y0+1) > cap) return null
    return (x0..x1).flatMap { x -> (y0..y1).map { y -> x*9001+y } }
}
internal data class MnPoint(val x: Int, val y: Int, val id: Long): Comparable<MnPoint> {
    init { require(x in -180000000..180000000 && y in -90000000..90000000 && id > 0) }
    override fun compareTo(other: MnPoint): Int =
        compareValuesBy(this, other, MnPoint::x, MnPoint::y, MnPoint::id)
}
internal data class MnAttrs(val cls: Int, val speed: Int, val known: Boolean, val layer: Int,
                           val junction: Int, val replaces: Boolean) {
    init { require(cls in 0..3 && speed in 5..140 && layer in -9..9 && junction in 0..2) }
}
internal fun hit(a: MnPoint, b: MnPoint, q: MnBox): Boolean {
    var lo = 0.0
    var hi = 1.0
    val p = doubleArrayOf(a.x.toDouble()-b.x, b.x.toDouble()-a.x, a.y.toDouble()-b.y, b.y.toDouble()-a.y)
    val v = doubleArrayOf(a.x.toDouble()-q.w, q.e.toDouble()-a.x, a.y.toDouble()-q.s, q.n.toDouble()-a.y)
    for (i in p.indices) {
        if (p[i] == 0.0) { if (v[i] < 0) return false }
        else {
            val t = v[i]/p[i]
            if (p[i] < 0) lo = max(lo,t) else hi = min(hi,t)
            if (lo > hi) return false
        }
    }
    return true
}
internal fun segmentLine(way: Long, a: MnPoint, b: MnPoint, attrs: MnAttrs): String {
    val p = minOf(a,b); val q = maxOf(a,b)
    return listOf(way,p.x,p.y,p.id,q.x,q.y,q.id,attrs.cls,attrs.speed,attrs.layer,attrs.junction).joinToString(",")
}
internal fun addSegments(out: MutableSet<String>, way: Long, points: List<MnPoint>, attrs: MnAttrs, box: MnBox) {
    require(points.size in 2..150000)
    for(i in 0 until points.lastIndex) {
        val a=points[i];val b=points[i+1]
        if (hit(a,b,box)) {
            out.add(segmentLine(way,a,b,attrs))
            require(out.size <= 150000) { "MN06 merged segment cap" }
        }
    }
}
internal fun digest(lines: Set<String>): String {
    val md=MessageDigest.getInstance("SHA-256")
    for (line in lines.sorted()) md.update((line+"\n").toByteArray(Charsets.US_ASCII))
    return md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
}
internal fun v4Keys(roads: List<MapRoadSegment>, box: MnBox): Set<String> {
    val out=HashSet<String>()
    for (r in roads) {
        val way=r.osmWayId ?: continue // do not compare unproven OpenFreeMap topology
        val layer=r.layer ?: continue
        if (r.points.size<2 || r.nodeIds.size!=r.points.size) continue
        val attrs=MnAttrs(r.roadClass,r.maxSpeedKph,false,layer,r.junctionKind,false)
        val pts=r.points.mapIndexed { i,p -> MnPoint(p.longitudeE6,p.latitudeE6,r.nodeIds[i]) }
        addSegments(out,way,pts,attrs,box)
    }
    return out
}
internal data class MnResult<K>(val keys: Set<K>,val graphRecords: Int,val replacementWays: Int,
                             val suppressedRecords: Int,val excludedRecords: Int,
                             val nativeMs: Double,val mergeMs: Double,val decodeMs: Double,
                             val parseMs: Double,val membershipMs: Double,val graphMergeMs: Double,
                             val replacementMs: Double,val wireBytes: Int,
                             val replacementSqlOtherMs: Double,val replacementGeometryMs: Double)
internal data class MnWireAudit(val exact: Boolean,val textBytes: Int,val binaryBytes: Int)

/** Debug-only shadow provider. Returns exact segment keys, not live navigation roads. */
internal class Mn06Provider private constructor(
    private val reader: Mn06Native,
    private val db: SQLiteDatabase,
    private val format: MnFormat
): AutoCloseable {
    companion object {
        const val PIN="abbd278e78696df3ddb40388db770369ba7d7d19"
        const val TAR="a2fbde33657af3c79998cca0bf635d35a66342f50c84f4bcd6e711260db7a0ed"
        const val PBF="3ef9eef64d95d1190f85b6ab457c15b38003a75113ab9adad483c95e4f27ade4"
        const val INDEX="grid-e6-20000-v1"
        fun open(tar: File, delta: File, format: MnFormat): Mn06Provider {
            val db=SQLiteDatabase.openDatabase(delta.absolutePath,null,SQLiteDatabase.OPEN_READONLY)
            try {
                check(db.version == format.version) { "Versione database diversa dal formato selezionato" }
                val meta=mutableMapOf<String,String>()
                db.rawQuery("SELECT key,value FROM meta",null).use { c -> while(c.moveToNext()) meta[c.getString(0)]=c.getString(1) }
                check(meta["schema"]==format.schema && meta["spatial_index"]==INDEX && meta["complete"]=="1" && meta["engine"]==PIN &&
                      meta["tar_sha256"]==TAR && meta["pbf_sha256"]==PBF) { "Wrong or incomplete Next archive" }
                if(format==MnFormat.COMPACT) {
                    check(meta["geometry_encoding"]==MN05D_GEOMETRY && meta["attrs_encoding"]==MN05D_ATTRS &&
                          meta["source_grid_sha256"]==MN05D_BASELINE) { "Wrong MN05d encoding or source" }
                }
                return Mn06Provider(Mn06Native(tar.absolutePath),db,format)
            } catch(t: Throwable) { db.close();throw t }
        }
    }
    fun auditWire(box: MnBox): MnWireAudit {
        val text=reader.read(box)
        val binary=reader.readBinary(box)
        return MnWireAudit(text==mnBinaryToText(binary),text.length,binary.size)
    }
    fun query(box: MnBox, transport: MnTransport = MnTransport.TEXT,
              profile: Boolean = false): MnResult<String> =
        queryInternal(box,transport,profile,::addSegments)

    fun queryStructured(box: MnBox, membershipCache: MnMembershipCache? = null): MnResult<MnSegmentKey> =
        queryInternal(box,MnTransport.BINARY,true,::addStructuredSegments,membershipCache)

    private fun <K> queryInternal(box: MnBox, transport: MnTransport, profile: Boolean,
        add: (MutableSet<K>, Long, List<MnPoint>, MnAttrs, MnBox) -> Unit,
        membershipCache: MnMembershipCache? = null): MnResult<K> {
        val t0=System.nanoTime()
        val raw: List<MnRawRecord>
        val wireBytes: Int
        val t1: Long
        if(transport==MnTransport.BINARY) {
            val binary=reader.readBinary(box)
            t1=System.nanoTime()
            wireBytes=binary.size
            raw=parseMnBinary(binary)
        } else {
            val text=reader.read(box)
            t1=System.nanoTime()
            wireBytes=text.length // native text contains ASCII only
            raw=parseMnText(text)
        }
        val tParsed=System.nanoTime()
        val attrs=HashMap<Long,MnAttrs>()
        val compact=format==MnFormat.COMPACT
        // Membership is global by way, NOT limited to the spatial query.
        // This is essential: a replaced graph record is never an additive road.
        val distinctWays=raw.map { it.way }.distinct()
        val unresolved=if(membershipCache==null) distinctWays
            else distinctWays.filterNot { membershipCache.resolve(it,attrs) }
        for (ids in unresolved.chunked(400)) {
            if (ids.isEmpty()) continue
            val attrColumns=if(compact) "attrs" else "cls,speed,known,layer,junction"
            val sql="SELECT way,$attrColumns,geom IS NOT NULL FROM ways WHERE way IN ("+
                ids.joinToString(",") { "?" }+")"
            db.rawQuery(sql,ids.map { it.toString() }.toTypedArray()).use { c ->
                while(c.moveToNext()) attrs[c.getLong(0)]=if(compact) unpackMnAttrs(c.getInt(1),c.getInt(2)==1)
                    else MnAttrs(c.getInt(1),c.getInt(2),c.getInt(3)==1,c.getInt(4),c.getInt(5),c.getInt(6)==1)
            }
            if(membershipCache!=null) for(way in ids) membershipCache.remember(way,attrs[way])
        }
        val tMembership=System.nanoTime()
        val out=HashSet<K>()
        var excluded=0;var suppressed=0;var replaced=0
        for (r in raw) {
            val a=attrs[r.way]
            if(a==null){excluded++;continue}
            if(a.replaces){suppressed++;continue}
            add(out,r.way,r.points(),a,box)
        }
        val tGraph=System.nanoTime()
        val cells=gridCells(box)
        val columns=if(compact) "SELECT w.way,w.attrs,w.geom"
            else "SELECT w.way,w.cls,w.speed,w.known,w.layer,w.junction,w.geom"
        // Giant windows deliberately fall back to the exact bbox scan, never truncate.
        val source=if(cells==null) "$columns FROM spatial s JOIN ways w ON w.way=s.way"
            else "WITH candidate(way) AS (SELECT way FROM spatial_grid WHERE cell IN ("+
                cells.joinToString(",") { "?" }+") UNION SELECT way FROM spatial_large) "+
                "$columns FROM candidate c JOIN spatial s ON s.way=c.way JOIN ways w ON w.way=s.way"
        val sql="$source WHERE s.minX<=? AND s.maxX>=? AND s.minY<=? AND s.maxY>=?"
        val args=cells.orEmpty().map { it.toString() }+
            listOf(box.e.toString(),box.w.toString(),box.n.toString(),box.s.toString())
        var decodeNs=0L
        var geometryNs=0L
        db.rawQuery(sql,args.toTypedArray()).use { c ->
            while(c.moveToNext()){
                val way=c.getLong(0)
                val a=if(compact) unpackMnAttrs(c.getInt(1),true)
                    else MnAttrs(c.getInt(1),c.getInt(2),c.getInt(3)==1,c.getInt(4),c.getInt(5),true)
                val bytes=c.getBlob(if(compact) 2 else 6)
                val decodeStart=System.nanoTime()
                val pts=if(compact) decodeMn05d(bytes) else decodeMn05c(bytes)
                decodeNs+=System.nanoTime()-decodeStart
                add(out,way,pts,a,box)
                if(profile) geometryNs+=System.nanoTime()-decodeStart
                replaced++
            }
        }
        val done=System.nanoTime()
        return MnResult(out,raw.size,replaced,suppressed,excluded,
            (t1-t0)/1e6,(done-t1)/1e6,decodeNs/1e6,
            (tParsed-t1)/1e6,(tMembership-tParsed)/1e6,(tGraph-tMembership)/1e6,
            (done-tGraph)/1e6,wireBytes,
            if(profile) (done-tGraph-geometryNs)/1e6 else 0.0,geometryNs/1e6)
    }
    override fun close(){try{reader.close()}finally{db.close()}}
}
