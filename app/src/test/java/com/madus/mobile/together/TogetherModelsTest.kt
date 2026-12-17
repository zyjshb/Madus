package com.madus.mobile.together

import com.madus.mobile.domain.MusicSourceType
import com.madus.mobile.domain.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TogetherModelsTest {
    @Test
    fun `toWsUrl converts http https ws wss cleanly`() {
        assertEquals("ws://1.14.70.149:8080/ws", TogetherPrefs.toWsUrl("http://1.14.70.149:8080"))
        assertEquals("wss://example.com/ws", TogetherPrefs.toWsUrl("https://example.com/"))
        assertEquals("ws://10.0.0.2:8080/ws", TogetherPrefs.toWsUrl("10.0.0.2:8080"))
        assertEquals("wss://room.test/ws", TogetherPrefs.toWsUrl("wss://room.test/"))
    }

    @Test
    fun `expectedPositionMs computes anchor drift only while playing`() {
        val paused = TogetherPlaybackInfo(
            isPlaying = false,
            anchorTimeSec = 42.5,
            anchorServerTimeMs = 1_000L,
            playbackRate = 1.5f,
        )
        assertEquals(42_500L, paused.expectedPositionMs(serverNowMs = 10_000L))

        val playing = paused.copy(isPlaying = true)
        // 9s elapsed * 1.5x = 13.5s -> 42.5 + 13.5 = 56.0s
        assertEquals(56_000L, playing.expectedPositionMs(serverNowMs = 10_000L))
    }

    @Test
    fun `TogetherMediaCodec preserves fallback metadata without Uri dependency`() {
        val track = Track(
            id = "BV1xx411c7mD_12345",
            title = "测试曲目",
            artist = "UP主A",
            coverUrl = "https://i0.hdslb.com/test.jpg",
            durationMs = 215_000L,
            source = MusicSourceType.BILIBILI,
            bvid = "BV1xx411c7mD",
            aid = "9988",
            cid = "12345",
        )
        // 纯 JVM 单元测试里 android.net.Uri 未 mock 时主要验证 Bilibili URL 字符串匹配与 sourceTag 规则
        val fallback = TogetherPlaybackInfo(
            videoUrl = "https://www.bilibili.com/video/BV1xx411c7mD",
            title = track.title,
            durationSec = 215.0,
            source = "bili:BV1xx411c7mD:12345",
        )
        val decoded = TogetherMediaCodec.decodeTrack(fallback)
        assertEquals("BV1xx411c7mD", decoded?.bvid)
        assertEquals(215_000L, decoded?.durationMs)
        assertTrue(decoded?.source == MusicSourceType.BILIBILI)

        assertNull(TogetherMediaCodec.decodeTrack(TogetherPlaybackInfo(videoUrl = "")))
    }

    @Test
    fun `TogetherClockCalibrator selects min RTT sample and ignores latency spikes`() {
        val cal = TogetherClockCalibrator(maxSamples = 5)
        // Normal sample: RTT = 20ms, client=1000, server=1050 -> offset = 1050 - (1000 + 10) = +40
        assertEquals(40L, cal.recordSample(clientTimeMs = 1_000L, serverTimeMs = 1_050L, nowMs = 1_020L))
        // Spike sample: RTT = 500ms, skewed offset -> should still return +40 from min-RTT sample
        assertEquals(40L, cal.recordSample(clientTimeMs = 2_000L, serverTimeMs = 2_500L, nowMs = 2_500L))
        // Better sample: RTT = 10ms, client=3000, server=3035 -> offset = 3035 - (3000 + 5) = +30
        assertEquals(30L, cal.recordSample(clientTimeMs = 3_000L, serverTimeMs = 3_035L, nowMs = 3_010L))
    }

    @Test
    fun `mergeHeartbeatMembers preserves host, away, and joinedAt`() {
        val current = listOf(
            TogetherMember(userId = "u_1", nickname = "房主", isHost = true, isAway = true, joinedAt = 100L),
            TogetherMember(userId = "u_2", nickname = "成员", isHost = false, isAway = false, joinedAt = 200L),
        )
        val incoming = listOf(
            TogetherMember(userId = "u_1", nickname = "房主", isHost = false, isMuted = true),
            TogetherMember(userId = "u_2", nickname = "成员", isHost = false, isSpeaking = true),
        )
        val merged = TogetherRoomManager.mergeHeartbeatMembers(current, incoming, hostId = "u_1")
        assertEquals(2, merged.size)
        assertTrue(merged[0].isHost)
        assertTrue(merged[0].isAway)
        assertTrue(merged[0].isMuted)
        assertEquals(100L, merged[0].joinedAt)
        assertTrue(merged[1].isSpeaking)
        assertEquals(200L, merged[1].joinedAt)
    }

    @Test
    fun `TogetherSyncDrift handles deadzone, nudge, seek, convergence restore, and grace window`() {
        // Inside grace window -> None even on huge drift
        assertEquals(
            TogetherSyncDrift.Decision.None,
            TogetherSyncDrift.evaluate(
                localPosMs = 0L,
                expectedMs = 10_000L,
                isPlaying = true,
                baseRate = 1.0f,
                rateCorrectionActive = false,
                inGraceWindow = true,
                canSeekNow = true,
            ),
        )

        // Deadzone (<= 450ms) -> None
        assertEquals(
            TogetherSyncDrift.Decision.None,
            TogetherSyncDrift.evaluate(
                localPosMs = 10_300L,
                expectedMs = 10_000L,
                isPlaying = true,
                baseRate = 1.0f,
                rateCorrectionActive = false,
                inGraceWindow = false,
                canSeekNow = true,
            ),
        )

        // Moderate behind (700ms) -> NudgeRate 1.05x
        assertEquals(
            TogetherSyncDrift.Decision.NudgeRate(1.05f),
            TogetherSyncDrift.evaluate(
                localPosMs = 9_300L,
                expectedMs = 10_000L,
                isPlaying = true,
                baseRate = 1.0f,
                rateCorrectionActive = false,
                inGraceWindow = false,
                canSeekNow = true,
            ),
        )

        // Converged (<= 180ms) while rateCorrectionActive -> RestoreRate
        assertEquals(
            TogetherSyncDrift.Decision.RestoreRate(1.25f),
            TogetherSyncDrift.evaluate(
                localPosMs = 10_100L,
                expectedMs = 10_000L,
                isPlaying = true,
                baseRate = 1.25f,
                rateCorrectionActive = true,
                inGraceWindow = false,
                canSeekNow = true,
            ),
        )

        // Large drift (> 2000ms) -> Seek when cooldown allows
        assertEquals(
            TogetherSyncDrift.Decision.Seek(10_000L),
            TogetherSyncDrift.evaluate(
                localPosMs = 7_000L,
                expectedMs = 10_000L,
                isPlaying = true,
                baseRate = 1.0f,
                rateCorrectionActive = false,
                inGraceWindow = false,
                canSeekNow = true,
            ),
        )

        // Paused drift (> 1200ms) -> Seek
        assertEquals(
            TogetherSyncDrift.Decision.Seek(10_000L),
            TogetherSyncDrift.evaluate(
                localPosMs = 8_500L,
                expectedMs = 10_000L,
                isPlaying = false,
                baseRate = 1.0f,
                rateCorrectionActive = false,
                inGraceWindow = false,
                canSeekNow = true,
            ),
        )
    }
}
