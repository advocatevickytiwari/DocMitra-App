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
import java.util.Date
import java.util.Locale

class VaultActivity : AppCompatActivity() {

    private var activeDocFolder: File? = null
    private var tempCamFile: File? = null
    private lateinit var docsContainer: LinearLayout
    private lateinit var tvDocCount: TextView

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
        val folder = activeDocFolder
        if (ok && f != null && f.exists() && f.length() > 0 && folder != null) {
            saveImageFileToFolder(f, folder)
            f.delete()
            loadDocs()
            Toast.makeText(this, "Photo added", Toast.LENGTH_SHORT).show()
        } else {
            f?.delete()
        }
    }

    private val multiGalleryLauncher = registerForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        val folder = activeDocFolder
        if (!uris.isNullOrEmpty() && folder != null) {
            var count = 0
            for (u in uris) {
                if (saveUriImageToFolder(u, folder) != null) count++
            }
            loadDocs()
            Toast.makeText(this, "$count photo(s) saved", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )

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

        val btnAdd = MaterialButton(this).apply {
            text = "+ Add Doc"
            textSize = 12f
            isAllCaps = false
            minWidth = 0
            insetTop = 0
            insetBottom = 0
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xFFEA580C.toInt())
            setOnClickListener { showAddDocDialog() }
        }

        topBar.addView(btnBack)
        topBar.addView(tvTitle)
        topBar.addView(btnAdd)
        root.addView(topBar)

        tvDocCount = TextView(this).apply {
            text = "Saved Documents (0)"
            textSize = 12.5f
            setTextColor(0xFF334155.toInt())
            setTypeface(null, Typeface.BOLD)
            setBackgroundColor(0xFFE2E8F0.toInt())
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        root.addView(tvDocCount)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        docsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(32))
        }

        scroll.addView(docsContainer)
        root.addView(scroll)
        setContentView(root)

        loadDocs()
    }

    override fun onResume() {
        super.onResume()
        loadDocs()
    }

    private fun vaultDir(): File {
        return File(filesDir, "DocMitra/Vault").apply {
            if (!exists()) mkdirs()
        }
    }

    private fun cleanName(raw: String): String {
        return raw.trim()
            .replace("[^a-zA-Z0-9\\u0900-\\u097F_\\- ]".toRegex(), "")
            .replace("..", "")
            .trim()
            .take(40)
            .ifEmpty {
                "Doc_" + SimpleDateFormat("ddMM_HHmm", Locale.getDefault()).format(Date())
            }
    }

    private fun showAddDocDialog() {
        val density = resources.displayMetrics.density
        val dp = { v: Int -> (v * density).toInt() }
        val defaultName = "Doc_" + SimpleDateFormat("ddMM_HHmm", Locale.getDefault()).format(Date())

        val input = EditText(this).apply {
            setText(defaultName)
            hint = "Document name"
            isSingleLine = true
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }

        AlertDialog.Builder(this)
            .setTitle("New Vault Document")
            .setView(input)
            .setPositiveButton("Select Photos") { _, _ ->
                val folder = File(vaultDir(), cleanName(input.text.toString())).apply {
                    if (!exists()) mkdirs()
                }
                activeDocFolder = folder
                showSourceDialog(folder)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showSourceDialog(folder: File) {
        activeDocFolder = folder
        val items = arrayOf("🖼  Pick Photos from Gallery", "📷  Take Photo with Camera")
        AlertDialog.Builder(this)
            .setTitle("Add Photos to ${folder.name}")
            .setItems(items) { _, which ->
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
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openDirectCamera() {
        try {
            val f = File(cacheDir, "vault_${System.currentTimeMillis()}.jpg")
            tempCamFile = f
            val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", f)
            camCaptureLauncher.launch(uri)
        } catch (e: Exception) {
            Toast.makeText(this, "Camera error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun nextPageFile(folder: File): File {
        val count = folder.listFiles { f -> f.isFile && f.extension.equals("jpg", true) }?.size ?: 0
        var n = count + 1
        var out = File(folder, String.format(Locale.US, "page_%02d.jpg", n))
        while (out.exists()) {
            n++
            out = File(folder, String.format(Locale.US, "page_%02d.jpg", n))
        }
        return out
    }

    private fun saveImageFileToFolder(src: File, folder: File): File? {
        return try {
            val bmp = BitmapFactory.decodeFile(src.absolutePath) ?: return null
            val dst = nextPageFile(folder)
            FileOutputStream(dst).use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
            }
            bmp.recycle()
            dst
        } catch (_: Exception) {
            null
        }
    }

    private fun saveUriImageToFolder(uri: Uri, folder: File): File? {
        return try {
            val bmp = contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it)
            } ?: return null
            val dst = nextPageFile(folder)
            FileOutputStream(dst).use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
            }
            bmp.recycle()
            dst
        } catch (_: Exception) {
            null
        }
    }

    private fun loadDocs() {
        docsContainer.removeAllViews()
        val folders = vaultDir().listFiles { f -> f.isDirectory }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()

        tvDocCount.text = "Saved Documents (${folders.size})"

        val density = resources.displayMetrics.density
        val dp = { v: Int -> (v * density).toInt() }

        if (folders.isEmpty()) {
            docsContainer.addView(TextView(this).apply {
                text = "No documents in Vault yet.\nTap '+ Add Doc' to save IDs or documents."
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
                setCardBackgroundColor(0xFFFFFFFF.toInt())
            }

            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(12))
            }

            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }

            val iv = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(54), dp(66))
                scaleType = ImageView.ScaleType.CENTER_CROP
                if (pages.isNotEmpty()) {
                    setImageBitmap(
                        BitmapFactory.decodeFile(
                            pages.first().absolutePath,
                            BitmapFactory.Options().apply { inSampleSize = 4 }
                        )
                    )
                }
            }

            val meta = LinearLayout(this).apply {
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

            val tvInfo = TextView(this).apply {
                text = "${pages.size} page(s)"
                textSize = 12f
                setTextColor(0xFF14532D.toInt())
            }

            val btnDel = MaterialButton(this).apply {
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
                    folder.deleteRecursively()
                    loadDocs()
                }
            }

            meta.addView(tvName)
            meta.addView(tvInfo)
            top.addView(iv)
            top.addView(meta)
            top.addView(btnDel)

            val btns = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }

            val btnMore = MaterialButton(this).apply {
                text = "+ Page"
                textSize = 12f
                isAllCaps = false
                minWidth = 0
                insetTop = 0
                insetBottom = 0
                setTextColor(0xFFFFFFFF.toInt())
                setBackgroundColor(0xFF1E3A8A.toInt())
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(8) }
                setOnClickListener { showSourceDialog(folder) }
            }

            val btnSharePdf = MaterialButton(this).apply {
                text = "Share PDF"
                textSize = 12f
                isAllCaps = false
                minWidth = 0
                insetTop = 0
                insetBottom = 0
                setTextColor(0xFFFFFFFF.toInt())
                setBackgroundColor(0xFFEA580C.toInt())
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
                setOnClickListener {
                    if (pages.isEmpty()) {
                        Toast.makeText(this@VaultActivity, "No pages to share", Toast.LENGTH_SHORT).show()
                    } else {
                        shareFolderAsPdf(folder, pages)
                    }
                }
            }

            btns.addView(btnMore)
            btns.addView(btnSharePdf)

            col.addView(top)
            col.addView(btns)
            card.addView(col)
            docsContainer.addView(card)
        }
    }

    private fun shareFolderAsPdf(folder: File, pages: List<File>) {
        try {
            val pdfDoc = PdfDocument()
            pages.forEachIndexed { idx, file ->
                val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return@forEachIndexed
                val pageInfo = PdfDocument.PageInfo.Builder(bmp.width, bmp.height, idx + 1).create()
                val page = pdfDoc.startPage(pageInfo)
                page.canvas.drawBitmap(bmp, 0f, 0f, null)
                pdfDoc.finishPage(page)
                bmp.recycle()
            }
            val outPdf = File(cacheDir, "${cleanName(folder.name)}.pdf")
            FileOutputStream(outPdf).use { pdfDoc.writeTo(outPdf.outputStream()) }
            pdfDoc.close()

            val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", outPdf)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Share PDF"))
        } catch (e: Exception) {
            Toast.makeText(this, "PDF error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
}
