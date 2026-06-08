package com.example.pixiv_database

import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import com.example.pixiv_database.data.ArtistGallerySection
import com.example.pixiv_database.data.ArtworkGalleryItem
import com.example.pixiv_database.data.PixivArtworkInfo
import com.example.pixiv_database.data.PixivArtworkPage
import com.example.pixiv_database.data.PixivRepository
import com.example.pixiv_database.data.StoredImageInput
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private val worker: ExecutorService = Executors.newSingleThreadExecutor()
    private val imageWorker: ExecutorService = Executors.newFixedThreadPool(2)
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var repository: PixivRepository
    private lateinit var downloadService: PixivDownloadService

    private lateinit var loginButton: MaterialButton
    private lateinit var progressIndicator: LinearProgressIndicator
    private lateinit var statusText: TextView
    private lateinit var refreshGalleryButton: MaterialButton
    private lateinit var galleryEmptyText: TextView
    private lateinit var gallerySectionsContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)
        repository = PixivRepository(applicationContext)
        downloadService = PixivDownloadService(applicationContext, repository)
        configureCookieManager()
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        loginButton = findViewById(R.id.loginButton)
        progressIndicator = findViewById(R.id.progressIndicator)
        statusText = findViewById(R.id.statusText)
        refreshGalleryButton = findViewById(R.id.refreshGalleryButton)
        galleryEmptyText = findViewById(R.id.galleryEmptyText)
        gallerySectionsContainer = findViewById(R.id.gallerySectionsContainer)

        loginButton.setOnClickListener {
            showPixivLoginDialog()
        }
        refreshGalleryButton.setOnClickListener {
            refreshGallery()
        }

        refreshGallery()
        updateLoginStatusText()
        if (savedInstanceState == null) {
            handleIncomingIntent(intent)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onDestroy() {
        worker.shutdownNow()
        imageWorker.shutdownNow()
        repository.close()
        super.onDestroy()
    }

    private fun startDownload(artworkId: String) {
        setBusy(true)
        statusText.text = "作品 $artworkId の情報を取得しています。"

        worker.execute {
            try {
                val result = downloadService.downloadArtwork(artworkId) { progress ->
                    postStatus(progress)
                }
                mainHandler.post {
                    val skippedCount = result.images.count { it.skipped }
                    val savedCount = result.images.size - skippedCount
                    statusText.text = "完了: $savedCount 件保存、$skippedCount 件DB既存としてスキップしました。"
                    renderGallery(result.gallerySections)
                    setBusy(false)
                }
            } catch (error: Exception) {
                mainHandler.post {
                    statusText.text = "失敗: ${error.message ?: error.javaClass.simpleName}"
                    setBusy(false)
                }
            }
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) {
            return
        }
        val mimeType = intent.type.orEmpty()
        if (!mimeType.startsWith("text/")) {
            statusText.text = "共有テキストではないため処理できません。"
            return
        }

        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        if (sharedText.isBlank()) {
            statusText.text = "共有テキストが空です。"
            return
        }

        val sharedUrl = ShareTextParser.extractFirstUrl(sharedText)
        if (sharedUrl == null) {
            statusText.text = "共有テキストからURLを見つけられませんでした。"
            return
        }

        val artworkId = ShareTextParser.extractArtworkId(sharedUrl)
        if (artworkId == null) {
            statusText.text = "共有URLからpixiv作品IDを読み取れませんでした。\n$sharedUrl"
            return
        }

        statusText.text = "共有URLを受け取りました。\n$sharedUrl"
        startDownload(artworkId)
    }

    private fun refreshGallery() {
        worker.execute {
            val sections = repository.loadGallerySections()
            mainHandler.post {
                renderGallery(sections)
            }
        }
    }

    private fun configureCookieManager() {
        CookieManager.getInstance().setAcceptCookie(true)
    }

    private fun showPixivLoginDialog() {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.WHITE)
        }
        val webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    super.onPageFinished(view, url)
                    CookieManager.getInstance().flush()
                    updateLoginStatusText()
                }
            }
            loadUrl(PIXIV_LOGIN_URL)
        }
        root.addView(
            webView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val closeButton = createOverlayButton("X").apply {
            setOnClickListener {
                CookieManager.getInstance().flush()
                updateLoginStatusText()
                dialog.dismiss()
            }
        }
        root.addView(
            closeButton,
            FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.END)
        )

        dialog.setContentView(root)
        dialog.setOnDismissListener {
            webView.destroy()
        }
        dialog.show()
        dialog.window?.apply {
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            setBackgroundDrawable(ColorDrawable(Color.WHITE))
        }
    }

    private fun updateLoginStatusText() {
        if (hasPixivSessionCookie()) {
            statusText.text = "pixivログインセッションがあります。共有URLの保存にCookieを使用します。"
        }
    }

    private fun hasPixivSessionCookie(): Boolean {
        return cookieHeaderFor(PIXIV_HOME_URL)
            ?.contains("PHPSESSID=", ignoreCase = true) == true
    }

    private fun cookieHeaderFor(url: String): String? {
        return CookieManager.getInstance()
            .getCookie(url)
            ?.takeIf { it.isNotBlank() }
    }

    private fun buildPixivHttpError(statusCode: Int, responseText: String): String {
        val authHint = if (statusCode == HttpURLConnection.HTTP_UNAUTHORIZED || statusCode == HttpURLConnection.HTTP_FORBIDDEN) {
            "ログインが必要、またはアカウント側で年齢制限作品の表示設定が必要な作品の可能性があります。"
        } else {
            ""
        }
        return listOf(
            "pixivがHTTP $statusCode を返しました。",
            authHint,
            responseText.take(120)
        ).filter { it.isNotBlank() }.joinToString("")
    }

    private fun fetchArtworkInfo(artworkId: String): PixivArtworkInfo {
        val json = getJson(
            url = "https://www.pixiv.net/ajax/illust/$artworkId",
            referer = "https://www.pixiv.net/artworks/$artworkId"
        )
        if (json.optBoolean("error")) {
            throw IOException(json.optString("message", "作品情報の取得に失敗しました。"))
        }

        val body = json.getJSONObject("body")
        return PixivArtworkInfo(
            pixivArtworkId = artworkId,
            title = body.optString("title", "untitled"),
            userName = body.optString("userName", "unknown_artist"),
            pixivUserId = body.optString("userId", ""),
            sourceUrl = "https://www.pixiv.net/artworks/$artworkId"
        )
    }

    private fun fetchArtworkPages(artworkId: String): List<PixivArtworkPage> {
        val json = getJson(
            url = "https://www.pixiv.net/ajax/illust/$artworkId/pages",
            referer = "https://www.pixiv.net/artworks/$artworkId"
        )
        if (json.optBoolean("error")) {
            throw IOException(json.optString("message", "画像ページ情報の取得に失敗しました。"))
        }

        val body = json.getJSONArray("body")
        return buildList {
            for (index in 0 until body.length()) {
                val urls = body.getJSONObject(index).getJSONObject("urls")
                val imageUrl = urls.optString("original")
                    .ifBlank { urls.optString("regular") }
                    .ifBlank { urls.optString("small") }
                if (imageUrl.isNotBlank()) {
                    add(PixivArtworkPage(pageIndex = index, imageUrl = imageUrl))
                }
            }
        }
    }

    private fun loadOrDownloadPage(
        artwork: PixivArtworkInfo,
        page: PixivArtworkPage,
        outputDir: File
    ): DownloadResult {
        val storedImage = repository.findStoredImage(artwork.pixivArtworkId, page.pageIndex)
        if (storedImage != null) {
            val storedFile = File(storedImage.filePath)
            if (storedFile.exists() && storedFile.length() > 0L) {
                return DownloadResult(
                    pageIndex = page.pageIndex,
                    imageUrl = page.imageUrl,
                    file = storedFile,
                    mimeType = storedImage.mimeType,
                    fileSizeBytes = storedFile.length(),
                    downloadedAt = storedImage.downloadedAt,
                    skipped = true
                )
            }
        }

        return downloadPage(artwork, page, outputDir)
    }

    private fun downloadPage(
        artwork: PixivArtworkInfo,
        page: PixivArtworkPage,
        outputDir: File
    ): DownloadResult {
        val extension = extensionFromUrl(page.imageUrl)
        val target = createUniqueImageFile(outputDir, extension)
        val temp = File(outputDir, "${target.name}.part")
        val connection = (URL(page.imageUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Referer", artwork.sourceUrl)
            setRequestProperty("Accept", "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8")
            cookieHeaderFor(page.imageUrl)?.let { cookieHeader ->
                setRequestProperty("Cookie", cookieHeader)
            }
        }

        try {
            val statusCode = connection.responseCode
            if (statusCode !in 200..299) {
                throw IOException(buildPixivHttpError(statusCode, ""))
            }
            val mimeType = connection.contentType

            connection.inputStream.use { input ->
                FileOutputStream(temp).use { output ->
                    input.copyTo(output)
                }
            }

            if (target.exists() && !target.delete()) {
                throw IOException("既存ファイルを更新できませんでした: ${target.name}")
            }
            if (!temp.renameTo(target)) {
                throw IOException("保存ファイルを確定できませんでした: ${target.name}")
            }
            return DownloadResult(
                pageIndex = page.pageIndex,
                imageUrl = page.imageUrl,
                file = target,
                mimeType = mimeType,
                fileSizeBytes = target.length(),
                downloadedAt = System.currentTimeMillis(),
                skipped = false
            )
        } finally {
            connection.disconnect()
            if (temp.exists() && target.exists()) {
                temp.delete()
            }
        }
    }

    private fun getJson(url: String, referer: String): JSONObject {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Referer", referer)
            setRequestProperty("Accept", "application/json, text/plain, */*")
            setRequestProperty("Accept-Language", "ja,en-US;q=0.8,en;q=0.7")
            cookieHeaderFor(url)?.let { cookieHeader ->
                setRequestProperty("Cookie", cookieHeader)
            }
        }

        try {
            val statusCode = connection.responseCode
            val responseText = if (statusCode in 200..299) {
                connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else {
                connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            }

            if (statusCode !in 200..299) {
                throw IOException(buildPixivHttpError(statusCode, responseText))
            }
            return JSONObject(responseText)
        } finally {
            connection.disconnect()
        }
    }

    private fun createImageDirectory(): File {
        val imageDir = File(filesDir, "images")
        if (!imageDir.exists() && !imageDir.mkdirs()) {
            throw IOException("画像保存用フォルダを作成できませんでした: ${imageDir.absolutePath}")
        }

        return imageDir
    }

    private fun createUniqueImageFile(outputDir: File, extension: String): File {
        var target: File
        do {
            target = File(outputDir, "${System.currentTimeMillis()}_${UUID.randomUUID()}.$extension")
        } while (target.exists())
        return target
    }

    private fun setBusy(isBusy: Boolean) {
        loginButton.isEnabled = !isBusy
        refreshGalleryButton.isEnabled = !isBusy
        progressIndicator.isVisible = isBusy
    }

    private fun postStatus(message: String) {
        mainHandler.post {
            statusText.text = message
        }
    }

    private fun DownloadResult.toStoredImageInput(): StoredImageInput {
        return StoredImageInput(
            pageIndex = pageIndex,
            imageUrl = imageUrl,
            filePath = file.absolutePath,
            mimeType = mimeType,
            fileSizeBytes = fileSizeBytes,
            downloadedAt = downloadedAt
        )
    }

    private fun renderGallery(sections: List<ArtistGallerySection>) {
        val visibleSections = sections.mapNotNull { section ->
            val artworks = section.artworks.mapNotNull { artwork ->
                val existingImages = artwork.images
                    .filter { image -> File(image.filePath).let { it.exists() && it.length() > 0L } }
                    .sortedBy { it.pageIndex }
                if (existingImages.isEmpty()) {
                    null
                } else {
                    artwork.copy(images = existingImages)
                }
            }
            if (artworks.isEmpty()) {
                null
            } else {
                section.copy(
                    artist = section.artist.copy(
                        artworkCount = artworks.size,
                        imageCount = artworks.sumOf { it.images.size }
                    ),
                    artworks = artworks
                )
            }
        }

        gallerySectionsContainer.removeAllViews()
        galleryEmptyText.isVisible = visibleSections.isEmpty()

        visibleSections.forEach { section ->
            gallerySectionsContainer.addView(createArtistSectionView(section))
        }
    }

    private fun createArtistSectionView(section: ArtistGallerySection): LinearLayout {
        val sectionView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(16))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(0, dp(6), 0, dp(6))
            setOnClickListener {
                showArtistGalleryDialog(section)
            }
        }
        val artistTitle = TextView(this).apply {
            text = buildString {
                append(section.artist.name)
                section.artist.pixivUserId?.takeIf { it.isNotBlank() }?.let { append(" / $it") }
                append("  ${section.artist.artworkCount}作品")
            }
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        header.addView(
            artistTitle,
            LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
        )
        header.addView(
            TextView(this).apply {
                text = ">"
                textSize = 18f
                setTextColor(Color.DKGRAY)
                gravity = Gravity.CENTER
            },
            LinearLayout.LayoutParams(
                dp(28),
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        sectionView.addView(
            header,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val gap = dp(3)
        val tileSize = calculateTileSize(gap)
        val grid = GridLayout(this).apply {
            columnCount = GALLERY_COLUMNS
            setPadding(0, dp(8), 0, 0)
        }
        section.artworks.take(PREVIEW_ARTWORK_LIMIT).forEach { artwork ->
            grid.addView(createArtworkTile(artwork, section.artworks, tileSize), GridLayout.LayoutParams().apply {
                width = tileSize
                height = tileSize
                setMargins(0, 0, gap, gap)
            })
        }
        sectionView.addView(
            grid,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        return sectionView
    }

    private fun showArtistGalleryDialog(section: ArtistGallerySection) {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(dp(16), dp(12), dp(16), 0)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            TextView(this).apply {
                text = buildString {
                    append(section.artist.name)
                    append("  ${section.artist.artworkCount}作品")
                }
                textSize = 18f
                setTypeface(typeface, Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            },
            LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
        )
        header.addView(
            TextView(this).apply {
                text = "X"
                textSize = 22f
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                setTextColor(Color.BLACK)
                isClickable = true
                isFocusable = true
                setOnClickListener { dialog.dismiss() }
            },
            LinearLayout.LayoutParams(dp(48), dp(48))
        )
        root.addView(
            header,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val gap = dp(3)
        val tileSize = calculateFullGalleryTileSize(gap)
        val grid = GridLayout(this).apply {
            columnCount = GALLERY_COLUMNS
            setPadding(0, dp(8), 0, dp(24))
        }
        section.artworks.forEach { artwork ->
            grid.addView(createArtworkTile(artwork, section.artworks, tileSize), GridLayout.LayoutParams().apply {
                width = tileSize
                height = tileSize
                setMargins(0, 0, gap, gap)
            })
        }

        root.addView(
            ScrollView(this).apply {
                addView(
                    grid,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT
                    )
                )
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        dialog.setContentView(root)
        dialog.show()
        dialog.window?.apply {
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            setBackgroundDrawable(ColorDrawable(Color.WHITE))
        }
    }

    private fun createArtworkTile(
        artwork: ArtworkGalleryItem,
        artworkList: List<ArtworkGalleryItem>,
        tileSize: Int
    ): FrameLayout {
        val coverImage = artwork.images.minBy { it.pageIndex }
        val frame = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(235, 235, 235))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                val startIndex = artworkList.indexOfFirst { it.databaseId == artwork.databaseId }
                    .coerceAtLeast(0)
                showArtworkViewer(artworkList, startIndex)
            }
        }

        val imageView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(Color.rgb(235, 235, 235))
            tag = coverImage.filePath
        }
        frame.addView(
            imageView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        loadImageIntoView(
            imagePath = coverImage.filePath,
            targetWidth = tileSize,
            targetHeight = tileSize,
            imageView = imageView,
            config = Bitmap.Config.RGB_565
        )

        if (artwork.images.size > 1) {
            val countText = TextView(this).apply {
                text = artwork.images.size.toString()
                textSize = 12f
                setTextColor(Color.WHITE)
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                setBackgroundColor(0x99000000.toInt())
            }
            frame.addView(
                countText,
                FrameLayout.LayoutParams(dp(28), dp(24), Gravity.TOP or Gravity.END)
            )
        }

        return frame
    }

    private fun showArtworkViewer(artworks: List<ArtworkGalleryItem>, startIndex: Int) {
        val visibleArtworks = artworks
            .mapNotNull { artwork ->
                val pages = artwork.images
                    .filter { image -> File(image.filePath).let { it.exists() && it.length() > 0L } }
                    .sortedBy { it.pageIndex }
                if (pages.isEmpty()) null else artwork.copy(images = pages)
            }
        if (visibleArtworks.isEmpty()) {
            statusText.text = "表示できる保存済み画像がありません。"
            return
        }

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        val titleText = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(14), dp(10), dp(8), dp(10))
            setBackgroundColor(Color.BLACK)
        }
        header.addView(
            titleText,
            LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
        )

        val closeButton = TextView(this).apply {
            text = "X"
            textSize = 22f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setBackgroundColor(Color.BLACK)
            isClickable = true
            isFocusable = true
            setOnClickListener { dialog.dismiss() }
        }
        header.addView(
            closeButton,
            LinearLayout.LayoutParams(dp(48), dp(48))
        )
        root.addView(
            header,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val pageContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        val scrollView = ScrollView(this).apply {
            setBackgroundColor(Color.BLACK)
            isFillViewport = true
            addView(
                pageContainer,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }
        root.addView(
            scrollView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        var artworkIndex = Math.floorMod(startIndex, visibleArtworks.size)
        fun showArtwork(nextIndex: Int) {
            artworkIndex = Math.floorMod(nextIndex, visibleArtworks.size)
            val artwork = visibleArtworks[artworkIndex]
            titleText.text = "${artwork.title}  ${artworkIndex + 1}/${visibleArtworks.size}"
            pageContainer.removeAllViews()
            scrollView.post { scrollView.scrollTo(0, 0) }
            artwork.images.forEach { page ->
                val imageView = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    adjustViewBounds = true
                    setBackgroundColor(Color.BLACK)
                    tag = page.filePath
                }
                pageContainer.addView(
                    imageView,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                )
                loadImageIntoViewFitWidth(
                    imagePath = page.filePath,
                    targetWidth = resources.displayMetrics.widthPixels,
                    imageView = imageView,
                    config = Bitmap.Config.ARGB_8888
                )
            }
        }

        val gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent,
                velocityX: Float,
                velocityY: Float
            ): Boolean {
                if (e1 == null) return false
                val deltaX = e2.x - e1.x
                val deltaY = e2.y - e1.y
                if (
                    kotlin.math.abs(deltaX) < dp(HORIZONTAL_SWIPE_DISTANCE_DP) ||
                    kotlin.math.abs(deltaX) <= kotlin.math.abs(deltaY) * HORIZONTAL_SWIPE_DOMINANCE ||
                    kotlin.math.abs(velocityX) < dp(HORIZONTAL_SWIPE_VELOCITY_DP)
                ) {
                    return false
                }

                if (deltaX < 0) {
                    showArtwork(artworkIndex + 1)
                } else {
                    showArtwork(artworkIndex - 1)
                }
                return true
            }
        })
        scrollView.setOnTouchListener { _, event ->
            gestureDetector.onTouchEvent(event)
            false
        }

        dialog.setContentView(root)
        dialog.show()
        dialog.window?.apply {
            setLayout(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            setBackgroundDrawable(ColorDrawable(Color.BLACK))
        }
        showArtwork(artworkIndex)
    }

    private fun createOverlayButton(label: String): TextView {
        return TextView(this).apply {
            text = label
            textSize = 22f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setBackgroundColor(0x66000000)
            isClickable = true
            isFocusable = true
        }
    }

    private fun loadImageIntoView(
        imagePath: String,
        targetWidth: Int,
        targetHeight: Int,
        imageView: ImageView,
        config: Bitmap.Config
    ) {
        imageWorker.execute {
            val bitmap = decodeSampledBitmap(imagePath, targetWidth, targetHeight, config)
            mainHandler.post {
                if (imageView.tag == imagePath) {
                    imageView.setImageBitmap(bitmap)
                } else {
                    bitmap?.recycle()
                }
            }
        }
    }

    private fun loadImageIntoViewFitWidth(
        imagePath: String,
        targetWidth: Int,
        imageView: ImageView,
        config: Bitmap.Config
    ) {
        imageWorker.execute {
            val bitmap = decodeSampledBitmap(imagePath, targetWidth, targetWidth * 2, config)
            mainHandler.post {
                if (imageView.tag == imagePath) {
                    if (bitmap != null && bitmap.width > 0) {
                        val height = (targetWidth.toFloat() * bitmap.height / bitmap.width).toInt()
                            .coerceAtLeast(1)
                        imageView.layoutParams = imageView.layoutParams.apply {
                            width = LinearLayout.LayoutParams.MATCH_PARENT
                            this.height = height
                        }
                    }
                    imageView.setImageBitmap(bitmap)
                } else {
                    bitmap?.recycle()
                }
            }
        }
    }

    private fun decodeSampledBitmap(
        imagePath: String,
        targetWidth: Int,
        targetHeight: Int,
        config: Bitmap.Config
    ): Bitmap? {
        val bounds = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        BitmapFactory.decodeFile(imagePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null
        }

        val options = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(bounds, targetWidth, targetHeight)
            inPreferredConfig = config
        }
        return BitmapFactory.decodeFile(imagePath, options)
    }

    private fun calculateInSampleSize(
        options: BitmapFactory.Options,
        targetWidth: Int,
        targetHeight: Int
    ): Int {
        var inSampleSize = 1
        var halfWidth = options.outWidth / 2
        var halfHeight = options.outHeight / 2
        while (
            halfWidth / inSampleSize >= targetWidth &&
            halfHeight / inSampleSize >= targetHeight
        ) {
            inSampleSize *= 2
        }
        return inSampleSize
    }

    private fun calculateTileSize(gap: Int): Int {
        val containerWidth = gallerySectionsContainer.width
            .takeIf { it > 0 }
            ?: (resources.displayMetrics.widthPixels - dp(40))
        return ((containerWidth - gap * (GALLERY_COLUMNS - 1)) / GALLERY_COLUMNS)
            .coerceAtLeast(dp(88))
    }

    private fun calculateFullGalleryTileSize(gap: Int): Int {
        val containerWidth = resources.displayMetrics.widthPixels - dp(32)
        return ((containerWidth - gap * (GALLERY_COLUMNS - 1)) / GALLERY_COLUMNS)
            .coerceAtLeast(dp(88))
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    private fun extensionFromUrl(imageUrl: String): String {
        val path = URL(imageUrl).path
        val extension = path.substringAfterLast('.', missingDelimiterValue = "jpg").lowercase()
        return if (extension.matches(Regex("""[a-z0-9]{2,5}"""))) extension else "jpg"
    }

    private data class DownloadResult(
        val file: File,
        val pageIndex: Int,
        val imageUrl: String,
        val mimeType: String?,
        val fileSizeBytes: Long,
        val downloadedAt: Long,
        val skipped: Boolean
    )

    private companion object {
        private const val GALLERY_COLUMNS = 3
        private const val PREVIEW_ARTWORK_LIMIT = 3
        private const val HORIZONTAL_SWIPE_DISTANCE_DP = 72
        private const val HORIZONTAL_SWIPE_VELOCITY_DP = 320
        private const val HORIZONTAL_SWIPE_DOMINANCE = 1.25f
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val PIXIV_HOME_URL = "https://www.pixiv.net/"
        private const val PIXIV_LOGIN_URL =
            "https://accounts.pixiv.net/login?return_to=https%3A%2F%2Fwww.pixiv.net%2F&source=pc&view_type=page"
        private const val USER_AGENT =
            "Mozilla/5.0 (Android) PixivDatabase/1.0; user-initiated downloader"
    }
}
