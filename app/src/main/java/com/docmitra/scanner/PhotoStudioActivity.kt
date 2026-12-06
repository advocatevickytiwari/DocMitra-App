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
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.text.InputType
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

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
    private lateinit var etTargetSizeInput: EditText
    private var tvCompressStatus: TextView? = null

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
        val isExamMode = mode == "EXAM_PHOTO"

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

        val stamp = SimpleDateFormat("ddMM_HHmm", Locale.getDefault()).format(Date())
        val defaultTitle = if (isExamMode) "ExamPhoto_$stamp" else "Compress_$stamp"

        etDocName = styleInputField(
            EditText(this).apply {
                setText(defaultTitle)
                hint = "File name"
                textSize = 13.5f
                setTextColor(0xFFFFFFFF.toInt())
                setHintTextColor(0xFFCBD5E1.toInt())
                setBackgroundColor(0x33FFFFFF)
                setPadding(dp(10), dp(7), dp(10), dp(7))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
            },
            cursorColor = 0xFFFFFFFF.toInt()
        )

        val btnPickDoc = makeCleanButton("+ Select File", 0xFFEA580C.toInt(), 0xFFFFFFFF.toInt(), 12f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(dp(104), dp(38))
            setOnClickListener { showDocumentSourceDialog() }
        }

        topBar.addView(btnBack)
        topBar.addView(etDocName)
        topBar.addView(btnPickDoc)
        root.addView(topBar)

        if (isExamMode) {
            buildExamPhotoUi(root, dp)
        } else {
            buildCompressUi(root, dp)
        }

        setContentView(root)
    }

    private fun styleInputField(editText: EditText, cursorColor: Int = 0xFF1E3A8A.toInt()): EditText {
        return editText.apply {
            isSingleLine = true
            isFocusable = true
            isFocusableInTouchMode = true
            isCursorVisible = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                textCursorDrawable = ColorDrawable(cursorColor)
            }
        }
    }

    private fun formatSizeKbOrMb(kb: Int): String {
        val safeKb = kb.coerceAtLeast(1)
        return if (safeKb >= 1024) {
            val mb = safeKb / 1024.0
            String.format(Locale.US, "%.2f MB (%d KB)", mb, safeKb)
        } else {
            "$safeKb KB"
        }
    }

    private fun parseTargetKbFromText(rawText: String): Int? {
        val cleaned = rawText.trim().lowercase(Locale.US)
        if (cleaned.isEmpty()) return null
        val numberPart = cleaned.replace("mb", "").replace("kb", "").trim().toDoubleOrNull() ?: return null
        if (numberPart <= 0.0) return null
        val kb = if (cleaned.contains("mb")) {
            (numberPart * 1024.0).toInt()
        } else {
            numberPart.toInt()
        }
        return kb.coerceIn(5, 25 * 1024)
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

    // ==================== 1. EXAM PHOTO (PASSPORT + WHITE BG + BOLD NAME & DOB) ====================

    private fun buildExamPhotoUi(root: LinearLayout, dp: (Int) -> Int) {
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(22))
        }

        body.addView(TextView(this).apply {
            text = "Exam Photo (Passport Size + White Plate Bold Name & DOB)"
            textSize = 13.5f
            setTextColor(0xFF0F172A.toInt())
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        })

        body.addView(makeCleanButton(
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
        })

        ivTargetDoc = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(260)).apply {
                bottomMargin = dp(10)
            }
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(0xFFFFFFFF.toInt())
            setImageResource(android.R.drawable.ic_menu_gallery)
        }
        body.addView(ivTargetDoc)

        val statusTv = TextView(this).apply {
            text = "Size: -- (KB / MB)"
            textSize = 13f
            setTextColor(0xFF14532D.toInt())
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setBackgroundColor(0xFFDCFCE7.toInt())
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        tvCompressStatus = statusTv
        body.addView(statusTv)

        body.addView(makeCleanButton(
            "☀ Make Photo Background White",
            0xFF0F766E.toInt(),
            0xFFFFFFFF.toInt(),
            12.5f,
            dp
        ).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42)).apply {
                bottomMargin = dp(10)
            }
            setOnClickListener { makeBackgroundWhite() }
        })

        // Name ऊपर और DOB नाम के नीचे
        etCandidateName = styleInputField(
            EditText(this).apply {
                hint = "1. Name (Upar Line, e.g. RAHUL KUMAR)"
                textSize = 13.5f
                setTextColor(0xFF0F172A.toInt())
                setHintTextColor(0xFF64748B.toInt())
                setBackgroundColor(0xFFFFFFFF.toInt())
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
        )
        body.addView(etCandidateName)

        etDobText = styleInputField(
            EditText(this).apply {
                hint = "2. DOB / Date (Name ke Niche, e.g. 05-07-2026)"
                textSize = 13.5f
                setTextColor(0xFF0F172A.toInt())
                setHintTextColor(0xFF64748B.toInt())
                setBackgroundColor(0xFFFFFFFF.toInt())
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }
        )
        body.addView(etDobText)

        body.addView(makeCleanButton(
            "✓ Apply Bold Name & DOB on White Plate",
            0xFF1E3A8A.toInt(),
            0xFFFFFFFF.toInt(),
            12.5f,
            dp
        ).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)).apply {
                bottomMargin = dp(12)
            }
            setOnClickListener { buildPassportPhotoWithWhitePlate() }
        })

        addCustomSizeAndOkBox(body, dp)
        addSaveAndShareButtons(body, dp, "ExamPhoto")

        scroll.addView(body)
        root.addView(scroll)
    }

    // ==================== 2. PHOTO & IMAGE COMPRESS (CUSTOM KB / MB + OK) ====================

    private fun buildCompressUi(root: LinearLayout, dp: (Int) -> Int) {
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(22))
        }

        body.addView(TextView(this).apply {
            text = "Photo & Image Compress (Enter KB or MB & Tap OK)"
            textSize = 13.5f
            setTextColor(0xFF0F172A.toInt())
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        })

        body.addView(makeCleanButton(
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
        })

        ivTargetDoc = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(240)).apply {
                bottomMargin = dp(10)
            }
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(0xFFFFFFFF.toInt())
            setImageResource(android.R.drawable.ic_menu_gallery)
        }
        body.addView(ivTargetDoc)

        val statusTv = TextView(this).apply {
            text = "Original: --  →  New Size: -- (KB / MB)"
            textSize = 13f
            setTextColor(0xFF14532D.toInt())
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setBackgroundColor(0xFFDCFCE7.toInt())
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        tvCompressStatus = statusTv
        body.addView(statusTv)

        body.addView(makeCleanButton(
            "☀ Make Photo Background White",
            0xFF0F766E.toInt(),
            0xFFFFFFFF.toInt(),
            12.5f,
            dp
        ).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42)).apply {
                bottomMargin = dp(12)
            }
            setOnClickListener { makeBackgroundWhite() }
        })

        addCustomSizeAndOkBox(body, dp)
        addSaveAndShareButtons(body, dp, "Compressed")

        scroll.addView(body)
        root.addView(scroll)
    }

    private fun addCustomSizeAndOkBox(body: LinearLayout, dp: (Int) -> Int) {
        body.addView(TextView(this).apply {
            text = "Kitna KB ya MB chahiye likhen (e.g. 50, 150 KB, 1 MB) aur OK dabayen:"
            textSize = 12.5f
            setTextColor(0xFF0F172A.toInt())
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        })

        val sizeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }

        etTargetSizeInput = styleInputField(
            EditText(this).apply {
                hint = "Likhen (e.g. 50 KB ya 1 MB)"
                inputType = InputType.TYPE_CLASS_TEXT
                textSize = 14f
                setTextColor(0xFF0F172A.toInt())
                setHintTextColor(0xFF64748B.toInt())
                setBackgroundColor(0xFFFFFFFF.toInt())
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply {
                    marginEnd = dp(8)
                }
            }
        )

        val btnOk = makeCleanButton("OK", 0xFF14532D.toInt(), 0xFFFFFFFF.toInt(), 13.5f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(dp(84), dp(46))
            setOnClickListener {
                val targetKb = parseTargetKbFromText(etTargetSizeInput.text.toString())
                if (targetKb != null) {
                    compressToExactTargetKb(targetKb)
                } else {
                    Toast.makeText(
                        this@PhotoStudioActivity,
                        "Sahi KB ya MB likhen (jaise 50 ya 1 MB)",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        sizeRow.addView(etTargetSizeInput)
        sizeRow.addView(btnOk)
        body.addView(sizeRow)
    }

    private fun addSaveAndShareButtons(body: LinearLayout, dp: (Int) -> Int, fallbackName: String) {
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        actionRow.addView(makeCleanButton("✓ Save Photo", 0xFF14532D.toInt(), 0xFFFFFFFF.toInt(), 13f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) }
            setOnClickListener {
                val bytes = compressedBytes
                if (bytes == null || baseBitmap == null) {
                    Toast.makeText(this@PhotoStudioActivity, "Please select a photo first", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val kb = (bytes.size / 1024).coerceAtLeast(1)
                val sizeTag = if (kb >= 1024) String.format(Locale.US, "%.1fMB", kb / 1024.0) else "${kb}KB"
                val name = "${sanitizeSimple(etDocName.text.toString(), fallbackName)}_${sizeTag}.jpg"
                saveRawJpegBytesToGallery(bytes, name)
                Toast.makeText(this@PhotoStudioActivity, "Saved (${formatSizeKbOrMb(kb)}) to Gallery!", Toast.LENGTH_LONG).show()
            }
        })

        actionRow.addView(makeCleanButton("Share Photo", 0xFFEA580C.toInt(), 0xFFFFFFFF.toInt(), 13f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            setOnClickListener {
                val bytes = compressedBytes
                if (bytes == null || baseBitmap == null) {
                    Toast.makeText(this@PhotoStudioActivity, "Please select a photo first", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val kb = (bytes.size / 1024).coerceAtLeast(1)
                val sizeTag = if (kb >= 1024) String.format(Locale.US, "%.1fMB", kb / 1024.0) else "${kb}KB"
                val name = "${sanitizeSimple(etDocName.text.toString(), fallbackName)}_${sizeTag}.jpg"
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
                startActivity(Intent.createChooser(share, "Share Photo"))
            }
        })

        body.addView(actionRow)
    }

    // ==================== WHITE BACKGROUND + PASSPORT PLATE + COMPRESSION ====================

    private fun makeBackgroundWhite() {
        val src = baseBitmap ?: run {
            Toast.makeText(this, "Please select a photo first", Toast.LENGTH_SHORT).show()
            return
        }

        val w = src.width
        val h = src.height
        if (w <= 0 || h <= 0) return

        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)

        val visited = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var head = 0
        var tail = 0

        fun isLightOrBgCandidate(c: Int): Boolean {
            val r = Color.red(c)
            val g = Color.green(c)
            val b = Color.blue(c)
            val maxCh = max(r, max(g, b))
            val minCh = min(r, min(g, b))
            val saturation = maxCh - minCh
            return maxCh >= 135 && saturation <= 55
        }

        fun enqueueIfBg(x: Int, y: Int) {
            if (x < 0 || x >= w || y < 0 || y >= h) return
            val idx = y * w + x
            if (!visited[idx] && isLightOrBgCandidate(pixels[idx])) {
                visited[idx] = true
                queue[tail++] = idx
            }
        }

        for (x in 0 until w) {
            enqueueIfBg(x, 0)
            enqueueIfBg(x, h - 1)
        }
        for (y in 0 until h) {
            enqueueIfBg(0, y)
            enqueueIfBg(w - 1, y)
        }

        while (head < tail) {
            val idx = queue[head++]
            val cx = idx % w
            val cy = idx / w
            pixels[idx] = Color.WHITE

            enqueueIfBg(cx + 1, cy)
            enqueueIfBg(cx - 1, cy)
            enqueueIfBg(cx, cy + 1)
            enqueueIfBg(cx, cy - 1)
        }

        val whiteBgBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, w, 0, 0, w, h)
        }

        val baos = ByteArrayOutputStream()
        whiteBgBmp.compress(Bitmap.CompressFormat.JPEG, 92, baos)
        originalSizeKb = (baos.size() / 1024).coerceAtLeast(1)

        setLoadedBitmap(whiteBgBmp)
        Toast.makeText(this, "Background made white!", Toast.LENGTH_SHORT).show()
    }

    /**
     * पासपोर्ट अनुपात (3.5 : 4.5 -> 420x540) में फ़ोटो रखता है (ऊपर की फ़ोटो से छेड़छाड़ नहीं),
     * और ठीक नीचे सफ़ेद पट्टी (White Plate) पर बोल्ड Name (ऊपर) व DOB / Date (नीचे) लिखता है।
     */
    private fun buildPassportPhotoWithWhitePlate() {
        val src = baseBitmap ?: run {
            Toast.makeText(this, "Please select a photo first", Toast.LENGTH_SHORT).show()
            return
        }

        val nameVal = etCandidateName.text.toString().trim().uppercase(Locale.getDefault())
        val dobVal = etDobText.text.toString().trim()

        val passportWidth = 420
        val passportPhotoHeight = 540
        val hasName = nameVal.isNotEmpty()
        val hasDob = dobVal.isNotEmpty()
        val plateHeight = when {
            hasName && hasDob -> 116
            hasName || hasDob -> 76
            else -> 0
        }

        val totalHeight = passportPhotoHeight + plateHeight
        val outBmp = Bitmap.createBitmap(passportWidth, totalHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(outBmp)
        canvas.drawColor(Color.WHITE)

        // ऊपर की पासपोर्ट फ़ोटो को बिना काटे / छेड़े फिट करना
        val photoBox = RectF(0f, 0f, passportWidth.toFloat(), passportPhotoHeight.toFloat())
        val srcRatio = src.width.toFloat() / src.height.coerceAtLeast(1).toFloat()
        val boxRatio = photoBox.width() / photoBox.height()

        val drawW: Float
        val drawH: Float
        if (srcRatio > boxRatio) {
            drawW = photoBox.width()
            drawH = drawW / srcRatio
        } else {
            drawH = photoBox.height()
            drawW = drawH * srcRatio
        }
        val left = (photoBox.width() - drawW) / 2f
        val top = (photoBox.height() - drawH) / 2f
        val destPhotoRect = RectF(left, top, left + drawW, top + drawH)

        val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(src, null, destPhotoRect, bmpPaint)

        // नीचे वाइट बैकग्राउंड प्लेट पर बोल्ड नाम और DOB
        if (plateHeight > 0) {
            val plateTop = passportPhotoHeight.toFloat()
            val plateBottom = totalHeight.toFloat()

            canvas.drawRect(0f, plateTop, passportWidth.toFloat(), plateBottom, Paint().apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            })

            canvas.drawLine(
                0f,
                plateTop,
                passportWidth.toFloat(),
                plateTop,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0xFF0F172A.toInt()
                    strokeWidth = 2.5f
                }
            )

            val boldTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 30f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }

            val centerX = passportWidth / 2f
            if (hasName && hasDob) {
                val topLineY = plateTop + (plateHeight * 0.33f) - ((boldTextPaint.descent() + boldTextPaint.ascent()) / 2f)
                val bottomLineY = plateTop + (plateHeight * 0.73f) - ((boldTextPaint.descent() + boldTextPaint.ascent()) / 2f)
                canvas.drawText(nameVal, centerX, topLineY, boldTextPaint)
                canvas.drawText(dobVal, centerX, bottomLineY, boldTextPaint)
            } else if (hasName) {
                val singleY = plateTop + (plateHeight / 2f) - ((boldTextPaint.descent() + boldTextPaint.ascent()) / 2f)
                canvas.drawText(nameVal, centerX, singleY, boldTextPaint)
            } else {
                val singleY = plateTop + (plateHeight / 2f) - ((boldTextPaint.descent() + boldTextPaint.ascent()) / 2f)
                canvas.drawText(dobVal, centerX, singleY, boldTextPaint)
            }
        }

        val baos = ByteArrayOutputStream()
        outBmp.compress(Bitmap.CompressFormat.JPEG, 92, baos)
        originalSizeKb = (baos.size() / 1024).coerceAtLeast(1)

        setLoadedBitmap(outBmp)
        Toast.makeText(this, "Bold Name & DOB added on White Plate!", Toast.LENGTH_SHORT).show()
    }

    private fun compressToExactTargetKb(targetKb: Int) {
        val bmp = baseBitmap ?: run {
            Toast.makeText(this, "Please select a photo first", Toast.LENGTH_SHORT).show()
            return
        }

        var working = bmp
        var bestBytes: ByteArray? = null

        for (scaleStep in 0..5) {
            for (q in 92 downTo 15 step 5) {
                val baos = ByteArrayOutputStream()
                working.compress(Bitmap.CompressFormat.JPEG, q, baos)
                val arr = baos.toByteArray()
                bestBytes = arr
                if (arr.size / 1024 <= targetKb) {
                    compressedBytes = arr
                    val finalKb = (arr.size / 1024).coerceAtLeast(1)
                    tvCompressStatus?.text =
                        "Original: ${formatSizeKbOrMb(originalSizeKb)}  →  New: ${formatSizeKbOrMb(finalKb)}"
                    ivTargetDoc.setImageBitmap(BitmapFactory.decodeByteArray(arr, 0, arr.size))
                    return
                }
            }
            val nextW = (working.width * 0.72f).toInt().coerceAtLeast(220)
            val nextH = (working.height * 0.72f).toInt().coerceAtLeast(220)
            working = Bitmap.createScaledBitmap(working, nextW, nextH, true)
        }

        bestBytes?.let { arr ->
            compressedBytes = arr
            val finalKb = (arr.size / 1024).coerceAtLeast(1)
            tvCompressStatus?.text =
                "Original: ${formatSizeKbOrMb(originalSizeKb)}  →  New: ${formatSizeKbOrMb(finalKb)}"
            ivTargetDoc.setImageBitmap(BitmapFactory.decodeByteArray(arr, 0, arr.size))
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
        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, baos)
        val arr = baos.toByteArray()
        compressedBytes = arr
        val currentKb = (arr.size / 1024).coerceAtLeast(1)
        tvCompressStatus?.text =
            "Original: ${formatSizeKbOrMb(originalSizeKb)}  →  Current: ${formatSizeKbOrMb(currentKb)}"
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
