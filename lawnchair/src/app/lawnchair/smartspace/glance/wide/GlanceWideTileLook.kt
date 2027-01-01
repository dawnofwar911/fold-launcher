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

package app.lawnchair.smartspace.glance.wide

/**
 * Origami (Alex, 1 Jan 2027): the wide At a Glance's small cards (Card + tiles, Dashboard) and
 * boxed figures follow the screen's own Glance backdrop (Glance & Feed › Glance size › Background
 * plate and Frosted glass, per screen), never the widgets' Glass & blur switch alone. Pure, unit
 * tested (GlanceWideTileLookTest).
 *
 * Before, the tiles always drew the home-backdrop glass ([app.lawnchair.theme.blur.BlurTokens.GlanceWideTileBackground])
 * unless the one plate behind the wide Glance was frosted, so with Frosted glass off they still
 * looked frosted.
 */
object GlanceWideTileLook {

    /**
     * Whether each small card draws its own frosted glass: only when the screen's backdrop is on
     * and frosted ([plate] and [frosted]) and no one plate is drawn behind the wide Glance
     * ([onePlateDrawn], which is then the one frosted layer). Otherwise the cards are a light
     * translucent tint with no blur: on the soft plate when the plate is on, plain over the
     * wallpaper when it is off.
     */
    @JvmStatic
    fun tilesFrosted(plate: Boolean, frosted: Boolean, onePlateDrawn: Boolean): Boolean =
        plate && frosted && !onePlateDrawn

    /** [GlanceWideStyle.tintOnly] for the cards: everything but their own frosted glass. */
    @JvmStatic
    fun tintOnly(plate: Boolean, frosted: Boolean, onePlateDrawn: Boolean): Boolean =
        !tilesFrosted(plate, frosted, onePlateDrawn)
}
