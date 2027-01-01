package app.lawnchair.ui.preferences.components

import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lawnchair.ui.util.isPlayStoreFlavor
import app.lawnchair.util.FileAccessManager
import app.lawnchair.util.FileAccessState
import app.lawnchair.wallpaper.PreviewWallpaper
import com.android.launcher3.R
import com.google.accompanist.drawablepainter.rememberDrawablePainter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun ColumnScope.WithWallpaper(
    modifier: Modifier = Modifier,
    displayWallpaperButton: Boolean = true,
    content: @Composable ColumnScope.(wallpaper: Drawable?) -> Unit,
) {
    val context = LocalContext.current
    val fileAccessManager = remember { FileAccessManager.getInstance(context) }
    val wallpaperAccessState by fileAccessManager.wallpaperAccessState.collectAsStateWithLifecycle()
    val allFilesAccessState by fileAccessManager.allFilesAccessState.collectAsStateWithLifecycle()
    val hasPermission = wallpaperAccessState == FileAccessState.Full
    var showPermissionDialog by remember { mutableStateOf(false) }

    val preview = previewWallpaper(hasPermission)

    content(preview?.drawable)

    // Origami: access only helps a static wallpaper the preview couldn't read (a live one comes
    // from the Shizuku capture, and a readable file needs nothing)
    val accessWouldHelp = preview?.source.let {
        it != PreviewWallpaper.Source.STATIC_FILE && it != PreviewWallpaper.Source.LIVE_FRAME &&
            it != PreviewWallpaper.Source.LIVE_CAPTURE && it != PreviewWallpaper.Source.GLASS_STILL
    } && !isLiveWallpaperNow()
    if (displayWallpaperButton && !hasPermission && accessWouldHelp && !isPlayStoreFlavor()) {
        Row(
            horizontalArrangement = Arrangement.Center,
            modifier = modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp, top = 8.dp),
        ) {
            FilledTonalButton(
                onClick = { showPermissionDialog = true },
                shapes = ButtonDefaults.shapes(),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Wallpaper,
                    contentDescription = null,
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    stringResource(R.string.show_wallpaper),
                )
            }
        }
    }

    if (showPermissionDialog) {
        WallpaperAccessPermissionDialog(
            managedFilesChecked = allFilesAccessState != FileAccessState.Denied,
            onDismiss = {
                showPermissionDialog = false
            },
            onPermissionRequest = {
                fileAccessManager.refresh()
            },
        )
    }

    LifecycleResumeEffect(Unit) {
        showPermissionDialog = false
        fileAccessManager.refresh()
        onPauseOrDispose { }
    }
}

/** Whether a live wallpaper is set now (cached briefly by glass). */
private fun isLiveWallpaperNow(): Boolean = app.lawnchair.blur.isLiveWallpaper()

@Composable
fun WallpaperPreview(
    wallpaper: Drawable?,
    modifier: Modifier = Modifier,
) {
    val painter = rememberDrawablePainter(wallpaper)
    Image(
        painter = painter,
        contentDescription = "",
        modifier = modifier,
        contentScale = ContentScale.FillHeight,
    )
}

/**
 * The wallpaper behind Settings' previews. Origami: from [PreviewWallpaper] (the frame home last
 * showed for a live wallpaper, a static one where it can be read, else the wallpaper's colours or
 * the box's theme colour), never a live wallpaper service's generic thumbnail.
 */
@Composable
fun wallpaperDrawable(
    hasPermission: Boolean,
): Drawable? = previewWallpaper(hasPermission)?.drawable

/** [wallpaperDrawable] and where it came from; null while it loads. */
@Composable
fun previewWallpaper(
    hasPermission: Boolean,
): PreviewWallpaper.Result? {
    val context = LocalContext.current
    val result by produceState<PreviewWallpaper.Result?>(
        key1 = hasPermission,
        initialValue = null,
    ) {
        value = withContext(Dispatchers.IO) {
            runCatching { PreviewWallpaper.load(context, hasPermission) }.getOrNull()
        }
    }
    return result
}
