package com.example

import com.example.data.model.AudioFormatPreset
import com.example.data.model.DownloadMode
import com.example.data.model.DownloadRequestConfig
import com.example.data.model.VideoContainer
import com.example.data.model.VideoQualityPreset
import com.example.engine.FastStreamPlan
import com.example.engine.FastYouTubeEngine
import com.example.engine.InnertubeStream
import com.example.engine.ParsedYouTubePlayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FastYouTubeEngineTest {

    @Test
    fun extractVideoId_handlesAllYouTubeUrlFormats() {
        assertEquals("jNQXAC9IVRw", FastYouTubeEngine.extractVideoId("https://www.youtube.com/watch?v=jNQXAC9IVRw"))
        assertEquals("jNQXAC9IVRw", FastYouTubeEngine.extractVideoId("https://youtu.be/jNQXAC9IVRw?si=abc123"))
        assertEquals("jNQXAC9IVRw", FastYouTubeEngine.extractVideoId("https://youtube.com/shorts/jNQXAC9IVRw?feature=share"))
        assertEquals("jNQXAC9IVRw", FastYouTubeEngine.extractVideoId("https://m.youtube.com/watch?list=PL123&v=jNQXAC9IVRw&t=12s"))
        assertEquals("jNQXAC9IVRw", FastYouTubeEngine.extractVideoId("https://music.youtube.com/watch?v=jNQXAC9IVRw"))
        assertEquals("jNQXAC9IVRw", FastYouTubeEngine.extractVideoId("https://www.youtube.com/live/jNQXAC9IVRw"))
        assertNull(FastYouTubeEngine.extractVideoId("https://www.instagram.com/reel/Cx12345/"))
    }

    @Test
    fun buildSapisidHash_producesValidSha1Format() {
        val header = FastYouTubeEngine.buildSapisidHash(
            sapisid = "test_sapisid_value",
            origin = "https://www.youtube.com",
            epochSeconds = 1700000000L
        )
        assertTrue(header.startsWith("SAPISIDHASH 1700000000_"))
        val hashPart = header.substringAfter('_')
        assertEquals(40, hashPart.length)
        assertTrue(hashPart.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun canHandleRequest_routesStandardYouTubeAndDelegatesSpecialModes() {
        val engine = FastYouTubeEngine(null, null)
        assertTrue(engine.canHandleRequest(DownloadRequestConfig(url = "https://youtu.be/jNQXAC9IVRw")))
        assertTrue(
            engine.canHandleRequest(
                DownloadRequestConfig(
                    url = "https://www.youtube.com/shorts/jNQXAC9IVRw",
                    mode = DownloadMode.AUDIO,
                    audioFormat = AudioFormatPreset.MP3
                )
            )
        )
        assertFalse(engine.canHandleRequest(DownloadRequestConfig(url = "https://www.instagram.com/reel/abc123/")))
        assertFalse(
            engine.canHandleRequest(
                DownloadRequestConfig(url = "https://youtu.be/jNQXAC9IVRw", downloadWholePlaylist = true)
            )
        )
        assertFalse(
            engine.canHandleRequest(
                DownloadRequestConfig(url = "https://youtu.be/jNQXAC9IVRw", sponsorBlock = true)
            )
        )
        assertFalse(
            engine.canHandleRequest(
                DownloadRequestConfig(url = "https://youtu.be/jNQXAC9IVRw", trimStart = "0:10")
            )
        )
    }

    @Test
    fun selectStreamPlan_picksOptimalStreamsFor1080p_360p_andAudio() {
        val player = ParsedYouTubePlayer(
            videoId = "jNQXAC9IVRw",
            title = "Me at the zoo",
            author = "jawed",
            durationSeconds = 19L,
            thumbnailUrl = "https://i.ytimg.com/vi/jNQXAC9IVRw/hqdefault.jpg",
            clientUserAgent = "TestUA",
            clientLabel = "android_vr",
            streams = listOf(
                InnertubeStream(
                    itag = 18,
                    url = "https://example.googlevideo.com/prog360.mp4",
                    mimeType = "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"",
                    width = 640,
                    height = 360,
                    bitrate = 500_000,
                    contentLength = 2_000_000L,
                    hasVideo = true,
                    hasAudio = true,
                    isProgressive = true
                ),
                InnertubeStream(
                    itag = 137,
                    url = "https://example.googlevideo.com/v1080.mp4",
                    mimeType = "video/mp4; codecs=\"avc1.640028\"",
                    width = 1920,
                    height = 1080,
                    bitrate = 4_500_000,
                    contentLength = 15_000_000L,
                    hasVideo = true,
                    hasAudio = false,
                    isProgressive = false
                ),
                InnertubeStream(
                    itag = 140,
                    url = "https://example.googlevideo.com/a128.m4a",
                    mimeType = "audio/mp4; codecs=\"mp4a.40.2\"",
                    width = 0,
                    height = 0,
                    bitrate = 128_000,
                    contentLength = 1_000_000L,
                    hasVideo = false,
                    hasAudio = true,
                    isProgressive = false
                )
            )
        )

        val engine = FastYouTubeEngine(null, null)

        // 1080p MP4 -> adaptive pair (itag 137 + itag 140)
        val hdPlan = engine.selectStreamPlan(
            player,
            DownloadRequestConfig(
                url = "https://youtu.be/jNQXAC9IVRw",
                mode = DownloadMode.VIDEO,
                videoQuality = VideoQualityPreset.FHD_1080,
                container = VideoContainer.MP4
            )
        )
        assertTrue(hdPlan is FastStreamPlan.AdaptivePair)
        val pair = hdPlan as FastStreamPlan.AdaptivePair
        assertEquals(137, pair.video.itag)
        assertEquals(140, pair.audio.itag)

        // 360p MP4 -> single progressive stream (itag 18, zero muxing!)
        val sdPlan = engine.selectStreamPlan(
            player,
            DownloadRequestConfig(
                url = "https://youtu.be/jNQXAC9IVRw",
                mode = DownloadMode.VIDEO,
                videoQuality = VideoQualityPreset.LOW_360,
                container = VideoContainer.MP4
            )
        )
        assertTrue(sdPlan is FastStreamPlan.SingleStream)
        assertEquals(18, (sdPlan as FastStreamPlan.SingleStream).stream.itag)

        // M4A Audio -> direct itag 140 with zero transcoding!
        val m4aPlan = engine.selectStreamPlan(
            player,
            DownloadRequestConfig(
                url = "https://youtu.be/jNQXAC9IVRw",
                mode = DownloadMode.AUDIO,
                audioFormat = AudioFormatPreset.M4A
            )
        )
        assertTrue(m4aPlan is FastStreamPlan.SingleStream)
        val m4aSingle = m4aPlan as FastStreamPlan.SingleStream
        assertEquals(140, m4aSingle.stream.itag)
        assertFalse(m4aSingle.needsAudioTranscode)
    }
}
