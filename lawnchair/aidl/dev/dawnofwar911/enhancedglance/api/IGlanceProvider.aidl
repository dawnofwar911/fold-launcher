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

package dev.dawnofwar911.enhancedglance.api;

import android.os.Bundle;
import dev.dawnofwar911.enhancedglance.api.IGlanceListener;

/**
 * Enhanced Glance launcher API, version 1. See docs/LAUNCHER_API.md.
 *
 * Copy this file and IGlanceListener.aidl into the launcher unchanged (same package): the
 * interface descriptor and the transaction codes below are the contract. Methods are only ever
 * added at the end with a new code; existing codes never change meaning.
 */
interface IGlanceProvider {
    /** The API version this app speaks (1 for this file). */
    int getVersion() = 1;

    /**
     * The ranked cards, front card first: a Bundle with "version" (int), "generation" (long) and
     * "targets" (ArrayList<Bundle>, see the schema in docs/LAUNCHER_API.md).
     */
    Bundle getTargets() = 2;

    /** Called with the new generation whenever the cards change; call getTargets() then. */
    void registerListener(IGlanceListener listener) = 3;

    void unregisterListener(IGlanceListener listener) = 4;

    /**
     * Runs a card's action in this app ("header" or "base", or the action's own id). Returns
     * false if the card or action is gone. Prefer sending the action's PendingIntent yourself.
     */
    boolean performAction(String targetId, String actionId) = 5;

    /** Asks for a fresh render from caches (the launcher came into view, the screen turned on). */
    void requestUpdate() = 6;
}
