package com.docmitra.scanner

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs
import kotlin.math.min

class PdfIdStudioActivity : AppCompatActivity() {

    private var mode = "ID_MERGE"
    private var frontBitmap: Bitmap? = null
    private var backBitmap: Bitmap? = null
    private var activeIdSide = 1
    private var isSideBySide = false
    private var tempCameraFile: File? = null

    private lateinit var ivFrontPreview: ImageView
    private lateinit var ivBackPreview: ImageView
    private lateinit var ivMergedPreview: ImageView
    private lateinit var etFileName: EditText

    private val imgToPdfUris = ArrayList<Uri>()
    private var tvImgToPdfStatus: TextView? = null

    private var selectedPdfUri: Uri? = null
    private var selectedPdfOrigKb = 0
    private var selectedPdfTotalPages = 0
    private var targetSliderKb = 200
    private val mergePdfUris = ArrayList<Uri>()
    private var tvPdfToolStatus: TextView? = null
    private var tvPdfSliderLabel: TextView? = null
    private var sbPdfTargetKb: SeekBar? = null
    private var etPageRange: EditText? = null

    private val camPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) openCamNow() else Toast.makeText(this, "Camera permission required", Toast.LENGTH_SHORT).show()
    }

    private val camLauncher = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = tempCameraFile
        if (ok && f != null && f.exists() && f.length() > 0) {
            val bmp = decodeFileSafe(f, 2000)
            f.delete()
            if (bmp != null) openCropPopup(bmp)
        }
    }

    private val singleGalPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && uri.scheme == "content") {
            decodeUriSafe(uri, 2000)?.let { openCropPopup(it) }
        }
    }

    private val multiImgToPdfPicker = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (!uris.isNullOrEmpty()) {
            imgToPdfUris.clear()
            imgToPdfUris.addAll(uris.filter { it.scheme == "content" }.take(30))
            tvImgToPdfStatus?.text = if (imgToPdfUris.isNotEmpty()) {
                "${imgToPdfUris.size} Photo(s) selected! Tap Save or Share PDF"
            } else {
                "No valid photos selected"
            }
        }
    }

    private val singlePdfPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && uri.scheme == "content") {
            selectedPdfUri = uri
            val info = getPdfInfo(uri)
            selectedPdfTotalPages = info.first
            selectedPdfOrigKb = info.second
            val maxKb = selectedPdfOrigKb.coerceAtLeast(100)
            targetSliderKb = (maxKb / 2).coerceIn(50, maxKb)
            sbPdfTargetKb?.max = (maxKb - 50).coerceAtLeast(50)
            sbPdfTargetKb?.progress = (targetSliderKb - 50).coerceAtLeast(0)
            tvPdfSliderLabel?.text = "Target Size: $targetSliderKb KB (Original: ${selectedPdfOrigKb} KB)"
            tvPdfToolStatus?.text = if (mode == "SPLIT_PDF") {
                "PDF Loaded: ${info.first} Pages (${info.second} KB)\nEnter page numbers below (e.g. 1, 3, 5-8)"
            } else {
                "PDF: ${info.first} Page(s) • Size: ${info.second} KB\nTap preset KB button or slide bar below"
            }
        }
    }

    private val multiPdfPicker = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (!uris.isNullOrEmpty()) {
            mergePdfUris.addAll(uris.filter { it.scheme == "content" })
            tvPdfToolStatus?.text = "${mergePdfUris.size} PDF(s) ready! Tap 'Merge & Share'"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        mode = intent.getStringExtra("MODE") ?: "ID_MERGE"

        val d = resources.displayMetrics.density
        val dp = { v: Int -> (v * d).toInt() }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF1F5F9.toInt())
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF14532D.toInt())
            setPadding(dp(8), dp(8), dp(12), dp(8))
        }

        val btnBack = MaterialButton(this).apply {
            text = "←"; textSize = 18f; minWidth = dp(40); minimumWidth = dp(40)
            insetTop = 0; insetBottom = 0; setPadding(0, 0, 0, 0)
            setTextColor(0xFFFFFFFF.toInt()); setBackgroundColor(0x00000000)
            setOnClickListener { finish() }
        }

        val tvTitle = TextView(this).apply {
            text = when (mode) {
                "IMG_TO_PDF" -> "Image to PDF Maker"
                "SPLIT_PDF" -> "Split / Extract PDF Pages"
                "PDF_TOOLS" -> "PDF Compress, Merge & Lock"
                else -> "ID Card Front & Back Merger"
            }
            textSize = 15.5f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            setTextColor(0xFFFFFFFF.toInt()); setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        topBar.addView(btnBack); topBar.addView(tvTitle); root.addView(topBar)

        val scroll = ScrollView(this).apply { layoutParams = LinearLayout.LayoutParams(-1, 0, 1f) }
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(10), dp(12), dp(24)) }

        val stamp = SimpleDateFormat("ddMM_HHmm", Locale.getDefault()).format(Date())
        etFileName = EditText(this).apply {
            setText(
                when (mode) {
                    "IMG_TO_PDF" -> "Photos_$stamp"
                    "SPLIT_PDF" -> "Extract_$stamp"
                    "PDF_TOOLS" -> "Comp_$stamp"
                    else -> "ID_$stamp"
                }
            )
            hint = "Enter file name"; textSize = 14f; isSingleLine = true
            setTextColor(0xFF0F172A.toInt()); setBackgroundColor(0xFFFFFFFF.toInt())
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
        }
        body.addView(etFileName)

        when (mode) {
            "IMG_TO_PDF" -> setupImgToPdfUi(body, dp)
            "ID_MERGE" -> setupIdUi(body, dp, d)
            "SPLIT_PDF" -> setupSplitPdfUi(body, dp)
            else -> setupPdfToolsUi(body, dp)
        }

        scroll.addView(body); root.addView(scroll); setContentView(root)
    }

    private fun mkBtn(txt: String, bg: Int, fg: Int, sz: Float, dp: (Int) -> Int) = MaterialButton(this).apply {
        text = txt; textSize = sz; isAllCaps = false; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        minWidth = 0; minimumWidth = 0; insetTop = 0; insetBottom = 0
        setPadding(dp(6), 0, dp(6), 0); setTypeface(null, Typeface.BOLD)
        setTextColor(fg); setBackgroundColor(bg)
    }

    // --- 0. IMAGE TO PDF MAKER ---
    private fun setupImgToPdfUi(body: LinearLayout, dp: (Int) -> Int) {
        tvImgToPdfStatus = TextView(this).apply {
            text = "Step 1: Select one or more photos from Gallery"; textSize = 12.5f; gravity = Gravity.CENTER
            setTextColor(0xFF14532D.toInt()); setTypeface(null, Typeface.BOLD); setBackgroundColor(0xFFDCFCE7.toInt())
            setPadding(dp(10), dp(10), dp(10), dp(10)); layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
        }
        body.addView(tvImgToPdfStatus)

        body.addView(mkBtn("🖼 Select Photos from Gallery", 0xFFEA580C.toInt(), -1, 13.5f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(46)).apply { bottomMargin = dp(12) }
            setOnClickListener { multiImgToPdfPicker.launch("image/*") }
        })

        val actRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actRow.addView(mkBtn("✓ Save to Docs", 0xFF14532D.toInt(), -1, 12.5f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) }
            setOnClickListener { buildPdfFromImages(shareAfter = false) }
        })
        actRow.addView(mkBtn("Create & Share PDF", 0xFFEA580C.toInt(), -1, 12.5f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            setOnClickListener { buildPdfFromImages(shareAfter = true) }
        })
        body.addView(actRow)
    }

    private fun buildPdfFromImages(shareAfter: Boolean) {
        if (imgToPdfUris.isEmpty()) {
            Toast.makeText(this, "Select photos first", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val name = cleanName(etFileName.text.toString(), "Images_PDF")
            val dir = File(filesDir, "DocMitra/Projects/$name").apply { mkdirs() }
            val outPdf = File(cacheDir, "$name.pdf")
            val doc = PdfDocument()
            var addedCount = 0

            for (uri in imgToPdfUris) {
                val bmp = decodeUriSafe(uri, 2400) ?: continue
                addedCount++
                FileOutputStream(File(dir, String.format(Locale.US, "page_%04d.jpg", addedCount))).use {
                    bmp.compress(Bitmap.CompressFormat.JPEG, 95, it)
                }
                val pageInfo = PdfDocument.PageInfo.Builder(bmp.width, bmp.height, addedCount).create()
                val page = doc.startPage(pageInfo)
                page.canvas.drawBitmap(bmp, 0f, 0f, null)
                doc.finishPage(page)
                bmp.recycle()
            }

            if (addedCount == 0) {
                doc.close()
                Toast.makeText(this, "Could not read selected photos", Toast.LENGTH_SHORT).show()
                return
            }

            dir.setLastModified(System.currentTimeMillis())
            FileOutputStream(outPdf).use { doc.writeTo(it) }
            doc.close()

            if (shareAfter) {
                sharePdf(outPdf)
            } else {
                Toast.makeText(this, "Saved $addedCount page(s) in '$name'!", Toast.LENGTH_LONG).show()
                finish()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "PDF error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    // --- 1. ID CARD MERGER ---
    private fun setupIdUi(body: LinearLayout, dp: (Int) -> Int, d: Float) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
        }

        fun sideBox(lbl: String, side: Int): Pair<MaterialCardView, ImageView> {
            val card = MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(135), 1f).apply { if (side == 1) marginEnd = dp(6) else marginStart = dp(6) }
                radius = 12f * d; cardElevation = 2f * d; setCardBackgroundColor(0xFFFFFFFF.toInt())
                strokeColor = 0xFF14532D.toInt(); strokeWidth = (1.5f * d).toInt()
            }
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(8), dp(8), dp(8), dp(8)) }
            val h = TextView(this).apply { text = lbl; textSize = 12f; setTypeface(null, Typeface.BOLD); setTextColor(0xFF14532D.toInt()) }
            val iv = ImageView(this).apply { layoutParams = LinearLayout.LayoutParams(-1, 0, 1f); scaleType = ImageView.ScaleType.FIT_CENTER; setImageResource(android.R.drawable.ic_menu_add) }
            val t = TextView(this).apply { text = "Tap to Add"; textSize = 11f; setTextColor(0xFFEA580C.toInt()); setTypeface(null, Typeface.BOLD) }
            col.addView(h); col.addView(iv); col.addView(t); card.addView(col)
            card.setOnClickListener { activeIdSide = side; showIdSourceMenu() }
            return Pair(card, iv)
        }

        val (c1, iv1) = sideBox("1. FRONT SIDE", 1)
        val (c2, iv2) = sideBox("2. BACK SIDE", 2)
        ivFrontPreview = iv1; ivBackPreview = iv2
        row.addView(c1); row.addView(c2); body.addView(row)

        val layRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) } }
        layRow.addView(mkBtn("Top & Bottom (A4)", 0xFF14532D.toInt(), -1, 12f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) }
            setOnClickListener { isSideBySide = false; refreshIdSheet() }
        })
        layRow.addView(mkBtn("Side by Side (A4)", 0xFF475569.toInt(), -1, 12f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
            setOnClickListener { isSideBySide = true; refreshIdSheet() }
        })
        body.addView(layRow)

        ivMergedPreview = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(280)).apply { bottomMargin = dp(10) }
            scaleType = ImageView.ScaleType.FIT_CENTER; setBackgroundColor(-1)
        }
        body.addView(ivMergedPreview)

        val sRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        sRow.addView(mkBtn("✓ Save Photo", 0xFF14532D.toInt(), -1, 13f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) }
            setOnClickListener { exportIdCard(false) }
        })
        sRow.addView(mkBtn("Share PDF", 0xFFEA580C.toInt(), -1, 13f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            setOnClickListener { exportIdCard(true) }
        })
        body.addView(sRow)
        refreshIdSheet()
    }

    private fun showIdSourceMenu() {
        val ex = if (activeIdSide == 1) frontBitmap else backBitmap
        val opts = if (ex != null) arrayOf("📷 Camera", "🖼 Gallery", "✂️ Re-Crop") else arrayOf("📷 Camera", "🖼 Gallery")
        AlertDialog.Builder(this).setTitle(if (activeIdSide == 1) "FRONT Side" else "BACK Side").setItems(opts) { _, w ->
            when (w) {
                0 -> {
                    if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) openCamNow()
                    else camPermLauncher.launch(Manifest.permission.CAMERA)
                }
                1 -> singleGalPicker.launch("image/*")
                2 -> ex?.let { openCropPopup(it) }
            }
        }.show()
    }

    private fun openCamNow() {
        val f = File(cacheDir, "cam_${System.currentTimeMillis()}.jpg")
        tempCameraFile = f
        camLauncher.launch(FileProvider.getUriForFile(this, "${packageName}.fileprovider", f))
    }

    private fun openCropPopup(src: Bitmap) {
        var work = src
        val dp = { v: Int -> (v * resources.displayMetrics.density).toInt() }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF0F172A.toInt()); setPadding(dp(10), dp(10), dp(10), dp(10)) }
        val cv = SimpleCropView(this).apply { layoutParams = LinearLayout.LayoutParams(-1, dp(300)); setBmp(work) }
        var dlg: AlertDialog? = null
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
        bar.addView(mkBtn("↻ Rotate", 0xFF334155.toInt(), -1, 12f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) }
            setOnClickListener {
                val m = Matrix().apply { postRotate(90f) }
                work = Bitmap.createBitmap(work, 0, 0, work.width, work.height, m, true); cv.setBmp(work)
            }
        })
        bar.addView(mkBtn("✓ Apply", 0xFF16A34A.toInt(), -1, 12f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1.2f)
            setOnClickListener {
                val c = cv.crop()
                if (activeIdSide == 1) { frontBitmap = c; ivFrontPreview.setImageBitmap(c) } else { backBitmap = c; ivBackPreview.setImageBitmap(c) }
                refreshIdSheet(); dlg?.dismiss()
            }
        })
        box.addView(cv); box.addView(bar)
        dlg = AlertDialog.Builder(this).setTitle("Crop ID Card").setView(box).setNegativeButton("Cancel", null).create()
        dlg.show()
    }

    private fun renderIdA4(): Bitmap {
        val sheet = Bitmap.createBitmap(1240, 1754, Bitmap.Config.ARGB_8888)
        val c = Canvas(sheet); c.drawColor(Color.WHITE)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val g = Paint().apply { color = Color.LTGRAY; style = Paint.Style.STROKE; strokeWidth = 2f }
        fun fit(b: Bitmap, s: RectF) {
            val r = b.width.toFloat() / b.height.coerceAtLeast(1)
            val sr = s.width() / s.height()
            val dw = if (r > sr) s.width() else s.height() * r
            val dh = if (r > sr) dw / r else s.height()
            val l = s.left + (s.width() - dw) / 2f; val t = s.top + (s.height() - dh) / 2f
            c.drawBitmap(b, null, RectF(l, t, l + dw, t + dh), p)
        }
        val s1 = if (!isSideBySide) RectF(170f, 180f, 1070f, 750f) else RectF(60f, 260f, 600f, 605f)
        val s2 = if (!isSideBySide) RectF(170f, 910f, 1070f, 1480f) else RectF(640f, 260f, 1180f, 605f)
        if (frontBitmap != null) fit(frontBitmap!!, s1) else c.drawRect(s1, g)
        if (backBitmap != null) fit(backBitmap!!, s2) else c.drawRect(s2, g)
        return sheet
    }

    private fun refreshIdSheet() { ivMergedPreview.setImageBitmap(renderIdA4()) }

    private fun exportIdCard(share: Boolean) {
        if (frontBitmap == null && backBitmap == null) { Toast.makeText(this, "Add Front or Back first", Toast.LENGTH_SHORT).show(); return }
        val sheet = renderIdA4()
        val name = cleanName(etFileName.text.toString(), "ID_Card")
        val dir = File(filesDir, "DocMitra/Projects/$name").apply { mkdirs() }
        FileOutputStream(File(dir, "page_0001.jpg")).use { sheet.compress(Bitmap.CompressFormat.JPEG, 96, it) }
        saveGallery(sheet, "$name.jpg")
        if (share) {
            val pdf = File(cacheDir, "$name.pdf")
            val doc = PdfDocument()
            val pg = doc.startPage(PdfDocument.PageInfo.Builder(sheet.width, sheet.height, 1).create())
            pg.canvas.drawBitmap(sheet, 0f, 0f, null); doc.finishPage(pg)
            FileOutputStream(pdf).use { doc.writeTo(it) }; doc.close()
            sharePdf(pdf)
        } else { Toast.makeText(this, "Saved to App & Gallery!", Toast.LENGTH_SHORT).show(); finish() }
    }

    // --- 2. SPLIT / EXTRACT PDF PAGES ---
    private fun setupSplitPdfUi(body: LinearLayout, dp: (Int) -> Int) {
        tvPdfToolStatus = TextView(this).apply {
            text = "Step 1: Select any PDF to extract specific pages"; textSize = 12.5f; gravity = Gravity.CENTER
            setTextColor(0xFF14532D.toInt()); setTypeface(null, Typeface.BOLD); setBackgroundColor(0xFFDCFCE7.toInt())
            setPadding(dp(10), dp(10), dp(10), dp(10)); layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
        }
        body.addView(tvPdfToolStatus)

        body.addView(mkBtn("📄 Select PDF File", 0xFFEA580C.toInt(), -1, 13.5f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(46)).apply { bottomMargin = dp(12) }
            setOnClickListener { singlePdfPicker.launch("application/pdf") }
        })

        body.addView(TextView(this).apply {
            text = "Enter Page Numbers to Extract (e.g. 1, 3, 5-8):"; textSize = 12.5f
            setTypeface(null, Typeface.BOLD); setTextColor(0xFF0F172A.toInt()); setPadding(0, 0, 0, dp(4))
        })

        etPageRange = EditText(this).apply {
            hint = "Example: 1, 2, 4-6"
            textSize = 14f; isSingleLine = true
            setTextColor(0xFF0F172A.toInt()); setBackgroundColor(-1)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
        }
        body.addView(etPageRange)

        val actRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actRow.addView(mkBtn("✓ Save Extracted PDF", 0xFF14532D.toInt(), -1, 12.5f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) }
            setOnClickListener { executeSplitPdf(false) }
        })
        actRow.addView(mkBtn("Extract & Share", 0xFFEA580C.toInt(), -1, 12.5f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            setOnClickListener { executeSplitPdf(true) }
        })
        body.addView(actRow)
    }

    private fun parsePageNumbers(input: String, maxPages: Int): List<Int> {
        val result = LinkedHashSet<Int>()
        for (part in input.split(",")) {
            val token = part.trim()
            if (token.contains("-")) {
                val bounds = token.split("-")
                val start = bounds.getOrNull(0)?.trim()?.toIntOrNull() ?: continue
                val end = bounds.getOrNull(1)?.trim()?.toIntOrNull() ?: continue
                if (start <= end) {
                    for (p in start..end) if (p in 1..maxPages) result.add(p)
                }
            } else {
                val single = token.toIntOrNull() ?: continue
                if (single in 1..maxPages) result.add(single)
            }
        }
        return result.toList()
    }

    private fun executeSplitPdf(shareAfter: Boolean) {
        val uri = selectedPdfUri ?: run { Toast.makeText(this, "Select PDF first", Toast.LENGTH_SHORT).show(); return }
        val rangeStr = etPageRange?.text?.toString()?.trim() ?: ""
        if (rangeStr.isEmpty()) { Toast.makeText(this, "Enter page numbers (e.g. 1, 3-5)", Toast.LENGTH_SHORT).show(); return }

        try {
            val pfd = contentResolver.openFileDescriptor(uri, "r") ?: return
            val renderer = PdfRenderer(pfd)
            val chosenPages = parsePageNumbers(rangeStr, renderer.pageCount)
            if (chosenPages.isEmpty()) {
                renderer.close(); pfd.close()
                Toast.makeText(this, "Invalid page numbers (PDF has ${renderer.pageCount} pages)", Toast.LENGTH_SHORT).show()
                return
            }

            val name = cleanName(etFileName.text.toString(), "Extracted_PDF")
            val dir = File(filesDir, "DocMitra/Projects/$name").apply { mkdirs() }
            val outPdf = File(cacheDir, "$name.pdf")
            val doc = PdfDocument()

            chosenPages.forEachIndexed { idx, pageOneBased ->
                val pg = renderer.openPage(pageOneBased - 1)
                val w = (pg.width * 2).coerceAtMost(2200)
                val h = ((pg.height.toFloat() / pg.width) * w).toInt().coerceAtMost(3000)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
                pg.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                pg.close()

                FileOutputStream(File(dir, String.format(Locale.US, "page_%04d.jpg", idx + 1))).use {
                    bmp.compress(Bitmap.CompressFormat.JPEG, 95, it)
                }
                val pdfPage = doc.startPage(PdfDocument.PageInfo.Builder(bmp.width, bmp.height, idx + 1).create())
                pdfPage.canvas.drawBitmap(bmp, 0f, 0f, null)
                doc.finishPage(pdfPage)
                bmp.recycle()
            }
            renderer.close(); pfd.close()
            dir.setLastModified(System.currentTimeMillis())
            FileOutputStream(outPdf).use { doc.writeTo(it) }; doc.close()

            if (shareAfter) sharePdf(outPdf)
            else { Toast.makeText(this, "Saved ${chosenPages.size} extracted page(s) in App!", Toast.LENGTH_LONG).show(); finish() }
        } catch (e: Exception) {
            Toast.makeText(this, "Split error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    // --- 3. PDF COMPRESS, MERGE & LOCK ---
    private fun setupPdfToolsUi(body: LinearLayout, dp: (Int) -> Int) {
        tvPdfToolStatus = TextView(this).apply {
            text = "Step 1: Select a PDF below to Compress, Merge, or Lock"; textSize = 12.5f; gravity = Gravity.CENTER
            setTextColor(0xFF14532D.toInt()); setTypeface(null, Typeface.BOLD); setBackgroundColor(0xFFDCFCE7.toInt())
            setPadding(dp(10), dp(10), dp(10), dp(10)); layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
        }
        body.addView(tvPdfToolStatus)

        body.addView(mkBtn("📄 Select PDF File to Compress", 0xFFEA580C.toInt(), -1, 13.5f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(46)).apply { bottomMargin = dp(8) }
            setOnClickListener { singlePdfPicker.launch("application/pdf") }
        })

        val tRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) } }
        listOf(100, 200, 500, 1000).forEachIndexed { i, kb ->
            tRow.addView(mkBtn(if (kb == 1000) "1 MB" else "$kb KB", 0xFF334155.toInt(), -1, 11.5f, dp).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { if (i < 3) marginEnd = dp(5) }
                setOnClickListener {
                    targetSliderKb = kb
                    sbPdfTargetKb?.progress = (kb - 50).coerceIn(0, sbPdfTargetKb?.max ?: 950)
                    tvPdfSliderLabel?.text = "Target Size: $kb KB"
                    compressToKb(kb, false)
                }
            })
        }
        body.addView(tRow)

        tvPdfSliderLabel = TextView(this).apply {
            text = "Target Size: 200 KB (Slide to adjust KB)"
            textSize = 12.5f; setTypeface(null, Typeface.BOLD); setTextColor(0xFF0F172A.toInt())
        }
        body.addView(tvPdfSliderLabel)

        sbPdfTargetKb = SeekBar(this).apply {
            max = 950
            progress = 150
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                    targetSliderKb = p + 50
                    val origTxt = if (selectedPdfOrigKb > 0) " (Original: $selectedPdfOrigKb KB)" else ""
                    tvPdfSliderLabel?.text = "Target Size: $targetSliderKb KB$origTxt"
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        body.addView(sbPdfTargetKb)

        val cAct = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) } }
        cAct.addView(mkBtn("✓ Compress & Save", 0xFF14532D.toInt(), -1, 12.5f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(6) }
            setOnClickListener { compressToKb(targetSliderKb, false) }
        })
        cAct.addView(mkBtn("Compress & Share", 0xFFEA580C.toInt(), -1, 12.5f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f)
            setOnClickListener { compressToKb(targetSliderKb, true) }
        })
        body.addView(cAct)

        val mRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) } }
        mRow.addView(mkBtn("+ Select PDFs", 0xFF1E3A8A.toInt(), -1, 12.5f, dp).apply { layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(6) }; setOnClickListener { multiPdfPicker.launch("application/pdf") } })
        mRow.addView(mkBtn("Merge & Share", 0xFF14532D.toInt(), -1, 12.5f, dp).apply { layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f); setOnClickListener { mergePdfs() } })
        body.addView(mRow)

        body.addView(mkBtn("🔒 Password Lock Selected PDF", 0xFF0F172A.toInt(), -1, 13f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(46))
            setOnClickListener { lockSelectedPdf() }
        })
    }

    private fun getPdfInfo(uri: Uri): Pair<Int, Int> {
        return try {
            val sz = contentResolver.openInputStream(uri)?.use { it.readBytes().size } ?: 0
            val pfd = contentResolver.openFileDescriptor(uri, "r") ?: return Pair(0, (sz / 1024).coerceAtLeast(1))
            val r = PdfRenderer(pfd); val cnt = r.pageCount; r.close(); pfd.close()
            Pair(cnt, (sz / 1024).coerceAtLeast(1))
        } catch (_: Exception) { Pair(0, 0) }
    }

    private fun makeCompPdf(uri: Uri, scale: Float, qual: Int): File? {
        val pfd = contentResolver.openFileDescriptor(uri, "r") ?: return null
        val r = PdfRenderer(pfd)
        val name = cleanName(etFileName.text.toString(), "Compressed_PDF")
        val out = File(cacheDir, "${name}_comp.pdf")
        val doc = PdfDocument()
        val dir = File(filesDir, "DocMitra/Projects/$name").apply { mkdirs() }

        for (i in 0 until r.pageCount) {
            val pg = r.openPage(i)
            val w = (pg.width * scale).toInt().coerceAtLeast(280)
            val h = ((pg.height.toFloat() / pg.width) * w).toInt().coerceAtLeast(380)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
            pg.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY); pg.close()
            val baos = ByteArrayOutputStream(); bmp.compress(Bitmap.CompressFormat.JPEG, qual, baos); bmp.recycle()
            val bytes = baos.toByteArray()
            FileOutputStream(File(dir, String.format(Locale.US, "page_%04d.jpg", i + 1))).use { it.write(bytes) }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { b ->
                val p = doc.startPage(PdfDocument.PageInfo.Builder(b.width, b.height, i + 1).create())
                p.canvas.drawBitmap(b, 0f, 0f, null); doc.finishPage(p); b.recycle()
            }
        }
        r.close(); pfd.close(); dir.setLastModified(System.currentTimeMillis())
        FileOutputStream(out).use { doc.writeTo(it) }; doc.close()
        return out
    }

    private fun compressToKb(targetKb: Int, shareAfter: Boolean) {
        val uri = selectedPdfUri ?: run { Toast.makeText(this, "Select PDF first", Toast.LENGTH_SHORT).show(); return }
        var res: File? = null
        val steps = listOf(
            Pair(0.95f, 85),
            Pair(0.82f, 70),
            Pair(0.68f, 55),
            Pair(0.55f, 40),
            Pair(0.42f, 28),
            Pair(0.32f, 18)
        )
        for ((sc, q) in steps) {
            val f = makeCompPdf(uri, sc, q) ?: continue
            res = f
            if (f.length() / 1024L <= targetKb) break
        }
        res?.let {
            val kb = (it.length() / 1024L).toInt().coerceAtLeast(1)
            tvPdfToolStatus?.text = "Original: ${selectedPdfOrigKb} KB → New: $kb KB (Target: $targetKb KB)"
            if (shareAfter) sharePdf(it)
            else Toast.makeText(this, "Saved ($kb KB) in App!", Toast.LENGTH_SHORT).show()
        }
    }

    private fun mergePdfs() {
        if (mergePdfUris.size < 2) { Toast.makeText(this, "Select at least 2 PDFs", Toast.LENGTH_SHORT).show(); return }
        val name = cleanName(etFileName.text.toString(), "Merged_PDF")
        val out = File(cacheDir, "${name}_merged.pdf")
        val doc = PdfDocument(); var num = 1
        for (u in mergePdfUris) {
            val pfd = contentResolver.openFileDescriptor(u, "r") ?: continue
            val r = PdfRenderer(pfd)
            for (i in 0 until r.pageCount) {
                val pg = r.openPage(i)
                val b = Bitmap.createBitmap(pg.width, pg.height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
                pg.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY); pg.close()
                val p = doc.startPage(PdfDocument.PageInfo.Builder(b.width, b.height, num++).create())
                p.canvas.drawBitmap(b, 0f, 0f, null); doc.finishPage(p); b.recycle()
            }
            r.close(); pfd.close()
        }
        FileOutputStream(out).use { doc.writeTo(it) }; doc.close(); mergePdfUris.clear(); sharePdf(out)
    }

    private fun lockSelectedPdf() {
        val uri = selectedPdfUri ?: run { Toast.makeText(this, "Select PDF first", Toast.LENGTH_SHORT).show(); return }
        val et = EditText(this).apply { hint = "Password (min 4 chars)"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
        AlertDialog.Builder(this).setTitle("Lock PDF").setView(et).setPositiveButton("Lock") { _, _ ->
            val pwd = et.text.toString()
            if (pwd.length >= 4) {
                val raw = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@setPositiveButton
                val key = SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(pwd.toByteArray()), "AES")
                val enc = Cipher.getInstance("AES").apply { init(Cipher.ENCRYPT_MODE, key) }.doFinal(raw)
                val dir = File(filesDir, "DocMitra/LockedDocs").apply { mkdirs() }
                FileOutputStream(File(dir, "${cleanName(etFileName.text.toString(), "Locked")}.enc")).use { it.write(enc) }
                tvPdfToolStatus?.text = "PDF Encrypted & Locked in Vault!"
            }
        }.setNegativeButton("Cancel", null).show()
    }

    private fun decodeFileSafe(f: File, maxD: Int): Bitmap? = try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.absolutePath, o)
        var s = 1; while (o.outWidth / s > maxD || o.outHeight / s > maxD) s *= 2
        BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = s })
    } catch (_: Exception) { null }

    private fun decodeUriSafe(u: Uri, maxD: Int): Bitmap? = try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, o) }
        var s = 1; while (o.outWidth / s > maxD || o.outHeight / s > maxD) s *= 2
        contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) }
    } catch (_: Exception) { null }

    private fun cleanName(r: String, fb: String) = r.replace("[^a-zA-Z0-9\\u0900-\\u097F_\\- ]".toRegex(), "").replace("..", "").trim().take(50).ifEmpty { fb }

    private fun saveGallery(b: Bitmap, n: String) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val v = ContentValues().apply { put(MediaStore.Images.Media.DISPLAY_NAME, n); put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg"); put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/DocMitra") }
                contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)?.let { contentResolver.openOutputStream(it)?.use { o -> b.compress(Bitmap.CompressFormat.JPEG, 96, o) } }
            }
        } catch (_: Exception) {}
    }

    private fun sharePdf(f: File) {
        val u = FileProvider.getUriForFile(this, "${packageName}.fileprovider", f)
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "application/pdf"; putExtra(Intent.EXTRA_STREAM, u); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }, "Share PDF"))
    }

    private class SimpleCropView(c: Context) : View(c) {
        private var bmp: Bitmap? = null
        private val ir = RectF(); private val cr = RectF()
        private var h = 0; private var lx = 0f; private var ly = 0f
        private val lp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFEA580C.toInt(); style = Paint.Style.STROKE; strokeWidth = 5f }
        private val dp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFEA580C.toInt(); style = Paint.Style.FILL }

        fun setBmp(b: Bitmap) { bmp = b; calc(); invalidate() }
        override fun onSizeChanged(w: Int, ht: Int, ow: Int, oh: Int) { super.onSizeChanged(w, ht, ow, oh); calc() }
        private fun calc() {
            val b = bmp ?: return; if (width <= 0 || height <= 0) return
            val s = min(width.toFloat() / b.width, height.toFloat() / b.height)
            val dw = b.width * s; val dh = b.height * s; val l = (width - dw) / 2f; val t = (height - dh) / 2f
            ir.set(l, t, l + dw, t + dh); cr.set(l + dw * 0.1f, t + dh * 0.15f, l + dw * 0.9f, t + dh * 0.85f)
        }
        override fun onDraw(c: Canvas) {
            val b = bmp ?: return; c.drawBitmap(b, null, ir, null); c.drawRect(cr, lp)
            for ((x, y) in listOf(Pair(cr.left, cr.top), Pair(cr.right, cr.top), Pair(cr.right, cr.bottom), Pair(cr.left, cr.bottom))) c.drawCircle(x, y, 20f, dp)
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val x = e.x; val y = e.y; val r = 65f
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    h = when { abs(x - cr.left) < r && abs(y - cr.top) < r -> 1; abs(x - cr.right) < r && abs(y - cr.top) < r -> 2; abs(x - cr.right) < r && abs(y - cr.bottom) < r -> 3; abs(x - cr.left) < r && abs(y - cr.bottom) < r -> 4; else -> 0 }
                    lx = x; ly = y; return h != 0
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = x - lx; val dy = y - ly
                    when (h) {
                        1 -> { cr.left = (cr.left + dx).coerceIn(ir.left, cr.right - 80f); cr.top = (cr.top + dy).coerceIn(ir.top, cr.bottom - 80f) }
                        2 -> { cr.right = (cr.right + dx).coerceIn(cr.left + 80f, ir.right); cr.top = (cr.top + dy).coerceIn(ir.top, cr.bottom - 80f) }
                        3 -> { cr.right = (cr.right + dx).coerceIn(cr.left + 80f, ir.right); cr.bottom = (cr.bottom + dy).coerceIn(cr.top + 80f, ir.bottom) }
                        4 -> { cr.left = (cr.left + dx).coerceIn(ir.left, cr.right - 80f); cr.bottom = (cr.bottom + dy).coerceIn(cr.top + 80f, ir.bottom) }
                    }
                    lx = x; ly = y; invalidate(); return true
                }
                MotionEvent.ACTION_UP -> h = 0
            }
            return false
        }
        fun crop(): Bitmap {
            val b = bmp ?: return Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
            val sx = b.width / ir.width(); val sy = b.height / ir.height()
            return Bitmap.createBitmap(b, ((cr.left - ir.left) * sx).toInt().coerceIn(0, b.width - 10), ((cr.top - ir.top) * sy).toInt().coerceIn(0, b.height - 10), (cr.width() * sx).toInt().coerceIn(10, b.width), (cr.height() * sy).toInt().coerceIn(10, b.height))
        }
    }
}
