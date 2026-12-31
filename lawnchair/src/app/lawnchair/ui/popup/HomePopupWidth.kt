package app.lawnchair.ui.popup

/**
 * Origami (build 380): how wide the home screen's long-press menu with the wallpaper picker is.
 * The menu is as wide as its wallpaper row. On the cover (a phone) that is half the window, as in
 * Lawnchair. On the inner screen Lawnchair used 80% of the window (about 1,450 px on the Fold), so
 * the menu stretched across the screen; it is now the cover's width, a compact menu at the touch.
 */
object HomePopupWidth {

    /**
     * [coverPortraitWidthPx]: the cover's window width held upright, or null with no cover screen;
     * [maxPx]: the cap without a cover (360 dp).
     */
    fun carouselWidthPx(
        widthPx: Int,
        isPhone: Boolean,
        isLandscape: Boolean,
        coverPortraitWidthPx: Int?,
        maxPx: Int,
    ): Int = when {
        isPhone -> (widthPx * 0.5).toInt()
        coverPortraitWidthPx != null && coverPortraitWidthPx > 0 -> (coverPortraitWidthPx * 0.5).toInt()
        else -> minOf((widthPx * if (isLandscape) 0.5 else 0.8).toInt(), maxPx)
    }
}
