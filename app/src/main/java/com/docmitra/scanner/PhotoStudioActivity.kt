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
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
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
    private lateinit var etCustomKb: EditText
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
        val defaultTitle = if (isExamMode) "ExamPassport_$stamp" else "Compress_$stamp"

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
            buildExamPhotoOnlyUi(root, dp)
        } else {
            buildCompressOnlyUi(root, dp)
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

    // ==================== 1. EXAM PHOTO (PASSPORT SIZE + WHITE PLATE NAME & DOB) ====================

    private fun buildExamPhotoOnlyUi(root: LinearLayout, dp: (Int) -> Int) {
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(20))
        }

        body.addView(TextView(this).apply {
            text = "Exam Photo (Passport Size 3.5×4.5 + White Name/DOB Plate)"
            textSize = 13.5f
            setTextColor(0xFF0F172A.toInt())
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        })

        body.addView(makeCleanButton(
            "📷  Select Photo for Passport Size (Camera / Gallery)",
            0xFFEA580C.toInt(),
            0xFFFFFFFF.toInt(),
            13f,
            dp
        ).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(46)).apply {
                bottomMargin = dp(10)
            }
            setOnClickListener { showDocumentSourceDialog() }
        })

        ivTargetDoc = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(245)).apply {
                bottomMargin = dp(10)
            }
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(0xFFFFFFFF.toInt())
            setImageResource(android.R.drawable.ic_menu_gallery)
        }
        body.addView(ivTargetDoc)

        val statusTv = TextView(this).apply {
            text = "Passport Size (3.5:4.5) • Size: -- (KB / MB)"
            textSize = 12.5f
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

        // Name ऊपर और DOB नाम के नीचे
        etCandidateName = styleInputField(
            EditText(this).apply {
                hint = "1. Candidate Name (White Plate - Upar Line)"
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
                hint = "2. DOB (White Plate - Name ke Niche, e.g. 14/01/1994)"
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
            "✓ Make Passport Photo + White Name & DOB Plate",
            0xFF1E3A8A.toInt(),
            0xFFFFFFFF.toInt(),
            12.5f,
            dp
        ).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)).apply {
                bottomMargin = dp(10)
            }
            setOnClickListener { buildPassportPhotoWithWhitePlate() }
        })

        val examKbRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        listOf(50, 100).forEachIndexed { idx, kb ->
            examKbRow.addView(makeCleanButton("Fit ${kb} KB", 0xFF334155.toInt(), 0xFFFFFFFF.toInt(), 12f, dp).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                    if (idx == 0) marginEnd = dp(6)
                }
                setOnClickListener { compressToExactTargetKb(kb) }
            })
        }
        body.addView(examKbRow)

        addSaveAndShareButtons(body, dp, "ExamPassport")

        scroll.addView(body)
        root.addView(scroll)
    }

    // ==================== 2. PHOTO & IMAGE COMPRESS (ALAG MODE) ====================

    private fun buildCompressOnlyUi(root: LinearLayout, dp: (Int) -> Int) {
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(20))
        }

        body.addView(TextView(this).apply {
            text = "Photo & Image Compress (KB / MB)"
            textSize = 14f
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
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(230)).apply {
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

        val presetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }

        val targets = listOf(20, 50, 100, 200)
        targets.forEachIndexed { idx, targetKb ->
            presetRow.addView(makeCleanButton("${targetKb} KB", 0xFF334155.toInt(), 0xFFFFFFFF.toInt(), 11.5f, dp).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                    if (idx < targets.lastIndex) marginEnd = dp(5)
                }
                setOnClickListener { compressToExactTargetKb(targetKb) }
            })
        }
        body.addView(presetRow)

        val customKbRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }

        etCustomKb = styleInputField(
            EditText(this).apply {
                hint = "Custom KB (e.g. 45)"
                inputType = InputType.TYPE_CLASS_NUMBER
                textSize = 13.5f
                setTextColor(0xFF0F172A.toInt())
                setHintTextColor(0xFF64748B.toInt())
                setBackgroundColor(0xFFFFFFFF.toInt())
                setPadding(dp(12), dp(9), dp(12), dp(9))
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(6) }
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                        val kbVal = s?.toString()?.trim()?.toIntOrNull()
                        if (kbVal != null && kbVal > 0 && baseBitmap != null) {
                            tvCompressStatus?.text =
                                "Original: ${formatSizeKbOrMb(originalSizeKb)}  →  Target: ${formatSizeKbOrMb(kbVal)}"
                        }
                    }
                    override fun afterTextChanged(s: Editable?) {}
                })
            }
        )

        val btnApplyCustomKb = makeCleanButton("Set KB", 0xFF059669.toInt(), 0xFFFFFFFF.toInt(), 12f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(dp(76), dp(42)).apply { marginEnd = dp(6) }
            setOnClickListener {
                val kbVal = etCustomKb.text.toString().trim().toIntOrNull()?.coerceAtLeast(5)
                if (kbVal != null) {
                    compressToExactTargetKb(kbVal)
                } else {
                    Toast.makeText(this@PhotoStudioActivity, "Enter KB number", Toast.LENGTH_SHORT).show()
                }
            }
        }

        val btnOneMb = makeCleanButton("1 MB", 0xFF475569.toInt(), 0xFFFFFFFF.toInt(), 12f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(dp(68), dp(42))
            setOnClickListener { compressToExactTargetKb(1024) }
        }

        customKbRow.addView(etCustomKb)
        customKbRow.addView(btnApplyCustomKb)
        customKbRow.addView(btnOneMb)
        body.addView(customKbRow)

        body.addView(TextView(this).apply {
            text = "Manual Quality Slider (Drag Left for Smaller KB / MB):"
            textSize = 12f
            setTextColor(0xFF475569.toInt())
            setPadding(0, 0, 0, dp(4))
        })

        val sbQuality = SeekBar(this).apply {
            max = 95
            progress = 55
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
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

        addSaveAndShareButtons(body, dp, "Compressed")

        scroll.addView(body)
        root.addView(scroll)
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

    // ==================== PASSPORT SIZE + WHITE PLATE LOGIC ====================

    /**
     * मानक पासपोर्ट साइज़ अनुपात (3.5 : 4.5 -> 420x540 px) में फ़ोटो रखता है।
     * ऊपर की फ़ोटो से छेड़छाड़ किए बिना (FIT_CENTER) सफ़ेद बैकग्राउंड पर रखी जाती है,
     * और नीचे एक साफ़ सफ़ेद प्लेट (White Plate) लगाकर Name (ऊपर) व DOB (नीचे) हाईलाइट किया जाता है।
     */
    private fun buildPassportPhotoWithWhitePlate() {
        val src = baseBitmap ?: run {
            Toast.makeText(this, "Please select a photo first", Toast.LENGTH_SHORT).show()
            return
        }

        val nameVal = etCandidateName.text.toString().trim()
        val dobRaw = etDobText.text.toString().trim()
        val dobVal = if (dobRaw.isEmpty()) {
            ""
        } else if (dobRaw.startsWith("DOB", ignoreCase = true)) {
            dobRaw
        } else {
            "DOB: $dobRaw"
        }

        val passportWidth = 420
        val passportPhotoHeight = 540 // 3.5 : 4.5 standard passport ratio
        val hasName = nameVal.isNotEmpty()
        val hasDob = dobVal.isNotEmpty()
        val plateHeight = when {
            hasName && hasDob -> 112
            hasName || hasDob -> 74
            else -> 0
        }

        val totalHeight = passportPhotoHeight + plateHeight
        val outBmp = Bitmap.createBitmap(passportWidth, totalHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(outBmp)

        // पूरा कैनवास सफ़ेद (ताकि पासपोर्ट फ़ोटो व नीचे की प्लेट दोनों साफ़ व एकसार रहें)
        canvas.drawColor(Color.WHITE)

        // ऊपर की फ़ोटो को बिना काटे / छेड़े पासपोर्ट साइज़ बॉक्स (420x540) में फिट करना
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

        // नीचे सफ़ेद प्लेट (White Plate) अलग से बनाना और बॉर्डर से हाईलाइट करना
        if (plateHeight > 0) {
            val plateTop = passportPhotoHeight.toFloat()
            val plateBottom = totalHeight.toFloat()
            val plateRect = RectF(0f, plateTop, passportWidth.toFloat(), plateBottom)

            val whitePlatePaint = Paint().apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            }
            canvas.drawRect(plateRect, whitePlatePaint)

            val plateBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF0F172A.toInt()
                style = Paint.Style.STROKE
                strokeWidth = 3f
            }
            canvas.drawRect(
                1.5f,
                plateTop + 1.5f,
                passportWidth - 1.5f,
                plateBottom - 1.5f,
                plateBorderPaint
            )

            val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 27f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            val dobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF0F172A.toInt()
                textSize = 24f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }

            val centerX = passportWidth / 2f
            if (hasName && hasDob) {
                val topLineY = plateTop + (plateHeight * 0.34f) - ((namePaint.descent() + namePaint.ascent()) / 2f)
                val bottomLineY = plateTop + (plateHeight * 0.74f) - ((dobPaint.descent() + dobPaint.ascent()) / 2f)
                canvas.drawText(nameVal, centerX, topLineY, namePaint)
                canvas.drawText(dobVal, centerX, bottomLineY, dobPaint)
            } else if (hasName) {
                val singleY = plateTop + (plateHeight / 2f) - ((namePaint.descent() + namePaint.ascent()) / 2f)
                canvas.drawText(nameVal, centerX, singleY, namePaint)
            } else {
                val singleY = plateTop + (plateHeight / 2f) - ((dobPaint.descent() + dobPaint.ascent()) / 2f)
                canvas.drawText(dobVal, centerX, singleY, dobPaint)
            }
        }

        val baos = ByteArrayOutputStream()
        outBmp.compress(Bitmap.CompressFormat.JPEG, 92, baos)
        originalSizeKb = (baos.size() / 1024).coerceAtLeast(1)

        setLoadedBitmap(outBmp)
        Toast.makeText(this, "Passport size + White Name/DOB plate ready!", Toast.LENGTH_SHORT).show()
    }

    private fun recalculateCompressedPreview(quality: Int) {
        val bmp = baseBitmap ?: return
        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, baos)
        val bytes = baos.toByteArray()
        compressedBytes = bytes
        val newKb = (bytes.size / 1024).coerceAtLeast(1)
        tvCompressStatus?.text =
            "Original: ${formatSizeKbOrMb(originalSizeKb)}  →  New: ${formatSizeKbOrMb(newKb)} ($quality%)"
    }

    private fun compressToExactTargetKb(targetKb: Int) {
        val bmp = baseBitmap ?: run {
            Toast.makeText(this, "Please select a photo first", Toast.LENGTH_SHORT).show()
            return
        }
        var working = bmp
        var bestBytes: ByteArray? = null
        var bestQuality = 50

        for (scaleStep in 0..4) {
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
                    tvCompressStatus?.text =
                        "Original: ${formatSizeKbOrMb(originalSizeKb)}  →  New: ${formatSizeKbOrMb(finalKb)}"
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
