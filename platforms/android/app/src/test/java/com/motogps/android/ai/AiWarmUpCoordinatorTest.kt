package com.motogps.android.ai

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AiWarmUpCoordinatorTest {
    @Test fun setsNotDownloadedAndReturnsNullWhenModelFileIsAbsent() = runBlocking {
        val loadCount = AtomicInteger(0)
        val coordinator = AiWarmUpCoordinator(
            ioDispatcher = Dispatchers.Default,
            hasModelFile = { false },
            isNativeInitialized = { false },
            performLoad = { backend, _ ->
                loadCount.incrementAndGet()
                AiInitResult(activeBackend = backend, initDurationMs = 10L)
            }
        )

        assertEquals(AiModelState.NotDownloaded, coordinator.refreshAvailability())
        assertNull(coordinator.initializeIfNeeded())
        assertEquals(AiModelState.NotDownloaded, coordinator.warmUp())
        assertEquals(0, loadCount.get())
    }

    @Test fun deduplicatesConcurrentCallsIntoSingleFlightLoad() = runBlocking {
        val loadCount = AtomicInteger(0)
        val nativeReady = AtomicBoolean(false)
        val startedGate = CompletableDeferred<Unit>()
        val finishGate = CompletableDeferred<Unit>()

        val coordinator = AiWarmUpCoordinator(
            ioDispatcher = Dispatchers.Default,
            hasModelFile = { true },
            isNativeInitialized = { nativeReady.get() },
            performLoad = { backend, _ ->
                loadCount.incrementAndGet()
                startedGate.complete(Unit)
                finishGate.await()
                nativeReady.set(true)
                AiInitResult(activeBackend = backend, initDurationMs = 42L)
            }
        )

        val firstCaller = async(Dispatchers.Default) { coordinator.initializeIfNeeded() }
        startedGate.await()
        assertEquals(AiModelState.Initializing, coordinator.modelState.value)

        val concurrentCallers = (1..4).map {
            async(Dispatchers.Default) { coordinator.initializeIfNeeded() }
        }
        finishGate.complete(Unit)

        val results = (listOf(firstCaller) + concurrentCallers).awaitAll()
        assertEquals(1, loadCount.get())
        assertEquals(AiModelState.Ready, coordinator.modelState.value)
        assertTrue(results.all { it?.activeBackend == AiBackend.GPU && it.initDurationMs == 42L })

        // Subsequent warmUp / initializeIfNeeded returns immediately without reloading.
        val cached = coordinator.initializeIfNeeded()
        assertEquals(42L, cached?.initDurationMs)
        assertEquals(AiModelState.Ready, coordinator.warmUp())
        assertEquals(1, loadCount.get())
    }

    @Test fun absorbsWarmUpFailureIntoErrorStateAndAllowsCleanRetry() = runBlocking {
        val attempts = AtomicInteger(0)
        val nativeReady = AtomicBoolean(false)
        val filePresent = AtomicBoolean(true)

        val coordinator = AiWarmUpCoordinator(
            ioDispatcher = Dispatchers.Default,
            hasModelFile = { filePresent.get() },
            isNativeInitialized = { nativeReady.get() },
            performLoad = { backend, _ ->
                if (attempts.incrementAndGet() == 1) {
                    throw IllegalStateException("GPU delegate init failed")
                }
                nativeReady.set(true)
                AiInitResult(activeBackend = backend, initDurationMs = 25L)
            },
            performUnload = {
                nativeReady.set(false)
            }
        )

        val failedState = coordinator.warmUp()
        assertTrue(failedState is AiModelState.Error)
        assertEquals("GPU delegate init failed", (failedState as AiModelState.Error).message)

        val retryResult = coordinator.initializeIfNeeded()
        assertNotNull(retryResult)
        assertEquals(AiModelState.Ready, coordinator.modelState.value)
        assertEquals(2, attempts.get())

        // Unloading before deletion resets to Idle / NotDownloaded cleanly.
        filePresent.set(false)
        coordinator.unload()
        assertEquals(AiModelState.NotDownloaded, coordinator.modelState.value)

        // Re-downloading later restores Idle and allows reload.
        filePresent.set(true)
        assertEquals(AiModelState.Idle, coordinator.refreshAvailability())
        assertEquals(AiModelState.Ready, coordinator.warmUp())
        assertEquals(3, attempts.get())
    }
}
