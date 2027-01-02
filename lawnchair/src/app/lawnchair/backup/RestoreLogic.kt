package app.lawnchair.backup

import kotlin.math.ceil

/**
 * Origami: the pure decisions behind restoring a backup (or importing a layout) without losing
 * the user's widgets, folders and per-screen settings. Kept free of Android classes so the JVM
 * unit tests (fold/tests) cover them; [LawnchairBackup], [SafetyBackups], [InAppRestore] and
 * Launcher3's restore and grid migration call them.
 */
object RestoreLogic {

    const val WORKSPACE_COLUMNS_PREF = "pref_workspaceColumns"
    const val WORKSPACE_ROWS_PREF = "pref_workspaceRows"
    const val HOTSEAT_COLUMNS_PREF = "pref_hotseatColumns"

    /** Suffix of the inner screen's copy of a per-screen key (ScreenScope.INNER_SUFFIX). */
    const val INNER_SUFFIX = "__inner"

    /** The per-screen switch (ScreenScope.KEY_ENABLED). */
    const val PER_SCREEN_KEY = "pref_foldPerScreenSettings"

    /** Separate layouts' settings file in shared_prefs (SeparateLayouts.PREFS + ".xml"). */
    const val SEPARATE_LAYOUTS_FILE = "origami_separate_layouts.xml"

    /** Its switch (SeparateLayouts.KEY_ON): true = separate home screens on. */
    const val SEPARATE_LAYOUTS_KEY_ON = "separate_layouts_on"

    /**
     * Whether a restore writes the separate-layouts switch off: it restores a layout database
     * ([stagedLauncherDb]) from a backup without the separate-layouts file (made before separate
     * layouts existed). That home was the same on both screens, so it comes back that way rather
     * than keeping this phone's switch over a database with no inner layout. A backup with the
     * file restores its own switch and inner grid; one without a layout keeps this phone's.
     */
    @JvmStatic
    fun separateLayoutsOffForRestore(stagedSeparateFile: Boolean, stagedLauncherDb: Boolean): Boolean =
        stagedLauncherDb && !stagedSeparateFile

    private val DB_FILE = Regex("""launcher_(\d+)_(\d+)_(\d+)\.db""")

    /**
     * The rows, columns and dock size a layout database is named for ("launcher_7_5_5.db" is
     * 7 rows, 5 columns, 5 dock icons; see DeviceProfileOverrides.DBGridInfo.dbFile), or null.
     */
    @JvmStatic
    fun gridOfDbFile(dbFile: String?): Triple<Int, Int, Int>? {
        val m = DB_FILE.matchEntire(dbFile ?: return null) ?: return null
        val (rows, columns, hotseat) = m.destructured
        return Triple(rows.toInt(), columns.toInt(), hotseat.toInt()).takeIf { it.first > 0 && it.second > 0 && it.third > 0 }
    }

    /**
     * The grid preferences a restore must add so the visible grid matches the restored database.
     *
     * The backup's own preferences win: a key it already has is never replaced. Only keys missing
     * from it (older Lawnchair backups leave out values equal to the default) are filled in, from
     * the database name the backup was taken with, else from its grid size. On a foldable the grid
     * state's dock count is the database's dock icon count for the two-panel layout (6 on the Fold),
     * not the dock size setting (5): writing it as the setting renamed the layout database
     * (launcher_7_5_5.db -> launcher_7_5_6.db), which started a grid migration into an empty
     * database after every restore.
     */
    @JvmStatic
    fun gridPrefsToAdd(
        dbFile: String?,
        gridSize: String?,
        hotseatCount: Int,
        keysInBackup: Set<String>,
    ): Map<String, Int> {
        val fromName = gridOfDbFile(dbFile)
        val wanted = if (fromName != null) {
            mapOf(
                WORKSPACE_ROWS_PREF to fromName.first,
                WORKSPACE_COLUMNS_PREF to fromName.second,
                HOTSEAT_COLUMNS_PREF to fromName.third,
            )
        } else {
            val dims = gridSize.orEmpty().split(',')
            val columns = dims.getOrNull(0)?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: return emptyMap()
            val rows = dims.getOrNull(1)?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: return emptyMap()
            buildMap {
                put(WORKSPACE_COLUMNS_PREF, columns)
                put(WORKSPACE_ROWS_PREF, rows)
                hotseatCount.takeIf { it > 0 }?.let { put(HOTSEAT_COLUMNS_PREF, it) }
            }
        }
        return wanted.filterKeys { it !in keysInBackup }
    }

    /**
     * A widget's minimum span in whole cells. With the DIY fine grid on, Launcher3 measures a
     * widget's minimum size in sub-cells ([multiplier] per cell), while a grid migration works in
     * whole cells: a 2 x 3 minimum became 16 x 24 "cells", larger than the 5 x 7 grid, and the
     * migration deleted the widget.
     */
    @JvmStatic
    fun minSpanInCells(minSpan: Int, multiplier: Int): Int {
        if (minSpan <= 0) return minSpan
        val m = multiplier.coerceAtLeast(1)
        return ceil(minSpan / m.toDouble()).toInt().coerceAtLeast(1)
    }

    /**
     * A grid migration never deletes a widget for being larger than the grid: it is placed at the
     * largest size the grid allows instead (the user can resize it).
     */
    @JvmStatic
    fun minSpanThatFits(minSpan: Int, gridSize: Int): Int = minSpan.coerceIn(1, gridSize.coerceAtLeast(1))

    /** A widget row of a restored layout database. */
    data class WidgetRow(val rowId: Int, val appWidgetId: Int, val provider: String?, val profileId: Long)

    /** What the system says about one of the launcher's widget ids now. */
    data class BoundWidget(val provider: String, val profileId: Long)

    /**
     * Rows of a restored layout whose widget id is still the launcher's and still shows the same
     * widget (same provider and profile): restored on the phone they were backed up on, those keep
     * their id and with it the widget app's own settings for it (a countdown's race, a clock's
     * style, an album). Launcher3's restore assumes a new phone and gives every widget a new id,
     * which most widget apps treat as a new, unconfigured widget. Each id is kept for one row only.
     */
    @JvmStatic
    fun rowsKeepingTheirWidgetId(rows: List<WidgetRow>, bound: Map<Int, BoundWidget>): Set<Int> {
        val used = HashSet<Int>()
        val keep = LinkedHashSet<Int>()
        for (row in rows) {
            if (row.appWidgetId <= 0) continue
            val live = bound[row.appWidgetId] ?: continue
            val provider = row.provider ?: continue
            if (!sameComponent(live.provider, provider) || live.profileId != row.profileId) continue
            if (!used.add(row.appWidgetId)) continue
            keep += row.rowId
        }
        return keep
    }

    /** "pkg/.Cls" and "pkg/pkg.Cls" name the same component. */
    @JvmStatic
    fun sameComponent(a: String, b: String): Boolean = normalizeComponent(a) == normalizeComponent(b)

    private fun normalizeComponent(c: String): String {
        val slash = c.indexOf('/')
        if (slash <= 0) return c
        val pkg = c.substring(0, slash)
        val cls = c.substring(slash + 1)
        return pkg + "/" + if (cls.startsWith(".")) pkg + cls else cls
    }

    /**
     * Profiles of a restored layout that are still on this phone. Launcher3's restore only maps a
     * work profile through the system backup's "ancestral" serial numbers, which an in-app restore
     * doesn't have, so it deleted every work app (Alex's Work folder emptied and was removed). For
     * a restore started in Origami, a profile serial that still exists on this phone is kept as is.
     */
    @JvmStatic
    fun localProfileFor(oldSerial: Long, localSerials: Collection<Long>): Long? =
        oldSerial.takeIf { it in localSerials }

    // ---- Per-screen settings in the preferences DataStore (preferences.preferences_pb) ----

    /**
     * The entries of a DataStore preferences file (a PreferenceMap message: repeated field 1,
     * each a map entry with the key in field 1) whose key matches [keep], as raw bytes that can be
     * appended to another preferences file (protobuf merges repeated map entries, later wins).
     */
    @JvmStatic
    fun pbEntries(file: ByteArray, keep: (String) -> Boolean): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        forEachPbEntry(file) { key, start, end ->
            if (keep(key)) out.write(file, start, end - start)
        }
        return out.toByteArray()
    }

    /** The keys in a DataStore preferences file. */
    @JvmStatic
    fun pbKeys(file: ByteArray): List<String> {
        val keys = ArrayList<String>()
        forEachPbEntry(file) { key, _, _ -> keys += key }
        return keys
    }

    /** Calls [action] with each entry's key and the byte range of the whole field (tag included). */
    private fun forEachPbEntry(file: ByteArray, action: (key: String, start: Int, end: Int) -> Unit) {
        var pos = 0
        while (pos < file.size) {
            val fieldStart = pos
            val (tag, afterTag) = readVarint(file, pos)
            val fieldNumber = (tag ushr 3).toInt()
            val wireType = (tag and 7L).toInt()
            pos = afterTag
            when (wireType) {
                0 -> pos = readVarint(file, pos).second
                1 -> pos += 8
                5 -> pos += 4
                2 -> {
                    val (len, afterLen) = readVarint(file, pos)
                    val bodyStart = afterLen
                    val bodyEnd = bodyStart + len.toInt()
                    require(len >= 0 && bodyEnd <= file.size) { "truncated preferences file" }
                    if (fieldNumber == 1) {
                        entryKey(file, bodyStart, bodyEnd)?.let { action(it, fieldStart, bodyEnd) }
                    }
                    pos = bodyEnd
                }
                else -> throw IllegalArgumentException("unexpected wire type $wireType")
            }
        }
    }

    private fun entryKey(file: ByteArray, start: Int, end: Int): String? {
        var pos = start
        while (pos < end) {
            val (tag, afterTag) = readVarint(file, pos)
            pos = afterTag
            val wireType = (tag and 7L).toInt()
            when (wireType) {
                0 -> pos = readVarint(file, pos).second
                1 -> pos += 8
                5 -> pos += 4
                2 -> {
                    val (len, afterLen) = readVarint(file, pos)
                    if ((tag ushr 3).toInt() == 1) {
                        return String(file, afterLen, len.toInt(), Charsets.UTF_8)
                    }
                    pos = afterLen + len.toInt()
                }
                else -> return null
            }
        }
        return null
    }

    private fun readVarint(buf: ByteArray, start: Int): Pair<Long, Int> {
        var result = 0L
        var shift = 0
        var pos = start
        while (true) {
            require(pos < buf.size && shift < 64) { "bad varint" }
            val b = buf[pos++].toInt() and 0xff
            result = result or ((b and 0x7f).toLong() shl shift)
            if (b and 0x80 == 0) return result to pos
            shift += 7
        }
    }

    /** Whether any of [keys] is an inner-screen copy of a per-screen setting. */
    @JvmStatic
    fun hasInnerKeys(keys: Collection<String>): Boolean = keys.any { it.endsWith(INNER_SUFFIX) }

    /**
     * Whether a restore keeps this phone's inner-screen settings: the backup has none (made before
     * separate settings for the cover and inner screen, or with them off) while they are on here.
     * Restoring such a backup used to switch them off and drop the inner screen's values.
     */
    @JvmStatic
    fun keepCurrentPerScreen(backupKeys: Collection<String>, currentPerScreenOn: Boolean): Boolean =
        currentPerScreenOn && !hasInnerKeys(backupKeys)

    // ---- Safety backups ----

    const val SAFETY_PREFIX = "Origami_Safety_"
    const val SAFETY_SUFFIX = ".origamibackup"
    const val SAFETY_KEEP = 3

    /** Which safety backups to delete so the newest [keep] stay (names sort by time). */
    @JvmStatic
    fun safetyBackupsToDelete(names: List<String>, keep: Int = SAFETY_KEEP): List<String> =
        names.filter { it.startsWith(SAFETY_PREFIX) && it.endsWith(SAFETY_SUFFIX) }
            .sortedDescending()
            .drop(keep.coerceAtLeast(0))

    /**
     * Widget ids a safety backup refers to are kept alive (not deleted as "ghost" widgets) for this
     * long, so undoing the restore gives the widgets back with their settings.
     */
    const val RESERVE_MS = 14L * 24 * 60 * 60 * 1000

    @JvmStatic
    fun encodeReserved(ids: Collection<Int>, at: Long): String = "$at:" + ids.distinct().sorted().joinToString(",")

    /** The reserved widget ids in [encoded], or none once they are older than [RESERVE_MS]. */
    @JvmStatic
    fun decodeReserved(encoded: String?, now: Long): Set<Int> {
        if (encoded.isNullOrEmpty()) return emptySet()
        val colon = encoded.indexOf(':')
        if (colon < 0) return emptySet()
        val at = encoded.substring(0, colon).toLongOrNull() ?: return emptySet()
        if (now - at > RESERVE_MS || now < at - RESERVE_MS) return emptySet()
        return encoded.substring(colon + 1).split(',').mapNotNull { it.trim().toIntOrNull() }.filter { it > 0 }.toSet()
    }
}
