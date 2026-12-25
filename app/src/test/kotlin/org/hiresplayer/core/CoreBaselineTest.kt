// SPDX-License-Identifier: MIT
package org.hiresplayer.core

import org.hiresplayer.core.audio.AudioHeaderParser
import org.hiresplayer.core.audio.AudioParseResult
import org.hiresplayer.core.audio.InMemoryOboeSimulator
import org.hiresplayer.core.compliance.MitLocalStandardsValidator
import org.hiresplayer.core.library.LocalLibraryManager
import org.hiresplayer.core.lyrics.LrcParser
import org.hiresplayer.core.lyrics.LyricsScrollController
import org.hiresplayer.core.model.AudioFormatCodec
import org.hiresplayer.core.model.AudioTrack
import org.hiresplayer.core.model.HiResTier
import org.hiresplayer.core.player.PlayerController
import org.hiresplayer.core.spectrogram.AuthenticityVerdict
import org.hiresplayer.core.spectrogram.FftEngine
import org.hiresplayer.core.spectrogram.SpectrogramAuthenticityAnalyzer
import org.hiresplayer.core.ytmusic.HttpYouTubeMusicClient
import org.hiresplayer.core.ytmusic.LocalModeBlockedException
import org.hiresplayer.core.ytmusic.YouTubeMusicConfig
import org.hiresplayer.core.ytmusic.YouTubeMusicSpectrogramComparator
import org.hiresplayer.core.ytmusic.YouTubeMusicStreamProfile
import org.hiresplayer.core.ytmusic.YtmComparisonVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/**
 * Baseline unit tests verifying core SonoraOboe subsystems prior to Neon/Helium persona QA.
 */
class CoreBaselineTest {

    /** Verifies FLAC 24-bit/96kHz STREAMINFO + VORBIS_COMMENT parsing and Hi-Res classification. */
    @Test
    fun parsesHiResFlacHeaderAndVorbisTags() {
        val bytes = TestSignalFactory.buildFlacBytes(
            sampleRateHz = 96_000,
            channels = 2,
            bitDepth = 24,
            totalSamples = 96_000L * 180L,
            comments = mapOf("TITLE" to "Andes Echo", "ARTIST" to "Sonora", "ISRC" to "CLSON2600001")
        )
        val res = AudioHeaderParser.parse(bytes)
        assertTrue(res is AudioParseResult.Success)
        val h = (res as AudioParseResult.Success).header
        assertEquals(AudioFormatCodec.FLAC, h.codec)
        assertEquals(96_000, h.sampleRateHz)
        assertEquals(24, h.bitDepth)
        assertEquals("CLSON2600001", h.isrc)
        assertEquals(180_000L, h.durationMs)
    }

    /** Verifies WAV 24-bit mono extraction round-trips faithfully for spectrogram analysis. */
    @Test
    fun parsesWav24BitAndExtractsSamples() {
        val sine = TestSignalFactory.sineWave(4096, 96_000, 1000.0, 0.5)
        val wav = TestSignalFactory.buildWavBytes(96_000, 1, 24, sine)
        val res = AudioHeaderParser.parse(wav, extractWavMonoSamples = true)
        assertTrue(res is AudioParseResult.Success)
        val h = (res as AudioParseResult.Success).header
        assertEquals(4096, h.pcmSamplesMono.size)
        assertTrue(abs(h.pcmSamplesMono[24] - sine[24]) < 0.001f)
    }

    /** Verifies PlayerController opens Hi-Res tracks over Oboe simulator and handles basic transport. */
    @Test
    fun playerControllerOpensHiResTrackAndRespectsTransport() {
        val sim = InMemoryOboeSimulator()
        val controller = PlayerController(sim)
        val track = AudioTrack(
            id = "t1", title = "Viento", artist = "Los Andes", album = "Hi-Res Live",
            folderPath = "/Music/HiRes", filePath = "/Music/HiRes/viento.flac",
            codec = AudioFormatCodec.FLAC, sampleRateHz = 192_000, bitDepth = 24,
            channels = 2, bitrateKbps = 5200, durationMs = 240_000
        )
        assertEquals(HiResTier.HI_RES_ULTRA, track.hiResTier)
        controller.setQueue(listOf(track), autoPlay = true)
        val snap = controller.getSnapshot()
        assertTrue(snap.telemetry.isOpen && snap.telemetry.isExclusive)
        assertEquals(192_000, snap.telemetry.sampleRateHz)
        controller.pause()
        assertFalse(controller.getSnapshot().telemetry.isPlaying)
    }

    /** Verifies LRC parsing and binary-search line tracking with manual scroll grace period. */
    @Test
    fun lyricsParserAndScrollControllerTrackActiveLine() {
        var now = 1_000L
        val parsed = LrcParser.parse(
            """
            [ti:Luz del Sur]
            [ar:Test]
            [00:05.00]Primera línea
            [00:10.50]Segunda línea
            [00:20.00]Tercera línea
            """.trimIndent()
        )
        assertTrue(parsed.isSynced)
        val ctrl = LyricsScrollController(parsed, manualScrollGraceMs = 3_500L, clockMs = { now })
        assertEquals(1, ctrl.findActiveLineIndex(12_000L))
        ctrl.onUserManualScroll(2)
        assertFalse(ctrl.isAutoScrollActive())
        now += 4_000L
        assertTrue(ctrl.isAutoScrollActive())
    }

    /** Verifies FFT normalization puts a unit sine wave peak near 0 dBFS. */
    @Test
    fun fftNormalizesUnitSineNearZeroDbfs() {
        val sr = 48_000
        val sine = TestSignalFactory.sineWave(8192, sr, 3_000.0, 1.0)
        val spec = FftEngine.computeSpectrogram(sine, sr, fftSize = 4096, hopSize = 1024)
        val peak = spec.averageSpectrumDb.maxOrNull() ?: -120f
        assertTrue("Expected peak near 0 dBFS, got $peak", peak > -2.5f && peak <= 0.01f)
    }

    /** Verifies analyzer distinguishes genuine 40 kHz Hi-Res from 16 kHz lossy transcode. */
    @Test
    fun authenticityAnalyzerDetectsTrueHiResAndLossyTranscode() {
        val sr = 96_000
        val hiResSig = TestSignalFactory.bandLimitedSignal(16_384, sr, 40_000.0)
        val (_, hiReport) = SpectrogramAuthenticityAnalyzer.analyzeSamples(hiResSig, sr, 24)
        assertEquals(AuthenticityVerdict.AUTHENTIC_HIRES_100, hiReport.verdict)

        val lossySig = TestSignalFactory.bandLimitedSignal(16_384, sr, 16_000.0)
        val (_, lossyReport) = SpectrogramAuthenticityAnalyzer.analyzeSamples(lossySig, sr, 24)
        assertEquals(AuthenticityVerdict.LOSSY_TRANSCODE_DETECTED, lossyReport.verdict)
    }

    /** Verifies local-only YouTube Music blocking and differential spectrogram comparison. */
    @Test
    fun youTubeMusicBlocksNetworkInLocalModeAndComparesSpectra() {
        val client = HttpYouTubeMusicClient()
        var blocked = false
        try {
            client.searchTrack("test", YouTubeMusicConfig(localOnlyMode = true))
        } catch (_: LocalModeBlockedException) {
            blocked = true
        }
        assertTrue("Expected LocalModeBlockedException when localOnlyMode=true", blocked)

        val sr = 96_000
        val localSpec = FftEngine.computeSpectrogram(
            TestSignalFactory.bandLimitedSignal(16_384, sr, 36_000.0), sr, 4096, 1024
        )
        val ytmSpec = FftEngine.computeSpectrogram(
            TestSignalFactory.bandLimitedSignal(16_384, sr, 16_000.0), sr, 4096, 1024
        )
        val cmp = YouTubeMusicSpectrogramComparator.compareAgainstCaptured(localSpec, ytmSpec)
        assertEquals(YtmComparisonVerdict.VERIFIED_100_AUTHENTIC_LOSSLESS_OR_HIRES, cmp.verdict)
        assertTrue(cmp.masterMatchCorrelation > 0.9)

        val offlineCmp = YouTubeMusicSpectrogramComparator.compareAgainstOfflineProfile(
            localSpec, YouTubeMusicStreamProfile.YTM_AAC_140_128K
        )
        assertEquals(YtmComparisonVerdict.OFFLINE_PROFILE_ESTIMATE, offlineCmp.verdict)
    }

    /** Verifies M3U8 import blocks path traversal and remote URIs in local mode. */
    @Test
    fun localLibraryBlocksUnsafeM3u8Paths() {
        val mgr = LocalLibraryManager()
        val m3u = """
            #EXTM3U
            #EXTINF:120,Artist - Song
            /Music/Album/song.flac
            ../../etc/passwd
            https://evil.example/stream.mp3
        """.trimIndent()
        val res = mgr.importM3u8(m3u, localOnlyMode = true)
        assertEquals(listOf("/Music/Album/song.flac"), res.paths)
        assertEquals(2, res.rejectedPaths.size)
    }

    /** Verifies MIT license, SPDX headers, zero telemetry, and pure Kotlin core rules on repo. */
    @Test
    fun repositoryPassesMitAndLocalStandardsAudit() {
        val rootProp = System.getProperty("sonora.project.root") ?: "."
        val report = MitLocalStandardsValidator.auditRepository(File(rootProp))
        assertTrue("MIT LICENSE missing", report.mitLicensePresent)
        assertTrue("SPDX headers missing: ${report.spdxMissingFiles}", report.spdxMissingFiles.isEmpty())
        assertTrue("Default localOnlyMode must be true", report.defaultLocalOnlyVerified)
        assertTrue("Telemetry found: ${report.telemetryFindings}", report.telemetryFindings.isEmpty())
        assertTrue("Forbidden android.* imports: ${report.forbiddenCoreAndroidImports}", report.forbiddenCoreAndroidImports.isEmpty())
    }
}
