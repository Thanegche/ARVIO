package com.arflix.tv.ui.screens.home

import com.arflix.tv.data.model.Category
import com.arflix.tv.data.model.IptvChannel
import com.arflix.tv.data.model.IptvNowNext
import com.arflix.tv.data.model.IptvProgram
import com.arflix.tv.data.model.SportsEventArtwork
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class HomeGuideTest {
    private val zone = ZoneId.of("America/Cuiaba")
    private val date = LocalDate.of(2026, 12, 30)
    private fun at(h: Int) = date.atStartOfDay(zone).plusHours(h.toLong()).toInstant().toEpochMilli()
    private val a = IptvChannel("a", "Canal A", "https://example.invalid/a", "Cinema", "https://example.invalid/logo")
    private val b = a.copy(id = "b", name = "Canal B")
    private fun show(start: Int, end: Int, title: String = "Drama") =
        IptvProgram(title, startUtcMillis = at(start), endUtcMillis = at(end))
    private fun rows(vararg shows: IptvProgram, hour: Int = 17) = buildHomeGuide(
        "p", listOf(a), mapOf("a" to IptvNowNext(upcoming = shows.toList())), emptyMap(),
        emptyMap(), emptyList(), at(hour), zone
    )
    @Test fun usesDeviceEveningAndCalendarMidnight() {
        assertEquals(GuideWindow(at(18), at(24)), homeGuideWindow(at(21), zone))
        val schedule = rows(show(17, 18), show(18, 19), show(20, 22), show(24, 25))
        assertEquals(listOf(GUIDE_NOW, GUIDE_TONIGHT), schedule.rows.map { it.id })
        assertEquals(at(18), schedule.tiles.values.last().program.startUtcMillis)
        assertTrue(rows(show(24, 25)).rows.isEmpty())
    }

    @Test fun movesFromTonightToLiveAndExpiresExactlyAtEnd() {
        val film = show(20, 22)
        assertEquals(GUIDE_TONIGHT, rows(film, hour = 19).rows.single().id)
        val tile = rows(film, hour = 20).tiles.values.single()
        assertEquals(GUIDE_NOW, tile.row)
        assertEquals(0f, tile.progress(at(18)), 0f)
        assertEquals(.5f, tile.progress(at(21)), 0f)
        assertEquals(1f, tile.progress(at(23)), 0f)
        assertTrue(rows(film, hour = 22).rows.isEmpty())
    }

    @Test fun skipsEmptyAndMalformedSchedules() {
        assertTrue(rows(show(16, 15), show(18, 18), show(17, 18, " ")).rows.isEmpty())
        val catalog = listOf(Category("films", "Films", emptyList()))
        assertSame(catalog, rows().addTo(catalog))
    }

    @Test fun readsPrimeTimePastShortGuideAndKeepsArtwork() {
        val film = show(16, 18)
        val image = "https://example.org/art.jpg"
        val guide = buildHomeGuide("p", listOf(a, a),
            mapOf("a" to IptvNowNext(now = film.copy(artworkUrl = image))),
            mapOf("a" to IptvNowNext(now = film, upcoming = listOf(show(20, 22)))),
            mapOf("a" to "My station"), emptyList(), at(17), zone)
        assertEquals(2, guide.tiles.size)
        val live = guide.tiles.values.first()
        assertEquals(image, live.media().backdrop)
        assertEquals("My station", live.channelName)
        assertFalse(live.toString().contains(a.streamUrl))
        assertTrue(live.media().isHomeGuideItem())
        assertTrue(isActionableHomeItem(live.media()))
        assertFalse(homeRowSupportsViewAll(guide.rows.first(), false))
    }

    @Test fun adultLockedAndHiddenNeverAppear() {
        assertTrue(homeGuideVisible(a, emptySet(), emptySet()))
        assertFalse(homeGuideVisible(a.copy(group = "18+"), emptySet(), emptySet()))
        assertFalse(homeGuideVisible(a, setOf("Cinema"), emptySet()))
        assertFalse(homeGuideVisible(a, emptySet(), setOf("Cinema")))
    }

    @Test fun sportsCombinesSimulcastsAndFindsBadges() {
        val game = show(16, 18, "Azul x Verde").copy(category = "Futebol")
        val schedule = IptvNowNext(now = game)
        val art = SportsEventArtwork("Azul vs Verde", "https://example.org/stadium.jpg", listOf("Football"),
            at(16), "https://example.org/blue.png", "https://example.org/green.png", "Azul", "Verde")
        val feed = buildHomeGuide("p", listOf(a, b), mapOf("a" to schedule, "b" to schedule),
            emptyMap(), emptyMap(), listOf(art), at(17), zone)
        val match = feed.tiles.values.single { it.row == GUIDE_SPORTS }
        assertEquals("Azul" to "Verde", match.match?.teams)
        assertEquals(art.homeBadge, match.match?.homeBadge)
        assertEquals("a", match.channelId)
        assertEquals(art.background, match.program.artworkUrl)
    }

    @Test fun respectsRowBudgetAndExistingContinueWatching() {
        val channels = (1..100).map { a.copy(id = it.toString()) }
        val guide = buildHomeGuide("p", channels, channels.associate { it.id to IptvNowNext(now = show(16, 18)) },
            emptyMap(), emptyMap(), emptyList(), at(17), zone)
        assertEquals(32, guide.tiles.size)
        val before = listOf(Category("continue_watching", "Continue", emptyList()), Category("films", "Films", emptyList()))
        assertEquals(listOf("continue_watching", GUIDE_NOW, "films"), guide.addTo(before).map { it.id })
    }

    @Test fun selectOpensOnlyTheRightChannelAndNeverTunesAnExpiredCard() {
        val tile = rows(show(18, 20)).tiles.values.single()
        val calls = mutableListOf<String>()
        listOf(17, 18, 19, 20).forEach { hour ->
            tile.open(at(hour), watch = { calls.add("play/$it") }, details = { calls.add("info/$it") })
        }
        assertEquals(listOf("info/${tile.key}", "play/a", "play/a"), calls)
    }

    @Test fun respectsPerPlaylistRestrictions() {
        val channel = a.copy(id = "provider:123")
        assertFalse(homeGuideVisible(channel, setOf("provider|Cinema"), emptySet()))
        assertFalse(homeGuideVisible(channel, emptySet(), setOf("provider|Cinema")))
        assertTrue(homeGuideVisible(channel, emptySet(), setOf("other|Cinema")))
    }

    @Test fun brazilianSportsChannelsRecognizeMatchupsButNotReplays() {
        val guide = buildHomeGuide("p", listOf(a.copy(group = "Esportes")),
            mapOf("a" to IptvNowNext(now = show(16, 18, "Verde x Azul"),
                next = show(18, 20, "Reprise Branco x Vermelho"))),
            emptyMap(), emptyMap(), emptyList(), at(17), zone)
        val game = guide.tiles.values.single { it.row == GUIDE_SPORTS }
        assertEquals("Verde" to "Azul", game.match?.teams)
    }
}
