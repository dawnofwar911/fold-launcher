package app.lawnchair.backup

import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import android.util.Xml
import android.widget.Toast
import androidx.core.graphics.drawable.toBitmap
import app.lawnchair.LawnchairProto.BackupInfo
import app.lawnchair.data.AppDatabase
import app.lawnchair.util.hasFlag
import app.lawnchair.util.scaleDownTo
import app.lawnchair.util.scaleDownToDisplaySize
import app.lawnchair.wallpaper.WallpaperColorsCompat
import app.lawnchair.wallpaper.WallpaperManagerCompat
import com.android.launcher3.BuildConfig
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherFiles
import com.android.launcher3.LauncherSettings
import com.android.launcher3.R
import com.android.launcher3.model.DeviceGridState
import com.android.launcher3.model.ModelDbController
import com.android.launcher3.provider.RestoreDbTask
import com.google.protobuf.Timestamp
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlSerializer

class LawnchairBackup(
    private val context: Context,
    private val uri: Uri,
) {
    lateinit var info: BackupInfo
    var screenshot: Bitmap? = null
    var wallpaper: Bitmap? = null

    /**
     * Origami: a small still of the wallpaper for the preview only, saved when the wallpaper itself
     * couldn't be (a live wallpaper, no access). Never restored.
     */
    var previewWallpaper: Bitmap? = null

    suspend fun readInfoAndPreview() {
        var tmpScreenshot: Bitmap? = null
        var tmpWallpaper: Bitmap? = null
        var tmpPreviewWallpaper: Bitmap? = null
        readZip(
            mapOf(
                INFO_FILE_NAME to { info = BackupInfo.newBuilder().mergeFrom(it).build() },
                SCREENSHOT_FILE_NAME to { tmpScreenshot = BitmapFactory.decodeStream(it) },
                WALLPAPER_FILE_NAME to { tmpWallpaper = BitmapFactory.decodeStream(it) },
                PREVIEW_WALLPAPER_FILE_NAME to { tmpPreviewWallpaper = BitmapFactory.decodeStream(it) },
            ),
        )
        val size = max(info.previewWidth, info.previewHeight).coerceAtMost(4000)
        screenshot = tmpScreenshot?.scaleDownTo(size)
        wallpaper = tmpWallpaper?.scaleDownToDisplaySize(context)
        previewWallpaper = tmpPreviewWallpaper
    }

    /** Origami: copies the entries named [names] into [dir]; returns the names it found. */
    suspend fun extract(names: Set<String>, dir: File): Set<String> = extractZip(context, uri, names, dir)

    /**
     * Restores the selected contents; the caller then restarts the app.
     *
     * The layout and settings are only staged here. [applyPendingRestore] moves them into place
     * when the app next starts, before anything has read them, like Launcher3's own restore: this
     * process holds them in memory (SharedPreferences, DataStore, open databases) and would write
     * that state back over files restored underneath it, losing e.g. the backup's grid size.
     */
    suspend fun restore(selectedContents: Int) {
        val handlers = mutableMapOf<String, suspend (InputStream) -> Unit>()
        val contents = selectedContents and info.contents
        val stageLayout = contents.hasFlag(INCLUDE_LAYOUT_AND_SETTINGS)
        // Origami: a safety backup of what's about to be replaced, so the restore can be undone
        // (Backup & restore > Undo last restore)
        if (contents != 0) {
            SafetyBackups.take(context, SafetyBackups.REASON_RESTORE, includeWallpaper = contents.hasFlag(INCLUDE_WALLPAPER))
        }
        val stagingDir = pendingRestoreDir(context)
        if (stageLayout) {
            withContext(Dispatchers.IO) {
                stagingDir.deleteRecursively()
                stagingDir.mkdirs()
            }
            getFiles(context, forRestore = true).keys.forEach { name ->
                handlers[name] = { input ->
                    File(stagingDir, name).outputStream().use { out -> input.copyTo(out) }
                }
            }
        }
        if (contents.hasFlag(INCLUDE_WALLPAPER)) {
            handlers[WALLPAPER_FILE_NAME] = {
                val wallpaperManager = WallpaperManager.getInstance(context)
                wallpaperManager.setBitmap(BitmapFactory.decodeStream(it))
            }
        }
        readZip(handlers)
        if (stageLayout) {
            withContext(Dispatchers.IO) {
                File(stagingDir, INFO_FILE_NAME).outputStream().use { info.writeTo(it) }
                // Written last, so only a completely staged restore is ever applied.
                // The marker holds an ID for this restore, see rollBackSwap.
                File(stagingDir, PENDING_RESTORE_READY_FILE_NAME).writeText(UUID.randomUUID().toString())
            }
        }
    }

    private suspend fun readZip(handlers: Map<String, suspend (InputStream) -> Unit>) {
        withContext(Dispatchers.IO) {
            val pfd = context.contentResolver.openFileDescriptor(uri, "r")!!
            pfd.use {
                FileInputStream(it.fileDescriptor).use { inStream ->
                    ZipInputStream(inStream).use { zipIs ->
                        var entry: ZipEntry?
                        while (true) {
                            entry = zipIs.nextEntry
                            if (entry == null) break
                            handlers[entry.name]?.invoke(zipIs)
                        }
                    }
                }
            }
        }
    }

    companion object {
        private const val BACKUP_VERSION = 1
        private const val PREFS_FILE_NAME = "${LauncherFiles.SHARED_PREFERENCES_KEY}.xml"
        private const val PREFS_DB_FILE_NAME = "preferences"
        private const val PREFS_DATASTORE_FILE_NAME = "preferences.preferences_pb"
        private const val FOLDER_STYLE_FILE_NAME = "${app.lawnchair.folderstyle.FoldFolderStyle.PREFS_FILE}.xml"

        // Origami: DIY Home's precision, Snap and Grid, and where the Glance was last placed (its
        // record of what the layout database holds); backups without them keep the current ones
        private const val DIY_MODE_FILE_NAME = "fold_diy_mode.xml"
        private const val GLANCE_PLACEMENT_FILE_NAME = "fold_glance_placement.xml"

        // Origami: separate layouts (M3): the "Same home screen on both screens" switch and the
        // inner grid (SeparateLayouts.PREFS). A backup without it (from before separate layouts)
        // restores to the same home screen on both screens, see separateLayoutsOff.
        const val SEPARATE_LAYOUTS_FILE_NAME = RestoreLogic.SEPARATE_LAYOUTS_FILE

        const val INFO_FILE_NAME = "info.pb"
        const val WALLPAPER_FILE_NAME = "wallpaper.png"
        const val SCREENSHOT_FILE_NAME = "screenshot.png"

        // Origami: preview-only wallpaper still (see previewWallpaper)
        const val PREVIEW_WALLPAPER_FILE_NAME = "preview_wallpaper.jpg"
        private const val PREVIEW_WALLPAPER_HEIGHT = 960
        const val LAUNCHER_DB_FILE_NAME = "launcher.db"
        const val RESTORED_DB_FILE_NAME = "restored.db"

        private const val TAG = "LawnchairBackup"
        private const val PENDING_RESTORE_DIR_NAME = "pending_restore"
        private const val PENDING_RESTORE_READY_FILE_NAME = "ready"
        private const val PENDING_RESTORE_FINISH_FILE_NAME = "pending_restore_finish.pb"
        private const val RESTORING_SUFFIX = ".restoring"
        private const val STARTED_SUFFIX = ".started"
        private const val FINISH_DONE = "done"
        private const val SWAP_DIR_NAME = "restore_swap"
        private const val SWAP_MOVED_FILE_NAME = "moved"
        private const val SWAP_COMMITTED_FILE_NAME = "committed"
        private const val SWAP_REPLACED_FILE_NAME = "replaced"
        private const val SWAP_STAGING_ID_FILE_NAME = "staging_id"
        private const val SWAP_RETRY_FILE_NAME = "retry"
        private const val SWAP_RETURNED_FILE_NAME = "returned"
        private val SQLITE_SIDE_FILE_SUFFIXES = listOf("-journal", "-wal", "-shm")

        // ModelDbController's record that it created an empty launcher database.
        private const val EMPTY_DATABASE_FLAG = "EMPTY_DATABASE_CREATED"

        const val INCLUDE_LAYOUT_AND_SETTINGS = 1 shl 0
        const val INCLUDE_WALLPAPER = 1 shl 1

        const val MIME_TYPE = "application/zip"

        /** Origami: copies the entries of the zip at [uri] named [names] into [dir]; returns those found. */
        suspend fun extractZip(context: Context, uri: Uri, names: Set<String>, dir: File): Set<String> = withContext(Dispatchers.IO) {
            val found = HashSet<String>()
            dir.mkdirs()
            context.contentResolver.openFileDescriptor(uri, "r")!!.use { pfd ->
                FileInputStream(pfd.fileDescriptor).use { inStream ->
                    ZipInputStream(inStream).use { zipIs ->
                        while (true) {
                            val entry = zipIs.nextEntry ?: break
                            val name = entry.name
                            // Only plain names; never a path out of [dir]
                            if (name !in names || name.contains('/') || name.contains("..")) continue
                            File(dir, name).outputStream().use { out -> zipIs.copyTo(out) }
                            found += name
                        }
                    }
                }
            }
            found
        }

        /** Origami: the preview still of the wallpaper, as small JPEG bytes, or null. */
        private fun previewWallpaperJpeg(context: Context): ByteArray? = runCatching {
            val access = app.lawnchair.util.FileAccessManager.getInstance(context).wallpaperAccessState.value ==
                app.lawnchair.util.FileAccessState.Full
            val drawable = app.lawnchair.wallpaper.PreviewWallpaper.load(context, access).drawable ?: return@runCatching null
            val w = drawable.intrinsicWidth
            val h = drawable.intrinsicHeight
            val outH = PREVIEW_WALLPAPER_HEIGHT
            val outW = if (w > 0 && h > 0) (outH * w.toFloat() / h).toInt().coerceIn(1, outH * 2) else outH / 2
            val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bitmap)
            drawable.setBounds(0, 0, outW, outH)
            drawable.draw(canvas)
            java.io.ByteArrayOutputStream().use { bytes ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 80, bytes)
                bitmap.recycle()
                bytes.toByteArray()
            }
        }.onFailure { Log.w(TAG, "No preview wallpaper for the backup", it) }.getOrNull()
        val EXTRA_MIME_TYPES = arrayOf(MIME_TYPE, "application/x-zip", "application/octet-stream")

        val contentOptions = listOf(
            INCLUDE_LAYOUT_AND_SETTINGS to R.string.backup_content_layout_and_settings,
            INCLUDE_WALLPAPER to R.string.backup_content_wallpaper,
        )

        // Origami: new backups end in .origamibackup; old .lawnchairbackup files still restore
        // (see BackupFileNames).
        fun generateBackupFileName(): String = BackupFileNames.generate()

        fun getFiles(context: Context, forRestore: Boolean): Map<String, File> {
            return mapOf(
                LAUNCHER_DB_FILE_NAME to launcherDbFile(context, forRestore),
                PREFS_FILE_NAME to prefsFile(context),
                PREFS_DB_FILE_NAME to prefsDbFile(context),
                PREFS_DATASTORE_FILE_NAME to prefsDataStoreFile(context),
                // Fold: Folder style (both screens' values when separate settings per screen
                // are on; the inner screen's copies of the other settings are in the two files
                // above). A backup without it restores the rest and keeps the current one.
                FOLDER_STYLE_FILE_NAME to folderStyleFile(context),
                DIY_MODE_FILE_NAME to sharedPrefsFile(context, DIY_MODE_FILE_NAME),
                GLANCE_PLACEMENT_FILE_NAME to sharedPrefsFile(context, GLANCE_PLACEMENT_FILE_NAME),
                SEPARATE_LAYOUTS_FILE_NAME to sharedPrefsFile(context, SEPARATE_LAYOUTS_FILE_NAME),
            )
        }

        /**
         * Origami: writes [destination] as the separate-layouts settings file with the switch off
         * ("Same home screen on both screens"), keeping every other value of [current] (the inner
         * grid) when there is one. Used when a restored layout comes from a backup without the
         * file: that home was the same on both screens, and it has no inner layout to show.
         */
        @JvmStatic
        fun separateLayoutsOff(current: File?, destination: File) {
            rewritePreferences(current?.takeIf { it.exists() }, destination, { it == RestoreLogic.SEPARATE_LAYOUTS_KEY_ON }) {
                startTag(null, "boolean")
                attribute(null, "name", RestoreLogic.SEPARATE_LAYOUTS_KEY_ON)
                attribute(null, "value", "false")
                endTag(null, "boolean")
            }
        }

        /**
         * Moves a restore staged by [restore] into place. Call it when the app starts, before
         * anything reads the launcher's settings or databases, then call [finishPendingRestore]
         * once the app is set up.
         *
         * It's all or nothing. Nothing is replaced unless the staged layout database opens and
         * every staged file was first copied next to its destination. The current files are then
         * moved aside, the copies renamed into place, and the moved files deleted only once that
         * is done and recorded. A failure puts the current files back; so does the next start
         * after a process that ended part way (see [rollBackSwap]), which then applies the staged
         * files again.
         */
        fun applyPendingRestore(context: Context) {
            // Leave a staged restore for later while files from an earlier swap aren't all back.
            val swapSettled = try {
                rollBackSwap(context)
            } catch (t: Throwable) {
                Log.e(TAG, "Couldn't settle an earlier restore; trying again on the next start", t)
                false
            }
            if (!swapSettled) return
            val stagingDir = pendingRestoreDir(context)
            if (!stagingDir.exists()) return
            val replacements = mutableListOf<Pair<File, File>>()
            try {
                // Without the marker, the restore was interrupted while staging.
                if (!File(stagingDir, PENDING_RESTORE_READY_FILE_NAME).exists()) return
                // This restore replaces whatever an earlier one installed, so that one's finishing
                // records must go first; otherwise they'd act on this one. Wait if they can't.
                if (!clearFinishRecords(context)) {
                    Log.e(TAG, "Couldn't clear an earlier restore's records; trying again on the next start")
                    return
                }
                val stagedLauncherDb = File(stagingDir, LAUNCHER_DB_FILE_NAME)
                if (stagedLauncherDb.exists() && !opensAsLauncherDb(stagedLauncherDb)) {
                    Log.e(TAG, "Not restoring the backup: its launcher database can't be read")
                    showRestoreFailed(context)
                    return
                }
                val infoFile = File(stagingDir, INFO_FILE_NAME)
                val gridPrefs = gridPreferences(infoFile, File(stagingDir, PREFS_FILE_NAME))
                // Origami: a layout from before separate layouts comes back as the same home
                // screen on both screens (its database has no inner layout)
                val separateOff = RestoreLogic.separateLayoutsOffForRestore(
                    stagedSeparateFile = File(stagingDir, SEPARATE_LAYOUTS_FILE_NAME).exists(),
                    stagedLauncherDb = stagedLauncherDb.exists(),
                )
                getFiles(context, forRestore = true).forEach { (name, destination) ->
                    val staged = File(stagingDir, name)
                    val updateGrid = name == PREFS_FILE_NAME && gridPrefs.isNotEmpty()
                    val switchOff = name == SEPARATE_LAYOUTS_FILE_NAME && separateOff
                    if (!staged.exists() && !updateGrid && !switchOff) return@forEach
                    destination.parentFile?.mkdirs()
                    val copy = File(destination.path + RESTORING_SUFFIX)
                    replacements += copy to destination
                    if (switchOff) {
                        separateLayoutsOff(readablePrefsFile(destination), copy)
                        Log.i(TAG, "separate layouts: the backup is from before separate layouts; same home screen on both screens")
                    } else if (updateGrid) {
                        // With no preferences in the archive, retain the current settings.
                        val source = staged.takeIf { it.exists() } ?: readablePrefsFile(destination)
                        rewritePreferences(source, copy, { it in gridPrefs.keys }) {
                            gridPrefs.forEach { (key, value) ->
                                startTag(null, "int")
                                attribute(null, "name", key)
                                attribute(null, "value", value.toString())
                                endTag(null, "int")
                            }
                        }
                    } else {
                        staged.copyTo(copy, overwrite = true)
                    }
                }
                // Not worth failing the restore over: at worst the backup's settings apply as they are
                runCatching { keepPerScreenSettings(context, replacements) }
                    .onFailure { Log.e(TAG, "Couldn't keep this phone's per-screen settings", it) }
                // Move the current files aside: every database, as the restore has always started
                // from clean databases (this also drops stale -wal/-shm/-journal files that SQLite
                // would otherwise apply to the restored ones), and the other files being replaced,
                // with the backup file SharedPreferences would otherwise restore over the new one.
                val databasesDir = databasesDir(context)
                val current = databasesDir.listFiles { file -> !file.name.endsWith(RESTORING_SUFFIX) }.orEmpty().toList() +
                    replacements.map { it.second }
                        .filter { it.parentFile != databasesDir }
                        .flatMap { listOf(it, File(it.path + ".bak")) }
                        .filter { it.exists() }
                val swapDir = swapDir(context)
                swapDir.mkdirs()
                // Record what's being replaced first, so a rollback removes exactly those files.
                File(swapDir, SWAP_REPLACED_FILE_NAME).writeText(replacements.joinToString("\n") { it.second.path })
                current.forEach { file ->
                    val aside = File(swapDir, "${file.parentFile!!.name}/${file.name}")
                    aside.parentFile!!.mkdirs()
                    if (!file.renameTo(aside)) throw IOException("Can't move $file aside")
                }
                File(swapDir, SWAP_MOVED_FILE_NAME).createNewFile()
                replacements.forEach { (copy, destination) ->
                    if (!copy.renameTo(destination)) throw IOException("Can't move $copy into place")
                }
                replacements.clear()
                infoFile.copyTo(pendingFinishFile(context), overwrite = true)
                // Which restore this swap installed, so it's never applied again (see rollBackSwap).
                File(stagingDir, PENDING_RESTORE_READY_FILE_NAME).copyTo(File(swapDir, SWAP_STAGING_ID_FILE_NAME), overwrite = true)
                File(swapDir, SWAP_COMMITTED_FILE_NAME).createNewFile()
                // Retire this restore before cleaning up, so it can't be applied a second time;
                // if that fails, the next start finishes both (see rollBackSwap).
                if (retireStaging(stagingDir)) deleteWithMarkerLast(swapDir, SWAP_COMMITTED_FILE_NAME)
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to apply the restored backup", t)
                runCatching { rollBackSwap(context) }.onFailure { Log.e(TAG, "Couldn't roll back the restore", it) }
                showRestoreFailed(context)
            } finally {
                replacements.forEach { (copy, _) -> copy.delete() }
                // Without its marker, a staging directory that's only partly deleted is never applied.
                File(stagingDir, PENDING_RESTORE_READY_FILE_NAME).delete()
                stagingDir.deleteRecursively()
            }
        }

        /**
         * Settles a swap that [applyPendingRestore] didn't get to the end of. Once it was committed,
         * only the moved-aside files are left to delete. Otherwise the files the swap put in place
         * are removed and the moved files go back where they were. Returns false, keeping what
         * isn't back yet for the next start, if a file can't be moved back. Safe to run again if
         * it's cut short itself.
         */
        private fun rollBackSwap(context: Context): Boolean {
            val swapDir = swapDir(context)
            if (!swapDir.exists()) return true
            // A committed swap's cleanup cut short after its marker went (or a swap that stopped
            // before recording anything) leaves an empty directory: nothing to roll back, and the
            // finish record, if any, belongs to the installed restore.
            if (swapDir.list().isNullOrEmpty()) return swapDir.delete()
            if (File(swapDir, SWAP_COMMITTED_FILE_NAME).exists()) {
                // The restore this swap installed is done: retire it if it's still staged (the
                // process ended before its staging was deleted), even if the old files can't be
                // deleted yet, so it can't be applied a second time.
                // Its ID is only deleted once that's done, so a staged restore without a match is a
                // different one, which waits for the cleanup.
                val installedId = File(swapDir, SWAP_STAGING_ID_FILE_NAME).takeIf { it.exists() }?.readText()
                val stagingDir = pendingRestoreDir(context)
                val stagedReady = File(stagingDir, PENDING_RESTORE_READY_FILE_NAME)
                if (installedId != null && stagedReady.isFile && stagedReady.readText() == installedId) {
                    if (!retireStaging(stagingDir)) return false
                }
                // Until it's gone, a new swap can't use the directory; try again on the next start.
                return deleteWithMarkerLast(swapDir, SWAP_COMMITTED_FILE_NAME)
            }
            // Every file was already back; only the cleanup is left. Copying back again would undo
            // changes made since.
            if (File(swapDir, SWAP_RETURNED_FILE_NAME).exists()) {
                return deleteWithMarkerLast(swapDir, SWAP_RETURNED_FILE_NAME)
            }
            Log.w(TAG, "Rolling back a restore that didn't complete")
            val destinations = getFiles(context, forRestore = true).values
            destinations.forEach { File(it.path + RESTORING_SUFFIX).delete() }
            // The finish record of the restore being rolled back must go with it, or the next
            // start would "finish" that restore on the original files.
            if (!clearFinishRecords(context)) {
                Log.e(TAG, "Couldn't clear the rolled-back restore's records; trying again on the next start")
                return false
            }
            val moved = File(swapDir, SWAP_MOVED_FILE_NAME)
            if (moved.exists()) {
                // Every file being replaced had been moved aside, so these can only be restored ones.
                File(swapDir, SWAP_REPLACED_FILE_NAME).takeIf { it.exists() }?.readLines().orEmpty()
                    .filter { it.isNotBlank() }
                    .forEach { File(it).delete() }
                // With the marker still there, the next attempt would delete these paths again,
                // after the moved files went back to them.
                if (!moved.delete()) {
                    Log.e(TAG, "Couldn't continue the rollback; trying again on the next start")
                    return false
                }
            }
            val retry = File(swapDir, SWAP_RETRY_FILE_NAME)
            val isRetry = retry.exists()
            // When the swap began; anything SQLite wrote after that isn't the original's.
            val swapStarted = File(swapDir, SWAP_REPLACED_FILE_NAME).takeIf { it.exists() }?.lastModified() ?: swapDir.lastModified()
            val originalDirs = (destinations.mapNotNull { it.parentFile } + databasesDir(context)).associateBy { it.name }
            val placed = mutableListOf<File>()
            var allBack = true
            swapDir.listFiles { file -> file.isDirectory }.orEmpty().forEach { movedDir ->
                val originalDir = originalDirs[movedDir.name] ?: return@forEach
                val movedNames = movedDir.list().orEmpty().toSet()
                movedDir.listFiles().orEmpty().forEach { aside ->
                    val target = File(originalDir, aside.name)
                    if (isRetry) {
                        // A start that ran while this waited may have made new SQLite files for this
                        // database, which SQLite would otherwise apply to the original.
                        SQLITE_SIDE_FILE_SUFFIXES.map { File(target.path + it) }
                            .filter { it.name !in movedNames && it.exists() && it.lastModified() >= swapStarted }
                            .forEach { it.delete() }
                    }
                    // Copied, not moved: the saved original stays untouched until every file is back.
                    if (copyIntoPlace(aside, target)) placed += target else allBack = false
                }
            }
            if (!allBack) {
                // Don't start on a mix of returned and missing files: remove the copies that did go
                // back. The originals are all still saved for the next attempt.
                placed.forEach { it.deleteRecursively() }
                retry.createNewFile()
                Log.e(TAG, "Couldn't move every file back; trying again on the next start")
                return false
            }
            // A start that ran while this waited and found no launcher database made an empty one
            // and recorded that, which would reset the original layout when it's loaded.
            if (isRetry) clearEmptyDatabaseFlags(context)
            val returned = File(swapDir, SWAP_RETURNED_FILE_NAME)
            returned.createNewFile()
            if (!returned.exists()) return false
            return deleteWithMarkerLast(swapDir, SWAP_RETURNED_FILE_NAME)
        }

        // Copies source over target through a temporary file next to it, so target is either the old
        // file or the complete copy.
        private fun copyIntoPlace(source: File, target: File): Boolean = try {
            val copy = File(target.path + RESTORING_SUFFIX)
            copy.deleteRecursively()
            source.copyRecursively(copy, overwrite = true)
            if (target.isDirectory) target.deleteRecursively()
            copy.renameTo(target)
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't copy $source back", e)
            false
        }

        private fun clearEmptyDatabaseFlags(context: Context) {
            val source = readablePrefsFile(prefsFile(context)) ?: return
            val copy = File(source.path + RESTORING_SUFFIX)
            try {
                rewritePreferences(source, copy, { it == EMPTY_DATABASE_FLAG || it.startsWith("$EMPTY_DATABASE_FLAG@") })
                if (!copy.renameTo(source)) throw IOException("Can't replace $source")
            } finally {
                copy.delete()
            }
        }

        private fun readablePrefsFile(file: File): File? = File(file.path + ".bak").takeIf { it.exists() } ?: file.takeIf { it.exists() }

        // Removes a staged restore, its "ready" marker first so a partly deleted one is never applied.
        private fun retireStaging(stagingDir: File): Boolean {
            val ready = File(stagingDir, PENDING_RESTORE_READY_FILE_NAME)
            if (ready.exists() && !ready.delete()) return false
            stagingDir.deleteRecursively()
            return true
        }

        /**
         * Deletes a directory with its marker file last, and only once everything else in it is
         * gone, so a deletion that fails or is cut short still has the marker. Returns whether the
         * directory is gone.
         */
        private fun deleteWithMarkerLast(dir: File, marker: String): Boolean {
            val othersGone = dir.listFiles { file -> file.name != marker }.orEmpty()
                .map { it.deleteRecursively() }
                .all { it }
            return othersGone && dir.deleteRecursively()
        }

        private fun showRestoreFailed(context: Context) {
            runCatching { Toast.makeText(context, R.string.backup_restore_error, Toast.LENGTH_LONG).show() }
        }

        /**
         * Completes a restore applied by [applyPendingRestore], once the app is set up: records
         * the backup's grid so it isn't migrated, and prepares the restored launcher database.
         * Runs again on the next start if the process ended before it was done. If it fails, or
         * the previous attempt never finished, the restored layout is dropped, so the launcher
         * starts from its default layout instead of failing on every start.
         */
        fun finishPendingRestore(context: Context) {
            val pending = pendingFinishFile(context)
            val started = File(pending.path + STARTED_SUFFIX)
            // Only a committed swap leaves something to finish; while one is still being rolled
            // back, the records belong to that and are cleared by it.
            val swapDir = swapDir(context)
            if (!swapDir.list().isNullOrEmpty() && !File(swapDir, SWAP_COMMITTED_FILE_NAME).exists()) return
            if (started.exists()) {
                if (runCatching { started.readText().trim() }.getOrNull() == FINISH_DONE) {
                    // Finished before; only the marker couldn't be deleted then.
                    started.delete()
                    return
                }
                Log.e(TAG, "The last attempt to finish the restore didn't complete; dropping the restored layout")
                discardRestoredLayout(context)
                showRestoreFailed(context)
                started.delete()
                pending.delete()
                return
            }
            if (!pending.exists() || !pending.renameTo(started)) return
            try {
                val info = started.inputStream().use { BackupInfo.parseFrom(it) }
                DeviceGridState(info.gridState).writeToPrefs(context, true)
                // performRestore reports most failures by returning false rather than throwing.
                check(RestoreDbTask.performRestore(context, ModelDbController(context), /* inAppRestore= */ true)) {
                    "The restored launcher database failed verification"
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to finish restoring the backup; dropping the restored layout", t)
                discardRestoredLayout(context)
                showRestoreFailed(context)
            } finally {
                // Nothing is left to do either way; if the marker stays, say so for the next start.
                if (!started.delete()) runCatching { started.writeText(FINISH_DONE) }
            }
        }

        // Deletes the finishing records; returns whether none is left.
        private fun clearFinishRecords(context: Context): Boolean {
            val pending = pendingFinishFile(context)
            val started = File(pending.path + STARTED_SUFFIX)
            listOf(pending, started).forEach { it.delete() }
            return !pending.exists() && !started.exists()
        }

        private fun opensAsLauncherDb(file: File): Boolean = try {
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                db.rawQuery("SELECT COUNT(*) FROM ${LauncherSettings.Favorites.TABLE_NAME}", null).use { it.moveToFirst() }
            }
        } catch (e: Exception) {
            false
        }

        // Without a launcher database, the launcher creates one with its default layout.
        private fun discardRestoredLayout(context: Context) {
            context.getDatabasePath(LAUNCHER_DB_FILE_NAME).parentFile
                ?.listFiles { file -> file.name.startsWith("launcher") || file.name.startsWith(RESTORED_DB_FILE_NAME) }
                ?.forEach { it.delete() }
        }

        private fun pendingFinishFile(context: Context) = File(context.filesDir, PENDING_RESTORE_FINISH_FILE_NAME)

        /**
         * IMPORTANT!!!
         *
         * Apply this instead of relying on Lawnchair pref value.
         *
         * Backups may have the grid only in info.pb, without the corresponding Lawnchair pref
         * values in the preferences file. This keep the visible grid in sync with the dimensions
         * that will be used to restore the launcher database.
         *
         * This can happen when we are trying to restore a backup of older Lawnchair version whose
         * default value of the grid spec differs from current version of Lawnchair so the pref
         * value will not be produced inside preferences file as it assumed the default value hasn't
         * changed.
         */
        private fun gridPreferences(infoFile: File, stagedPrefs: File): Map<String, Int> {
            val info = infoFile.inputStream().use { BackupInfo.parseFrom(it) }
            // Origami: only the grid values the backup's own preferences leave out, and the dock
            // size from the database name rather than the grid state's dock count (they differ
            // on a foldable, see RestoreLogic.gridPrefsToAdd)
            val keysInBackup = if (stagedPrefs.exists()) preferenceKeys(stagedPrefs) else emptySet()
            val dbFile = if (stagedPrefs.exists()) readValue(stagedPrefs, DeviceGridState.KEY_DB_FILE) else null
            return RestoreLogic.gridPrefsToAdd(
                dbFile,
                info.gridState.gridSize,
                info.gridState.hotseatCount,
                keysInBackup,
            )
        }

        /** The keys in a SharedPreferences file. */
        private fun preferenceKeys(file: File): Set<String> = runCatching {
            val keys = HashSet<String>()
            file.inputStream().use { input ->
                val reader = Xml.newPullParser()
                reader.setInput(input, null)
                while (reader.next() != XmlPullParser.END_DOCUMENT) {
                    if (reader.eventType == XmlPullParser.START_TAG && reader.depth == 2) {
                        reader.getAttributeValue(null, "name")?.let { keys += it }
                    }
                }
            }
            keys
        }.getOrElse {
            Log.w(TAG, "Couldn't read the keys of $file", it)
            emptySet()
        }

        /**
         * Origami: restoring a backup without separate settings for the cover and inner screen
         * (older, or made with them off) while they are on keeps this phone's inner-screen
         * settings and the switch, instead of dropping them. [replacements] are the staged
         * copies about to replace the current files.
         */
        private fun keepPerScreenSettings(context: Context, replacements: List<Pair<File, File>>) {
            val currentPrefs = readablePrefsFile(prefsFile(context)) ?: return
            val currentOn = readBoolean(currentPrefs, RestoreLogic.PER_SCREEN_KEY)
            if (!currentOn) return
            val byDestination = replacements.associate { it.second.path to it.first }
            val prefsCopy = byDestination[prefsFile(context).path]
            val folderCopy = byDestination[folderStyleFile(context).path]
            val dataStoreCopy = byDestination[prefsDataStoreFile(context).path]
            val backupKeys = buildList {
                prefsCopy?.let { addAll(preferenceKeys(it)) }
                folderCopy?.let { addAll(preferenceKeys(it)) }
                dataStoreCopy?.let { f -> runCatching { addAll(RestoreLogic.pbKeys(f.readBytes())) } }
            }
            if (!RestoreLogic.keepCurrentPerScreen(backupKeys, currentOn)) return
            val isInner = { key: String -> key.endsWith(RestoreLogic.INNER_SUFFIX) }
            if (prefsCopy != null) {
                mergeEntries(prefsCopy, currentPrefs, removeKey = { it == RestoreLogic.PER_SCREEN_KEY || isInner(it) }) { key ->
                    isInner(key) || key == RestoreLogic.PER_SCREEN_KEY
                }
            }
            val currentFolder = readablePrefsFile(folderStyleFile(context))
            if (folderCopy != null && currentFolder != null) {
                mergeEntries(folderCopy, currentFolder, removeKey = isInner, keep = isInner)
            }
            val currentDataStore = prefsDataStoreFile(context)
            if (dataStoreCopy != null && currentDataStore.exists()) {
                val inner = RestoreLogic.pbEntries(currentDataStore.readBytes(), isInner)
                if (inner.isNotEmpty()) dataStoreCopy.appendBytes(inner)
            }
            Log.i(TAG, "The backup has no separate cover / inner screen settings: kept this phone's")
        }

        private fun readBoolean(file: File, key: String): Boolean = readValue(file, key) == "true"

        /** A SharedPreferences file's value for [key] as written (attribute or text), or null. */
        private fun readValue(file: File, key: String): String? = runCatching {
            file.inputStream().use { input ->
                val reader = Xml.newPullParser()
                reader.setInput(input, null)
                while (reader.next() != XmlPullParser.END_DOCUMENT) {
                    if (reader.eventType == XmlPullParser.START_TAG && reader.depth == 2 &&
                        reader.getAttributeValue(null, "name") == key
                    ) {
                        reader.getAttributeValue(null, "value")?.let { return@runCatching it }
                        return@runCatching if (reader.next() == XmlPullParser.TEXT) reader.text else null
                    }
                }
            }
            null
        }.getOrNull()

        /** Rewrites [target] without the keys [removeKey] matches, plus [source]'s entries [keep] matches. */
        private fun mergeEntries(target: File, source: File, removeKey: (String) -> Boolean, keep: (String) -> Boolean) {
            val tmp = File(target.path + ".merge")
            try {
                rewritePreferences(target, tmp, removeKey) { copyEntries(source, keep) }
                if (!tmp.renameTo(target)) throw IOException("Can't replace $target")
            } finally {
                tmp.delete()
            }
        }

        /** Writes [source]'s top-level entries whose key [keep] matches, with everything inside them. */
        private fun XmlSerializer.copyEntries(source: File, keep: (String) -> Boolean) {
            source.inputStream().use { input ->
                val reader = Xml.newPullParser()
                reader.setInput(input, null)
                var copying = false
                while (reader.next() != XmlPullParser.END_DOCUMENT) {
                    when (reader.eventType) {
                        XmlPullParser.START_TAG -> {
                            if (reader.depth == 2) copying = reader.getAttributeValue(null, "name")?.let(keep) == true
                            if (copying && reader.depth >= 2) {
                                startTag(null, reader.name)
                                for (index in 0 until reader.attributeCount) {
                                    attribute(null, reader.getAttributeName(index), reader.getAttributeValue(index))
                                }
                            }
                        }
                        XmlPullParser.END_TAG -> {
                            if (copying && reader.depth >= 2) endTag(null, reader.name)
                            if (reader.depth == 2) copying = false
                        }
                        XmlPullParser.TEXT -> if (copying && reader.depth >= 2) text(reader.text)
                    }
                }
            }
        }

        // Edit the on-disk copy without populating Android's live SharedPreferences cache.
        private fun rewritePreferences(
            source: File?,
            destination: File,
            removeKey: (String) -> Boolean,
            append: XmlSerializer.() -> Unit = {},
        ) {
            destination.outputStream().use { output ->
                val writer = Xml.newSerializer()
                writer.setOutput(output, Charsets.UTF_8.name())
                writer.startDocument(Charsets.UTF_8.name(), true)
                writer.startTag(null, "map")
                source?.inputStream()?.use { input ->
                    val reader = Xml.newPullParser()
                    reader.setInput(input, null)
                    reader.nextTag()
                    reader.require(XmlPullParser.START_TAG, null, "map")
                    while (reader.next() != XmlPullParser.END_DOCUMENT) {
                        if (reader.eventType == XmlPullParser.END_TAG && reader.depth == 1) break
                        when (reader.eventType) {
                            XmlPullParser.START_TAG -> {
                                val key = reader.getAttributeValue(null, "name")
                                if (reader.depth == 2 && key != null && removeKey(key)) {
                                    while (reader.next() != XmlPullParser.END_DOCUMENT &&
                                        (reader.eventType != XmlPullParser.END_TAG || reader.depth != 2)
                                    ) {
                                        // Skip the entire old value, including any nested entries.
                                    }
                                } else {
                                    writer.startTag(null, reader.name)
                                    for (index in 0 until reader.attributeCount) {
                                        writer.attribute(null, reader.getAttributeName(index), reader.getAttributeValue(index))
                                    }
                                }
                            }

                            XmlPullParser.END_TAG -> writer.endTag(null, reader.name)

                            XmlPullParser.TEXT -> writer.text(reader.text)
                        }
                    }
                    reader.require(XmlPullParser.END_TAG, null, "map")
                    if (reader.next() != XmlPullParser.END_DOCUMENT) throw IOException("Invalid preferences XML")
                }
                writer.append()
                writer.endTag(null, "map")
                writer.endDocument()
            }
        }

        private fun swapDir(context: Context) = File(context.filesDir, SWAP_DIR_NAME)

        private fun databasesDir(context: Context) = context.getDatabasePath(LAUNCHER_DB_FILE_NAME).parentFile!!

        private fun pendingRestoreDir(context: Context) = File(context.filesDir, PENDING_RESTORE_DIR_NAME)

        @SuppressLint("MissingPermission")
        suspend fun create(context: Context, contents: Int, screenshotBitmap: Bitmap, fileUri: Uri) {
            // Room keeps recent changes (e.g. app drawer folders, icon overrides) in its
            // write-ahead log until a checkpoint; write them into the database file it backs up.
            AppDatabase.INSTANCE.get(context).checkpoint()
            val idp = LauncherAppState.getIDP(context)
            val createdAt = Timestamp.newBuilder()
                .setSeconds(System.currentTimeMillis() / 1000)
            val colorHints = WallpaperManagerCompat.INSTANCE.get(context).wallpaperColors?.colorHints ?: 0
            val wallpaperSupportsDarkText = (colorHints and WallpaperColorsCompat.HINT_SUPPORTS_DARK_TEXT) != 0
            val info = BackupInfo.newBuilder()
                .setLawnchairVersion(BuildConfig.VERSION_CODE)
                .setBackupVersion(BACKUP_VERSION)
                .setCreatedAt(createdAt)
                .setContents(contents)
                .setGridState(DeviceGridState(idp).toProtoMessage())
                .setPreviewWidth(screenshotBitmap.width)
                .setPreviewHeight(screenshotBitmap.height)
                .setPreviewDarkText(wallpaperSupportsDarkText)
                .build()

            // Origami: without the wallpaper itself, a small still so the restore preview shows it
            val previewStill = if (contents.hasFlag(INCLUDE_LAYOUT_AND_SETTINGS)) {
                withContext(Dispatchers.IO) { previewWallpaperJpeg(context) }
            } else {
                null
            }
            val pfd = context.contentResolver.openFileDescriptor(fileUri, "w")!!
            withContext(Dispatchers.IO) {
                pfd.use {
                    ZipOutputStream(FileOutputStream(pfd.fileDescriptor).buffered()).use { out ->
                        out.putNextEntry(ZipEntry(INFO_FILE_NAME))
                        info.writeTo(out)

                        var wallpaperSaved = false
                        if (contents.hasFlag(INCLUDE_WALLPAPER)) {
                            val wallpaperManager = WallpaperManager.getInstance(context)
                            val wallpaperBitmap = wallpaperManager.drawable?.toBitmap()
                            if (wallpaperBitmap != null) {
                                out.putNextEntry(ZipEntry(WALLPAPER_FILE_NAME))
                                wallpaperBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                                wallpaperSaved = true
                            }
                        }
                        if (!wallpaperSaved && previewStill != null) {
                            out.putNextEntry(ZipEntry(PREVIEW_WALLPAPER_FILE_NAME))
                            out.write(previewStill)
                        }
                        if (contents.hasFlag(INCLUDE_LAYOUT_AND_SETTINGS)) {
                            out.putNextEntry(ZipEntry(SCREENSHOT_FILE_NAME))
                            screenshotBitmap.compress(Bitmap.CompressFormat.PNG, 85, out)
                        }

                        getFiles(context, forRestore = false).entries.forEach {
                            if (!it.value.exists()) return@forEach
                            out.putNextEntry(ZipEntry(it.key))
                            it.value.inputStream().use { input -> input.copyTo(out) }
                        }
                    }
                }
            }
        }

        private fun launcherDbFile(context: Context, forRestore: Boolean): File {
            val dbName = if (forRestore) RESTORED_DB_FILE_NAME else LauncherAppState.getIDP(context).dbFile
            return context.getDatabasePath(dbName)
        }

        private fun prefsFile(context: Context): File {
            val dir = context.cacheDir.parent
            return File(dir, "shared_prefs/$PREFS_FILE_NAME")
        }

        private fun sharedPrefsFile(context: Context, name: String): File {
            val dir = context.cacheDir.parent
            return File(dir, "shared_prefs/$name")
        }

        private fun folderStyleFile(context: Context): File {
            val dir = context.cacheDir.parent
            return File(dir, "shared_prefs/$FOLDER_STYLE_FILE_NAME")
        }

        private fun prefsDbFile(context: Context): File {
            return context.getDatabasePath(PREFS_DB_FILE_NAME)
        }

        private fun prefsDataStoreFile(context: Context): File {
            return File(context.filesDir, "datastore/${PREFS_DATASTORE_FILE_NAME}")
        }
    }
}
