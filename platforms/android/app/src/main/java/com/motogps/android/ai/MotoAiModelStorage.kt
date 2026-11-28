package com.motogps.android.ai

import android.content.Context
import java.io.File
import org.json.JSONObject

/**
 * Shared storage paths, download constants, and pure validation helpers for the
 * local Gemma 4 E2B LiteRT-LM model.
 */
object MotoAiModelStorage {
    const val MODEL_URL =
        "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm?download=true"
    const val MODELS_DIR_NAME = "models"
    const val MODEL_FILE_NAME = "gemma-4-E2B-it.litertlm"
    const val TEMP_FILE_NAME = "gemma-4-E2B-it.litertlm.tmp"

    /** Minimum free storage budget required (3 GiB), accounting for any existing partial `.tmp` file. */
    const val MIN_REQUIRED_FREE_BYTES = 3L * 1024L * 1024L * 1024L

    private const val BYTES_PER_MB = 1024L * 1024L
    private val VALID_CURVY_LEVELS = setOf("low", "medium", "high")
    private val PARTIAL_RANGE_REGEX =
        Regex("""^bytes\s+(\d+)-(\d+)/(\d+|\*)$""", RegexOption.IGNORE_CASE)
    private val UNSATISFIED_RANGE_REGEX =
        Regex("""^bytes\s+\*/(\d+)$""", RegexOption.IGNORE_CASE)

    data class PartialContentRange(
        val startByte: Long,
        val endByte: Long,
        val totalBytes: Long?
    )

    fun modelsDir(context: Context): File? =
        context.getExternalFilesDir(MODELS_DIR_NAME)

    fun finalModelFile(context: Context): File? =
        modelsDir(context)?.let { File(it, MODEL_FILE_NAME) }

    fun tempModelFile(context: Context): File? =
        modelsDir(context)?.let { File(it, TEMP_FILE_NAME) }

    fun installedModelSizeBytes(context: Context): Long =
        finalModelFile(context)?.takeIf { it.isFile && it.length() > 0L }?.length() ?: 0L

    fun tempModelSizeBytes(context: Context): Long =
        tempModelFile(context)?.takeIf { it.isFile && it.length() > 0L }?.length() ?: 0L

    fun isModelInstalled(context: Context): Boolean =
        installedModelSizeBytes(context) > 0L

    fun deleteModelFiles(context: Context): Boolean {
        val finalDeleted = finalModelFile(context)?.let { !it.exists() || it.delete() } ?: true
        val tempDeleted = tempModelFile(context)?.let { !it.exists() || it.delete() } ?: true
        return finalDeleted && tempDeleted
    }

    fun bytesToMb(bytes: Long): Long =
        bytes.coerceAtLeast(0L) / BYTES_PER_MB

    fun hasEnoughStorageSpace(
        availableBytes: Long,
        existingTempBytes: Long,
        requiredTotalBytes: Long = MIN_REQUIRED_FREE_BYTES
    ): Boolean {
        val safeExisting = existingTempBytes.coerceAtLeast(0L)
        val remainingNeeded = (requiredTotalBytes - safeExisting).coerceAtLeast(0L)
        return availableBytes >= remainingNeeded
    }

    fun parsePartialContentRange(header: String?): PartialContentRange? {
        val trimmed = header?.trim() ?: return null
        val match = PARTIAL_RANGE_REGEX.matchEntire(trimmed) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        if (end < start) return null
        val totalGroup = match.groupValues[3]
        val total = if (totalGroup == "*") null else totalGroup.toLongOrNull()
        return PartialContentRange(startByte = start, endByte = end, totalBytes = total)
    }

    fun parseUnsatisfiedContentRangeTotal(header: String?): Long? {
        val trimmed = header?.trim() ?: return null
        val match = UNSATISFIED_RANGE_REGEX.matchEntire(trimmed) ?: return null
        return match.groupValues[1].toLongOrNull()
    }

    fun isValidRouteJson(rawText: String): Boolean {
        val trimmed = rawText.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return false
        return try {
            val obj = JSONObject(trimmed)
            val curvyLevel = obj.optString("curvy_level", "")
            val maxDurationValid = obj.has("max_duration_min") &&
                (obj.isNull("max_duration_min") || obj.opt("max_duration_min") is Number)
            val destinationValid = obj.has("destination") &&
                (obj.isNull("destination") || obj.opt("destination") is String)
            destinationValid &&
                obj.opt("avoid_highways") is Boolean &&
                curvyLevel in VALID_CURVY_LEVELS &&
                obj.opt("is_round_trip") is Boolean &&
                maxDurationValid
        } catch (_: Exception) {
            false
        }
    }
}
