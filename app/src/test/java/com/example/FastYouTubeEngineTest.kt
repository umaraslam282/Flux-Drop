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

    @Test
    fun cleanVideoPlaybackUrl_stripsChunkParamsAndPreservesTokens() {
        val raw = "https://rr1---sn-abc.googlevideo.com/videoplayback?expire=1799999999&itag=137&mime=video%2Fmp4&range=0-65535&rn=4&rbuf=12000&ump=1&pot=PoTokenXYZ&n=solvedN123&sig=abcSig"
        val cleaned = com.example.engine.WebViewYouTubeExtractor.cleanVideoPlaybackUrl(raw)

        assertTrue(cleaned.contains("expire=1799999999"))
        assertTrue(cleaned.contains("itag=137"))
        assertTrue(cleaned.contains("mime=video%2Fmp4"))
        assertTrue(cleaned.contains("pot=PoTokenXYZ"))
        assertTrue(cleaned.contains("n=solvedN123"))
        assertTrue(cleaned.contains("sig=abcSig"))
        assertFalse(cleaned.contains("range="))
        assertFalse(cleaned.contains("rn="))
        assertFalse(cleaned.contains("rbuf="))
        assertFalse(cleaned.contains("ump="))
    }

    @Test
    fun parseCapturedStreamMeta_classifiesProgressiveAdaptiveAndHls() {
        val prog = com.example.engine.WebViewYouTubeExtractor.parseCapturedStreamMeta(
            url = "https://rr1.googlevideo.com/videoplayback?itag=18&mime=video%2Fmp4&clen=5000000",
            isHls = false,
            userAgent = "TestUA",
            cookieHeader = null,
            referer = "https://m.youtube.com/"
        )
        assertTrue(prog != null && prog.isProgressive && prog.isVideo && prog.isAudio && !prog.isHlsManifest)
        assertEquals(18, prog?.itag)
        assertEquals(5_000_000L, prog?.contentLength)

        val adaptiveVideo = com.example.engine.WebViewYouTubeExtractor.parseCapturedStreamMeta(
            url = "https://rr1.googlevideo.com/videoplayback?itag=137&mime=video%2Fmp4&clen=12000000",
            isHls = false,
            userAgent = "TestUA",
            cookieHeader = null,
            referer = "https://m.youtube.com/"
        )
        assertTrue(adaptiveVideo != null && adaptiveVideo.isVideo && !adaptiveVideo.isAudio && !adaptiveVideo.isProgressive)

        val adaptiveAudio = com.example.engine.WebViewYouTubeExtractor.parseCapturedStreamMeta(
            url = "https://rr1.googlevideo.com/videoplayback?itag=140&mime=audio%2Fmp4&clen=2000000",
            isHls = false,
            userAgent = "TestUA",
            cookieHeader = null,
            referer = "https://m.youtube.com/"
        )
        assertTrue(adaptiveAudio != null && adaptiveAudio.isAudio && !adaptiveAudio.isVideo && !adaptiveAudio.isProgressive)

        val hls = com.example.engine.WebViewYouTubeExtractor.parseCapturedStreamMeta(
            url = "https://manifest.googlevideo.com/api/manifest/hls_variant/index.m3u8",
            isHls = true,
            userAgent = "TestUA",
            cookieHeader = "SID=1",
            referer = "https://m.youtube.com/"
        )
        assertTrue(hls != null && hls.isHlsManifest && hls.isVideo && hls.isAudio)
    }

    @Test
    fun parseHlsMasterPlaylist_extractsVariantsAndAudioGroups() {
        val m3u8 = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio-aac",NAME="English",DEFAULT=YES,URI="audio/aac_128.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360,AUDIO="audio-aac"
            video/360p.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720,AUDIO="audio-aac"
            https://manifest.googlevideo.com/hls/720p.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080,AUDIO="audio-aac"
            video/1080p.m3u8
        """.trimIndent()

        val parsed = com.example.engine.WebViewYouTubeExtractor.parseHlsMasterPlaylist(
            content = m3u8,
            baseUrl = "https://manifest.googlevideo.com/api/manifest/master.m3u8"
        )

        assertEquals(3, parsed.videoVariants.size)
        assertEquals(360, parsed.videoVariants[0].height)
        assertEquals("https://manifest.googlevideo.com/api/manifest/video/360p.m3u8", parsed.videoVariants[0].url)
        assertEquals(720, parsed.videoVariants[1].height)
        assertEquals("https://manifest.googlevideo.com/hls/720p.m3u8", parsed.videoVariants[1].url)
        assertEquals(1080, parsed.videoVariants[2].height)
        assertEquals("https://manifest.googlevideo.com/api/manifest/video/1080p.m3u8", parsed.videoVariants[2].url)
        assertEquals("https://manifest.googlevideo.com/api/manifest/audio/aac_128.m3u8", parsed.audioTracks["audio-aac"])
        assertEquals("https://manifest.googlevideo.com/api/manifest/audio/aac_128.m3u8", parsed.fallbackAudioUrl)
    }
}
