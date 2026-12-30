package com.notificationcompress.data

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoWatermarkTest {

    @Test
    fun noPendingVideos_advancesWatermarkToLatestReadyVideo() {
        val result = VideoRepository.computeNextWatermarkFromPositions(
            currentDateAddedSec = 100L,
            currentVideoId = 1L,
            readyPositions = listOf(
                WatermarkPosition(dateAddedSec = 110L, videoId = 2L),
                WatermarkPosition(dateAddedSec = 120L, videoId = 3L),
            ),
            earliestPendingDateAddedSec = null,
        )

        assertEquals(WatermarkPosition(dateAddedSec = 120L, videoId = 3L), result)
    }

    @Test
    fun pendingVideoEarlierThanReadyVideo_holdsWatermarkBeforePending() {
        // Video id=5 started recording at t=105 (still IS_PENDING=1),
        // while short video id=6 was created and finished at t=110.
        val result = VideoRepository.computeNextWatermarkFromPositions(
            currentDateAddedSec = 100L,
            currentVideoId = 1L,
            readyPositions = listOf(
                WatermarkPosition(dateAddedSec = 102L, videoId = 4L),
                WatermarkPosition(dateAddedSec = 110L, videoId = 6L),
            ),
            earliestPendingDateAddedSec = 105L,
        )

        // Advances past id=4 (t=102 < 105), but does NOT jump past pending t=105
        assertEquals(WatermarkPosition(dateAddedSec = 102L, videoId = 4L), result)
    }

    @Test
    fun pendingVideoAtSameSecondAsReadyVideo_doesNotSkipPending() {
        val result = VideoRepository.computeNextWatermarkFromPositions(
            currentDateAddedSec = 100L,
            currentVideoId = 1L,
            readyPositions = listOf(
                WatermarkPosition(dateAddedSec = 105L, videoId = 6L),
            ),
            earliestPendingDateAddedSec = 105L,
        )

        assertEquals(WatermarkPosition(dateAddedSec = 100L, videoId = 1L), result)
    }
}
