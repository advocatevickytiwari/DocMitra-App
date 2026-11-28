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
    private var currentSearchQuery = ""
    private var targetProjectFolderForScan: String? = null
    private var tempDirectCamFile: File? = null
    private var shutterSound: MediaActionSound? = null
    @Volatile private var isBusyProcessing = false

    private val bgExecutor = Executors.newSingleThreadExecutor()

    private lateinit var recentDocsContainer: LinearLayout
    private lateinit var tvAllDocsCount: TextView
    private lateinit var btnSortDocs: MaterialButton
    private lateinit var viewDocsTab: LinearLayout
    private lateinit var viewToolsTab: ScrollView
    private lateinit var ivTabDocs: ImageView
    private lateinit var tvTabDocs: TextView
    private lateinit var ivTabTools: ImageView
    private lateinit var tvTabTools: TextView

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchDirectSystemCamera()
        } else {
            Toast.makeText(this, "Camera permission denied. Please allow Camera in Settings.", Toast.LENGTH_LONG).show()
        }
    }

    private val directCameraLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
