package com.example.pixiv_database.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class PixivDatabaseHelper(context: Context) : SQLiteOpenHelper(
    context,
    DATABASE_NAME,
    null,
    DATABASE_VERSION
) {
    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE artists (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                artist_key TEXT NOT NULL UNIQUE,
                pixiv_user_id TEXT,
                name TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE artworks (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                pixiv_artwork_id TEXT NOT NULL UNIQUE,
                artist_id INTEGER NOT NULL,
                title TEXT NOT NULL,
                source_url TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                downloaded_at INTEGER NOT NULL,
                FOREIGN KEY(artist_id) REFERENCES artists(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE images (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                artwork_id INTEGER NOT NULL,
                page_index INTEGER NOT NULL,
                image_url TEXT NOT NULL,
                file_path TEXT NOT NULL,
                mime_type TEXT,
                file_size_bytes INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                downloaded_at INTEGER NOT NULL,
                UNIQUE(artwork_id, page_index),
                FOREIGN KEY(artwork_id) REFERENCES artworks(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX index_artworks_artist_id ON artworks(artist_id)")
        db.execSQL("CREATE INDEX index_images_artwork_id ON images(artwork_id)")
        db.execSQL("CREATE INDEX index_images_image_url ON images(image_url)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("Database migration from $oldVersion to $newVersion is not implemented.")
    }

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("Database downgrade from $oldVersion to $newVersion is not supported.")
    }

    companion object {
        const val DATABASE_NAME = "pixiv_database.db"
        private const val DATABASE_VERSION = 1
    }
}
