package com.mochyy.mochymusic.db

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Migration51To52Test {
    @Test
    fun migrationCreatesArchiveTableAndPreservesExistingPlayEvents() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(null)
            .callback(
                object : SupportSQLiteOpenHelper.Callback(51) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            "CREATE TABLE `event` (" +
                                "`id` INTEGER PRIMARY KEY NOT NULL, " +
                                "`songId` TEXT NOT NULL, " +
                                "`timestamp` TEXT NOT NULL, " +
                                "`playTime` INTEGER NOT NULL)",
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                },
            )
            .build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(configuration)

        try {
            val db = helper.writableDatabase
            db.execSQL(
                "INSERT INTO `event` (`id`, `songId`, `timestamp`, `playTime`) " +
                    "VALUES (7, 'existing-song', '2026-12-22T10:00:00', 45000)",
            )

            MIGRATION_51_52.migrate(db)

            db.query("SELECT songId, timestamp, playTime FROM `event` WHERE id = 7").use { cursor ->
                assertTrue("The original play event should still exist", cursor.moveToFirst())
                assertEquals("existing-song", cursor.getString(0))
                assertEquals("2026-12-22T10:00:00", cursor.getString(1))
                assertEquals(45000L, cursor.getLong(2))
            }
            db.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'imported_listening_archive'").use { cursor ->
                assertTrue("The imported archive table should be created", cursor.moveToFirst())
            }
        } finally {
            helper.close()
        }
    }
}
