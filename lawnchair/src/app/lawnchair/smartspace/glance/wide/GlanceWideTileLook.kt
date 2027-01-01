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
 *
 * Alex (1 Jan 2027, later): with Background plate off the cards have no background at all (no glass,
 * no tint), text only, exactly like the top text area; the text keeps its usual soft shadow.
 */
object GlanceWideTileLook {

    /** How a small card (and a boxed figure or chip) is backed. */
    enum class Look {
        /** No background at all: text only over the wallpaper, like the top text area (plate off). */
        NONE,

        /** A light translucent tint, no blur (plate on, frosted off; or the one frosted plate is behind). */
        TINT,

        /** The card's own frosted glass (plate and frosted on, no one plate drawn behind). */
        FROSTED,
    }

    /**
     * The look of the small cards for this screen's [plate] (Background plate), [frosted] (Frosted
     * glass) and whether the wide Glance's one plate is drawn behind ([onePlateDrawn], which is then
     * the one frosted layer, build 332). Plate off: [Look.NONE], whatever a stale Frosted value says.
     */
    @JvmStatic
    fun look(plate: Boolean, frosted: Boolean, onePlateDrawn: Boolean): Look = when {
        !plate -> Look.NONE
        frosted && !onePlateDrawn -> Look.FROSTED
        else -> Look.TINT
    }

    /** Whether each small card draws its own frosted glass ([Look.FROSTED]). */
    @JvmStatic
    fun tilesFrosted(plate: Boolean, frosted: Boolean, onePlateDrawn: Boolean): Boolean =
        look(plate, frosted, onePlateDrawn) == Look.FROSTED

    /** Whether the cards have no background at all ([Look.NONE]): Background plate off. */
    @JvmStatic
    fun bare(plate: Boolean, frosted: Boolean, onePlateDrawn: Boolean): Boolean =
        look(plate, frosted, onePlateDrawn) == Look.NONE
}
