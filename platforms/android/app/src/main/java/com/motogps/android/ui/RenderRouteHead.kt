package com.motogps.android.ui

import kotlin.math.*

/** Trim only the initial contiguous prefix of the already matched route.
 * The predicted camera can move between GPS fixes, but must never erase a
 * later leg of a roundabout/loop just because it is close to the rider. */
internal data class RenderRouteCut(val offset: Int=0,val fraction: Float=0f) {
    companion object {
        fun find(segments: FloatArray, dx: Float, dy: Float,
                 capTrimM: Float): RenderRouteCut {
            if(segments.size<4 || !dx.isFinite() || !dy.isFinite() ||
                hypot(segments[0],segments[1])>15f) return RenderRouteCut()
            val reach=minOf(50f,hypot(dx,dy)+5f)
            var travelled=0f
            var bestDistance=Float.POSITIVE_INFINITY
            var bestProgress=0f
            var bestOffset=0
            var bestFraction=0f
            for(i in segments.indices step 4) {
                if(i>0 && hypot(segments[i]-segments[i-2],segments[i+1]-segments[i-1])>0.3f) break
                val ax=segments[i]; val ay=segments[i+1]
                val vx=segments[i+2]-ax; val vy=segments[i+3]-ay
                val len=hypot(vx,vy)
                if(len<0.001f) continue
                val maxT=((reach-travelled)/len).coerceIn(0f,1f)
                val t=(((dx-ax)*vx+(dy-ay)*vy)/(len*len)).coerceIn(0f,maxT)
                val cross=hypot(dx-(ax+t*vx),dy-(ay+t*vy))
                // Strict improvement keeps the earlier leg at ties.
                if(cross+0.05f<bestDistance) {
                    bestDistance=cross
                    bestProgress=travelled+t*len
                    bestOffset=i
                    bestFraction=t
                }
                travelled+=len
                if(travelled>=reach) break
            }
            if(bestDistance>12f) return RenderRouteCut()
            // Remove the rounded cap behind the marker as on the ESP32.
            var extra=capTrimM.coerceIn(0f,8f)
            var i=bestOffset
            var fraction=bestFraction
            while(i<segments.size) {
                val len=hypot(segments[i+2]-segments[i],segments[i+3]-segments[i+1])
                val left=len*(1f-fraction)
                if(len>0.001f && extra<left) return RenderRouteCut(i,fraction+extra/len)
                extra=(extra-left).coerceAtLeast(0f)
                val next=i+4
                if(next>=segments.size) return RenderRouteCut(segments.size,0f)
                if(hypot(segments[next]-segments[i+2],segments[next+1]-segments[i+3])>0.3f)
                    return RenderRouteCut(next,0f)
                // Never extend the visual trim to a distant future leg.
                if(bestProgress+capTrimM>58f) return RenderRouteCut(bestOffset,bestFraction)
                i=next
                fraction=0f
            }
            return RenderRouteCut(segments.size,0f)
        }
    }
}
