package com.docmitra.scanner

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.media.MediaActionSound
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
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

class MainActivity : AppCompatActivity() {

    private var isHindi = false
    private var sortByName = false
    private var searchQuery = ""
    private var targetFolder: String? = null
    private var tempCamFile: File? = null
    private var shutter: MediaActionSound? = null
    @Volatile private var isBusy = false
    private val bgExec = Executors.newSingleThreadExecutor()

    private lateinit var recentDocsContainer: LinearLayout
    private lateinit var tvAllDocsCount: TextView
    private lateinit var btnSortDocs: MaterialButton
    private lateinit var viewDocsTab: LinearLayout
    private lateinit var viewToolsTab: ScrollView
    private lateinit var ivTabDocs: ImageView
    private lateinit var tvTabDocs: TextView
    private lateinit var ivTabTools: ImageView
    private lateinit var tvTabTools: TextView

    private val camPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) openDirectCam() else Toast.makeText(this, "Camera permission required", Toast.LENGTH_SHORT).show()
    }

    private val directCam = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = tempCamFile
        if (ok && f != null && f.exists() && f.length() > 0) {
            playClick()
            val u = FileProvider.getUriForFile(this, "${packageName}.fileprovider", f)
            openStudio(arrayListOf(u.toString()))
        } else targetFolder = null
    }

    private val galMulti = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (!uris.isNullOrEmpty()) {
            val list = ArrayList<String>()
            for ((i, u) in uris.take(25).withIndex()) copyToCache(u, "g_${System.currentTimeMillis()}_$i.jpg")?.let { list.add(it.toString()) }
            if (list.isNotEmpty()) openStudio(list) else targetFolder = null
        } else targetFolder = null
    }

    private val mlScanner = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val pages = GmsDocumentScanningResult.fromActivityResultIntent(res.data)?.pages
            if (!pages.isNullOrEmpty()) {
                playClick()
                val list = ArrayList<String>()
                for ((i, p) in pages.withIndex()) copyToCache(p.imageUri, "s_${System.currentTimeMillis()}_$i.jpg")?.let { list.add(it.toString()) }
                if (list.isNotEmpty()) openStudio(list) else targetFolder = null
            } else targetFolder = null
        } else targetFolder = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        try { shutter = MediaActionSound().apply { load(MediaActionSound.SHUTTER_CLICK) } } catch (_: Exception) {}
        setContentView(R.layout.activity_main)

        recentDocsContainer = findViewById(R.id.recentDocsContainer)
        tvAllDocsCount = findViewById(R.id.tvAllDocsCount)
        btnSortDocs = findViewById(R.id.btnSortDocs)
        viewDocsTab = findViewById(R.id.viewDocsTab)
        viewToolsTab = findViewById(R.id.viewToolsTab)
        ivTabDocs = findViewById(R.id.ivTabDocs)
        tvTabDocs = findViewById(R.id.tvTabDocs)
        ivTabTools = findViewById(R.id.ivTabTools)
        tvTabTools = findViewById(R.id.tvTabTools)

        bgExec.execute {
            cleanOldCache(); migrateLegacy()
            runOnUiThread { if (!isFinishing && !isDestroyed) loadDocs() }
        }

        findViewById<MaterialButton>(R.id.btnLangToggle).setOnClickListener { isHindi = !isHindi; updateLang() }
        findViewById<MaterialButton>(R.id.btnAboutInfo).setOnClickListener { startActivity(Intent(this, AboutActivity::class.java)) }
        findViewById<MaterialButton>(R.id.btnQuickGallery).setOnClickListener { targetFolder = null; galMulti.launch("image/*") }
        btnSortDocs.setOnClickListener { sortByName = !sortByName; btnSortDocs.text = if (sortByName) "⇅ Sort: Name" else "⇅ Sort: Recent"; loadDocs() }
        findViewById<MaterialCardView>(R.id.cardCamScan).setOnClickListener {
            if (!isBusy) { targetFolder = null; startMlScanner() }
        }
        findViewById<LinearLayout>(R.id.navTabDocs).setOnClickListener { switchTab(true) }
        findViewById<LinearLayout>(R.id.navTabTools).setOnClickListener { switchTab(false) }

        findViewById<EditText>(R.id.etSearchDocs).addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) { searchQuery = s?.toString()?.trim() ?: ""; loadDocs() }
            override fun afterTextChanged(s: Editable?) {}
        })

        setupCards(); switchTab(true)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); switchTab(true); loadDocs() }
    override fun onResume() { super.onResume(); loadDocs() }
    override fun onDestroy() { super.onDestroy(); try { shutter?.release() } catch (_: Exception) {}; bgExec.shutdownNow() }

    private fun playClick() { try { shutter?.play(MediaActionSound.SHUTTER_CLICK) } catch (_: Exception) {} }

    private fun openDirectCam() {
        try {
            val f = File(cacheDir, "cam_${System.currentTimeMillis()}.jpg")
            tempCamFile = f
            directCam.launch(FileProvider.getUriForFile(this, "${packageName}.fileprovider", f))
        } catch (e: Exception) { Toast.makeText(this, "Camera error: ${e.message}", Toast.LENGTH_SHORT).show() }
    }

    private fun startMlScanner() {
        val opts = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true).setPageLimit(25)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL).build()
        GmsDocumentScanning.getClient(opts).getStartScanIntent(this)
            .addOnSuccessListener { mlScanner.launch(IntentSenderRequest.Builder(it).build()) }
            .addOnFailureListener {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) openDirectCam()
                else camPerm.launch(Manifest.permission.CAMERA)
            }
    }

    private fun copyToCache(src: Uri, name: String): Uri? = try {
        val out = File(cacheDir, name)
        contentResolver.openInputStream(src)?.use { i -> FileOutputStream(out).use { o -> i.copyTo(o) } }
        if (out.exists() && out.length() > 0) FileProvider.getUriForFile(this, "${packageName}.fileprovider", out) else null
    } catch (_: Exception) { null }

    private fun openStudio(uris: ArrayList<String>) {
        startActivity(Intent(this, ScanPreviewActivity::class.java).apply {
            putStringArrayListExtra("SCAN_URIS", uris)
            putExtra("TARGET_PROJECT_DIR", targetFolder)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
        targetFolder = null
    }

    private fun projectsRoot() = File(filesDir, "DocMitra/Projects").apply { if (!exists()) mkdirs() }

    private fun cleanOldCache() {
        try {
            val cut = System.currentTimeMillis() - 1800000L
            cacheDir.listFiles()?.forEach { if (it.isFile && (it.extension.equals("pdf", true) || it.extension.equals("jpg", true)) && it.lastModified() < cut) it.delete() }
        } catch (_: Exception) {}
    }

    private fun migrateLegacy() {
        val root = projectsRoot()
        for (dir in listOf(File(filesDir, "DocMitra"), File(getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "DocMitra"))) {
            if (!dir.exists() || !dir.isDirectory) continue
            dir.listFiles()?.forEach { f ->
                if (!f.isFile) return@forEach
                try {
                    val pDir = File(root, f.nameWithoutExtension.replace("[^a-zA-Z0-9\\u0900-\\u097F_\\- ]".toRegex(), "").trim().ifEmpty { "Doc" }).apply { mkdirs() }
                    if (f.extension.equals("pdf", true)) {
                        val pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY); val r = PdfRenderer(pfd)
                        for (i in 0 until r.pageCount) {
                            val pg = r.openPage(i); val b = Bitmap.createBitmap(pg.width, pg.height, Bitmap.Config.ARGB_8888).apply { eraseColor(-1) }
                            pg.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY); pg.close()
                            FileOutputStream(File(pDir, String.format(Locale.US, "page_%04d.jpg", i + 1))).use { b.compress(Bitmap.CompressFormat.JPEG, 96, it) }; b.recycle()
                        }
                        r.close(); pfd.close(); f.delete()
                    } else if (f.extension.equals("jpg", true)) {
                        val dst = File(pDir, "page_0001.jpg"); if (!dst.exists()) f.copyTo(dst); f.delete()
                    }
                } catch (_: Exception) {}
            }
        }
    }

    private fun switchTab(docs: Boolean) {
        viewDocsTab.visibility = if (docs) View.VISIBLE else View.GONE
        viewToolsTab.visibility = if (docs) View.GONE else View.VISIBLE
        ivTabDocs.setColorFilter(if (docs) 0xFF14532D.toInt() else 0xFF64748B.toInt())
        tvTabDocs.setTextColor(if (docs) 0xFF14532D.toInt() else 0xFF64748B.toInt())
        ivTabTools.setColorFilter(if (docs) 0xFF64748B.toInt() else 0xFF14532D.toInt())
        tvTabTools.setTextColor(if (docs) 0xFF64748B.toInt() else 0xFF14532D.toInt())
    }

    private fun loadDocs() {
        recentDocsContainer.removeAllViews()
        val raw = projectsRoot().listFiles { f -> f.isDirectory && (f.listFiles { x -> x.isFile && x.extension.equals("jpg", true) }?.isNotEmpty() == true) }?.toList() ?: emptyList()
        val sorted = if (sortByName) raw.sortedBy { it.name.lowercase(Locale.getDefault()) } else raw.sortedByDescending { it.lastModified() }
        val list = if (searchQuery.isEmpty()) sorted else sorted.filter { it.name.contains(searchQuery, true) }

        tvAllDocsCount.text = if (isHindi) "सभी फाइलें (${list.size})" else "All docs (${list.size})"
        if (list.isEmpty()) {
            recentDocsContainer.addView(TextView(this).apply {
                text = if (isHindi) "नीचे ऑरेंज कैमरा बटन दबाएं या ऊपर '🖼 Import' से फोटो चुनें।" else "Tap the orange Camera button below or '🖼 Import' above to scan HD."
                setTextColor(0xFF64748B.toInt()); textSize = 14f; gravity = Gravity.CENTER; setPadding(24, 60, 24, 24)
            })
            return
        }

        val d = resources.displayMetrics.density
        for (dir in list) {
            val pages = dir.listFiles { f -> f.isFile && f.extension.equals("jpg", true) }?.sortedBy { it.name } ?: continue
            val card = MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (10 * d).toInt() }
                radius = 12f * d; cardElevation = 1f * d; setCardBackgroundColor(-1); strokeColor = 0xFFE2E8F0.toInt(); strokeWidth = d.toInt()
            }
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding((10 * d).toInt(), (10 * d).toInt(), (6 * d).toInt(), (10 * d).toInt()) }
            val iv = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams((50 * d).toInt(), (62 * d).toInt()); scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(BitmapFactory.decodeFile(pages.first().absolutePath, BitmapFactory.Options().apply { inSampleSize = 4 }))
            }
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = (10 * d).toInt() } }
            col.addView(TextView(this).apply { text = dir.name; setTextColor(0xFF0F172A.toInt()); textSize = 15f; maxLines = 1; setTypeface(null, Typeface.BOLD) })
            val dt = SimpleDateFormat("dd/MM/yy HH:mm", Locale.getDefault()).format(Date(dir.lastModified()))
            col.addView(TextView(this).apply { text = "$dt • ${pages.size} Page(s) • HD"; setTextColor(0xFF14532D.toInt()); textSize = 11f })

            val sBtn = MaterialButton(this).apply {
                text = "Share"; textSize = 11f; isAllCaps = false; minWidth = 0; insetTop = 0; insetBottom = 0
                setPadding((10 * d).toInt(), 0, (10 * d).toInt(), 0); setBackgroundColor(0xFFF0FDF4.toInt()); setTextColor(0xFF14532D.toInt())
                setOnClickListener { sharePdfAsync(dir, pages) }
            }
            val mBtn = MaterialButton(this).apply {
                text = "⋮"; textSize = 18f; minWidth = 0; insetTop = 0; insetBottom = 0; setPadding((8 * d).toInt(), 0, (8 * d).toInt(), 0)
                setBackgroundColor(0); setTextColor(0xFF475569.toInt()); setOnClickListener { showDocMenu(dir, pages) }
            }
            row.addView(iv); row.addView(col); row.addView(sBtn); row.addView(mBtn); card.addView(row)
            card.setOnClickListener { startActivity(Intent(this, DocumentViewerActivity::class.java).apply { putExtra("PROJECT_DIR_PATH", dir.absolutePath) }) }
            recentDocsContainer.addView(card)
        }
    }

    private fun showDocMenu(dir: File, pages: List<File>) {
        AlertDialog.Builder(this).setTitle(dir.name).setItems(arrayOf("Open & Edit", "+ Add Pages", "Rename", "Share PDF", "Delete")) { _, w ->
            when (w) {
                0 -> startActivity(Intent(this, DocumentViewerActivity::class.java).apply { putExtra("PROJECT_DIR_PATH", dir.absolutePath) })
                1 -> { targetFolder = dir.absolutePath; startMlScanner() }
                2 -> {
                    val et = EditText(this).apply { setText(dir.name) }
                    AlertDialog.Builder(this).setTitle("Rename").setView(et).setPositiveButton("Save") { _, _ ->
                        val nn = et.text.toString().replace("[^a-zA-Z0-9\\u0900-\\u097F_\\- ]".toRegex(), "").replace("..", "").trim().take(50)
                        if (nn.isNotEmpty()) { dir.renameTo(File(projectsRoot(), nn)); loadDocs() }
                    }.setNegativeButton("Cancel", null).show()
                }
                3 -> sharePdfAsync(dir, pages)
                4 -> { dir.deleteRecursively(); loadDocs() }
            }
        }.show()
    }

    private fun sharePdfAsync(dir: File, pages: List<File>) {
        if (isBusy) return; isBusy = true
        Toast.makeText(this, "Building HD PDF...", Toast.LENGTH_SHORT).show()
        bgExec.execute {
            try {
                val pdf = File(cacheDir, "${dir.name}.pdf"); val doc = PdfDocument()
                pages.forEachIndexed { i, f ->
                    BitmapFactory.decodeFile(f.absolutePath)?.let { b ->
                        val p = doc.startPage(PdfDocument.PageInfo.Builder(b.width, b.height, i + 1).create())
                        p.canvas.drawBitmap(b, 0f, 0f, null); doc.finishPage(p); b.recycle()
                    }
                }
                FileOutputStream(pdf).use { doc.writeTo(it) }; doc.close()
                runOnUiThread {
                    isBusy = false
                    if (!isFinishing && !isDestroyed) {
                        val u = FileProvider.getUriForFile(this, "${packageName}.fileprovider", pdf)
                        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "application/pdf"; putExtra(Intent.EXTRA_STREAM, u); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }, "Share PDF"))
                    }
                }
            } catch (e: Exception) { runOnUiThread { isBusy = false; Toast.makeText(this, "Error: ${e.message}", Toast.LENGTH_SHORT).show() } }
        }
    }

    private fun setupCards() {
        findViewById<MaterialCardView>(R.id.cardPhotoCompress).setOnClickListener { startActivity(Intent(this, PhotoStudioActivity::class.java).apply { putExtra("MODE", "COMPRESS") }) }
        findViewById<MaterialCardView>(R.id.cardExamPhoto).setOnClickListener { startActivity(Intent(this, PhotoStudioActivity::class.java).apply { putExtra("MODE", "STAMP_SIGN") }) }
        findViewById<MaterialCardView>(R.id.cardImgToPdf).setOnClickListener { startActivity(Intent(this, PdfIdStudioActivity::class.java).apply { putExtra("MODE", "IMG_TO_PDF") }) }
        findViewById<MaterialCardView>(R.id.cardIdMerger).setOnClickListener { startActivity(Intent(this, PdfIdStudioActivity::class.java).apply { putExtra("MODE", "ID_MERGE") }) }
        findViewById<MaterialCardView>(R.id.cardPdfTools).setOnClickListener { startActivity(Intent(this, PdfIdStudioActivity::class.java).apply { putExtra("MODE", "PDF_TOOLS") }) }
        findViewById<MaterialCardView>(R.id.cardIdVault).setOnClickListener { startActivity(Intent(this, VaultActivity::class.java)) }
    }

    private fun updateLang() {
        tvTabDocs.text = if (isHindi) "फाइलें" else "Docs"
        tvTabTools.text = if (isHindi) "टूल्स" else "Tools"
        findViewById<TextView>(R.id.tvToolsHeading).text = if (isHindi) "सभी डॉक्यूमेंट और PDF टूल्स" else "ALL DOCUMENT & PDF TOOLS"
        findViewById<TextView>(R.id.tvTool1).text = if (isHindi) "फोटो साइज कम\nकरें (KB)" else "Photo & Image\nCompress (KB)"
        findViewById<TextView>(R.id.tvTool2).text = if (isHindi) "मोहर व हस्ताक्षर\n(Stamp & Sign)" else "Signature &\nCustom Stamp"
        findViewById<TextView>(R.id.tvTool3).text = if (isHindi) "फोटो से PDF\nबनाएं" else "Image to PDF\nMaker"
        findViewById<TextView>(R.id.tvTool4).text = if (isHindi) "आधार/ID दोनों\nसाइड एक पेज पर" else "ID Card Front\n& Back Merger"
        findViewById<TextView>(R.id.tvTool5).text = if (isHindi) "PDF कंप्रेस,\nमर्ज व लॉक" else "PDF Compress,\nMerge & Lock"
        findViewById<TextView>(R.id.tvTool6).text = if (isHindi) "मेरा ID वॉल्ट\n(फिंगरप्रिंट)" else "My ID Vault\n(Fingerprint)"
        loadDocs()
    }
}
