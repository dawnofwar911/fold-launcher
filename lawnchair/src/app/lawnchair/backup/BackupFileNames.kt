package app.lawnchair.backup

import java.text.SimpleDateFormat
import java.util.Date

/**
 * Origami: names of backup files.
 *
 * New backups are saved as `Origami_Backup <date>.origamibackup`. Backups made before the
 * rename end in `.lawnchairbackup`; both are the same zip inside, and restore reads the
 * contents, not the name, so old files keep restoring. The restore picker filters by MIME
 * type ([LawnchairBackup.EXTRA_MIME_TYPES]: zip and `application/octet-stream`, which is what
 * the system reports for either unknown extension), never by extension.
 */
object BackupFileNames {
    const val EXTENSION = "origamibackup"

    /** Extensions of backups made before the rename; still restorable. */
    val LEGACY_EXTENSIONS = setOf("lawnchairbackup")

    /** Every extension a backup Origami can restore may carry (plus plain `.zip`). */
    val RESTORABLE_EXTENSIONS = setOf(EXTENSION) + LEGACY_EXTENSIONS + "zip"

    const val BASE_NAME = "Origami_Backup"

    fun generate(date: Date = Date()): String =
        "$BASE_NAME ${SimpleDateFormat.getDateTimeInstance().format(date)}.$EXTENSION"

    /** True when [fileName] has an extension of a backup Origami can restore. */
    fun isRestorable(fileName: String): Boolean =
        fileName.substringAfterLast('.', "").lowercase() in RESTORABLE_EXTENSIONS
}
