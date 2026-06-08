package com.example.pixiv_database.data

data class PixivArtworkInfo(
    val pixivArtworkId: String,
    val title: String,
    val userName: String,
    val pixivUserId: String,
    val sourceUrl: String
)

data class PixivArtworkPage(
    val pageIndex: Int,
    val imageUrl: String
)

data class StoredImageInput(
    val pageIndex: Int,
    val imageUrl: String,
    val filePath: String,
    val mimeType: String?,
    val fileSizeBytes: Long,
    val downloadedAt: Long
)

data class StoredImageRecord(
    val databaseId: Long,
    val pageIndex: Int,
    val imageUrl: String,
    val filePath: String,
    val mimeType: String?,
    val fileSizeBytes: Long,
    val downloadedAt: Long
)

data class SavedArtworkRecord(
    val artistDatabaseId: Long,
    val artworkDatabaseId: Long,
    val imageDatabaseIds: List<Long>
)

data class ArtistGallerySection(
    val artist: ArtistSummary,
    val artworks: List<ArtworkGalleryItem>
)

data class ArtistSummary(
    val databaseId: Long,
    val pixivUserId: String?,
    val name: String,
    val artworkCount: Int,
    val imageCount: Int
)

data class ArtworkGalleryItem(
    val databaseId: Long,
    val pixivArtworkId: String,
    val title: String,
    val sourceUrl: String,
    val images: List<GalleryImageItem>
)

data class GalleryImageItem(
    val databaseId: Long,
    val pageIndex: Int,
    val imageUrl: String,
    val filePath: String
)
