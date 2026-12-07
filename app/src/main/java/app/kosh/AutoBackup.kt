package app.kosh

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Saves a full backup (photos included) once a week to a folder the user picked, keeping the newest
 * [KEEP] and deleting older ones. Runs from [ReminderWorker], so it happens without opening the app.
 *
 * The folder is kept in this phone's preferences rather than with the data: it means nothing on
 * another phone a backup might be restored on.
 */
object AutoBackup {
    private const val PREFS = "auto-backup"
    private const val KEEP = 8
    private const val EVERY_MS = 7 * 24 * 3_600_000L
    private const val PREFIX = "kosh-backup-"

    data class Info(val folder: Uri?, val folderName: String?, val last: Long?, val error: String?)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun info(context: Context): Info {
        val p = prefs(context)
        val folder = p.getString("folder", null)?.let(Uri::parse)
        return Info(
            folder,
            folder?.let { runCatching { DocumentFile.fromTreeUri(context, it)?.name }.getOrNull() },
            p.getLong("last", 0L).takeIf { it > 0 },
            p.getString("error", null),
        )
    }

    /** Remembers [uri] (from the system folder picker) as the place to save backups, keeping access to it across restarts. */
    fun setFolder(context: Context, uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(uri, flags)
        // Let go of the folder chosen before, if any.
        info(context).folder?.takeIf { it != uri }?.let { old ->
            runCatching { context.contentResolver.releasePersistableUriPermission(old, flags) }
        }
        prefs(context).edit().putString("folder", uri.toString()).remove("error").apply()
    }

    fun turnOff(context: Context) {
        info(context).folder?.let { old ->
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    old, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
        }
        prefs(context).edit().clear().apply()
    }

    /**
     * Writes a backup if one is due (or always, with [force]). Returns null when nothing was due or the
     * feature is off, otherwise a one-line result.
     */
    suspend fun run(context: Context, force: Boolean = false): String? {
        val p = prefs(context)
        val folder = p.getString("folder", null)?.let(Uri::parse) ?: return null
        if (!force && System.currentTimeMillis() - p.getLong("last", 0L) < EVERY_MS) return null
        return runCatching {
            val dir = DocumentFile.fromTreeUri(context, folder)?.takeIf { it.canWrite() }
                ?: error("Kosh can no longer write to that folder. Choose it again.")
            val day = DateTimeFormatter.ISO_LOCAL_DATE.format(Instant.now().atZone(ZoneId.systemDefault()))
            val name = "$PREFIX$day.json"
            // Every currency and the (sealed) vault, not just the one open in the app.
            val (json, vaultIncluded) = (context.applicationContext as KoshApp).fullBackupJson()
            dir.findFile(name)?.delete()
            val file = dir.createFile("application/json", name) ?: error("Couldn't create a file in that folder.")
            context.contentResolver.openOutputStream(file.uri, "wt")!!.use { it.write(json.toByteArray()) }

            // Keep the newest few; the names sort by date.
            dir.listFiles().filter { it.name?.startsWith(PREFIX) == true && it.name?.endsWith(".json") == true }
                .sortedByDescending { it.name }.drop(KEEP).forEach { it.delete() }

            p.edit().putLong("last", System.currentTimeMillis()).remove("error").apply()
            "Backup saved to ${dir.name ?: "your folder"}" + (context.applicationContext as KoshApp).vaultNote(vaultIncluded)
        }.getOrElse { e ->
            val msg = e.message ?: e.javaClass.simpleName
            p.edit().putString("error", msg).apply()
            "Backup failed: $msg"
        }
    }
}
