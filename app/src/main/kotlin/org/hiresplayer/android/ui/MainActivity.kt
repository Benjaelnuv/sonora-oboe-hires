// SPDX-License-Identifier: MIT
package org.hiresplayer.android.ui

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import org.hiresplayer.R
import org.hiresplayer.android.audio.OboeJniBridge
import org.hiresplayer.core.library.LocalLibraryManager
import org.hiresplayer.core.lyrics.LrcParser
import org.hiresplayer.core.lyrics.LyricsScrollController
import org.hiresplayer.core.model.AccessibilityConfig
import org.hiresplayer.core.model.AudioFormatCodec
import org.hiresplayer.core.model.AudioTrack
import org.hiresplayer.core.model.EqualizerPreset
import org.hiresplayer.core.model.PlaybackState
import org.hiresplayer.core.player.PlayerController
import org.hiresplayer.core.spectrogram.FftEngine
import org.hiresplayer.core.spectrogram.SpectrogramAuthenticityAnalyzer
import org.hiresplayer.core.ytmusic.YouTubeMusicConfig
import org.hiresplayer.core.ytmusic.YouTubeMusicSpectrogramComparator
import org.hiresplayer.core.ytmusic.YouTubeMusicStreamProfile
import kotlin.math.PI
import kotlin.math.sin

/**
 * Main native Android Activity (pure SDK API 35, zero external UI frameworks) featuring 4 tabs:
 * 1. Reproductor (Hi-Res Oboe telemetry, transport, Loop A-B, Sleep Timer)
 * 2. Letras (SyncedLyricsView with manual scroll, resync button, offset ±50ms, font size 14–32sp)
 * 3. Espectrograma (Local vs YouTube Music differential analysis & authenticity verdict)
 * 4. Biblioteca y EQ (Local search, Bit-Perfect toggle, 10-band EQ presets, MIT / Local mode info)
 */
class MainActivity : Activity() {

    private lateinit var playerController: PlayerController
    private lateinit var lyricsController: LyricsScrollController
    private val libraryManager = LocalLibraryManager()
    private val ytMusicConfig = YouTubeMusicConfig(localOnlyMode = true)
    private var accessibilityConfig = AccessibilityConfig()

    private val mainHandler = Handler(Looper.getMainLooper())
    private var isSeekBarDragging = false
    private val playbackTicker = object : Runnable {
        override fun run() {
            if (::playerController.isInitialized && playerController.getSnapshot().state == PlaybackState.PLAYING) {
                playerController.advancePlayback(100L)
            }
            mainHandler.postDelayed(this, 100L)
        }
    }

    private lateinit var contentContainer: LinearLayout
    private lateinit var lyricsView: SyncedLyricsView
    private lateinit var spectrogramView: SpectrogramCanvasView

    private lateinit var tabPlayerView: View
    private lateinit var tabLyricsView: View
    private lateinit var tabSpectrogramView: View
    private lateinit var tabLibraryView: View

    private lateinit var titleText: TextView
    private lateinit var artistText: TextView
    private lateinit var oboeBadgeText: TextView
    private lateinit var stateText: TextView
    private lateinit var playbackSeekBar: SeekBar
    private lateinit var authenticityText: TextView
    private lateinit var offsetLabel: TextView
    private lateinit var resyncButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        playerController = PlayerController(OboeJniBridge())
        lyricsController = LyricsScrollController(
            LrcParser.parse(
                """
                [ti:Demo Hi-Res SonoraOboe]
                [ar:SonoraOboe Open Source]
                [00:00.00]<00:00.00>Música <00:00.80>local <00:01.60>sin <00:02.10>límites
                [00:04.00]Motor nativo Google Oboe de baja latencia
                [00:08.00]Audio Hi-Res 24-bit / 96 kHz Bit-Perfect
                [00:12.00]Verifica espectrogramas contra YouTube Music
                [00:16.00]Estándares MIT · Cero telemetría · 100% Local
                """.trimIndent()
            )
        )

        val demoTrack = AudioTrack(
            id = "demo-1",
            title = "Demo Hi-Res SonoraOboe",
            artist = "SonoraOboe Open Source",
            album = "Colección Local MIT",
            folderPath = "/Music/HiRes",
            filePath = "/Music/HiRes/demo.flac",
            codec = AudioFormatCodec.FLAC,
            sampleRateHz = 96_000,
            bitDepth = 24,
            channels = 2,
            bitrateKbps = 2_890,
            durationMs = 240_000L
        )
        libraryManager.indexTracks(listOf(demoTrack))
        playerController.setQueue(listOf(demoTrack), autoPlay = false)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B0E14"))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        }

        // Top MIT / Local-First header
        val header = TextView(this).apply {
            text = "${getString(R.string.app_name)} beta 1.0  ·  ${getString(R.string.badge_local_mode)}"
            setTextColor(Color.parseColor("#22D3EE"))
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(24, 24, 24, 16)
            setBackgroundColor(Color.parseColor("#141924"))
        }
        root.addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(contentContainer, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        tabPlayerView = buildPlayerTab()
        tabLyricsView = buildLyricsTab()
        tabSpectrogramView = buildSpectrogramTab()
        tabLibraryView = buildLibraryAndEqTab()

        contentContainer.addView(tabPlayerView, LinearLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        contentContainer.addView(tabLyricsView, LinearLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        contentContainer.addView(tabSpectrogramView, LinearLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        contentContainer.addView(tabLibraryView, LinearLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        root.addView(buildBottomNav(), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        setContentView(root)

        showTab(0)
        runLocalSpectrogramDemo()
        playerController.addListener { snap ->
            titleText.text = snap.currentTrack?.title ?: "Sin pista seleccionada"
            artistText.text = snap.currentTrack?.let { "${it.artist} · ${it.album}" } ?: ""
            val backend = OboeJniBridge.activeBackendLabel()
            val mode = if (snap.telemetry.isExclusive) "EXCLUSIVE" else "SHARED"
            val bp = if (snap.bitPerfectEnabled) " · BIT-PERFECT" else ""
            oboeBadgeText.text = "$backend · $mode · ${snap.telemetry.sampleRateHz / 1000.0} kHz$bp"
            stateText.text = "Estado: ${snap.state.name} · Repeat: ${snap.repeatMode.name} · Shuffle: ${if (snap.shuffleEnabled) "ON" else "OFF"}"
            if (!isSeekBarDragging) {
                playbackSeekBar.max = snap.durationMs.toInt().coerceAtLeast(1)
                playbackSeekBar.progress = snap.positionMs.toInt().coerceIn(0, playbackSeekBar.max)
            }
            lyricsView.updatePlaybackPosition(snap.positionMs)
        }
        mainHandler.postDelayed(playbackTicker, 100L)
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(playbackTicker)
        super.onDestroy()
    }

    private fun buildPlayerTab(): View {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(40, 48, 40, 32)
        }
        oboeBadgeText = TextView(this).apply {
            text = "${OboeJniBridge.activeBackendLabel()} · 96.0 kHz"
            setTextColor(Color.parseColor("#10B981"))
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(24, 10, 24, 10)
            setBackgroundColor(Color.parseColor("#1B2231"))
        }
        titleText = TextView(this).apply {
            setTextColor(Color.parseColor("#F3F4F6"))
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, 40, 0, 8)
        }
        artistText = TextView(this).apply {
            setTextColor(Color.parseColor("#9CA3AF"))
            textSize = 15f
            gravity = Gravity.CENTER
        }
        stateText = TextView(this).apply {
            setTextColor(Color.parseColor("#9CA3AF"))
            textSize = 12f
            setPadding(0, 20, 0, 24)
        }

        playbackSeekBar = SeekBar(this).apply {
            max = 240_000
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) playerController.seekTo(progress.toLong())
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {
                    isSeekBarDragging = true
                }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    isSeekBarDragging = false
                }
            })
        }

        val transportRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 28, 0, 20)
        }
        transportRow.addView(actionButton("⏮") { playerController.previous() })
        transportRow.addView(actionButton("▶ / ⏸") { playerController.togglePlayPause() })
        transportRow.addView(actionButton("⏭") { playerController.next() })

        val extraRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        extraRow.addView(actionButton("Shuffle") { playerController.toggleShuffle() })
        extraRow.addView(actionButton("Repeat") { playerController.cycleRepeatMode() })
        extraRow.addView(actionButton("Loop A-B") {
            val snap = playerController.getSnapshot()
            when {
                snap.loopAMs == null -> playerController.setLoopA()
                snap.loopBMs == null -> playerController.setLoopB()
                else -> playerController.clearAbLoop()
            }
        })

        layout.addView(oboeBadgeText)
        layout.addView(titleText)
        layout.addView(artistText)
        layout.addView(stateText)
        layout.addView(playbackSeekBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        layout.addView(transportRow)
        layout.addView(extraRow)
        return layout
    }

    private fun buildLyricsTab(): View {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 16, 16, 16)
        }
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        offsetLabel = TextView(this).apply {
            text = "Offset: 0 ms"
            setTextColor(Color.parseColor("#9CA3AF"))
            textSize = 12f
            setPadding(12, 0, 12, 0)
        }
        controls.addView(actionButton("-50ms") {
            val o = lyricsController.nudgeOffsetMs(-50L)
            offsetLabel.text = "Offset: $o ms"
        })
        controls.addView(offsetLabel)
        controls.addView(actionButton("+50ms") {
            val o = lyricsController.nudgeOffsetMs(50L)
            offsetLabel.text = "Offset: $o ms"
        })
        controls.addView(actionButton("A-") {
            accessibilityConfig = accessibilityConfig.withDecreasedFont(2f)
            lyricsView.accessibility = accessibilityConfig
        })
        controls.addView(actionButton("A+") {
            accessibilityConfig = accessibilityConfig.withIncreasedFont(2f)
            lyricsView.accessibility = accessibilityConfig
        })

        lyricsView = SyncedLyricsView(this).apply {
            controller = lyricsController
            accessibility = accessibilityConfig
            onSeekRequested = { ms -> playerController.seekTo(ms) }
            onManualScrollStateChanged = { auto ->
                resyncButton.visibility = if (auto) View.GONE else View.VISIBLE
            }
        }
        resyncButton = actionButton(getString(R.string.btn_resync_lyrics)) {
            lyricsView.resyncToActiveLine()
        }.apply {
            visibility = View.GONE
        }

        layout.addView(controls, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        layout.addView(lyricsView, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        layout.addView(resyncButton, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        })
        return layout
    }

    private fun buildSpectrogramTab(): View {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 16, 16, 16)
        }
        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        modeRow.addView(actionButton("Local") { spectrogramView.mode = SpectrogramViewMode.LOCAL_ONLY })
        modeRow.addView(actionButton("Dividido YT") { spectrogramView.mode = SpectrogramViewMode.SPLIT_LOCAL_VS_YTM })
        modeRow.addView(actionButton("ΔdB") { spectrogramView.mode = SpectrogramViewMode.DIFFERENTIAL_DELTA_DB })

        spectrogramView = SpectrogramCanvasView(this)
        authenticityText = TextView(this).apply {
            setTextColor(Color.parseColor("#F3F4F6"))
            textSize = 13f
            setPadding(16, 16, 16, 16)
            setBackgroundColor(Color.parseColor("#1B2231"))
        }

        layout.addView(modeRow)
        layout.addView(spectrogramView, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        layout.addView(authenticityText, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        return layout
    }

    private fun buildLibraryAndEqTab(): View {
        val scroll = ScrollView(this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 24, 32, 24)
        }

        val bitPerfectSwitch = Switch(this).apply {
            text = "Modo Bit-Perfect (Omite EQ, ReplayGain y limitador)"
            setTextColor(Color.parseColor("#F3F4F6"))
            setOnCheckedChangeListener { _, checked -> playerController.setBitPerfectBypass(checked) }
        }
        val highContrastSwitch = Switch(this).apply {
            text = "Alto Contraste en Letras (Accesibilidad)"
            setTextColor(Color.parseColor("#F3F4F6"))
            setOnCheckedChangeListener { _, checked ->
                accessibilityConfig = accessibilityConfig.copy(highContrastMode = checked)
                lyricsView.accessibility = accessibilityConfig
            }
        }
        val eqTitle = TextView(this).apply {
            text = "Presets de Ecualizador (10 bandas)"
            setTextColor(Color.parseColor("#22D3EE"))
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 28, 0, 12)
        }
        layout.addView(bitPerfectSwitch)
        layout.addView(highContrastSwitch)
        layout.addView(eqTitle)

        EqualizerPreset.DEFAULTS.forEach { preset ->
            layout.addView(actionButton(preset.name) {
                playerController.applyEqualizerPreset(preset)
            })
        }

        val mitInfo = TextView(this).apply {
            text = "\nLicencia: MIT · Modo local estricto: ${if (ytMusicConfig.localOnlyMode) "ACTIVO" else "DESACTIVADO"}\nCero telemetría · Biblioteca local: ${libraryManager.getAllTracks().size} pista(s)."
            setTextColor(Color.parseColor("#9CA3AF"))
            textSize = 13f
            setPadding(0, 24, 0, 12)
        }
        layout.addView(mitInfo)
        scroll.addView(layout)
        return scroll
    }

    private fun buildBottomNav(): View {
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.parseColor("#141924"))
            setPadding(8, 10, 8, 10)
        }
        val labels = listOf(
            getString(R.string.tab_player),
            getString(R.string.tab_lyrics),
            getString(R.string.tab_spectrogram),
            getString(R.string.tab_library)
        )
        labels.forEachIndexed { idx, label ->
            val btn = Button(this).apply {
                text = label
                textSize = 11f
                setTextColor(Color.parseColor("#F3F4F6"))
                setBackgroundColor(Color.TRANSPARENT)
                setOnClickListener { showTab(idx) }
            }
            nav.addView(btn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        return nav
    }

    private fun showTab(index: Int) {
        tabPlayerView.visibility = if (index == 0) View.VISIBLE else View.GONE
        tabLyricsView.visibility = if (index == 1) View.VISIBLE else View.GONE
        tabSpectrogramView.visibility = if (index == 2) View.VISIBLE else View.GONE
        tabLibraryView.visibility = if (index == 3) View.VISIBLE else View.GONE
    }

    private fun runLocalSpectrogramDemo() {
        val sr = 96_000
        val samples = FloatArray(8192) { i ->
            (0.4 * sin(2.0 * PI * 2_000.0 * i / sr) +
                0.25 * sin(2.0 * PI * 14_000.0 * i / sr) +
                0.2 * sin(2.0 * PI * 28_000.0 * i / sr)).toFloat()
        }
        val spec = FftEngine.computeSpectrogram(samples, sr, 2048, 512)
        val report = SpectrogramAuthenticityAnalyzer.analyze(spec, nominalBitDepth = 24)
        val cmp = YouTubeMusicSpectrogramComparator.compareAgainstOfflineProfile(
            spec, YouTubeMusicStreamProfile.YTM_AAC_141_256K
        )
        spectrogramView.setData(spec, cmp)
        authenticityText.text = "${report.verdict.label} · Puntuación: ${report.authenticityScore}/100\n${cmp.explanation}"
    }

    private fun actionButton(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            setTextColor(Color.parseColor("#F3F4F6"))
            setBackgroundColor(Color.parseColor("#1B2231"))
            setPadding(20, 12, 20, 12)
            setOnClickListener { onClick() }
        }
}
