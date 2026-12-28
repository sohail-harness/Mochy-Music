package com.mochyy.mochymusic.ui.screens.recap

import com.mochyy.mochymusic.db.entities.ImportedListeningArchive
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.security.MessageDigest
import java.time.YearMonth
import java.time.LocalDate

internal data class ImportedTrackStat(
    val id: String,
    val title: String,
    val artist: String,
    val album: String?,
    val totalMs: Long,
    val plays: Long,
)

internal data class ImportedRankStat(
    val key: String,
    val name: String,
    val totalMs: Long,
    val plays: Long,
)

internal data class ImportedDayStat(
    val date: LocalDate,
    val totalMs: Long,
)

internal data class ImportedRangeStats(
    val totalMs: Long,
    val plays: Long,
    val trackCount: Int,
    val monthCount: Int,
    val topTracks: List<ImportedTrackStat>,
    val topArtists: List<ImportedRankStat>,
    val topAlbums: List<ImportedRankStat>,
    val topDays: List<ImportedDayStat>,
    val dailyCoverage: String,
)

private data class ImportedMonth(
    val month: String,
    val tracks: List<ImportedTrackStat>,
    val artists: List<ImportedRankStat>,
    val albums: List<ImportedRankStat>,
    val days: List<ImportedDayStat>,
    val dailyCoverage: String,
)

internal object BitChordStatsImport {
    const val Source = "bitchord"
    private const val MaxImportBytes = 10 * 1024 * 1024
    private val monthPattern = Regex("""\d{4}-(0[1-9]|1[0-2])""")

    fun read(input: InputStream): ImportedListeningArchive {
        val raw = input.bufferedReader(Charsets.UTF_8).use { it.readText() }
        require(raw.toByteArray(Charsets.UTF_8).size <= MaxImportBytes) { "BitChord JSON is larger than 10 MB" }
        val months = parseMonths(raw)
        require(months.isNotEmpty()) { "The selected file contains no BitChord listening months" }
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        val fingerprint = digest.joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
        return ImportedListeningArchive(
            source = Source,
            fingerprint = fingerprint,
            importedAt = System.currentTimeMillis(),
            archiveJson = raw,
        )
    }

    fun firstMonthDate(archive: ImportedListeningArchive) =
        parseMonths(archive.archiveJson).minOfOrNull { YearMonth.parse(it.month).atDay(1) }

    fun statsFor(archive: ImportedListeningArchive, range: StatsRange): ImportedRangeStats? {
        val selected = parseMonths(archive.archiveJson).filter { month ->
            if (range.kind == StatsRange.Kind.Month) {
                month.month == "%04d-%02d".format(range.year, range.month)
            } else {
                month.month.startsWith("%04d-".format(range.year))
            }
        }
        if (selected.isEmpty()) return null

        data class Acc(var ms: Long = 0, var plays: Long = 0)
        val tracks = LinkedHashMap<String, Pair<ImportedTrackStat, Acc>>()
        val artists = LinkedHashMap<String, Pair<String, Acc>>()
        val albums = LinkedHashMap<String, Pair<String, Acc>>()
        val days = LinkedHashMap<LocalDate, Long>()
        var totalMs = 0L
        var totalPlays = 0L
        for (month in selected) {
            for (track in month.tracks) {
                totalMs += track.totalMs
                totalPlays += track.plays
                val key = track.id.ifBlank { "${track.title.lowercase()}|${track.artist.lowercase()}" }
                val trackAcc = tracks.getOrPut(key) { track.copy(totalMs = 0, plays = 0) to Acc() }
                trackAcc.second.ms += track.totalMs
                trackAcc.second.plays += track.plays
            }
            for (artist in month.artists) {
                val artistAcc = artists.getOrPut(artist.key) { artist.name to Acc() }
                artistAcc.second.ms += artist.totalMs
                artistAcc.second.plays += artist.plays
            }
            for (album in month.albums) {
                val albumAcc = albums.getOrPut(album.key) { album.name to Acc() }
                albumAcc.second.ms += album.totalMs
                albumAcc.second.plays += album.plays
            }
            for (day in month.days) {
                days[day.date] = (days[day.date] ?: 0L) + day.totalMs
            }
        }
        val topTracks = tracks.values.map { (track, acc) -> track.copy(totalMs = acc.ms, plays = acc.plays) }
            .sortedByDescending { it.totalMs }
        fun ranks(values: Map<String, Pair<String, Acc>>) =
            values.map { (key, pair) -> ImportedRankStat(key, pair.first, pair.second.ms, pair.second.plays) }
                .sortedByDescending { it.totalMs }
        val coverage = when {
            selected.all { it.dailyCoverage == "complete" } -> "complete"
            selected.any { it.dailyCoverage == "inconsistent" } -> "inconsistent"
            selected.any { it.dailyCoverage != "complete" } -> "partial"
            else -> "unknown"
        }
        return ImportedRangeStats(
            totalMs = totalMs,
            plays = totalPlays,
            trackCount = tracks.size,
            monthCount = selected.size,
            topTracks = topTracks,
            topArtists = ranks(artists),
            topAlbums = ranks(albums),
            topDays = days.map { (date, ms) -> ImportedDayStat(date, ms) }.sortedByDescending { it.totalMs }.take(5),
            dailyCoverage = coverage,
        )
    }

    private fun parseMonths(raw: String): List<ImportedMonth> {
        val root = JSONObject(raw)
        val sourceMonths: JSONArray = when (root.optString("format")) {
            "bitmochysync-stats" -> {
                require(root.optInt("version", -1) == 1) { "Unsupported BitMochySync archive version" }
                require(root.optJSONObject("source")?.optString("app") == "bitchord") {
                    "This BitMochySync archive does not contain BitChord statistics"
                }
                root.optJSONArray("months") ?: error("Archive is missing its months list")
            }
            else -> {
                require(root.optString("app") == "bitchord") { "This is not a BitChord backup or BitMochySync stats archive" }
                require(root.optInt("version", -1) == 1) { "Unsupported BitChord backup version" }
                root.optJSONArray("listening") ?: error("BitChord backup is missing listening data")
            }
        }
        val seen = HashSet<String>()
        return (0 until sourceMonths.length()).map { index ->
            val bucket = sourceMonths.optJSONObject(index) ?: error("Month entry $index is not an object")
            val month = bucket.optString("month")
            require(monthPattern.matches(month)) { "Invalid month value: $month" }
            require(seen.add(month)) { "Duplicate month bucket: $month" }
            val sourceTracks = bucket.optJSONArray("tracks") ?: JSONArray()
            val tracks = (0 until sourceTracks.length()).map { trackIndex ->
                val item = sourceTracks.optJSONObject(trackIndex) ?: error("$month track $trackIndex is not an object")
                val id = item.optString("id")
                require(id.isNotBlank()) { "$month contains a track without an ID" }
                ImportedTrackStat(
                    id = id,
                    title = item.optString("title").ifBlank { "Unknown track" },
                    artist = item.optString("artist").ifBlank { "Unknown artist" },
                    album = item.optString("album").takeIf { it.isNotBlank() && it != "null" },
                    totalMs = nonNegativeLong(item, "ms"),
                    plays = nonNegativeLong(item, "plays"),
                )
            }
            val monthlyPlays = tracks.sumOf { it.plays }
            val dailyTrackPlays = (0 until sourceTracks.length()).sumOf { trackIndex ->
                val trackObject = sourceTracks.optJSONObject(trackIndex) ?: JSONObject()
                val days = trackObject.optJSONObject("days") ?: JSONObject()
                days.keys().asSequence().sumOf { dayKey ->
                    val day = days.optJSONObject(dayKey) ?: JSONObject()
                    nonNegativeLong(day, "plays")
                }
            }
            val coverage = bucket.optString("trackDayCoverage").takeIf { it in setOf("complete", "partial", "not-included", "inconsistent") }
                ?: when {
                    dailyTrackPlays == monthlyPlays -> "complete"
                    dailyTrackPlays == 0L && monthlyPlays > 0 -> "not-included"
                    dailyTrackPlays < monthlyPlays -> "partial"
                    else -> "inconsistent"
                }
            fun readRanks(field: String): List<ImportedRankStat> {
                val rows = bucket.optJSONArray(field) ?: JSONArray()
                return (0 until rows.length()).mapNotNull { rowIndex ->
                    val row = rows.optJSONObject(rowIndex) ?: return@mapNotNull null
                    val name = row.optString("name").takeIf { it.isNotBlank() && it != "null" } ?: return@mapNotNull null
                    val key = row.optString("key").takeIf { it.isNotBlank() && it != "null" } ?: name.trim().lowercase()
                    ImportedRankStat(key, name, nonNegativeLong(row, "ms"), nonNegativeLong(row, "plays"))
                }
            }
            val monthStart = YearMonth.parse(month)
            val dailyTotals = bucket.optJSONObject("days") ?: JSONObject()
            val dailyRows = dailyTotals.keys().asSequence().mapNotNull { dayKey ->
                val dayNumber = dayKey.toIntOrNull() ?: return@mapNotNull null
                if (dayNumber !in 1..monthStart.lengthOfMonth()) return@mapNotNull null
                val rawMs = dailyTotals.opt(dayKey)
                ImportedDayStat(monthStart.atDay(dayNumber), nonNegativeLongValue(rawMs, "days.$dayKey"))
            }.toList()
            ImportedMonth(month, tracks, readRanks("artists"), readRanks("albums"), dailyRows, coverage)
        }.sortedBy { it.month }
    }

    private fun nonNegativeLong(value: JSONObject, key: String): Long =
        nonNegativeLongValue(value.opt(key), key)

    private fun nonNegativeLongValue(raw: Any?, key: String): Long {
        if (raw == null || raw == JSONObject.NULL) return 0L
        require(raw is Number) { "$key must be a number" }
        val number = raw.toDouble()
        require(number.isFinite() && number >= 0.0 && number <= Long.MAX_VALUE.toDouble() && number % 1.0 == 0.0) {
            "$key must be a non-negative whole number"
        }
        return number.toLong()
    }
}
