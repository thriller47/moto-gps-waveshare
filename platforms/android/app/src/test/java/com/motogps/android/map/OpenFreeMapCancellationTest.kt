package com.motogps.android.map

import android.content.Context
import com.motogps.android.viewmodel.MapMutationGate
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.mock

class OpenFreeMapCancellationTest {
    @Test fun cancelDuringHttpReadDisconnectsBeforeCachePublication() = runBlocking {
        val gate = MapMutationGate()
        val entered = CountDownLatch(1)
        val unblock = CountDownLatch(1)
        val disconnected = AtomicBoolean(false)
        val returned = AtomicBoolean(false)
        val context = mock(Context::class.java)
        val http = object : HttpURLConnection(URL("https://example.invalid/fixture")) {
            override fun connect() {}
            override fun usingProxy() = false
            override fun disconnect() { disconnected.set(true) }
            override fun getResponseCode() = 200
            override fun getInputStream() = object : ByteArrayInputStream(byteArrayOf(1, 2)) {
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    entered.countDown()
                    check(unblock.await(5, TimeUnit.SECONDS))
                    return super.read(b, off, len)
                }
            }
        }
        assertTrue(gate.start(this, MapMutationGate.Kind.DOWNLOAD) {
            withContext(Dispatchers.IO) {
                val job = currentCoroutineContext()[Job]!!
                OpenFreeMapTileProbe.downloadTile(context, 14, 1, 1,
                    checkActive = { job.ensureActive() }, openConnection = { http })
                returned.set(true)
            }
        })
        try {
            withContext(Dispatchers.IO) { assertTrue(entered.await(5, TimeUnit.SECONDS)) }
            gate.cancel {}
            assertTrue(gate.busy.value)
            assertFalse(gate.start(this, MapMutationGate.Kind.PURGE) { error("raced HTTP") })
        } finally { unblock.countDown() }
        withTimeout(5000) { gate.busy.first { !it } }
        assertTrue(disconnected.get())
        assertFalse(returned.get())
    }
}
