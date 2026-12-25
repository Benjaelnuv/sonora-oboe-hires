// SPDX-License-Identifier: MIT
package org.hiresplayer.android.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import org.hiresplayer.R
import org.hiresplayer.android.audio.OboeJniBridge
import org.hiresplayer.core.library.LibraryFilter
import org.hiresplayer.core.library.LocalLibraryManager
import org.hiresplayer.core.lyrics.LrcParser
import org.hiresplayer.core.lyrics.LyricsScrollController
import org.hiresplayer.core.model.AccessibilityConfig
import org.hiresplayer.core.model.AudioFormatCodec
import org.hiresplayer.core.model.AudioTrack
import org.hiresplayer.core.model.EqualizerPreset
import org.hiresplayer.core.model.PlaybackState
import org.hiresplayer.core.model.RepeatMode
import org.hiresplayer.core.player.PlayerController
import org.hiresplayer.core.player.PlayerSnapshot
import org.hiresplayer.core.spectrogram.AuthenticityVerdict
import org.hiresplayer.core.spectrogram.FftEngine
import org.hiresplayer.core.spectrogram.SpectrogramAuthenticityAnalyzer
import org.hiresplayer.core.theme.SonoraDesignTokens
import org.hiresplayer.core.theme.StudioColorTokens
import org.hiresplayer.core.theme.StudioTypographySpec
import org.hiresplayer.core.theme.ThemeVariant
import org.hiresplayer.core.ytmusic.YouTubeMusicConfig
import org.hiresplayer.core.ytmusic.YouTubeMusicSpectrogramComparator
import org.hiresplayer.core.ytmusic.YouTubeMusicStreamProfile
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Native Android `MainActivity` implementing the Mornye-inspired Material 3 Expressive
 * audio player shell (`mornye-m3-expressive-audio`) over Kotlin + Google Oboe C++17.
 *
 * Pure Android SDK API 35 with zero external UI frameworks:
 * - Tonal sage/forest & deep teal dual theme + WCAG AAA High-Contrast override
 * - Ambient vertical mood backdrop on Now Playing
 * - Hero `MornyeArtworkView` (`24dp` rounded cover + radial halo + embedded album art)
 * - Wavy M3 Expressive progress scrubber (`WaveformSeekView`)
 * - Morphing Play/Pause transport (pill when paused -> rounded squircle when playing)
 * - Floating Mini-Player capsule on secondary tabs
 * - Floating Pill bottom navigation bar with active `primaryContainer` indicator
 */
class MainActivity : Activity() {

    private lateinit var playerController: PlayerController
    private lateinit var lyricsController: LyricsScrollController
    private val libraryManager = LocalLibraryManager()
    private val ytMusicConfig = YouTubeMusicConfig(localOnlyMode = true)
    private var accessibilityConfig = AccessibilityConfig()

    private var preferDarkTheme: Boolean = true
    private var tokens: StudioColorTokens = SonoraDesignTokens.DARK
    private var currentTab: Int = 0
    private var specViewMode: SpectrogramViewMode = SpectrogramViewMode.SPLIT_LOCAL_VS_YTM
    private var specSignalPreset: Int = 0
    private var ytmProfile: YouTubeMusicStreamProfile = YouTubeMusicStreamProfile.YTM_OPUS_251_160K
    private var libraryQuery: String = ""
    private var libraryFilterMode: Int = 0
    private var scanStatusMessage: String = "Catálogo demo listo · escanea tu dispositivo para añadir pistas."

    private val mainHandler = Handler(Looper.getMainLooper())
    private val playbackTicker = object : Runnable {
        override fun run() {
            if (::playerController.isInitialized) {
                val snap = playerController.getSnapshot()
                if (snap.state == PlaybackState.PLAYING) {
                    playerController.advancePlayback(100L)
                }
                if (::heroArtworkView.isInitialized) {
                    heroArtworkView.tickAnimation(100L)
                }
                if (::waveformView.isInitialized) {
                    waveformView.tickWave(100L)
                }
            }
            mainHandler.postDelayed(this, 100L)
        }
    }

    // Dynamic views refreshed by state snapshots
    private lateinit var tabViews: List<View>
    private lateinit var floatingMiniPlayer: LinearLayout
    private lateinit var miniArtView: MornyeArtworkView
    private lateinit var miniTitleText: TextView
    private lateinit var miniArtistText: TextView
    private lateinit var miniPlayBtn: StudioIconButton
    private lateinit var miniProgressFill: View
    private lateinit var miniProgressTrack: FrameLayout

    private lateinit var navPills: List<LinearLayout>
    private lateinit var navIcons: List<StudioIconButton>
    private lateinit var navLabels: List<TextView>

    private lateinit var heroArtworkView: MornyeArtworkView
    private lateinit var deckTitleText: TextView
    private lateinit var deckArtistText: TextView
    private lateinit var deckQualityBadge: TextView
    private lateinit var waveformView: WaveformSeekView
    private lateinit var elapsedText: TextView
    private lateinit var remainingText: TextView
    private lateinit var playHeroBtn: StudioIconButton
    private lateinit var shuffleBtn: StudioIconButton
    private lateinit var repeatBtn: StudioIconButton
    private lateinit var favBtn: StudioIconButton
    private lateinit var abLoopChip: Button
    private lateinit var sleepChip: Button
    private lateinit var bitPerfectChip: Button
    private lateinit var miniLyricCurrent: TextView
    private lateinit var miniLyricNext: TextView

    private lateinit var lyricsHeaderTitle: TextView
    private lateinit var lyricsHeaderSub: TextView
    private lateinit var lyricsOffsetLabel: TextView
    private lateinit var lyricsView: SyncedLyricsView
    private lateinit var resyncButton: Button

    private lateinit var spectrogramView: SpectrogramCanvasView
    private lateinit var specVerdictTitle: TextView
    private lateinit var specMetricsText: TextView
    private lateinit var specExplainText: TextView

    private lateinit var libraryListContainer: LinearLayout
    private lateinit var libraryStatusText: TextView
    private lateinit var eqRackView: EqualizerRackView
    private lateinit var eqPresetLabel: TextView

    private var loadedLyricsTrackId: String? = null
    private val stateListener: (PlayerSnapshot) -> Unit = { snap ->
        if (::deckTitleText.isInitialized) {
            bindSnapshot(snap)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val nightMask = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        preferDarkTheme = (nightMask != Configuration.UI_MODE_NIGHT_NO)
        tokens = SonoraDesignTokens.resolve(preferDarkTheme, accessibilityConfig.highContrastMode)

        playerController = PlayerController(OboeJniBridge())
        val demoTracks = buildCuratedDemoCatalog()
        libraryManager.indexTracks(demoTracks)
        lyricsController = LyricsScrollController(LrcParser.parse(demoTracks.first().embeddedLyrics.orEmpty()))
        loadedLyricsTrackId = demoTracks.first().id
        playerController.setQueue(demoTracks, startIndex = 0, autoPlay = false)
        playerController.toggleFavorite(demoTracks[1].id)

        rebuildUi()
        playerController.addListener(stateListener)
        mainHandler.postDelayed(playbackTicker, 100L)
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(playbackTicker)
        if (::playerController.isInitialized) {
            playerController.removeListener(stateListener)
        }
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_AUDIO_PERMISSION) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                scanDeviceAudio()
            } else {
                scanStatusMessage = "Permiso de audio denegado. Puedes seguir usando el catálogo demo."
                if (::libraryStatusText.isInitialized) libraryStatusText.text = scanStatusMessage
            }
        }
    }

    private fun toggleTheme() {
        if (accessibilityConfig.highContrastMode) {
            accessibilityConfig = accessibilityConfig.copy(highContrastMode = false)
        } else {
            preferDarkTheme = !preferDarkTheme
        }
        tokens = SonoraDesignTokens.resolve(preferDarkTheme, accessibilityConfig.highContrastMode)
        rebuildUi()
    }

    private fun applySystemBars() {
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < 35) {
            window.statusBarColor = tokens.bgCanvas
            window.navigationBarColor = tokens.bgCanvas
        }
        window.decorView.setBackgroundColor(tokens.bgCanvas)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val ctrl = window.insetsController
            val lightIcons = (tokens.variant == ThemeVariant.LIGHT)
            val flag = if (lightIcons) WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS else 0
            val navFlag = if (lightIcons) WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS else 0
            ctrl?.setSystemBarsAppearance(flag, WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS)
            ctrl?.setSystemBarsAppearance(navFlag, WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
        }
    }

    private fun rebuildUi() {
        applySystemBars()
        val root = FrameLayout(this).apply {
            setBackgroundColor(tokens.bgCanvas)
            layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        }

        // Main page column behind floating chrome
        val contentHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(tokens.bgCanvas)
        }
        contentHost.addView(buildTopBar(), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val tabContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val playerTab = buildNowPlayingTab()
        val lyricsTab = buildLyricsTab()
        val specTab = buildSpectrogramTab()
        val libraryTab = buildLibraryAndEqTab()
        tabViews = listOf(playerTab, lyricsTab, specTab, libraryTab)
        tabViews.forEach { v ->
            tabContainer.addView(v, LinearLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        contentHost.addView(tabContainer, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        root.addView(contentHost, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        // Floating Mornye bottom chrome: Mini-Player + Pill Navigation Bar
        val floatingChrome = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), 0, dp(12f), dp(10f))
        }
        floatingMiniPlayer = buildFloatingMiniPlayer()
        floatingChrome.addView(floatingMiniPlayer, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            bottomMargin = dp(8f)
        })
        floatingChrome.addView(buildFloatingNavBar(), LinearLayout.LayoutParams(MATCH_PARENT, dp(64f)))

        root.addView(
            floatingChrome,
            FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM)
        )

        setContentView(root)
        showTab(currentTab)
        runSpectrogramAnalysis()
        refreshLibraryRows()
        bindSnapshot(playerController.getSnapshot())
    }

    private fun buildTopBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20f), dp(12f), dp(10f), dp(8f))
        }

        val brandBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val brand = TextView(this).apply {
            text = getString(R.string.brand_mark)
            setTextColor(tokens.inkPrimary)
            textSize = 18f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = StudioTypographySpec.DISPLAY_TRACKING_EM
        }
        val sub = TextView(this).apply {
            text = getString(R.string.badge_local_mode)
            setTextColor(tokens.inkMuted)
            textSize = 10f
            typeface = Typeface.MONOSPACE
            letterSpacing = 0.05f
        }
        brandBlock.addView(brand)
        brandBlock.addView(sub)

        val themeChip = TextView(this).apply {
            text = when (tokens.variant) {
                ThemeVariant.DARK -> "DARK"
                ThemeVariant.LIGHT -> "LIGHT"
                ThemeVariant.HIGH_CONTRAST -> "AAA"
            }
            setTextColor(tokens.onSecondaryContainer)
            textSize = 10f
            typeface = Typeface.MONOSPACE
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
            background = GradientDrawable().apply {
                setColor(tokens.secondaryContainer)
                cornerRadius = StudioUiChrome.dpF(this@MainActivity, 999f)
            }
        }

        val themeBtn = StudioIconButton(this, StudioIcon.THEME_TOGGLE, "Cambiar tema oscuro o claro").apply {
            this.tokens = this@MainActivity.tokens
            iconTint = this@MainActivity.tokens.inkPrimary
            iconSizeDp = 20f
            setOnClickListener { toggleTheme() }
        }

        bar.addView(brandBlock, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        bar.addView(themeChip)
        bar.addView(themeBtn, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        return bar
    }

    private fun buildNowPlayingTab(): View {
        val ambientBg = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                blendColor(tokens.primaryContainer, tokens.bgCanvas, 0.38f),
                tokens.bgCanvas,
                tokens.bgCanvas
            )
        )
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            background = ambientBg
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22f), dp(6f), dp(22f), dp(94f))
        }

        heroArtworkView = MornyeArtworkView(this, cornerRadiusDp = 24f, showAmbientHalo = true).apply {
            this.tokens = this@MainActivity.tokens
            reducedMotion = accessibilityConfig.reducedMotion
        }
        layout.addView(heroArtworkView, LinearLayout.LayoutParams(dp(268f), dp(268f)))

        // Title + Artist + Tonal Quality Badge (Mornye Now Playing hierarchy)
        val metaBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2f), dp(14f), dp(2f), dp(10f))
        }
        deckTitleText = TextView(this).apply {
            setTextColor(tokens.inkPrimary)
            textSize = StudioTypographySpec.DISPLAY_SIZE_SP
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = StudioTypographySpec.DISPLAY_TRACKING_EM
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        deckArtistText = TextView(this).apply {
            setTextColor(tokens.inkMuted)
            textSize = StudioTypographySpec.BODY_SIZE_SP
            setPadding(0, dp(2f), 0, dp(8f))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

        // Tappable Mornye tonal quality label (jumps directly to Espectro forensics)
        deckQualityBadge = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(tokens.onPrimaryContainer)
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
            background = GradientDrawable().apply {
                setColor(tokens.primaryContainer)
                cornerRadius = StudioUiChrome.dpF(this@MainActivity, 999f)
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { showTab(2) }
        }
        metaBlock.addView(deckTitleText)
        metaBlock.addView(deckArtistText)
        metaBlock.addView(deckQualityBadge, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        layout.addView(metaBlock, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Wavy Material 3 Expressive scrubber
        waveformView = WaveformSeekView(this).apply {
            this.tokens = this@MainActivity.tokens
            reducedMotion = accessibilityConfig.reducedMotion
            onSeekRequested = { ms -> playerController.seekTo(ms) }
        }
        layout.addView(waveformView, LinearLayout.LayoutParams(MATCH_PARENT, dp(48f)))

        val timeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4f), 0, dp(4f), dp(12f))
        }
        elapsedText = TextView(this).apply {
            text = "00:00"
            setTextColor(tokens.inkMuted)
            textSize = 11f
            typeface = Typeface.MONOSPACE
        }
        remainingText = TextView(this).apply {
            text = "00:00"
            setTextColor(tokens.inkMuted)
            textSize = 11f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.END
        }
        timeRow.addView(elapsedText, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        timeRow.addView(remainingText, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        layout.addView(timeRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Material 3 Expressive morphing transport row (Mornye signature)
        val transportRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(2f), 0, dp(16f))
        }
        shuffleBtn = StudioIconButton(this, StudioIcon.SHUFFLE, "Reproducción aleatoria").apply {
            this.tokens = this@MainActivity.tokens
            iconSizeDp = 20f
            setOnClickListener { playerController.toggleShuffle() }
        }
        val prevBtn = StudioIconButton(this, StudioIcon.PREV, "Pista anterior").apply {
            this.tokens = this@MainActivity.tokens
            iconTint = this@MainActivity.tokens.onSecondaryContainer
            iconSizeDp = 22f
            background = StudioUiChrome.buttonBackground(
                this@MainActivity,
                this@MainActivity.tokens.secondaryContainer,
                this@MainActivity.tokens.secondaryContainer,
                this@MainActivity.tokens.focusRing,
                radiusDp = 16f,
                strokeDp = 0f
            )
            setOnClickListener { playerController.previous() }
        }
        playHeroBtn = StudioIconButton(this, StudioIcon.PLAY, "Reproducir o pausar").apply {
            this.tokens = this@MainActivity.tokens
            iconTint = this@MainActivity.tokens.onAccent
            iconSizeDp = 26f
            setOnClickListener { playerController.togglePlayPause() }
        }
        val nextBtn = StudioIconButton(this, StudioIcon.NEXT, "Siguiente pista").apply {
            this.tokens = this@MainActivity.tokens
            iconTint = this@MainActivity.tokens.onSecondaryContainer
            iconSizeDp = 22f
            background = StudioUiChrome.buttonBackground(
                this@MainActivity,
                this@MainActivity.tokens.secondaryContainer,
                this@MainActivity.tokens.secondaryContainer,
                this@MainActivity.tokens.focusRing,
                radiusDp = 16f,
                strokeDp = 0f
            )
            setOnClickListener { playerController.next() }
        }
        repeatBtn = StudioIconButton(this, StudioIcon.REPEAT, "Modo de repetición").apply {
            this.tokens = this@MainActivity.tokens
            iconSizeDp = 20f
            setOnClickListener { playerController.cycleRepeatMode() }
        }

        transportRow.addView(shuffleBtn, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        transportRow.addView(spacer(6f))
        transportRow.addView(prevBtn, LinearLayout.LayoutParams(dp(56f), dp(52f)))
        transportRow.addView(spacer(10f))
        transportRow.addView(playHeroBtn, LinearLayout.LayoutParams(dp(76f), dp(60f)))
        transportRow.addView(spacer(10f))
        transportRow.addView(nextBtn, LinearLayout.LayoutParams(dp(56f), dp(52f)))
        transportRow.addView(spacer(6f))
        transportRow.addView(repeatBtn, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        layout.addView(transportRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Tonal action pills row
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(12f))
        }
        abLoopChip = tonalPillButton("A-B") {
            val s = playerController.getSnapshot()
            when {
                s.loopAMs == null -> playerController.setLoopA()
                s.loopBMs == null -> playerController.setLoopB()
                else -> playerController.clearAbLoop()
            }
        }
        sleepChip = tonalPillButton("SLEEP") {
            val rem = playerController.getSnapshot().sleepTimerRemainingMs
            if (rem != null && rem > 0L) playerController.cancelSleepTimer()
            else playerController.startSleepTimer(15L * 60L * 1000L)
        }
        bitPerfectChip = tonalPillButton("BIT-PERFECT") {
            playerController.setBitPerfectBypass(!playerController.getSnapshot().bitPerfectEnabled)
        }
        favBtn = StudioIconButton(this, StudioIcon.HEART_OUTLINE, "Marcar favorita").apply {
            this.tokens = this@MainActivity.tokens
            iconSizeDp = 19f
            background = StudioUiChrome.buttonBackground(
                this@MainActivity,
                this@MainActivity.tokens.bgSurface,
                this@MainActivity.tokens.borderSubtle,
                this@MainActivity.tokens.focusRing,
                radiusDp = 999f,
                strokeDp = 1f
            )
            setOnClickListener {
                playerController.currentTrack()?.let { playerController.toggleFavorite(it.id) }
            }
        }
        actionRow.addView(abLoopChip, LinearLayout.LayoutParams(0, dp(48f), 1f).apply { marginEnd = dp(6f) })
        actionRow.addView(sleepChip, LinearLayout.LayoutParams(0, dp(48f), 1f).apply { marginEnd = dp(6f) })
        actionRow.addView(bitPerfectChip, LinearLayout.LayoutParams(0, dp(48f), 1.35f).apply { marginEnd = dp(6f) })
        actionRow.addView(favBtn, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        layout.addView(actionRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Rounded tonal preview card for live lyrics (tap opens Letras tab)
        val lyricCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
            background = GradientDrawable().apply {
                setColor(tokens.bgSurface)
                cornerRadius = StudioUiChrome.dpF(this@MainActivity, 18f)
                setStroke(dp(1f), tokens.borderSubtle)
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { showTab(1) }
        }
        miniLyricCurrent = TextView(this).apply {
            setTextColor(tokens.inkPrimary)
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        miniLyricNext = TextView(this).apply {
            setTextColor(tokens.inkMuted)
            textSize = 13f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(2f), 0, 0)
        }
        lyricCard.addView(miniLyricCurrent)
        lyricCard.addView(miniLyricNext)
        layout.addView(lyricCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        scroll.addView(layout)
        return scroll
    }

    private fun buildLyricsTab(): View {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(tokens.bgCanvas)
            setPadding(0, 0, 0, dp(148f))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(10f), dp(20f), dp(10f))
        }
        lyricsHeaderTitle = TextView(this).apply {
            setTextColor(tokens.inkPrimary)
            textSize = 20f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = StudioTypographySpec.DISPLAY_TRACKING_EM
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        lyricsHeaderSub = TextView(this).apply {
            setTextColor(tokens.inkMuted)
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(2f), 0, 0)
        }
        header.addView(lyricsHeaderTitle)
        header.addView(lyricsHeaderSub)
        layout.addView(header)

        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(6f), dp(16f), dp(8f))
        }
        lyricsOffsetLabel = TextView(this).apply {
            text = "${lyricsController.getUserOffsetMs()} ms"
            setTextColor(tokens.accentHiRes)
            textSize = 11f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
        }
        toolbar.addView(tonalPillButton("−50") {
            lyricsOffsetLabel.text = "${lyricsController.nudgeOffsetMs(-50L)} ms"
        }, LinearLayout.LayoutParams(dp(56f), dp(44f)))
        toolbar.addView(lyricsOffsetLabel, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        toolbar.addView(tonalPillButton("+50") {
            lyricsOffsetLabel.text = "${lyricsController.nudgeOffsetMs(50L)} ms"
        }, LinearLayout.LayoutParams(dp(56f), dp(44f)))
        toolbar.addView(spacer(8f))
        toolbar.addView(tonalPillButton("A−") {
            accessibilityConfig = accessibilityConfig.withDecreasedFont(2f)
            lyricsView.accessibility = accessibilityConfig
        }, LinearLayout.LayoutParams(dp(48f), dp(44f)))
        toolbar.addView(spacer(6f))
        toolbar.addView(tonalPillButton("A+") {
            accessibilityConfig = accessibilityConfig.withIncreasedFont(2f)
            lyricsView.accessibility = accessibilityConfig
        }, LinearLayout.LayoutParams(dp(48f), dp(44f)))
        layout.addView(toolbar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        lyricsView = SyncedLyricsView(this).apply {
            this.tokens = this@MainActivity.tokens
            controller = lyricsController
            accessibility = accessibilityConfig
            onSeekRequested = { ms -> playerController.seekTo(ms) }
            onManualScrollStateChanged = { auto ->
                resyncButton.visibility = if (auto) View.GONE else View.VISIBLE
            }
        }
        layout.addView(lyricsView, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        resyncButton = tonalPillButton(getString(R.string.btn_resync_lyrics), highlighted = true) {
            lyricsView.resyncToActiveLine()
        }.apply {
            visibility = View.GONE
        }
        layout.addView(resyncButton, LinearLayout.LayoutParams(MATCH_PARENT, dp(48f)).apply {
            setMargins(dp(20f), dp(6f), dp(20f), dp(6f))
        })
        return layout
    }

    private fun buildSpectrogramTab(): View {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(tokens.bgCanvas)
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(8f), dp(16f), dp(158f))
        }

        val heading = TextView(this).apply {
            text = getString(R.string.ytm_compare_title)
            setTextColor(tokens.inkPrimary)
            textSize = 20f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = StudioTypographySpec.DISPLAY_TRACKING_EM
            setPadding(dp(4f), 0, dp(4f), dp(10f))
        }
        layout.addView(heading)

        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(8f))
        }
        val modes = listOf(
            "LOCAL" to SpectrogramViewMode.LOCAL_ONLY,
            "VS YT" to SpectrogramViewMode.SPLIT_LOCAL_VS_YTM,
            "ΔdB" to SpectrogramViewMode.DIFFERENTIAL_DELTA_DB
        )
        modes.forEachIndexed { idx, (label, mode) ->
            val btn = tonalPillButton(label, highlighted = (specViewMode == mode)) {
                specViewMode = mode
                rebuildUi()
            }
            modeRow.addView(btn, LinearLayout.LayoutParams(0, dp(44f), 1f).apply {
                if (idx < modes.lastIndex) marginEnd = dp(6f)
            })
        }
        layout.addView(modeRow)

        val signalRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(8f))
        }
        val signals = listOf("HI-RES 96K", "CD 44.1K", "RIP 16K")
        signals.forEachIndexed { idx, label ->
            val btn = tonalPillButton(label, highlighted = (specSignalPreset == idx)) {
                specSignalPreset = idx
                rebuildUi()
            }
            signalRow.addView(btn, LinearLayout.LayoutParams(0, dp(44f), 1f).apply {
                if (idx < signals.lastIndex) marginEnd = dp(6f)
            })
        }
        layout.addView(signalRow)

        val profileRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(10f))
        }
        val profiles = listOf(
            "AAC 128K" to YouTubeMusicStreamProfile.YTM_AAC_140_128K,
            "OPUS 160K" to YouTubeMusicStreamProfile.YTM_OPUS_251_160K,
            "AAC 256K" to YouTubeMusicStreamProfile.YTM_AAC_141_256K
        )
        profiles.forEachIndexed { idx, (label, profile) ->
            val btn = tonalPillButton(label, highlighted = (ytmProfile == profile)) {
                ytmProfile = profile
                rebuildUi()
            }
            profileRow.addView(btn, LinearLayout.LayoutParams(0, dp(44f), 1f).apply {
                if (idx < profiles.lastIndex) marginEnd = dp(6f)
            })
        }
        layout.addView(profileRow)

        spectrogramView = SpectrogramCanvasView(this).apply {
            this.tokens = this@MainActivity.tokens
            mode = specViewMode
        }
        layout.addView(spectrogramView, LinearLayout.LayoutParams(MATCH_PARENT, dp(256f)))

        val diagBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(tokens.bgSurface)
                cornerRadius = StudioUiChrome.dpF(this@MainActivity, 20f)
                setStroke(dp(1f), tokens.borderSubtle)
            }
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
        }
        specVerdictTitle = TextView(this).apply {
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(tokens.statusAuthentic)
        }
        specMetricsText = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(tokens.inkPrimary)
            setPadding(0, dp(6f), 0, dp(6f))
        }
        specExplainText = TextView(this).apply {
            textSize = 12f
            setTextColor(tokens.inkMuted)
            setLineSpacing(dp(2f).toFloat(), 1.0f)
        }
        diagBox.addView(specVerdictTitle)
        diagBox.addView(specMetricsText)
        diagBox.addView(specExplainText)
        layout.addView(diagBox, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(12f)
        })

        scroll.addView(layout)
        return scroll
    }

    private fun buildLibraryAndEqTab(): View {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(tokens.bgCanvas)
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(8f), dp(16f), dp(164f))
        }

        val libHeading = TextView(this).apply {
            text = "Biblioteca"
            setTextColor(tokens.inkPrimary)
            textSize = 24f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = StudioTypographySpec.DISPLAY_TRACKING_EM
            setPadding(dp(4f), 0, dp(4f), dp(10f))
        }
        layout.addView(libHeading)

        val searchBox = EditText(this).apply {
            hint = "Buscar título, artista o álbum..."
            setText(libraryQuery)
            setTextColor(tokens.inkPrimary)
            setHintTextColor(tokens.inkMuted)
            textSize = 14f
            isSingleLine = true
            setPadding(dp(18f), dp(10f), dp(18f), dp(10f))
            background = StudioUiChrome.buttonBackground(
                this@MainActivity,
                tokens.bgSurface,
                tokens.borderSubtle,
                tokens.focusRing,
                radiusDp = 24f,
                strokeDp = 1f
            )
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    libraryQuery = s?.toString().orEmpty()
                    refreshLibraryRows()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        layout.addView(searchBox, LinearLayout.LayoutParams(MATCH_PARENT, dp(48f)))

        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10f), 0, dp(6f))
        }
        val filterLabels = listOf("TODAS", "HI-RES", "FAVORITAS")
        filterLabels.forEachIndexed { idx, label ->
            val btn = tonalPillButton(label, highlighted = (libraryFilterMode == idx)) {
                libraryFilterMode = idx
                rebuildUi()
            }
            filterRow.addView(btn, LinearLayout.LayoutParams(0, dp(44f), 1f).apply { marginEnd = dp(6f) })
        }
        val scanBtn = StudioIconButton(this, StudioIcon.SCAN_FOLDER, "Escanear audio local").apply {
            this.tokens = this@MainActivity.tokens
            iconTint = this@MainActivity.tokens.onPrimaryContainer
            background = StudioUiChrome.buttonBackground(
                this@MainActivity,
                this@MainActivity.tokens.primaryContainer,
                this@MainActivity.tokens.primaryContainer,
                this@MainActivity.tokens.focusRing,
                radiusDp = 999f,
                strokeDp = 0f
            )
            setOnClickListener { requestAndScanLocalAudio() }
        }
        filterRow.addView(scanBtn, LinearLayout.LayoutParams(dp(44f), dp(44f)))
        layout.addView(filterRow)

        libraryStatusText = TextView(this).apply {
            text = scanStatusMessage
            setTextColor(tokens.inkMuted)
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setPadding(dp(4f), dp(2f), dp(4f), dp(8f))
        }
        layout.addView(libraryStatusText)

        libraryListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        layout.addView(libraryListContainer)

        val eqHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), dp(20f), dp(4f), dp(10f))
        }
        val eqTitle = TextView(this).apply {
            text = "Ecualizador · 10 bandas"
            setTextColor(tokens.inkPrimary)
            textSize = 17f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = StudioTypographySpec.DISPLAY_TRACKING_EM
        }
        eqPresetLabel = TextView(this).apply {
            text = playerController.getSnapshot().activeEqPreset.name.uppercase()
            setTextColor(tokens.accentHiRes)
            textSize = 11f
            typeface = Typeface.MONOSPACE
        }
        eqHeaderRow.addView(eqTitle, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        eqHeaderRow.addView(eqPresetLabel)
        layout.addView(eqHeaderRow)

        eqRackView = EqualizerRackView(this).apply {
            this.tokens = this@MainActivity.tokens
            bandGainsDb = playerController.getSnapshot().activeEqPreset.clampedGainsDb
            bitPerfectBypass = playerController.getSnapshot().bitPerfectEnabled
            onBandChanged = { idx, gain ->
                playerController.setEqBandGainDb(idx, gain)
            }
        }
        layout.addView(eqRackView, LinearLayout.LayoutParams(MATCH_PARENT, dp(192f)))

        val presetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10f), 0, dp(14f))
        }
        EqualizerPreset.DEFAULTS.take(4).forEachIndexed { idx, preset ->
            val shortName = if (preset.name == "Voces Claras") "VOCAL" else preset.name.uppercase()
            val btn = tonalPillButton(shortName) {
                playerController.applyEqualizerPreset(preset)
            }
            presetRow.addView(btn, LinearLayout.LayoutParams(0, dp(44f), 1f).apply {
                if (idx < 3) marginEnd = dp(5f)
            })
        }
        layout.addView(presetRow)

        // Grouped settings card (Mornye settings_group style)
        val settingsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(tokens.bgSurface)
                cornerRadius = StudioUiChrome.dpF(this@MainActivity, 20f)
                setStroke(dp(1f), tokens.borderSubtle)
            }
            setPadding(dp(16f), dp(10f), dp(16f), dp(12f))
        }
        val settingsTitle = TextView(this).apply {
            text = "Motor Oboe y Accesibilidad"
            setTextColor(tokens.inkPrimary)
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, dp(4f), 0, dp(4f))
        }
        settingsCard.addView(settingsTitle)
        settingsCard.addView(settingsSwitch("Modo Bit-Perfect (omite EQ y limitador)", playerController.getSnapshot().bitPerfectEnabled) { checked ->
            playerController.setBitPerfectBypass(checked)
        })
        settingsCard.addView(settingsSwitch("Oboe Exclusive (USB DAC / baja latencia)", playerController.getSnapshot().preferExclusiveEnabled) { checked ->
            playerController.setPreferExclusive(checked)
        })
        settingsCard.addView(settingsSwitch("Alto Contraste AAA (WCAG >= 7:1)", accessibilityConfig.highContrastMode) { checked ->
            accessibilityConfig = accessibilityConfig.copy(highContrastMode = checked)
            tokens = SonoraDesignTokens.resolve(preferDarkTheme, accessibilityConfig.highContrastMode)
            rebuildUi()
        })
        settingsCard.addView(settingsSwitch("Movimiento Reducido (onda y animaciones estáticas)", accessibilityConfig.reducedMotion) { checked ->
            accessibilityConfig = accessibilityConfig.copy(reducedMotion = checked)
            heroArtworkView.reducedMotion = checked
            waveformView.reducedMotion = checked
            lyricsView.accessibility = accessibilityConfig
        })
        val mitFooter = TextView(this).apply {
            text = "MIT License · Modo 100% local: ${if (ytMusicConfig.localOnlyMode) "ACTIVO" else "DESACTIVADO"} · Backend: ${OboeJniBridge.activeBackendLabel()}"
            setTextColor(tokens.inkMuted)
            textSize = 10.5f
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(8f), 0, dp(2f))
        }
        settingsCard.addView(mitFooter)
        layout.addView(settingsCard)

        scroll.addView(layout)
        return scroll
    }

    /** Floating mini-player capsule shown on Letras / Espectro / Biblioteca tabs (Mornye style). */
    private fun buildFloatingMiniPlayer(): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(tokens.bgElevated)
                cornerRadius = StudioUiChrome.dpF(this@MainActivity, 20f)
                setStroke(dp(1f), tokens.borderSubtle)
            }
            elevation = StudioUiChrome.dpF(this@MainActivity, 6f)
            isClickable = true
            isFocusable = true
            setOnClickListener { showTab(0) }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10f), dp(8f), dp(6f), dp(6f))
        }
        miniArtView = MornyeArtworkView(this, cornerRadiusDp = 10f, showAmbientHalo = false, compactThumbnail = true).apply {
            this.tokens = this@MainActivity.tokens
        }
        val meta = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10f), 0, dp(8f), 0)
        }
        miniTitleText = TextView(this).apply {
            setTextColor(tokens.inkPrimary)
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        miniArtistText = TextView(this).apply {
            setTextColor(tokens.inkMuted)
            textSize = 11f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        meta.addView(miniTitleText)
        meta.addView(miniArtistText)

        miniPlayBtn = StudioIconButton(this, StudioIcon.PLAY, "Reproducir o pausar").apply {
            this.tokens = this@MainActivity.tokens
            iconTint = this@MainActivity.tokens.onPrimaryContainer
            iconSizeDp = 18f
            background = StudioUiChrome.buttonBackground(
                this@MainActivity,
                this@MainActivity.tokens.primaryContainer,
                this@MainActivity.tokens.primaryContainer,
                this@MainActivity.tokens.focusRing,
                radiusDp = 12f,
                strokeDp = 0f
            )
            setOnClickListener { playerController.togglePlayPause() }
        }
        val miniNextBtn = StudioIconButton(this, StudioIcon.NEXT, "Siguiente pista").apply {
            this.tokens = this@MainActivity.tokens
            iconTint = this@MainActivity.tokens.inkPrimary
            iconSizeDp = 18f
            setOnClickListener { playerController.next() }
        }
        row.addView(miniArtView, LinearLayout.LayoutParams(dp(40f), dp(40f)))
        row.addView(meta, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        row.addView(miniPlayBtn, LinearLayout.LayoutParams(dp(42f), dp(40f)))
        row.addView(miniNextBtn, LinearLayout.LayoutParams(dp(42f), dp(40f)))
        card.addView(row)

        miniProgressTrack = FrameLayout(this).apply {
            setBackgroundColor(tokens.borderSubtle)
        }
        miniProgressFill = View(this).apply {
            setBackgroundColor(tokens.accentPrimary)
        }
        miniProgressTrack.addView(miniProgressFill, FrameLayout.LayoutParams(0, dp(2.5f)))
        card.addView(miniProgressTrack, LinearLayout.LayoutParams(MATCH_PARENT, dp(2.5f)).apply {
            setMargins(dp(14f), 0, dp(14f), dp(4f))
        })
        return card
    }

    /** Floating pill navigation bar with active `primaryContainer` indicator (Mornye style). */
    private fun buildFloatingNavBar(): View {
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
            background = GradientDrawable().apply {
                setColor(tokens.bgElevated)
                cornerRadius = StudioUiChrome.dpF(this@MainActivity, StudioTypographySpec.NAV_RADIUS_DP.toFloat())
                setStroke(dp(1f), tokens.borderSubtle)
            }
            elevation = StudioUiChrome.dpF(this@MainActivity, 8f)
        }

        val items = listOf(
            Triple(getString(R.string.tab_player), StudioIcon.TAB_DECK, 0),
            Triple(getString(R.string.tab_lyrics), StudioIcon.TAB_LYRICS, 1),
            Triple(getString(R.string.tab_spectrogram), StudioIcon.TAB_SPECTROGRAM, 2),
            Triple(getString(R.string.tab_library), StudioIcon.TAB_LIBRARY, 3)
        )

        val pills = ArrayList<LinearLayout>()
        val icons = ArrayList<StudioIconButton>()
        val labels = ArrayList<TextView>()

        items.forEach { (label, icon, idx) ->
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                setOnClickListener { showTab(idx) }
            }
            val pill = LinearLayout(this).apply {
                gravity = Gravity.CENTER
            }
            val iconBtn = StudioIconButton(this, icon, label).apply {
                this.tokens = this@MainActivity.tokens
                iconSizeDp = 19f
                showFocusRingWhenFocused = false
                isClickable = false
                isFocusable = false
            }
            pill.addView(iconBtn, LinearLayout.LayoutParams(dp(48f), dp(30f)))
            val txt = TextView(this).apply {
                text = label
                textSize = 10.5f
                setPadding(0, dp(2f), 0, 0)
            }
            col.addView(pill, LinearLayout.LayoutParams(dp(54f), dp(30f)))
            col.addView(txt, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            nav.addView(col, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
            pills.add(pill)
            icons.add(iconBtn)
            labels.add(txt)
        }
        navPills = pills
        navIcons = icons
        navLabels = labels
        return nav
    }

    private fun showTab(index: Int) {
        currentTab = index
        tabViews.forEachIndexed { idx, view ->
            view.visibility = if (idx == index) View.VISIBLE else View.GONE
        }
        if (::floatingMiniPlayer.isInitialized) {
            floatingMiniPlayer.visibility = if (index == 0) View.GONE else View.VISIBLE
        }
        if (::navPills.isInitialized) {
            navPills.forEachIndexed { idx, pill ->
                val active = (idx == index)
                pill.background = if (active) {
                    GradientDrawable().apply {
                        setColor(tokens.primaryContainer)
                        cornerRadius = StudioUiChrome.dpF(this@MainActivity, 999f)
                    }
                } else {
                    null
                }
                navIcons[idx].iconTint = if (active) tokens.onPrimaryContainer else tokens.inkMuted
                navLabels[idx].setTextColor(if (active) tokens.accentPrimary else tokens.inkMuted)
                navLabels[idx].typeface = if (active) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
            }
        }
    }

    private fun bindSnapshot(snap: PlayerSnapshot) {
        val track = snap.currentTrack
        val isPlaying = (snap.state == PlaybackState.PLAYING)
        if (track != null && track.id != loadedLyricsTrackId) {
            loadedLyricsTrackId = track.id
            lyricsController.loadLyrics(LrcParser.parse(track.embeddedLyrics.orEmpty()))
            lyricsOffsetLabel.text = "${lyricsController.getUserOffsetMs()} ms"
        }

        val badgeShort = track?.let { "${it.codec.name} · ${it.bitDepth}/${it.sampleRateHz / 1000}" } ?: "NO TRACK"
        heroArtworkView.isPlaying = isPlaying
        heroArtworkView.bindTrack(track?.id ?: "empty", track?.title ?: "SonoraOboe", track?.filePath, badgeShort)

        deckTitleText.text = track?.title ?: "Sin pista seleccionada"
        deckArtistText.text = track?.let { "${it.artist} · ${it.album}" } ?: ""
        val mode = if (snap.telemetry.isExclusive) "EXCL" else "SHARED"
        val khz = if (snap.telemetry.sampleRateHz > 0) snap.telemetry.sampleRateHz / 1000.0 else (track?.sampleRateHz ?: 0) / 1000.0
        val bits = track?.bitDepth ?: 24
        val bp = if (snap.bitPerfectEnabled) " · BIT-PERFECT" else ""
        deckQualityBadge.text = "${track?.codec?.name ?: "FLAC"} · $bits-bit / $khz kHz · $mode$bp  ›"

        waveformView.isPlaying = isPlaying
        waveformView.durationMs = snap.durationMs.coerceAtLeast(1L)
        waveformView.positionMs = snap.positionMs
        waveformView.loopAMs = snap.loopAMs
        waveformView.loopBMs = snap.loopBMs

        elapsedText.text = StudioUiChrome.formatDuration(snap.positionMs)
        remainingText.text = StudioUiChrome.formatDuration(snap.durationMs)

        // Material 3 Expressive morphing Play/Pause: circle pill paused -> rounded squircle playing
        playHeroBtn.icon = if (isPlaying) StudioIcon.PAUSE else StudioIcon.PLAY
        playHeroBtn.background = StudioUiChrome.buttonBackground(
            this,
            tokens.accentPrimary,
            tokens.accentPrimary,
            tokens.focusRing,
            radiusDp = if (isPlaying) 18f else 30f,
            strokeDp = 0f
        )
        shuffleBtn.iconTint = if (snap.shuffleEnabled) tokens.accentPrimary else tokens.inkMuted
        repeatBtn.icon = if (snap.repeatMode == RepeatMode.ONE) StudioIcon.REPEAT_ONE else StudioIcon.REPEAT
        repeatBtn.iconTint = if (snap.repeatMode != RepeatMode.OFF) tokens.accentPrimary else tokens.inkMuted
        val isFav = track != null && snap.favoriteTrackIds.contains(track.id)
        favBtn.icon = if (isFav) StudioIcon.HEART_FILLED else StudioIcon.HEART_OUTLINE
        favBtn.iconTint = if (isFav) tokens.accentPrimary else tokens.inkMuted

        stylePillState(abLoopChip, snap.loopAMs != null)
        abLoopChip.text = when {
            snap.loopAMs != null && snap.loopBMs != null -> "A↔B"
            snap.loopAMs != null -> "A-?"
            else -> "A-B"
        }
        val sleepActive = (snap.sleepTimerRemainingMs ?: 0L) > 0L
        stylePillState(sleepChip, sleepActive)
        sleepChip.text = if (sleepActive) "15M ON" else "SLEEP"
        stylePillState(bitPerfectChip, snap.bitPerfectEnabled)

        // Sync floating Mini-Player
        miniArtView.bindTrack(track?.id ?: "empty", track?.title ?: "S", track?.filePath, badgeShort)
        miniTitleText.text = track?.title ?: "Sin pista"
        miniArtistText.text = track?.artist ?: ""
        miniPlayBtn.icon = if (isPlaying) StudioIcon.PAUSE else StudioIcon.PLAY
        val trackW = miniProgressTrack.width
        if (trackW > 0 && snap.durationMs > 0L) {
            val lp = miniProgressFill.layoutParams
            lp.width = ((snap.positionMs.toFloat() / snap.durationMs).coerceIn(0f, 1f) * trackW).toInt()
            miniProgressFill.layoutParams = lp
        }

        // Sync lyrics header & live preview card
        lyricsHeaderTitle.text = track?.title ?: "Letras"
        lyricsHeaderSub.text = track?.let { "${it.artist} · ${if (lyricsController.getLyrics().isSynced) "LRC/ELRC SYNC" else "TEXTO"}" } ?: ""
        lyricsView.updatePlaybackPosition(snap.positionMs)
        val lines = lyricsController.getLyrics().lines
        val activeIdx = lyricsController.findActiveLineIndex(snap.positionMs).coerceAtLeast(0)
        miniLyricCurrent.text = lines.getOrNull(activeIdx)?.text ?: "Pulsa para ver letras sincronizadas"
        miniLyricNext.text = lines.getOrNull(activeIdx + 1)?.text ?: ""

        if (::eqRackView.isInitialized) {
            eqRackView.bandGainsDb = snap.activeEqPreset.clampedGainsDb
            eqRackView.bitPerfectBypass = snap.bitPerfectEnabled
            eqPresetLabel.text = if (snap.bitPerfectEnabled) "BYPASS" else snap.activeEqPreset.name.uppercase()
        }
    }

    private fun refreshLibraryRows() {
        if (!::libraryListContainer.isInitialized) return
        libraryListContainer.removeAllViews()
        val favs = playerController.getSnapshot().favoriteTrackIds
        val base = libraryManager.filter(
            LibraryFilter(query = libraryQuery, hiResOnly = (libraryFilterMode == 1))
        )
        val filtered = if (libraryFilterMode == 2) base.filter { favs.contains(it.id) } else base
        val currentId = playerController.currentTrack()?.id

        if (filtered.isEmpty()) {
            libraryListContainer.addView(TextView(this).apply {
                text = "Ninguna pista coincide con el filtro actual."
                setTextColor(tokens.inkMuted)
                textSize = 13f
                setPadding(dp(8f), dp(18f), dp(8f), dp(18f))
            })
            return
        }

        filtered.forEach { track ->
            val isCurrent = (track.id == currentId)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(60f)
                setPadding(dp(10f), dp(8f), dp(12f), dp(8f))
                background = GradientDrawable().apply {
                    setColor(if (isCurrent) tokens.secondaryContainer else Color.TRANSPARENT)
                    cornerRadius = StudioUiChrome.dpF(this@MainActivity, 14f)
                }
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    val idx = filtered.indexOf(track).coerceAtLeast(0)
                    playerController.setQueue(filtered, startIndex = idx, autoPlay = true)
                    showTab(0)
                }
            }
            val thumb = MornyeArtworkView(this, cornerRadiusDp = 10f, showAmbientHalo = false, compactThumbnail = true).apply {
                this.tokens = this@MainActivity.tokens
                bindTrack(track.id, track.title, track.filePath, track.codec.name)
            }
            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12f), 0, dp(8f), 0)
            }
            info.addView(TextView(this).apply {
                text = track.title
                setTextColor(if (isCurrent) tokens.onSecondaryContainer else tokens.inkPrimary)
                textSize = 14f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            info.addView(TextView(this).apply {
                text = "${track.artist} · ${track.album}"
                setTextColor(if (isCurrent) tokens.onSecondaryContainer else tokens.inkMuted)
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })

            val badge = TextView(this).apply {
                text = "${track.codec.name} ${track.bitDepth}/${track.sampleRateHz / 1000}"
                setTextColor(if (track.isHiRes) tokens.onPrimaryContainer else tokens.inkMuted)
                textSize = 10f
                typeface = Typeface.MONOSPACE
                setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
                background = GradientDrawable().apply {
                    setColor(if (track.isHiRes) tokens.primaryContainer else tokens.bgSurface)
                    cornerRadius = StudioUiChrome.dpF(this@MainActivity, 6f)
                }
            }
            row.addView(thumb, LinearLayout.LayoutParams(dp(44f), dp(44f)))
            row.addView(info, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            row.addView(badge, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            libraryListContainer.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = dp(4f)
            })
        }
    }

    private fun runSpectrogramAnalysis() {
        val sr = if (specSignalPreset == 1) 44_100 else 96_000
        val cutoffHz = when (specSignalPreset) {
            0 -> 40_000.0
            1 -> 21_500.0
            else -> 16_000.0
        }
        val samples = generateBandLimitedDemo(16_384, sr, cutoffHz)
        val spec = FftEngine.computeSpectrogram(samples, sr, 2048, 512)
        val report = SpectrogramAuthenticityAnalyzer.analyze(spec, nominalBitDepth = if (specSignalPreset == 1) 16 else 24)
        val cmp = YouTubeMusicSpectrogramComparator.compareAgainstOfflineProfile(spec, ytmProfile)

        spectrogramView.setData(spec, cmp)
        specVerdictTitle.text = report.verdict.label
        specVerdictTitle.setTextColor(
            when (report.verdict) {
                AuthenticityVerdict.AUTHENTIC_HIRES_100,
                AuthenticityVerdict.AUTHENTIC_LOSSLESS_CD -> tokens.statusAuthentic
                AuthenticityVerdict.SUSPECTED_UPSAMPLED_FAKE_HIRES -> tokens.statusWarning
                AuthenticityVerdict.LOSSY_TRANSCODE_DETECTED -> tokens.statusDanger
                AuthenticityVerdict.INSUFFICIENT_SIGNAL -> tokens.inkMuted
            }
        )
        specMetricsText.text =
            "SCORE: ${report.authenticityScore}/100  |  CORTE: ${report.effectiveCutoffHz.roundToInt()} Hz  |  " +
                "PEND.: ${report.shelfSharpnessDbPerKhz.roundToInt()} dB/kHz  |  r=${"%.2f".format(cmp.masterMatchCorrelation)}"
        specExplainText.text = "${report.explanation}\n${cmp.explanation}"
    }

    private fun generateBandLimitedDemo(sampleCount: Int, sampleRateHz: Int, cutoffHz: Double): FloatArray {
        val out = FloatArray(sampleCount)
        val step = 600.0
        val numTones = (((cutoffHz - 400.0) / step).toInt()).coerceAtLeast(1)
        val amp = 0.65 / sqrt(numTones.toDouble())
        for (t in 0 until numTones) {
            val freq = 400.0 + t * step
            val phase = t * 1.13
            for (i in 0 until sampleCount) {
                out[i] += (amp * sin(2.0 * PI * freq * i / sampleRateHz + phase)).toFloat()
            }
        }
        return out
    }

    private fun requestAndScanLocalAudio() {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
            scanDeviceAudio()
        } else {
            requestPermissions(arrayOf(permission), REQ_AUDIO_PERMISSION)
        }
    }

    private fun scanDeviceAudio() {
        val found = ArrayList<AudioTrack>()
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.DURATION
        )
        try {
            contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                "${MediaStore.Audio.Media.IS_MUSIC} != 0",
                null,
                "${MediaStore.Audio.Media.TITLE} ASC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val dataCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
                val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                while (cursor.moveToNext() && found.size < 200) {
                    val path = cursor.getString(dataCol) ?: continue
                    val ext = path.substringAfterLast('.', "").lowercase()
                    val codec = when (ext) {
                        "flac" -> AudioFormatCodec.FLAC
                        "wav" -> AudioFormatCodec.WAV
                        "m4a" -> AudioFormatCodec.ALAC
                        "mp3" -> AudioFormatCodec.MP3
                        "opus" -> AudioFormatCodec.OPUS
                        "ogg" -> AudioFormatCodec.OGG
                        else -> AudioFormatCodec.UNKNOWN
                    }
                    found.add(
                        AudioTrack(
                            id = "ms-${cursor.getLong(idCol)}",
                            title = cursor.getString(titleCol) ?: path.substringAfterLast('/'),
                            artist = cursor.getString(artistCol) ?: "Desconocido",
                            album = cursor.getString(albumCol) ?: "Local",
                            folderPath = path.substringBeforeLast('/', "/Music"),
                            filePath = path,
                            codec = codec,
                            sampleRateHz = if (codec.isLossless) 96_000 else 44_100,
                            bitDepth = if (codec.isLossless) 24 else 16,
                            channels = 2,
                            bitrateKbps = if (codec.isLossless) 2_400 else 256,
                            durationMs = cursor.getLong(durCol).coerceAtLeast(1_000L)
                        )
                    )
                }
            }
            if (found.isNotEmpty()) {
                libraryManager.indexTracks(buildCuratedDemoCatalog() + found)
                scanStatusMessage = "Se encontraron ${found.size} pista(s) locales + 4 demos."
            } else {
                scanStatusMessage = "No se encontraron archivos de música local (mostrando 4 demos)."
            }
        } catch (e: Exception) {
            scanStatusMessage = "No se pudo escanear audio local: ${e.message}"
        }
        libraryStatusText.text = scanStatusMessage
        refreshLibraryRows()
    }

    private fun tonalPillButton(label: String, highlighted: Boolean = false, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 11f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            isAllCaps = false
            minimumHeight = dp(44f)
            minimumWidth = dp(44f)
            setPadding(dp(10f), 0, dp(10f), 0)
            stylePillState(this, highlighted)
            setOnClickListener { onClick() }
        }

    private fun stylePillState(btn: Button, active: Boolean) {
        btn.setTextColor(if (active) tokens.onPrimaryContainer else tokens.onSecondaryContainer)
        btn.background = StudioUiChrome.buttonBackground(
            this,
            fillColor = if (active) tokens.primaryContainer else tokens.secondaryContainer,
            strokeColor = if (active) tokens.accentPrimary else Color.TRANSPARENT,
            focusRingColor = tokens.focusRing,
            radiusDp = 999f,
            strokeDp = if (active) 1f else 0f
        )
    }

    private fun settingsSwitch(label: String, checked: Boolean, onChanged: (Boolean) -> Unit): Switch =
        Switch(this).apply {
            text = label
            isChecked = checked
            minimumHeight = dp(48f)
            textSize = 13f
            setTextColor(tokens.inkPrimary)
            setPadding(0, dp(4f), 0, dp(4f))
            setOnCheckedChangeListener { _, isChecked -> onChanged(isChecked) }
        }

    private fun blendColor(a: Int, b: Int, ratioA: Float): Int {
        val inv = 1f - ratioA
        val r = (Color.red(a) * ratioA + Color.red(b) * inv).toInt().coerceIn(0, 255)
        val g = (Color.green(a) * ratioA + Color.green(b) * inv).toInt().coerceIn(0, 255)
        val bl = (Color.blue(a) * ratioA + Color.blue(b) * inv).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, bl)
    }

    private fun spacer(widthDp: Float): View =
        View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(widthDp), 1) }

    private fun dp(valueDp: Float): Int = StudioUiChrome.dp(this, valueDp)

    private fun buildCuratedDemoCatalog(): List<AudioTrack> = listOf(
        AudioTrack(
            id = "demo-1",
            title = "Cordillera en Silencio",
            artist = "Sonora Ensemble",
            album = "Sesiones de Masterización I",
            folderPath = "/Music/HiRes",
            filePath = "/Music/HiRes/cordillera_24_96.flac",
            codec = AudioFormatCodec.FLAC,
            sampleRateHz = 96_000,
            bitDepth = 24,
            channels = 2,
            bitrateKbps = 2_890,
            durationMs = 216_000L,
            embeddedLyrics = """
                [ti:Cordillera en Silencio]
                [ar:Sonora Ensemble]
                [00:00.00]<00:00.00>Música <00:00.70>local <00:01.40>con <00:01.90>fidelidad <00:02.70>pura
                [00:04.00]Motor nativo Google Oboe de baja latencia
                [00:08.50]Audio Hi-Res 24-bit y 96 kHz Bit-Perfect
                [00:13.00]Verifica cada espectrograma frente a YouTube Music
                [00:17.50]Sin telemetría, licencia MIT y control total del archivo
            """.trimIndent()
        ),
        AudioTrack(
            id = "demo-2",
            title = "Nocturno en Aluminio",
            artist = "Trío Valparaíso",
            album = "Archival Tape 192",
            folderPath = "/Music/HiRes",
            filePath = "/Music/HiRes/nocturno_24_192.flac",
            codec = AudioFormatCodec.FLAC,
            sampleRateHz = 192_000,
            bitDepth = 24,
            channels = 2,
            bitrateKbps = 5_420,
            durationMs = 248_000L,
            embeddedLyrics = """
                [ti:Nocturno en Aluminio]
                [ar:Trío Valparaíso]
                [00:00.00]La aguja desciende sobre el surco silencioso
                [00:05.00]Armónicos abiertos sobre veinte kilohercios
                [00:10.00]Resonancia cálida sin compresión artificial
                [00:15.00]Cada matiz preservado en tu biblioteca local
            """.trimIndent()
        ),
        AudioTrack(
            id = "demo-3",
            title = "Estudio de Cuerdas No. 4",
            artist = "Orquesta del Sur",
            album = "Cinta Maestra Analógica",
            folderPath = "/Music/WAV",
            filePath = "/Music/WAV/estudio_32_96.wav",
            codec = AudioFormatCodec.WAV,
            sampleRateHz = 96_000,
            bitDepth = 32,
            channels = 2,
            bitrateKbps = 6_144,
            durationMs = 194_000L,
            embeddedLyrics = """
                [ti:Estudio de Cuerdas No. 4]
                [ar:Orquesta del Sur]
                [00:00.00]Movimiento I — Allegro analógico
                [00:04.50]Rango dinámico amplio en 32-bit flotante
                [00:09.50]Silencio de fondo libre de ruido digital
            """.trimIndent()
        ),
        AudioTrack(
            id = "demo-4",
            title = "Lluvia sobre Vidrio (CD)",
            artist = "Camila & Los Andes",
            album = "Edición Lossless 44.1",
            folderPath = "/Music/CD",
            filePath = "/Music/CD/lluvia_16_44.flac",
            codec = AudioFormatCodec.FLAC,
            sampleRateHz = 44_100,
            bitDepth = 16,
            channels = 2,
            bitrateKbps = 918,
            durationMs = 182_000L,
            embeddedLyrics = """
                [ti:Lluvia sobre Vidrio (CD)]
                [ar:Camila & Los Andes]
                [00:00.00]Gotas lentas contra el marco de madera
                [00:05.50]Calidad de disco compacto 16-bit 44.1 kHz
                [00:11.00]Sin cortes lossy antes de veintidós kilohercios
            """.trimIndent()
        )
    )

    companion object {
        private const val REQ_AUDIO_PERMISSION = 4001
    }
}
