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

package app.lawnchair.theme.color

import app.lawnchair.util.OrigamiLook
import com.android.systemui.monet.Style
import dev.kdrag0n.monet.theme.ColorScheme
import dev.kdrag0n.monet.theme.ColorSwatch

/**
 * Origami's palette, from the crane icon: indigo accents (the icon's background), warm paper
 * neutrals (the crane) and a persimmon tertiary. Each part is a Material tonal palette, so light
 * and dark themes, contrast and every surface work as they do with any other accent colour.
 */
class OrigamiColorScheme : ColorScheme() {
    private val ink = MonetColorSchemeCompat(OrigamiLook.NAVY, Style.TONAL_SPOT)
    private val paper = MonetColorSchemeCompat(OrigamiLook.PAPER_SEED, Style.TONAL_SPOT)
    private val fold = MonetColorSchemeCompat(OrigamiLook.PERSIMMON, Style.TONAL_SPOT)

    override val neutral1: ColorSwatch = paper.neutral1
    override val neutral2: ColorSwatch = paper.neutral2

    override val accent1: ColorSwatch = ink.accent1
    override val accent2: ColorSwatch = ink.accent2
    override val accent3: ColorSwatch = fold.accent1
}
