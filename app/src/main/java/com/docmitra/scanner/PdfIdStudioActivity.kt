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
import kotlin.math.max
import kotlin.math.min

class PdfIdStudioActivity : AppCompatActivity() {

    private var mode = "ID_MERGE"
    private var frontBitmap: Bitmap? = null
    private var backBitmap: Bitmap? = null
    private var activeIdSide = 1 // 1 = Front, 2 = Back
    private var isSideBySide = false
    private var tempCameraFile: File? = null
    private var cameraRequestPurpose = "ID_CARD"

    private lateinit var ivFrontPreview: ImageView
    private lateinit var ivBackPreview: ImageView
    private lateinit var ivMergedPreview: ImageView
    private lateinit var etFileName: EditText

    // Image-to-PDF state
    private val selectedImages = ArrayList<Bitmap>()
    private var imgToPdfQuality = 85 // 85 = HD, 55 = Medium, 30 = Small KB
    private var tvImgPdfStatus: TextView? = null

    // PDF Tools state
    private var selectedPdfUri: Uri? = null
    private var selectedPdfOrigKb: Int = 0
    private var lastCompressedPdfFile: File? = null
    private var pdfQualityPercent: Int = 60
    private val mergePdfUris = ArrayList<Uri>()
    private var tvPdfToolStatus: TextView? = null
    private var sbPdfQuality: SeekBar? = null
    private var tvPdfSliderLabel: TextView? = null

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchDirectCameraInternal()
        } else {
            Toast.makeText(this, "Camera permission required to take photo", Toast.LENGTH_LONG).show()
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
