package com.motogps.android.map.next

/** Per-reader, worker-confined LRU. A null value is an authoritative absent way,
 * not a transient failure: only insert after a successful complete SQL batch. */
internal class MnMembershipCache(private val capacity: Int = 8192) {
    init { require(capacity > 0) }
    private val values = LinkedHashMap<Long, MnAttrs?>(16,0.75f,true)
    var hits=0L; private set
    var misses=0L; private set
    var evictions=0L; private set
    val size get()=values.size
    fun resolve(way: Long, destination: MutableMap<Long,MnAttrs>): Boolean {
        if (!values.containsKey(way)) { misses++; return false }
        hits++
        values[way]?.let { destination[way]=it }
        return true
    }
    fun remember(way: Long, attrs: MnAttrs?) {
        values[way]=attrs
        if(values.size>capacity) {
            val it=values.entries.iterator()
            it.next();it.remove()
            evictions++
        }
    }
}

internal const val MN07D_PAD_X=2500
internal const val MN07D_PAD_Y=1800
internal const val MN07D_MAX_KEYS=50000
private const val HALO=1

private fun validNativeBox(q: MnBox): Boolean =
    q.w> -180000000 && q.e<180000000 && q.s> -90000000 && q.n<90000000 &&
        q.e.toLong()-q.w in 1L..250000L && q.n.toLong()-q.s in 1L..250000L

private fun expand(q: MnBox, dx: Int, dy: Int): MnBox? {
    val w=q.w.toLong()-dx;val e=q.e.toLong()+dx
    val s=q.s.toLong()-dy;val n=q.n.toLong()+dy
    if(w<= -180000000L || e>=180000000L || s<= -90000000L || n>=90000000L) return null
    return MnBox(w.toInt(),s.toInt(),e.toInt(),n.toInt()).takeIf(::validNativeBox)
}
internal fun containsBox(outer: MnBox, inner: MnBox): Boolean =
    outer.w<=inner.w && outer.s<=inner.s && outer.e>=inner.e && outer.n>=inner.n

/** Positive-area intersection. A touching edge alone is not useful cached coverage. */
private fun overlap(a: MnBox,b: MnBox): MnBox? {
    val q=MnBox(maxOf(a.w,b.w),maxOf(a.s,b.s),minOf(a.e,b.e),minOf(a.n,b.n))
    return q.takeIf { it.w<it.e && it.s<it.n }
}

/** At most four closed strips; union with overlap covers target, including seams. */
internal fun uncoveredStrips(target: MnBox, previous: MnBox): List<MnBox> {
    val i=overlap(target,previous) ?: return listOf(target)
    return listOf(MnBox(target.w,target.s,i.w,target.n),MnBox(i.e,target.s,target.e,target.n),
        MnBox(i.w,target.s,i.e,i.s),MnBox(i.w,i.n,i.e,target.n))
        .filter { it.w<it.e && it.s<it.n }
}

internal data class MnMotionLoad(val keys: Set<MnSegmentKey>,val wireBytes: Int=0,
                                 val nativeMs: Double=0.0,val membershipMs: Double=0.0)
internal data class MnMotionResult(val keys: Set<MnSegmentKey>,val mode: String,
    val loads: Int,val wireBytes: Long,val nativeMs: Double,val membershipMs: Double,
    val retainedKeys: Int,val coverage: MnBox?)

/** Only the pinned immutable TAR/DB of this worker may supply load().
 * Store whole segments, never clipped endpoints, and clip against each requested box.
 * The 1 E6 halo avoids losing a seam/tangent at a strip boundary. Full-query
 * parity is still required: the native bin search has not been proved monotonic. */
internal class MnMotionCache(
    private val load: (MnBox)->MnMotionLoad,
    private val maxKeys: Int=MN07D_MAX_KEYS,
    private val adaptive: Boolean=false
) {
    init { require(maxKeys>0) }
    private var coverage: MnBox?=null
    private var retained: Set<MnSegmentKey> = emptySet()
    private fun clear() { coverage=null;retained=emptySet() }

    fun query(box: MnBox): MnMotionResult {
        require(validNativeBox(box))
        var loads=0;var bytes=0L;var native=0.0;var member=0.0
        fun fetch(q: MnBox): Set<MnSegmentKey> {
            check(!Thread.currentThread().isInterrupted)
            val x=load(q);loads++;bytes+=x.wireBytes;native+=x.nativeMs;member+=x.membershipMs
            return x.keys
        }
        fun result(keys: Set<MnSegmentKey>,mode: String)=
            MnMotionResult(keys,mode,loads,bytes,native,member,retained.size,coverage)
        fun bypass(mode: String): MnMotionResult {
            clear()
            return result(fetch(box),mode)
        }
        val old=coverage
        if(old!=null && containsBox(old,box)) {
            return result(retained.filterTo(HashSet()) { hitScalar(it.a,it.b,box) },"hit")
        }
        val target=expand(box,MN07D_PAD_X,MN07D_PAD_Y) ?: return bypass("bypass_bounds")
        val halo=expand(target,HALO,HALO) ?: return bypass("bypass_bounds")
        val overlaps=old!=null && overlap(target,old)!=null
        val uncovered=if(overlaps) uncoveredStrips(target,checkNotNull(old)) else listOf(target)
        // Each native query costs a bin scan + JNI even for a small strip.
        // On multi-strip refresh, rebuild the padded target in one query.
        val fullRefill=adaptive && overlaps && uncovered.size>=2
        val reuse=overlaps && !fullRefill
        val strips=if(fullRefill) listOf(target) else uncovered
        val next=HashSet<MnSegmentKey>()
        if(reuse) for(k in retained) {
            if(hitScalar(k.a,k.b,halo)) next.add(k)
        }
        // Keep old coverage until all strips load successfully; never publish partial coverage.
        for(strip in strips) {
            val padded=expand(strip,HALO,HALO) ?: return bypass("bypass_bounds")
            for(k in fetch(padded)) {
                if(hitScalar(k.a,k.b,halo)) {
                    next.add(k)
                    if(next.size>maxKeys) return bypass("bypass_cap")
                }
            }
        }
        coverage=target;retained=next
        return result(retained.filterTo(HashSet()) { hitScalar(it.a,it.b,box) },
            if(old==null) "initial" else if(fullRefill) "adaptive_refill" else if(reuse) "incremental" else "jump")
    }
}

internal data class MnMotionStep(val name: String,val box: MnBox)

/** Synthetic, deterministic position/zoom sequence, not a road replay. */
internal fun motionSteps(base: MnBox): List<MnMotionStep> {
    val steps=ArrayList<MnMotionStep>(40)
    var x=0;var y=0
    fun step(name: String, scale: Int=100) {
        val cx=(base.w+base.e)/2+x;val cy=(base.s+base.n)/2+y
        val l=(base.e-base.w)/2*scale/100;val h=(base.n-base.s)/2*scale/100
        steps.add(MnMotionStep(name,MnBox(cx-l,cy-h,cx+l,cy+h)))
    }
    // Preserve exact first box, including an odd width/height if present.
    steps.add(MnMotionStep("anchor",base))
    repeat(12){x+=500;y+=350;step("forward")}
    repeat(8){y+=400;step("turn")}
    repeat(8){x-=500;y-=350;step("reverse")}
    step("zoom_in",50);x+=200;step("zoom_in",50);step("zoom_out",100);step("zoom_out",125)
    x=2*(base.e-base.w)+10000;y=0;step("jump")
    repeat(4){x+=500;step("after_jump")}
    x=0;y=0;steps.add(MnMotionStep("return",base))
    steps.add(MnMotionStep("stationary",base))
    check(steps.size==40)
    return steps
}

/** Balance all six ABC orders across the 12 x 40 paired steps, without
 * restarting either cache between positions. */
internal fun motionArmOrder(window: Int, step: Int): List<Int> =
    when((window+step)%6) {
        0 -> listOf(0,1,2)
        1 -> listOf(0,2,1)
        2 -> listOf(1,0,2)
        3 -> listOf(1,2,0)
        4 -> listOf(2,0,1)
        else -> listOf(2,1,0)
    }
