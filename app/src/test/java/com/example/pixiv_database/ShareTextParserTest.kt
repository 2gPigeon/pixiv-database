package com.example.pixiv_database

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShareTextParserTest {
    @Test
    fun extractsPixivUrlFromSharedText() {
        val sharedText = "投稿タイトル|ユーザ名 #pixiv https://www.pixiv.net/artworks/12345678"

        assertEquals(
            "https://www.pixiv.net/artworks/12345678",
            ShareTextParser.extractFirstUrl(sharedText)
        )
    }

    @Test
    fun trimsJapanesePunctuationAfterUrl() {
        val sharedText = "投稿タイトル|ユーザ名 #pixiv https://www.pixiv.net/artworks/12345678。"

        assertEquals(
            "https://www.pixiv.net/artworks/12345678",
            ShareTextParser.extractFirstUrl(sharedText)
        )
    }

    @Test
    fun extractsArtworkIdFromArtworkUrl() {
        assertEquals(
            "12345678",
            ShareTextParser.extractArtworkId("https://www.pixiv.net/artworks/12345678")
        )
    }

    @Test
    fun extractsArtworkIdFromIllustIdQuery() {
        assertEquals(
            "12345678",
            ShareTextParser.extractArtworkId("https://www.pixiv.net/member_illust.php?illust_id=12345678")
        )
    }

    @Test
    fun returnsNullWhenSharedTextHasNoUrl() {
        assertNull(ShareTextParser.extractFirstUrl("投稿タイトル|ユーザ名 #pixiv"))
    }
}
