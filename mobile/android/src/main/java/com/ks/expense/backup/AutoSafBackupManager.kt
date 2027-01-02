package com.ks.expense.backup

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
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

/** Result of attempting a daily rolling auto-backup. */
enum class AutoBackupOutcome {
    WRITTEN,
    NOT_DUE,
    SKIPPED_EMPTY,
    SKIPPED_NO_KEY,
    SKIPPED_NO_FOLDER,
    FAILED,
}

internal data class SnapshotEntry(val id: String, val name: String)

internal interface SnapshotStorage {
    fun list(): List<SnapshotEntry>
    fun readBytes(id: String): ByteArray
    fun writeNew(name: String, bytes: ByteArray): String
    fun rename(id: String, newName: String): String
    fun delete(id: String)
}

private class SafSnapshotStorage(
    private val resolver: ContentResolver,
    private val treeUri: Uri,
) : SnapshotStorage {
    private val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
    private val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
    private val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)

    override fun list(): List<SnapshotEntry> {
        val entries = mutableListOf<SnapshotEntry>()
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
                entries += SnapshotEntry(id, name)
            }
        }
        return entries
    }

    override fun readBytes(id: String): ByteArray {
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
        return resolver.openInputStream(docUri)?.use {
            it.readUpTo(AutoSafBackupManager.MAX_VERIFY_BYTES)
        } ?: throw IOException("Could not read backup document")
    }

    override fun writeNew(name: String, bytes: ByteArray): String {
        val created = DocumentsContract.createDocument(resolver, parentDocUri, "application/octet-stream", name)
            ?: throw IOException("Could not create auto-backup document")
        val docId = DocumentsContract.getDocumentId(created)
        try {
            val out = resolver.openOutputStream(created, "wt")
                ?: throw IOException("Could not open auto-backup output stream")
            out.use {
                it.write(bytes)
                it.flush()
            }
            return docId
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, created) }
            throw e
        }
    }

    override fun rename(id: String, newName: String): String {
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
        val renamed = DocumentsContract.renameDocument(resolver, docUri, newName)
            ?: throw IOException("Could not rename auto-backup document")
        return DocumentsContract.getDocumentId(renamed)
    }

    override fun delete(id: String) {
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
        DocumentsContract.deleteDocument(resolver, docUri)
    }
}

/**
 * Rolling daily SAF folder `.ksbackup` manager (Spec 94 §7.2, zero `INTERNET` permission).
 * Writes `dhan-khata-auto-YYYY-MM-DD.ksbackup` at most once per calendar day using write-verify-then-swap,
 * refuses to clobber a non-empty backup with an empty database, and prunes only matching auto snapshots
 * beyond the newest [MAX_SNAPSHOTS] (`7`).
 */
object AutoSafBackupManager {
    const val MAX_SNAPSHOTS = 7
    const val FILE_PREFIX = "dhan-khata-auto-"
    const val FILE_SUFFIX = ".ksbackup"
    val AUTO_FILE_REGEX = Regex("""^dhan-khata-auto-\d{4}-\d{2}-\d{2}\.ksbackup$""")
    private const val SAFETY_PREFIX = "pre-restore-safety-"
    const val MAX_SAFETY_SNAPSHOTS = 3
    const val MAX_VERIFY_BYTES = 256 * 1024 * 1024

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
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean = writeIfDueDetailed(
        context, treeUri, today, lastWrittenDay, data, password, appVersion, channel, now, zone,
    ) == AutoBackupOutcome.WRITTEN

    /** Detailed variant returning [AutoBackupOutcome] without deleting existing backups on failure. */
    suspend fun writeIfDueDetailed(
        context: Context,
        treeUri: Uri,
        today: LocalDate,
        lastWrittenDay: LocalDate?,
        data: BackupData,
        password: CharArray,
        appVersion: String,
        channel: String,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): AutoBackupOutcome {
        val storage = SafSnapshotStorage(context.contentResolver, treeUri)
        return writeIfDueWithStorage(storage, today, lastWrittenDay, data, password, appVersion, channel, now, zone)
    }

    internal suspend fun writeIfDueWithStorage(
        storage: SnapshotStorage,
        today: LocalDate,
        lastWrittenDay: LocalDate?,
        data: BackupData,
        password: CharArray,
        appVersion: String,
        channel: String,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): AutoBackupOutcome {
        if (!shouldWriteToday(today, lastWrittenDay)) return AutoBackupOutcome.NOT_DUE
        val targetName = fileNameFor(today)
        val existing = storage.list()
        val matchingAuto = existing.filter { AUTO_FILE_REGEX.matches(it.name) }

        // Never overwrite or supersede a non-empty backup with a 0-transaction database.
        if (data.transactions.isEmpty() && matchingAuto.isNotEmpty()) {
            val anyNonEmpty = matchingAuto.sortedByDescending { it.name }.any { entry ->
                val raw = runCatching { storage.readBytes(entry.id) }.getOrNull() ?: return@any false
                if (raw.isEmpty()) return@any false
                val check = runCatching { KsBackup.read(raw, password.copyOf(), zone, MAX_VERIFY_BYTES) }.getOrNull()
                when (check) {
                    is BackupRead.Ready -> check.data.transactions.isNotEmpty()
                    // Encrypted with a different password / unreadable header: refuse to clobber conservatively.
                    BackupRead.WrongPassword, BackupRead.Locked, BackupRead.Newer -> true
                    BackupRead.Damaged, null -> false
                }
            }
            if (anyNonEmpty) return AutoBackupOutcome.SKIPPED_EMPTY
        }

        // 1. Serialize & self-verify in memory BEFORE touching any existing file in the folder.
        val bytes = KsBackup.write(data, password.copyOf(), appVersion, channel, now)
        val selfCheck = KsBackup.read(bytes, password.copyOf(), zone, MAX_VERIFY_BYTES)
        if (selfCheck !is BackupRead.Ready) {
            throw IOException("Auto-backup failed self-verification")
        }

        // 2. Write to a unique temporary sibling and verify read-back matches byte-for-byte.
        val tempName = "$targetName.tmp-$now"
        val tempId = storage.writeNew(tempName, bytes)
        try {
            val readBack = storage.readBytes(tempId)
            if (!readBack.contentEquals(bytes)) {
                throw IOException("Auto-backup read-back verification failed")
            }
        } catch (e: Exception) {
            runCatching { storage.delete(tempId) }
            throw e
        }

        // 3. Swap atomically via rename-aside -> rename-new -> delete-old with rollback on failure.
        val sameDayExisting = existing.filter { it.name == targetName }
        val movedAside = mutableListOf<Pair<String, String>>()
        try {
            sameDayExisting.forEachIndexed { idx, entry ->
                val asideName = "$targetName.old-$now-$idx"
                val asideId = storage.rename(entry.id, asideName)
                movedAside += asideId to entry.name
            }
            storage.rename(tempId, targetName)
        } catch (e: Exception) {
            val allRestored = movedAside.reversed().all { (asideId, originalName) ->
                runCatching { storage.rename(asideId, originalName) }.isSuccess
            }
            if (allRestored) {
                runCatching { storage.delete(tempId) }
            }
            throw e
        }

        // 4. Only after the verified snapshot is safely in place, remove old same-day backups & prune beyond MAX_SNAPSHOTS.
        movedAside.forEach { (asideId, _) ->
            runCatching { storage.delete(asideId) }
        }
        val remainingAuto = storage.list().filter { AUTO_FILE_REGEX.matches(it.name) }
        val toDelete = snapshotsToPrune(remainingAuto.map { it.name }, MAX_SNAPSHOTS).toSet()
        remainingAuto.filter { it.name in toDelete }.forEach { entry ->
            runCatching { storage.delete(entry.id) }
        }
        return AutoBackupOutcome.WRITTEN
    }

    /** Writes an encrypted pre-restore safety `.ksbackup` inside [dir] atomically with read-back check. */
    suspend fun writePreRestoreSafetySnapshot(
        dir: File,
        data: BackupData,
        password: CharArray,
        appVersion: String,
        channel: String,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): File {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Could not create safety backup folder")
        val target = File(dir, safetyFileNameFor(now, zone))
        val bytes = KsBackup.write(data, password.copyOf(), appVersion, channel, now)
        val selfCheck = KsBackup.read(bytes, password.copyOf(), zone, MAX_VERIFY_BYTES)
        if (selfCheck !is BackupRead.Ready) {
            throw IOException("Safety backup failed self-verification")
        }
        val tmp = File(dir, "${target.name}.tmp-$now")
        try {
            tmp.outputStream().use {
                it.write(bytes)
                it.fd.sync()
            }
            if (!tmp.readBytes().contentEquals(bytes)) {
                throw IOException("Safety backup read-back verification failed")
            }
            try {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
        listSafetySnapshots(dir).drop(MAX_SAFETY_SNAPSHOTS).forEach { it.delete() }
        return target
    }

    /** Lists local pre-restore safety snapshots newest first. */
    fun listSafetySnapshots(dir: File): List<File> =
        if (!dir.isDirectory) emptyList()
        else dir.listFiles { parent, name ->
            File(parent, name).isFile && name.startsWith(SAFETY_PREFIX) && name.endsWith(FILE_SUFFIX)
        }?.sortedByDescending { it.name }.orEmpty()

    /** Reads and verifies the newest local pre-restore safety snapshot, or null if none exist. */
    suspend fun readLatestSafetySnapshot(
        dir: File,
        password: CharArray,
        zone: ZoneId,
        maxBytes: Int = MAX_VERIFY_BYTES,
    ): BackupRead? {
        val latest = listSafetySnapshots(dir).firstOrNull() ?: return null
        val bytes = try {
            latest.inputStream().use { it.readUpTo(maxBytes) } ?: return BackupRead.Damaged
        } catch (_: IOException) {
            return BackupRead.Damaged
        }
        return KsBackup.read(bytes, password, zone, maxBytes)
    }
}
