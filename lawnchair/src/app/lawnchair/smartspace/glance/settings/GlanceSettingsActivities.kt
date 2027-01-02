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

package app.lawnchair.smartspace.glance.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import app.lawnchair.smartspace.glance.app.EgGlanceState
import app.lawnchair.smartspace.glance.settings.GlanceSettingsContract as C
import app.lawnchair.smartspace.glance.settings.GlanceSettingsModel.HostSize
import app.lawnchair.ui.preferences.PreferenceActivity
import app.lawnchair.ui.preferences.destinations.OrigamiPageId
import app.lawnchair.ui.preferences.navigation.OrigamiPage
import app.lawnchair.ui.theme.LawnchairTheme
import com.android.launcher3.R
import kotlin.concurrent.thread

/**
 * One-shot: open the Glance size page (B+ stage 3), optionally with a size already picked. Every
 * resize goes through that page's Now / After preview and Apply: "Change in Origami", Enhanced
 * Glance's "Make Glance bigger" request and Origami's own "Make Glance bigger" on a layout that
 * doesn't fit. [rows] / [width]: the size to preselect (null: what is saved); [reason]: why
 * (shown on the page); [egKey] / [egValue]: an Enhanced Glance layout choice to set once Apply lands.
 */
object GlanceSizeSheetRequest {
    /** Snapshot state (set on the main thread), so an open Glance & Feed page reacts to it. */
    var pending: Boolean by mutableStateOf(false)
    var rows: Int? = null
    var width: String? = null
    var reason: String? = null
    var egKey: String? = null
    var egValue: String? = null

    /** Ask for the size page with [to] preselected. */
    fun ask(rows: Int?, width: String?, reason: String?, egKey: String? = null, egValue: String? = null) {
        this.rows = rows
        this.width = width
        this.reason = reason
        this.egKey = egKey
        this.egValue = egValue
        pending = true
    }

    /** The page took the request: what to preselect, then cleared. */
    fun take(): Taken {
        val t = Taken(rows, width, reason, egKey, egValue)
        rows = null
        width = null
        reason = null
        egKey = null
        egValue = null
        pending = false
        return t
    }

    data class Taken(val rows: Int?, val width: String?, val reason: String?, val egKey: String?, val egValue: String?)

    /** Settings at the Glance size page. */
    fun pageIntent(context: Context): Intent =
        PreferenceActivity.createIntent(context, OrigamiPage(id = "glance/size"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
}

/**
 * Origami: glance-settings v1 [C.ACTION_OPEN_GLANCE_SETTINGS], Enhanced Glance's "Change in
 * Origami" and Enhanced Feed's "Glass and texture · Set in Origami". Opens the page for
 * [C.EXTRA_SECTION] ([pageFor]). No UI of its own.
 */
class GlanceSettingsLinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val section = intent?.getStringExtra(C.EXTRA_SECTION)
        val page = pageFor(section)
        Log.i("FoldGlance", "settings: opened from Enhanced Glance/Feed (section ${section ?: "-"}) -> ${page.id}")
        runCatching {
            startActivity(
                PreferenceActivity.createIntent(this, page)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            )
        }
        finish()
    }

    companion object {
        /**
         * Where [C.EXTRA_SECTION] lands: size, look, placement and layout open Size and position
         * (placement, height, width = wide layouts, look); glass opens Look › Glass & blur (core
         * v0.6.0, Enhanced Feed); anything else Glance & Feed at the size row.
         */
        fun pageFor(section: String?): OrigamiPage = when (section) {
            C.SECTION_SIZE, C.SECTION_LOOK, C.SECTION_PLACEMENT, C.SECTION_LAYOUT -> OrigamiPage(OrigamiPageId.GLANCE_SIZE.id)
            C.SECTION_GLASS -> OrigamiPage(OrigamiPageId.LOOK_GLASS.id)
            else -> OrigamiPage(OrigamiPageId.GLANCE.id, "glance_size")
        }
    }
}

/**
 * Origami: glance-settings v1 [C.ACTION_REQUEST_GLANCE_SIZE], Enhanced Glance's "Make Glance
 * bigger". Works out the smallest size that fits what it asks for and asks the user; only "Make
 * bigger" changes it (then home moves items out of the way and offers Undo). Declined, already
 * big enough, can't fit, or Enhanced Glance isn't the source: RESULT_CANCELED, nothing changes.
 */
class GlanceSizeRequestActivity : ComponentActivity() {

    companion object {
        /** B+ stage 3: route the request through the size page (the old in-place dialog is kept behind this). */
        const val USE_SIZE_PAGE = true

        /** On the result: the size page was opened instead of changing anything now. */
        const val EXTRA_OPENED_SIZE_PAGE = "origami_opened_size_page"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val i = intent
        val from = GlanceHostSettings.size(this)
        val minW = i.getFloatExtra(C.KEY_MIN_WIDTH_DP, -1f).takeIf { it > 0f }
        val minH = i.getFloatExtra(C.KEY_MIN_HEIGHT_DP, -1f).takeIf { it > 0f }
        val rows = i.getIntExtra(C.KEY_ROWS, -1).takeIf { it > 0 }
        val width = i.getStringExtra(C.KEY_WIDTH)
        val reason = i.getCharSequenceExtra(C.EXTRA_REASON)?.toString()?.take(40)
        val to = if (EgGlanceState.isActive(this)) {
            GlanceSettingsModel.requested(from, GlanceHostSettings.measuredInner(), minW, minH, rows, width)
        } else {
            null
        }
        Log.i("FoldGlance", "settings: Enhanced Glance asks for a bigger Glance ($reason, ${minW}x$minH dp, rows $rows, width $width): offer $to")
        if (to == null) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        // B+ stage 3: every resize goes through the Glance size page (Now / After, Cancel / Apply),
        // then home reflows with Undo. Nothing changes here, so the result is "not yet": Enhanced
        // Glance sees the new size from GLANCE_HOST_CHANGED once the user applies it.
        if (USE_SIZE_PAGE) {
            Log.i("FoldGlance", "settings: Enhanced Glance's request opens the Glance size page with ${to.rows} rows ${to.width}")
            GlanceSizeSheetRequest.ask(to.rows, to.width, reason)
            runCatching { startActivity(GlanceSizeSheetRequest.pageIntent(this)) }
            setResult(RESULT_CANCELED, Intent().putExtra(EXTRA_OPENED_SIZE_PAGE, true))
            finish()
            return
        }
        setContent {
            LawnchairTheme(origami = true) {
                MakeBiggerDialog(
                    from = from,
                    to = to,
                    reason = reason,
                    onConfirm = {
                        val app = applicationContext
                        thread(name = "glance-size") { GlanceHostSettings.apply(app, to, reason ?: "Enhanced Glance") }
                        setResult(RESULT_OK, Intent().putExtra(C.KEY_ROWS, to.rows).putExtra(C.KEY_WIDTH, to.width))
                        finish()
                    },
                    onDismiss = {
                        setResult(RESULT_CANCELED)
                        finish()
                    },
                )
            }
        }
    }
}

/** What "Make Glance bigger" changes, in words: rows (both screens) and / or width (inner screen). */
fun makeBiggerText(context: Context, from: HostSize, to: HostSize, reason: String?): String {
    val parts = ArrayList<String>()
    if (to.rows != from.rows) parts += context.getString(R.string.glance_bigger_rows, to.rows)
    if (to.width != from.width) parts += context.getString(R.string.glance_bigger_width)
    val what = parts.joinToString("\n")
    val head = if (reason != null) context.getString(R.string.glance_bigger_needs, reason) + "\n\n" else ""
    return head + what + "\n\n" + context.getString(R.string.glance_bigger_undo)
}

/** The confirmation every bigger Glance goes through (Origami's own page and Enhanced Glance's request). */
@Composable
fun MakeBiggerDialog(from: HostSize, to: HostSize, reason: String?, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.glance_bigger_title)) },
        text = { Text(makeBiggerText(context, from, to, reason)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.glance_bigger_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.glance_bigger_not_now)) } },
    )
}
