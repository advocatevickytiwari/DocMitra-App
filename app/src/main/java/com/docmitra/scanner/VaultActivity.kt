package com.docmitra.scanner

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.text.TextUtils
import android.view.Gravity
import android.view.WindowManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.ArrayList
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class VaultActivity : AppCompatActivity() {

    private var activeFolderDir: File? = null
    private var pendingNewFolderName: String? = null
    private var tempCamFile: File? = null

    @Volatile
    private var isBusy = false
    private val vaultExec = Executors.newCachedThreadPool()

    private lateinit var vaultListContainer: LinearLayout
    private lateinit var tvVaultCount: TextView

    private val camPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) openDirectCamera()
        else Toast.makeText(this, "Camera permission required", Toast.LENGTH_SHORT).show()
    }

    private val camCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { ok ->
        val f = tempCamFile
        val targetDir = resolveTargetFolderForImport()
        if (ok && f != null && f.exists() && f.length() > 0 && targetDir != null) {
            vaultExec.execute {
                val savedPage = saveImageFileToFolder(f, targetDir)
                f.delete()
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        clearPendingImportState()
                        loadVaultFolders()
                        if (savedPage != null) {
                            Toast.makeText(this, "Added to ${targetDir.name}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        } else {
            f?.delete()
            clearPendingImportState()
        }
    }

    private val multiGalleryLauncher = registerForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        val targetDir = resolveTargetFolderForImport()
        if (!uris.isNullOrEmpty() && targetDir != null) {
            vaultExec.execute {
                var added = 0
                for (u in uris.take(30)) {
                    if (saveUriImageToFolder(u, targetDir) != null) added++
                }
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        clearPendingImportState()
                        loadVaultFolders()
                        Toast.makeText(
                            this,
                            "$added photo(s) saved in ${targetDir.name}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        } else {
            clearPendingImportState()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        val density = resources.displayMetrics.density
        val dp = { v: Int -> (v * density).toInt() }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF1F5F9.toInt())
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF14532D.toInt())
            setPadding(dp(8), dp(8), dp(10), dp(8))
        }

        val btnBack = MaterialButton(this).apply {
            text = "←"
            textSize = 18f
            minWidth = dp(40)
            minimumWidth = dp(40)
            insetTop = 0
            insetBottom = 0
            setPadding(0, 0, 0, 0)
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0x00000000)
            setOnClickListener { finish() }
        }

        val tvTitle = TextView(this).apply {
            text = "My ID Vault"
            textSize = 16f
            setTextColor(0xFFFFFFFF.toInt())
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            }
        }

        val btnNewFolder = MaterialButton(this).apply {
            text = "+ New Folder"
            textSize = 12f
            isAllCaps = false
            minWidth = 0
            insetTop = 0
            insetBottom = 0
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xFFEA580C.toInt())
            setOnClickListener { showCreateFolderDialog() }
        }

        topBar.addView(btnBack)
        topBar.addView(tvTitle)
        topBar.addView(btnNewFolder)
        root.addView(topBar)

        val infoBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFFE2E8F0.toInt())
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }

        tvVaultCount = TextView(this).apply {
            text = "Vault Folders (0)"
            textSize = 13f
            setTextColor(0xFF0F172A.toInt())
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val tvHint = TextView(this).apply {
            text = "Multi-photo + Download / Share"
            textSize = 11.5f
            setTextColor(0xFF14532D.toInt())
            setTypeface(null, Typeface.BOLD)
        }

        infoBar.addView(tvVaultCount)
        infoBar.addView(tvHint)
        root.addView(infoBar)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        vaultListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(36))
        }

        scroll.addView(vaultListContainer)
        root.addView(scroll)
        setContentView(root)

        loadVaultFolders()
    }

    override fun onResume() {
        super.onResume()
        loadVaultFolders()
    }

    override fun onDestroy() {
        vaultExec.shutdownNow()
        super.onDestroy()
    }

    private fun vaultRoot(): File {
        return File(filesDir, "DocMitra/VaultFolders").apply {
            if (!exists()) mkdirs()
        }
    }

    private fun sanitizeFolderName(raw: String): String {
        val cleaned = raw.trim()
            .replace("[^a-zA-Z0-9\\u0900-\\u097F_\\- ]".toRegex(), "")
            .replace("..", "")
            .trim()
            .take(45)
        return if (cleaned.isNotEmpty()) cleaned else {
            "Vault_" + SimpleDateFormat("ddMM_HHmm", Locale.getDefault()).format(Date())
        }
    }

    private fun showCreateFolderDialog() {
        val density = resources.displayMetrics.density
        val dp = { v: Int -> (v * density).toInt() }
        val defaultName = "Doc_" + SimpleDateFormat("ddMM_HHmm", Locale.getDefault()).format(Date())

        val input = EditText(this).apply {
            setText(defaultName)
            hint = "Folder ka naam likhen (e.g. Aadhaar_Card)"
            isSingleLine = true
            textSize = 14f
            setTextColor(0xFF0F172A.toInt())
            setHintTextColor(0xFF64748B.toInt())
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }

        AlertDialog.Builder(this)
            .setTitle("New Vault Folder")
            .setMessage("Folder ka naam dein aur usmein ek ya adhik photo jodein:")
            .setView(input)
            .setPositiveButton("Add Photos") { _, _ ->
                val folderName = sanitizeFolderName(input.text.toString())
                val folderFile = File(vaultRoot(), folderName).apply { if (!exists()) mkdirs() }
                activeFolderDir = folderFile
                pendingNewFolderName = folderName
                showPhotoSourcePicker(folderFile)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showRenameFolderDialog(folder: File) {
        val density = resources.displayMetrics.density
        val dp = { v: Int -> (v * density).toInt() }

        val input = EditText(this).apply {
            setText(folder.name)
            hint = "Naya folder naam"
            isSingleLine = true
            textSize = 14f
            setTextColor(0xFF0F172A.toInt())
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }

        AlertDialog.Builder(this)
            .setTitle("Rename Folder")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val newName = sanitizeFolderName(input.text.toString())
                val dest = File(vaultRoot(), newName)
                if (dest.absolutePath != folder.absolutePath) {
                    if (dest.exists()) {
                        Toast.makeText(this, "Is naam ka folder pehle se hai", Toast.LENGTH_SHORT).show()
                    } else if (folder.renameTo(dest)) {
                        loadVaultFolders()
                        Toast.makeText(this, "Folder renamed to $newName", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showPhotoSourcePicker(targetFolder: File) {
        activeFolderDir = targetFolder
        val options = arrayOf(
            "🖼  Pick Multiple Photos from Gallery",
            "📷  Capture Photo with Camera"
        )
        AlertDialog.Builder(this)
            .setTitle("Add to \"${targetFolder.name}\"")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> multiGalleryLauncher.launch("image/*")
                    1 -> {
                        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                            openDirectCamera()
                        } else {
                            camPermLauncher.launch(Manifest.permission.CAMERA)
                        }
                    }
                }
            }
            .setNegativeButton("Cancel") { _, _ ->
                cleanupEmptyPendingFolder()
                clearPendingImportState()
                loadVaultFolders()
            }
            .show()
    }

    private fun resolveTargetFolderForImport(): File? {
        val current = activeFolderDir
        if (current != null) {
            if (!current.exists()) current.mkdirs()
            return current
        }
        val fallbackName = pendingNewFolderName ?: return null
        return File(vaultRoot(), sanitizeFolderName(fallbackName)).apply { if (!exists()) mkdirs() }
    }

    private fun cleanupEmptyPendingFolder() {
        val name = pendingNewFolderName ?: return
        val dir = File(vaultRoot(), sanitizeFolderName(name))
        val hasPhotos = dir.listFiles { f -> f.isFile && f.extension.equals("jpg", true) }?.isNotEmpty() == true
        if (dir.exists() && !hasPhotos) {
            dir.deleteRecursively()
        }
    }

    private fun clearPendingImportState() {
        activeFolderDir = null
        pendingNewFolderName = null
    }

    private fun openDirectCamera() {
        try {
            val f = File(cacheDir, "vault_cam_${System.currentTimeMillis()}.jpg")
            tempCamFile = f
            val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", f)
            camCaptureLauncher.launch(uri)
        } catch (e: Exception) {
            Toast.makeText(this, "Camera error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun nextPageFile(folder: File): File {
        val existing = folder.listFiles { f -> f.isFile && f.extension.equals("jpg", true) }?.size ?: 0
        var idx = existing + 1
        var out = File(folder, String.format(Locale.US, "page_%03d.jpg", idx))
        while (out.exists()) {
            idx++
            out = File(folder, String.format(Locale.US, "page_%03d.jpg", idx))
        }
        return out
    }

    private fun saveImageFileToFolder(srcFile: File, folder: File): File? {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(srcFile.absolutePath, opts)
            var sample = 1
            while (opts.outWidth / sample > 1800 || opts.outHeight / sample > 1800) sample *= 2
            val bmp = BitmapFactory.decodeFile(srcFile.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            val dst = nextPageFile(folder)
            FileOutputStream(dst).use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
                out.flush()
            }
            bmp.recycle()
            if (dst.exists() && dst.length() > 0) dst else null
        } catch (_: Exception) {
            null
        }
    }

    private fun saveUriImageToFolder(uri: Uri, folder: File): File? {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            var sample = 1
            while (opts.outWidth / sample > 1800 || opts.outHeight / sample > 1800) sample *= 2
            val bmp = contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: return null
            val dst = nextPageFile(folder)
            FileOutputStream(dst).use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
                out.flush()
            }
            bmp.recycle()
            if (dst.exists() && dst.length() > 0) dst else null
        } catch (_: Exception) {
            null
        }
    }

    private fun loadVaultFolders() {
        vaultListContainer.removeAllViews()
        val folders = vaultRoot().listFiles { f -> f.isDirectory }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()

        tvVaultCount.text = "Vault Folders (${folders.size})"

        val density = resources.displayMetrics.density
        val dp = { v: Int -> (v * density).toInt() }

        if (folders.isEmpty()) {
            vaultListContainer.addView(TextView(this).apply {
                text = "Abhi koi folder nahi hai.\nUpar '+ New Folder' dabayen, folder ka naam rakhen aur ek ya adhik photo jodein."
                textSize = 13.5f
                setTextColor(0xFF64748B.toInt())
                gravity = Gravity.CENTER
                setPadding(dp(20), dp(50), dp(20), dp(20))
            })
            return
        }

        for (folder in folders) {
            val pages = folder.listFiles { f -> f.isFile && f.extension.equals("jpg", true) }
                ?.sortedBy { it.name }
                ?: emptyList()

            val card = MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
                radius = dp(12).toFloat()
                cardElevation = dp(1).toFloat()
                setCardBackgroundColor(0xFFFFFFFF.toInt())
                strokeColor = 0xFFE2E8F0.toInt()
                strokeWidth = dp(1)
            }

            val outerCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(12))
            }

            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }

            val thumb = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(56), dp(68))
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(0xFFF1F5F9.toInt())
                if (pages.isNotEmpty()) {
                    setImageBitmap(
                        BitmapFactory.decodeFile(
                            pages.first().absolutePath,
                            BitmapFactory.Options().apply { inSampleSize = 4 }
                        )
                    )
                } else {
                    setImageResource(android.R.drawable.ic_menu_gallery)
                }
            }

            val metaCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(12)
                }
            }

            val tvName = TextView(this).apply {
                text = folder.name
                textSize = 15f
                setTextColor(0xFF0F172A.toInt())
                setTypeface(null, Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }

            val dateStr = SimpleDateFormat("dd/MM/yy HH:mm", Locale.getDefault()).format(Date(folder.lastModified()))
            val tvSub = TextView(this).apply {
                text = "${pages.size} Photo(s) • $dateStr"
                textSize = 12f
                setTextColor(0xFF14532D.toInt())
                setTypeface(null, Typeface.BOLD)
            }

            val btnRename = MaterialButton(this).apply {
                text = "Rename"
                textSize = 11f
                isAllCaps = false
                minWidth = 0
                insetTop = 0
                insetBottom = 0
                setPadding(dp(8), dp(4), dp(8), dp(4))
                setTextColor(0xFF334155.toInt())
                setBackgroundColor(0xFFF1F5F9.toInt())
                setOnClickListener { showRenameFolderDialog(folder) }
            }

            val btnDelete = MaterialButton(this).apply {
                text = "Delete"
                textSize = 11f
                isAllCaps = false
                minWidth = 0
                insetTop = 0
                insetBottom = 0
                setPadding(dp(8), dp(4), dp(8), dp(4))
                setTextColor(0xFFB91C1C.toInt())
                setBackgroundColor(0xFFFEF2F2.toInt())
                setOnClickListener {
                    AlertDialog.Builder(this@VaultActivity)
                        .setTitle("Delete Folder?")
                        .setMessage("\"${folder.name}\" aur uski sabhi ${pages.size} photo delete ho jayengi.")
                        .setPositiveButton("Delete") { _, _ ->
                            folder.deleteRecursively()
                            loadVaultFolders()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            }

            metaCol.addView(tvName)
            metaCol.addView(tvSub)
            topRow.addView(thumb)
            topRow.addView(metaCol)
            topRow.addView(btnRename)
            topRow.addView(btnDelete)

            val actionRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }

            val btnAddPhoto = makeActionBtn("+ Add Photo", 0xFF1E3A8A.toInt(), dp).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(6) }
                setOnClickListener { showPhotoSourcePicker(folder) }
            }

            val btnDownload = makeActionBtn("⬇ Download", 0xFF14532D.toInt(), dp).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(6) }
                setOnClickListener {
                    if (pages.isEmpty()) {
                        Toast.makeText(this@VaultActivity, "Folder mein koi photo nahi hai", Toast.LENGTH_SHORT).show()
                    } else {
                        showDownloadChoices(folder, pages)
                    }
                }
            }

            val btnShare = makeActionBtn("Share", 0xFFEA580C.toInt(), dp).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
                setOnClickListener {
                    if (pages.isEmpty()) {
                        Toast.makeText(this@VaultActivity, "Folder mein koi photo nahi hai", Toast.LENGTH_SHORT).show()
                    } else {
                        showShareChoices(folder, pages)
                    }
                }
            }

            actionRow.addView(btnAddPhoto)
            actionRow.addView(btnDownload)
            actionRow.addView(btnShare)

            outerCol.addView(topRow)
            outerCol.addView(actionRow)
            card.addView(outerCol)
            vaultListContainer.addView(card)
        }
    }

    private fun makeActionBtn(label: String, bg: Int, dp: (Int) -> Int): MaterialButton {
        return MaterialButton(this).apply {
            text = label
            textSize = 11.5f
            isAllCaps = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            minWidth = 0
            minimumWidth = 0
            insetTop = 0
            insetBottom = 0
            setPadding(dp(4), 0, dp(4), 0)
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(bg)
        }
    }

    private fun showDownloadChoices(folder: File, pages: List<File>) {
        val choices = arrayOf(
            "🖼  Download All Photos (JPG in Gallery)",
            "📄  Download as PDF (Downloads/DocMitra)"
        )
        AlertDialog.Builder(this)
            .setTitle("Download \"${folder.name}\"")
            .setItems(choices) { _, which ->
                when (which) {
                    0 -> downloadPhotosToGallery(folder, pages)
                    1 -> downloadFolderAsPdf(folder, pages)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showShareChoices(folder: File, pages: List<File>) {
        val choices = arrayOf(
            if (pages.size > 1) "🖼  Share All ${pages.size} Photos (JPG)" else "🖼  Share Photo (JPG)",
            "📄  Share as Single PDF"
        )
        AlertDialog.Builder(this)
            .setTitle("Share \"${folder.name}\"")
            .setItems(choices) { _, which ->
                when (which) {
                    0 -> sharePhotosAsJpg(folder, pages)
                    1 -> shareFolderAsPdf(folder, pages)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun downloadPhotosToGallery(folder: File, pages: List<File>) {
        if (isBusy) return
        isBusy = true
        Toast.makeText(this, "Downloading ${pages.size} photo(s)...", Toast.LENGTH_SHORT).show()

        vaultExec.execute {
            var savedCount = 0
            try {
                val safeFolder = sanitizeFolderName(folder.name)
                pages.forEachIndexed { idx, file ->
                    val fileName = "${safeFolder}_Page_${idx + 1}.jpg"
                    if (saveJpegFileToGallery(file, safeFolder, fileName)) {
                        savedCount++
                    }
                }
            } catch (_: Exception) {
            }

            runOnUiThread {
                isBusy = false
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(
                        this,
                        "$savedCount of ${pages.size} photo(s) saved to Gallery/DocMitra",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun saveJpegFileToGallery(srcFile: File, subFolder: String, displayName: String): Boolean {
        return try {
            val bytes = srcFile.readBytes()
            if (bytes.isEmpty()) return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(
                        MediaStore.Images.Media.RELATIVE_PATH,
                        "${Environment.DIRECTORY_PICTURES}/DocMitra/$subFolder"
                    )
                }
                val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
                contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(bytes)
                    out.flush()
                } ?: return false
                true
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    "DocMitra/$subFolder"
                )
                if (!dir.exists() && !dir.mkdirs()) return false
                FileOutputStream(File(dir, displayName)).use { out ->
                    out.write(bytes)
                    out.flush()
                }
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun buildPdfFromPages(folder: File, pages: List<File>, destPdf: File): Boolean {
        return try {
            val pdfDoc = PdfDocument()
            pages.forEachIndexed { index, file ->
                val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return@forEachIndexed
                val pageInfo = PdfDocument.PageInfo.Builder(bmp.width, bmp.height, index + 1).create()
                val page = pdfDoc.startPage(pageInfo)
                page.canvas.drawBitmap(bmp, 0f, 0f, null)
                pdfDoc.finishPage(page)
                bmp.recycle()
            }
            FileOutputStream(destPdf).use { out ->
                pdfDoc.writeTo(out)
                out.flush()
            }
            pdfDoc.close()
            destPdf.exists() && destPdf.length() > 0
        } catch (_: Exception) {
            false
        }
    }

    private fun downloadFolderAsPdf(folder: File, pages: List<File>) {
        if (isBusy) return
        isBusy = true
        Toast.makeText(this, "Creating PDF...", Toast.LENGTH_SHORT).show()

        vaultExec.execute {
            val safeName = sanitizeFolderName(folder.name)
            val pdfName = "${safeName}.pdf"
            val tempPdf = File(cacheDir, "dl_${System.currentTimeMillis()}_$pdfName")
            val ok = buildPdfFromPages(folder, pages, tempPdf)
            var savedPublic = false

            if (ok && tempPdf.exists()) {
                savedPublic = try {
                    val bytes = tempPdf.readBytes()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val values = ContentValues().apply {
                            put(MediaStore.Downloads.DISPLAY_NAME, pdfName)
                            put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
                            put(
                                MediaStore.Downloads.RELATIVE_PATH,
                                "${Environment.DIRECTORY_DOWNLOADS}/DocMitra"
                            )
                        }
                        val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        if (uri != null) {
                            contentResolver.openOutputStream(uri)?.use { out ->
                                out.write(bytes)
                                out.flush()
                            }
                            true
                        } else false
                    } else {
                        val dir = File(
                            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                            "DocMitra"
                        )
                        if (!dir.exists()) dir.mkdirs()
                        FileOutputStream(File(dir, pdfName)).use { out ->
                            out.write(bytes)
                            out.flush()
                        }
                        true
                    }
                } catch (_: Exception) {
                    false
                }
                tempPdf.delete()
            }

            runOnUiThread {
                isBusy = false
                if (!isFinishing && !isDestroyed) {
                    if (savedPublic) {
                        Toast.makeText(
                            this,
                            "PDF saved to Downloads/DocMitra/$pdfName",
                            Toast.LENGTH_LONG
                        ).show()
                    } else {
                        Toast.makeText(this, "Could not save PDF", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun sharePhotosAsJpg(folder: File, pages: List<File>) {
        vaultExec.execute {
            val uris = ArrayList<Uri>()
            val safeFolder = sanitizeFolderName(folder.name)
            pages.forEachIndexed { idx, file ->
                try {
                    val outFile = File(cacheDir, "${safeFolder}_Page_${idx + 1}.jpg")
                    file.copyTo(outFile, overwrite = true)
                    uris.add(FileProvider.getUriForFile(this, "${packageName}.fileprovider", outFile))
                } catch (_: Exception) {
                }
            }

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (uris.isEmpty()) {
                    Toast.makeText(this, "Share error", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                if (uris.size == 1) {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "image/jpeg"
                        putExtra(Intent.EXTRA_STREAM, uris.first())
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(intent, "Share ${folder.name}"))
                } else {
                    val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                        type = "image/jpeg"
                        putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(intent, "Share ${folder.name} (${uris.size} Photos)"))
                }
            }
        }
    }

    private fun shareFolderAsPdf(folder: File, pages: List<File>) {
        if (isBusy) return
        isBusy = true
        Toast.makeText(this, "Preparing PDF to share...", Toast.LENGTH_SHORT).show()

        vaultExec.execute {
            val safeName = sanitizeFolderName(folder.name)
            val outPdf = File(cacheDir, "${safeName}.pdf")
            val ok = buildPdfFromPages(folder, pages, outPdf)

            runOnUiThread {
                isBusy = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (ok && outPdf.exists()) {
                    val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", outPdf)
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/pdf"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(intent, "Share PDF - ${folder.name}"))
                } else {
                    Toast.makeText(this, "Could not create PDF", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}
