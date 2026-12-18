package com.motogps.android.map.next

/** A separate native reader, confined to one worker. Never calls the routing actor. */
internal class Mn06Native(tarPath: String) : AutoCloseable {
    init { System.loadLibrary("valhalla-wrapper") }
    private var handle = openReader(tarPath)
    init { check(handle != 0L) }
    fun read(box: MnBox): String {
        check(handle != 0L)
        return readWindow(handle, box.w, box.s, box.e, box.n)
    }
    fun readBinary(box: MnBox): ByteArray {
        check(handle != 0L)
        return readWindowBinary(handle, box.w, box.s, box.e, box.n)
    }
    override fun close() {
        if (handle != 0L) {
            val old = handle
            handle = 0
            closeReader(old)
        }
    }
    private external fun openReader(path: String): Long
    private external fun readWindow(handle: Long, w: Int, s: Int, e: Int, n: Int): String
    private external fun readWindowBinary(handle: Long, w: Int, s: Int, e: Int, n: Int): ByteArray
    private external fun closeReader(handle: Long)
}
