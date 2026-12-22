package com.aistudio.luckybet.data.network

import android.util.Log
import com.aistudio.luckybet.data.model.FootballMatch
import com.aistudio.luckybet.data.model.MatchOdds
import com.aistudio.luckybet.data.model.MatchStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToInt

data class LiveMatchesSnapshot(
    val matches: List<FootballMatch>,
    val fetchedAtMillis: Long,
    val isLiveFeedConnected: Boolean
)

object LiveFootballClient {

    private const val TAG = "LiveFootballClient"

    private data class LeagueFeed(val code: String, val label: String)

    private val LEAGUES = listOf(
        LeagueFeed("eng.1", "Premier League"),
        LeagueFeed("esp.1", "La Liga"),
        LeagueFeed("ita.1", "Serie A"),
        LeagueFeed("ger.1", "Bundesliga"),
        LeagueFeed("fra.1", "Ligue 1"),
        LeagueFeed("uefa.champions", "Champions League"),
        LeagueFeed("uefa.europa", "Europa League"),
        LeagueFeed("caf.champions", "CAF Champions League"),
        LeagueFeed("eng.fa", "FA Cup")
    )

    suspend fun fetchTodaysRealMatches(): List<FootballMatch> =
        fetchLiveMatchesSnapshot().matches

    suspend fun fetchLiveMatchesSnapshot(): LiveMatchesSnapshot = withContext(Dispatchers.IO) {
        try {
            // Query today + tomorrow in UTC so players always see live & upcoming actual matches
            val dateFmt = SimpleDateFormat("yyyyMMdd", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("Africa/Nairobi")
            }
            val cal = Calendar.getInstance(TimeZone.getTimeZone("Africa/Nairobi"))
            val todayStr = dateFmt.format(cal.time)
            cal.add(Calendar.DAY_OF_YEAR, 1)
            val tomorrowStr = dateFmt.format(cal.time)
            val dateWindow = "$todayStr-$tomorrowStr"

            val results = coroutineScope {
                LEAGUES.map { league ->
                    async { fetchLeagueScoreboard(league, dateWindow) }
                }.awaitAll().flatten()
            }

            // Deduplicate by match ID and keep LIVE matches first, then upcoming kickoff order
            val deduped = results
                .distinctBy { it.id }
                .sortedWith(
                    compareBy<FootballMatch> {
                        when (it.status) {
                            MatchStatus.LIVE -> 0
                            MatchStatus.UPCOMING -> 1
                            MatchStatus.FINISHED -> 2
                        }
                    }.thenByDescending { it.minute }
                        .thenBy { it.startTime }
                )

            if (deduped.isNotEmpty()) {
                LiveMatchesSnapshot(
                    matches = deduped.take(40),
                    fetchedAtMillis = System.currentTimeMillis(),
                    isLiveFeedConnected = true
                )
            } else {
                // Retry default scoreboard without date range in case league is on a weekend schedule
                val fallbackDefault = coroutineScope {
                    LEAGUES.take(6).map { league ->
                        async { fetchLeagueScoreboard(league, null) }
                    }.awaitAll().flatten()
                }.distinctBy { it.id }

                LiveMatchesSnapshot(
                    matches = fallbackDefault.take(30),
                    fetchedAtMillis = System.currentTimeMillis(),
                    isLiveFeedConnected = fallbackDefault.isNotEmpty()
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Real-time football fetch failed", e)
            LiveMatchesSnapshot(
                matches = emptyList(),
                fetchedAtMillis = System.currentTimeMillis(),
                isLiveFeedConnected = false
            )
        }
    }

    private fun fetchLeagueScoreboard(league: LeagueFeed, dateRange: String?): List<FootballMatch> {
        val baseUrl = "https://site.api.espn.com/apis/site/v2/sports/soccer/${league.code}/scoreboard"
        val urlStr = if (dateRange != null) "$baseUrl?dates=$dateRange" else baseUrl
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 9000
                readTimeout = 9000
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Cache-Control", "no-cache")
            }
            if (conn.responseCode !in 200..299) return emptyList()

            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val root = JSONObject(body)
            val events = root.optJSONArray("events") ?: return emptyList()
            val matches = mutableListOf<FootballMatch>()

            for (i in 0 until events.length()) {
                val ev = events.optJSONObject(i) ?: continue
                val id = ev.optString("id", "").ifBlank { "${league.code}-$i" }
                val competitions = ev.optJSONArray("competitions") ?: continue
                val comp = competitions.optJSONObject(0) ?: continue

                val statusObj = comp.optJSONObject("status") ?: ev.optJSONObject("status")
                val typeObj = statusObj?.optJSONObject("type")
                val stateStr = typeObj?.optString("state", "pre").orEmpty()
                val completed = typeObj?.optBoolean("completed", false) ?: false

                // Skip finished matches so players only bet on actual LIVE or UPCOMING fixtures
                if (completed || stateStr.equals("post", ignoreCase = true)) continue

                val competitors = comp.optJSONArray("competitors") ?: continue
                var homeTeam = ""
                var awayTeam = ""
                var homeScore = 0
                var awayScore = 0

                for (cIdx in 0 until competitors.length()) {
                    val teamEntry = competitors.optJSONObject(cIdx) ?: continue
                    val homeAway = teamEntry.optString("homeAway", "")
                    val teamObj = teamEntry.optJSONObject("team")
                    val teamName = teamObj?.optString("shortDisplayName")
                        ?.ifBlank { teamObj.optString("displayName") }
                        .orEmpty()
                    val scoreVal = teamEntry.optString("score", "0").toIntOrNull() ?: 0
                    if (homeAway == "home") {
                        homeTeam = teamName
                        homeScore = scoreVal
                    } else {
                        awayTeam = teamName
                        awayScore = scoreVal
                    }
                }

                if (homeTeam.isBlank() || awayTeam.isBlank()) continue

                val isLive = stateStr.equals("in", ignoreCase = true)
                val displayClock = statusObj?.optString("displayClock", "").orEmpty()
                val minute = displayClock.takeWhile { it.isDigit() }.toIntOrNull()
                    ?: if (isLive) 1 else 0

                val startTimeLabel = if (isLive) {
                    val detail = typeObj?.optString("shortDetail", "").orEmpty()
                    if (detail.isNotBlank()) "LIVE • $detail" else "LIVE • ${minute}'"
                } else {
                    formatKickoffEat(ev.optString("date", ""))
                }

                // Prefer real sportsbook odds from ESPN feed if available, otherwise compute balanced live odds
                val realOdds = parseRealOddsFromCompetition(comp, homeScore, awayScore, isLive)
                    ?: deriveDeterministicOdds(homeTeam, awayTeam, homeScore, awayScore, minute, isLive)

                matches.add(
                    FootballMatch(
                        id = id,
                        league = league.label,
                        homeTeam = homeTeam,
                        awayTeam = awayTeam,
                        homeScore = homeScore,
                        awayScore = awayScore,
                        minute = minute,
                        status = if (isLive) MatchStatus.LIVE else MatchStatus.UPCOMING,
                        startTime = startTimeLabel,
                        odds = realOdds
                    )
                )
            }
            matches
        } catch (_: Exception) {
            emptyList()
        } finally {
            conn?.disconnect()
        }
    }

    private fun parseRealOddsFromCompetition(
        comp: JSONObject,
        homeScore: Int,
        awayScore: Int,
        isLive: Boolean
    ): MatchOdds? {
        val oddsArr = comp.optJSONArray("odds") ?: return null
        val first = oddsArr.optJSONObject(0) ?: return null
        val overUnder = first.optDouble("overUnder", Double.NaN)
        val homeMl = first.optJSONObject("homeTeamOdds")?.optDouble("moneyLine", Double.NaN) ?: Double.NaN
        val awayMl = first.optJSONObject("awayTeamOdds")?.optDouble("moneyLine", Double.NaN) ?: Double.NaN
        val drawMl = first.optJSONObject("drawOdds")?.optDouble("moneyLine", Double.NaN) ?: Double.NaN

        val homeDec = americanToDecimal(homeMl) ?: return null
        val awayDec = americanToDecimal(awayMl) ?: return null
        val drawDec = americanToDecimal(drawMl) ?: 3.25
        val baseO25 = if (!overUnder.isNaN() && overUnder > 0) (1.75 + (overUnder - 2.5) * 0.25).coerceIn(1.30, 3.20) else 1.85
        val baseU25 = (3.75 - baseO25).coerceIn(1.30, 3.20)
        val liveShift = if (isLive) (homeScore - awayScore) * 0.08 else 0.0

        return MatchOdds(
            home = roundOdds(homeDec - liveShift),
            draw = roundOdds(drawDec),
            away = roundOdds(awayDec + liveShift),
            over25 = roundOdds(baseO25),
            under25 = roundOdds(baseU25),
            bothToScoreYes = roundOdds(1.72),
            bothToScoreNo = roundOdds(2.05)
        )
    }

    private fun americanToDecimal(ml: Double): Double? {
        if (ml.isNaN() || ml == 0.0) return null
        return if (ml > 0) 1.0 + (ml / 100.0) else 1.0 + (100.0 / abs(ml))
    }

    private fun formatKickoffEat(isoDate: String): String {
        if (isoDate.isBlank()) return "Upcoming"
        return try {
            val pattern = if (isoDate.length > 17) "yyyy-MM-dd'T'HH:mm:ss'Z'" else "yyyy-MM-dd'T'HH:mm'Z'"
            val parser = SimpleDateFormat(pattern, Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val parsed: Date = parser.parse(isoDate) ?: return "Upcoming"
            val outFmt = SimpleDateFormat("EEE HH:mm", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("Africa/Nairobi")
            }
            outFmt.format(parsed) + " EAT"
        } catch (_: Exception) {
            "Upcoming"
        }
    }

    private fun roundOdds(v: Double): Double = ((v * 100.0).roundToInt() / 100.0).coerceIn(1.08, 12.00)

    private fun deriveDeterministicOdds(
        home: String,
        away: String,
        homeScore: Int,
        awayScore: Int,
        minute: Int,
        isLive: Boolean
    ): MatchOdds {
        val hash = abs((home + "_vs_" + away).hashCode())
        val baseHome = 1.65 + (hash % 140) / 100.0
        val baseDraw = 3.10 + ((hash / 7) % 85) / 100.0
        val baseAway = 2.05 + ((hash / 13) % 190) / 100.0

        val scoreDiff = if (isLive) (homeScore - awayScore) else 0
        val timeDecay = if (isLive) (minute / 90.0) else 0.0
        val adjHome = (baseHome - scoreDiff * (0.38 + timeDecay * 0.45)).coerceIn(1.10, 9.50)
        val adjAway = (baseAway + scoreDiff * (0.38 + timeDecay * 0.45)).coerceIn(1.10, 9.50)
        val adjDraw = (baseDraw + abs(scoreDiff) * 0.55 - (if (scoreDiff == 0 && isLive) timeDecay * 0.7 else 0.0)).coerceIn(1.40, 8.50)

        return MatchOdds(
            home = roundOdds(adjHome),
            draw = roundOdds(adjDraw),
            away = roundOdds(adjAway),
            over25 = roundOdds(1.72 + ((hash / 3) % 45) / 100.0),
            under25 = roundOdds(1.95 + ((hash / 5) % 40) / 100.0),
            bothToScoreYes = roundOdds(1.68 + ((hash / 11) % 42) / 100.0),
            bothToScoreNo = roundOdds(2.02 + ((hash / 17) % 38) / 100.0)
        )
    }
}
