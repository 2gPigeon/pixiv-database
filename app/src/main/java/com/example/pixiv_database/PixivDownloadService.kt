package com.example.pixiv_database

import android.content.Context
import android.webkit.CookieManager
import com.example.pixiv_database.data.ArtistGallerySection
import com.example.pixiv_database.data.PixivArtworkInfo
import com.example.pixiv_database.data.PixivArtworkPage
import com.example.pixiv_database.data.PixivRepository
import com.example.pixiv_database.data.SavedArtworkRecord
import com.example.pixiv_database.data.StoredImageInput
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

class PixivDownloadService(
    private val context: Context,
    private val repository: PixivRepository
) {
    fun downloadArtwork(
        artworkId: String,
        onProgress: (String) -> Unit = {}
    ): PixivDownloadSummary {
        val newFiles = mutableListOf<File>()
        try {
            val artwork = fetchArtworkInfo(artworkId)
            val pages = fetchArtworkPages(artworkId)
            if (pages.isEmpty()) {
                throw IOException("保存できる画像URLが見つかりませんでした。")
            }

            val imageDir = createImageDirectory()
            val results = mutableListOf<PixivDownloadedImage>()
            pages.forEachIndexed { index, page ->
                onProgress("${artwork.userName} / ${artwork.title} を保存中です。${index + 1}/${pages.size}")
                val result = loadOrDownloadPage(artwork, page, imageDir)
                if (!result.skipped) {
                    newFiles += result.file
                }
                results += result
            }

            val savedArtwork = repository.saveDownloadedArtwork(
                artwork = artwork,
                images = results.map { it.toStoredImageInput() }
            )

            return PixivDownloadSummary(
                imageDir = imageDir,
                savedArtwork = savedArtwork,
                images = results,
                gallerySections = repository.loadGallerySections()
            )
        } catch (error: Exception) {
            newFiles.forEach { file ->
                if (file.exists()) {
                    file.delete()
                }
            }
            throw error
        }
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
    ): PixivDownloadedImage {
        val storedImage = repository.findStoredImage(artwork.pixivArtworkId, page.pageIndex)
        if (storedImage != null) {
            val storedFile = File(storedImage.filePath)
            if (storedFile.exists() && storedFile.length() > 0L) {
                return PixivDownloadedImage(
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
    ): PixivDownloadedImage {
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
            return PixivDownloadedImage(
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
        val imageDir = File(context.filesDir, "images")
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

    private fun PixivDownloadedImage.toStoredImageInput(): StoredImageInput {
        return StoredImageInput(
            pageIndex = pageIndex,
            imageUrl = imageUrl,
            filePath = file.absolutePath,
            mimeType = mimeType,
            fileSizeBytes = fileSizeBytes,
            downloadedAt = downloadedAt
        )
    }

    private fun extensionFromUrl(imageUrl: String): String {
        val path = URL(imageUrl).path
        val extension = path.substringAfterLast('.', missingDelimiterValue = "jpg").lowercase()
        return if (extension.matches(Regex("""[a-z0-9]{2,5}"""))) extension else "jpg"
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

    private companion object {
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val USER_AGENT =
            "Mozilla/5.0 (Android) PixivDatabase/1.0; user-initiated downloader"
    }
}

data class PixivDownloadSummary(
    val imageDir: File,
    val savedArtwork: SavedArtworkRecord,
    val images: List<PixivDownloadedImage>,
    val gallerySections: List<ArtistGallerySection>
)

data class PixivDownloadedImage(
    val file: File,
    val pageIndex: Int,
    val imageUrl: String,
    val mimeType: String?,
    val fileSizeBytes: Long,
    val downloadedAt: Long,
    val skipped: Boolean
)
