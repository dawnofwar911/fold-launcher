package app.lawnchair.ui.preferences.components.search

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.TipsAndUpdates
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lawnchair.hotseat.DisabledHotseat
import app.lawnchair.hotseat.HotseatMode
import app.lawnchair.hotseat.LawnchairHotseat
import app.lawnchair.preferences.PreferenceAdapter
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences.preferenceManager
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.qsb.LawnQsbLayout
import app.lawnchair.qsb.LawnQsbUi
import app.lawnchair.qsb.QsbActions
import app.lawnchair.qsb.buildQsbStyle
import app.lawnchair.qsb.getHotseatBackgroundColor
import app.lawnchair.qsb.providers.Google
import app.lawnchair.qsb.providers.PixelSearch
import app.lawnchair.qsb.providers.QsbSearchProvider
import app.lawnchair.qsb.rememberHotseatQsbState
import app.lawnchair.theme.UiColorMode
import app.lawnchair.theme.color.ColorOption
import app.lawnchair.theme.color.tokens.ColorTokens
import app.lawnchair.ui.preferences.components.NavigationActionPreference
import app.lawnchair.ui.preferences.components.colorpreference.ColorPreference
import app.lawnchair.ui.preferences.components.controls.ListPreference
import app.lawnchair.ui.preferences.components.controls.ListPreferenceEntry
import app.lawnchair.ui.preferences.components.controls.SliderPreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.layout.ExpandAndShrink
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import app.lawnchair.ui.preferences.navigation.DockSearchProvider
import app.lawnchair.ui.theme.isSelectedThemeDark
import app.lawnchair.ui.theme.preferenceGroupColor
import com.android.launcher3.R

@Composable
internal fun DockSearchBarPreview(
    provider: QsbSearchProvider,
    themed: Boolean,
    cornerRadiusFactor: Float,
    transparency: Int,
    strokeWidth: Float,
    strokeColor: ColorOption,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val searchProvider = provider
    val supportsLens = searchProvider == Google || searchProvider == PixelSearch
    val voiceIntent = remember(searchProvider, context) {
        LawnQsbLayout.getVoiceIntent(searchProvider, context)
    }
    val lensIntent = remember(supportsLens, context) {
        if (supportsLens) LawnQsbLayout.getLensIntent(context) else null
    }

    PreferenceGroup(
        heading = stringResource(id = R.string.preview_label),
    ) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .background(color = preferenceGroupColor(), shape = MaterialTheme.shapes.large)
                .padding(horizontal = 16.dp)
                .width(IntrinsicSize.Max)
                .height(dimensionResource(id = R.dimen.qsb_widget_height) + 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            LawnQsbUi(
                state = rememberHotseatQsbState(
                    searchProvider,
                    themed,
                    showMic = voiceIntent != null,
                    showLens = lensIntent != null,
                ),
                style = buildQsbStyle(
                    context = context,
                    themed = themed,
                    backgroundColor = getHotseatBackgroundColor(
                        context,
                        themed,
                        getThemedQsbBackgroundColor(),
                    ),
                    cornerRadius = cornerRadiusFactor,
                    backgroundAlpha = transparency,
                    strokeWidth = strokeWidth,
                    // Use light color as strokeColor is a static color that doesn't use darkColor
                    strokeColor = strokeColor.colorPreferenceEntry.lightColor.invoke(context),
                ),
                actions = QsbActions(
                    onQsbClick = {},
                    onEndIconClick = {},
                ),
                modifier = Modifier.height(48.dp),
            )
        }
    }
}

@Composable
internal fun HotseatModePreference(
    adapter: PreferenceAdapter<HotseatMode>,
    modifier: Modifier = Modifier,
    // Origami: the Dock page calls it "Search bar" (settings redesign P10)
    label: String? = null,
) {
    val context = LocalContext.current

    val entries = remember {
        HotseatMode.values().map { mode ->
            ListPreferenceEntry(
                value = mode,
                label = { stringResource(id = mode.nameResourceId) },
                enabled = mode.isAvailable(context = context),
            )
        }
    }

    ListPreference(
        adapter = adapter,
        entries = entries,
        label = label ?: stringResource(id = R.string.hotseat_mode_label),
        modifier = modifier,
    )
}

@Composable
private fun getThemedQsbBackgroundColor(): Int {
    return ColorTokens.ColorBackground.resolveColor(
        LocalContext.current,
        if (isSelectedThemeDark) UiColorMode.Dark else UiColorMode.Light,
    )
}
