package app.lawnchair.smartspace.glance

import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject

/**
 * Fold Launcher: the football teams At a Glance follows (clubs and national teams), stored as a
 * JSON list in one string preference, plus ESPN team search and league browsing for the picker.
 *
 * List order is priority: when two teams' cards compete, the earlier team's card ranks higher.
 * An empty preference (never set) means the old single-team settings, Tottenham by default;
 * "[]" means the user removed every team.
 */
object GlanceFootballTeams {
    private const val SITE = "https://site.api.espn.com/apis/site/v2/sports/soccer"
    private const val SEARCH_V2 = "https://site.web.api.espn.com/apis/search/v2"
    private const val SEARCH_V3 = "https://site.api.espn.com/apis/common/v3/search"
    const val MAX_TEAMS = 8

    data class Team(
        val espnId: String,
        val name: String,
        /** What the card shows ("Spurs"); blank = ESPN's own short name. */
        val shortName: String = "",
        val logoUrl: String? = null,
        val national: Boolean = false,
        /** ESPN league slug for the schedule; "all" covers every competition, internationals included. */
        val league: String = GlanceFootball.DEFAULT_LEAGUE,
        /** Search subtitle: "Premier League", "Men's soccer team"… (not stored). */
        val subtitle: String? = null,
    ) {
        val label: String get() = shortName.ifBlank { name }
    }

    val TOTTENHAM = Team(
        espnId = GlanceFootball.DEFAULT_TEAM_ID,
        name = "Tottenham Hotspur",
        shortName = "Spurs",
        logoUrl = "https://a.espncdn.com/i/teamlogos/soccer/500/367.png",
    )

    /** Leagues offered for browsing when search is empty or unavailable: slug to label. */
    val BROWSE_LEAGUES: List<Pair<String, String>> = listOf(
        "eng.1" to "Premier League",
        "eng.2" to "Championship",
        "esp.1" to "La Liga",
        "ita.1" to "Serie A",
        "ger.1" to "Bundesliga",
        "fra.1" to "Ligue 1",
        "sco.1" to "Scottish Premiership",
        "usa.1" to "MLS",
        "uefa.nations" to "National teams (UEFA)",
        "fifa.world" to "National teams (World Cup)",
    )

    // ---- Stored list ----

    /** The tracked teams from the stored JSON, or the old single-team settings when it was never set. */
    fun decode(json: String?, legacyTeamId: String?, legacyLeague: String?): List<Team> {
        val text = json?.trim().orEmpty()
        if (text.isEmpty()) return listOf(migrate(legacyTeamId, legacyLeague))
        return runCatching {
            val array = JSONArray(text)
            (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::teamFrom) }
                .distinctBy { it.espnId }
        }.getOrElse { listOf(migrate(legacyTeamId, legacyLeague)) }
    }

    fun encode(teams: List<Team>): String = JSONArray().apply {
        teams.distinctBy { it.espnId }.forEach { t ->
            put(
                JSONObject()
                    .put("espnId", t.espnId)
                    .put("name", t.name)
                    .put("shortName", t.shortName)
                    .put("logoUrl", t.logoUrl ?: JSONObject.NULL)
                    .put("type", if (t.national) "national" else "club")
                    .put("league", t.league),
            )
        }
    }.toString()

    /** The single team id / league from before the list existed. */
    fun migrate(legacyTeamId: String?, legacyLeague: String?): Team {
        val id = legacyTeamId?.filter { it.isDigit() }.orEmpty()
        val league = cleanSlug(legacyLeague)
        if (id.isEmpty() || id == TOTTENHAM.espnId) return TOTTENHAM.copy(league = league)
        // Name unknown until the first fetch; the cards use ESPN's names meanwhile.
        return Team(espnId = id, name = "ESPN team $id", league = league)
    }

    private fun teamFrom(o: JSONObject): Team? {
        val id = o.optString("espnId").filter { it.isDigit() }.ifEmpty { return null }
        return Team(
            espnId = id,
            name = o.optString("name").ifBlank { "ESPN team $id" },
            shortName = o.optString("shortName"),
            logoUrl = o.optString("logoUrl").takeIf { it.startsWith("https://") },
            national = o.optString("type") == "national",
            league = cleanSlug(o.optString("league")),
        )
    }

    fun cleanSlug(s: String?): String =
        s.orEmpty().trim().lowercase().filter { it.isLetterOrDigit() || it == '.' || it == '_' }
            .ifEmpty { GlanceFootball.DEFAULT_LEAGUE }

    // ---- Search and browse ----

    fun searchUrlV2(query: String) = "$SEARCH_V2?query=${enc(query)}&type=team&limit=25"
    fun searchUrlV3(query: String) = "$SEARCH_V3?query=${enc(query)}&type=team&sport=soccer&limit=25"
    fun leagueTeamsUrl(slug: String) = "$SITE/${cleanSlug(slug)}/teams"
    fun teamUrl(espnId: String) = "$SITE/all/teams/${espnId.filter { it.isDigit() }}"

    private fun enc(s: String) = URLEncoder.encode(s.trim(), "UTF-8")

    /**
     * site.web.api.espn.com/apis/search/v2: results[type=team].contents[], soccer only.
     * The team id is the "t:" part of uid ("s:600~t:367").
     */
    fun parseSearchV2(json: String): List<Team> {
        val results = JSONObject(json).optJSONArray("results") ?: return emptyList()
        return results.objects().filter { it.optString("type") == "team" }
            .flatMap { it.optJSONArray("contents").objects() }
            .filter { it.optString("sport") == "soccer" }
            .mapNotNull { c ->
                val id = Regex("t:(\\d+)").find(c.optString("uid"))?.groupValues?.get(1) ?: return@mapNotNull null
                val logo = c.optJSONObject("image")?.optString("default")?.takeIf { it.startsWith("https://") }
                val league = c.optString("defaultLeagueSlug")
                Team(
                    espnId = id,
                    name = c.optString("displayName").ifBlank { return@mapNotNull null },
                    logoUrl = logo,
                    national = isNational(logo, league),
                    subtitle = c.optString("subtitle").takeIf { it.isNotBlank() },
                )
            }
            .distinctBy { it.espnId }
    }

    /** site.api.espn.com/apis/common/v3/search: items[] with id, displayName, league, logos[]. */
    fun parseSearchV3(json: String): List<Team> =
        JSONObject(json).optJSONArray("items").objects()
            .filter { it.optString("type") == "team" && it.optString("sport", "soccer") == "soccer" }
            .mapNotNull { c ->
                val id = c.optString("id").filter { it.isDigit() }.ifEmpty { return@mapNotNull null }
                val logo = c.optJSONArray("logos")?.optJSONObject(0)?.optString("href")?.takeIf { it.startsWith("https://") }
                val league = c.optString("league").ifBlank { c.optString("defaultLeagueSlug") }
                val national = isNational(logo, league)
                Team(
                    espnId = id,
                    name = c.optString("displayName").ifBlank { return@mapNotNull null },
                    logoUrl = logo,
                    national = national,
                    subtitle = if (national) null else c.optString("location").takeIf { it.isNotBlank() },
                )
            }
            .distinctBy { it.espnId }

    /** soccer/{league}/teams: sports[0].leagues[0].teams[].team. */
    fun parseLeagueTeams(json: String, slug: String): List<Team> {
        val league = JSONObject(json).optJSONArray("sports")?.optJSONObject(0)
            ?.optJSONArray("leagues")?.optJSONObject(0) ?: return emptyList()
        val leagueName = league.optString("name").takeIf { it.isNotBlank() }
        return league.optJSONArray("teams").objects().mapNotNull { it.optJSONObject("team") }.mapNotNull { t ->
            val id = t.optString("id").filter { it.isDigit() }.ifEmpty { return@mapNotNull null }
            val logo = t.optJSONArray("logos")?.optJSONObject(0)?.optString("href")?.takeIf { it.startsWith("https://") }
            Team(
                espnId = id,
                name = t.optString("displayName").ifBlank { return@mapNotNull null },
                shortName = t.optString("shortDisplayName"),
                logoUrl = logo,
                national = isNational(logo, slug),
                subtitle = leagueName,
            )
        }.sortedBy { it.name }
    }

    /** ESPN's short name ("Spurs") and crest from soccer/all/teams/{id}. */
    fun parseTeamInfo(json: String): Team? {
        val t = JSONObject(json).optJSONObject("team") ?: return null
        val id = t.optString("id").filter { it.isDigit() }.ifEmpty { return null }
        val logo = t.optJSONArray("logos")?.optJSONObject(0)?.optString("href")?.takeIf { it.startsWith("https://") }
        return Team(
            espnId = id,
            name = t.optString("displayName").ifBlank { return null },
            shortName = t.optString("shortDisplayName"),
            logoUrl = logo,
            national = isNational(logo, null),
        )
    }

    /** ESPN files national sides' crests under /countries/; their leagues are fifa.* / uefa.nations / uefa.euro… */
    fun isNational(logoUrl: String?, leagueSlug: String?): Boolean {
        if (logoUrl?.contains("/countries/") == true) return true
        val slug = leagueSlug.orEmpty()
        return (slug.startsWith("fifa.") && !slug.startsWith("fifa.cwc")) ||
            slug == "uefa.nations" || slug.startsWith("uefa.euro") ||
            slug.startsWith("conmebol.america") || slug.startsWith("concacaf.gold")
    }

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
}
