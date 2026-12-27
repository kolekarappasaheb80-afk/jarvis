package com.jarvis.assistant.util

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import java.io.File

/**
 * Hardware capability profiler tailored for low-RAM and 32-bit ARM devices such as the
 * Samsung Galaxy Tab A 8.0 (2019, SM-T295: Android 11, 2 GB RAM, 32 GB storage, armeabi-v7a).
 */
object DeviceProfile {

    enum class MemoryTier {
        /** 2.5 GB or less (e.g. 2 GB tablets/phones) or flagged `isLowRamDevice`. */
        CONSTRAINED_2GB,
        /** Up to ~4.5 GB RAM. */
        MODEST_4GB,
        /** Over 4.5 GB RAM. */
        STANDARD,
    }

    const val CONSTRAINED_BYTES = 2_600_000_000L
    const val MODEST_BYTES = 4_500_000_000L

    /** Minimum free storage buffer kept after extracting a downloaded model. */
    const val STORAGE_SAFETY_MARGIN_BYTES = 250L * 1024 * 1024 // 250 MB

    /** Pure tier classifier (testable on JVM without Android framework mocks). */
    fun classifyMemory(totalMemBytes: Long, isLowRamDevice: Boolean): MemoryTier = when {
        isLowRamDevice -> MemoryTier.CONSTRAINED_2GB
        totalMemBytes in 1L..CONSTRAINED_BYTES -> MemoryTier.CONSTRAINED_2GB
        totalMemBytes in (CONSTRAINED_BYTES + 1L)..MODEST_BYTES -> MemoryTier.MODEST_4GB
        else -> MemoryTier.STANDARD
    }

    fun memoryTier(context: Context): MemoryTier {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return MemoryTier.MODEST_4GB
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return classifyMemory(info.totalMem, am.isLowRamDevice)
    }

    fun isConstrained(context: Context): Boolean = memoryTier(context) == MemoryTier.CONSTRAINED_2GB

    fun isLowMemory(context: Context): Boolean = memoryTier(context) != MemoryTier.STANDARD

    /** True when Android currently signals low-memory pressure. */
    fun isUnderMemoryPressure(context: Context): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info.lowMemory || (info.totalMem > 0L && info.availMem < (info.totalMem * 0.14).toLong())
    }

    /** True when running on a 32-bit ARM ABI (`armeabi-v7a` / `armeabi`). */
    fun isArm32(): Boolean {
        val abis = Build.SUPPORTED_ABIS.orEmpty()
        val hasArm64 = abis.any { it == "arm64-v8a" }
        val hasArm32 = abis.any { it == "armeabi-v7a" || it == "armeabi" }
        return hasArm32 && !hasArm64
    }

    /** Whether a large on-device LLM download should be permitted automatically on this hardware. */
    fun allowLocalLlm(totalMemBytes: Long, isLowRamDevice: Boolean): Boolean =
        classifyMemory(totalMemBytes, isLowRamDevice) != MemoryTier.CONSTRAINED_2GB

    fun allowLocalLlm(context: Context): Boolean = !isConstrained(context)

    /** Kokoro idle unload window tuned to RAM capacity to avoid Android LMK kills on 2 GB devices. */
    fun kokoroIdleUnloadMs(tier: MemoryTier): Long = when (tier) {
        MemoryTier.CONSTRAINED_2GB -> 60_000L // 1 minute
        MemoryTier.MODEST_4GB -> 180_000L     // 3 minutes
        MemoryTier.STANDARD -> 600_000L       // 10 minutes
    }

    /** Max character chunk length passed into Kokoro to cap peak native synthesis RAM. */
    fun kokoroMaxPiece(tier: MemoryTier): Int = when (tier) {
        MemoryTier.CONSTRAINED_2GB -> 60  // ~330 MB peak
        MemoryTier.MODEST_4GB -> 90       // ~380 MB peak
        MemoryTier.STANDARD -> 150        // ~440+ MB peak
    }

    /** Available bytes on the filesystem containing [dir], or -1 if unknown. */
    fun availableStorageBytes(dir: File): Long = runCatching {
        val target = if (dir.exists()) dir else (dir.parentFile ?: dir)
        StatFs(target.absolutePath).availableBytes
    }.getOrDefault(-1L)

    /** True when [availableBytes] leaves at least [STORAGE_SAFETY_MARGIN_BYTES] free after [requiredBytes]. */
    fun hasEnoughStorage(availableBytes: Long, requiredBytes: Long, safetyMarginBytes: Long = STORAGE_SAFETY_MARGIN_BYTES): Boolean {
        if (availableBytes < 0L) return true // unknown filesystem size: do not falsely block
        return availableBytes >= requiredBytes + safetyMarginBytes
    }
}
