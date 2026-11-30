package com.docmitra.scanner

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

class ScanPreviewActivity : AppCompatActivity() {

    private lateinit var ivPreview: ImageView
    private lateinit var tvPageIndicator: TextView
    private lateinit var etDocTitle: EditText
    private lateinit var adjustBar: LinearLayout
    private lateinit var tvLoadingBanner: TextView
    private lateinit var filterThumbRow: LinearLayout
    private lateinit var cbApplyToAll: CheckBox
    private lateinit var sbBrightness: SeekBar
    private lateinit var sbContrast: SeekBar
    private lateinit var btnShareQuick: MaterialButton
    private lateinit var btnDone: MaterialButton

    private val originalBitmaps = ArrayList<Bitmap>()
    private val editedBitmaps = ArrayList<Bitmap>()
    private val pageFilterModes = ArrayList<Int>()
    private val pageBrightness = ArrayList<Float>()
    private val pageContrast = ArrayList<Float>()

    private var currentIndex = 0
    private var isRetakeMode = false
    private var validatedTargetFolder: File? = null

    // Non-Destructive WAL Replace metadata (when editing an existing page)
    private var replacePageName: String? = null
    private var expectedOrigSha256: String? = null
    private var expectedOrigSize: Long = -1L

    @Volatile
    private var isSavingInProgress = false

    private val filterNames = listOf(
        "Doc Sharp HD",
        "No shadow",
        "Original",
        "Magic Color",
        "Doc Clear",
        "Grayscale"
    )

    private val extraScannerLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
            val pages = scanResult?.pages
            if (!pages.isNullOrEmpty()) {
                Thread {
                    val newOrig = ArrayList<Bitmap>()
                    val newEdit = ArrayList<Bitmap>()
                    for (p in pages) {
                        decodeUltraHdUri(p.imageUri, 2800)?.let { bmp ->
                            newOrig.add(bmp)
                            newEdit.add(renderFilteredPage(bmp, 0, 0f, 1f))
                        }
                    }
                    runOnUiThread {
                        if (isFinishing || isDestroyed || newOrig.isEmpty()) return@runOnUiThread
                        if (isRetakeMode && originalBitmaps.isNotEmpty()) {
                            originalBitmaps[currentIndex] = newOrig[0]
                            editedBitmaps[currentIndex] = newEdit[0]
                            pageFilterModes[currentIndex] = 0
                            pageBrightness[currentIndex] = 0f
                            pageContrast[currentIndex] = 1f
                        } else {
                            // If user adds extra pages, switch from single-page replace to append mode
                            if (replacePageName != null) {
                                replacePageName = null
                                expectedOrigSha256 = null
                                expectedOrigSize = -1L
                            }
                            for (i in newOrig.indices) {
                                originalBitmaps.add(newOrig[i])
                                editedBitmaps.add(newEdit[i])
                                pageFilterModes.add(0)
                                pageBrightness.add(0f)
                                pageContrast.add(1f)
                            }
                            currentIndex = originalBitmaps.size - 1
                        }
                        syncSlidersToCurrentPage()
                        updatePageDisplay()
                        rebuildFilterThumbnails()
                    }
                }.start()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )

        val secureBaseDir = getSecureProjectsRoot()
        val rawFolderPath = intent.getStringExtra("TARGET_PROJECT_DIR")
        if (!rawFolderPath.isNullOrBlank()) {
            try {
                val candidate = File(rawFolderPath).canonicalFile
                val canonicalRoot = secureBaseDir.canonicalFile
                if (candidate.parentFile == canonicalRoot && candidate.isDirectory) {
                    validatedTargetFolder = candidate
                }
            } catch (_: Exception) {
                validatedTargetFolder = null
            }
        }

        // Read optional WAL page-replace extras
        val rawReplaceName = intent.getStringExtra("REPLACE_PAGE_NAME")
        val rawOrigHash = intent.getStringExtra("EXPECTED_ORIG_SHA256")
        val rawOrigSize = intent.getLongExtra("EXPECTED_ORIG_SIZE", -1L)
        if (validatedTargetFolder != null &&
            !rawReplaceName.isNullOrBlank() &&
            ProjectStorageLockManager.isValidPageFileName(rawReplaceName) &&
            !rawOrigHash.isNullOrBlank() &&
            rawOrigSize > 0L
        ) {
            replacePageName = rawReplaceName
            expectedOrigSha256 = rawOrigHash
            expectedOrigSize = rawOrigSize
        }

        val density = resources.displayMetrics.density
        val dp = { v: Int -> (v * density).toInt() }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF18181B.toInt())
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
            setOnClickListener {
                if (!isSavingInProgress) finish()
            }
        }

        val defaultDocName = validatedTargetFolder?.name
            ?: "Doc_${SimpleDateFormat("ddMM_HHmm", Locale.getDefault()).format(Date())}"

        etDocTitle = EditText(this).apply {
            setText(defaultDocName)
            hint = "Document Name"
            textSize = 14f
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFFBBF7D0.toInt())
            setBackgroundColor(0x26FFFFFF)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            isSingleLine = true
            isEnabled = (validatedTargetFolder == null)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }

        btnShareQuick = makeZeroClipButton("PDF", 0xFFEA580C.toInt(), 0xFFFFFFFF.toInt(), 12f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(38)).apply { marginEnd = dp(6) }
            setOnClickListener {
                if (editedBitmaps.isNotEmpty() && !isSavingInProgress) {
                    saveProjectAndFinish(shareImmediately = true)
                }
            }
        }

        btnDone = makeZeroClipButton("Done", 0xFFFFFFFF.toInt(), 0xFF14532D.toInt(), 13f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(dp(68), dp(38))
            setOnClickListener {
                if (editedBitmaps.isNotEmpty() && !isSavingInProgress) {
                    saveProjectAndFinish(shareImmediately = false)
                }
            }
        }

        topBar.addView(btnBack)
        topBar.addView(etDocTitle)
        topBar.addView(btnShareQuick)
        topBar.addView(btnDone)
        root.addView(topBar)

        val stageFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply { setMargins(dp(10), dp(4), dp(10), dp(2)) }
            setBackgroundColor(0xFF18181B.toInt())
        }

        ivPreview = ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            scaleType = ImageView.ScaleType.FIT_CENTER
        }

        tvLoadingBanner = TextView(this).apply {
            text = "Sharpening & Enhancing HD Text..."
            textSize = 15f
            setTextColor(0xFFFFFFFF.toInt())
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setBackgroundColor(0xCC18181B.toInt())
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        stageFrame.addView(ivPreview)
        stageFrame.addView(tvLoadingBanner)
        root.addView(stageFrame)

        val navAndApplyRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(2), dp(12), dp(4))
        }

        val btnPrev = makeZeroClipButton("<", 0xFF27272A.toInt(), 0xFFFFFFFF.toInt(), 13f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(30))
            setOnClickListener {
                if (currentIndex > 0) {
                    currentIndex--
                    syncSlidersToCurrentPage()
                    updatePageDisplay()
                    rebuildFilterThumbnails()
                }
            }
        }

        tvPageIndicator = TextView(this).apply {
            text = "1/1"
            textSize = 12.5f
            setTextColor(0xFFFFFFFF.toInt())
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(10), 0, dp(10), 0)
        }

        val btnNext = makeZeroClipButton(">", 0xFF27272A.toInt(), 0xFFFFFFFF.toInt(), 13f, dp).apply {
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(30))
            setOnClickListener {
                if (currentIndex < editedBitmaps.size - 1) {
                    currentIndex++
                    syncSlidersToCurrentPage()
                    updatePageDisplay()
                    rebuildFilterThumbnails()
                }
            }
        }

        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }

        cbApplyToAll = CheckBox(this).apply {
            text = "Apply to all pages"
            textSize = 11.5f
            setTextColor(0xFFE4E4E7.toInt())
            buttonTintList = android.content.res.ColorStateList.valueOf(0xFFEA580C.toInt())
        }

        navAndApplyRow.addView(btnPrev)
        navAndApplyRow.addView(tvPageIndicator)
        navAndApplyRow.addView(btnNext)
        navAndApplyRow.addView(spacer)
        navAndApplyRow.addView(cbApplyToAll)
        root.addView(navAndApplyRow)

        adjustBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF27272A.toInt())
            setPadding(dp(12), dp(6), dp(12), dp(6))
            visibility = View.GONE
        }

        val brightRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val tvB = TextView(this).apply {
            text = "Bright"
            textSize = 11f
            setTextColor(0xFFFFFFFF.toInt())
            layoutParams = LinearLayout.LayoutParams(dp(54), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        sbBrightness = SeekBar(this).apply {
            max = 100
            progress = 50
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser && originalBitmaps.isNotEmpty()) {
                        applyCurrentToneAdjustments()
                    }
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        brightRow.addView(tvB)
        brightRow.addView(sbBrightness)

        val contrastRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        val tvC = TextView(this).apply {
            text = "Contrast"
            textSize = 11f
            setTextColor(0xFFFFFFFF.toInt())
            layoutParams = LinearLayout.LayoutParams(dp(54), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        sbContrast = SeekBar(this).apply {
            max = 100
            progress = 50
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser && originalBitmaps.isNotEmpty()) {
                        applyCurrentToneAdjustments()
                    }
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        contrastRow.addView(tvC)
        contrastRow.addView(sbContrast)

        adjustBar.addView(brightRow)
        adjustBar.addView(contrastRow)
        root.addView(adjustBar)

        val filterScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(0xFF27272A.toInt())
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }

        filterThumbRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        filterScroll.addView(filterThumbRow)
        root.addView(filterScroll)

        val bottomToolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0xFF14532D.toInt())
            setPadding(dp(2), dp(6), dp(2), dp(8))
        }

        fun makeBottomTool(icon: String, label: String, onClick: () -> Unit): LinearLayout {
            return LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    if (editedBitmaps.isNotEmpty() && !isSavingInProgress) onClick()
                }

                val tvIcon = TextView(this@ScanPreviewActivity).apply {
                    text = icon
                    textSize = 15f
                    setTextColor(0xFFFFFFFF.toInt())
                    gravity = Gravity.CENTER
                }
                val tvLbl = TextView(this@ScanPreviewActivity).apply {
                    text = label
                    textSize = 10.5f
                    maxLines = 1
                    setTextColor(0xFFFFFFFF.toInt())
                    gravity = Gravity.CENTER
                }
                addView(tvIcon)
                addView(tvLbl)
            }
        }

        bottomToolbar.addView(makeBottomTool("📷", "Retake") {
            isRetakeMode = true
            launchScannerForMore(pageLimit = 1)
        })

        if (replacePageName == null) {
            bottomToolbar.addView(makeBottomTool("➕", "Add") {
                isRetakeMode = false
                launchScannerForMore(pageLimit = 20)
            })
        }

        bottomToolbar.addView(makeBottomTool("↺", "Left") {
            rotateCurrentPageLeft()
        })

        bottomToolbar.addView(makeBottomTool("✂️", "Crop") {
            openPerspectiveWarpCropDialog()
        })

        bottomToolbar.addView(makeBottomTool("☀️", "Adjust") {
            adjustBar.visibility = if (adjustBar.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        })

        root.addView(bottomToolbar)
        setContentView(root)

        val uriStrings = ArrayList<String>()
        intent.getStringArrayListExtra("SCAN_URIS")?.let { uriStrings.addAll(it) }

        if (uriStrings.isEmpty()) {
            if (intent.action == Intent.ACTION_SEND) {
                val singleUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                singleUri?.let { uriStrings.add(it.toString()) }
            } else if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
                val multiUris = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                multiUris?.take(30)?.forEach { uriStrings.add(it.toString()) }
            }
        }

        if (uriStrings.isEmpty()) {
            Toast.makeText(this, "No valid image found", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val initialFilterMode = if (replacePageName != null) 2 else 0 // Keep Original look by default when editing existing page

        Thread {
            val loadedOrig = ArrayList<Bitmap>()
            val loadedEdit = ArrayList<Bitmap>()

            for (uriStr in uriStrings.take(30)) {
                val parsedUri = Uri.parse(uriStr)
                decodeUltraHdUri(parsedUri, 2800)?.let { bmp ->
                    loadedOrig.add(bmp)
                    loadedEdit.add(renderFilteredPage(bmp, initialFilterMode, 0f, 1f))
                }
            }

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                tvLoadingBanner.visibility = View.GONE
                if (loadedOrig.isEmpty()) {
                    Toast.makeText(this, "Could not load photo, please try again", Toast.LENGTH_SHORT).show()
                    finish()
                } else {
                    originalBitmaps.addAll(loadedOrig)
                    editedBitmaps.addAll(loadedEdit)
                    repeat(loadedOrig.size) {
                        pageFilterModes.add(initialFilterMode)
                        pageBrightness.add(0f)
                        pageContrast.add(1f)
                    }
                    updatePageDisplay()
                    rebuildFilterThumbnails()
                }
            }
        }.start()
    }

    private fun makeZeroClipButton(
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
            setPadding(dp(4), 0, dp(4), 0)
            setTypeface(null, Typeface.BOLD)
            setTextColor(txtColor)
            setBackgroundColor(bgColor)
        }
    }

    private fun decodeUltraHdUri(uri: Uri, maxDim: Int): Bitmap? {
        if (uri.scheme != "content") return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= maxDim || bounds.outHeight / (sample * 2) >= maxDim) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inDither = false
                inPreferQualityOverSpeed = true
            }
            val decoded = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
            val big = max(decoded.width, decoded.height)
            if (big > maxDim) {
                val ratio = maxDim.toFloat() / big.toFloat()
                val scaled = Bitmap.createScaledBitmap(
                    decoded,
                    (decoded.width * ratio).toInt().coerceAtLeast(1),
                    (decoded.height * ratio).toInt().coerceAtLeast(1),
                    true
                )
                if (scaled !== decoded) decoded.recycle()
                scaled
            } else {
                decoded
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun sharpenDocumentText(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        if (w < 10 || h < 10) return src

        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val outPixels = pixels.copyOf()

        for (y in 1 until h - 1) {
            val rowOffset = y * w
            val prevOffset = (y - 1) * w
            val nextOffset = (y + 1) * w
            for (x in 1 until w - 1) {
                val idx = rowOffset + x
                val c = pixels[idx]
                val top = pixels[prevOffset + x]
                val bot = pixels[nextOffset + x]
                val left = pixels[idx - 1]
                val right = pixels[idx + 1]

                val cR = (c shr 16) and 0xFF
                val cG = (c shr 8) and 0xFF
                val cB = c and 0xFF

                val avgR = (((top shr 16) and 0xFF) + ((bot shr 16) and 0xFF) + ((left shr 16) and 0xFF) + ((right shr 16) and 0xFF)) shr 2
                val avgG = (((top shr 8) and 0xFF) + ((bot shr 8) and 0xFF) + ((left shr 8) and 0xFF) + ((right shr 8) and 0xFF)) shr 2
                val avgB = ((top and 0xFF) + (bot and 0xFF) + (left and 0xFF) + (right and 0xFF)) shr 2

                val sharpR = (cR + ((cR - avgR) * 3) / 2).coerceIn(0, 255)
                val sharpG = (cG + ((cG - avgG) * 3) / 2).coerceIn(0, 255)
                val sharpB = (cB + ((cB - avgB) * 3) / 2).coerceIn(0, 255)

                outPixels[idx] = (0xFF shl 24) or (sharpR shl 16) or (sharpG shl 8) or sharpB
            }
        }

        return Bitmap.createBitmap(outPixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun syncSlidersToCurrentPage() {
        if (pageBrightness.isEmpty()) return
        val b = pageBrightness[currentIndex]
        val c = pageContrast[currentIndex]
        sbBrightness.progress = (((b + 60f) / 120f) * 100f).toInt().coerceIn(0, 100)
        sbContrast.progress = (((c - 0.6f) / 0.9f) * 100f).toInt().coerceIn(0, 100)
    }

    private fun applyCurrentToneAdjustments() {
        val extraBright = ((sbBrightness.progress - 50) / 50f) * 60f
        val extraContrast = 1f + ((sbContrast.progress - 50) / 50f) * 0.45f

        if (cbApplyToAll.isChecked) {
            for (i in originalBitmaps.indices) {
                pageBrightness[i] = extraBright
                pageContrast[i] = extraContrast
                editedBitmaps[i] = renderFilteredPage(originalBitmaps[i], pageFilterModes[i], extraBright, extraContrast)
            }
        } else {
            pageBrightness[currentIndex] = extraBright
            pageContrast[currentIndex] = extraContrast
            editedBitmaps[currentIndex] = renderFilteredPage
