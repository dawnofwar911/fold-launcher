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

package app.lawnchair

/**
 * Origami: the folder grid (Folders › columns × rows) on each of the grid's display sizes. Pure
 * Kotlin, unit tested (FoldRecreateTest).
 *
 * The cover's value goes to the phone indices ([defaultIndex], [landscapeIndex]) and the inner
 * screen's to the two-panel ones. Before 31 Dec 2026 a value equal to the grid's phone default
 * left the other indices as the grid file defines them, so a grid with its own two-panel folder
 * size ignored an inner choice that happened to equal the phone default (AI review item 3). The
 * folder sliders show the phone default as every screen's default, so each index now takes the
 * value its screen's slider shows. With the grids Origami ships every index has the same folder
 * size, so nothing on screen changes.
 */
object FoldFolderGrid {

    /**
     * Writes [cover] (rows, columns) to [defaultIndex] and [landscapeIndex], [inner] to
     * [twoPanelIndices]; indices past the arrays are skipped.
     */
    @JvmStatic
    fun apply(
        rows: IntArray,
        columns: IntArray,
        cover: IntArray,
        inner: IntArray,
        defaultIndex: Int,
        landscapeIndex: Int,
        twoPanelIndices: IntArray,
    ) {
        fun put(index: Int, value: IntArray) {
            if (index < 0 || index >= rows.size || index >= columns.size) return
            rows[index] = value[0]
            columns[index] = value[1]
        }
        put(defaultIndex, cover)
        put(landscapeIndex, cover)
        for (index in twoPanelIndices) put(index, inner)
    }
}
