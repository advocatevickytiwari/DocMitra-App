package com.docmitra.scanner

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.card.MaterialCardView

class SplashActivity : AppCompatActivity() {

    private val splashHandler = Handler(Looper.getMainLooper())
    private val navigateRunnable = Runnable {
        if (!isFinishing && !isDestroyed) {
            startActivity(Intent(this, MainActivity::class.java))
            @Suppress("DEPRECATION")
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )

        val d = resources.displayMetrics.density
        val dp = { v: Int -> (v * d).toInt() }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xFFFFFFFF.toInt())
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }

        val logoCard = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(116), dp(116))
            radius = 28f * d
            cardElevation = 10f * d
            setCardBackgroundColor(0xFFFFFFFF.toInt())
            strokeColor = 0xFFE2E8F0.toInt()
            strokeWidth = (1.5f * d).toInt()
            scaleX = 0.72f
            scaleY = 0.72f
            alpha = 0f
        }

        val ivLogo = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
            setPadding(dp(14), dp(14), dp(14), dp(14))
            setImageResource(R.drawable.ic_app_logo_3d)
        }
        logoCard.addView(ivLogo)

        val brandRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            alpha = 0f
            translationY = 18f * d
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(20) }
        }

        val tvDoc = TextView(this).apply {
            text = "Doc"
            textSize = 34f
            setTextColor(0xFFEA580C.toInt())
            setTypeface(null, Typeface.BOLD)
        }

        val tvMitra = TextView(this).apply {
            text = "Mitra"
            textSize = 34f
            setTextColor(0xFF14532D.toInt())
            setTypeface(null, Typeface.BOLD)
        }
        brandRow.addView(tvDoc)
        brandRow.addView(tvMitra)

        val tvTagline = TextView(this).apply {
            text = "HD Document Scanner • Offline & Secure"
            textSize = 13.5f
            alpha = 0f
            setTextColor(0xFF475569.toInt())
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }

        root.addView(logoCard)
        root.addView(brandRow)
        root.addView(tvTagline)
        setContentView(root)

        logoCard.animate()
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(600L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        brandRow.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(220L)
            .setDuration(550L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        tvTagline.animate()
            .alpha(1f)
            .setStartDelay(450L)
            .setDuration(450L)
            .start()

        splashHandler.postDelayed(navigateRunnable, 1500L)
    }

    override fun onDestroy() {
        splashHandler.removeCallbacks(navigateRunnable)
        super.onDestroy()
    }
}
