package com.motogps.android.ble

import com.motogps.android.jni.MotoBLEConnectionStatus
import com.motogps.android.jni.MotoBLEProtocolCodec

internal object BleReadyPolicy {
    fun valid(status: MotoBLEConnectionStatus, sessionId: Long): Boolean =
        sessionId != 0L && status.sessionId == sessionId && status.role == 2 && status.state == 1 &&
            status.minimumVersion == 1 && status.maximumVersion >= 1 &&
            status.maxFrameSize in (MotoBLEProtocolCodec.FRAME_OVERHEAD + 1)..512 &&
            status.heartbeatIntervalMs in 1..65535

    fun matches(first: MotoBLEConnectionStatus?, second: MotoBLEConnectionStatus, sessionId: Long): Boolean =
        first != null && valid(second, sessionId) && first == second
}
