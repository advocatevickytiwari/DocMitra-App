package com.docmitra.scanner

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.locks.ReentrantLock

/**
 * Crash-Resistant Two-Slot WAL Storage & Concurrency Manager for DocMitra.
 * Compatible with Android API 24 (minSdk 24) through Android 16+.
 */
object ProjectStorageLockManager {

    private const val MAGIC = "DMTXN_V2"
    private val PAGE_NAME_REGEX = Regex("^page_\\d{4}\\.jpg$")
    private val HEX_64_REGEX = Regex("^[0-9a-f]{64}$")
    private val UUID_REGEX = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

    private val projectLocks = ConcurrentHashMap<String, ReentrantLock>()
    private val activeTransactions = ConcurrentHashMap<String, String>()

    // Application-scoped single-thread executor so saves survive Activity rotation/finish
    val storageExecutor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "DocMitra-WAL-Storage").apply { isDaemon = false }
    }

    enum class TxnState(val seq: Int) {
        PREPARED(1),
        BACKUP_CREATED(2),
        NEW_PROMOTED(3),
        COMMITTED(4);

        companion object {
            fun fromNameAndSeq(name: String, seq: Int): TxnState? {
                val parsed = entries.firstOrNull { it.name == name } ?: return null
                return if (parsed.seq == seq) parsed else null
            }
        }
    }

    enum class ReplaceStatus {
        SUCCESS,
        REJECTED_BUSY,
        CONFLICT_ORIGINAL_CHANGED,
        INVALID_INPUT,
        IO_OR_FSYNC_FAILED
    }

    data class ReplaceResult(
        val status: ReplaceStatus,
        val message: String,
        val newSha256: String? = null,
        val newSize: Long = 0L
    )

    data class TxnManifestRecord(
        val txnId: String,
        val seq: Int,
        val targetFile: String,
        val state: TxnState,
        val origSha256: String,
        val origSize: Long,
        val newSha256: String,
        val newSize: Long,
        val timestamp: Long
    ) {
        fun canonicalPayload(): String {
            return "$MAGIC|$txnId|$seq|$targetFile|${state.name}|$origSha256|$origSize|$newSha256|$newSize|$timestamp"
        }

        fun computeManifestSha256(): String {
            return computeBytesSha256(canonicalPayload().toByteArray(Charsets.UTF_8))
        }

        fun toJsonString(): String {
            val obj = JSONObject()
            obj.put("magic", MAGIC)
            obj.put("txnId", txnId)
            obj.put("seq", seq)
            obj.put("targetFile", targetFile)
            obj.put("state", state.name)
            obj.put("origSha256", origSha256)
            obj.put("origSize", origSize)
            obj.put("newSha256", newSha256)
            obj.put("newSize", newSize)
            obj.put("timestamp", timestamp)
            obj.put("manifestSha256", computeManifestSha256())
            return obj.toString()
        }
    }

    /**
     * Optional debug-only fault injection hook for testing crash boundaries.
     * Strip/no-op in release builds.
     */
    @Volatile
    var debugFaultHook: ((stepName: String) -> Unit)? = null

    private fun triggerDebugFault(stepName: String) {
        if (BuildConfig.DEBUG) {
            debugFaultHook?.invoke(stepName)
        }
    }

    private fun lockKey(projectDir: File): String {
        return try {
            projectDir.canonicalPath
        } catch (_: IOException) {
            projectDir.absolutePath
        }
    }

    private fun getLock(projectDir: File): ReentrantLock {
        return projectLocks.computeIfAbsent(lockKey(projectDir)) { ReentrantLock(true) }
    }

    fun isValidPageFileName(fileName: String): Boolean {
        return PAGE_NAME_REGEX.matches(fileName)
    }

    fun <T> withProjectLock(projectDir: File, block: () -> T): T {
        val lock = getLock(projectDir)
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    fun <T> tryWithProjectLock(projectDir: File, block: () -> T): T? {
        val lock = getLock(projectDir)
        if (!lock.tryLock()) return null
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    // -------------------------------------------------------------------------
    // Cryptographic & JPEG Validation Helpers
    // -------------------------------------------------------------------------

    fun computeBytesSha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val hash = digest.digest(bytes)
        return hash.joinToString("") { "%02x".format(Locale.US, it) }
    }

    fun computeSha256AndSize(file: File): Pair<String, Long> {
        val digest = MessageDigest.getInstance("SHA-256")
        var totalBytes = 0L
        FileInputStream(file).use { fis ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val read = fis.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
                totalBytes += read
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(Locale.US, it) }
        return Pair(hex, totalBytes)
    }

    /**
     * 5-Layer JPEG Validation:
     * 1. Non-empty file & exact expected size (if provided)
     * 2. Leading SOI (0xFF 0xD8) & trailing EOI (0xFF 0xD9) markers
     * 3. Bounds & MIME check (image/jpeg, width > 0, height > 0)
     * 4. Full Huffman stream pixel decode (inSampleSize=4, RGB_565 to limit RAM)
     * 5. Exact SHA-256 verification (if expectedSha256 is provided)
     */
    fun validateJpegStrict(
        file: File,
        expectedSha256: String? = null,
        expectedSize: Long? = null
    ): Boolean {
        if (!file.exists() || !file.isFile) return false
        val len = file.length()
        if (len <= 4L) return false
        if (expectedSize != null && len != expectedSize) return false

        // Check SOI & EOI markers
        val hasMarkers = try {
            RandomAccessFile(file, "r").use { raf ->
                val b0 = raf.read()
                val b1 = raf.read()
                if (b0 != 0xFF || b1 != 0xD8) return@use false
                raf.seek(len - 2L)
                val e0 = raf.read()
                val e1 = raf.read()
                e0 == 0xFF && e1 == 0xD9
            }
        } catch (_: Exception) {
            false
        }
        if (!hasMarkers) return false

        // Bounds check
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return false
        if (boundsOpts.outMimeType != null && boundsOpts.outMimeType != "image/jpeg") return false

        // Full stream decode check
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = 4
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val bmp: Bitmap? = try {
            BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
        } catch (_: Throwable) {
            null
        }
        if (bmp == null) return false
        val validDims = bmp.width > 0 && bmp.height > 0
        bmp.recycle()
        if (!validDims) return false

        // Cryptographic SHA-256 check
        if (expectedSha256 != null) {
            val (actualHash, actualSize) = try {
                computeSha256AndSize(file)
            } catch (_: Exception) {
                return false
            }
            if (actualSize != len) return false
            if (!actualHash.equals(expectedSha256.lowercase(Locale.US), ignoreCase = false)) {
                return false
            }
        }

        return true
    }

    // -------------------------------------------------------------------------
    // Durable Low-Level File & Directory Sync Primitives (API 24+)
    // -------------------------------------------------------------------------

    @Throws(IOException::class)
    fun writeBytesWithSync(targetFile: File, bytes: ByteArray) {
        FileOutputStream(targetFile, false).use { fos ->
            fos.write(bytes)
            fos.flush()
            fos.fd.sync()
        }
    }

    @Throws(IOException::class)
    fun copyFileWithSync(srcFile: File, dstFile: File) {
        FileInputStream(srcFile).use { fis ->
            FileOutputStream(dstFile, false).use { fos ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val read = fis.read(buf)
                    if (read <= 0) break
                    fos.write(buf, 0, read)
                }
                fos.flush()
                fos.fd.sync()
            }
        }
    }

    @Throws(IOException::class)
    fun atomicRename(srcFile: File, dstFile: File) {
        try {
            Os.rename(srcFile.absolutePath, dstFile.absolutePath)
        } catch (e: ErrnoException) {
            throw IOException("POSIX Os.rename failed: ${e.message}", e)
        }
    }

    /**
     * Mandatory directory metadata fsync. Throws IOException on failure so callers
     * halt commit/cleanup rather than silently assuming durability.
     */
    @Throws(IOException::class)
    fun syncDirectoryMandatory(dir: File) {
        val dirFd = try {
            Os.open(dir.absolutePath, OsConstants.O_RDONLY, 0)
        } catch (e: ErrnoException) {
            throw IOException("Os.open(dir) failed: ${e.message}", e)
        }
        try {
            Os.fsync(dirFd)
        } catch (e: ErrnoException) {
            throw IOException("Os.fsync(dirFd) failed: ${e.message}", e)
        } finally {
            try {
                Os.close(dirFd)
            } catch (_: ErrnoException) {
            }
        }
    }

    // -------------------------------------------------------------------------
    // Two-Slot Manifest Writer & Independent Validator
    // -------------------------------------------------------------------------

    private fun slotAFile(projectDir: File, targetPageName: String) =
        File(projectDir, "$targetPageName.txn.a.json")

    private fun slotBFile(projectDir: File, targetPageName: String) =
        File(projectDir, "$targetPageName.txn.b.json")

    private fun txnTmpFile(projectDir: File, targetPageName: String) =
        File(projectDir, "$targetPageName.txn.tmp")

    private fun newTmpFile(projectDir: File, targetPageName: String) =
        File(projectDir, "$targetPageName.new.tmp")

    private fun bakTmpFile(projectDir: File, targetPageName: String) =
        File(projectDir, "$targetPageName.bak.tmp")

    private fun restoreTmpFile(projectDir: File, targetPageName: String) =
        File(projectDir, "$targetPageName.restore.tmp")

    @Throws(IOException::class)
    private fun writeManifestSlotAtomic(
        projectDir: File,
        targetSlot: File,
        record: TxnManifestRecord
    ) {
        val tmp = txnTmpFile(projectDir, record.targetFile)
        if (tmp.exists()) tmp.delete()

        val jsonBytes = record.toJsonString().toByteArray(Charsets.UTF_8)
        writeBytesWithSync(tmp, jsonBytes)

        // Read back from disk and verify strict manifest validity before promoting
        val verified = readAndValidateManifestSlot(tmp, record.targetFile)
            ?: run {
                tmp.delete()
                throw IOException("Manifest staging verification failed before rename")
            }
        if (verified != record) {
            tmp.delete()
            throw IOException("Manifest staging content mismatch")
        }

        try {
            atomicRename(tmp, targetSlot)
        } catch (e: IOException) {
            tmp.delete()
            throw e
        }

        syncDirectoryMandatory(projectDir)
    }

    fun readAndValidateManifestSlot(
        slotFile: File,
        expectedTargetName: String
    ): TxnManifestRecord? {
        if (!slotFile.exists() || !slotFile.isFile) return null
        val len = slotFile.length()
        if (len < 32L || len > 16_384L) return null

        return try {
            val raw = slotFile.readText(Charsets.UTF_8)
            val obj = JSONObject(raw)

            val magic = obj.optString("magic", "")
            if (magic != MAGIC) return null

            val txnId = obj.optString("txnId", "").lowercase(Locale.US)
            if (!UUID_REGEX.matches(txnId)) return null

            val targetFile = obj.optString("targetFile", "")
            if (targetFile != expectedTargetName || !isValidPageFileName(targetFile)) return null

            val stateStr = obj.optString("state", "")
            val seq = obj.optInt("seq", -1)
            val state = TxnState.fromNameAndSeq(stateStr, seq) ?: return null

            val origSha256 = obj.optString("origSha256", "").lowercase(Locale.US)
            val newSha256 = obj.optString("newSha256", "").lowercase(Locale.US)
            val manifestSha256 = obj.optString("manifestSha256", "").lowercase(Locale.US)
            if (!HEX_64_REGEX.matches(origSha256) ||
                !HEX_64_REGEX.matches(newSha256) ||
                !HEX_64_REGEX.matches(manifestSha256)
            ) {
                return null
            }

            val origSize = obj.optLong("origSize", -1L)
            val newSize = obj.optLong("newSize", -1L)
            val timestamp = obj.optLong("timestamp", -1L)
            if (origSize <= 0L || newSize <= 0L || timestamp <= 0L) return null

            val record = TxnManifestRecord(
                txnId = txnId,
                seq = seq,
                targetFile = targetFile,
                state = state,
                origSha256 = origSha256,
                origSize = origSize,
                newSha256 = newSha256,
                newSize = newSize,
                timestamp = timestamp
            )
            if (record.computeManifestSha256() != manifestSha256) return null
            record
        } catch (_: Exception) {
            null
        }
    }

    // -------------------------------------------------------------------------
    // Crash-Resistant Two-Slot WAL Page Replacement
    // -------------------------------------------------------------------------

    fun replacePageWithWal(
        projectDir: File,
        targetPageName: String,
        newJpegBytes: ByteArray,
        expectedOrigSha256: String,
        expectedOrigSize: Long
    ): ReplaceResult {
        if (!projectDir.exists() || !projectDir.isDirectory || !isValidPageFileName(targetPageName)) {
            return ReplaceResult(ReplaceStatus.INVALID_INPUT, "Invalid target page path")
        }
        val normalizedExpectedOrigHash = expectedOrigSha256.lowercase(Locale.US)
        if (!HEX_64_REGEX.matches(normalizedExpectedOrigHash) || expectedOrigSize <= 0L || newJpegBytes.isEmpty()) {
            return ReplaceResult(ReplaceStatus.INVALID_INPUT, "Invalid hash or empty image payload")
        }

        val key = lockKey(projectDir)
        val lock = getLock(projectDir)
        if (!lock.tryLock()) {
            return ReplaceResult(ReplaceStatus.REJECTED_BUSY, "Another save operation is already in progress")
        }

        val txnId = UUID.randomUUID().toString().lowercase(Locale.US)
        if (activeTransactions.putIfAbsent(key, txnId) != null) {
            lock.unlock()
            return ReplaceResult(ReplaceStatus.REJECTED_BUSY, "Project has an active transaction")
        }

        try {
            // Ensure any stale prior crash state on this project is settled first
            recoverProjectInternal(projectDir)

            val targetPage = File(projectDir, targetPageName)
            if (!targetPage.exists() || !targetPage.isFile) {
                return ReplaceResult(ReplaceStatus.CONFLICT_ORIGINAL_CHANGED, "Original page no longer exists")
            }

            // Pre-transaction Optimistic Concurrency Check
            val (initialDiskHash, initialDiskSize) = computeSha256AndSize(targetPage)
            if (initialDiskHash != normalizedExpectedOrigHash || initialDiskSize != expectedOrigSize) {
                return ReplaceResult(
                    ReplaceStatus.CONFLICT_ORIGINAL_CHANGED,
                    "Original page changed on disk during editing; aborting overwrite"
                )
            }

            val newSha256 = computeBytesSha256(newJpegBytes)
            val newSize = newJpegBytes.size.toLong()
            val timestamp = System.currentTimeMillis()

            val newTmp = newTmpFile(projectDir, targetPageName)
            val bakTmp = bakTmpFile(projectDir, targetPageName)
            val slotA = slotAFile(projectDir, targetPageName)
            val slotB = slotBFile(projectDir, targetPageName)

            // Step 1: Write & verify new.tmp, then commit Slot A = PREPARED (seq=1)
            writeBytesWithSync(newTmp, newJpegBytes)
            triggerDebugFault("AFTER_NEW_TMP_SYNC")

            if (!validateJpegStrict(newTmp, expectedSha256 = newSha256, expectedSize = newSize)) {
                newTmp.delete()
                return ReplaceResult(ReplaceStatus.INVALID_INPUT, "Encoded JPEG failed strict integrity check")
            }

            val preparedRec = TxnManifestRecord(
                txnId = txnId,
                seq = 1,
                targetFile = targetPageName,
                state = TxnState.PREPARED,
                origSha256 = normalizedExpectedOrigHash,
                origSize = expectedOrigSize,
                newSha256 = newSha256,
                newSize = newSize,
                timestamp = timestamp
            )
            writeManifestSlotAtomic(projectDir, slotA, preparedRec)
            triggerDebugFault("AFTER_SLOT_A_PREPARED")

            // Step 2: Copy original page (do NOT move yet) to bak.tmp, verify hash, commit Slot B = BACKUP_CREATED (seq=2)
            copyFileWithSync(targetPage, bakTmp)
            triggerDebugFault("AFTER_BAK_COPY_SYNC")

            if (!validateJpegStrict(bakTmp, expectedSha256 = normalizedExpectedOrigHash, expectedSize = expectedOrigSize)) {
                bakTmp.delete()
                return ReplaceResult(ReplaceStatus.IO_OR_FSYNC_FAILED, "Backup copy failed SHA-256 verification")
            }

            val backupRec = preparedRec.copy(seq = 2, state = TxnState.BACKUP_CREATED)
            writeManifestSlotAtomic(projectDir, slotB, backupRec)
            triggerDebugFault("AFTER_SLOT_B_BACKUP")

            // Step 3: Re-verify original page right before atomic promotion
            val (prePromoteHash, prePromoteSize) = computeSha256AndSize(targetPage)
            val (bakCheckHash, _) = computeSha256AndSize(bakTmp)
            if (prePromoteHash != normalizedExpectedOrigHash ||
                prePromoteSize != expectedOrigSize ||
                bakCheckHash != normalizedExpectedOrigHash
            ) {
                return ReplaceResult(
                    ReplaceStatus.CONFLICT_ORIGINAL_CHANGED,
                    "Original page hash changed immediately before promotion; aborting"
                )
            }

            // Atomic replacement without deleting targetPage first
            atomicRename(newTmp, targetPage)
            triggerDebugFault("AFTER_NEW_PROMOTED_RENAME")

            if (!validateJpegStrict(targetPage, expectedSha256 = newSha256, expectedSize = newSize)) {
                return ReplaceResult(ReplaceStatus.IO_OR_FSYNC_FAILED, "Promoted page failed post-rename verification")
            }

            val promotedRec = preparedRec.copy(seq = 3, state = TxnState.NEW_PROMOTED)
            writeManifestSlotAtomic(projectDir, slotA, promotedRec)
            triggerDebugFault("AFTER_SLOT_A_PROMOTED")

            // Step 4: Mandatory directory sync before COMMITTED (seq=4)
            triggerDebugFault("BEFORE_COMMIT_DIR_FSYNC")
            syncDirectoryMandatory(projectDir)

            val committedRec = preparedRec.copy(seq = 4, state = TxnState.COMMITTED)
            writeManifestSlotAtomic(projectDir, slotB, committedRec)
            triggerDebugFault("AFTER_SLOT_B_COMMITTED")

            // Step 5: Controlled cleanup only after COMMITTED + newSha256 + dir fsync succeeded
            forwardCleanupOrdered(projectDir, targetPageName)

            return ReplaceResult(
                status = ReplaceStatus.SUCCESS,
                message = "Page saved safely",
                newSha256 = newSha256,
                newSize = newSize
            )
        } catch (e: Exception) {
            return ReplaceResult(
                status = ReplaceStatus.IO_OR_FSYNC_FAILED,
                message = "Save interrupted safely: ${e.message}"
            )
        } finally {
            activeTransactions.remove(key, txnId)
            lock.unlock()
        }
    }

    // -------------------------------------------------------------------------
    // Conservative Crash Recovery State Machine
    // -------------------------------------------------------------------------

    fun recoverProjectIfIdle(projectDir: File) {
        if (!projectDir.exists() || !projectDir.isDirectory) return
        val key = lockKey(projectDir)
        if (activeTransactions.containsKey(key)) return

        tryWithProjectLock(projectDir) {
            if (activeTransactions.containsKey(key)) return@tryWithProjectLock
            recoverProjectInternal(projectDir)
        }
    }

    private fun recoverProjectInternal(projectDir: File) {
        val files = projectDir.listFiles() ?: return
        val candidatePages = LinkedHashSet<String>()

        for (f in files) {
            val name = f.name
            when {
                name.endsWith(".txn.a.json") -> candidatePages.add(name.removeSuffix(".txn.a.json"))
                name.endsWith(".txn.b.json") -> candidatePages.add(name.removeSuffix(".txn.b.json"))
                name.endsWith(".txn.tmp") -> candidatePages.add(name.removeSuffix(".txn.tmp"))
                name.endsWith(".new.tmp") -> candidatePages.add(name.removeSuffix(".new.tmp"))
                name.endsWith(".bak.tmp") -> candidatePages.add(name.removeSuffix(".bak.tmp"))
                name.endsWith(".restore.tmp") -> candidatePages.add(name.removeSuffix(".restore.tmp"))
            }
        }

        for (targetPageName in candidatePages) {
            if (!isValidPageFileName(targetPageName)) continue
            recoverSinglePageTransaction(projectDir, targetPageName)
        }
    }

    private fun recoverSinglePageTransaction(projectDir: File, targetPageName: String) {
        val targetPage = File(projectDir, targetPageName)
        val slotAFile = slotAFile(projectDir, targetPageName)
        val slotBFile = slotBFile(projectDir, targetPageName)
        val bakTmp = bakTmpFile(projectDir, targetPageName)
        val newTmp = newTmpFile(projectDir, targetPageName)
        val restoreTmp = restoreTmpFile(projectDir, targetPageName)
        val txnTmp = txnTmpFile(projectDir, targetPageName)

        val slotAExists = slotAFile.exists()
        val slotBExists = slotBFile.exists()

        val slotA = readAndValidateManifestSlot(slotAFile, targetPageName)
        val slotB = readAndValidateManifestSlot(slotBFile, targetPageName)

        // Check for corrupt/tampered slots (file exists on disk but fails strict validation)
        val slotACorrupt = slotAExists && slotA == null
        val slotBCorrupt = slotBExists && slotB == null

        if (slotACorrupt || slotBCorrupt) {
            handleAmbiguousStateNonDestructive(projectDir, targetPage, bakTmp)
            return
        }

        // Determine authoritative record across Slot A & Slot B
        val auth: TxnManifestRecord? = when {
            slotA == null && slotB == null -> {
                // C1: Both missing while temp files exist -> Ambiguous; never auto-delete
                handleAmbiguousStateNonDestructive(projectDir, targetPage, bakTmp)
                return
            }
            slotA != null && slotB == null -> slotA
            slotA == null && slotB != null -> slotB
            else -> {
                // Both valid: verify identical transaction identity and distinct monotonic seq
                val a = slotA!!
                val b = slotB!!
                if (a.txnId != b.txnId ||
                    a.targetFile != b.targetFile ||
                    a.origSha256 != b.origSha256 ||
                    a.origSize != b.origSize ||
                    a.newSha256 != b.newSha256 ||
                    a.newSize != b.newSize ||
                    a.seq == b.seq
                ) {
                    handleAmbiguousStateNonDestructive(projectDir, targetPage, bakTmp)
                    return
                }
                if (a.seq > b.seq) a else b
            }
        }

        val record = auth ?: return

        try {
            when (record.state) {
                TxnState.PREPARED -> {
                    // PREPARED is never committed. Even if targetPage already holds newSha256,
                    // roll back if bak.tmp is valid; otherwise verify original is intact.
                    if (bakTmp.exists()) {
                        if (validateJpegStrict(bakTmp, record.origSha256, record.origSize)) {
                            transactionalRestoreFromBackup(projectDir, targetPage, bakTmp, restoreTmp, record)
                            rollbackCleanupOrdered(projectDir, targetPageName)
                        } else if (validateJpegStrict(targetPage, record.origSha256, record.origSize)) {
                            // Backup copy was incomplete; original page is intact
                            rollbackCleanupOrdered(projectDir, targetPageName)
                        } else {
                            handleAmbiguousStateNonDestructive(projectDir, targetPage, bakTmp)
                        }
                    } else if (validateJpegStrict(targetPage, record.origSha256, record.origSize)) {
                        rollbackCleanupOrdered(projectDir, targetPageName)
                    } else {
                        handleAmbiguousStateNonDestructive(projectDir, targetPage, bakTmp)
                    }
                }

                TxnState.BACKUP_CREATED -> {
                    if (bakTmp.exists()) {
                        if (validateJpegStrict(bakTmp, record.origSha256, record.origSize)) {
                            transactionalRestoreFromBackup(projectDir, targetPage, bakTmp, restoreTmp, record)
                            rollbackCleanupOrdered(projectDir, targetPageName)
                        } else {
                            handleAmbiguousStateNonDestructive(projectDir, targetPage, bakTmp)
                        }
                    } else if (validateJpegStrict(targetPage, record.origSha256, record.origSize)) {
                        // Completed Rollback interrupted during manifest cleanup
                        syncDirectoryMandatory(projectDir)
                        rollbackCleanupOrdered(projectDir, targetPageName)
                    } else {
                        handleAmbiguousStateNonDestructive(projectDir, targetPage, bakTmp)
                    }
                }

                TxnState.NEW_PROMOTED -> {
                    if (validateJpegStrict(targetPage, record.newSha256, record.newSize)) {
                        // New page is bit-exact verified; finalize COMMITTED (seq=4)
                        syncDirectoryMandatory(projectDir)
                        val committedRec = record.copy(seq = 4, state = TxnState.COMMITTED)
                        writeManifestSlotAtomic(projectDir, slotBFile, committedRec)
                        forwardCleanupOrdered(projectDir, targetPageName)
                    } else if (bakTmp.exists() &&
                        validateJpegStrict(bakTmp, record.origSha256, record.origSize)
                    ) {
                        // Promoted page was truncated/corrupt -> restore original from bak.tmp
                        transactionalRestoreFromBackup(projectDir, targetPage, bakTmp, restoreTmp, record)
                        rollbackCleanupOrdered(projectDir, targetPageName)
                    } else if (!bakTmp.exists() &&
                        validateJpegStrict(targetPage, record.origSha256, record.origSize)
                    ) {
                        // Completed Rollback interrupted during cleanup
                        syncDirectoryMandatory(projectDir)
                        rollbackCleanupOrdered(projectDir, targetPageName)
                    } else {
                        handleAmbiguousStateNonDestructive(projectDir, targetPage, bakTmp)
                    }
                }

                TxnState.COMMITTED -> {
                    if (validateJpegStrict(targetPage, record.newSha256, record.newSize)) {
                        syncDirectoryMandatory(projectDir)
                        forwardCleanupOrdered(projectDir, targetPageName)
                    } else {
                        handleAmbiguousStateNonDestructive(projectDir, targetPage, bakTmp)
                    }
                }
            }
        } catch (_: Exception) {
            // Never delete backup or target files if recovery itself hits an IO/fsync failure
        } finally {
            // Only remove staging txnTmp if it has no valid content; never touch bakTmp here
            if (txnTmp.exists() && readAndValidateManifestSlot(txnTmp, targetPageName) == null) {
                // Keep in ambiguous states unless a clear authoritative state handled cleanup
                if (slotA != null || slotB != null) {
                    txnTmp.delete()
                }
            }
            if (newTmp.exists() && !bakTmp.exists() && !slotAFile.exists() && !slotBFile.exists()) {
                newTmp.delete()
            }
        }
    }

    /**
     * Transactional Restore: bak.tmp -> restore.tmp -> fsync -> SHA-256 verify ->
     * atomic Os.rename(restore.tmp, targetPage) -> verify -> mandatory dir fsync.
     * Never deletes targetPage prior to rename.
     */
    @Throws(IOException::class)
    private fun transactionalRestoreFromBackup(
        projectDir: File,
        targetPage: File,
        bakTmp: File,
        restoreTmp: File,
        record: TxnManifestRecord
    ) {
        if (!validateJpegStrict(bakTmp, record.origSha256, record.origSize)) {
            throw IOException("Backup file failed SHA-256 verification before restore")
        }
        if (restoreTmp.exists()) restoreTmp.delete()

        copyFileWithSync(bakTmp, restoreTmp)
        triggerDebugFault("DURING_RESTORE_TMP_WRITE")

        if (!validateJpegStrict(restoreTmp, record.origSha256, record.origSize)) {
            restoreTmp.delete()
            throw IOException("Restore staging file failed SHA-256 verification")
        }

        try {
            atomicRename(restoreTmp, targetPage)
        } catch (e: IOException) {
            restoreTmp.delete()
            throw e
        }
        triggerDebugFault("AFTER_RESTORE_RENAME_BEFORE_FSYNC")

        if (!validateJpegStrict(targetPage, record.origSha256, record.origSize)) {
            throw IOException("Restored target page failed post-rename SHA-256 check")
        }

        syncDirectoryMandatory(projectDir)
    }

    /**
     * Ambiguous State Rule: Never auto-delete bak.tmp, targetPage, or slot files.
     * Only if targetPage is missing/unreadable and bak.tmp decodes cleanly, copy bak.tmp
     * to targetPage via restore.tmp while keeping bak.tmp intact.
     */
    private fun handleAmbiguousStateNonDestructive(
        projectDir: File,
        targetPage: File,
        bakTmp: File
    ) {
        if (!validateJpegStrict(targetPage) && validateJpegStrict(bakTmp)) {
            val restoreTmp = restoreTmpFile(projectDir, targetPage.name)
            try {
                if (restoreTmp.exists()) restoreTmp.delete()
                copyFileWithSync(bakTmp, restoreTmp)
                if (validateJpegStrict(restoreTmp)) {
                    atomicRename(restoreTmp, targetPage)
                    syncDirectoryMandatory(projectDir)
                } else {
                    restoreTmp.delete()
                }
            } catch (_: Exception) {
                if (restoreTmp.exists()) restoreTmp.delete()
            }
        }
    }

    @Throws(IOException::class)
    private fun forwardCleanupOrdered(projectDir: File, targetPageName: String) {
        val bakTmp = bakTmpFile(projectDir, targetPageName)
        val newTmp = newTmpFile(projectDir, targetPageName)
        val restoreTmp = restoreTmpFile(projectDir, targetPageName)
        val txnTmp = txnTmpFile(projectDir, targetPageName)
        val slotA = slotAFile(projectDir, targetPageName)
        val slotB = slotBFile(projectDir, targetPageName)

        if (bakTmp.exists()) bakTmp.delete()
        triggerDebugFault("DURING_CLEANUP_AFTER_BAK_DELETE")

        if (newTmp.exists()) newTmp.delete()
        if (restoreTmp.exists()) restoreTmp.delete()
        if (txnTmp.exists()) txnTmp.delete()
        if (slotA.exists()) slotA.delete()
        if (slotB.exists()) slotB.delete()
        syncDirectoryMandatory(projectDir)
    }

    @Throws(IOException::class)
    private fun rollbackCleanupOrdered(projectDir: File, targetPageName: String) {
        val bakTmp = bakTmpFile(projectDir, targetPageName)
        val newTmp = newTmpFile(projectDir, targetPageName)
        val restoreTmp = restoreTmpFile(projectDir, targetPageName)
        val txnTmp = txnTmpFile(projectDir, targetPageName)
        val slotA = slotAFile(projectDir, targetPageName)
        val slotB = slotBFile(projectDir, targetPageName)

        if (bakTmp.exists()) bakTmp.delete()
        if (newTmp.exists()) newTmp.delete()
        if (restoreTmp.exists()) restoreTmp.delete()
        if (txnTmp.exists()) txnTmp.delete()

        val recA = readAndValidateManifestSlot(slotA, targetPageName)
        val recB = readAndValidateManifestSlot(slotB, targetPageName)
        val seqA = recA?.seq ?: -1
        val seqB = recB?.seq ?: -1

        // Delete lower-sequence slot before higher-sequence authoritative slot
        if (seqA <= seqB) {
            if (slotA.exists()) slotA.delete()
            if (slotB.exists()) slotB.delete()
        } else {
            if (slotB.exists()) slotB.delete()
            if (slotA.exists()) slotA.delete()
        }
        syncDirectoryMandatory(projectDir)
    }

    /**
     * Helper for safely encoding a Bitmap to JPEG bytes in memory with full validation.
     */
    fun encodeBitmapToValidatedJpegBytes(bitmap: Bitmap, quality: Int = 92): ByteArray {
        val baos = ByteArrayOutputStream()
        val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(40, 100), baos)
        if (!ok) throw IOException("Bitmap JPEG compression failed")
        val bytes = baos.toByteArray()
        if (bytes.size <= 4 ||
            (bytes[0].toInt() and 0xFF) != 0xFF ||
            (bytes[1].toInt() and 0xFF) != 0xD8 ||
            (bytes[bytes.size - 2].toInt() and 0xFF) != 0xFF ||
            (bytes[bytes.size - 1].toInt() and 0xFF) != 0xD9
        ) {
            throw IOException("Encoded JPEG bytes missing valid SOI/EOI markers")
        }
        return bytes
    }
}
