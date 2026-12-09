package com.motogps.android.routing

import kotlin.math.roundToLong

/**
 * Immutable estimated travel time along one route shape. The trip summary
 * remains the authoritative total; per-step times only distribute that
 * total along the geometry. Never subtract from the last displayed ETA.
 */
internal class RouteTimeProfile private constructor(
    private val totalShapeMeters: Double,
    private val totalSeconds: Long,
    private val spans: List<Span>,
    private val suffixSeconds: DoubleArray,
    private val scale: Double
) {
    data class Span(val begin: Double, val end: Double, val seconds: Double)

    fun remainingSeconds(remainingMeters: Long): Long {
        if(totalSeconds<=0 || remainingMeters<=0L) return 0L
        if(totalShapeMeters<=0.0) return totalSeconds
        val progress=(totalShapeMeters-remainingMeters).coerceIn(0.0,totalShapeMeters)
        if(progress<=0.0) return totalSeconds
        if(spans.isEmpty()) {
            // Older/incomplete payloads: conservative distance-proportional
            // estimate from the ORIGINAL trip total, not a decaying ETA.
            return (totalSeconds*(1.0-progress/totalShapeMeters))
                .roundToLong().coerceIn(0L,totalSeconds)
        }
        var lo=0
        var hi=spans.size
        while(lo<hi) {
            val mid=(lo+hi)/2
            if(spans[mid].end<=progress) lo=mid+1 else hi=mid
        }
        if(lo==spans.size) return 0L
        val step=spans[lo]
        val fraction=((step.end-progress)/(step.end-step.begin)).coerceIn(0.0,1.0)
        return ((step.seconds*fraction+suffixSeconds[lo+1])*scale)
            .roundToLong().coerceIn(0L,totalSeconds)
    }

    companion object {
        fun build(totalShapeMeters: Double, totalSeconds: Long, steps: List<Span>): RouteTimeProfile {
            fun fallback()=RouteTimeProfile(totalShapeMeters,totalSeconds.coerceAtLeast(0L),
                emptyList(),DoubleArray(0),1.0)
            if(!totalShapeMeters.isFinite() || totalShapeMeters<=0.0 || totalSeconds<=0L)
                return fallback()
            // Valhalla legs share an endpoint. Reject missing or overlapping
            // spans rather than double count a maneuver or invent its time.
            val spans=ArrayList<Span>()
            var covered=0.0
            for(step in steps) {
                if(!step.begin.isFinite() || !step.end.isFinite() ||
                    !step.seconds.isFinite() || step.seconds<0.0 ||
                    step.begin<0.0 || step.end<step.begin ||
                    step.end>totalShapeMeters) return fallback()
                if(step.end==step.begin) {
                    if(step.seconds!=0.0) return fallback()
                    continue // zero-time arrival/start marker at a vertex
                }
                if(step.begin!=covered) return fallback()
                spans.add(step)
                covered=step.end
            }
            if(spans.isEmpty() || covered!=totalShapeMeters) return fallback()
            val suffix=DoubleArray(spans.size+1)
            for(i in spans.indices.reversed()) suffix[i]=suffix[i+1]+spans[i].seconds
            if(!suffix[0].isFinite() || suffix[0]<=0.0) return fallback()
            // Summary and individual durations can differ by rounding.
            return RouteTimeProfile(totalShapeMeters,totalSeconds,spans,suffix,
                totalSeconds/suffix[0])
        }
    }
}
