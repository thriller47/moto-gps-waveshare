package com.motogps.android.ai

import android.content.Context
import com.motogps.android.routing.RoutePreferences

/** Production builds cannot activate the experimental observer. */
@Suppress("UNUSED_PARAMETER")
internal class C1062Shadow(context: Context) {
    fun setPreferencesSource(value: () -> RoutePreferences) = Unit
    fun invalidate() = Unit
    fun begin(text: String, edit: Boolean): Request? = null
    fun close() = Unit
    class Request {
        fun cancel() = Unit
        fun unavailable() = Unit
        fun route(value: C7AndroidBridge.Proposal) = Unit
        fun tourist(value: C7TouristSearch) = Unit
        fun profile(value: C7ProfileChange) = Unit
        fun editor(value: ContextualRouteCommand) = Unit
        fun editorRefusal() = Unit
    }
}
