package app.lawnchair.hotseat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import app.lawnchair.theme.color.tokens.ColorTokens
import com.android.launcher3.CellLayout
import com.android.launcher3.Launcher
import com.android.launcher3.model.data.AppInfo
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.util.Themes

/**
 * Origami: Dock style **Split dock** (C): the recent apps after the divider, on the home dock's
 * row (docs/HOME_DOCK.md). Not dock items: nothing here is stored in the dock's database, they
 * change with what was used last ([HomeDockRecents]). Each has a small accent dot under it, like
 * Origami Dock's recents. Tap opens the app.
 *
 * The hotseat lays this view out from [HomeDockSplit.Geometry]: from the divider to the grid's
 * right edge, as tall as a dock cell; [bind] sets the slot count, icon size and where the icons
 * start inside it.
 */
class HomeDockRecentsView(context: Context) : ViewGroup(context) {

    private val density = resources.displayMetrics.density
    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        val grey = Themes.getAttrColor(context, android.R.attr.textColorSecondary)
        color = Color.argb(72, Color.red(grey), Color.green(grey), Color.blue(grey))
        strokeWidth = density
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ColorTokens.ColorAccent.resolveColor(context)
    }

    private var slots = 0
    private var iconSize = 0
    private var gap = 0
    private var iconsStart = 0
    private var shown: List<String> = emptyList()
    private var loading = false

    init {
        setWillNotDraw(false)
        clipChildren = false
    }

    /** Lays out [slots] icons of [iconSize] with [gap], starting [iconsStart] px into this view. */
    fun bind(slots: Int, iconSize: Int, gap: Int, iconsStart: Int) {
        if (slots == this.slots && iconSize == this.iconSize && gap == this.gap && iconsStart == this.iconsStart) return
        this.slots = slots
        this.iconSize = iconSize
        this.gap = gap
        this.iconsStart = iconsStart
        refresh()
        requestLayout()
    }

    /** Reads the recent apps again (home shown, dock changed). */
    fun refresh() {
        if (slots <= 0 || loading || !isAttachedToWindow) {
            if (slots <= 0) setApps(emptyList())
            return
        }
        val launcher = runCatching { Launcher.getLauncher(context) }.getOrNull() ?: return
        val store = launcher.appsView?.appsStore ?: return
        val apps = store.apps.filter { it.componentName != null }
        val byPkg = LinkedHashMap<String, AppInfo>()
        apps.forEach { a -> a.componentName?.packageName?.let { if (it !in byPkg) byPkg[it] = a } }
        loading = true
        HomeDockRecents.load(context, pinnedPackages(launcher), slots, { it in byPkg }) { pkgs ->
            loading = false
            setApps(pkgs.mapNotNull { byPkg[it] })
        }
    }

    private fun pinnedPackages(launcher: Launcher): Set<String> = buildSet {
        val hotseat = launcher.hotseat ?: return@buildSet
        for (page: CellLayout? in hotseat.pageLayouts) {
            val icons = page?.shortcutsAndWidgets ?: continue
            for (i in 0 until icons.childCount) {
                val info = icons.getChildAt(i).tag as? ItemInfo ?: continue
                info.targetComponent?.packageName?.let { add(it) }
            }
        }
    }

    private fun setApps(apps: List<AppInfo>) {
        val pkgs = apps.mapNotNull { it.componentName?.packageName }
        if (pkgs == shown && childCount == apps.size) return
        shown = pkgs
        removeAllViews()
        val launcher = runCatching { Launcher.getLauncher(context) }.getOrNull()
        for (info in apps) {
            val icon = ImageView(context)
            icon.setImageDrawable(runCatching { info.newIcon(context) }.getOrNull())
            icon.contentDescription = info.title
            icon.tag = info
            icon.setOnClickListener { v ->
                val l = launcher ?: return@setOnClickListener
                val intent = info.intent ?: return@setOnClickListener
                l.startActivitySafely(v, intent, info)
            }
            addView(icon)
        }
        requestLayout()
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        refresh()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == View.VISIBLE) refresh()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val spec = MeasureSpec.makeMeasureSpec(maxOf(0, iconSize), MeasureSpec.EXACTLY)
        for (i in 0 until childCount) getChildAt(i).measure(spec, spec)
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val top = (height - iconSize) / 2
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        for (i in 0 until childCount) {
            val x = iconsStart + i * (iconSize + gap)
            val left = if (rtl) width - x - iconSize else x
            getChildAt(i).layout(left, top, left + iconSize, top + iconSize)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (slots <= 0) return
        // The divider at the start, 60 % of an icon tall
        val x = if (layoutDirection == LAYOUT_DIRECTION_RTL) width - density / 2 else density / 2
        val half = iconSize * 0.3f
        canvas.drawLine(x, height / 2f - half, x, height / 2f + half, dividerPaint)
        // A small accent dot under each recent app
        val r = 2f * density
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            canvas.drawCircle((c.left + c.right) / 2f, c.bottom + r * 2.5f, r, dotPaint)
        }
    }
}
