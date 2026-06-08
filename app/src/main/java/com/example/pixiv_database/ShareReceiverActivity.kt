package com.example.pixiv_database

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import com.example.pixiv_database.data.PixivRepository
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class ShareReceiverActivity : Activity() {
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        )
        setContentView(createSavingView())

        val incomingIntent = Intent(intent)
        if (!ShareSaveGate.tryAcquire(applicationContext)) {
            Toast.makeText(this, "保存中のため共有をスキップしました", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val appContext = applicationContext
        executor.execute {
            val message = processSharedText(appContext, incomingIntent)
            mainHandler.post {
                Toast.makeText(appContext, message, Toast.LENGTH_LONG).show()
                ShareSaveGate.release(appContext)
                finish()
            }
        }
    }

    override fun onDestroy() {
        executor.shutdown()
        super.onDestroy()
    }

    private fun createSavingView(): FrameLayout {
        val density = resources.displayMetrics.density
        val paddingH = (24 * density).toInt()
        val paddingV = (16 * density).toInt()
        val text = TextView(this).apply {
            text = "pixivを保存中..."
            setTextColor(Color.WHITE)
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(paddingH, paddingV, paddingH, paddingV)
            setBackgroundColor(0xDD202124.toInt())
        }
        return FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            addView(
                text,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                )
            )
        }
    }
}

private fun processSharedText(context: Context, intent: Intent): String {
    val result = runCatching {
        if (intent.action != Intent.ACTION_SEND) {
            error("Unsupported action")
        }
        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        val sharedUrl = ShareTextParser.extractFirstUrl(sharedText)
            ?: error("共有テキストからURLを見つけられませんでした")
        val artworkId = ShareTextParser.extractArtworkId(sharedUrl)
            ?: error("共有URLからpixiv作品IDを読み取れませんでした")

        val repository = PixivRepository(context)
        try {
            val summary = PixivDownloadService(context, repository).downloadArtwork(artworkId)
            val savedCount = summary.images.count { !it.skipped }
            val skippedCount = summary.images.size - savedCount
            "保存完了: ${savedCount}件保存、${skippedCount}件スキップ"
        } finally {
            repository.close()
        }
    }

    return result.getOrElse { error ->
        "保存失敗: ${error.message ?: error.javaClass.simpleName}"
    }
}
