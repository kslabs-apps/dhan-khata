package com.ks.expense.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** How restore and import handle existing local data (Spec 94 §7.2). */
enum class RestoreMode {
    /** Non-destructive merge skipping duplicate IDs, sync_ids, and content fingerprints. */
    MERGE_SKIP_DUPLICATES,

    /** Full replacement after writing an automatic encrypted local pre-restore safety `.ksbackup`. */
    REPLACE_ALL,
}

/**
 * Rolling daily SAF folder `.ksbackup` manager (Spec 94 §7.2, zero `INTERNET` permission).
 * Writes `dhan-khata-auto-YYYY-MM-DD.ksbackup` at most once per calendar day after DB edits
 * and prunes only matching auto snapshots beyond the newest [MAX_SNAPSHOTS] (`7`).
 */
object AutoSafBackupManager {
    const val MAX_SNAPSHOTS = 7
    const val FILE_PREFIX = "dhan-khata-auto-"
    const val FILE_SUFFIX = ".ksbackup"
    val AUTO_FILE_REGEX = Regex("""^dhan-khata-auto-\d{4}-\d{2}-\d{2}\.ksbackup$""")
    private const val SAFETY_PREFIX = "pre-restore-safety-"
    const val MAX_SAFETY_SNAPSHOTS = 3

    fun fileNameFor(day: LocalDate): String = "$FILE_PREFIX${day.format(DateTimeFormatter.ISO_LOCAL_DATE)}$FILE_SUFFIX"

    fun safetyFileNameFor(timestampMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val stamp = java.time.Instant.ofEpochMilli(timestampMs).atZone(zone)
            .format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        return "$SAFETY_PREFIX$stamp$FILE_SUFFIX"
    }

    /** True only when an auto backup has not already succeeded for [today]. */
    fun shouldWriteToday(today: LocalDate, lastWrittenDay: LocalDate?): Boolean =
        lastWrittenDay == null || lastWrittenDay.isBefore(today)

    /**
     * Returns ONLY matching `dhan-khata-auto-YYYY-MM-DD.ksbackup` filenames beyond the newest [keep].
     * Unrelated files in the user's chosen Drive/local folder are NEVER returned or deleted.
     */
    fun snapshotsToPrune(existingNames: List<String>, keep: Int = MAX_SNAPSHOTS): List<String> {
        require(keep >= 1) { "keep must be at least 1" }
        val matchingNewestFirst = existingNames
            .filter { AUTO_FILE_REGEX.matches(it) }
            .distinct()
            .sortedDescending()
        return if (matchingNewestFirst.size <= keep) emptyList() else matchingNewestFirst.drop(keep)
    }

    /** Writes today's rolling snapshot into an `OpenDocumentTree` [treeUri] and prunes excess auto snapshots. */
    suspend fun writeIfDue(
        context: Context,
        treeUri: Uri,
        today: LocalDate,
        lastWrittenDay: LocalDate?,
        data: BackupData,
        password: CharArray,
        appVersion: String,
        channel: String,
        now: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!shouldWriteToday(today, lastWrittenDay)) return false
        val resolver = context.contentResolver
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
        val targetName = fileNameFor(today)

        val existing = mutableListOf<Pair<String, String>>()
        resolver.query(
            childrenUri,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0) ?: continue
                val name = cursor.getString(1) ?: continue
                existing += id to name
            }
        }

        // Remove any same-day snapshot before recreating so there is at most one file per day.
        existing.filter { it.second == targetName }.forEach { (docId, _) ->
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            DocumentsContract.deleteDocument(resolver, docUri)
        }

        val bytes = KsBackup.write(data, password, appVersion, channel, now)
        val created = DocumentsContract.createDocument(resolver, parentDocUri, "application/octet-stream", targetName)
            ?: throw IOException("Could not create auto-backup document")
        resolver.openOutputStream(created, "wt")?.use { it.write(bytes) }
            ?: throw IOException("Could not open auto-backup output stream")

        val allNames = existing.map { it.second } + targetName
        val toDelete = snapshotsToPrune(allNames, MAX_SNAPSHOTS).toSet()
        existing.filter { it.second in toDelete }.forEach { (docId, _) ->
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            runCatching { DocumentsContract.deleteDocument(resolver, docUri) }
        }
        return true
    }

    /** Writes an encrypted pre-restore safety `.ksbackup` inside [dir] and prunes beyond [MAX_SAFETY_SNAPSHOTS]. */
    suspend fun writePreRestoreSafetySnapshot(
        dir: java.io.File,
        data: BackupData,
        password: CharArray,
        appVersion: String,
        channel: String,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): java.io.File {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Could not create safety backup folder")
        val target = java.io.File(dir, safetyFileNameFor(now, zone))
        val bytes = KsBackup.write(data, password, appVersion, channel, now)
        target.writeBytes(bytes)
        val safetyFiles = dir.listFiles { _, name -> name.startsWith(SAFETY_PREFIX) && name.endsWith(FILE_SUFFIX) }
            ?.sortedByDescending { it.name }
            .orEmpty()
        safetyFiles.drop(MAX_SAFETY_SNAPSHOTS).forEach { it.delete() }
        return target
    }
}
