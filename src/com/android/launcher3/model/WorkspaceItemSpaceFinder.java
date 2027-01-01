/*
 * Copyright (C) 2022 The Android Open Source Project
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
package com.android.launcher3.model;

import static com.android.launcher3.WorkspaceLayoutManager.FIRST_SCREEN_ID;

import android.content.Context;
import android.util.LongSparseArray;

import app.lawnchair.preferences2.PreferenceManager2;
import com.android.launcher3.BuildConfig;
import com.android.launcher3.BuildConfigs;
import com.android.launcher3.InvariantDeviceProfile;
import com.android.launcher3.LauncherModel;
import com.android.launcher3.LauncherSettings;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.util.GridOccupancy;
import com.android.launcher3.util.IntArray;
import com.android.launcher3.util.IntSet;

import app.lawnchair.preferences2.PreferenceCacheExtensionsKt;
import app.lawnchair.preferences2.PreferenceManager2;
import app.lawnchair.smartspace.glance.GlancePlacement;
import java.util.ArrayList;

import javax.inject.Inject;

/**
 * Utility class to help find space for new workspace items
 */
public class WorkspaceItemSpaceFinder {

    private BgDataModel mDataModel;
    private InvariantDeviceProfile mIDP;
    private LauncherModel mModel;

    @Inject
    public WorkspaceItemSpaceFinder(
            BgDataModel dataModel, InvariantDeviceProfile idp, LauncherModel model) {
        mDataModel = dataModel;
        mIDP = idp;
        mModel = model;
    }

    /**
     * Find a position on the screen for the given size or adds a new screen.
     *
     * @return screenId and the coordinates for the item in an int array of size 3.
     */
    public int[] findSpaceForItem(IntArray workspaceScreens, IntArray addedWorkspaceScreensFinal,
            ArrayList<ItemInfo> addItemsFinal, int spanX, int spanY, Context context) {
        return findSpaceForItem(workspaceScreens, addedWorkspaceScreensFinal, addItemsFinal,
                spanX, spanY, context, app.lawnchair.layouts.HomeLayouts.COVER);
    }

    /**
     * Origami: {@link #findSpaceForItem} on the pages of {@code layout} (separate layouts, M2):
     * only that layout's items, grid, Glance rows and page ids count. With "Same home screen"
     * on, {@code layout} is ignored and this is exactly the search above.
     */
    public int[] findSpaceForItem(IntArray workspaceScreens, IntArray addedWorkspaceScreensFinal,
            ArrayList<ItemInfo> addItemsFinal, int spanX, int spanY, Context context,
            int layout) {
        final boolean separate = app.lawnchair.layouts.SeparateLayouts.isOn(context);
        final int[] grid = separate
                ? app.lawnchair.layouts.SeparateLayouts.gridForLayout(context, mIDP, layout)
                : new int[]{mIDP.numColumns, mIDP.numRows};
        LongSparseArray<ArrayList<ItemInfo>> screenItems = new LongSparseArray<>();

        // Use sBgItemsIdMap as all the items are already loaded.
        synchronized (mDataModel) {
            for (ItemInfo info : mDataModel.itemsIdMap) {
                if (info.container == LauncherSettings.Favorites.CONTAINER_DESKTOP
                        && app.lawnchair.layouts.LayoutBindSet.shows(separate, layout,
                                info.layout)) {
                    ArrayList<ItemInfo> items = screenItems.get(info.screenId);
                    if (items == null) {
                        items = new ArrayList<>();
                        screenItems.put(info.screenId, items);
                    }
                    items.add(info);
                }
            }
        }

        // Add items that are due to be added to the database from AddWorkspaceItemsTask#execute.
        for (ItemInfo info : addItemsFinal) {
            if (info.container == LauncherSettings.Favorites.CONTAINER_DESKTOP
                    && app.lawnchair.layouts.LayoutBindSet.shows(separate, layout, info.layout)) {
                ArrayList<ItemInfo> items = screenItems.get(info.screenId);
                if (items == null) {
                    items = new ArrayList<>();
                    screenItems.put(info.screenId, items);
                }
                items.add(info);
            }
        }

        // Find appropriate space for the item.
        int screenId = 0;
        int[] coordinates = new int[2];
        boolean found = false;

        // Fold: the Glance's rows stay free: the first page's while it is pinned, row 0 of each
        // page with the Glance on every page. Origami (1 Jan 2027, Alex): page 0 is searched too,
        // below the Glance, so the first app lands at the far left of the row under it
        // (InstallPlacement; Launcher3 skipped page 0 while the Glance was pinned).
        final boolean skipFirst = app.lawnchair.layouts.InstallPlacement.skipsFirstPage(
                GlancePlacement.isPinned(context));
        final int multiplier = Math.max(1, mIDP.foldGridMultiplier);
        // Origami (1 Jan 2027): the rows this layout keeps for the Glance (per screen, GlanceHeightSplit)
        int reserveTopRow = GlancePlacement.isOnEveryPage(context)
                ? GlancePlacement.layoutRows(context,
                        separate ? layout : app.lawnchair.layouts.HomeLayouts.COVER) * multiplier
                : 0; // Fold: Glance height in rows (DIY fine grid sub-cells)
        final int everyPageRows = reserveTopRow;
        final int[] foundXy = new int[2];
        Integer page = app.lawnchair.layouts.InstallPlacement.firstPageWithRoom(
                workspaceScreens.toArray(), skipFirst, FIRST_SCREEN_ID, candidate -> {
                    // Origami: each page's own Glance rows (a full-width Glance keeps the second page's)
                    int reserveHere = app.lawnchair.layouts.InstallPlacement.reservedRows(
                            everyPageRows, (separate
                                    ? app.lawnchair.layouts.SeparateLayouts.glanceReservedRows(
                                            context, layout, candidate)
                                    : GlancePlacement.reservedRows(context, candidate))
                                    * multiplier);
                    return findNextAvailableIconSpaceInScreen(screenItems.get(candidate),
                            foundXy, spanX, spanY, reserveHere, grid);
                });
        if (page != null) {
            // We found a space for it
            found = true;
            screenId = page;
            coordinates[0] = foundXy[0];
            coordinates[1] = foundXy[1];
        }
        if (separate) {
            android.util.Log.d(app.lawnchair.layouts.LayoutEditRules.TAG, "install queue: searched "
                    + workspaceScreens.size() + " pages of the "
                    + app.lawnchair.layouts.HomeLayouts.name(layout) + " layout (grid "
                    + grid[0] + "x" + grid[1] + (skipFirst ? ", page 0 skipped" : "") + "): "
                    + (found ? "room on page " + screenId : "no room, adding a page"));
        }

        if (!found) {
            // Still no position found. Add a new screen to the end.
            screenId = separate
                    ? mModel.getModelDbController().getNewScreenId(layout)
                    : mModel.getModelDbController().getNewScreenId();

            // Save the screen id for binding in the workspace
            workspaceScreens.add(screenId);
            addedWorkspaceScreensFinal.add(screenId);

            // If we still can't find an empty space, then God help us all!!!
            if (!findNextAvailableIconSpaceInScreen(
                    screenItems.get(screenId), coordinates, spanX, spanY, reserveTopRow, grid)) {
                throw new RuntimeException("Can't find space to add the item");
            }
        }
        return new int[]{screenId, coordinates[0], coordinates[1]};
    }

    private boolean findNextAvailableIconSpaceInScreen(
            ArrayList<ItemInfo> occupiedPos, int[] xy, int spanX, int spanY,
            int reserveTopRow, int[] grid) {
        // Origami: the layout's grid (inv's while the layouts are shared)
        GridOccupancy occupied = new GridOccupancy(grid[0], grid[1]);
        if (occupiedPos != null) {
            for (ItemInfo r : occupiedPos) {
                occupied.markCells(r, true); // the "Move anywhere" Glance widget's cells too
            }
        }
        // Fold: Glance rows taken; DIY fine grid, cell-aligned spots first
        return app.lawnchair.layouts.InstallPlacement.findCellOnPage(occupied, reserveTopRow,
                spanX, spanY, mIDP.foldGridMultiplier, xy);
    }
}
