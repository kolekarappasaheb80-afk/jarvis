package com.jarvis.assistant.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceProfileTest {

    @Test
    fun classifies2GbAndLowRamDevicesAsConstrained() {
        assertEquals(DeviceProfile.MemoryTier.CONSTRAINED_2GB, DeviceProfile.classifyMemory(2_000_000_000L, false))
        assertEquals(DeviceProfile.MemoryTier.CONSTRAINED_2GB, DeviceProfile.classifyMemory(6_000_000_000L, true))
        assertFalse(DeviceProfile.allowLocalLlm(2_000_000_000L, false))
    }

    @Test
    fun classifies4GbAndStandardDevicesCorrectly() {
        assertEquals(DeviceProfile.MemoryTier.MODEST_4GB, DeviceProfile.classifyMemory(3_800_000_000L, false))
        assertEquals(DeviceProfile.MemoryTier.STANDARD, DeviceProfile.classifyMemory(8_000_000_000L, false))
        assertTrue(DeviceProfile.allowLocalLlm(4_000_000_000L, false))
    }

    @Test
    fun tunesKokoroLimitsByMemoryTier() {
        assertEquals(60, DeviceProfile.kokoroMaxPiece(DeviceProfile.MemoryTier.CONSTRAINED_2GB))
        assertEquals(90, DeviceProfile.kokoroMaxPiece(DeviceProfile.MemoryTier.MODEST_4GB))
        assertEquals(150, DeviceProfile.kokoroMaxPiece(DeviceProfile.MemoryTier.STANDARD))
        assertTrue(
            DeviceProfile.kokoroIdleUnloadMs(DeviceProfile.MemoryTier.CONSTRAINED_2GB) <
                DeviceProfile.kokoroIdleUnloadMs(DeviceProfile.MemoryTier.STANDARD),
        )
    }

    @Test
    fun enforcesStorageSafetyMargin() {
        val margin = 250L * 1024 * 1024
        assertFalse(DeviceProfile.hasEnoughStorage(300L * 1024 * 1024, 150L * 1024 * 1024, margin))
        assertTrue(DeviceProfile.hasEnoughStorage(500L * 1024 * 1024, 150L * 1024 * 1024, margin))
        assertTrue(DeviceProfile.hasEnoughStorage(-1L, 150L * 1024 * 1024, margin))
    }
}
