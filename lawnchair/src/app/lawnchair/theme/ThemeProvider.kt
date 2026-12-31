package app.lawnchair.theme

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.PatternMatcher
import android.view.Display
import androidx.core.graphics.ColorUtils
import app.lawnchair.preferences.PreferenceChangeListener
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.theme.color.AndroidColor
import app.lawnchair.theme.color.ColorOption
import app.lawnchair.theme.color.ColorStyle
import app.lawnchair.theme.color.MonetColorSchemeCompat
import app.lawnchair.theme.color.OrigamiColorScheme
import app.lawnchair.theme.color.SystemColorScheme
import app.lawnchair.ui.theme.getSystemAccent
import app.lawnchair.wallpaper.WallpaperManagerCompat
import com.android.launcher3.Utilities
import com.android.launcher3.dagger.ApplicationContext
import com.android.launcher3.dagger.LauncherAppComponent
import com.android.launcher3.dagger.LauncherAppSingleton
import com.android.launcher3.util.DaggerSingletonObject
import com.android.launcher3.util.DaggerSingletonTracker
import com.android.launcher3.util.SafeCloseable
import com.android.systemui.monet.Style
import com.patrykmichalik.opto.core.onEach
import dev.kdrag0n.colorkt.Color
import dev.kdrag0n.colorkt.conversion.ConversionGraph.convert
import dev.kdrag0n.colorkt.rgb.Srgb
import dev.kdrag0n.monet.theme.ColorScheme
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel

@LauncherAppSingleton
class ThemeProvider @Inject constructor(
    @ApplicationContext private val context: Context,
    tracker: DaggerSingletonTracker,
) : SafeCloseable {
    private val preferenceManager2 = PreferenceManager2.getInstance(context)
    private val wallpaperManager = WallpaperManagerCompat.INSTANCE.get(context)
    private val coroutineScope = CoroutineScope(Dispatchers.Default)

    @Volatile
    private var accentColor: ColorOption = preferenceManager2.accentColor.firstCached()

    @Volatile
    private var colorStyle: ColorStyle = preferenceManager2.colorStyle.firstCached()

    private val colorSchemeMap = ConcurrentHashMap<Pair<Int, Style>, ColorScheme>()
    private val listeners = CopyOnWriteArrayList<ColorSchemeChangeListener>()
    private var overlayChangedReceiver: BroadcastReceiver? = null
    private val wallpaperColorsChangedListener =
        object : WallpaperManagerCompat.OnColorsChangedListener {
            override fun onColorsChanged() {
                when (accentColor) {
                    is ColorOption.WallpaperPrimary -> notifyColorSchemeChanged()
                    // Origami: the system palette follows the wallpaper; read it again.
                    is ColorOption.SystemAccent -> refreshSystemColors(null)
                    else -> Unit
                }
            }
        }

    @Volatile
    private var isClosed = false

    /*
     * Origami: accent "System" is the system's own tonal palettes (SystemColorScheme), read through
     * the Context the UI is drawn in, never one copy made from the application context at start.
     * [systemScheme] is the palette of the screen the launcher / settings last drew on; it is read
     * again on every onResume and Configuration change (fold/unfold, display move, night mode,
     * palette) by [refreshSystemColors], on OVERLAY_CHANGED and on wallpaper colour changes.
     * [colorSchemeFor] reads that Context's palette (cached by its Configuration).
     * The colour style never applies to System; it is for Wallpaper and Custom only.
     */
    @Volatile
    private var systemScheme: ColorScheme? = null

    @Volatile
    private var lastDisplayContext: WeakReference<Context>? = null

    private val systemSchemeByConfig = ConcurrentHashMap<Configuration, ColorScheme>()

    /**
     * Origami: a Context of the default display, for reading the system palette when nothing has
     * drawn yet (the colours provider runs without an Activity); never the application context's
     * own resources when a display context can be had.
     */
    private val defaultDisplayContext: Context? by lazy {
        try {
            val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
            display?.let { context.createDisplayContext(it) }
        } catch (_: Exception) {
            null
        }
    }

    private fun paletteContext(): Context = lastDisplayContext?.get() ?: defaultDisplayContext ?: context

    /** Origami: the "Use launcher's colours" payload and its change broadcast (origami-core LauncherColors). */
    val launcherColors = LauncherColorsPublisher(context, { accentColor }, { colorScheme })

    private val themeModeListener = PreferenceChangeListener { launcherColors.schedule() }

    init {
        if (Utilities.ATLEAST_S) {
            registerOverlayChangedListener()
        }
        wallpaperManager.addOnChangeListener(wallpaperColorsChangedListener)
        preferenceManager2.accentColor.onEach(launchIn = coroutineScope) {
            accentColor = it
            notifyColorSchemeChanged()
        }
        preferenceManager2.colorStyle.onEach(launchIn = coroutineScope) {
            colorStyle = it
            notifyColorSchemeChanged()
        }
        tracker.addCloseable(this)
        // Theme mode (light / dark / system); registered after start-up to keep the singletons apart.
        Handler(Looper.getMainLooper()).post {
            if (!isClosed) {
                try {
                    PreferenceManager.getInstance(context).launcherTheme.addListener(themeModeListener)
                } catch (_: Exception) {
                }
            }
        }
        launcherColors.schedule()
    }

    private fun registerOverlayChangedListener() {
        val packageFilter = IntentFilter("android.intent.action.OVERLAY_CHANGED")
        packageFilter.addDataScheme("package")
        packageFilter.addDataSchemeSpecificPart("android", PatternMatcher.PATTERN_LITERAL)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                refreshSystemColors(null)
            }
        }
        context.registerReceiver(receiver, packageFilter, null, Handler(Looper.getMainLooper()))
        overlayChangedReceiver = receiver
    }

    /**
     * Origami: read the system palette again through [displayContext] (an Activity or window
     * context; null for the last one seen, else the application context). Drops every cached
     * system palette, and tells the listeners when accent is System and the colours changed.
     * Call from onResume and onConfigurationChanged of whatever draws with these colours.
     */
    fun refreshSystemColors(displayContext: Context?) {
        if (!Utilities.ATLEAST_S) return
        if (displayContext != null) lastDisplayContext = WeakReference(displayContext)
        val source = displayContext ?: paletteContext()
        systemSchemeByConfig.clear()
        val fresh = SystemColorScheme.readOrNull(source) ?: return
        val old = systemScheme
        if (fresh == old) return
        systemScheme = fresh
        if (old != null) {
            android.util.Log.i("FoldTheme", "system palette changed from ${source.javaClass.simpleName}: $fresh")
        }
        if (accentColor is ColorOption.SystemAccent) {
            notifyColorSchemeChanged()
        }
    }

    /** The scheme now: for System, the palette of the screen last drawn on. */
    val colorScheme: ColorScheme get() = schemeFor(null)

    /** The scheme for UI drawn in [context]: for System, [context]'s own palette. */
    fun colorSchemeFor(context: Context): ColorScheme = schemeFor(context)

    private fun schemeFor(drawContext: Context?): ColorScheme = when (val accentColor = this.accentColor) {
        is ColorOption.SystemAccent -> systemColorScheme(drawContext)

        is ColorOption.WallpaperPrimary -> {
            val wallpaperPrimary = wallpaperManager.wallpaperColors?.primaryColor
            getColorScheme(wallpaperPrimary ?: ColorOption.LawnchairBlue.color, colorStyle.style)
        }

        is ColorOption.CustomColor -> getColorScheme(accentColor.color, colorStyle.style)

        is ColorOption.Origami -> origamiColorScheme

        else -> getColorScheme(ColorOption.LawnchairBlue.color, colorStyle.style)
    }

    private val origamiColorScheme by lazy { OrigamiColorScheme() }

    private fun systemColorScheme(drawContext: Context?): ColorScheme {
        if (!Utilities.ATLEAST_S) {
            // No system palettes before S: the system accent as a Tonal spot seed (style ignored).
            return getColorScheme(context.getSystemAccent(darkTheme = false), Style.TONAL_SPOT)
        }
        if (drawContext != null) {
            val config = drawContext.resources.configuration
            systemSchemeByConfig[config]?.let { return it }
            val scheme = SystemColorScheme.readOrNull(drawContext)
            if (scheme != null) {
                if (systemSchemeByConfig.size > 8) systemSchemeByConfig.clear()
                systemSchemeByConfig[Configuration(config)] = scheme
                return scheme
            }
        }
        systemScheme?.let { return it }
        val source = paletteContext()
        val scheme = SystemColorScheme.readOrNull(source)
            ?: return getColorScheme(context.getSystemAccent(darkTheme = false), Style.TONAL_SPOT)
        systemScheme = scheme
        return scheme
    }

    private fun getColorScheme(
        colorInt: Int,
        colorStyle: Style,
    ): ColorScheme {
        val key = Pair(colorInt, colorStyle)
        return colorSchemeMap.computeIfAbsent(key) {
            MonetColorSchemeCompat(colorInt, colorStyle)
        }
    }

    fun addListener(listener: ColorSchemeChangeListener) {
        listeners.add(listener)
    }

    fun removeListener(listener: ColorSchemeChangeListener) {
        listeners.remove(listener)
    }

    private fun notifyColorSchemeChanged() {
        if (isClosed) return
        listeners.forEach(ColorSchemeChangeListener::onColorSchemeChanged)
        launcherColors.schedule()
    }

    override fun close() {
        isClosed = true
        coroutineScope.cancel()
        wallpaperManager.removeOnChangeListener(wallpaperColorsChangedListener)
        overlayChangedReceiver?.let {
            context.unregisterReceiver(it)
            overlayChangedReceiver = null
        }
        listeners.clear()
        try {
            PreferenceManager.getInstance(context).launcherTheme.removeListener(themeModeListener)
        } catch (_: Exception) {
        }
    }

    companion object {
        @JvmField
        val INSTANCE = DaggerSingletonObject(LauncherAppComponent::getThemeProvider)
    }

    interface ColorSchemeChangeListener {
        fun onColorSchemeChanged()
    }
}

fun Color.toAndroidColor(): Int {
    return when (this) {
        is AndroidColor -> color
        is Srgb -> ColorUtils.setAlphaComponent(toRgb8(), 255)
        else -> convert<Srgb>().toAndroidColor()
    }
}
