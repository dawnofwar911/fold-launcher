/*
 * Copyright (C) 2026 dawnofwar911
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.ui.preferences.destinations

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.lawnchair.backup.layoutimport.ui.importLayoutOpener
import app.lawnchair.smartspace.provider.OnboardingProvider
import app.lawnchair.ui.preferences.PreferenceActivity
import app.lawnchair.ui.preferences.components.isNotificationServiceEnabled
import app.lawnchair.ui.preferences.navigation.OrigamiSetup
import app.lawnchair.util.EnhancedAppLinks
import app.lawnchair.util.isDefaultLauncher
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.R
import com.android.launcher3.notification.NotificationListener
import com.android.launcher3.util.OnboardingPrefs

/**
 * Origami: first-run setup, shown once to a new install (never to someone upgrading or who has
 * used the launcher already). Can be run again from Settings → Backup & about.
 */
object OrigamiSetupGate {
    private const val TAG = "OrigamiSetup"

    /** New key; nothing existing is renamed. */
    const val PREF_SETUP_DONE = "pref_origamiSetupDone"

    /**
     * Whether a launcher that hasn't recorded [PREF_SETUP_DONE] yet should show setup: only a
     * fresh install that has never had Settings or the app drawer opened. Anyone upgrading
     * (install time != update time) or who has used the launcher is an existing user.
     */
    @JvmStatic
    fun isNewUser(
        setupDone: Boolean,
        hasOpenedSettings: Boolean,
        hasOpenedDrawer: Boolean,
        firstInstallTime: Long,
        lastUpdateTime: Long,
    ): Boolean = !setupDone &&
        !hasOpenedSettings &&
        !hasOpenedDrawer &&
        firstInstallTime > 0L &&
        firstInstallTime == lastUpdateTime

    /**
     * Called when the launcher resumes. Decides once: an existing user is marked done silently;
     * a new user is marked done and setup is opened (marked first, so a crash in setup can never
     * bring it back in a loop). Never throws.
     */
    @JvmStatic
    fun maybeStart(activity: Activity) {
        runCatching {
            val prefs = LauncherPrefs.getPrefs(activity)
            if (prefs.getBoolean(PREF_SETUP_DONE, false)) return
            val info = activity.packageManager.getPackageInfo(activity.packageName, 0)
            val isNew = isNewUser(
                setupDone = false,
                hasOpenedSettings = prefs.getBoolean(OnboardingProvider.PREF_HAS_OPENED_SETTINGS, false),
                hasOpenedDrawer = prefs.getBoolean(OnboardingPrefs.HOME_BOUNCE_SEEN.sharedPrefKey, false),
                firstInstallTime = info.firstInstallTime,
                lastUpdateTime = info.lastUpdateTime,
            )
            prefs.edit(commit = true) { putBoolean(PREF_SETUP_DONE, true) }
            Log.d(TAG, "first run: new user=$isNew")
            if (!isNew) return
            activity.window?.decorView?.postDelayed({
                if (!activity.isFinishing && !activity.isDestroyed) open(activity)
            }, 700L)
        }.onFailure { Log.e(TAG, "setup check failed", it) }
    }

    /** Opens setup (also Settings → Backup & about → Run setup again). */
    @JvmStatic
    fun open(context: Context) {
        runCatching {
            context.startActivity(
                PreferenceActivity.createIntent(context, OrigamiSetup).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onFailure { Log.e(TAG, "couldn't open setup", it) }
    }
}

private const val STEP_WELCOME = 0
private const val STEP_LAYOUT = 1
private const val STEP_APPS = 2
private const val STEP_PERMISSIONS = 3
private const val STEP_DONE = 4
private const val STEP_COUNT = 5

@Composable
fun OrigamiSetupScreen() {
    val context = LocalContext.current
    var step by rememberSaveable { mutableIntStateOf(STEP_WELCOME) }
    val finish: () -> Unit = {
        LauncherPrefs.getPrefs(context).edit { putBoolean(OrigamiSetupGate.PREF_SETUP_DONE, true) }
        (context as? Activity)?.finish()
    }
    BackHandler(enabled = step > STEP_WELCOME) { step-- }

    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
        Box(contentAlignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize().systemBarsPadding()) {
            Column(
                modifier = Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxSize()
                    .padding(horizontal = 24.dp, vertical = 16.dp),
            ) {
                StepDots(step)
                Spacer(Modifier.height(24.dp))
                AnimatedContent(
                    targetState = step,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "origamiSetupStep",
                    modifier = Modifier.weight(1f),
                ) { current ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        when (current) {
                            STEP_WELCOME -> WelcomeStep()
                            STEP_LAYOUT -> LayoutStep(onStartFresh = { step = STEP_APPS })
                            STEP_APPS -> EnhancedAppsStep()
                            STEP_PERMISSIONS -> PermissionsStep()
                            else -> DoneStep()
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    if (step == STEP_WELCOME) {
                        TextButton(onClick = finish) { Text(stringResource(R.string.origami_setup_skip)) }
                    } else if (step < STEP_DONE) {
                        TextButton(onClick = { step-- }) { Text(stringResource(R.string.origami_setup_back)) }
                    }
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = { if (step >= STEP_DONE) finish() else step++ },
                    ) {
                        Text(
                            stringResource(
                                when (step) {
                                    STEP_WELCOME -> R.string.origami_setup_start
                                    STEP_DONE -> R.string.origami_setup_finish
                                    else -> R.string.origami_setup_next
                                },
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StepDots(step: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        repeat(STEP_COUNT) { i ->
            Box(
                modifier = Modifier
                    .height(6.dp)
                    .width(if (i == step) 24.dp else 6.dp)
                    .clip(CircleShape)
                    .background(
                        if (i <= step) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
                    ),
            )
        }
    }
}

@Composable
private fun ColumnScope.StepTitle(title: String, body: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.headlineMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
    )
    Spacer(Modifier.height(8.dp))
    Text(text = body, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(24.dp))
}

@Composable
private fun WelcomeStep() {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(top = 32.dp)) {
        Image(
            painter = painterResource(R.drawable.ic_origami_about),
            contentDescription = null,
            modifier = Modifier.size(112.dp).clip(CircleShape),
        )
        Spacer(Modifier.height(28.dp))
        Text(
            text = stringResource(R.string.origami_setup_welcome_title),
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.origami_tagline),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.origami_description),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LayoutStep(onStartFresh: () -> Unit) {
    Column {
        StepTitle(stringResource(R.string.origami_setup_layout_title), stringResource(R.string.origami_setup_layout_body))
        SetupChoice(
            icon = R.drawable.backup_restore,
            title = stringResource(R.string.origami_setup_layout_import),
            body = stringResource(R.string.fold_import_layout_description),
            onClick = importLayoutOpener(),
        )
        Spacer(Modifier.height(12.dp))
        SetupChoice(
            icon = R.drawable.ic_home_screen,
            title = stringResource(R.string.origami_setup_layout_fresh),
            body = stringResource(R.string.origami_setup_layout_fresh_body),
            onClick = onStartFresh,
        )
    }
}

@Composable
private fun EnhancedAppsStep() {
    val context = LocalContext.current
    var glance by remember { mutableStateOf(EnhancedAppLinks.installedVersion(context, EnhancedAppLinks.GLANCE_PACKAGE)) }
    var feed by remember { mutableStateOf(EnhancedAppLinks.installedVersion(context, EnhancedAppLinks.FEED_PACKAGE)) }
    LifecycleResumeEffect(Unit) {
        glance = EnhancedAppLinks.installedVersion(context, EnhancedAppLinks.GLANCE_PACKAGE)
        feed = EnhancedAppLinks.installedVersion(context, EnhancedAppLinks.FEED_PACKAGE)
        onPauseOrDispose { }
    }
    Column {
        StepTitle(stringResource(R.string.origami_setup_apps_title), stringResource(R.string.origami_setup_apps_body))
        SetupStatusRow(
            icon = R.drawable.ic_smartspace,
            title = stringResource(R.string.origami_enhanced_glance_app),
            body = glance?.let { stringResource(R.string.origami_setup_installed, it) }
                ?: stringResource(R.string.origami_setup_apps_glance_missing),
            done = glance != null,
            action = stringResource(if (glance != null) R.string.origami_setup_open else R.string.origami_setup_get),
            onAction = {
                EnhancedAppLinks.openSettingsOrDownload(context, EnhancedAppLinks.GLANCE_PACKAGE, EnhancedAppLinks.GLANCE_DOWNLOAD)
            },
        )
        Spacer(Modifier.height(12.dp))
        SetupStatusRow(
            icon = R.drawable.ic_home_screen,
            title = stringResource(R.string.origami_enhanced_feed_app),
            body = feed?.let { stringResource(R.string.origami_setup_installed, it) }
                ?: stringResource(R.string.origami_setup_apps_feed_missing),
            done = feed != null,
            action = stringResource(if (feed != null) R.string.origami_setup_open else R.string.origami_setup_get),
            onAction = {
                EnhancedAppLinks.openSettingsOrDownload(context, EnhancedAppLinks.FEED_PACKAGE, EnhancedAppLinks.FEED_DOWNLOAD)
            },
        )
    }
}

@Composable
private fun PermissionsStep() {
    val context = LocalContext.current
    fun postGranted() = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    var isHome by remember { mutableStateOf(context.isDefaultLauncher()) }
    var listener by remember { mutableStateOf(isNotificationServiceEnabled(context)) }
    var post by remember { mutableStateOf(postGranted()) }
    LifecycleResumeEffect(Unit) {
        isHome = context.isDefaultLauncher()
        listener = isNotificationServiceEnabled(context)
        post = postGranted()
        onPauseOrDispose { }
    }
    val requestPost = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { post = it }
    Column {
        StepTitle(stringResource(R.string.origami_setup_permissions_title), stringResource(R.string.origami_setup_permissions_body))
        SetupStatusRow(
            icon = R.drawable.ic_home_screen,
            title = stringResource(R.string.origami_setup_perm_home),
            body = stringResource(R.string.origami_setup_perm_home_body),
            done = isHome,
            action = if (isHome) null else stringResource(R.string.origami_setup_allow),
            onAction = { safeStart(context, Intent(Settings.ACTION_HOME_SETTINGS)) },
        )
        Spacer(Modifier.height(12.dp))
        SetupStatusRow(
            icon = R.drawable.ic_smartspace,
            title = stringResource(R.string.origami_setup_perm_listener),
            body = stringResource(R.string.origami_setup_perm_listener_body),
            done = listener,
            action = if (listener) null else stringResource(R.string.origami_setup_allow),
            onAction = {
                val cn = ComponentName(context, NotificationListener::class.java).flattenToString()
                val args = Bundle().apply { putString(":settings:fragment_args_key", cn) }
                safeStart(
                    context,
                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                        .putExtra(":settings:fragment_args_key", cn)
                        .putExtra(":settings:show_fragment_args", args),
                )
            },
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Spacer(Modifier.height(12.dp))
            SetupStatusRow(
                icon = R.drawable.ic_about,
                title = stringResource(R.string.origami_setup_perm_post),
                body = stringResource(R.string.origami_setup_perm_post_body),
                done = post,
                action = if (post) null else stringResource(R.string.origami_setup_allow),
                onAction = { runCatching { requestPost.launch(Manifest.permission.POST_NOTIFICATIONS) } },
            )
        }
    }
}

@Composable
private fun DoneStep() {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(top = 32.dp)) {
        Image(
            painter = painterResource(R.drawable.ic_origami_about),
            contentDescription = null,
            modifier = Modifier.size(96.dp).clip(CircleShape),
        )
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.origami_setup_done_title),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.origami_setup_done_body),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun safeStart(context: Context, intent: Intent) {
    runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { Log.w("OrigamiSetup", "couldn't open ${intent.action}", it) }
}

@Composable
private fun SetupBadge(@DrawableRes icon: Int, done: Boolean = false) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val badge = if (dark) OrigamiPalette.PaperShade else OrigamiPalette.Navy
    val glyph = if (dark) OrigamiPalette.Navy else OrigamiPalette.Paper
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(badge),
    ) {
        if (done) {
            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = glyph, modifier = Modifier.size(24.dp))
        } else {
            Icon(painterResource(icon), contentDescription = null, tint = glyph, modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
private fun SetupChoice(@DrawableRes icon: Int, title: String, body: String, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).clickable(onClick = onClick),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(20.dp)) {
            SetupBadge(icon)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(2.dp))
                Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun SetupStatusRow(
    @DrawableRes icon: Int,
    title: String,
    body: String,
    done: Boolean,
    action: String?,
    onAction: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(20.dp)) {
            SetupBadge(icon, done)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(2.dp))
                Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(12.dp))
            when {
                action == null -> Unit
                done -> TextButton(onClick = onAction) { Text(action) }
                else -> FilledTonalButton(onClick = onAction) { Text(action) }
            }
        }
    }
}
