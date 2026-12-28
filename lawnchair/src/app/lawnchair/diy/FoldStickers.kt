package app.lawnchair.diy

import android.content.Context
import android.view.View
import com.android.launcher3.CellLayout
import com.android.launcher3.Launcher

/** Fold Launcher: DIY Home stickers (placeholder until the sticker table lands). */
object FoldStickers {
    const val AVAILABLE = false

    @JvmStatic
    fun viewFor(launcher: Launcher, id: Int): View? = null

    @JvmStatic
    fun addToPage(launcher: Launcher, cl: CellLayout, view: FoldStickerView, st: FoldDiyItems.State) {}

    @JvmStatic
    fun saveGeometry(launcher: Launcher, view: FoldStickerView, st: FoldDiyItems.State) {}

    @JvmStatic
    fun delete(launcher: Launcher, view: FoldStickerView) {}

    @JvmStatic
    fun pickerPanel(launcher: Launcher): View? = null
}

/** Fold Launcher: a DIY Home sticker on a free-canvas page. */
class FoldStickerView(context: Context) : View(context)
