package com.example.myapplication

import com.example.myapplication.data.repository.speedKmhOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeedConversionTest {

    @Test
    fun metersPerSecondIsMultipliedBy3_6() {
        assertEquals(36f, speedKmhOrNull(hasSpeed = true, speedMps = 10f)!!, 0.001f)
        assertEquals(37.04f, speedKmhOrNull(hasSpeed = true, speedMps = 10.28888f)!!, 0.01f)
    }

    @Test
    fun zeroSpeedIsShownAsZero() {
        assertEquals(0f, speedKmhOrNull(hasSpeed = true, speedMps = 0f)!!, 0f)
    }

    @Test
    fun missingSpeedReturnsNull() {
        assertNull(speedKmhOrNull(hasSpeed = false, speedMps = 12f))
    }

    @Test
    fun invalidSpeedReturnsNull() {
        assertNull(speedKmhOrNull(hasSpeed = true, speedMps = -1f))
        assertNull(speedKmhOrNull(hasSpeed = true, speedMps = Float.NaN))
        assertNull(speedKmhOrNull(hasSpeed = true, speedMps = Float.POSITIVE_INFINITY))
    }
}
