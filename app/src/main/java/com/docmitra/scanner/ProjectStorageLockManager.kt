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
                val parsed = values().firstOrNull { it.name == name } ?: return null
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
            return "$MAGIC\vert{}$txnId|$seq\vert{}$targetFile|${state.name}\vert{}$origSha256|$origSize\vert{}$newSha256|$newSize\vert{}$timestamp"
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

    @Volatile
    var debugFaultHook: ((stepName: String) -> Unit)? = null

    private fun triggerDebugFault(stepName: String) {
        debugFaultHook?.invoke(stepName)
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

    fun validateJpegStrict(
        file: File,
        expectedSha256: String? = null,
        expectedSize: Long? = null
    ): Boolean {
        if (!file.exists() || !file.isFile) return false
        val len = file.length()
        if (len <= 4L) return false
        if (expectedSize != null && len != expectedSize) return false

        val hasMarkers = try {
            RandomAccessFile(file, "r").use { raf ->
                val b0 = raf.read()
                val b1 = raf.read()
