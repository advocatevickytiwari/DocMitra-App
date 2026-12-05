package com.docmitra.scanner

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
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
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min

class PhotoStudioActivity : AppCompatActivity() {

    private var mode = "COMPRESS_KB"
    private var baseBitmap: Bitmap? = null
    private var currentBitmap: Bitmap? = null
    private var originalSizeKb = 0

    private lateinit var ivTargetDoc: ImageView
    private lateinit var stampOverlay: StampOverlayView
    private lateinit var stampSizeBar: LinearLayout
    private lateinit var tvSizeInfo: TextView
    private lateinit var etCustomKb: EditText
    private lateinit var etCandidateName: EditText
    private lateinit var etPhotoDate: EditText

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null && uri.scheme == "content") {
            loadImageFromUri(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )

        mode = intent.getStringExtra("MODE") ?: "COMPRESS_KB"

        val d = resources.displayMetrics.density
        val dp = { v: Int -> (v * d).toInt() }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF8FAFC.toInt())
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF0F172A.toInt())
            setPadding(dp(8), dp(8), dp(12), dp(8))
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
            text = when (mode) {
                "STAMP_SIGN" -> "Signature & Stamp Studio"
                "EXAM_PHOTO" -> "Exam Form Photo Studio"
                else -> "Photo & Image Compress (KB)"
            }
            textSize = 16f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(0xFFFFFFFF.toInt())
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val btnSelect = MaterialButton(this).apply {
            text = "Select Photo"
            textSize = 12f
            isAllCaps = false
            setTextColor(0xFF2563EB.toInt())
            setBackgroundColor(0xFFEFF6FF.toInt())
            setOnClickListener { pickImageLauncher.launch("image/*") }
        }

        topBar.addView(btnBack)
        topBar.addView(tvTitle)
        topBar.addView(btnSelect)
        root.addView(topBar)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(24))
        }

        val previewFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(260)
            )
            setBackgroundColor(0xFFE2E8F0.toInt())
        }

        ivTargetDoc = ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(android.R.drawable.ic_menu_gallery)
        }

        stampOverlay = StampOverlayView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        previewFrame.addView(ivTargetDoc)
        previewFrame.addView(stampOverlay)
        body.addView(previewFrame)

        tvSizeInfo = TextView(this).apply {
            text = "Original: -- KB  →  Output: -- KB"
            textSize = 12.5f
            gravity = Gravity.CENTER
            setTextColor(0xFF1E3A8A.toInt())
            setTypeface(null, Typeface.BOLD)
            setBackgroundColor(0xFFDBEAFE.toInt())
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        body.addView(tvSizeInfo)

        stampSizeBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(0, dp(10), 0, dp(4))
        }

        val sbScale = SeekBar(this).apply {
            max = 150
            progress = 50
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    stampOverlay.scaleVal = (progress + 25) / 100f
                    stampOverlay.invalidate()
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }

        val btnFixStamp = MaterialButton(this).apply {
            text = "✓ Fix on Paper"
            textSize = 12f
            isAllCaps = false
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xFF14532D.toInt())
            setOnClickListener { fixStampOntoPaper() }
        }

        stampSizeBar.addView(sbScale)
        stampSizeBar.addView(btnFixStamp)
        body.addView(stampSizeBar)

        if (mode == "STAMP_SIGN") {
            val stampRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12) }
            }

            val btnAddStamp = MaterialButton(this).apply {
                text = "+ Add Mohar / Stamp"
                textSize = 12.5f
                isAllCaps = false
                setTextColor(0xFFFFFFFF.toInt())
                setBackgroundColor(0xFFEA580C.toInt())
                layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(6) }
                setOnClickListener { promptStampTextDialog() }
            }

            val btnClearStamp = MaterialButton(this).apply {
                text = "Clear"
                textSize = 12.5f
                isAllCaps = false
                setTextColor(0xFF0F172A.toInt())
                setBackgroundColor(0xFFE2E8F0.toInt())
                layoutParams = LinearLayout.LayoutParams(0, dp(44), 0.6f)
                setOnClickListener {
                    stampOverlay.clear()
                    stampSizeBar.visibility = View.GONE
                }
            }

            stampRow.addView(btnAddStamp)
            stampRow.addView(btnClearStamp)
            body.addView(stampRow)
        } else {
            etCandidateName = EditText(this).apply {
                hint = "Candidate Name (optional, e.g. VICKY TIWARI)"
                isSingleLine = true
                textSize = 13.5f
                setTextColor(0xFF0F172A.toInt())
                setBackgroundColor(0xFFFFFFFF.toInt())
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12) }
            }

            etPhotoDate = EditText(this).apply {
                hint = "Date strip (optional, e.g. DOP: 05/12/2026)"
                isSingleLine = true
                textSize = 13.5f
                setTextColor(0xFF0F172A.toInt())
                setBackgroundColor(0xFFFFFFFF.toInt())
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }

            val btnApplyStrip = MaterialButton(this).apply {
                text = "Apply Name & Date Strip"
                textSize = 12.5f
                isAllCaps = false
                setTextColor(0xFF7C3AED.toInt())
                setBackgroundColor(0xFFF3E8FF.toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(42)
                ).apply { topMargin = dp(8) }
                setOnClickListener { applyExamStrip() }
            }

            body.addView(etCandidateName)
            body.addView(etPhotoDate)
            body.addView(btnApplyStrip)

            val kbRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12) }
            }

            listOf(20, 50, 100).forEachIndexed { index, kb ->
                val b = MaterialButton(this).apply {
                    text = "$kb KB"
                    textSize = 12f
                    isAllCaps = false
                    setTextColor(0xFF0F172A.toInt())
                    setBackgroundColor(0xFFE2E8F0.toInt())
                    layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                        if (index < 2) marginEnd = dp(6)
                    }
                    setOnClickListener { compressImageToTargetKb(kb) }
                }
                kbRow.addView(b)
            }
            body.addView(kbRow)

            val customRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            }

            etCustomKb = EditText(this).apply {
                hint = "Custom KB (e.g. 40)"
                inputType = InputType.TYPE_CLASS_NUMBER
                isSingleLine = true
                textSize = 13.5f
                setTextColor(0xFF0F172A.toInt())
                setBackgroundColor(0xFFFFFFFF.toInt())
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) }
            }

            val btnCustomCompress = MaterialButton(this).apply {
                text = "Compress"
                textSize = 12.5f
                isAllCaps = false
                setTextColor(0xFFFFFFFF.toInt())
                setBackgroundColor(0xFF059669.toInt())
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(44))
                setOnClickListener {
                    val target = etCustomKb.text.toString().trim().toIntOrNull()?.coerceAtLeast(5)
                    if (target != null) {
                        compressImageToTargetKb(target)
                    } else {
                        Toast.makeText(this@PhotoStudioActivity, "Enter valid KB", Toast.LENGTH_SHORT).show()
                    }
                }
            }

            customRow.addView(etCustomKb)
            customRow.addView(btnCustomCompress)
            body.addView(customRow)
        }

        val btnSave = MaterialButton(this).apply {
            text = "Save Photo to Gallery"
            textSize = 14f
            isAllCaps = false
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xFF2563EB.toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(48)
            ).apply { topMargin = dp(16) }
            setOnClickListener { saveCurrentImageToGallery() }
        }
        body.addView(btnSave)

        scroll.addView(body)
        root.addView(scroll)
        setContentView(root)
    }

    private fun loadImageFromUri(uri: Uri) {
        try {
            val rawBytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return
            originalSizeKb = (rawBytes.size / 1024).coerceAtLeast(1)

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)

            var sample = 1
            while (bounds.outWidth / sample > 2000 || bounds.outHeight / sample > 2000) {
                sample *= 2
            }

            val bmp = BitmapFactory.decodeByteArray(
                rawBytes,
                0,
                rawBytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample }
            ) ?: return

            setLoadedBitmap(bmp)
        } catch (e: Exception) {
            Toast.makeText(this, "Image load error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun setLoadedBitmap(bmp: Bitmap) {
        baseBitmap = bmp
        currentBitmap = bmp
        ivTargetDoc.setImageBitmap(bmp)
        updateSizeLabel(originalSizeKb, estimateBitmapKb(bmp, 90))
    }

    private fun estimateBitmapKb(bmp: Bitmap, quality: Int): Int {
        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(10, 100), baos)
        return (baos.size() / 1024).coerceAtLeast(1)
    }

    private fun updateSizeLabel(origKb: Int, outKb: Int) {
        val origText = if (origKb > 0) "$origKb KB" else "-- KB"
        tvSizeInfo.text = "Original: $origText  →  Output: $outKb KB"
    }

    private fun applyExamStrip() {
        val src = baseBitmap ?: run {
            Toast.makeText(this, "Select a photo first", Toast.LENGTH_SHORT).show()
            return
        }
        val nameText = etCandidateName.text.toString().trim()
        val dateText = etPhotoDate.text.toString().trim()
        val combined = listOf(nameText, dateText).filter { it.isNotEmpty() }.joinToString(" | ")
        if (combined.isEmpty()) {
            Toast.makeText(this, "Enter name or date first", Toast.LENGTH_SHORT).show()
            return
        }

        val stripH = (src.height * 0.14f).toInt().coerceAtLeast(44)
        val out = Bitmap.createBitmap(src.width, src.height + stripH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(src, 0f, 0f, null)

        val rectPaint = Paint().apply { color = Color.WHITE; style = Paint.Style.FILL }
        canvas.drawRect(0f, src.height.toFloat(), src.width.toFloat(), (src.height + stripH).toFloat(), rectPaint)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = (stripH * 0.42f).coerceIn(16f, 48f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val textY = src.height + (stripH / 2f) - ((textPaint.descent() + textPaint.ascent()) / 2f)
        canvas.drawText(combined, src.width / 2f, textY, textPaint)

        currentBitmap = out
        ivTargetDoc.setImageBitmap(out)
        updateSizeLabel(originalSizeKb, estimateBitmapKb(out, 90))
        Toast.makeText(this, "Strip applied!", Toast.LENGTH_SHORT).show()
    }

    private fun compressImageToTargetKb(targetKb: Int) {
        val src = currentBitmap ?: baseBitmap ?: run {
            Toast.makeText(this, "Select a photo first", Toast.LENGTH_SHORT).show()
            return
        }

        var working = src.copy(Bitmap.Config.ARGB_8888, true)
        var quality = 90
        var outBytes = ByteArray(0)

        for (step in 0 until 12) {
            val baos = ByteArrayOutputStream()
            working.compress(Bitmap.CompressFormat.JPEG, quality, baos)
            outBytes = baos.toByteArray()
            val currentKb = outBytes.size / 1024

            if (currentKb <= targetKb) break

            if (quality > 35) {
                quality -= 12
            } else {
                val nextW = (working.width * 0.85f).toInt().coerceAtLeast(160)
                val nextH = (working.height * 0.85f).toInt().coerceAtLeast(160)
                if (nextW == working.width && nextH == working.height) break
                val scaled = Bitmap.createScaledBitmap(working, nextW, nextH, true)
                if (scaled !== working) working.recycle()
                working = scaled
            }
        }

        val decoded = BitmapFactory.decodeByteArray(outBytes, 0, outBytes.size)
        if (decoded != null) {
            currentBitmap = decoded
            ivTargetDoc.setImageBitmap(decoded)
            val actualKb = (outBytes.size / 1024).coerceAtLeast(1)
            updateSizeLabel(originalSizeKb, actualKb)
            Toast.makeText(this, "Compressed to ~$actualKb KB", Toast.LENGTH_SHORT).show()
        }
    }

    private fun promptStampTextDialog() {
        if (baseBitmap == null) {
            Toast.makeText(this, "Select a document photo first", Toast.LENGTH_SHORT).show()
            return
        }
        val et = EditText(this).apply {
            hint = "e.g. ADV. VICKY TIWARI / VERIFIED"
            isSingleLine = true
        }
        AlertDialog.Builder(this)
            .setTitle("Create Stamp / Mohar")
            .setView(et)
            .setPositiveButton("Place Stamp") { _, _ ->
                val txt = et.text.toString().trim().ifEmpty { "VERIFIED" }
                val bmp = createTextStampBitmap(txt)
                stampOverlay.setStampBitmap(bmp, ivTargetDoc.width.toFloat(), ivTargetDoc.height.toFloat())
                stampSizeBar.visibility = View.VISIBLE
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun createTextStampBitmap(label: String): Bitmap {
        val w = 360
        val h = 140
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF14532D.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 6f
        }
        val txtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF14532D.toInt()
            textSize = 28f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        c.drawRoundRect(RectF(8f, 8f, (w - 8).toFloat(), (h - 8).toFloat()), 18f, 18f, border)
        c.drawText(label, w / 2f, h / 2f - ((txtPaint.descent() + txtPaint.ascent()) / 2f), txtPaint)
        return bmp
    }

    private fun fixStampOntoPaper() {
        val stamp = stampOverlay.currentStamp ?: return
        val doc = baseBitmap ?: return

        val viewW = ivTargetDoc.width.toFloat()
        val viewH = ivTargetDoc.height.toFloat()
        if (viewW <= 0f || viewH <= 0f) return

        val scale = min(viewW / doc.width.toFloat(), viewH / doc.height.toFloat())
        val dispW = doc.width * scale
        val dispH = doc.height * scale
        val offX = (viewW - dispW) / 2f
        val offY = (viewH - dispH) / 2f

        val left = (stampOverlay.posX - offX) / scale
        val top = (stampOverlay.posY - offY) / scale
        val w = (stamp.width * stampOverlay.scaleVal) / scale
        val h = (stamp.height * stampOverlay.scaleVal) / scale

        val merged = doc.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(merged)
        canvas.drawBitmap(
            stamp,
            null,
            RectF(left, top, left + w, top + h),
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        )

        val baos = ByteArrayOutputStream()
        merged.compress(Bitmap.CompressFormat.JPEG, 92, baos)
        originalSizeKb = (baos.size() / 1024).coerceAtLeast(1)

        setLoadedBitmap(merged)
        stampOverlay.clear()
        stampSizeBar.visibility = View.GONE
        Toast.makeText(this, "Fixed onto paper!", Toast.LENGTH_SHORT).show()
    }

    private fun saveCurrentImageToGallery() {
        val targetBmp = currentBitmap ?: baseBitmap ?: run {
            Toast.makeText(this, "No image to save", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
            val fileName = "DocMitra_Photo_$stamp.jpg"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/DocMitra")
                }
                val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                uri?.let {
                    contentResolver.openOutputStream(it)?.use { out ->
                        targetBmp.compress(Bitmap.CompressFormat.JPEG, 94, out)
                    }
                }
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    "DocMitra"
                )
                if (!dir.exists()) dir.mkdirs()
                FileOutputStream(File(dir, fileName)).use { out ->
                    targetBmp.compress(Bitmap.CompressFormat.JPEG, 94, out)
                }
            }
            Toast.makeText(this, "Saved to Gallery!", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Save failed: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private class StampOverlayView(context: Context) : View(context) {
        var currentStamp: Bitmap? = null
            private set
        var posX = 60f
            private set
        var posY = 60f
            private set
        var scaleVal = 0.75f

        private var dragging = false
        private var lastX = 0f
        private var lastY = 0f
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        fun setStampBitmap(bmp: Bitmap, parentW: Float, parentH: Float) {
            currentStamp = bmp
            posX = ((parentW - bmp.width * scaleVal) / 2f).coerceAtLeast(16f)
            posY = ((parentH - bmp.height * scaleVal) / 2f).coerceAtLeast(16f)
            invalidate()
        }

        fun clear() {
            currentStamp = null
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val bmp = currentStamp ?: return
            val w = bmp.width * scaleVal
            val h = bmp.height * scaleVal
            canvas.drawBitmap(bmp, null, RectF(posX, posY, posX + w, posY + h), paint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val bmp = currentStamp ?: return false
            val w = bmp.width * scaleVal
            val h = bmp.height * scaleVal
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (event.x >= posX - 24f && event.x <= posX + w + 24f &&
                        event.y >= posY - 24f && event.y <= posY + h + 24f
                    ) {
                        dragging = true
                        lastX = event.x
                        lastY = event.y
                        return true
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (dragging) {
                        posX = (posX + (event.x - lastX)).coerceIn(0f, (width - w).coerceAtLeast(0f))
                        posY = (posY + (event.y - lastY)).coerceIn(0f, (height - h).coerceAtLeast(0f))
                        lastX = event.x
                        lastY = event.y
                        invalidate()
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                }
            }
            return dragging
        }
    }
}
