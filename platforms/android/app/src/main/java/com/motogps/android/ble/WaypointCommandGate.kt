package com.motogps.android.ble

import com.motogps.android.jni.MotoBLEDeviceCommand

/** Called on Main. One physical command is delivered once, even if its ACK
 * is lost and the device repeats the same frames after a completed reroute. */
internal class WaypointCommandGate {
    enum class Decision { DELIVER, DUPLICATE, STALE }
    private data class Key(val sequence: Int, val commandId: Int, val eventTimeMs: Long)
    @Volatile var epoch = 0L
        private set
    private val seen = LinkedHashSet<Key>()
    @Synchronized fun begin() {
        epoch++
        seen.clear()
    }
    @Synchronized fun receive(connection: Long, cmd: MotoBLEDeviceCommand): Decision {
        if (connection != epoch || cmd.kind != 21 || cmd.sequence !in 1..0xffff ||
            cmd.commandId !in 1..0xffff) return Decision.STALE
        val key = Key(cmd.sequence, cmd.commandId, cmd.eventTimeMs)
        if (!seen.add(key)) return Decision.DUPLICATE
        if (seen.size > 64) seen.remove(seen.first())
        return Decision.DELIVER
    }
}
