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

package app.lawnchair.diy

import android.database.sqlite.SQLiteDatabase
import android.util.Log
import app.lawnchair.diy.HomeItemGuard.Counts
import app.lawnchair.diy.HomeItemGuard.Expect
import com.android.launcher3.LauncherSettings.Favorites

/**
 * Origami: [HomeItemGuard] on a database. Use inside the batch's own transaction:
 *
 * ```
 * db.beginTransaction()
 * try {
 *     val before = HomeItemGuardDb.count(db)
 *     ... writes ...
 *     HomeItemGuardDb.verify(db, "fine grid x1 -> x24", before, Expect.Same) // throws Refused
 *     db.setTransactionSuccessful()
 * } finally { db.endTransaction() }
 * ```
 *
 * [verify] throws [HomeItemGuard.Refused] (a RuntimeException) so the transaction ends without
 * success and SQLite rolls every write of the batch back.
 */
object HomeItemGuardDb {

    /** The rows of [table] by item type and place (one small GROUP BY). */
    @JvmStatic
    @JvmOverloads
    fun count(db: SQLiteDatabase, table: String = Favorites.TABLE_NAME): Counts {
        val m = linkedMapOf<Pair<Int, HomeItemGuard.Place>, Int>()
        db.rawQuery(
            "SELECT ${Favorites.ITEM_TYPE}, ${Favorites.CONTAINER}, COUNT(*) FROM $table " +
                "GROUP BY ${Favorites.ITEM_TYPE}, ${Favorites.CONTAINER}",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val k = c.getInt(0) to HomeItemGuard.placeOf(c.getInt(1))
                m[k] = (m[k] ?: 0) + c.getInt(2)
            }
        }
        return Counts(m)
    }

    /**
     * Counts [table] again and checks it against [before] under [expect]. Logs one line; throws
     * [HomeItemGuard.Refused] when the batch must not commit.
     */
    @JvmStatic
    @JvmOverloads
    fun verify(
        db: SQLiteDatabase,
        label: String,
        before: Counts,
        expect: Expect,
        table: String = Favorites.TABLE_NAME,
    ) {
        val verdict = HomeItemGuard.check(label, table, before, count(db, table), expect)
        if (verdict.ok) {
            Log.d(HomeItemGuard.TAG, verdict.line)
        } else {
            Log.e(HomeItemGuard.TAG, verdict.line)
            throw HomeItemGuard.Refused(verdict)
        }
    }
}
