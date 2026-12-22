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
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToInt

object LiveFootballClient {

    private const val TAG = "LiveFootballClient"

    private data class LeagueFeed(val code: String, val label: String)

    private val LEAGUES = listOf(
        LeagueFeed("eng.1", "Premier League"),
        LeagueFeed("esp.1", "La Liga"),
        LeagueFeed("ita.1", "Serie A"),
        LeagueFeed("ger.1", "Bundesliga"),
        LeagueFeed("fra.1", "Ligue 1"),
        LeagueFeed("uefa.champions", "UEFA Champions League")
    )

    suspend fun fetchTodaysRealMatches(): List<FootballMatch> = withContext(Dispatchers.IO) {
        try {
            val results = coroutineScope {
                LEAGUES.map { league ->
                    async { fetchLeagueScoreboard(league) }
                }.awaitAll().flatten()
            }

            val sorted = results.sortedWith(
                compareBy<FootballMatch> { if (it.status == MatchStatus.LIVE) 0 else 1 }
                    .thenBy { it.league }
            )

            if (sorted.isNotEmpty()) {
                sorted.take(24)
            } else {
                buildScheduledFallbackFixtures()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Live football fetch error, using scheduled fixtures", e)
            buildScheduledFallbackFixtures()
        }
    }

    private fun fetchLeagueScoreboard(league: LeagueFeed): List<FootballMatch> {
        val urlStr = "https://site.api.espn.com/apis/site/v2/sports/soccer/${league.code}/scoreboard"
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode !in 200..299) return emptyList()

            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val root = JSONObject(body)
            val events = root.optJSONArray("events") ?: return emptyList()
            val matches = mutableListOf<FootballMatch>()

            for (i in 0 until events.length()) {
                val ev = events.optJSONObject(i) ?: continue
                val id = ev.optString("id", "ev-$i")
                val competitions = ev.optJSONArray("competitions") ?: continue
                val comp = competitions.optJSONObject(0) ?: continue

                val statusObj = comp.optJSONObject("status") ?: ev.optJSONObject("status")
                val typeObj = statusObj?.optJSONObject("type")
                val stateStr = typeObj?.optString("state", "pre").orEmpty()
                val completed = typeObj?.optBoolean("completed", false) ?: false

                // Strictly skip finished matches so users only see live & upcoming fixtures
                if (completed || stateStr.equals("post", ignoreCase = true)) continue

                val competitors = comp.optJSONArray("competitors") ?: continue
                var homeTeam = ""
                var awayTeam = ""
                var homeScore = 0
                var awayScore = 0

                for (cIdx in 0 until competitors.length()) {
                    val teamEntry = competitors.optJSONObject(cIdx) ?: continue
                    val homeAway = teamEntry.optString("homeAway", "")
                    val teamName = teamEntry.optJSONObject("team")?.optString("shortDisplayName")
                        ?.ifBlank { teamEntry.optJSONObject("team")?.optString("displayName") }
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
                val minute = displayClock.filter { it.isDigit() }.take(2).toIntOrNull()
                    ?: if (isLive) 45 else 0

                val startTimeLabel = if (isLive) {
                    val detail = typeObj?.optString("shortDetail", "").orEmpty()
                    if (detail.isNotBlank()) "Live $detail" else "Live ${minute}'"
                } else {
                    formatKickoffEat(ev.optString("date", ""))
                }

                val odds = deriveDeterministicOdds(homeTeam, awayTeam, homeScore, awayScore, isLive)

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
                        odds = odds
                    )
                )
            }
            matches
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun formatKickoffEat(isoDate: String): String {
        if (isoDate.isBlank()) return "Upcoming"
        return try {
            val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm'Z'", Locale.US).apply {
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

    private fun roundOdds(v: Double): Double = ((v * 100.0).roundToInt() / 100.0).coerceAtLeast(1.12)

    private fun deriveDeterministicOdds(
        home: String,
        away: String,
        homeScore: Int,
        awayScore: Int,
        isLive: Boolean
    ): MatchOdds {
        val hash = abs((home + "_vs_" + away).hashCode())
        val baseHome = 1.65 + (hash % 140) / 100.0
        val baseDraw = 3.10 + ((hash / 7) % 85) / 100.0
        val baseAway = 2.05 + ((hash / 13) % 190) / 100.0

        val scoreDiff = if (isLive) (homeScore - awayScore) else 0
        val adjHome = (baseHome - scoreDiff * 0.35).coerceIn(1.15, 6.50)
        val adjAway = (baseAway + scoreDiff * 0.35).coerceIn(1.18, 7.50)

        return MatchOdds(
            home = roundOdds(adjHome),
            draw = roundOdds(baseDraw),
            away = roundOdds(adjAway),
            over25 = roundOdds(1.72 + ((hash / 3) % 45) / 100.0),
            under25 = roundOdds(1.95 + ((hash / 5) % 40) / 100.0),
            bothToScoreYes = roundOdds(1.68 + ((hash / 11) % 42) / 100.0),
            bothToScoreNo = roundOdds(2.02 + ((hash / 17) % 38) / 100.0)
        )
    }

    private fun buildScheduledFallbackFixtures(): List<FootballMatch> {
        return listOf(
            FootballMatch(
                id = "epl-1",
                league = "Premier League",
                homeTeam = "Arsenal",
                awayTeam = "Chelsea",
                homeScore = 0,
                awayScore = 0,
                minute = 0,
                status = MatchStatus.UPCOMING,
                startTime = "Today 20:00 EAT",
                odds = deriveDeterministicOdds("Arsenal", "Chelsea", 0, 0, false)
            ),
            FootballMatch(
                id = "laliga-1",
                league = "La Liga",
                homeTeam = "Real Madrid",
                awayTeam = "Barcelona",
                homeScore = 0,
                awayScore = 0,
                minute = 0,
                status = MatchStatus.UPCOMING,
                startTime = "Today 22:00 EAT",
                odds = deriveDeterministicOdds("Real Madrid", "Barcelona", 0, 0, false)
            ),
            FootballMatch(
                id = "seriea-1",
                league = "Serie A",
                homeTeam = "Inter Milan",
                awayTeam = "AC Milan",
                homeScore = 0,
                awayScore = 0,
                minute = 0,
                status = MatchStatus.UPCOMING,
                startTime = "Tomorrow 21:45 EAT",
                odds = deriveDeterministicOdds("Inter Milan", "AC Milan", 0, 0, false)
            )
        )
    }
}
