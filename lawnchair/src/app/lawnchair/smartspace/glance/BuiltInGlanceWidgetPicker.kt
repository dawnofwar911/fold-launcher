/*
 * Copyright (C) 2027 dawnofwar911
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

package app.lawnchair.smartspace.glance

import android.content.Context
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.smartspace.glance.app.GlanceSourceMigration
import app.lawnchair.preferences2.firstCached

/**
 * Origami (Alex, 1 Jan 2027): whether the widget picker (and the long-press "Widgets" list of
 * Origami's own icon, which reads the same list) offers Origami's inherited "At a Glance"
 * AppWidget ([app.lawnchair.smartspace.SmartspaceAppWidgetProvider]).
 *
 * That widget only draws the built-in Glance, so it is offered only while Settings' Glance
 * provider is the built-in one ("lawnchair"). With Enhanced Glance (or any other provider) it is
 * left out. In "Move anywhere" it is left out too, whatever the provider, because the built-in
 * Glance widget ([GlanceWidget]) stands in for it there.
 *
 * This only filters the picker list. The AppWidget component itself is never disabled (that
 * would delete widgets already on home, and [GlanceWidget.createProviderInfo] reads its
 * provider info), so a placed At a Glance widget stays where it is.
 *
 * Pure rule in [offer] (unit tested: fold/tests, BuiltInGlanceWidgetPickerTest).
 */
object BuiltInGlanceWidgetPicker {

    /**
     * @param storedMode Settings' Glance provider as stored (SmartspaceMode.toString()).
     * @param moveAnywhere whether the Glance placement is "Move anywhere" (GlancePlacement.FREE).
     */
    @JvmStatic
    fun offer(storedMode: String, moveAnywhere: Boolean): Boolean =
        !moveAnywhere && storedMode == GlanceSourceMigration.MODE_BUILT_IN

    /** [offer] for the live settings. */
    @JvmStatic
    fun offer(context: Context): Boolean {
        val prefs = PreferenceManager2.INSTANCE.get(context)
        val mode = prefs.smartspaceMode.firstCached(prefs).toString()
        return offer(mode, GlancePlacement.isFree(context))
    }
}
