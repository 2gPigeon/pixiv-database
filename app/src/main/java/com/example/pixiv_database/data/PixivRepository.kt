package com.example.pixiv_database.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.util.LinkedHashMap

class PixivRepository(context: Context) {
    private val appContext = context.applicationContext
    private val databaseHelper = PixivDatabaseHelper(appContext)

    val databasePath: String
        get() = appContext.getDatabasePath(PixivDatabaseHelper.DATABASE_NAME).absolutePath

    fun saveDownloadedArtwork(
        artwork: PixivArtworkInfo,
        images: List<StoredImageInput>
    ): SavedArtworkRecord {
        val db = databaseHelper.writableDatabase
        db.beginTransaction()
        try {
            val now = System.currentTimeMillis()
            val artistId = upsertArtist(db, artwork, now)
            val artworkId = upsertArtwork(db, artwork, artistId, now)
            val imageIds = images.map { image ->
                upsertImage(db, artworkId, image, now)
            }

            db.setTransactionSuccessful()
            return SavedArtworkRecord(
                artistDatabaseId = artistId,
                artworkDatabaseId = artworkId,
                imageDatabaseIds = imageIds
            )
        } finally {
            db.endTransaction()
        }
    }

    fun findStoredImage(pixivArtworkId: String, pageIndex: Int): StoredImageRecord? {
        val db = databaseHelper.readableDatabase
        return db.rawQuery(
            """
            SELECT images.id,
                   images.page_index,
                   images.image_url,
                   images.file_path,
                   images.mime_type,
                   images.file_size_bytes,
                   images.downloaded_at
              FROM images
              JOIN artworks ON artworks.id = images.artwork_id
             WHERE artworks.pixiv_artwork_id = ?
               AND images.page_index = ?
             LIMIT 1
            """.trimIndent(),
            arrayOf(pixivArtworkId, pageIndex.toString())
        ).use { cursor ->
            if (!cursor.moveToFirst()) {
                null
            } else {
                StoredImageRecord(
                    databaseId = cursor.getLong(0),
                    pageIndex = cursor.getInt(1),
                    imageUrl = cursor.getString(2),
                    filePath = cursor.getString(3),
                    mimeType = cursor.getString(4),
                    fileSizeBytes = cursor.getLong(5),
                    downloadedAt = cursor.getLong(6)
                )
            }
        }
    }

    fun loadGallerySections(): List<ArtistGallerySection> {
        val db = databaseHelper.readableDatabase
        val artists = LinkedHashMap<Long, MutableArtistGallerySection>()

        db.rawQuery(
            """
            SELECT artists.id,
                   artists.pixiv_user_id,
                   artists.name,
                   artworks.id,
                   artworks.pixiv_artwork_id,
                   artworks.title,
                   artworks.source_url,
                   images.id,
                   images.page_index,
                   images.image_url,
                   images.file_path
              FROM artists
              JOIN artworks ON artworks.artist_id = artists.id
              JOIN images ON images.artwork_id = artworks.id
             ORDER BY artists.updated_at DESC,
                      artists.id DESC,
                      artworks.downloaded_at DESC,
                      artworks.id DESC,
                      images.page_index ASC
            """.trimIndent(),
            emptyArray()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val artistId = cursor.getLong(0)
                val section = artists.getOrPut(artistId) {
                    MutableArtistGallerySection(
                        artistId = artistId,
                        pixivUserId = cursor.getString(1),
                        name = cursor.getString(2)
                    )
                }

                val artworkId = cursor.getLong(3)
                val artwork = section.artworks.getOrPut(artworkId) {
                    MutableArtworkGalleryItem(
                        databaseId = artworkId,
                        pixivArtworkId = cursor.getString(4),
                        title = cursor.getString(5),
                        sourceUrl = cursor.getString(6)
                    )
                }
                artwork.images += GalleryImageItem(
                    databaseId = cursor.getLong(7),
                    pageIndex = cursor.getInt(8),
                    imageUrl = cursor.getString(9),
                    filePath = cursor.getString(10)
                )
            }
        }

        return artists.values.map { section ->
            val artworks = section.artworks.values.map { artwork ->
                ArtworkGalleryItem(
                    databaseId = artwork.databaseId,
                    pixivArtworkId = artwork.pixivArtworkId,
                    title = artwork.title,
                    sourceUrl = artwork.sourceUrl,
                    images = artwork.images.sortedBy { it.pageIndex }
                )
            }
            ArtistGallerySection(
                artist = ArtistSummary(
                    databaseId = section.artistId,
                    pixivUserId = section.pixivUserId,
                    name = section.name,
                    artworkCount = artworks.size,
                    imageCount = artworks.sumOf { it.images.size }
                ),
                artworks = artworks
            )
        }
    }

    fun close() {
        databaseHelper.close()
    }

    private fun upsertArtist(
        db: SQLiteDatabase,
        artwork: PixivArtworkInfo,
        now: Long
    ): Long {
        val artistKey = artistKey(artwork)
        val existingId = queryId(
            db,
            "SELECT id FROM artists WHERE artist_key = ? LIMIT 1",
            arrayOf(artistKey)
        )
        val values = ContentValues().apply {
            put("artist_key", artistKey)
            put("pixiv_user_id", artwork.pixivUserId.takeIf { it.isNotBlank() })
            put("name", artwork.userName)
            put("updated_at", now)
        }

        return if (existingId == null) {
            values.put("created_at", now)
            db.insertOrThrow("artists", null, values)
        } else {
            db.update("artists", values, "id = ?", arrayOf(existingId.toString()))
            existingId
        }
    }

    private fun upsertArtwork(
        db: SQLiteDatabase,
        artwork: PixivArtworkInfo,
        artistId: Long,
        now: Long
    ): Long {
        val existingId = queryId(
            db,
            "SELECT id FROM artworks WHERE pixiv_artwork_id = ? LIMIT 1",
            arrayOf(artwork.pixivArtworkId)
        )
        val values = ContentValues().apply {
            put("pixiv_artwork_id", artwork.pixivArtworkId)
            put("artist_id", artistId)
            put("title", artwork.title)
            put("source_url", artwork.sourceUrl)
            put("updated_at", now)
            put("downloaded_at", now)
        }

        return if (existingId == null) {
            values.put("created_at", now)
            db.insertOrThrow("artworks", null, values)
        } else {
            db.update("artworks", values, "id = ?", arrayOf(existingId.toString()))
            existingId
        }
    }

    private fun upsertImage(
        db: SQLiteDatabase,
        artworkId: Long,
        image: StoredImageInput,
        now: Long
    ): Long {
        val existingId = queryId(
            db,
            """
            SELECT id
              FROM images
             WHERE artwork_id = ?
               AND page_index = ?
             LIMIT 1
            """.trimIndent(),
            arrayOf(artworkId.toString(), image.pageIndex.toString())
        )
        val values = ContentValues().apply {
            put("artwork_id", artworkId)
            put("page_index", image.pageIndex)
            put("image_url", image.imageUrl)
            put("file_path", image.filePath)
            put("mime_type", image.mimeType)
            put("file_size_bytes", image.fileSizeBytes)
            put("updated_at", now)
            put("downloaded_at", image.downloadedAt)
        }

        return if (existingId == null) {
            values.put("created_at", now)
            db.insertOrThrow("images", null, values)
        } else {
            db.update("images", values, "id = ?", arrayOf(existingId.toString()))
            existingId
        }
    }

    private fun queryId(
        db: SQLiteDatabase,
        sql: String,
        selectionArgs: Array<String>
    ): Long? {
        return db.rawQuery(sql, selectionArgs).use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else null
        }
    }

    private fun artistKey(artwork: PixivArtworkInfo): String {
        return artwork.pixivUserId.ifBlank { "name:${artwork.userName}" }
    }

    private data class MutableArtistGallerySection(
        val artistId: Long,
        val pixivUserId: String?,
        val name: String,
        val artworks: LinkedHashMap<Long, MutableArtworkGalleryItem> = LinkedHashMap()
    )

    private data class MutableArtworkGalleryItem(
        val databaseId: Long,
        val pixivArtworkId: String,
        val title: String,
        val sourceUrl: String,
        val images: MutableList<GalleryImageItem> = mutableListOf()
    )
}
