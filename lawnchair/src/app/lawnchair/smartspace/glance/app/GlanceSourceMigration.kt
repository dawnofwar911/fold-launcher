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

package app.lawnchair.smartspace.glance.app

/**
 * Origami: the pure rules for the At a Glance provider once Origami's own Glance sources were
 * removed (Enhanced Glance is the only extended Glance; "Built-in" is upstream Lawnchair's stock
 * sources). No Android types, so it is unit tested (fold/parity/test, OrigamiLogicTest).
 */
object GlanceSourceMigration {
    /** SmartspaceMode.toString() of the built-in provider (upstream "lawnchair", shown as "Built-in"). */
    const val MODE_BUILT_IN = "lawnchair"

    /** SmartspaceMode.toString() of the Enhanced Glance provider. */
    const val MODE_ENHANCED_GLANCE = "enhanced_glance_app"

    /**
     * Whether to choose Enhanced Glance by itself (once): only when it is usable (installed, signed
     * by a pinned key, API v1+) and the user is on the built-in provider, which was Origami's own
     * Glance before. Google, Google Search, Smartspacer and an existing Enhanced Glance choice stay.
     */
    fun shouldAutoSelect(storedMode: String, appUsable: Boolean): Boolean =
        appUsable && storedMode == MODE_BUILT_IN

    /**
     * Whether the built-in (stock) cards are drawn in place of Enhanced Glance: it is chosen but
     * not usable (uninstalled, untrusted, too old), or usable but not supplying cards (no
     * permission, failed, silent).
     */
    fun fallsBackToBuiltIn(storedMode: String, appUsable: Boolean, appSupplyingCards: Boolean): Boolean =
        storedMode == MODE_ENHANCED_GLANCE && (!appUsable || !appSupplyingCards)

    /**
     * Whether the built-in Glance's content settings (What to show, Date & time) apply, so
     * Settings shows them: the built-in provider is chosen, or Enhanced Glance is chosen but its
     * cards aren't there and the built-in (stock) cards are drawn in their place. While Enhanced
     * Glance supplies the cards its own settings decide what they show, and any other provider
     * (Google, Smartspacer) draws its own.
     */
    fun builtInContentApplies(storedMode: String, appSupplyingCards: Boolean): Boolean =
        storedMode == MODE_BUILT_IN || (storedMode == MODE_ENHANCED_GLANCE && !appSupplyingCards)
}
