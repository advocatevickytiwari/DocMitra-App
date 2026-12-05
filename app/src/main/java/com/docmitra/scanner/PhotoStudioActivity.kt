package com.docmitra.scanner

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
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
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.google.android.material.button.MaterialButton
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class PhotoStudioActivity : AppCompatActivity() {

    private var mode = "COMPRESS"
    private var baseBitmap: Bitmap? = null
    private var originalSizeKb: Int = 0
    private var compressedBytes: ByteArray? = null
    private var tempCamFile: File? = null

    private lateinit var ivTargetDoc: ImageView
    private lateinit var etDocName: EditText
    private lateinit var etCandidateName: EditText
    private lateinit var etDobText: EditText
    private var tvCompressStatus: TextView? = null
    private var sbQualityRef: SeekBar? = null

    private val cameraPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) openDirectCamera()
        else Toast.makeText(this, "Camera permission required", Toast.LENGTH_SHORT).show()
    }

    private val cameraCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { ok ->
        val f = tempCamFile
        if (ok && f != null && f.exists() && f.length() > 0) {
            val origKb = (f.length() / 1024L).toInt().coerceAtLeast(1)
            val bmp = decodeScaledFile(f, 1800)
            f.delete()
            if (bmp != null) {
                originalSizeKb = origKb
                setLoadedBitmap(bmp)
            }
        }
    }

    private val galleryImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null && uri.scheme == "content") {
            val origBytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
            val origKb = ((origBytes?.size ?: 0) / 1024).coerceAtLeast(1)
            decodeScaledUri(uri, 1800)?.let {
                originalSizeKb = origKb
                setLoadedBitmap(it)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )

        mode = intent.getStringExtra("MODE") ?: "COMPRESS"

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

        val defaultTitle = "ExamPhoto_${SimpleDateFormat("ddMM_HHmm", Locale.getDefault()).format(Date())}"

        etDocName = EditText(this).apply {
            setText(defaultTitle)
            hint = "Enter file name"
            textSize = 14f
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFFCBD5E1.toInt())
            setBackgroundColor(0x22FFFFFF)
            setPadding(dp(10), dp(7), dp(10), dp(7))
            isSingleLine = true
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }

        val btnPickDoc = makeCleanButton("+ Select File", 0xFFEA580C.toInt(), 0xFFFFFFFF.toInt(), 12f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(dp(104), dp(38))
            setOnClickListener { showDocumentSourceDialog() }
        }

        topBar.addView(btnBack)
        topBar.addView(etDocName)
        topBar.addView(btnPickDoc)
        root.addView(topBar)

        buildExamAndCompressUi(root, dp)

        setContentView(root)
    }

    private fun makeCleanButton(
        label: String,
        bgColor: Int,
        txtColor: Int,
        txtSize: Float,
        dp: (Int) -> Int
    ): MaterialButton {
        return MaterialButton(this).apply {
            text = label
            textSize = txtSize
            isAllCaps = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            minWidth = 0
            minimumWidth = 0
            insetTop = 0
            insetBottom = 0
            setPadding(dp(6), 0, dp(6), 0)
            setTypeface(null, Typeface.BOLD)
            setTextColor(txtColor)
            setBackgroundColor(bgColor)
        }
    }

    // ==================== EXAM PHOTO (NAME + DOB) & IMAGE COMPRESS ====================

    private fun buildExamAndCompressUi(root: LinearLayout, dp: (Int) -> Int) {
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(20))
        }

        val btnSelectBig = makeCleanButton(
            "📷  Select Photo (Camera / Gallery)",
            0xFFEA580C.toInt(),
            0xFFFFFFFF.toInt(),
            13.5f,
            dp
        ).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(46)).apply {
                bottomMargin = dp(10)
            }
            setOnClickListener { showDocumentSourceDialog() }
        }
        body.addView(btnSelectBig)

        ivTargetDoc = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(230)).apply {
                bottomMargin = dp(10)
            }
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(0xFFFFFFFF.toInt())
            setImageResource(android.R.drawable.ic_menu_gallery)
        }
        body.addView(ivTargetDoc)

        val statusTv = TextView(this).apply {
            text = "Step 1: Select a photo above to add Name & DOB or compress"
            textSize = 13.5f
            setTextColor(0xFF14532D.toInt())
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setBackgroundColor(0xFFDCFCE7.toInt())
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
        }
        tvCompressStatus = statusTv
        body.addView(statusTv)

        // Exam Photo Strip Inputs: Candidate Name & DOB / Date
        val nameDobRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            }
        }

        etCandidateName = EditText(this).apply {
            hint = "Candidate Name"
            textSize = 13f
            isSingleLine = true
            setTextColor(0xFF0F172A.toInt())
            setHintTextColor(0xFF64748B.toInt())
            setBackgroundColor(0xFFFFFFFF.toInt())
            setPadding(dp(10), dp(9), dp(10), dp(9))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.15f).apply {
                marginEnd = dp(6)
            }
        }

        etDobText = EditText(this).apply {
            hint = "DOB (e.g. 14/01/1994)"
            textSize = 13f
            isSingleLine = true
            setTextColor(0xFF0F172A.toInt())
            setHintTextColor(0xFF64748B.toInt())
            setBackgroundColor(0xFFFFFFFF.toInt())
            setPadding(dp(10), dp(9), dp(10), dp(9))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        nameDobRow.addView(etCandidateName)
        nameDobRow.addView(etDobText)
        body.addView(nameDobRow)

        val btnApplyExamStrip = makeCleanButton(
            "✓ Add Name & DOB Strip on Photo",
            0xFF1E3A8A.toInt(),
            0xFFFFFFFF.toInt(),
            12.5f,
            dp
        ).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42)).apply {
                bottomMargin = dp(12)
            }
            setOnClickListener { applyNameAndDobStrip() }
        }
        body.addView(btnApplyExamStrip)

        // Quick 1-Tap Target Size Buttons (20KB, 50KB, 100KB, 200KB)
        val presetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
        }

        val targets = listOf(20, 50, 100, 200)
        targets.forEachIndexed { idx, targetKb ->
            val b = makeCleanButton("${targetKb} KB", 0xFF334155.toInt(), 0xFFFFFFFF.toInt(), 11.5f, dp).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                    if (idx < targets.lastIndex) marginEnd = dp(5)
                }
                setOnClickListener { compressToExactTargetKb(targetKb) }
            }
            presetRow.addView(b)
        }
        body.addView(presetRow)

        val sliderLabel = TextView(this).apply {
            text = "Manual Quality Slider (Drag Left for Smaller KB):"
            textSize = 12f
            setTextColor(0xFF475569.toInt())
            setPadding(0, 0, 0, dp(4))
        }
        body.addView(sliderLabel)

        val sbQuality = SeekBar(this).apply {
            max = 95
            progress = 55
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(14)
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (baseBitmap != null) {
                        recalculateCompressedPreview(progress.coerceIn(10, 95))
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        sbQualityRef = sbQuality
        body.addView(sbQuality)

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        val btnSaveCompressed = makeCleanButton("✓ Save Photo", 0xFF14532D.toInt(), 0xFFFFFFFF.toInt(), 13f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) }
            setOnClickListener {
                val bytes = compressedBytes
                if (bytes == null || baseBitmap == null) {
                    Toast.makeText(this@PhotoStudioActivity, "Please select a photo first", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val kb = (bytes.size / 1024).coerceAtLeast(1)
                val name = "${sanitizeSimple(etDocName.text.toString(), "ExamPhoto")}_${kb}KB.jpg"
                saveRawJpegBytesToGallery(bytes, name)
                Toast.makeText(this@PhotoStudioActivity, "Saved ($kb KB) to Gallery!", Toast.LENGTH_LONG).show()
            }
        }

        val btnShareCompressed = makeCleanButton("Share Photo", 0xFFEA580C.toInt(), 0xFFFFFFFF.toInt(), 13f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            setOnClickListener {
                val bytes = compressedBytes
                if (bytes == null || baseBitmap == null) {
                    Toast.makeText(this@PhotoStudioActivity, "Please select a photo first", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val kb = (bytes.size / 1024).coerceAtLeast(1)
                val name = "${sanitizeSimple(etDocName.text.toString(), "ExamPhoto")}_${kb}KB.jpg"
                val cacheImg = File(cacheDir, name)
                FileOutputStream(cacheImg).use { it.write(bytes) }
                val uri = FileProvider.getUriForFile(
                    this@PhotoStudioActivity,
                    "${packageName}.fileprovider",
                    cacheImg
                )
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "image/jpeg"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(share, "Share Exam Photo"))
            }
        }

        actionRow.addView(btnSaveCompressed)
        actionRow.addView(btnShareCompressed)
        body.addView(actionRow)

        scroll.addView(body)
        root.addView(scroll)
    }

    private fun applyNameAndDobStrip() {
        val src = baseBitmap ?: run {
            Toast.makeText(this, "Please select a photo first", Toast.LENGTH_SHORT).show()
            return
        }
        val nameVal = etCandidateName.text.toString().trim()
        val dobVal = etDobText.text.toString().trim()
        val labelText = when {
            nameVal.isNotEmpty() && dobVal.isNotEmpty() -> "$nameVal | DOB: $dobVal"
            nameVal.isNotEmpty() -> nameVal
            dobVal.isNotEmpty() -> "DOB: $dobVal"
            else -> ""
        }
        if (labelText.isEmpty()) {
            Toast.makeText(this, "Enter Candidate Name or DOB first", Toast.LENGTH_SHORT).show()
            return
        }

        val stripHeight = (src.height * 0.16f).toInt().coerceAtLeast(48)
        val outBmp = Bitmap.createBitmap(src.width, src.height + stripHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(outBmp)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(src, 0f, 0f, null)

        val bgPaint = Paint().apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawRect(
            0f,
            src.height.toFloat(),
            src.width.toFloat(),
            (src.height + stripHeight).toFloat(),
            bgPaint
        )

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.LTGRAY
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        canvas.drawLine(0f, src.height.toFloat(), src.width.toFloat(), src.height.toFloat(), borderPaint)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = (stripHeight * 0.36f).coerceIn(16f, 44f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val textY = src.height + (stripHeight / 2f) - ((textPaint.descent() + textPaint.ascent()) / 2f)
        canvas.drawText(labelText, src.width / 2f, textY, textPaint)

        val baos = ByteArrayOutputStream()
        outBmp.compress(Bitmap.CompressFormat.JPEG, 92, baos)
        originalSizeKb = (baos.size() / 1024).coerceAtLeast(1)

        setLoadedBitmap(outBmp)
        Toast.makeText(this, "Name & DOB strip added!", Toast.LENGTH_SHORT).show()
    }

    private fun recalculateCompressedPreview(quality: Int) {
        val bmp = baseBitmap ?: return
        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, baos)
        val bytes = baos.toByteArray()
        compressedBytes = bytes
        val newKb = (bytes.size / 1024).coerceAtLeast(1)
        tvCompressStatus?.text = "Original: ${originalSizeKb} KB  →  New Size: ${newKb} KB (Quality $quality%)"
    }

    private fun compressToExactTargetKb(targetKb: Int) {
        val bmp = baseBitmap ?: run {
            Toast.makeText(this, "Please select a photo first", Toast.LENGTH_SHORT).show()
            return
        }
        var working = bmp
        var bestBytes: ByteArray? = null
        var bestQuality = 50

        for (scaleStep in 0..3) {
            for (q in 90 downTo 15 step 5) {
                val baos = ByteArrayOutputStream()
                working.compress(Bitmap.CompressFormat.JPEG, q, baos)
                val arr = baos.toByteArray()
                bestBytes = arr
                bestQuality = q
                if (arr.size / 1024 <= targetKb) {
                    compressedBytes = arr
                    sbQualityRef?.progress = bestQuality
                    val finalKb = (arr.size / 1024).coerceAtLeast(1)
                    tvCompressStatus?.text = "Original: ${originalSizeKb} KB  →  New Size: ${finalKb} KB (Target ≤ ${targetKb} KB)"
                    ivTargetDoc.setImageBitmap(BitmapFactory.decodeByteArray(arr, 0, arr.size))
                    return
                }
            }
            val nextW = (working.width * 0.72f).toInt().coerceAtLeast(240)
            val nextH = (working.height * 0.72f).toInt().coerceAtLeast(240)
            working = Bitmap.createScaledBitmap(working, nextW, nextH, true)
        }

        bestBytes?.let { arr ->
            compressedBytes = arr
            val finalKb = (arr.size / 1024).coerceAtLeast(1)
            tvCompressStatus?.text = "Original: ${originalSizeKb} KB  →  New Size: ${finalKb} KB"
        }
    }

    private fun saveRawJpegBytesToGallery(bytes: ByteArray, fileName: String) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/DocMitra")
                }
                val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                uri?.let { contentResolver.openOutputStream(it)?.use { out -> out.write(bytes) } }
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    "DocMitra"
                )
                if (!dir.exists()) dir.mkdirs()
                FileOutputStream(File(dir, fileName)).use { out -> out.write(bytes) }
            }
        } catch (_: Exception) {}
    }

    // ==================== SHARED DIALOGS & HELPERS ====================

    private fun showCleanOptionSheet(title: String, options: List<String>, onSelect: (Int) -> Unit) {
        val density = resources.displayMetrics.density
        val dp = { v: Int -> (v * density).toInt() }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(16))
        }

        var dialog: AlertDialog? = null
        options.forEachIndexed { idx, label ->
            val btn = MaterialButton(this).apply {
                text = label
                textSize = 14f
                isAllCaps = false
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setTextColor(0xFF0F172A.toInt())
                setBackgroundColor(0xFFF1F5F9.toInt())
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                setOnClickListener {
                    dialog?.dismiss()
                    onSelect(idx)
                }
            }
            container.addView(btn)
        }

        dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(container)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.show()
    }

    private fun showDocumentSourceDialog() {
        val items = listOf("📷  Take Photo with Camera", "🖼  Pick Photo from Gallery")
        showCleanOptionSheet("Select Photo", items) { which ->
            when (which) {
                0 -> {
                    if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                        openDirectCamera()
                    } else {
                        cameraPermLauncher.launch(Manifest.permission.CAMERA)
                    }
                }
                1 -> galleryImageLauncher.launch("image/*")
            }
        }
    }

    private fun openDirectCamera() {
        try {
            val f = File(cacheDir, "studio_cam_${System.currentTimeMillis()}.jpg")
            tempCamFile = f
            val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", f)
            cameraCaptureLauncher.launch(uri)
        } catch (e: Exception) {
            Toast.makeText(this, "Camera error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun setLoadedBitmap(bmp: Bitmap) {
        baseBitmap = bmp
        ivTargetDoc.setImageBitmap(bmp)
        val q = sbQualityRef?.progress?.coerceIn(10, 95) ?: 55
        recalculateCompressedPreview(q)
    }

    private fun sanitizeSimple(raw: String, fallback: String): String {
        return raw.trim()
            .replace("[^a-zA-Z0-9\\u0900-\\u097F_\\- ]".toRegex(), "")
            .replace("..", "")
            .trim()
            .take(50)
            .ifEmpty { fallback }
    }

    private fun decodeScaledFile(file: File, maxDim: Int): Bitmap? {
        return try {
            val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, b)
            var s = 1
            while (b.outWidth / s > maxDim || b.outHeight / s > maxDim) s *= 2
            BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = s })
        } catch (_: Exception) { null }
    }

    private fun decodeScaledUri(uri: Uri, maxDim: Int): Bitmap? {
        return try {
            val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, b) }
            var s = 1
            while (b.outWidth / s > maxDim || b.outHeight / s > maxDim) s *= 2
            contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s })
            }
        } catch (_: Exception) { null }
    }
}
