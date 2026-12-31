/*
 * Copyright 2021, Lawnchair
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.ui.preferences

import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.windowsizeclass.WindowHeightSizeClass
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.window.layout.DisplayFeature
import app.lawnchair.ui.preferences.destinations.PreferencesDashboard
import app.lawnchair.ui.preferences.destinations.PreferencesOverflowMenu
import app.lawnchair.ui.preferences.navigation.IconPicker
import app.lawnchair.ui.preferences.navigation.PreferenceNavigation
import app.lawnchair.ui.preferences.navigation.PreferenceRootRoute
import app.lawnchair.ui.preferences.navigation.PreferenceRoute
import app.lawnchair.ui.preferences.navigation.Root
import app.lawnchair.ui.preferences.navigation.SelectIcon
import app.lawnchair.ui.util.ProvideBottomSheetHandler
import app.lawnchair.util.ProvideLifecycleState
import com.google.accompanist.adaptive.HorizontalTwoPaneStrategy
import com.google.accompanist.adaptive.TwoPane

// todo migrate away from implicit navcontroller
val LocalNavController = staticCompositionLocalOf<NavController> {
    error("CompositionLocal LocalNavController not present")
}

val LocalPreferenceInteractor = staticCompositionLocalOf<PreferenceInteractor> {
    error("CompositionLocal LocalPreferenceInteractor not present")
}

val LocalIsExpandedScreen = compositionLocalOf { false }

val twoPaneBlacklist = setOf(
    IconPicker::class,
    SelectIcon::class,
    // Origami: setup is a full-screen flow, not a page beside the Settings home
    app.lawnchair.ui.preferences.navigation.OrigamiSetup::class,
)

@Composable
fun Preferences(
    windowSizeClass: WindowSizeClass,
    displayFeatures: List<DisplayFeature>,
    modifier: Modifier = Modifier,
    startDestination: PreferenceRoute? = null,
    intent: Intent? = null,
    interactor: PreferenceInteractor = viewModel<PreferenceViewModel>(),
) {
    val navController = rememberNavController()
    val isExpandedScreen = windowSizeClass.widthSizeClass == WindowWidthSizeClass.Expanded &&
        windowSizeClass.heightSizeClass in
        setOf(WindowHeightSizeClass.Expanded, WindowHeightSizeClass.Medium)

    // Origami: the inner screen opens with Home screen in the detail pane
    val defaultStartingRoute = if (isExpandedScreen) app.lawnchair.ui.preferences.destinations.OrigamiPageId.HOME.route else Root
    val startingRoute = startDestination ?: defaultStartingRoute

    val blacklistedRoute = startingRoute::class in twoPaneBlacklist
    val useTwoPane = !blacklistedRoute && isExpandedScreen

    // Origami (build 380): Settings opened at a page from the launcher (search bar Customise,
    // Glance size, …) selects that page's entry in the inner screen's list, and a sub-page opens
    // on top of its entry's page so Back goes there first, as when you tap your way in.
    val startTop: PreferenceRootRoute = remember(startingRoute) {
        app.lawnchair.ui.preferences.navigation.SettingsDeepLink.topRouteOf(startingRoute) ?: defaultStartingRoute
    }
    val pushOnTop: PreferenceRoute? = remember(startingRoute, useTwoPane) {
        startingRoute.takeIf { useTwoPane && startDestination != null && app.lawnchair.ui.preferences.navigation.SettingsDeepLink.opensAboveTop(it, startTop) }
    }
    val navStart: PreferenceRoute = if (pushOnTop != null) startTop else startingRoute

    var currentTopRoute by remember { mutableStateOf(startTop) }

    Providers {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            modifier = modifier,
        ) {
            CompositionLocalProvider(
                LocalNavController provides navController,
                LocalPreferenceInteractor provides interactor,
                LocalIsExpandedScreen provides isExpandedScreen,
            ) {
                PreferenceScreen(
                    currentTopRoute = currentTopRoute,
                    onRouteChange = {
                        currentTopRoute = it
                    },
                    useTwoPane = useTwoPane,
                    displayFeatures = displayFeatures,
                    isExpandedScreen = isExpandedScreen,
                    navController = navController,
                ) {
                    PreferenceNavigation(
                        navController = navController,
                        startDestination = navStart,
                        intent = intent,
                    )
                    if (pushOnTop != null) {
                        var pushed by rememberSaveable { mutableStateOf(false) }
                        LaunchedEffect(Unit) {
                            if (!pushed) {
                                pushed = true
                                navController.navigate(pushOnTop) { launchSingleTop = true }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PreferenceScreen(
    currentTopRoute: PreferenceRootRoute,
    onRouteChange: (PreferenceRootRoute) -> Unit,
    useTwoPane: Boolean,
    displayFeatures: List<DisplayFeature>,
    isExpandedScreen: Boolean,
    navController: NavHostController,
    navHost: @Composable () -> Unit,
) {
    val moveableNavHost = remember { movableContentOf { navHost() } }
    when {
        useTwoPane -> {
            val navigateRoot: (PreferenceRootRoute) -> Unit = {
                navController.navigate(it) {
                    launchSingleTop = true
                    popUpTo(navController.graph.id)
                }
                onRouteChange(it)
            }
            // Origami: the list follows the page on the right (Back, links between pages)
            LaunchedEffect(navController) {
                navController.currentBackStackEntryFlow.collect { entry ->
                    app.lawnchair.ui.preferences.navigation.SettingsDeepLink.topRouteOf(entry)?.let(onRouteChange)
                }
            }
            // Origami: what differs between the screens, once for the list pane and the pill
            val differing = app.lawnchair.ui.preferences.destinations.rememberOrigamiDiffering()
            TwoPane(
                first = {
                    CompositionLocalProvider(
                        app.lawnchair.ui.preferences.destinations.LocalOrigamiDiffering provides differing,
                    ) {
                        PreferencesDashboard(
                            currentRoute = currentTopRoute,
                            onNavigate = navigateRoot,
                            // Origami: a search result opens in the detail pane
                            onNavigateTo = { route ->
                                navController.navigate(route) {
                                    launchSingleTop = true
                                    popUpTo(navController.graph.id)
                                }
                                if (route == app.lawnchair.ui.preferences.navigation.About) {
                                    onRouteChange(app.lawnchair.ui.preferences.navigation.About)
                                } else {
                                    app.lawnchair.ui.preferences.destinations.origamiEntryOf(route)?.let { onRouteChange(it.page.route) }
                                }
                            },
                            // Origami: the pill and the ⋮ are at the screen's top right
                            pillInCorner = true,
                        )
                    }
                },
                second = {
                    Column(Modifier.fillMaxSize()) {
                        // Origami: the Cover | Inner pill then the ⋮ at the top right of the
                        // screen, centred on the crane header's row, on a strip of their own
                        // so no page's title or actions sit under them
                        app.lawnchair.ui.preferences.destinations.OrigamiScreenCorner(
                            differs = differing.value.isNotEmpty(),
                        ) {
                            PreferencesOverflowMenu(currentRoute = currentTopRoute, onNavigate = navigateRoot)
                        }
                        // Origami: the open page sits in a rounded panel and scrolls on its own;
                        // the strip above has taken the status bar, so its top bar doesn't again
                        Surface(
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLowest,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(end = 12.dp, bottom = 12.dp)
                                .consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)),
                        ) {
                            moveableNavHost()
                        }
                    }
                },
                strategy = HorizontalTwoPaneStrategy(splitOffset = 360.dp),
                displayFeatures = displayFeatures,
            )
        }

        isExpandedScreen -> {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth(),
            ) {
                Box(
                    modifier = Modifier.requiredWidth(640.dp),
                ) {
                    moveableNavHost()
                }
            }
        }

        else -> {
            moveableNavHost()
        }
    }
}

@Composable
private fun Providers(
    content: @Composable () -> Unit,
) {
    ProvideLifecycleState {
        ProvideBottomSheetHandler {
            content()
        }
    }
}
