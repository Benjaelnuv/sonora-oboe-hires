// SPDX-License-Identifier: MIT
package org.hiresplayer.android.ui

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import org.hiresplayer.R
import org.hiresplayer.android.audio.AndroidMediaDecoder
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
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Native Android `MainActivity` implementing the Mornye-inspired Material 3 Expressive
 * audio player shell (`mornye-m3-expressive-audio`) over Kotlin + Google Oboe C++17.
 *
 * Audited against `frontend-master-architect`, `unslop`, and `android-kotlin-hub`:
 * - Edge-to-edge SDK 35 with `WindowInsets` (`systemBars`, `displayCutout`, `ime`) + bottom scrim
 * - Non-destructive in-place updates for mode/filter/EQ toggles (preserves scroll and IME focus)
 * - Async background `MediaStore` scan, STFT spectrogram analysis, and streaming local PCM feeder
 * - 3-state runtime permission flow (`granted` / rationale dialog / permanent denial -> Settings)
 * - WCAG 2.2 AA/AAA: `>= 48dp` touch targets, `2dp` focus rings, `RippleDrawable`, tabular numerals
 */
class MainActivity : Activity() {

    private lateinit var audioBridge: OboeJniBridge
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
    private var scanStatusMessage: String = "Catálogo demo listo · escanea tu dispositivo para añadir pistas"

    // Background workers (zero synchronous disk/FFT I/O on Main Thread)
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SonoraIoWorker").apply { isDaemon = true }
    }
    private val playbackExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SonoraPcmFeeder").apply { isDaemon = true }
    }
    private val analysisGeneration = AtomicInteger(0)
    private val feederGeneration = AtomicInteger(0)
    private var currentFeederCancel = AtomicBoolean(true)
    private var lastFedTrackId: String? = null
    private var lastPlaybackState: PlaybackState = PlaybackState.IDLE

    // Cached inset values so tab padding stays exact across tab switches & theme rebuilds
    private var lastBottomChromeInsetPx: Int = 0
    private var lastImeVisible: Boolean = false
    private var lastImeInsetPx: Int = 0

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

    // Dynamic views refreshed by state snapshots / in-place interactions
    private lateinit var topBarView: LinearLayout
    private lateinit var tabViews: List<View>
    private lateinit var nowPlayingContent: LinearLayout
    private lateinit var lyricsTabContainer: LinearLayout
    private lateinit var spectrogramContent: LinearLayout
    private lateinit var libraryContent: LinearLayout
    private lateinit var bottomScrimView: View
    private lateinit var floatingChrome: LinearLayout
    private lateinit var floatingMiniPlayer: LinearLayout
    private lateinit var miniArtView: MornyeArtworkView
    private lateinit var miniTitleText: TextView
    private lateinit var miniArtistText: TextView
    private lateinit var miniPlayBtn: StudioIconButton
    private lateinit var miniProgressFill: View
    private lateinit var miniProgressTrack: FrameLayout

    private lateinit var navCols: List<LinearLayout>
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
    private var specModeButtons: List<Pair<SpectrogramViewMode, Button>> = emptyList()
    private var specSignalButtons: List<Pair<Int, Button>> = emptyList()
    private var ytmProfileButtons: List<Pair<YouTubeMusicStreamProfile, Button>> = emptyList()

    private lateinit var libraryListContainer: LinearLayout
    private lateinit var libraryStatusText: TextView
    private var libraryFilterButtons: List<Pair<Int, Button>> = emptyList()
    private lateinit var eqRackView: EqualizerRackView
    private lateinit var eqPresetLabel: TextView
    private var eqPresetButtons: List<Pair<EqualizerPreset, Button>> = emptyList()

    private var loadedLyricsTrackId: String? = null
    private val stateListener: (PlayerSnapshot) -> Unit = { snap ->
        if (::deckTitleText.isInitialized) {
            handlePlaybackFeederSync(snap)
            bindSnapshot(snap)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val nightMask = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        preferDarkTheme = (nightMask != Configuration.UI_MODE_NIGHT_NO)
        tokens = SonoraDesignTokens.resolve(preferDarkTheme, accessibilityConfig.highContrastMode)

        audioBridge = OboeJniBridge()
        playerController = PlayerController(audioBridge)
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
        stopAudioFeeder()
        analysisGeneration.incrementAndGet()
        if (::playerController.isInitialized) {
            playerController.removeListener(stateListener)
        }
        if (::audioBridge.isInitialized) {
            audioBridge.closeStream()
        }
        ioExecutor.shutdownNow()
        playbackExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_AUDIO_PERMISSION) {
            val permission = audioReadPermission()
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                scanDeviceAudioAsync()
            } else if (!shouldShowRequestPermissionRationale(permission)) {
                scanStatusMessage = "Permiso denegado permanentemente · puedes activarlo en Ajustes"
                if (::libraryStatusText.isInitialized) libraryStatusText.text = scanStatusMessage
                AlertDialog.Builder(this)
                    .setTitle("Permiso de audio requerido")
                    .setMessage("Para escanear archivos locales sin conexión, activa el permiso de música y audio en los ajustes de la aplicación.")
                    .setPositiveButton("Abrir ajustes") { _, _ ->
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", packageName, null)
                        }
                        startActivity(intent)
                    }
                    .setNegativeButton("Seguir con demos", null)
                    .show()
            } else {
                scanStatusMessage = "Permiso de audio denegado · catálogo demo activo"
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
        if (Build.VERSION.SDK_INT < 35) {
            @Suppress("DEPRECATION")
            run {
                window.statusBarColor = Color.TRANSPARENT
                window.navigationBarColor = Color.TRANSPARENT
            }
        }
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.R..34) {
            @Suppress("DEPRECATION")
            window.setDecorFitsSystemWindows(false)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.Q..34) {
            @Suppress("DEPRECATION")
            window.isStatusBarContrastEnforced = false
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

        // Main content host behind floating chrome
        val contentHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(tokens.bgCanvas)
        }
        topBarView = buildTopBar()
        contentHost.addView(topBarView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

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

        // Smooth bottom gradient scrim so scrolling lists fade behind floating bars
        bottomScrimView = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    tokens.bgCanvas and 0x00FFFFFF,
                    (tokens.bgCanvas and 0x00FFFFFF) or 0xCC000000.toInt(),
                    tokens.bgCanvas
                )
            )
            isClickable = false
            isFocusable = false
        }
        root.addView(
            bottomScrimView,
            FrameLayout.LayoutParams(MATCH_PARENT, dp(176f), Gravity.BOTTOM)
        )

        // Floating Mornye bottom chrome: Mini-Player + Pill Navigation Bar
        floatingChrome = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), 0, dp(12f), dp(12f))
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

        // Edge-to-edge WindowInsets listener (systemBars + displayCutout + IME)
        root.setOnApplyWindowInsetsListener { _, insets ->
            val topInset: Int
            val bottomInset: Int
            val imeInset: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val sys = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val ime = insets.getInsets(WindowInsets.Type.ime())
                topInset = sys.top
                bottomInset = sys.bottom
                imeInset = ime.bottom
            } else {
                @Suppress("DEPRECATION")
                run {
                    topInset = insets.systemWindowInsetTop
                    bottomInset = insets.systemWindowInsetBottom
                    imeInset = 0
                }
            }
            lastBottomChromeInsetPx = bottomInset
            lastImeInsetPx = imeInset
            lastImeVisible = imeInset > bottomInset + dp(24f)

            topBarView.setPadding(dp(20f), dp(12f) + topInset, dp(12f), dp(8f))
            floatingChrome.setPadding(dp(12f), 0, dp(12f), dp(12f) + bottomInset)
            floatingChrome.visibility = if (lastImeVisible) View.GONE else View.VISIBLE
            bottomScrimView.visibility = if (lastImeVisible) View.GONE else View.VISIBLE
            val scrimLp = bottomScrimView.layoutParams
            val targetScrimH = dp(if (currentTab == 0) 112f else 184f) + bottomInset
            if (scrimLp != null && scrimLp.height != targetScrimH) {
                scrimLp.height = targetScrimH
                bottomScrimView.layoutParams = scrimLp
            }
            applyScrollBottomPadding()
            insets
        }

        setContentView(root)
        root.requestApplyInsets()
        showTab(currentTab)
        runSpectrogramAnalysisAsync()
        refreshLibraryRows()
        bindSnapshot(playerController.getSnapshot())
    }

    private fun applyScrollBottomPadding() {
        val baseExtra = if (lastImeVisible) {
            lastImeInsetPx + dp(20f)
        } else {
            lastBottomChromeInsetPx + dp(12f)
        }
        val deckBottom = if (lastImeVisible) baseExtra else baseExtra + dp(88f)
        val secondaryBottom = if (lastImeVisible) baseExtra else baseExtra + dp(156f)

        if (::nowPlayingContent.isInitialized) {
            nowPlayingContent.setPadding(dp(20f), dp(8f), dp(20f), deckBottom)
        }
        if (::lyricsTabContainer.isInitialized) {
            lyricsTabContainer.setPadding(0, 0, 0, if (lastImeVisible) baseExtra else baseExtra + dp(148f))
        }
        if (::spectrogramContent.isInitialized) {
            spectrogramContent.setPadding(dp(16f), dp(8f), dp(16f), secondaryBottom)
        }
        if (::libraryContent.isInitialized) {
            libraryContent.setPadding(dp(16f), dp(8f), dp(16f), secondaryBottom)
        }
    }

    private fun buildTopBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20f), dp(12f), dp(12f), dp(8f))
        }

        val brandBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val brand = TextView(this).apply {
            text = getString(R.string.brand_mark)
            setTextColor(tokens.inkPrimary)
            textSize = 18f
            typeface = mediumTypeface()
        }
        val sub = TextView(this).apply {
            text = getString(R.string.badge_local_mode)
            setTextColor(tokens.inkMuted)
            textSize = 11f
            typeface = Typeface.MONOSPACE
            fontFeatureSettings = "tnum"
        }
        brandBlock.addView(brand)
        brandBlock.addView(sub)

        val themeLabelText = when (tokens.variant) {
            ThemeVariant.DARK -> "Oscuro"
            ThemeVariant.LIGHT -> "Claro"
            ThemeVariant.HIGH_CONTRAST -> "AAA"
        }
        val themeToggle = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48f)
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            background = StudioUiChrome.buttonBackground(
                this@MainActivity,
                fillColor = tokens.secondaryContainer,
                strokeColor = Color.TRANSPARENT,
                focusRingColor = tokens.focusRing,
                radiusDp = StudioTypographySpec.CONTROL_RADIUS_DP.toFloat(),
                strokeDp = 0f
            )
            isClickable = true
            isFocusable = true
            contentDescription = "Cambiar tema de color, actual: $themeLabelText"
            setOnClickListener { toggleTheme() }
        }
        val themeChip = TextView(this).apply {
            text = themeLabelText
            setTextColor(tokens.onSecondaryContainer)
            textSize = 12f
            typeface = mediumTypeface()
            maxLines = 1
            setPadding(0, 0, dp(8f), 0)
        }
        val themeIcon = StudioIconButton(this, StudioIcon.THEME_TOGGLE, "").apply {
            this.tokens = this@MainActivity.tokens
            iconTint = this@MainActivity.tokens.onSecondaryContainer
            iconSizeDp = 18f
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        themeToggle.addView(themeChip)
        themeToggle.addView(themeIcon, LinearLayout.LayoutParams(dp(20f), dp(20f)))

        bar.addView(brandBlock, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        bar.addView(themeToggle, LinearLayout.LayoutParams(WRAP_CONTENT, dp(48f)))
        return bar
    }

    private fun buildNowPlayingTab(): View {
        val ambientBg = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                blendColor(tokens.primaryContainer, tokens.bgCanvas, 0.24f),
                tokens.bgCanvas,
                tokens.bgCanvas
            )
        )
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            background = ambientBg
        }
        nowPlayingContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20f), dp(8f), dp(20f), dp(100f))
        }

        heroArtworkView = MornyeArtworkView(this, cornerRadiusDp = 24f, showAmbientHalo = false).apply {
            this.tokens = this@MainActivity.tokens
            reducedMotion = accessibilityConfig.reducedMotion
        }
        nowPlayingContent.addView(heroArtworkView, LinearLayout.LayoutParams(dp(256f), dp(256f)))

        val metaBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4f), dp(16f), dp(4f), dp(8f))
        }
        deckTitleText = TextView(this).apply {
            setTextColor(tokens.inkPrimary)
            textSize = StudioTypographySpec.DISPLAY_SIZE_SP
            typeface = mediumTypeface()
            letterSpacing = StudioTypographySpec.DISPLAY_TRACKING_EM
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        deckArtistText = TextView(this).apply {
            setTextColor(tokens.inkMuted)
            textSize = StudioTypographySpec.BODY_SIZE_SP
            setPadding(0, dp(4f), 0, dp(8f))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

        // >= 48dp touch target container for quality badge jumping to Espectro
        deckQualityBadge = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            fontFeatureSettings = "tnum"
            setTextColor(tokens.onPrimaryContainer)
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
            background = StudioUiChrome.buttonBackground(
                this@MainActivity,
                fillColor = tokens.primaryContainer,
                strokeColor = Color.TRANSPARENT,
                focusRingColor = tokens.focusRing,
                radiusDp = StudioTypographySpec.CONTROL_RADIUS_DP.toFloat(),
                strokeDp = 0f
            )
            isClickable = true
            isFocusable = true
            contentDescription = "Ver verificación espectral de esta pista"
            setOnClickListener { showTab(2) }
        }
        metaBlock.addView(deckTitleText)
        metaBlock.addView(deckArtistText)
        metaBlock.addView(deckQualityBadge, LinearLayout.LayoutParams(WRAP_CONTENT, dp(48f)))
        nowPlayingContent.addView(metaBlock, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Wavy Material 3 Expressive scrubber
        waveformView = WaveformSeekView(this).apply {
            this.tokens = this@MainActivity.tokens
            reducedMotion = accessibilityConfig.reducedMotion
            onSeekRequested = { ms ->
                playerController.seekTo(ms)
                restartAudioFeederIfPlaying(ms)
            }
        }
        nowPlayingContent.addView(waveformView, LinearLayout.LayoutParams(MATCH_PARENT, dp(48f)))

        val timeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4f), 0, dp(4f), dp(12f))
        }
        elapsedText = TextView(this).apply {
            text = "00:00"
            setTextColor(tokens.inkMuted)
            textSize = 11f
            typeface = Typeface.MONOSPACE
            fontFeatureSettings = "tnum"
        }
        remainingText = TextView(this).apply {
            text = "00:00"
            setTextColor(tokens.inkMuted)
            textSize = 11f
            typeface = Typeface.MONOSPACE
            fontFeatureSettings = "tnum"
            gravity = Gravity.END
        }
        timeRow.addView(elapsedText, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        timeRow.addView(remainingText, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        nowPlayingContent.addView(timeRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Material 3 Expressive morphing transport row
        val transportRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(4f), 0, dp(16f))
        }
        shuffleBtn = StudioIconButton(this, StudioIcon.SHUFFLE, "Reproducción aleatoria").apply {
            this.tokens = this@MainActivity.tokens
            iconSizeDp = 20f
            background = StudioUiChrome.buttonBackground(
                this@MainActivity,
                Color.TRANSPARENT,
                Color.TRANSPARENT,
                this@MainActivity.tokens.focusRing,
                radiusDp = 12f,
                strokeDp = 0f
            )
            setOnClickListener { playerController.toggleShuffle() }
        }
        val prevBtn = StudioIconButton(this, StudioIcon.PREV, "Pista anterior").apply {
            this.tokens = this@MainActivity.tokens
            iconTint = this@MainActivity.tokens.onSecondaryContainer
            iconSizeDp = 20f
            background = StudioUiChrome.buttonBackground(
                this@MainActivity,
                this@MainActivity.tokens.secondaryContainer,
                Color.TRANSPARENT,
                this@MainActivity.tokens.focusRing,
                radiusDp = 16f,
                strokeDp = 0f
            )
            setOnClickListener { playerController.previous() }
        }
        playHeroBtn = StudioIconButton(this, StudioIcon.PLAY, "Reproducir o pausar").apply {
            this.tokens = this@MainActivity.tokens
            iconTint = this@MainActivity.tokens.onAccent
            iconSizeDp = 24f
            setOnClickListener { playerController.togglePlayPause() }
        }
        val nextBtn = StudioIconButton(this, StudioIcon.NEXT, "Siguiente pista").apply {
            this.tokens = this@MainActivity.tokens
            iconTint = this@MainActivity.tokens.onSecondaryContainer
            iconSizeDp = 20f
            background = StudioUiChrome.buttonBackground(
                this@MainActivity,
                this@MainActivity.tokens.secondaryContainer,
                Color.TRANSPARENT,
                this@MainActivity.tokens.focusRing,
                radiusDp = 16f,
                strokeDp = 0f
            )
            setOnClickListener { playerController.next() }
        }
        repeatBtn = StudioIconButton(this, StudioIcon.REPEAT, "Modo de repetición").apply {
            this.tokens = this@MainActivity.tokens
            iconSizeDp = 20f
            background = StudioUiChrome.buttonBackground(
                this@MainActivity,
                Color.TRANSPARENT,
                Color.TRANSPARENT,
                this@MainActivity.tokens.focusRing,
                radiusDp = 12f,
                strokeDp = 0f
            )
            setOnClickListener { playerController.cycleRepeatMode() }
        }

        transportRow.addView(shuffleBtn, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        transportRow.addView(spacer(8f))
        transportRow.addView(prevBtn, LinearLayout.LayoutParams(dp(56f), dp(52f)))
        transportRow.addView(spacer(12f))
        transportRow.addView(playHeroBtn, LinearLayout.LayoutParams(dp(76f), dp(60f)))
        transportRow.addView(spacer(12f))
        transportRow.addView(nextBtn, LinearLayout.LayoutParams(dp(56f), dp(52f)))
        transportRow.addView(spacer(8f))
        transportRow.addView(repeatBtn, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        nowPlayingContent.addView(transportRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Tonal action row (all >= 48dp height)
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
        sleepChip = tonalPillButton("Timer") {
            val rem = playerController.getSnapshot().sleepTimerRemainingMs
            if (rem != null && rem > 0L) playerController.cancelSleepTimer()
            else playerController.startSleepTimer(15L * 60L * 1000L)
        }
        bitPerfectChip = tonalPillButton("Bit-Perfect") {
            playerController.setBitPerfectBypass(!playerController.getSnapshot().bitPerfectEnabled)
        }
        favBtn = StudioIconButton(this, StudioIcon.HEART_OUTLINE, "Marcar favorita").apply {
            this.tokens = this@MainActivity.tokens
            iconSizeDp = 18f
            background = StudioUiChrome.buttonBackground(
                this@MainActivity,
                this@MainActivity.tokens.bgSurface,
                this@MainActivity.tokens.borderSubtle,
                this@MainActivity.tokens.focusRing,
                radiusDp = StudioTypographySpec.CONTROL_RADIUS_DP.toFloat(),
                strokeDp = 1f
            )
            setOnClickListener {
                playerController.currentTrack()?.let { playerController.toggleFavorite(it.id) }
            }
        }
        actionRow.addView(abLoopChip, LinearLayout.LayoutParams(0, dp(48f), 1f).apply { marginEnd = dp(8f) })
        actionRow.addView(sleepChip, LinearLayout.LayoutParams(0, dp(48f), 1f).apply { marginEnd = dp(8f) })
        actionRow.addView(bitPerfectChip, LinearLayout.LayoutParams(0, dp(48f), 1.35f).apply { marginEnd = dp(8f) })
        actionRow.addView(favBtn, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        nowPlayingContent.addView(actionRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Rounded tonal preview card for live lyrics with ripple + 2dp focus ring
        val lyricCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = dp(60f)
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
            background = StudioUiChrome.buttonBackground(
                this@MainActivity,
                fillColor = tokens.bgSurface,
                strokeColor = tokens.borderSubtle,
                focusRingColor = tokens.focusRing,
                radiusDp = 16f,
                strokeDp = 1f
            )
            isClickable = true
            isFocusable = true
            contentDescription = "Abrir letras sincronizadas"
            setOnClickListener { showTab(1) }
        }
        miniLyricCurrent = TextView(this).apply {
            setTextColor(tokens.inkPrimary)
            textSize = 14f
            typeface = mediumTypeface()
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        miniLyricNext = TextView(this).apply {
            setTextColor(tokens.inkMuted)
            textSize = 13f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(4f), 0, 0)
        }
        lyricCard.addView(miniLyricCurrent)
        lyricCard.addView(miniLyricNext)
        nowPlayingContent.addView(lyricCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        scroll.addView(nowPlayingContent)
        return scroll
    }

    private fun buildLyricsTab(): View {
        lyricsTabContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(tokens.bgCanvas)
            setPadding(0, 0, 0, dp(160f))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(12f), dp(20f), dp(8f))
        }
        lyricsHeaderTitle = TextView(this).apply {
            setTextColor(tokens.inkPrimary)
            textSize = 20f
            typeface = mediumTypeface()
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        lyricsHeaderSub = TextView(this).apply {
            setTextColor(tokens.inkMuted)
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(4f), 0, 0)
        }
        header.addView(lyricsHeaderTitle)
        header.addView(lyricsHeaderSub)
        lyricsTabContainer.addView(header)

        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(4f), dp(16f), dp(8f))
        }
        lyricsOffsetLabel = TextView(this).apply {
            text = "${lyricsController.getUserOffsetMs()} ms"
            setTextColor(tokens.accentHiRes)
            textSize = 12f
            typeface = Typeface.MONOSPACE
            fontFeatureSettings = "tnum"
            gravity = Gravity.CENTER
        }
        toolbar.addView(tonalPillButton("−50") {
            lyricsOffsetLabel.text = "${lyricsController.nudgeOffsetMs(-50L)} ms"
        }, LinearLayout.LayoutParams(dp(56f), dp(48f)))
        toolbar.addView(lyricsOffsetLabel, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        toolbar.addView(tonalPillButton("+50") {
            lyricsOffsetLabel.text = "${lyricsController.nudgeOffsetMs(50L)} ms"
        }, LinearLayout.LayoutParams(dp(56f), dp(48f)))
        toolbar.addView(spacer(8f))
        toolbar.addView(tonalPillButton("A−") {
            accessibilityConfig = accessibilityConfig.withDecreasedFont(2f)
            lyricsView.accessibility = accessibilityConfig
        }, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        toolbar.addView(spacer(8f))
        toolbar.addView(tonalPillButton("A+") {
            accessibilityConfig = accessibilityConfig.withIncreasedFont(2f)
            lyricsView.accessibility = accessibilityConfig
        }, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        lyricsTabContainer.addView(toolbar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        lyricsView = SyncedLyricsView(this).apply {
            this.tokens = this@MainActivity.tokens
            controller = lyricsController
            accessibility = accessibilityConfig
            onSeekRequested = { ms ->
                playerController.seekTo(ms)
                restartAudioFeederIfPlaying(ms)
            }
            onManualScrollStateChanged = { auto ->
                resyncButton.visibility = if (auto) View.GONE else View.VISIBLE
            }
        }
        lyricsTabContainer.addView(lyricsView, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        resyncButton = tonalPillButton(getString(R.string.btn_resync_lyrics), highlighted = true) {
            lyricsView.resyncToActiveLine()
        }.apply {
            visibility = View.GONE
        }
        lyricsTabContainer.addView(resyncButton, LinearLayout.LayoutParams(MATCH_PARENT, dp(48f)).apply {
            setMargins(dp(20f), dp(8f), dp(20f), dp(8f))
        })
        return lyricsTabContainer
    }

    private fun buildSpectrogramTab(): View {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(tokens.bgCanvas)
        }
        spectrogramContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(8f), dp(16f), dp(168f))
        }

        val heading = TextView(this).apply {
            text = getString(R.string.ytm_compare_title)
            setTextColor(tokens.inkPrimary)
            textSize = 20f
            typeface = mediumTypeface()
            setPadding(dp(4f), 0, dp(4f), dp(12f))
        }
        spectrogramContent.addView(heading)

        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(8f))
        }
        val modes = listOf(
            "Local" to SpectrogramViewMode.LOCAL_ONLY,
            "vs YT" to SpectrogramViewMode.SPLIT_LOCAL_VS_YTM,
            "ΔdB" to SpectrogramViewMode.DIFFERENTIAL_DELTA_DB
        )
        val builtModeBtns = ArrayList<Pair<SpectrogramViewMode, Button>>()
        modes.forEachIndexed { idx, (label, mode) ->
            val btn = tonalPillButton(label, highlighted = (specViewMode == mode)) {
                specViewMode = mode
                if (::spectrogramView.isInitialized) spectrogramView.mode = mode
                updateSpectrogramChipHighlights()
            }
            builtModeBtns.add(mode to btn)
            modeRow.addView(btn, LinearLayout.LayoutParams(0, dp(48f), 1f).apply {
                if (idx < modes.lastIndex) marginEnd = dp(8f)
            })
        }
        specModeButtons = builtModeBtns
        spectrogramContent.addView(modeRow)

        val signalRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(8f))
        }
        val signals = listOf(
            0 to "Hi-Res 96k",
            1 to "CD 44.1k",
            2 to "Rip 16k",
            3 to "Pista"
        )
        val builtSignalBtns = ArrayList<Pair<Int, Button>>()
        signals.forEachIndexed { idx, (presetId, label) ->
            val btn = tonalPillButton(label, highlighted = (specSignalPreset == presetId)) {
                specSignalPreset = presetId
                updateSpectrogramChipHighlights()
                runSpectrogramAnalysisAsync()
            }
            builtSignalBtns.add(presetId to btn)
            signalRow.addView(btn, LinearLayout.LayoutParams(0, dp(48f), if (presetId == 0) 1.15f else 1f).apply {
                if (idx < signals.lastIndex) marginEnd = dp(6f)
            })
        }
        specSignalButtons = builtSignalBtns
        spectrogramContent.addView(signalRow)

        val profileRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(12f))
        }
        val profiles = listOf(
            "AAC 128k" to YouTubeMusicStreamProfile.YTM_AAC_140_128K,
            "Opus 160k" to YouTubeMusicStreamProfile.YTM_OPUS_251_160K,
            "AAC 256k" to YouTubeMusicStreamProfile.YTM_AAC_141_256K
        )
        val builtProfileBtns = ArrayList<Pair<YouTubeMusicStreamProfile, Button>>()
        profiles.forEachIndexed { idx, (label, profile) ->
            val btn = tonalPillButton(label, highlighted = (ytmProfile == profile)) {
                ytmProfile = profile
                updateSpectrogramChipHighlights()
                runSpectrogramAnalysisAsync()
            }
            builtProfileBtns.add(profile to btn)
            profileRow.addView(btn, LinearLayout.LayoutParams(0, dp(48f), 1f).apply {
                if (idx < profiles.lastIndex) marginEnd = dp(8f)
            })
        }
        ytmProfileButtons = builtProfileBtns
        spectrogramContent.addView(profileRow)

        spectrogramView = SpectrogramCanvasView(this).apply {
            this.tokens = this@MainActivity.tokens
            mode = specViewMode
        }
        spectrogramContent.addView(spectrogramView, LinearLayout.LayoutParams(MATCH_PARENT, dp(256f)))

        val diagBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(tokens.bgSurface)
                cornerRadius = StudioUiChrome.dpF(this@MainActivity, 16f)
                setStroke(dp(1f), tokens.borderSubtle)
            }
            setPadding(dp(16f), dp(16f), dp(16f), dp(16f))
        }
        specVerdictTitle = TextView(this).apply {
            textSize = 15f
            typeface = mediumTypeface()
            setTextColor(tokens.statusAuthentic)
        }
        specMetricsText = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            fontFeatureSettings = "tnum"
            setTextColor(tokens.inkPrimary)
            setPadding(0, dp(8f), 0, dp(8f))
        }
        specExplainText = TextView(this).apply {
            textSize = 13f
            setTextColor(tokens.inkMuted)
            setLineSpacing(dp(4f).toFloat(), 1.0f)
        }
        diagBox.addView(specVerdictTitle)
        diagBox.addView(specMetricsText)
        diagBox.addView(specExplainText)
        spectrogramContent.addView(diagBox, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(12f)
        })

        scroll.addView(spectrogramContent)
        return scroll
    }

    private fun updateSpectrogramChipHighlights() {
        specModeButtons.forEach { (mode, btn) -> stylePillState(btn, mode == specViewMode) }
        specSignalButtons.forEach { (id, btn) -> stylePillState(btn, id == specSignalPreset) }
        ytmProfileButtons.forEach { (profile, btn) -> stylePillState(btn, profile == ytmProfile) }
    }

    private fun buildLibraryAndEqTab(): View {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(tokens.bgCanvas)
        }
        libraryContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(8f), dp(16f), dp(168f))
        }

        val libHeading = TextView(this).apply {
            text = "Biblioteca"
            setTextColor(tokens.inkPrimary)
            textSize = StudioTypographySpec.DISPLAY_SIZE_SP
            typeface = mediumTypeface()
            letterSpacing = StudioTypographySpec.DISPLAY_TRACKING_EM
            setPadding(dp(4f), 0, dp(4f), dp(12f))
        }
        libraryContent.addView(libHeading)

        val searchBox = EditText(this).apply {
            hint = "Buscar en biblioteca"
            setText(libraryQuery)
            setTextColor(tokens.inkPrimary)
            setHintTextColor(tokens.inkMuted)
            textSize = 14f
            isSingleLine = true
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
            background = StudioUiChrome.buttonBackground(
                this@MainActivity,
                tokens.bgSurface,
                tokens.borderSubtle,
                tokens.focusRing,
                radiusDp = StudioTypographySpec.CONTROL_RADIUS_DP.toFloat(),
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
        libraryContent.addView(searchBox, LinearLayout.LayoutParams(MATCH_PARENT, dp(48f)))

        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12f), 0, dp(8f))
        }
        val filterLabels = listOf(0 to "Todas", 1 to "Hi-Res", 2 to "Favoritas")
        val builtFilterBtns = ArrayList<Pair<Int, Button>>()
        filterLabels.forEach { (modeIdx, label) ->
            val btn = tonalPillButton(label, highlighted = (libraryFilterMode == modeIdx)) {
                libraryFilterMode = modeIdx
                updateLibraryFilterHighlights()
                refreshLibraryRows()
            }
            builtFilterBtns.add(modeIdx to btn)
            filterRow.addView(btn, LinearLayout.LayoutParams(0, dp(48f), 1f).apply { marginEnd = dp(8f) })
        }
        libraryFilterButtons = builtFilterBtns

        val scanBtn = StudioIconButton(this, StudioIcon.SCAN_FOLDER, "Escanear audio local").apply {
            this.tokens = this@MainActivity.tokens
            iconTint = this@MainActivity.tokens.onPrimaryContainer
            iconSizeDp = 20f
            background = StudioUiChrome.buttonBackground(
                this@MainActivity,
                this@MainActivity.tokens.primaryContainer,
                Color.TRANSPARENT,
                this@MainActivity.tokens.focusRing,
                radiusDp = StudioTypographySpec.CONTROL_RADIUS_DP.toFloat(),
                strokeDp = 0f
            )
            setOnClickListener { requestAndScanLocalAudio() }
        }
        filterRow.addView(scanBtn, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        libraryContent.addView(filterRow)

        libraryStatusText = TextView(this).apply {
            text = scanStatusMessage
            setTextColor(tokens.inkMuted)
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setPadding(dp(4f), dp(4f), dp(4f), dp(8f))
        }
        libraryContent.addView(libraryStatusText)

        libraryListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        libraryContent.addView(libraryListContainer)

        val eqHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), dp(20f), dp(4f), dp(8f))
        }
        val eqTitle = TextView(this).apply {
            text = "Ecualizador · 10 bandas"
            setTextColor(tokens.inkPrimary)
            textSize = 16f
            typeface = mediumTypeface()
        }
        eqPresetLabel = TextView(this).apply {
            text = playerController.getSnapshot().activeEqPreset.name
            setTextColor(tokens.accentHiRes)
            textSize = 12f
            typeface = Typeface.MONOSPACE
        }
        eqHeaderRow.addView(eqTitle, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        eqHeaderRow.addView(eqPresetLabel)
        libraryContent.addView(eqHeaderRow)

        eqRackView = EqualizerRackView(this).apply {
            this.tokens = this@MainActivity.tokens
            bandGainsDb = playerController.getSnapshot().activeEqPreset.clampedGainsDb
            bitPerfectBypass = playerController.getSnapshot().bitPerfectEnabled
            onBandChanged = { idx, gain ->
                playerController.setEqBandGainDb(idx, gain)
            }
        }
        libraryContent.addView(eqRackView, LinearLayout.LayoutParams(MATCH_PARENT, dp(192f)))

        // Expose all 5 presets (including Nocturno) in a horizontal scrollable row
        val presetScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, dp(12f), 0, dp(16f))
        }
        val presetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val currentPresetName = playerController.getSnapshot().activeEqPreset.name
        val builtPresetBtns = ArrayList<Pair<EqualizerPreset, Button>>()
        EqualizerPreset.DEFAULTS.forEachIndexed { idx, preset ->
            val shortName = if (preset.name == "Voces Claras") "Voces" else preset.name
            val btn = tonalPillButton(shortName, highlighted = (preset.name == currentPresetName)) {
                playerController.applyEqualizerPreset(preset)
            }
            builtPresetBtns.add(preset to btn)
            presetRow.addView(btn, LinearLayout.LayoutParams(WRAP_CONTENT, dp(48f)).apply {
                if (idx < EqualizerPreset.DEFAULTS.lastIndex) marginEnd = dp(8f)
            })
        }
        eqPresetButtons = builtPresetBtns
        presetScroll.addView(presetRow)
        libraryContent.addView(presetScroll)

        // Grouped settings card
        val settingsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(tokens.bgSurface)
                cornerRadius = StudioUiChrome.dpF(this@MainActivity, 16f)
                setStroke(dp(1f), tokens.borderSubtle)
            }
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
        }
        val settingsTitle = TextView(this).apply {
            text = "Motor Oboe y accesibilidad"
            setTextColor(tokens.inkPrimary)
            textSize = 15f
            typeface = mediumTypeface()
            setPadding(0, dp(4f), 0, dp(4f))
        }
        settingsCard.addView(settingsTitle)
        settingsCard.addView(settingsSwitch("Modo Bit-Perfect (omite EQ y limitador)", playerController.getSnapshot().bitPerfectEnabled) { checked ->
            playerController.setBitPerfectBypass(checked)
        })
        settingsCard.addView(settingsSwitch("Oboe Exclusive (USB DAC y baja latencia)", playerController.getSnapshot().preferExclusiveEnabled) { checked ->
            playerController.setPreferExclusive(checked)
        })
        settingsCard.addView(settingsSwitch("Alto contraste AAA (WCAG ≥ 7:1)", accessibilityConfig.highContrastMode) { checked ->
            accessibilityConfig = accessibilityConfig.copy(highContrastMode = checked)
            tokens = SonoraDesignTokens.resolve(preferDarkTheme, accessibilityConfig.highContrastMode)
            rebuildUi()
        })
        settingsCard.addView(settingsSwitch("Movimiento reducido", accessibilityConfig.reducedMotion) { checked ->
            accessibilityConfig = accessibilityConfig.copy(reducedMotion = checked)
            heroArtworkView.reducedMotion = checked
            waveformView.reducedMotion = checked
            lyricsView.accessibility = accessibilityConfig
        })
        val mitFooter = TextView(this).apply {
            text = "MIT License · Local: ${if (ytMusicConfig.localOnlyMode) "Activo" else "Desactivado"} · Backend: ${OboeJniBridge.activeBackendLabel()}"
            setTextColor(tokens.inkMuted)
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(8f), 0, dp(4f))
        }
        settingsCard.addView(mitFooter)
        libraryContent.addView(settingsCard)

        scroll.addView(libraryContent)
        return scroll
    }

    private fun updateLibraryFilterHighlights() {
        libraryFilterButtons.forEach { (modeIdx, btn) ->
            stylePillState(btn, modeIdx == libraryFilterMode)
        }
    }

    /** Floating mini-player capsule shown on Letras / Espectro / Biblioteca tabs. */
    private fun buildFloatingMiniPlayer(): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = StudioUiChrome.buttonBackground(
                this@MainActivity,
                fillColor = tokens.bgElevated,
                strokeColor = tokens.borderSubtle,
                focusRingColor = tokens.focusRing,
                radiusDp = 16f,
                strokeDp = 1f
            )
            elevation = StudioUiChrome.dpF(this@MainActivity, 4f)
            isClickable = true
            isFocusable = true
            contentDescription = "Volver a la pista actual"
            setOnClickListener { showTab(0) }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
        }
        miniArtView = MornyeArtworkView(this, cornerRadiusDp = 10f, showAmbientHalo = false, compactThumbnail = true).apply {
            this.tokens = this@MainActivity.tokens
        }
        val meta = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), 0, dp(8f), 0)
        }
        miniTitleText = TextView(this).apply {
            setTextColor(tokens.inkPrimary)
            textSize = 13f
            typeface = mediumTypeface()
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
                Color.TRANSPARENT,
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
            background = StudioUiChrome.buttonBackground(
                this@MainActivity,
                Color.TRANSPARENT,
                Color.TRANSPARENT,
                this@MainActivity.tokens.focusRing,
                radiusDp = 12f,
                strokeDp = 0f
            )
            setOnClickListener { playerController.next() }
        }
        row.addView(miniArtView, LinearLayout.LayoutParams(dp(40f), dp(40f)))
        row.addView(meta, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        row.addView(miniPlayBtn, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        row.addView(miniNextBtn, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        card.addView(row)

        miniProgressTrack = FrameLayout(this).apply {
            setBackgroundColor(tokens.borderSubtle)
        }
        miniProgressFill = View(this).apply {
            setBackgroundColor(tokens.accentPrimary)
        }
        miniProgressTrack.addView(miniProgressFill, FrameLayout.LayoutParams(0, dp(2f)))
        card.addView(miniProgressTrack, LinearLayout.LayoutParams(MATCH_PARENT, dp(2f)).apply {
            setMargins(dp(12f), 0, dp(12f), dp(4f))
        })
        return card
    }

    /** Floating pill navigation bar with ripple, 2dp focus ring, and non-wrapping labels on 360dp. */
    private fun buildFloatingNavBar(): View {
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
            background = GradientDrawable().apply {
                setColor(tokens.bgElevated)
                cornerRadius = StudioUiChrome.dpF(this@MainActivity, StudioTypographySpec.NAV_RADIUS_DP.toFloat())
                setStroke(dp(1f), tokens.borderSubtle)
            }
            elevation = StudioUiChrome.dpF(this@MainActivity, 6f)
        }

        val items = listOf(
            Triple(getString(R.string.tab_player), StudioIcon.TAB_DECK, 0),
            Triple(getString(R.string.tab_lyrics), StudioIcon.TAB_LYRICS, 1),
            Triple(getString(R.string.tab_spectrogram), StudioIcon.TAB_SPECTROGRAM, 2),
            Triple(getString(R.string.tab_library), StudioIcon.TAB_LIBRARY, 3)
        )

        val cols = ArrayList<LinearLayout>()
        val pills = ArrayList<LinearLayout>()
        val icons = ArrayList<StudioIconButton>()
        val labels = ArrayList<TextView>()

        items.forEach { (label, icon, idx) ->
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                minimumHeight = dp(48f)
                background = StudioUiChrome.buttonBackground(
                    this@MainActivity,
                    fillColor = Color.TRANSPARENT,
                    strokeColor = Color.TRANSPARENT,
                    focusRingColor = tokens.focusRing,
                    radiusDp = 20f,
                    strokeDp = 0f
                )
                isClickable = true
                isFocusable = true
                contentDescription = label
                setOnClickListener { showTab(idx) }
            }
            val pill = LinearLayout(this).apply {
                gravity = Gravity.CENTER
            }
            val iconBtn = StudioIconButton(this, icon, "").apply {
                this.tokens = this@MainActivity.tokens
                iconSizeDp = 18f
                showFocusRingWhenFocused = false
                isClickable = false
                isFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            pill.addView(iconBtn, LinearLayout.LayoutParams(dp(48f), dp(28f)))
            val txt = TextView(this).apply {
                text = label
                textSize = 11f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                setPadding(dp(2f), dp(2f), dp(2f), 0)
            }
            col.addView(pill, LinearLayout.LayoutParams(dp(56f), dp(32f)))
            col.addView(txt, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            nav.addView(col, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
            cols.add(col)
            pills.add(pill)
            icons.add(iconBtn)
            labels.add(txt)
        }
        navCols = cols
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
        if (::bottomScrimView.isInitialized) {
            val scrimLp = bottomScrimView.layoutParams
            val targetH = dp(if (index == 0) 112f else 184f) + lastBottomChromeInsetPx
            if (scrimLp != null && scrimLp.height != targetH) {
                scrimLp.height = targetH
                bottomScrimView.layoutParams = scrimLp
            }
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
                navLabels[idx].typeface = if (active) mediumTypeface() else Typeface.DEFAULT
            }
        }
        if (::navCols.isInitialized) {
            navCols.forEachIndexed { idx, col ->
                col.isSelected = (idx == index)
            }
        }
        if (index == 2 && specSignalPreset == 3) {
            runSpectrogramAnalysisAsync()
        }
    }

    private fun bindSnapshot(snap: PlayerSnapshot) {
        val track = snap.currentTrack
        val isPlaying = (snap.state == PlaybackState.PLAYING)
        if (track != null && track.id != loadedLyricsTrackId) {
            loadedLyricsTrackId = track.id
            lyricsController.loadLyrics(LrcParser.parse(track.embeddedLyrics.orEmpty()))
            lyricsOffsetLabel.text = "${lyricsController.getUserOffsetMs()} ms"
            if (currentTab == 2 && specSignalPreset == 3) {
                runSpectrogramAnalysisAsync()
            }
        }

        val badgeShort = track?.let { "${it.codec.name} · ${it.bitDepth}/${it.sampleRateHz / 1000}" } ?: "Sin pista"
        heroArtworkView.isPlaying = isPlaying
        heroArtworkView.bindTrack(track?.id ?: "empty", track?.title ?: "SonoraOboe", track?.filePath, badgeShort)

        deckTitleText.text = track?.title ?: "Sin pista seleccionada"
        deckArtistText.text = track?.let { "${it.artist} · ${it.album}" } ?: ""
        val mode = if (snap.telemetry.isExclusive) "Excl" else "Shared"
        val khz = if (snap.telemetry.sampleRateHz > 0) snap.telemetry.sampleRateHz / 1000.0 else (track?.sampleRateHz ?: 0) / 1000.0
        val bits = track?.bitDepth ?: 24
        val bp = if (snap.bitPerfectEnabled) " · Bit-Perfect" else ""
        deckQualityBadge.text = "${track?.codec?.name ?: "FLAC"} · ${bits}b/${khz}kHz · $mode$bp ›"

        waveformView.isPlaying = isPlaying
        waveformView.durationMs = snap.durationMs.coerceAtLeast(1L)
        waveformView.positionMs = snap.positionMs
        waveformView.loopAMs = snap.loopAMs
        waveformView.loopBMs = snap.loopBMs

        elapsedText.text = StudioUiChrome.formatDuration(snap.positionMs)
        remainingText.text = StudioUiChrome.formatDuration(snap.durationMs)

        // Material 3 Expressive morphing Play/Pause: pill paused -> squircle playing
        playHeroBtn.icon = if (isPlaying) StudioIcon.PAUSE else StudioIcon.PLAY
        playHeroBtn.background = StudioUiChrome.buttonBackground(
            this,
            tokens.accentPrimary,
            Color.TRANSPARENT,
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
            snap.loopAMs != null -> "A–?"
            else -> "A-B"
        }
        val sleepActive = (snap.sleepTimerRemainingMs ?: 0L) > 0L
        stylePillState(sleepChip, sleepActive)
        sleepChip.text = if (sleepActive) "15m" else "Timer"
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
        lyricsHeaderSub.text = track?.let { "${it.artist} · ${if (lyricsController.getLyrics().isSynced) "LRC/ELRC sync" else "Texto"}" } ?: ""
        lyricsView.updatePlaybackPosition(snap.positionMs)
        val lines = lyricsController.getLyrics().lines
        val activeIdx = lyricsController.findActiveLineIndex(snap.positionMs).coerceAtLeast(0)
        miniLyricCurrent.text = lines.getOrNull(activeIdx)?.text ?: "Pulsa para ver letras sincronizadas"
        miniLyricNext.text = lines.getOrNull(activeIdx + 1)?.text ?: ""

        if (::eqRackView.isInitialized) {
            eqRackView.bandGainsDb = snap.activeEqPreset.clampedGainsDb
            eqRackView.bitPerfectBypass = snap.bitPerfectEnabled
            eqPresetLabel.text = if (snap.bitPerfectEnabled) "Bypass" else snap.activeEqPreset.name
            eqPresetButtons.forEach { (preset, btn) ->
                stylePillState(btn, !snap.bitPerfectEnabled && preset.name == snap.activeEqPreset.name)
            }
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
                text = "Ninguna pista coincide con el filtro actual"
                setTextColor(tokens.inkMuted)
                textSize = 13f
                setPadding(dp(8f), dp(16f), dp(8f), dp(16f))
            })
            return
        }

        filtered.forEach { track ->
            val isCurrent = (track.id == currentId)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(60f)
                setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
                background = StudioUiChrome.buttonBackground(
                    this@MainActivity,
                    fillColor = if (isCurrent) tokens.secondaryContainer else Color.TRANSPARENT,
                    strokeColor = Color.TRANSPARENT,
                    focusRingColor = tokens.focusRing,
                    radiusDp = 12f,
                    strokeDp = 0f
                )
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    val idx = filtered.indexOf(track).coerceAtLeast(0)
                    playerController.setQueue(filtered, startIndex = idx, autoPlay = true)
                    showTab(0)
                }
            }
            val thumb = MornyeArtworkView(this, cornerRadiusDp = 8f, showAmbientHalo = false, compactThumbnail = true).apply {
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
                typeface = mediumTypeface()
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
                textSize = 11f
                typeface = Typeface.MONOSPACE
                fontFeatureSettings = "tnum"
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

    private fun handlePlaybackFeederSync(snap: PlayerSnapshot) {
        val track = snap.currentTrack
        val isPlaying = (snap.state == PlaybackState.PLAYING)
        val trackChanged = (track?.id != lastFedTrackId)
        val stateChanged = (snap.state != lastPlaybackState)
        lastPlaybackState = snap.state

        if (!isPlaying || track == null) {
            if (stateChanged || trackChanged) {
                stopAudioFeeder()
                lastFedTrackId = track?.id
            }
            return
        }
        if (trackChanged || stateChanged) {
            startRealAudioFeederIfLocal(track, snap.positionMs)
        }
    }

    private fun restartAudioFeederIfPlaying(startOffsetMs: Long) {
        val snap = playerController.getSnapshot()
        val track = snap.currentTrack ?: return
        if (snap.state == PlaybackState.PLAYING) {
            startRealAudioFeederIfLocal(track, startOffsetMs)
        }
    }

    private fun stopAudioFeeder() {
        currentFeederCancel.set(true)
        feederGeneration.incrementAndGet()
    }

    private fun startRealAudioFeederIfLocal(track: AudioTrack, startOffsetMs: Long) {
        stopAudioFeeder()
        lastFedTrackId = track.id
        if (!isLocalPlayableSource(track.filePath)) return

        val gen = feederGeneration.incrementAndGet()
        val cancelFlag = AtomicBoolean(false)
        currentFeederCancel = cancelFlag
        val appCtx = applicationContext
        val startUs = startOffsetMs.coerceAtLeast(0L) * 1000L

        playbackExecutor.execute {
            AndroidMediaDecoder.streamDecodeChunks(
                filePath = track.filePath,
                context = appCtx,
                startOffsetUs = startUs,
                isCancelled = { cancelFlag.get() || feederGeneration.get() != gen }
            ) { _, _, interleavedFloat, numFrames ->
                if (cancelFlag.get() || feederGeneration.get() != gen) return@streamDecodeChunks false
                val written = audioBridge.pushPcmFloat(interleavedFloat, numFrames)
                if (written <= 0 && !cancelFlag.get()) {
                    try { Thread.sleep(10L) } catch (_: InterruptedException) { return@streamDecodeChunks false }
                }
                true
            }
        }
    }

    private fun isLocalPlayableSource(filePath: String): Boolean {
        if (filePath.isBlank()) return false
        return filePath.startsWith("content://") || File(filePath).exists()
    }

    private fun runSpectrogramAnalysisAsync() {
        if (!::spectrogramView.isInitialized) return
        val gen = analysisGeneration.incrementAndGet()
        val preset = specSignalPreset
        val profile = ytmProfile
        val activeTrack = playerController.currentTrack()
        val appCtx = applicationContext

        specVerdictTitle.text = "Analizando espectro..."
        specVerdictTitle.setTextColor(tokens.inkMuted)
        specMetricsText.text = ""
        specExplainText.text = ""

        ioExecutor.execute {
            var sourceNote = ""
            var nominalBitDepth = if (preset == 1) 16 else 24
            var sr = if (preset == 1) 44_100 else 96_000
            var samples: FloatArray? = null

            if (preset == 3 && activeTrack != null && isLocalPlayableSource(activeTrack.filePath)) {
                val decoded = AndroidMediaDecoder.decodeToFloat(
                    filePath = activeTrack.filePath,
                    maxFrames = 32_768,
                    startOffsetUs = 0L,
                    context = appCtx
                )
                if (decoded != null && decoded.monoFloat.size >= 2_048) {
                    samples = decoded.monoFloat
                    sr = decoded.sampleRateHz
                    nominalBitDepth = activeTrack.bitDepth
                    sourceNote = "Archivo real: ${activeTrack.title} · "
                } else {
                    sourceNote = "No se pudo decodificar la pista · usando señal demo · "
                }
            } else if (preset == 3) {
                sourceNote = "Pista demo sin archivo en disco · usando referencia 96 kHz · "
            }

            if (samples == null) {
                val cutoffHz = when (preset) {
                    1 -> 21_500.0
                    2 -> 16_000.0
                    else -> 40_000.0
                }
                samples = generateBandLimitedDemo(16_384, sr, cutoffHz)
            }

            val spec = FftEngine.computeSpectrogram(samples, sr, 2048, 512)
            val report = SpectrogramAuthenticityAnalyzer.analyze(spec, nominalBitDepth = nominalBitDepth)
            val cmp = YouTubeMusicSpectrogramComparator.compareAgainstOfflineProfile(spec, profile)

            mainHandler.post {
                if (isDestroyed || analysisGeneration.get() != gen) return@post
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
                    "Score ${report.authenticityScore}/100 · Corte ${report.effectiveCutoffHz.roundToInt()} Hz · " +
                        "Pend. ${report.shelfSharpnessDbPerKhz.roundToInt()} dB/kHz · r=${"%.2f".format(cmp.masterMatchCorrelation)}"
                specExplainText.text = "$sourceNote${report.explanation}\n${cmp.explanation}"
            }
        }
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

    private fun audioReadPermission(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    private fun requestAndScanLocalAudio() {
        val permission = audioReadPermission()
        when {
            checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED -> scanDeviceAudioAsync()
            shouldShowRequestPermissionRationale(permission) -> {
                AlertDialog.Builder(this)
                    .setTitle("Acceso local a tu música")
                    .setMessage("SonoraOboe lee tus archivos de audio únicamente en tu dispositivo, sin subir datos ni telemetría.")
                    .setPositiveButton("Continuar") { _, _ ->
                        requestPermissions(arrayOf(permission), REQ_AUDIO_PERMISSION)
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
            else -> requestPermissions(arrayOf(permission), REQ_AUDIO_PERMISSION)
        }
    }

    private fun scanDeviceAudioAsync() {
        val permission = audioReadPermission()
        if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            scanStatusMessage = "Permiso de audio no disponible"
            if (::libraryStatusText.isInitialized) libraryStatusText.text = scanStatusMessage
            return
        }
        if (::libraryStatusText.isInitialized) {
            libraryStatusText.text = "Escaneando biblioteca local..."
        }
        val appResolver = applicationContext.contentResolver

        ioExecutor.execute {
            val found = ArrayList<AudioTrack>()
            val projectionList = mutableListOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.DATA,
                MediaStore.Audio.Media.DURATION
            )
            val includeBitrate = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
            if (includeBitrate) {
                projectionList.add(MediaStore.Audio.Media.BITRATE)
            }
            var errorMsg: String? = null
            try {
                appResolver.query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    projectionList.toTypedArray(),
                    "${MediaStore.Audio.Media.IS_MUSIC} != 0",
                    null,
                    "${MediaStore.Audio.Media.TITLE} ASC"
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                    val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                    val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                    val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                    val dataCol = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
                    val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                    val brCol = if (includeBitrate) cursor.getColumnIndex(MediaStore.Audio.Media.BITRATE) else -1
                    while (cursor.moveToNext() && found.size < 200) {
                        val rowId = cursor.getLong(idCol)
                        val rawPath = if (dataCol >= 0) cursor.getString(dataCol) else null
                        val usablePath = if (!rawPath.isNullOrBlank() && File(rawPath).canRead()) {
                            rawPath
                        } else {
                            ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, rowId).toString()
                        }
                        val ext = (rawPath ?: "").substringAfterLast('.', "").lowercase()
                        val codec = when (ext) {
                            "flac" -> AudioFormatCodec.FLAC
                            "wav" -> AudioFormatCodec.WAV
                            "m4a" -> AudioFormatCodec.ALAC
                            "mp3" -> AudioFormatCodec.MP3
                            "opus" -> AudioFormatCodec.OPUS
                            "ogg" -> AudioFormatCodec.OGG
                            else -> AudioFormatCodec.UNKNOWN
                        }
                        val bitrateKbps = if (brCol >= 0 && !cursor.isNull(brCol)) {
                            (cursor.getInt(brCol) / 1000).coerceAtLeast(64)
                        } else {
                            if (codec.isLossless) 2_400 else 256
                        }
                        found.add(
                            AudioTrack(
                                id = "ms-$rowId",
                                title = cursor.getString(titleCol) ?: usablePath.substringAfterLast('/'),
                                artist = cursor.getString(artistCol) ?: "Desconocido",
                                album = cursor.getString(albumCol) ?: "Local",
                                folderPath = rawPath?.substringBeforeLast('/', "/Music") ?: "/Music",
                                filePath = usablePath,
                                codec = codec,
                                sampleRateHz = if (codec.isLossless) 96_000 else 44_100,
                                bitDepth = if (codec.isLossless) 24 else 16,
                                channels = 2,
                                bitrateKbps = bitrateKbps,
                                durationMs = cursor.getLong(durCol).coerceAtLeast(1_000L)
                            )
                        )
                    }
                }
            } catch (e: SecurityException) {
                errorMsg = "Permiso revocado durante el escaneo"
            } catch (e: Exception) {
                errorMsg = "No se pudo escanear audio local: ${e.message}"
            }

            mainHandler.post {
                if (isDestroyed) return@post
                when {
                    errorMsg != null -> scanStatusMessage = errorMsg
                    found.isNotEmpty() -> {
                        libraryManager.indexTracks(buildCuratedDemoCatalog() + found)
                        scanStatusMessage = "${found.size} pista(s) locales + 4 demos"
                    }
                    else -> scanStatusMessage = "Sin archivos locales · mostrando 4 demos"
                }
                if (::libraryStatusText.isInitialized) libraryStatusText.text = scanStatusMessage
                refreshLibraryRows()
            }
        }
    }

    private fun tonalPillButton(label: String, highlighted: Boolean = false, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 12f
            typeface = mediumTypeface()
            isAllCaps = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            minimumHeight = dp(StudioTypographySpec.MIN_TOUCH_TARGET_DP.toFloat())
            minimumWidth = dp(StudioTypographySpec.MIN_TOUCH_TARGET_DP.toFloat())
            setPadding(dp(12f), 0, dp(12f), 0)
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
            radiusDp = StudioTypographySpec.CONTROL_RADIUS_DP.toFloat(),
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

    private fun mediumTypeface(): Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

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
