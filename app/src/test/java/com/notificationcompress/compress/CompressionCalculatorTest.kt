package com.notificationcompress.compress

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompressionCalculatorTest {

    @Test
    fun shortVideo_clampsToMaxBitrateAndKeepsOriginalResolution() {
        val plan = CompressionCalculator.calculatePlan(
            durationMs = 10_000L,
            targetMb = 20.0,
            originalWidth = 1920,
            originalHeight = 1080,
        )

        val expectedTargetBytes = (20.0 * 1024 * 1024 * 0.88).toLong()
        assertEquals(expectedTargetBytes, plan.targetBytes)
        assertEquals(128_000, plan.audioBitrateBps)
        assertEquals(12_000_000, plan.videoBitrateBps)
        assertNull(plan.targetHeight)
    }

    @Test
    fun longTenMinuteVideo_usesLowAudioBitrateAndDownscalesTo480p() {
        val plan = CompressionCalculator.calculatePlan(
            durationMs = 600_000L,
            targetMb = 20.0,
            originalWidth = 1920,
            originalHeight = 1080,
        )

        val expectedTargetBytes = (20.0 * 1024 * 1024 * 0.88).toLong()
        assertEquals(expectedTargetBytes, plan.targetBytes)
        assertEquals(48_000, plan.audioBitrateBps)
        assertTrue(plan.videoBitrateBps in 150_000 until 600_000)
        assertEquals(480, plan.targetHeight)
    }

    @Test
    fun mediumVideo_downscalesTo720pWith96kAudio() {
        val plan = CompressionCalculator.calculatePlan(
            durationMs = 120_000L,
            targetMb = 20.0,
            originalWidth = 1920,
            originalHeight = 1080,
        )

        assertEquals(96_000, plan.audioBitrateBps)
        assertTrue(plan.videoBitrateBps in 600_000 until 1_400_000)
        assertEquals(720, plan.targetHeight)
    }

    @Test
    fun fourKVideo_downscalesTo1080pAtModerateBitrate() {
        val plan = CompressionCalculator.calculatePlan(
            durationMs = 60_000L,
            targetMb = 20.0,
            originalWidth = 3840,
            originalHeight = 2160,
        )

        assertEquals(128_000, plan.audioBitrateBps)
        assertTrue(plan.videoBitrateBps in 1_400_000 until 4_500_000)
        assertEquals(1080, plan.targetHeight)
    }

    @Test
    fun smallVideo_neverUpscalesWhenShortEdgeBelowCap() {
        val plan = CompressionCalculator.calculatePlan(
            durationMs = 600_000L,
            targetMb = 20.0,
            originalWidth = 640,
            originalHeight = 360,
        )

        assertNull(plan.targetHeight)
    }

    @Test
    fun portraitVideo_usesShortEdgeForDownscaleCheck() {
        val plan = CompressionCalculator.calculatePlan(
            durationMs = 60_000L,
            targetMb = 20.0,
            originalWidth = 1080,
            originalHeight = 1920,
        )

        // Cap is 1080 and shortEdge is 1080, so no downscale needed
        assertNull(plan.targetHeight)
    }

    @Test
    fun unknownDimensions_appliesCapHeightWhenBitrateIsLow() {
        val plan = CompressionCalculator.calculatePlan(
            durationMs = 600_000L,
            targetMb = 20.0,
            originalWidth = 0,
            originalHeight = 0,
        )

        assertEquals(480, plan.targetHeight)
    }

    @Test
    fun tinyTargetSize_clampsTargetBytesAndMinVideoBitrate() {
        val plan = CompressionCalculator.calculatePlan(
            durationMs = 600_000L,
            targetMb = 0.05,
            originalWidth = 1920,
            originalHeight = 1080,
        )

        assertEquals(256 * 1024L, plan.targetBytes)
        assertEquals(48_000, plan.audioBitrateBps)
        assertEquals(150_000, plan.videoBitrateBps)
        assertEquals(480, plan.targetHeight)
    }

    @Test
    fun zeroDuration_coercesToOneSecondWithoutOverflow() {
        val plan = CompressionCalculator.calculatePlan(
            durationMs = 0L,
            targetMb = 10.0,
            originalWidth = 1920,
            originalHeight = 1080,
        )

        assertEquals(12_000_000, plan.videoBitrateBps)
        assertEquals(128_000, plan.audioBitrateBps)
        assertNull(plan.targetHeight)
    }

    @Test
    fun retryPlan_scalesDownBitrateAndCapsResolutionWhenOversized() {
        val initial = CompressionCalculator.calculatePlan(
            durationMs = 120_000L,
            targetMb = 20.0,
            originalWidth = 1920,
            originalHeight = 1080,
        )
        val maxAllowed = CompressionCalculator.maxAllowedBytes(20.0)
        val oversizedBytes = maxAllowed + 2 * 1024 * 1024L

        val retry1 = CompressionCalculator.calculateRetryPlan(
            previousPlan = initial,
            actualBytes = oversizedBytes,
            maxAllowedBytes = maxAllowed,
            originalWidth = 1920,
            originalHeight = 1080,
            attempt = 1,
        )

        assertTrue(retry1.videoBitrateBps < initial.videoBitrateBps)
        assertEquals(480, retry1.targetHeight)

        val retry2 = CompressionCalculator.calculateRetryPlan(
            previousPlan = retry1,
            actualBytes = oversizedBytes,
            maxAllowedBytes = maxAllowed,
            originalWidth = 1920,
            originalHeight = 1080,
            attempt = 2,
        )

        assertTrue(retry2.videoBitrateBps < retry1.videoBitrateBps)
        assertEquals(360, retry2.targetHeight)
    }
}
