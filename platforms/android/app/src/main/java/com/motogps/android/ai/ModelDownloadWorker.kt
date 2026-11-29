package com.motogps.android.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.StatFs
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Resumable background downloader for the local Gemma 4 E2B LiteRT-LM model.
 *
 * Uses HTTP Range (`206 Partial Content`) onto a `.tmp` file inside
 * `getExternalFilesDir("models")`, checks free disk space with [StatFs], updates
 * a `dataSync` foreground notification every 500 ms, and atomically moves the
 * temporary file to its final path only when its size matches `totalBytes`.
 */
class ModelDownloadWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    private val notificationManager: NotificationManager? =
        applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

    override suspend fun getForegroundInfo(): ForegroundInfo =
        createForegroundInfo(progress = 0, downloadedMb = 0L, totalMb = 0L, indeterminate = true)

    override suspend fun doWork(): Result {
        ensureNotificationChannel()
        try {
            setForeground(
                createForegroundInfo(
                    progress = 0,
                    downloadedMb = 0L,
                    totalMb = 0L,
                    indeterminate = true
                )
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w(TAG, "Unable to promote download worker to foreground service", e)
        }

        val modelsDir = MotoAiModelStorage.modelsDir(applicationContext)
        if (modelsDir == null || (!modelsDir.exists() && !modelsDir.mkdirs())) {
            return failureResult("Archiviazione esterna non disponibile")
        }

        val finalFile = File(modelsDir, MotoAiModelStorage.MODEL_FILE_NAME)
        val tempFile = File(modelsDir, MotoAiModelStorage.TEMP_FILE_NAME)

        if (finalFile.isFile && finalFile.length() > 0L) {
            if (tempFile.exists()) {
                tempFile.delete()
            }
            val sizeMb = MotoAiModelStorage.bytesToMb(finalFile.length())
            val doneData = workDataOf(
                KEY_PROGRESS to 100,
                KEY_DOWNLOADED_MB to sizeMb,
                KEY_TOTAL_MB to sizeMb
            )
            setProgress(doneData)
            return Result.success(doneData)
        }

        val existingTempBytes = if (tempFile.isFile) tempFile.length() else 0L
        val availableBytes = try {
            StatFs(modelsDir.absolutePath).availableBytes
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            return failureResult("Impossibile verificare lo spazio libero: ${e.message}")
        }

        if (!MotoAiModelStorage.hasEnoughStorageSpace(availableBytes, existingTempBytes)) {
            return failureResult("Spazio libero insufficiente (richiesti almeno 3 GB)")
        }

        if (existingTempBytes > 0L) {
            emitProgress(
                downloadedBytes = existingTempBytes,
                totalBytes = -1L,
                forceNotification = true
            )
        }

        return withContext(Dispatchers.IO) {
            try {
                downloadWithResume(
                    modelsDir = modelsDir,
                    tempFile = tempFile,
                    finalFile = finalFile,
                    initialExistingBytes = existingTempBytes,
                    allowFreshRestart = true
                )
            } catch (e: IOException) {
                if (isStopped || !currentCoroutineContext().isActive) {
                    throw CancellationException("Download annullato").apply { initCause(e) }
                }
                Log.w(TAG, "Download I/O error (partial progress preserved)", e)
                failureResult(e.message ?: "Errore di rete durante il download")
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.e(TAG, "Unexpected download failure", e)
                failureResult(e.message ?: "Errore imprevisto durante il download")
            }
        }
    }

    private suspend fun downloadWithResume(
        modelsDir: File,
        tempFile: File,
        finalFile: File,
        initialExistingBytes: Long,
        allowFreshRestart: Boolean
    ): Result {
        val requestBuilder = Request.Builder()
            .url(MotoAiModelStorage.MODEL_URL)
        if (initialExistingBytes > 0L) {
            requestBuilder.header("Range", "bytes=$initialExistingBytes-")
        }

        val call = httpClient.newCall(requestBuilder.build())
        val cancellationHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
            if (cause != null) {
                call.cancel()
            }
        }

        var shouldRestartFresh = false
        try {
            call.execute().use { response ->
                if (isStopped) {
                    throw CancellationException("Download annullato")
                }
                currentCoroutineContext().ensureActive()

                val code = response.code

                if (code == 416 && initialExistingBytes > 0L) {
                    val serverTotal = MotoAiModelStorage.parseUnsatisfiedContentRangeTotal(
                        response.header("Content-Range")
                    )
                    if (serverTotal != null && serverTotal > 0L && initialExistingBytes == serverTotal) {
                        return finalizeCompletedFile(tempFile, finalFile, serverTotal)
                    }
                    if (allowFreshRestart) {
                        tempFile.delete()
                        shouldRestartFresh = true
                        return@use
                    }
                    return failureResult("Intervallo HTTP 416 non valido")
                }

                if (code != 200 && code != 206) {
                    return failureResult("Errore server HTTP $code")
                }

                val body = response.body ?: return failureResult("Risposta vuota dal server")

                val appendMode: Boolean
                val startingBytes: Long
                val totalBytes: Long

                if (code == 206 && initialExistingBytes > 0L) {
                    val parsedRange = MotoAiModelStorage.parsePartialContentRange(
                        response.header("Content-Range")
                    )
                    if (parsedRange == null || parsedRange.startByte != initialExistingBytes) {
                        if (allowFreshRestart) {
                            tempFile.delete()
                            shouldRestartFresh = true
                            return@use
                        }
                        return failureResult("Intestazione Content-Range non coerente")
                    }
                    appendMode = true
                    startingBytes = initialExistingBytes
                    val bodyLen = body.contentLength()
                    totalBytes = parsedRange.totalBytes
                        ?: if (bodyLen > 0L) startingBytes + bodyLen else -1L
                } else {
                    appendMode = false
                    startingBytes = 0L
                    totalBytes = body.contentLength()
                }

                if (totalBytes > 0L) {
                    val remainingBytes = (totalBytes - startingBytes).coerceAtLeast(0L)
                    val freeBytes = StatFs(modelsDir.absolutePath).availableBytes
                    if (freeBytes < remainingBytes) {
                        return failureResult("Spazio insufficiente per completare il download")
                    }
                }

                var downloadedBytes = startingBytes
                var lastUpdateElapsedMs = 0L
                val buffer = ByteArray(BUFFER_SIZE_BYTES)

                emitProgress(downloadedBytes, totalBytes, forceNotification = true)

                body.byteStream().use { input ->
                    FileOutputStream(tempFile, appendMode).use { output ->
                        while (true) {
                            if (isStopped) {
                                throw CancellationException("Download annullato")
                            }
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloadedBytes += read

                            val now = SystemClock.elapsedRealtime()
                            if (now - lastUpdateElapsedMs >= NOTIFICATION_UPDATE_INTERVAL_MS) {
                                lastUpdateElapsedMs = now
                                emitProgress(downloadedBytes, totalBytes, forceNotification = true)
                            }
                        }
                        output.flush()
                    }
                }

                if (isStopped) {
                    throw CancellationException("Download annullato")
                }
                currentCoroutineContext().ensureActive()

                val actualSize = tempFile.length()
                if (totalBytes <= 0L) {
                    return failureResult("Dimensione totale sconosciuta: impossibile verificare il file")
                }
                if (actualSize > totalBytes) {
                    tempFile.delete()
                    return failureResult("Dimensione file incoerente ($actualSize > $totalBytes byte)")
                }
                if (actualSize != totalBytes) {
                    return failureResult("Download incompleto ($actualSize / $totalBytes byte)")
                }

                return finalizeCompletedFile(tempFile, finalFile, totalBytes)
            }
        } finally {
            cancellationHandle.dispose()
        }

        if (shouldRestartFresh) {
            return downloadWithResume(
                modelsDir = modelsDir,
                tempFile = tempFile,
                finalFile = finalFile,
                initialExistingBytes = 0L,
                allowFreshRestart = false
            )
        }

        return failureResult("Download non completato")
    }

    private suspend fun finalizeCompletedFile(
        tempFile: File,
        finalFile: File,
        totalBytes: Long
    ): Result {
        if (!tempFile.isFile || tempFile.length() != totalBytes) {
            return failureResult("Verifica dimensione finale non riuscita")
        }
        moveAtomically(tempFile, finalFile)
        val totalMb = MotoAiModelStorage.bytesToMb(totalBytes)
        val doneData = workDataOf(
            KEY_PROGRESS to 100,
            KEY_DOWNLOADED_MB to totalMb,
            KEY_TOTAL_MB to totalMb
        )
        setProgress(doneData)
        return Result.success(doneData)
    }

    private fun moveAtomically(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
        }
    }

    private suspend fun emitProgress(
        downloadedBytes: Long,
        totalBytes: Long,
        forceNotification: Boolean
    ) {
        if (isStopped) {
            throw CancellationException("Download annullato")
        }
        currentCoroutineContext().ensureActive()

        val downloadedMb = MotoAiModelStorage.bytesToMb(downloadedBytes)
        val totalMb = if (totalBytes > 0L) MotoAiModelStorage.bytesToMb(totalBytes) else 0L
        val progress = if (totalBytes > 0L) {
            ((downloadedBytes.toDouble() / totalBytes.toDouble()) * 100.0)
                .toInt()
                .coerceIn(0, 100)
        } else {
            0
        }

        setProgress(
            workDataOf(
                KEY_PROGRESS to progress,
                KEY_DOWNLOADED_MB to downloadedMb,
                KEY_TOTAL_MB to totalMb
            )
        )

        if (forceNotification && !isStopped && currentCoroutineContext().isActive) {
            val notification = buildNotification(
                progress = progress,
                downloadedMb = downloadedMb,
                totalMb = totalMb,
                indeterminate = totalBytes <= 0L
            )
            try {
                notificationManager?.notify(NOTIFICATION_ID, notification)
            } catch (_: SecurityException) {
                // Notification permission may be withheld on Android 13+; foreground info remains active.
            }
        }
    }

    private fun createForegroundInfo(
        progress: Int,
        downloadedMb: Long,
        totalMb: Long,
        indeterminate: Boolean
    ): ForegroundInfo {
        val notification = buildNotification(progress, downloadedMb, totalMb, indeterminate)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(
        progress: Int,
        downloadedMb: Long,
        totalMb: Long,
        indeterminate: Boolean
    ): Notification {
        val contentText = if (totalMb > 0L) {
            "$downloadedMb MB / $totalMb MB ($progress%)"
        } else if (downloadedMb > 0L) {
            "$downloadedMb MB scaricati..."
        } else {
            "Connessione in corso..."
        }

        val cancelIntent = WorkManager.getInstance(applicationContext)
            .createCancelPendingIntent(id)

        return NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setContentTitle("Download modello AI Gemma 4 E2B")
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setProgress(100, progress.coerceIn(0, 100), indeterminate)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Annulla", cancelIntent)
            .build()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Download modello AI offline",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Avanzamento download modello AI Gemma 4 E2B"
            }
            notificationManager?.createNotificationChannel(channel)
        }
    }

    private fun failureResult(message: String): Result =
        Result.failure(workDataOf(KEY_ERROR to message))

    companion object {
        private const val TAG = "ModelDownloadWorker"

        const val UNIQUE_WORK_NAME = "moto_ai_gemma4_model_download"
        const val KEY_PROGRESS = "progress"
        const val KEY_DOWNLOADED_MB = "downloaded_mb"
        const val KEY_TOTAL_MB = "total_mb"
        const val KEY_ERROR = "error"

        const val CHANNEL_ID = "MotoGPS_Model_Download_Channel"
        const val NOTIFICATION_ID = 1002
        private const val NOTIFICATION_UPDATE_INTERVAL_MS = 500L
        private const val BUFFER_SIZE_BYTES = 64 * 1024

        private val httpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
        }
    }
}
