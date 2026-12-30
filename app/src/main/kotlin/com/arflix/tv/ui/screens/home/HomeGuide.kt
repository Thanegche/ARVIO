// TV guide preview fork, December 2026. Kept outside the persisted movie catalogue.
package com.arflix.tv.ui.screens.home

import com.arflix.tv.data.model.Category
import com.arflix.tv.data.model.IptvChannel
import com.arflix.tv.data.model.IptvNowNext
import com.arflix.tv.data.model.IptvProgram
import com.arflix.tv.data.model.MediaItem
import com.arflix.tv.data.model.MediaType
import com.arflix.tv.data.model.SportsEventArtwork
import com.arflix.tv.data.model.SportsFollow
import com.arflix.tv.data.model.safeSportsImage
import com.arflix.tv.ui.screens.tv.live.GuideSport
import com.arflix.tv.ui.screens.tv.live.SportsGuideEvent
import com.arflix.tv.ui.screens.tv.live.attachSportsArtwork
import com.arflix.tv.ui.screens.tv.live.buildSportsGuideEvents
import com.arflix.tv.ui.screens.tv.live.isFollowed
import com.arflix.tv.ui.screens.tv.live.isHiddenPlaylistGroup
import com.arflix.tv.ui.screens.tv.live.keepsChannelPicture
import com.arflix.tv.ui.screens.tv.live.matchupTeams
import com.arflix.tv.ui.screens.tv.live.sportsUpcomingProgrammes
import java.time.Instant
import java.time.ZoneId

internal const val GUIDE_ON_HOME = "guide_on_home"
internal const val GUIDE_NOW = "home_guide_now"
internal const val GUIDE_TONIGHT = "home_guide_tonight"
internal const val GUIDE_SPORTS = "home_guide_sports"
private const val GUIDE_PREFIX = "home-guide:"
private const val ROW_LIMIT = 32

internal fun MediaItem.isHomeGuideItem() = status?.startsWith(GUIDE_PREFIX) == true
internal fun Category.isHomeGuideRow() = id == GUIDE_NOW || id == GUIDE_TONIGHT || id == GUIDE_SPORTS

internal data class GuideWindow(val evening: Long, val midnight: Long)

internal fun homeGuideWindow(now: Long, zone: ZoneId): GuideWindow {
    val date = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return GuideWindow(
        date.atTime(18, 0).atZone(zone).toInstant().toEpochMilli(),
        date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    )
}

internal data class HomeMatch(
    val sport: GuideSport,
    val tournament: String?,
    val teams: Pair<String, String>?,
    val homeBadge: String?,
    val awayBadge: String?
)

// No stream URLs or request headers in the Home model. Playback resolves the original ID in Live TV.
internal data class GuideTile(
    val row: String,
    val channelId: String,
    val channelName: String,
    val logo: String?,
    val program: IptvProgram,
    val match: HomeMatch? = null
) {
    val key = "$GUIDE_PREFIX$row:${program.startUtcMillis}:$channelId"

    fun progress(at: Long): Float {
        val duration = program.endUtcMillis - program.startUtcMillis
        if (duration <= 0) return 0f
        return ((at - program.startUtcMillis).toDouble() / duration).coerceIn(0.0, 1.0).toFloat()
    }

    fun open(now: Long, watch: (String) -> Unit, details: (String) -> Unit) {
        when {
            program.isLive(now) -> watch(channelId)
            program.startUtcMillis > now -> details(key)
        }
    }

    fun media(): MediaItem = MediaItem(
        id = (key.hashCode() and Int.MAX_VALUE).coerceAtLeast(1),
        title = program.title,
        subtitle = channelName,
        overview = program.description.orEmpty().ifBlank { channelName },
        mediaType = MediaType.TV,
        image = program.artworkUrl.orEmpty(),
        backdrop = program.artworkUrl,
        status = key
    )
}

internal data class HomeGuide(
    val profile: String = "",
    val tiles: Map<String, GuideTile> = emptyMap()
) {
    val rows = tiles.values.groupBy { it.row }.map { (id, entries) ->
        Category(id, id, entries.map { it.media() })
    }
    fun addTo(categories: List<Category>): List<Category> {
        if (rows.isEmpty()) return categories
        val after = categories.takeWhile {
            it.id == "continue_watching" || it.id == HomeViewModel.FAVORITE_TV_CATEGORY_ID ||
                it.id == HOME_COMING_UP_ROW_ID || it.id == HOME_WATCHLIST_ROW_ID
        }.size
        return categories.take(after) + rows + categories.drop(after)
    }
}

internal fun homeGuideVisible(channel: IptvChannel, hidden: Set<String>, locked: Set<String>) =
    channel.group !in hidden && channel.group !in locked && !isHiddenPlaylistGroup(channel, hidden) &&
        keepsChannelPicture(channel, locked)

private val brazilSport = Regex("""\b(esportes?|futebol|brasileir[aã]o|libertadores|copa do brasil|paulist[aã]o|basquete|v[oô]lei|sportv|premiere|caz[eé]tv)\b""", RegexOption.IGNORE_CASE)
private val brazilSportsChannel = Regex("""\b(esportes?|sportv|premiere|caz[eé]tv)\b""", RegexOption.IGNORE_CASE)
private val versusX = Regex("""(?<=\s)[xX](?=\s)""")
private val replay = Regex("""\b(reprise|reapresentaç[aã]o|melhores momentos|compacto)\b""", RegexOption.IGNORE_CASE)

internal fun likelySportsChannel(channel: IptvChannel): Boolean {
    val text = "${channel.group} ${channel.name}"
    return brazilSport.containsMatchIn(text) || com.arflix.tv.ui.screens.tv.live.sportsChannelSport(text) != null
}

// Portuguese guides commonly use "x" rather than "vs". Only normalise sports listings.
private fun forSports(program: IptvProgram): IptvProgram? {
    if (replay.containsMatchIn(program.title)) return null
    val label = "${program.category.orEmpty()} ${program.title}"
    val sport = brazilSport.find(label)?.value?.lowercase()
    if (sport == null && !versusX.containsMatchIn(program.title)) return program
    val category = when (sport) {
        "basquete" -> "Basketball"
        "volei", "vôlei" -> "Volleyball"
        "futebol", "brasileirão", "brasileirao", "libertadores", "copa do brasil", "paulistão", "paulistao" -> "Football"
        else -> null
    }
    return program.copy(
        title = program.title.replace(versusX, "vs"),
        category = category ?: program.category
    )
}

internal fun buildHomeGuide(
    profile: String,
    channels: List<IptvChannel>,
    memory: Map<String, IptvNowNext>,
    indexed: Map<String, IptvNowNext>,
    names: Map<String, String>,
    artwork: List<SportsEventArtwork>,
    now: Long,
    zone: ZoneId,
    follows: List<SportsFollow> = emptyList()
): HomeGuide {
    val window = homeGuideWindow(now, zone)
    val live = mutableListOf<GuideTile>()
    val tonight = mutableListOf<GuideTile>()
    val sports = mutableMapOf<String, IptvNowNext>()
    fun tile(channel: IptvChannel, p: IptvProgram, row: String, match: HomeMatch? = null) =
        GuideTile(row, channel.id, names[channel.id] ?: channel.name, channel.logo, p, match)

    for (channel in channels.distinctBy { it.id }) {
        // The short in-memory slice may not reach prime time. Prefer the indexed schedule,
        // but keep a richer picture/description when an overlapping short-guide entry has one.
        val short = memory[channel.id]?.let(::sportsUpcomingProgrammes).orEmpty()
        val saved = indexed[channel.id]?.let(::sportsUpcomingProgrammes).orEmpty()
        val programs = (saved + short).asSequence()
            .filter { it.title.isNotBlank() && it.endUtcMillis > it.startUtcMillis &&
                it.endUtcMillis > now && it.startUtcMillis < window.midnight }
            .distinctBy { it.startUtcMillis }
            .sortedBy { it.startUtcMillis }
            .map { p ->
                val backup = short.firstOrNull { it.startUtcMillis == p.startUtcMillis && it.title == p.title }
                p.copy(artworkUrl = p.artworkUrl?.ifBlank { null } ?: backup?.artworkUrl,
                    description = p.description?.ifBlank { null } ?: backup?.description)
            }.toList()
        if (programs.isEmpty()) continue
        programs.lastOrNull { it.isLive(now) }?.let { live.add(tile(channel, it, GUIDE_NOW)) }
        // One upcoming programme per channel. Already-started programmes belong only to Now.
        programs.firstOrNull { it.startUtcMillis > now && it.startUtcMillis >= window.evening }
            ?.let { tonight.add(tile(channel, it, GUIDE_TONIGHT)) }
        sports[channel.id] = IptvNowNext(upcoming = programs.mapNotNull(::forSports))
    }

    // Pass a generic sport hint for Brazilian channel labels to the shared event classifier.
    // Never infer that a fixture is football from a bare "A x B" alone.
    val sportSources = channels.map { source ->
        if (brazilSportsChannel.containsMatchIn("${source.group} ${source.name}")) {
            source.copy(group = "${source.group} Sports")
        } else source
    }
    val events = buildSportsGuideEvents(sportSources, sports, now, zone)
        .filterNot { it.channelOnly }
        .sortedWith(compareByDescending<SportsGuideEvent> { it.isOnAir(now) }
            .thenByDescending { it.isFollowed(follows) })
        .take(ROW_LIMIT)
    val games = attachSportsArtwork(events, artwork).mapNotNull { event ->
        val channel = event.availableChannels(now).firstOrNull()
            ?: event.channels.filter { (event.schedules[it.id] ?: event.programme).startUtcMillis > now }
                .minByOrNull { (event.schedules[it.id] ?: event.programme).startUtcMillis }
            ?: return@mapNotNull null
        val p = event.schedules[channel.id] ?: event.programme
        val art = event.teamArtwork
        val teams = event.matchupTeams()
        val match = HomeMatch(event.sport, event.competition ?: art?.fixture?.league,
            teams, safeSportsImage(art?.homeBadge), safeSportsImage(art?.awayBadge))
        tile(channel, p.copy(
            title = teams?.let { "${it.first} – ${it.second}" } ?: event.title,
            artworkUrl = event.artwork ?: p.artworkUrl
        ), GUIDE_SPORTS, match)
    }
    val tiles = live.take(ROW_LIMIT) + tonight.sortedBy { it.program.startUtcMillis }.take(ROW_LIMIT) + games
    return HomeGuide(profile, tiles.associateBy { it.key })
}
