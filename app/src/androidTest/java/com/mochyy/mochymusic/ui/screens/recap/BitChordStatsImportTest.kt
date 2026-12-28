package com.mochyy.mochymusic.ui.screens.recap

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class BitChordStatsImportTest {

    private fun read(json: String) =
        BitChordStatsImport.read(ByteArrayInputStream(json.toByteArray(Charsets.UTF_8)))

    private fun backup(
        app: String = "bitchord",
        version: Int = 1,
        listening: String = validMonth,
    ) = """
        {
          "app": "$app",
          "version": $version,
          "versionName": "1.11.1",
          "listening": [$listening]
        }
    """.trimIndent()

    @Test
    fun readsBitChordBackupShapeAndKeepsOriginalSnapshot() {
        val json = backup()
        val archive = read(json)

        assertEquals(BitChordStatsImport.Source, archive.source)
        assertEquals(json, archive.archiveJson)
        assertEquals(LocalDate.of(2026, 11, 1), BitChordStatsImport.firstMonthDate(archive))
        assertEquals(64, archive.fingerprint.length)
    }

    @Test
    fun identicalBackupProducesSameFingerprint() {
        val json = backup()

        assertEquals(read(json).fingerprint, read(json).fingerprint)
    }

    @Test
    fun changedBackupProducesDifferentFingerprint() {
        assertNotEquals(read(backup()).fingerprint, read(backup(listening = validMonth.replace("\"plays\": 2", "\"plays\": 3"))).fingerprint)
    }

    @Test
    fun rejectsWrongSourceApp() {
        val error = runCatching { read(backup(app = "another-app")) }.exceptionOrNull()

        assertTrue(error?.message.orEmpty().contains("not a BitChord backup"))
    }

    @Test
    fun rejectsUnsupportedBackupVersion() {
        val error = runCatching { read(backup(version = 99)) }.exceptionOrNull()

        assertTrue(error?.message.orEmpty().contains("Unsupported BitChord backup version"))
    }

    @Test
    fun rejectsDuplicateMonthBuckets() {
        val error = runCatching { read(backup(listening = "$validMonth, $validMonth")) }.exceptionOrNull()

        assertTrue(error?.message.orEmpty().contains("Duplicate month bucket"))
    }

    @Test
    fun rejectsNegativeListeningDuration() {
        val invalidMonth = validMonth.replace("\"ms\": 120000", "\"ms\": -1")
        val error = runCatching { read(backup(listening = invalidMonth)) }.exceptionOrNull()

        assertTrue(error?.message.orEmpty().contains("non-negative whole number"))
    }

    companion object {
        private const val validMonth = """
          {
            "version": 1,
            "month": "2026-11",
            "tracks": [
              {
                "id": "track-1",
                "title": "Example track",
                "artist": "Example artist",
                "album": "Example album",
                "ms": 120000,
                "plays": 2,
                "days": {
                  "18": { "ms": 60000, "plays": 1 },
                  "19": { "ms": 60000, "plays": 1 }
                }
              }
            ],
            "artists": [
              { "name": "Example artist", "key": "example artist", "ms": 120000, "plays": 2 }
            ],
            "albums": [
              { "name": "Example album", "key": "example album", "ms": 120000, "plays": 2 }
            ],
            "days": { "18": 60000, "19": 60000 }
          }
        """
    }
}
