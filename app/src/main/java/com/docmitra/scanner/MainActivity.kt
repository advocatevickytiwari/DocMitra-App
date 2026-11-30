package com.docmitra.scanner

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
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
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

class MainActivity : AppCompatActivity() {

    private lateinit var contentScroll: ScrollView
    private lateinit var contentContainer: LinearLayout
    private lateinit var navHomeBtn: LinearLayout
    private lateinit var navFilesBtn: LinearLayout
    private lateinit var navToolsBtn: LinearLayout
    private lateinit var navSettingsBtn: LinearLayout

    private var activeTab = 0 // 0 = Home, 1 = Files, 2 = Tools, 3 = Settings
    private val workerExecutor = Executors.newSingleThreadExecutor()

    private val docScannerLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
            val pages = scanResult?.pages
            if (!pages.isNullOrEmpty()) {
                val safeUriList = ArrayList<String>()
                for ((idx, page) in pages.withIndex()) {
                    try {
                        val outFile = File(cacheDir, "home_scan_${System.currentTimeMillis()}_$idx.jpg")
                        contentResolver.openInputStream(page.imageUri)?.use { input ->
                            FileOutputStream(outFile).use { output -> input.copyTo(output) }
                        }
                        if (outFile.exists() && outFile.length() > 0L) {
                            val persistedUri = FileProvider.getUriForFile(
                                this,
                                "${packageName}.fileprovider",
                                outFile
                            )
                            safeUriList.add(persistedUri.toString())
                        }
                    } catch (_: Exception) {
                    }
                }
                if (safeUriList.isNotEmpty()) {
                    val intent = Intent(this, ScanPreviewActivity::class.java).apply {
                        putStringArrayListExtra("SCAN_URIS", safeUriList)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(intent)
                }
            }
        }
    }

    private val passportPhotoPicker = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            openPassportSheetConfigurator(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )

        getProjectsRoot()

        val density = resources.displayMetrics.density
        val dp = { v: Int -> (v * density).toInt() }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFFFFFFF.toInt())
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFFFFFFFF.toInt())
            setPadding(dp(16), dp(12), dp(16), dp(8))
        }

        val logoBadge = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply {
                marginEnd = dp(10)
            }
            radius = 10f * density
            cardElevation = 0f
            setCardBackgroundColor(0xFF14532D.toInt())
            strokeColor = 0xFFEA580C.toInt()
            strokeWidth = (1.5f * density).toInt()
        }

        val logoMark = TextView(this).apply {
            text = "DM"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        logoBadge.addView(logoMark)

        val brandTitle = TextView(this).apply {
            text = buildStyledBrandTitle()
            textSize = 24f
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val btnSettingsGear = MaterialButton(this).apply {
            text = "⚙"
            textSize = 20f
            minWidth = dp(42)
            minimumWidth = dp(42)
            insetTop = 0
            insetBottom = 0
            setPadding(0, 0, 0, 0)
            setTextColor(0xFF0F172A.toInt())
            setBackgroundColor(0x00000000)
            setOnClickListener {
                activeTab = 3
                updateBottomNavVisuals(dp)
                renderActiveTab(dp)
            }
        }

        topBar.addView(logoBadge)
        topBar.addView(brandTitle)
        topBar.addView(btnSettingsGear)
        root.addView(topBar)

        contentScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            setBackgroundColor(0xFFFFFFFF.toInt())
        }

        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(6), dp(16), dp(20))
        }
        contentScroll.addView(contentContainer)
        root.addView(contentScroll)

        val navDivider = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
            setBackgroundColor(0xFFE2E8F0.toInt())
        }
        root.addView(navDivider)

        val bottomNav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0xFFFFFFFF.toInt())
            setPadding(dp(6), dp(6), dp(6), dp(8))
        }

        navHomeBtn = makeNavItem("🏠", "Home", dp) {
            activeTab = 0
            updateBottomNavVisuals(dp)
            renderActiveTab(dp)
        }
        navFilesBtn = makeNavItem("📁", "Files", dp) {
            activeTab = 1
            updateBottomNavVisuals(dp)
            renderActiveTab(dp)
        }
        navToolsBtn = makeNavItem("🛠", "Tools", dp) {
            activeTab = 2
            updateBottomNavVisuals(dp)
            renderActiveTab(dp)
        }
        navSettingsBtn = makeNavItem("⚙", "Settings", dp) {
            activeTab = 3
            updateBottomNavVisuals(dp)
            renderActiveTab(dp)
        }

        bottomNav.addView(navHomeBtn)
        bottomNav.addView(navFilesBtn)
        bottomNav.addView(navToolsBtn)
        bottomNav.addView(navSettingsBtn)
        root.addView(bottomNav)

        setContentView(root)
        updateBottomNavVisuals(dp)
        renderActiveTab(dp)
    }

    override fun onResume() {
        super.onResume()
        val dp = { v: Int -> (v * resources.displayMetrics.density).toInt() }
        renderActiveTab(dp)
    }

    override fun onDestroy() {
        super.onDestroy()
        workerExecutor.shutdownNow()
    }

    private fun buildStyledBrandTitle(): SpannableString {
        val full = "DocMitra"
        val span = SpannableString(full)
        span.setSpan(
            ForegroundColorSpan(0xFFEA580C.toInt()),
            0,
            3,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        span.setSpan(
            ForegroundColorSpan(0xFF14532D.toInt()),
            3,
            full.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        return span
    }

    private fun makeNavItem(
        icon: String,
        label: String,
        dp: (Int) -> Int,
        onClick: () -> Unit
    ): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(2), dp(4), dp(2), dp(2))
            setOnClickListener { onClick() }

            val tvIco = TextView(this@MainActivity).apply {
                text = icon
                textSize = 18f
                gravity = Gravity.CENTER
            }
            val tvLbl = TextView(this@MainActivity).apply {
                text = label
                textSize = 11.5f
                gravity = Gravity.CENTER
                setPadding(0, dp(2), 0, 0)
            }
            addView(tvIco)
            addView(tvLbl)
        }
    }

    private fun updateBottomNavVisuals(dp: (Int) -> Int) {
        val tabs = listOf(navHomeBtn, navFilesBtn, navToolsBtn, navSettingsBtn)
        tabs.forEachIndexed { idx, item ->
            val selected = (idx == activeTab)
            val tvIco = item.getChildAt(0) as? TextView
            val tvLbl = item.getChildAt(1) as? TextView
            tvLbl?.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
            tvLbl?.setTextColor(if (selected) 0xFF14532D.toInt() else 0xFF475569.toInt())
            tvIco?.alpha = if (selected) 1.0f else 0.65f
            item.setBackgroundColor(if (selected) 0xFFF0FDF4.toInt() else 0x00000000)
        }
    }

    private fun renderActiveTab(dp: (Int) -> Int) {
        contentContainer.removeAllViews()
        when (activeTab) {
            0 -> buildHomeDashboard(dp)
            1 -> buildAllFilesScreen(dp)
            2 -> buildToolsScreen(dp)
            3 -> buildSettingsScreen(dp)
        }
    }

    private fun buildHomeDashboard(dp: (Int) -> Int) {
        val density = resources.displayMetrics.density

        val tvHeroTitle = TextView(this).apply {
            text = "Your documents, simplified"
            textSize = 23f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFF14532D.toInt())
        }
        val tvHeroSub = TextView(this).apply {
            text = "Scan, organize and share — all in one place"
            textSize = 14f
            setTextColor(0xFF334155.toInt())
            setPadding(0, dp(4), 0, dp(14))
        }
        contentContainer.addView(tvHeroTitle)
        contentContainer.addView(tvHeroSub)

        val scanHeroCard = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(20) }
            radius = 18f * density
            cardElevation = 3f * density
            setCardBackgroundColor(0xFF14532D.toInt())
            setOnClickListener { startDocumentScanner() }
        }

        val heroRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(16), dp(14), dp(16))
        }

        val leftDocIconBox = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(74)).apply {
                marginEnd = dp(12)
            }
            radius = 12f * density
            cardElevation = 0f
            setCardBackgroundColor(0xFF1E6B3B.toInt())
        }
        val leftDocIcon = TextView(this).apply {
            text = "📄"
            textSize = 30f
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        leftDocIconBox.addView(leftDocIcon)

        val dividerLine = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(1), dp(54)).apply {
                marginEnd = dp(12)
            }
            setBackgroundColor(0x44FFFFFF)
        }

        val centerTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tvScanTitle = TextView(this).apply {
            text = "Scan Document"
            textSize = 18.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFFFFFFFF.toInt())
        }
        val tvScanSub = TextView(this).apply {
            text = "Capture pages into PDF"
            textSize = 13f
            setTextColor(0xFFDCFCE7.toInt())
            setPadding(0, dp(3), 0, 0)
        }
        centerTextCol.addView(tvScanTitle)
        centerTextCol.addView(tvScanSub)

        val rightOrangeCircle = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(54), dp(54)).apply {
                marginStart = dp(8)
            }
            radius = 27f * density
            cardElevation = 0f
            setCardBackgroundColor(0xFFEA580C.toInt())
        }
        val rightScannerGlyph = TextView(this).apply {
            text = "[ • ]"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        rightOrangeCircle.addView(rightScannerGlyph)

        heroRow.addView(leftDocIconBox)
        heroRow.addView(dividerLine)
        heroRow.addView(centerTextCol)
        heroRow.addView(rightOrangeCircle)
        scanHeroCard.addView(heroRow)
        contentContainer.addView(scanHeroCard)

        contentContainer.addView(makeSectionHeader("Quick tools", dp) {
            activeTab = 2
            updateBottomNavVisuals(dp)
            renderActiveTab(dp)
        })

        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        row1.addView(makeToolTile("📑", "Merge PDF", 0xFFEA580C.toInt(), dp) {
            openProjectPickerForPdfAction("merge")
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(64), 1f).apply { marginEnd = dp(6) }
        })
        row1.addView(makeToolTile("🗜", "Compress PDF", 0xFF14532D.toInt(), dp) {
            openProjectPickerForPdfAction("compress")
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(64), 1f).apply { marginStart = dp(6) }
        })
        contentContainer.addView(row1)

        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(20) }
        }
        row2.addView(makeToolTile("🖼", "Passport Photo", 0xFFEA580C.toInt(), dp) {
            passportPhotoPicker.launch("image/*")
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(64), 1f).apply { marginEnd = dp(6) }
        })
        row2.addView(makeToolTile("🪪", "ID Card Maker", 0xFF14532D.toInt(), dp) {
            startDocumentScanner()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(64), 1f).apply { marginStart = dp(6) }
        })
        contentContainer.addView(row2)

        contentContainer.addView(makeSectionHeader("Recent documents", dp) {
            activeTab = 1
            updateBottomNavVisuals(dp)
            renderActiveTab(dp)
        })

        val projects = loadAllProjects()
        if (projects.isEmpty()) {
            contentContainer.addView(
                makeEmptyStateCard("No scanned documents yet. Tap 'Scan Document' above to start.", dp)
            )
        } else {
            projects.take(4).forEach { proj ->
                contentContainer.addView(makeProjectRowCard(proj, dp))
            }
        }
    }

    private fun buildAllFilesScreen(dp: (Int) -> Int) {
        val header = TextView(this).apply {
            text = "All Documents & Projects"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFF14532D.toInt())
            setPadding(0, dp(4), 0, dp(12))
        }
        contentContainer.addView(header)

        val projects = loadAllProjects()
        if (projects.isEmpty()) {
            contentContainer.addView(makeEmptyStateCard("Your saved scans and PDFs will appear here.", dp))
            return
        }

        projects.forEach { proj ->
            contentContainer.addView(makeProjectRowCard(proj, dp))
        }
    }

    private fun buildToolsScreen(dp: (Int) -> Int) {
        val header = TextView(this).apply {
            text = "Document & Photo Tools"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFF14532D.toInt())
            setPadding(0, dp(4), 0, dp(12))
        }
        contentContainer.addView(header)

        val tools = listOf(
            Triple("📷", "Scan Document (HD)", "Multi-page scan with filters & perspective crop") to { startDocumentScanner() },
            Triple("🖼", "Passport Size Photo Maker", "3.5 × 4.5 cm A4 sheet (6, 8, or 12 copies + BG/Border/Name)") to { passportPhotoPicker.launch("image/*") },
            Triple("📑", "Merge PDF", "Combine pages into a single shareable PDF") to { openProjectPickerForPdfAction("merge") },
            Triple("🗜", "Compress PDF", "Reduce PDF size while keeping text readable") to { openProjectPickerForPdfAction("compress") },
            Triple("✂️", "Split / Extract Pages", "Open any project to reorder, rotate, crop, or export") to {
                activeTab = 1
                updateBottomNavVisuals(dp)
                renderActiveTab(dp)
            },
            Triple("🪪", "ID Card Maker", "Scan front & back IDs cleanly onto one sheet") to { startDocumentScanner() }
        )

        tools.forEach { (pair, action) ->
            val (ico, title, desc) = pair
            val card = MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
                radius = 12f * resources.displayMetrics.density
                cardElevation = 1.5f * resources.displayMetrics.density
                setCardBackgroundColor(0xFFFFFFFF.toInt())
                strokeColor = 0xFFE2E8F0.toInt()
                strokeWidth = dp(1)
                setOnClickListener { action() }
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            val tvIcon = TextView(this).apply {
                text = ico
                textSize = 22f
                layoutParams = LinearLayout.LayoutParams(dp(40), LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val tvTitle = TextView(this).apply {
                text = title
                textSize = 15.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(0xFF0F172A.toInt())
            }
            val tvDesc = TextView(this).apply {
                text = desc
                textSize = 12.5f
                setTextColor(0xFF475569.toInt())
                setPadding(0, dp(2), 0, 0)
            }
            col.addView(tvTitle)
            col.addView(tvDesc)

            val tvArrow = TextView(this).apply {
                text = "›"
                textSize = 22f
                setTextColor(0xFFEA580C.toInt())
                setTypeface(null, Typeface.BOLD)
            }

            row.addView(tvIcon)
            row.addView(col)
            row.addView(tvArrow)
            card.addView(row)
            contentContainer.addView(card)
        }
    }

    private fun buildSettingsScreen(dp: (Int) -> Int) {
        val header = TextView(this).apply {
            text = "Settings & Storage Safety"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFF14532D.toInt())
            setPadding(0, dp(4), 0, dp(12))
        }
        contentContainer.addView(header)

        val infoCard = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
            radius = 12f * resources.displayMetrics.density
            cardElevation = 1.5f * resources.displayMetrics.density
            setCardBackgroundColor(0xFFF8FAFC.toInt())
            strokeColor = 0xFFE2E8F0.toInt()
            strokeWidth = dp(1)
        }
        val infoCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        val tvStatus = TextView(this).apply {
            text = "100% Offline • Two-Slot WAL Crash Protection Active"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFF14532D.toInt())
        }
        val tvDetails = TextView(this).apply {
            text = "All documents and passport sheets are processed locally on device with SHA-256 verification and automatic crash recovery."
            textSize = 13f
            setTextColor(0xFF475569.toInt())
            setPadding(0, dp(6), 0, 0)
        }
        infoCol.addView(tvStatus)
        infoCol.addView(tvDetails)
        infoCard.addView(infoCol)
        contentContainer.addView(infoCard)

        val btnVerifyWal = MaterialButton(this).apply {
            text = "Run Crash-Recovery & Integrity Check"
            textSize = 13.5f
            isAllCaps = false
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xFFEA580C.toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(48)
            )
            setOnClickListener {
                workerExecutor.execute {
                    val projects = loadAllProjects()
                    projects.forEach { proj ->
                        ProjectStorageLockManager.recoverProjectIfIdle(proj.dir)
                    }
                    runOnUiThread {
                        Toast.makeText(
                            this@MainActivity,
                            "Checked ${projects.size} project(s) — WAL storage healthy!",
                            Toast.LENGTH_SHORT
                        ).show()
                        renderActiveTab(dp)
                    }
                }
            }
        }
        contentContainer.addView(btnVerifyWal)
    }

    private fun makeSectionHeader(title: String, dp: (Int) -> Int, onSeeAll: () -> Unit): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }

            val tvLeft = TextView(this@MainActivity).apply {
                text = title
                textSize = 18f
                setTypeface(null, Typeface.BOLD)
                setTextColor(0xFF0F172A.toInt())
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val tvRight = TextView(this@MainActivity).apply {
                text = "See all →"
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(0xFF14532D.toInt())
                setPadding(dp(8), dp(4), dp(2), dp(4))
                setOnClickListener { onSeeAll() }
            }

            addView(tvLeft)
            addView(tvRight)
        }
    }

    private fun makeToolTile(
        icon: String,
        title: String,
        iconAccentColor: Int,
        dp: (Int) -> Int,
        onClick: () -> Unit
    ): MaterialCardView {
        val density = resources.displayMetrics.density
        return MaterialCardView(this).apply {
            radius = 12f * density
            cardElevation = 1.5f * density
            setCardBackgroundColor(0xFFFFFFFF.toInt())
            strokeColor = 0xFFE2E8F0.toInt()
            strokeWidth = dp(1)
            setOnClickListener { onClick() }

            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(8), dp(8), dp(8))
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            }

            val tvIco = TextView(this@MainActivity).apply {
                text = icon
                textSize = 20f
                setTextColor(iconAccentColor)
                layoutParams = LinearLayout.LayoutParams(dp(32), LinearLayout.LayoutParams.WRAP_CONTENT)
            }

            val tvLbl = TextView(this@MainActivity).apply {
                text = title
                textSize = 13.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTypeface(null, Typeface.BOLD)
                setTextColor(0xFF0F172A.toInt())
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val tvChev = TextView(this@MainActivity).apply {
                text = "›"
                textSize = 18f
                setTextColor(0xFF64748B.toInt())
            }

            row.addView(tvIco)
            row.addView(tvLbl)
            row.addView(tvChev)
            addView(row)
        }
    }

    private data class ProjectSummary(
        val dir: File,
        val pages: List<File>,
        val lastModified: Long
    )

    private fun loadAllProjects(): List<ProjectSummary> {
        val root = getProjectsRoot()
        val dirs = root.listFiles { f -> f.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { d ->
            ProjectStorageLockManager.recoverProjectIfIdle(d)
            val pages = d.listFiles { f ->
                f.isFile && ProjectStorageLockManager.isValidPageFileName(f.name)
            }?.sortedBy { it.name } ?: emptyList()
            if (pages.isEmpty()) null else ProjectSummary(d, pages, d.lastModified())
        }.sortedByDescending { it.lastModified }
    }

    private fun makeProjectRowCard(proj: ProjectSummary, dp: (Int) -> Int): MaterialCardView {
        val density = resources.displayMetrics.density
        val dateText = SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(proj.lastModified))
        val pageLabel = if (proj.pages.size == 1) "1 Page" else "${proj.pages.size} Pages"

        return MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
            radius = 12f * density
            cardElevation = 1.5f * density
            setCardBackgroundColor(0xFFFFFFFF.toInt())
            strokeColor = 0xFFE2E8F0.toInt()
            strokeWidth = dp(1)
            setOnClickListener { openProjectViewer(proj.dir) }

            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(10), dp(8), dp(10))
            }

            val thumbBox = MaterialCardView(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(58), dp(58)).apply {
                    marginEnd = dp(12)
                }
                radius = 8f * density
                cardElevation = 0f
                setCardBackgroundColor(0xFFF1F5F9.toInt())
            }

            val ivThumb = ImageView(this@MainActivity).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                scaleType = ImageView.ScaleType.CENTER_CROP
                val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                setImageBitmap(BitmapFactory.decodeFile(proj.pages.first().absolutePath, opts))
            }
            thumbBox.addView(ivThumb)

            val infoCol = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val tvName = TextView(this@MainActivity).apply {
                text = "${proj.dir.name}.pdf"
                textSize = 15f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTypeface(null, Typeface.BOLD)
                setTextColor(0xFF0F172A.toInt())
            }

            val tvMeta = TextView(this@MainActivity).apply {
                text = "📅 $dateText  •  $pageLabel"
                textSize = 12f
                setTextColor(0xFF475569.toInt())
                setPadding(0, dp(4), 0, 0)
            }

            infoCol.addView(tvName)
            infoCol.addView(tvMeta)

            val btnMenu = MaterialButton(this@MainActivity).apply {
                text = "⋮"
                textSize = 18f
                minWidth = dp(38)
                minimumWidth = dp(38)
                insetTop = 0
                insetBottom = 0
                setPadding(0, 0, 0, 0)
                setTextColor(0xFF334155.toInt())
                setBackgroundColor(0x00000000)
                setOnClickListener { showProjectOptionsDialog(proj) }
            }

            row.addView(thumbBox)
            row.addView(infoCol)
            row.addView(btnMenu)
            addView(row)
        }
    }

    private fun showProjectOptionsDialog(proj: ProjectSummary) {
        val options = arrayOf("Open Viewer", "Share PDF", "Rename Project", "Delete Project")
        AlertDialog.Builder(this)
            .setTitle(proj.dir.name)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> openProjectViewer(proj.dir)
                    1 -> exportProjectPdfAndShare(proj)
                    2 -> promptRenameProject(proj)
                    3 -> confirmDeleteProject(proj)
                }
            }
            .show()
    }

    private fun promptRenameProject(proj: ProjectSummary) {
        val input = EditText(this).apply {
            setText(proj.dir.name)
            isSingleLine = true
        }
        AlertDialog.Builder(this)
            .setTitle("Rename Document")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val cleaned = input.text.toString()
                    .replace("[^a-zA-Z0-9\\u0900-\\u097F_\\- ]".toRegex(), "")
                    .replace("..", "")
                    .trim()
                    .take(50)
                if (cleaned.isNotEmpty() && cleaned != proj.dir.name) {
                    val dest = File(getProjectsRoot(), cleaned)
                    if (!dest.exists() && proj.dir.renameTo(dest)) {
                        ProjectStorageLockManager.syncDirectoryMandatory(getProjectsRoot())
                        renderActiveTab { v -> (v * resources.displayMetrics.density).toInt() }
                    } else {
                        Toast.makeText(this, "Could not rename (name may exist)", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmDeleteProject(proj: ProjectSummary) {
        AlertDialog.Builder(this)
            .setTitle("Delete '${proj.dir.name}'?")
            .setMessage("All scanned pages in this project will be removed.")
            .setPositiveButton("Delete") { _, _ ->
                proj.dir.deleteRecursively()
                renderActiveTab { v -> (v * resources.displayMetrics.density).toInt() }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openProjectPickerForPdfAction(mode: String) {
        val projects = loadAllProjects()
        if (projects.isEmpty()) {
            Toast.makeText(this, "Scan a document first!", Toast.LENGTH_SHORT).show()
            return
        }
        val names = projects.map { "${it.dir.name} (${it.pages.size}p)" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(if (mode == "compress") "Select Document to Compress" else "Select Document to Export PDF")
            .setItems(names) { _, idx ->
                exportProjectPdfAndShare(projects[idx], compressMode = (mode == "compress"))
            }
            .show()
    }

    private fun exportProjectPdfAndShare(proj: ProjectSummary, compressMode: Boolean = false) {
        Toast.makeText(this, "Preparing PDF...", Toast.LENGTH_SHORT).show()
        workerExecutor.execute {
            try {
                val maxDimLimit = if (compressMode) 1350 else 2400
                val outPdf = File(cacheDir, "${proj.dir.name}.pdf")
                val pdfDoc = PdfDocument()

                proj.pages.forEachIndexed { idx, imgFile ->
                    val raw = BitmapFactory.decodeFile(imgFile.absolutePath) ?: return@forEachIndexed
                    val big = max(raw.width, raw.height).coerceAtLeast(1)
                    val scale = min(1f, maxDimLimit.toFloat() / big.toFloat())
                    val w = (raw.width * scale).toInt().coerceAtLeast(200)
                    val h = (raw.height * scale).toInt().coerceAtLeast(200)
                    val scaled = if (scale < 0.99f) Bitmap.createScaledBitmap(raw, w, h, true) else raw

                    val info = PdfDocument.PageInfo.Builder(scaled.width, scaled.height, idx + 1).create()
                    val page = pdfDoc.startPage(info)
                    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                    page.canvas.drawBitmap(scaled, 0f, 0f, paint)
                    pdfDoc.finishPage(page)

                    if (scaled !== raw) scaled.recycle()
                    raw.recycle()
                }

                FileOutputStream(outPdf).use { fos ->
                    pdfDoc.writeTo(fos)
                    fos.flush()
                }
                pdfDoc.close()

                val kb = (outPdf.length() / 1024L).coerceAtLeast(1L)
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "PDF Ready ($kb KB)", Toast.LENGTH_SHORT).show()
                    val uri = FileProvider.getUriForFile(this@MainActivity, "${packageName}.fileprovider", outPdf)
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/pdf"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(intent, "Share PDF ($kb KB)"))
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "PDF error: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun openPassportSheetConfigurator(photoUri: Uri) {
        val density = resources.displayMetrics.density
        val dp = { v: Int -> (v * density).toInt() }

        val copiesOptions = arrayOf("6 Copies (3×2)", "8 Copies (4×2)", "12 Copies (4×3)")
        val bgOptions = arrayOf("White", "Sky Blue", "Royal Blue")
        val borderOptions = arrayOf("Border: On", "Border: Off")

        var selectedCopiesCount = 6
        var selectedBgMode = 0
        var showBorder = true

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(8))
        }

        val spCopies = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, copiesOptions)
            setSelection(0)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    selectedCopiesCount = when (position) {
                        1 -> 8
                        2 -> 12
                        else -> 6
                    }
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }

        val spBg = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, bgOptions)
            setSelection(0)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    selectedBgMode = position
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }

        val spBorder = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, borderOptions)
            setSelection(0)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    showBorder = (position == 0)
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }

        val etLabel = EditText(this).apply {
            hint = "Optional Name / Date (e.g. VICKY TIWARI)"
            isSingleLine = true
            textSize = 14f
        }

        container.addView(TextView(this).apply {
            text = "Copies per A4 Sheet"
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFF14532D.toInt())
        })
        container.addView(spCopies)

        container.addView(TextView(this).apply {
            text = "Background Tone"
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFF14532D.toInt())
            setPadding(0, dp(10), 0, 0)
        })
        container.addView(spBg)

        container.addView(TextView(this).apply {
            text = "Print Border"
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFF14532D.toInt())
            setPadding(0, dp(10), 0, 0)
        })
        container.addView(spBorder)

        container.addView(TextView(this).apply {
            text = "Name / Date Print Label"
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFF14532D.toInt())
            setPadding(0, dp(10), 0, 0)
        })
        container.addView(etLabel)

        AlertDialog.Builder(this)
            .setTitle("Passport Photo (3.5 × 4.5 cm)")
            .setView(container)
            .setPositiveButton("Generate A4 Sheet") { _, _ ->
                generatePassportA4Sheet(
                    photoUri = photoUri,
                    copyCount = selectedCopiesCount,
                    bgMode = selectedBgMode,
                    showBorder = showBorder,
                    printLabel = etLabel.text.toString().trim()
                )
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun generatePassportA4Sheet(
        photoUri: Uri,
        copyCount: Int,
        bgMode: Int = 0,
        showBorder: Boolean = true,
        printLabel: String = ""
    ) {
        Toast.makeText(
            this,
            "Creating $copyCount Passport Photos (3.5×4.5 cm)...",
            Toast.LENGTH_SHORT
        ).show()

        workerExecutor.execute {
            try {
                val srcBmp = contentResolver.openInputStream(photoUri)?.use { BitmapFactory.decodeStream(it) }
                    ?: throw IllegalStateException("Could not open selected image")

                val a4W = 2480
                val a4H = 3508
                val sheetBmp = Bitmap.createBitmap(a4W, a4H, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(sheetBmp)
                canvas.drawColor(Color.WHITE)

                val cols = if (copyCount == 6) 3 else 4
                val rows = (copyCount + cols - 1) / cols
                val marginX = 140f
                val marginY = 180f
                val gap = 48f

                val maxTileW = (a4W - 2f * marginX - (cols - 1) * gap) / cols
                val maxTileH = (a4H - 2f * marginY - (rows - 1) * gap) / rows
                val aspectRatio = 3.5f / 4.5f

                var photoW = maxTileW
                var photoH = photoW / aspectRatio
                if (photoH > maxTileH) {
                    photoH = maxTileH
                    photoW = photoH * aspectRatio
                }

                val bgColor = when (bgMode) {
                    1 -> 0xFFBAE6FD.toInt() // Sky Blue
                    2 -> 0xFF1D4ED8.toInt() // Royal Blue
                    else -> Color.WHITE
                }

                val srcAspect = srcBmp.width.toFloat() / srcBmp.height.toFloat().coerceAtLeast(1f)
                val cropRect = if (srcAspect > aspectRatio) {
                    val targetW = (srcBmp.height * aspectRatio).toInt()
                    val left = ((srcBmp.width - targetW) / 2).coerceAtLeast(0)
                    Rect(left, 0, left + targetW, srcBmp.height)
                } else {
                    val targetH = (srcBmp.width / aspectRatio).toInt()
                    val top = ((srcBmp.height - targetH) / 4).coerceAtLeast(0)
                    Rect(0, top, srcBmp.width, top + targetH)
                }

                val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = bgColor
                    style = Paint.Style.FILL
                }
                val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0xFF94A3B8.toInt()
                    style = Paint.Style.STROKE
                    strokeWidth = 3f
                }
                val stripBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    style = Paint.Style.FILL
                }
                val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.BLACK
                    textAlign = Paint.Align.CENTER
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    textSize = (photoW * 0.072f).coerceIn(18f, 34f)
                }

                var placed = 0
                for (r in 0 until rows) {
                    for (c in 0 until cols) {
                        if (placed >= copyCount) break
                        val left = marginX + c * (photoW + gap)
                        val top = marginY + r * (photoH + gap)
                        val dstRect = RectF(left, top, left + photoW, top + photoH)

                        canvas.drawRect(dstRect, bgPaint)
                        canvas.drawBitmap(srcBmp, cropRect, dstRect, drawPaint)

                        if (printLabel.isNotEmpty()) {
                            val stripH = (photoH * 0.13f).coerceIn(32f, 68f)
                            val stripRect = RectF(left, dstRect.bottom - stripH, dstRect.right, dstRect.bottom)
                            canvas.drawRect(stripRect, stripBgPaint)
                            val textY = stripRect.centerY() - ((labelPaint.descent() + labelPaint.ascent()) / 2f)
                            canvas.drawText(printLabel, stripRect.centerX(), textY, labelPaint)
                        }

                        if (showBorder) {
                            canvas.drawRect(dstRect, borderPaint)
                        }
                        placed++
                    }
                }
                srcBmp.recycle()

                val fileName = "DocMitra_Passport_${copyCount}x_${System.currentTimeMillis()}.jpg"
                var savedUri: Uri? = null

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/DocMitra")
                    }
                    savedUri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    savedUri?.let { u ->
                        contentResolver.openOutputStream(u)?.use { out ->
                            sheetBmp.compress(Bitmap.CompressFormat.JPEG, 98, out)
                            out.flush()
                        }
                    }
                } else {
                    val outDir = File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                        "DocMitra"
                    )
                    if (!outDir.exists()) outDir.mkdirs()
                    val outFile = File(outDir, fileName)
                    FileOutputStream(outFile).use { out ->
                        sheetBmp.compress(Bitmap.CompressFormat.JPEG, 98, out)
                        out.flush()
                    }
                    savedUri = FileProvider.getUriForFile(
                        this@MainActivity,
                        "${packageName}.fileprovider",
                        outFile
                    )
                }
                sheetBmp.recycle()

                runOnUiThread {
                    Toast.makeText(
                        this@MainActivity,
                        "Saved $copyCount Passport Photos (A4) to Gallery!",
                        Toast.LENGTH_LONG
                    ).show()
                    savedUri?.let { u ->
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "image/jpeg"
                            putExtra(Intent.EXTRA_STREAM, u)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(Intent.createChooser(shareIntent, "Share Passport A4 Sheet"))
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(
                        this@MainActivity,
                        "Passport sheet error: ${e.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun makeEmptyStateCard(message: String, dp: (Int) -> Int): MaterialCardView {
        return MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            radius = 12f * resources.displayMetrics.density
            cardElevation = 0f
            setCardBackgroundColor(0xFFF8FAFC.toInt())
            strokeColor = 0xFFE2E8F0.toInt()
            strokeWidth = dp(1)

            val tv = TextView(this@MainActivity).apply {
                text = message
                textSize = 13.5f
                setTextColor(0xFF475569.toInt())
                setPadding(dp(16), dp(18), dp(16), dp(18))
            }
            addView(tv)
        }
    }

    private fun startDocumentScanner() {
        val options = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(25)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()

        GmsDocumentScanning.getClient(options).getStartScanIntent(this)
            .addOnSuccessListener { intentSender ->
                docScannerLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
            }
            .addOnFailureListener { e ->
                Toast.makeText(this, "Scanner unavailable: ${e.message}", Toast.LENGTH_SHORT).show()
            }
    }

    private fun openProjectViewer(projectDir: File) {
        val intent = Intent(this, DocumentViewerActivity::class.java).apply {
            putExtra("PROJECT_DIR_PATH", projectDir.absolutePath)
        }
        startActivity(intent)
    }

    private fun getProjectsRoot(): File {
        val dir = File(filesDir, "DocMitra/Projects")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }
}
