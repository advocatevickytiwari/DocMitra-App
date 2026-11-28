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
import android.os.ParcelFileDescriptor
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
    private var cameraRequestPurpose = "ID_CARD"

    private lateinit var ivFrontPreview: ImageView
    private lateinit var ivBackPreview: ImageView
    private lateinit var ivMergedPreview: ImageView
    private lateinit var etFileName: EditText

    private val selectedImages = ArrayList<Bitmap>()
    private var imgToPdfQuality = 85
    private var tvImgPdfStatus: TextView? = null

    private var selectedPdfUri: Uri? = null
    private var selectedPdfOrigKb: Int = 0
    private var pdfQualityPercent: Int = 60
    private val mergePdfUris = ArrayList<Uri>()
    private var tvPdfToolStatus: TextView? = null
    private var tvPdfSliderLabel: TextView? = null

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchDirectCameraInternal()
        } else {
            Toast.makeText(this, "Camera permission required", Toast.LENGTH_LONG).show()
        }
    }

    private val directCameraLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val camFile = tempCameraFile
        if (success && camFile != null && camFile.exists() && camFile.length() > 0) {
            val rawBmp = decodeSafeFileBitmap(camFile, 2000)
            camFile.delete()
            if (rawBmp != null) {
                if (cameraRequestPurpose == "IMG_TO_PDF") {
                    selectedImages.add(rawBmp)
                    ivMergedPreview.setImageBitmap(rawBmp)
                    updateImgToPdfStatus()
                } else {
                    openInteractiveCropDialog(rawBmp)
                }
            }
        }
    }

    private val singleGalleryPicker = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null && uri.scheme == "content") {
            val rawBmp = decodeSafeUriBitmap(uri, 2000)
            if (rawBmp != null) {
                openInteractiveCropDialog(rawBmp)
            }
        }
    }

    private val multiImagePicker = registerForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        if (!uris.isNullOrEmpty()) {
            for (u in uris.take(30)) {
                decodeSafeUriBitmap(u, 1800)?.let { selectedImages.add(it) }
            }
            if (selectedImages.isNotEmpty()) {
                ivMergedPreview.setImageBitmap(selectedImages.last())
                updateImgToPdfStatus()
            }
        }
    }

    private val singlePdfPicker = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null && uri.scheme == "content") {
            selectedPdfUri = uri
            val info = inspectPdfPagesAndKb(uri)
            selectedPdfOrigKb = info.second
            tvPdfToolStatus?.text = "PDF Loaded: ${info.first} Page(s) • Original: ${info.second} KB\nTap 100KB / 200KB / 500KB / 1MB or drag slider below"
            Toast.makeText(this, "PDF selected (${info.second} KB)", Toast.LENGTH_SHORT).show()
        }
    }

    private val multiPdfPicker = registerForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        if (!uris.isNullOrEmpty()) {
            mergePdfUris.addAll(uris.filter { it.scheme == "content" })
            tvPdfToolStatus?.text = "${mergePdfUris.size} PDF file(s) ready to merge! Tap 'Merge & Share'"
            Toast.makeText(this, "${mergePdfUris.size} PDFs added", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )

        mode = intent.getStringExtra("MODE") ?: "ID_MERGE"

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

        val titleText = when (mode) {
            "IMG_TO_PDF" -> "Image to PDF Maker & Compress"
            "PDF_TOOLS" -> "PDF Compress, Merge & Lock"
            else -> "ID Card Front & Back Merger"
        }

        val tvTitle = TextView(this).apply {
            text = titleText
            textSize = 15.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(0xFFFFFFFF.toInt())
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        topBar.addView(btnBack)
        topBar.addView(tvTitle)
        root.addView(topBar)

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(24))
        }

        val defaultName = when (mode) {
            "IMG_TO_PDF" -> "PDF_${SimpleDateFormat("ddMM_HHmm", Locale.getDefault()).format(Date())}"
            "PDF_TOOLS" -> "Compressed_${SimpleDateFormat("ddMM_HHmm", Locale.getDefault()).format(Date())}"
            else -> "ID_Card_${SimpleDateFormat("ddMM_HHmm", Locale.getDefault()).format(Date())}"
        }

        etFileName = EditText(this).apply {
            setText(defaultName)
            hint = "Enter file name (e.g. Pawan_Doc)"
            textSize = 14f
            setTextColor(0xFF0F172A.toInt())
            setBackgroundColor(0xFFFFFFFF.toInt())
            setPadding(dp(12), dp(10), dp(12), dp(10))
            isSingleLine = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        body.addView(etFileName)

        when (mode) {
            "ID_MERGE" -> buildIdMergerUi(body, dp, density)
            "IMG_TO_PDF" -> buildImageToPdfUi(body, dp)
            else -> buildPdfToolsUi(body, dp)
        }

        scrollView.addView(body)
        root.addView(scrollView)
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

    // ==================== 1. ID CARD FRONT & BACK MERGER ====================

    private fun buildIdMergerUi(body: LinearLayout, dp: (Int) -> Int, density: Float) {
        val sidesRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }

        fun createSideCard(label: String, sideNum: Int): Pair<MaterialCardView, ImageView> {
            val card = MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(138), 1f).apply {
                    if (sideNum == 1) marginEnd = dp(6) else marginStart = dp(6)
                }
                radius = 12f * density
                cardElevation = 2f * density
                setCardBackgroundColor(0xFFFFFFFF.toInt())
                strokeColor = 0xFF14532D.toInt()
                strokeWidth = (1.5f * density).toInt()
            }

            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(8), dp(8), dp(8))
            }

            val tvHeader = TextView(this).apply {
                text = label
                textSize = 12.5f
                maxLines = 1
                setTypeface(null, Typeface.BOLD)
                setTextColor(0xFF14532D.toInt())
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, dp(4))
            }

            val iv = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    1f
                )
                scaleType = ImageView.ScaleType.FIT_CENTER
