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
import android.view.ContextThemeWrapper
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import app.lawnchair.theme.blur.GlassDrawable
import app.lawnchair.util.getFolderBackgroundAlpha
import com.android.launcher3.Launcher
import com.android.launcher3.R
import com.android.launcher3.folder.Folder
import com.android.launcher3.model.data.AppInfo
import com.android.launcher3.model.data.FolderInfo
import com.android.launcher3.model.data.WorkspaceItemInfo
import com.android.launcher3.util.Themes
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Fold Launcher: the open folder's chrome for Folder style: background blur and corner radius,
 * the title on top (large, bold, left) or at the bottom, the header buttons (add apps, folder
 * colour) and readable text over the panel. Called from [Folder]; the folder view stays
 * Launcher3's own.
 */
object FoldFolderChrome {

    private const val TAG_ADD = "fold_folder_add"
    private const val TAG_COLOR = "fold_folder_color"

    /** The open panel's background with Folder style's blur and corner radius applied. */
    @JvmStatic
    fun styleBackground(context: Context, current: GradientDrawable): GradientDrawable {
        var bg = current
        if (!FoldFolderStyle.panelBlur() && bg is GlassDrawable) {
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
     * Lays out the folder's title row for Folder style and returns its height. With the title on
     * top the row moves above the icons and the title becomes large, bold and left aligned, like
     * One UI; header buttons (add apps, folder colour) sit at its end.
     */
    @JvmStatic
    fun setupHeader(folder: Folder, header: LinearLayout, title: TextView, defaultHeight: Int): Int {
        val context = folder.context
        val density = context.resources.displayMetrics.density
        val scale = FoldFolderStyle.titleScale()
        if (scale != 1f) title.setTextSize(TypedValue.COMPLEX_UNIT_PX, title.textSize * scale)
        val onTop = FoldFolderStyle.titleOnTop()
        if (onTop) {
            if (folder.indexOfChild(header) != 0) {
                folder.removeView(header)
                folder.addView(header, 0)
            }
            title.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            title.typeface = Typeface.create(title.typeface, Typeface.BOLD)
            header.setPadding(
                header.paddingLeft + (8 * density).toInt(),
                (6 * density).toInt(),
                header.paddingRight,
                0,
            )
        }
        // Header buttons go just after the title, before the page dots.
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
        val wanted = titleHeight + ((if (onTop) 22 else 12) * density).toInt()
        return maxOf(defaultHeight, wanted)
    }

    private fun headerButton(context: Context, icon: Int, description: Int, tag: String): ImageButton {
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
    }

    /** A readable colour for the title and labels over this folder's panel. */
    @JvmStatic
    fun textColor(context: Context, info: FolderInfo?): Int {
        val themeColor = Themes.getAttrColor(context, R.attr.folderTextColor)
        val own = FoldFolderStyle.folderColor(info).takeIf { it != 0 } ?: FoldFolderStyle.panelColor()
        if (own == 0) return themeColor
        return FoldFolderStyle.readableTextColor(
            own,
            getFolderBackgroundAlpha(context),
            Themes.getAttrBoolean(context, R.attr.isWorkspaceDarkText),
        )
    }

    // ---- Folder colour ----

    private fun dialogContext(context: Context): Context =
        ContextThemeWrapper(context, com.google.android.material.R.style.Theme_Material3_DynamicColors_DayNight)

    @JvmStatic
    fun showColorPicker(folder: Folder) {
        val info = folder.info ?: return
        val launcher = runCatching { Launcher.getLauncher(folder.context) }.getOrNull() ?: return
        val context = dialogContext(folder.context)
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
                        setStroke((2 * density).toInt(), Themes.getAttrColor(context, android.R.attr.textColorSecondary))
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
                            if (color == 0) imageTintList = ColorStateList.valueOf(Themes.getAttrColor(context, android.R.attr.textColorPrimary))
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
        dialog = MaterialAlertDialogBuilder(context)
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
        val context = dialogContext(folder.context)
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
                            setTextColor(Themes.getAttrColor(context, android.R.attr.textColorPrimary))
                            setPadding(pad, 0, pad, 0)
                            maxLines = 1
                        },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                    )
                    addView(CheckBox(context).apply { isClickable = false; isFocusable = false })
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
        MaterialAlertDialogBuilder(context)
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
