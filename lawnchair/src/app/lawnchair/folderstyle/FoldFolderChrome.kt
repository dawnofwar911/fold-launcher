package app.lawnchair.folderstyle

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import android.os.Build
import android.text.TextUtils
import app.lawnchair.blur.GlassSurface
import app.lawnchair.blur.glassConfigFor
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.theme.blur.GlassDrawable
import com.android.launcher3.BubbleTextView
import com.android.launcher3.DeviceProfile
import com.android.launcher3.pageindicators.PageIndicatorDots
import app.lawnchair.util.getFolderBackgroundAlpha
import com.android.launcher3.Launcher
import com.android.launcher3.R
import com.android.launcher3.folder.Folder
import com.android.launcher3.model.data.AppInfo
import com.android.launcher3.model.data.FolderInfo
import com.android.launcher3.model.data.WorkspaceItemInfo
import com.android.launcher3.util.Themes
import app.lawnchair.ui.OrigamiDialogs

/**
 * Origami: the open folder's chrome for Folder style: background blur and corner radius,
 * the title on top (large, bold, left) or at the bottom, the header buttons (add apps, folder
 * colour) and readable text over the panel. Called from [Folder]; the folder view stays
 * Launcher3's own.
 */
object FoldFolderChrome {

    private const val TAG_ADD = "fold_folder_add"
    private const val TAG_COLOR = "fold_folder_color"

    /** The bar under the icons that holds the page dots when the name is on top (One UI). */
    const val TAG_DOTS_BAR = "fold_folder_dots_bar"

    /** Height of [TAG_DOTS_BAR] in dp while the folder has more than one page. */
    private const val DOTS_BAR_DP = 22

    /** The open panel's background with Folder style's blur and corner radius applied. */
    @JvmStatic
    fun styleBackground(context: Context, current: GradientDrawable): GradientDrawable {
        var bg = current
        if (FoldFolderStyle.solidPlate()) {
            // One UI: a solid charcoal plate at the set opacity over a light blur. Glass & blur
            // would cap the opacity and Liquid glass adds a white frosted fill, rim and gloss,
            // which turned the dark panel light grey.
            bg = solidPlate(context, bg, homeBackdrop = false, windowContent = true, blur = FoldFolderStyle.panelBlur())
        } else if (!FoldFolderStyle.panelBlur() && bg is GlassDrawable) {
            // Plain panel: Launcher3's own rounded rectangle, without glass.
            val plain = ResourcesCompat.getDrawable(context.resources, R.drawable.round_rect_folder, context.theme)
            if (plain is GradientDrawable) {
                bg.release()
                bg = plain.mutate() as GradientDrawable
            }
        }
        val radiusDp = FoldFolderStyle.panelRadiusDp()
        if (radiusDp >= 0) {
            bg.cornerRadius = radiusDp * context.resources.displayMetrics.density
        }
        return bg
    }

    /**
     * Fold: [current] as a solid plate: a glass drawable whose tint is never capped, with no Liquid
     * glass layers, grain or rim and a light blur; or, with Glass & blur off for folders (or
     * [blur] off), a plain rounded rectangle. Shape and colour are kept. Used for the open panel
     * and the closed folder plate when [FoldFolderStyle.solidPlate] is on.
     */
    @JvmStatic
    fun solidPlate(
        context: Context,
        current: GradientDrawable,
        homeBackdrop: Boolean,
        windowContent: Boolean,
        blur: Boolean,
    ): GradientDrawable {
        if (current !is GlassDrawable) return current
        val config = if (blur) PreferenceManager.getInstance(context).glassConfigFor(GlassSurface.FOLDERS) else null
        val plate: GradientDrawable = if (config != null) {
            val tuned = config.copy(
                radiusDp = minOf(config.radiusDp, FoldFolderStyle.SOLID_PLATE_BLUR_DP),
                maxOpacity = 1f,
                followLiveOpacity = false,
                liquidGlass = false,
                textureIntensity = 0f,
            )
            GlassDrawable(tuned, context.resources.displayMetrics.density).apply {
                copyShapeFrom(current)
                setBlurWindowContent(windowContent)
                setUseHomeBackdrop(homeBackdrop)
            }
        } else {
            GradientDrawable().apply {
                shape = current.shape
                cornerRadius = current.cornerRadius
                current.color?.let { setColor(it) }
            }
        }
        current.release()
        return plate
    }

    /** Fold: [solidPlate] for the closed folder plate, when Folder style draws plates solid. */
    @JvmStatic
    fun plateBackground(context: Context, current: GradientDrawable?): GradientDrawable? {
        if (current == null || !FoldFolderStyle.solidPlate()) return current
        val plate = solidPlate(context, current, homeBackdrop = true, windowContent = false, blur = true)
        // The plate draws its own fill when it isn't glass, so a plain one is left to the caller.
        return plate as? GlassDrawable
    }

    /**
     * Lays out the folder's title row for Folder style and returns its height. With the title on
     * top the row moves above the icons and the title is left aligned on one line (One UI: 20sp,
     * light weight); header buttons (add apps, folder colour) sit at its end and the page dots
     * move under the icons.
     */
    @JvmStatic
    fun setupHeader(folder: Folder, header: LinearLayout, title: TextView, defaultHeight: Int, dp: DeviceProfile): Int {
        val context = folder.context
        val density = context.resources.displayMetrics.density
        val scale = FoldFolderStyle.titleScale()
        val sizeSp = FoldFolderStyle.titleSizeSp()
        if (sizeSp > 0f) {
            // Fold: a set name size (One UI: 20sp), still scaled by the name size setting
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp * scale)
        } else if (scale != 1f) {
            title.setTextSize(TypedValue.COMPLEX_UNIT_PX, title.textSize * scale)
        }
        val onTop = FoldFolderStyle.titleOnTop()
        val weight = FoldFolderStyle.titleWeight()
        if (weight > 0) {
            applyWeight(title, weight)
        } else if (onTop) {
            title.typeface = Typeface.create(title.typeface, Typeface.BOLD)
        }
        if (onTop) {
            if (folder.indexOfChild(header) != 0) {
                folder.removeView(header)
                folder.addView(header, 0)
            }
            title.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            // One line, ellipsized only when it really doesn't fit up to the buttons
            title.setSingleLine(true)
            title.ellipsize = TextUtils.TruncateAt.END
            (title.layoutParams as? LinearLayout.LayoutParams)?.let {
                it.width = 0
                it.weight = 1f
                it.marginEnd = 0
                title.layoutParams = it
            }
            // The name lines up with the first icon; the buttons' own padding sits at the end.
            val iconInset = dp.folderContentPaddingLeftRight +
                maxOf(0, (dp.folderCellWidthPx - dp.folderChildIconSizePx) / 2)
            val start = maxOf((12 * density).toInt(), iconInset)
            val end = maxOf((4 * density).toInt(), iconInset - (10 * density).toInt())
            header.setPaddingRelative(start, (8 * density).toInt(), end, 0)
            moveDotsBelow(folder, header)
        }
        // Header buttons go just after the title.
        var insertAt = header.indexOfChild(title) + 1
        if (FoldFolderStyle.colorButton()) {
            header.addView(headerButton(context, R.drawable.fold_folder_ic_palette, R.string.fold_folder_color_button, TAG_COLOR), insertAt++)
        }
        if (FoldFolderStyle.addButton()) {
            header.addView(headerButton(context, R.drawable.fold_folder_ic_add, R.string.fold_folder_add_button, TAG_ADD), insertAt)
        }
        header.findViewWithTag<View>(TAG_COLOR)?.setOnClickListener { showColorPicker(folder) }
        header.findViewWithTag<View>(TAG_ADD)?.setOnClickListener { showAppPicker(folder) }
        val titleHeight = Math.ceil(title.paint.fontMetrics.let { it.bottom - it.top }.toDouble()).toInt()
        val wanted = if (onTop) {
            maxOf(titleHeight + (24 * density).toInt(), (56 * density).toInt())
        } else {
            titleHeight + (12 * density).toInt()
        }
        return maxOf(defaultHeight, wanted)
    }

    /** Sets [title]'s weight: a variable font gets the 'wght' axis, others the nearest weight. */
    private fun applyWeight(title: TextView, weight: Int) {
        val base = Typeface.create(title.typeface, Typeface.NORMAL)
        title.typeface = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Typeface.create(base, weight, false)
        } else if (weight < 400) {
            Typeface.create("sans-serif-light", Typeface.NORMAL)
        } else {
            base
        }
        // Google Sans Flex and Roboto are variable fonts; this picks the exact weight on them.
        runCatching { title.setFontVariationSettings("'wght' $weight") }
    }

    /**
     * With the name on top the page dots leave the title row (where they sat next to the buttons)
     * for a bar centred under the icons, like One UI. The bar is 0 high with a single page.
     */
    private fun moveDotsBelow(folder: Folder, header: LinearLayout) {
        val dots = header.findViewById<View>(R.id.folder_page_indicator) ?: return
        header.removeView(dots)
        val bar = FrameLayout(folder.context).apply {
            tag = TAG_DOTS_BAR
            clipChildren = false
            addView(dots, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER,
            ))
        }
        folder.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0))
    }

    /** Height of the page dots bar under the icons: [DOTS_BAR_DP] with more than one page, else 0. */
    @JvmStatic
    fun dotsBarHeight(context: Context, pageCount: Int): Int =
        if (pageCount > 1) (DOTS_BAR_DP * context.resources.displayMetrics.density).toInt() else 0

    /**
     * Fold: lets an app label in an open folder use its whole cell: when it doesn't fit, the text
     * shrinks a little (to 11sp at the smallest) before it is ellipsized. One line, regular weight.
     */
    @JvmStatic
    fun fitLabel(icon: BubbleTextView, baseTextSizePx: Float, cellWidthPx: Int) {
        val label = icon.text?.toString().orEmpty()
        if (baseTextSizePx <= 0f) return
        if (icon.textSize != baseTextSizePx) icon.setTextSize(TypedValue.COMPLEX_UNIT_PX, baseTextSizePx)
        if (FoldFolderStyle.isOneUiLook() && icon.typeface?.isBold == true) {
            icon.typeface = Typeface.create(icon.typeface, Typeface.NORMAL)
        }
        if (label.isEmpty() || cellWidthPx <= 0) return
        val available = cellWidthPx - icon.paddingLeft - icon.paddingRight
        if (available <= 0) return
        val paint = icon.paint
        val width = paint.measureText(label)
        if (width <= available) return
        val minPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11f, icon.resources.displayMetrics)
        if (minPx >= baseTextSizePx) return
        val fitted = (baseTextSizePx * available / width).coerceIn(minPx, baseTextSizePx)
        icon.setTextSize(TypedValue.COMPLEX_UNIT_PX, fitted)
    }

    private fun headerButton(context: Context, icon: Int, description: Int, tag: String): ImageButton {
        // 24dp outlined icon in a 44dp touch target; the targets touch, so the icons sit 20dp apart
        val size = (44 * context.resources.displayMetrics.density).toInt()
        return ImageButton(context).apply {
            this.tag = tag
            setImageResource(icon)
            contentDescription = context.getString(description)
            scaleType = ImageView.ScaleType.CENTER
            val outValue = TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, outValue, true)
            setBackgroundResource(outValue.resourceId)
            layoutParams = LinearLayout.LayoutParams(size, size).apply { gravity = Gravity.CENTER_VERTICAL }
        }
    }

    /** Shows or hides the header buttons: app drawer folders aren't in the home screen model. */
    @JvmStatic
    fun updateHeaderButtons(header: LinearLayout, inAppDrawer: Boolean, textColor: Int) {
        listOf(TAG_ADD, TAG_COLOR).forEach { tag ->
            val button = header.findViewWithTag<ImageButton>(tag) ?: return@forEach
            button.visibility = if (inAppDrawer) View.GONE else View.VISIBLE
            button.imageTintList = ColorStateList.valueOf(textColor)
        }
        // Fold: page dots under the icons take the text colour (white on One UI's dark plate)
        val folder = header.parent as? ViewGroup ?: return
        val dots = folder.findViewWithTag<ViewGroup>(TAG_DOTS_BAR)?.getChildAt(0) as? PageIndicatorDots ?: return
        dots.setPaintColor(textColor or Color.BLACK)
    }

    /** A readable colour for the title and labels over this folder's panel. */
    @JvmStatic
    fun textColor(context: Context, info: FolderInfo?): Int {
        val themeColor = Themes.getAttrColor(context, R.attr.folderTextColor)
        val own = FoldFolderStyle.ownPanelColor(info)
        if (own == 0) return themeColor
        return FoldFolderStyle.readableTextColor(
            own,
            getFolderBackgroundAlpha(context),
            Themes.getAttrBoolean(context, R.attr.isWorkspaceDarkText),
        )
    }

    // ---- Folder colour ----

    // Origami: both folder dialogs wear the shared launcher dialog look (OrigamiDialogs): the
    // Settings palette and single accent, not the dynamic-colour default (neon pink on One UI).

    @JvmStatic
    fun showColorPicker(folder: Folder) {
        val info = folder.info ?: return
        val launcher = runCatching { Launcher.getLauncher(folder.context) }.getOrNull() ?: return
        val palette = OrigamiDialogs.palette(folder.context)
        val context = OrigamiDialogs.context(folder.context, palette)
        val density = context.resources.displayMetrics.density
        val current = FoldFolderStyle.folderColor(info)
        val grid = GridLayout(context).apply {
            columnCount = 5
            val pad = (16 * density).toInt()
            setPadding(pad, pad, pad, 0)
        }
        var dialog: androidx.appcompat.app.AlertDialog? = null
        val choices = intArrayOf(0) + FoldFolderStyle.PALETTE
        choices.forEach { color ->
            val size = (44 * density).toInt()
            val margin = (6 * density).toInt()
            val swatch = FrameLayout(context).apply {
                layoutParams = GridLayout.LayoutParams().apply {
                    width = size
                    height = size
                    setMargins(margin, margin, margin, margin)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    if (color == 0) {
                        setColor(Color.TRANSPARENT)
                        setStroke((2 * density).toInt(), palette.onSurfaceVariant)
                    } else {
                        setColor(color)
                        setStroke((1 * density).toInt(), ColorUtils.setAlphaComponent(Color.GRAY, 0x80))
                    }
                }
                contentDescription = context.getString(
                    if (color == 0) R.string.fold_folder_color_default else R.string.fold_folder_color_swatch,
                )
                if (color == current) {
                    addView(
                        ImageView(context).apply {
                            setImageResource(R.drawable.fold_folder_ic_check)
                            imageTintList = ColorStateList.valueOf(
                                if (color != 0 && ColorUtils.calculateLuminance(color) > 0.5) Color.BLACK else Color.WHITE,
                            )
                            if (color == 0) imageTintList = ColorStateList.valueOf(palette.onSurface)
                        },
                        FrameLayout.LayoutParams(size / 2, size / 2, Gravity.CENTER),
                    )
                }
                setOnClickListener {
                    FoldFolderStyle.setFolderColor(info, color, launcher.modelWriter)
                    folder.foldApplyColors()
                    folder.folderIcon?.foldRefreshColor()
                    dialog?.dismiss()
                }
            }
            grid.addView(swatch)
        }
        dialog = OrigamiDialogs.builder(context, palette)
            .setTitle(R.string.fold_folder_color_title)
            .setView(grid)
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ---- Add apps ----

    @JvmStatic
    fun showAppPicker(folder: Folder) {
        val info = folder.info ?: return
        val launcher = runCatching { Launcher.getLauncher(folder.context) }.getOrNull() ?: return
        val inFolder = info.getContents().mapNotNull { item -> item.targetComponent?.let { it to item.user } }.toSet()
        val apps: List<AppInfo> = launcher.appsView.appsStore.apps
            .filter { app -> app.targetComponent?.let { (it to app.user) !in inFolder } ?: false }
            .sortedBy { it.title?.toString()?.lowercase() ?: "" }
        val palette = OrigamiDialogs.palette(folder.context)
        val context = OrigamiDialogs.context(folder.context, palette)
        val checked = BooleanArray(apps.size)
        val density = context.resources.displayMetrics.density
        val adapter = object : BaseAdapter() {
            override fun getCount() = apps.size
            override fun getItem(position: Int) = apps[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val row = (convertView as? LinearLayout) ?: LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    val pad = (12 * density).toInt()
                    setPadding(pad * 2, pad / 2, pad, pad / 2)
                    addView(ImageView(context), LinearLayout.LayoutParams((40 * density).toInt(), (40 * density).toInt()))
                    addView(
                        TextView(context).apply {
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                            setTextColor(palette.onSurface)
                            setPadding(pad, 0, pad, 0)
                            maxLines = 1
                        },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                    )
                    addView(OrigamiDialogs.checkBox(context, palette).apply { isClickable = false; isFocusable = false })
                }
                val app = apps[position]
                (row.getChildAt(0) as ImageView).setImageDrawable(app.newIcon(context))
                (row.getChildAt(1) as TextView).text = app.title
                (row.getChildAt(2) as CheckBox).isChecked = checked[position]
                return row
            }
        }
        val list = ListView(context).apply {
            this.adapter = adapter
            divider = null
            setOnItemClickListener { _, view, position, _ ->
                checked[position] = !checked[position]
                ((view as? LinearLayout)?.getChildAt(2) as? CheckBox)?.isChecked = checked[position]
            }
        }
        OrigamiDialogs.builder(context, palette)
            .setTitle(context.getString(R.string.fold_folder_add_title, info.title ?: ""))
            .setView(list)
            .setPositiveButton(R.string.fold_folder_add_confirm) { _, _ ->
                val chosen = apps.filterIndexed { index, _ -> checked[index] }
                if (chosen.isEmpty()) return@setPositiveButton
                chosen.forEach { app ->
                    val item: WorkspaceItemInfo = app.makeWorkspaceItem(launcher)
                    folder.addFolderContent(item)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
