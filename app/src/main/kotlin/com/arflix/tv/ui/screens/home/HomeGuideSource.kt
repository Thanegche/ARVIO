// TV guide preview fork, December 2026.
package com.arflix.tv.ui.screens.home

import android.content.Context
import com.arflix.tv.data.model.IptvChannel
import com.arflix.tv.data.model.SportsFollow
import com.arflix.tv.data.repository.IptvRepository
import com.arflix.tv.data.repository.ProfileManager
import com.arflix.tv.data.repository.SportsPreferencesRepository
import com.arflix.tv.data.repository.SportsRepository
import com.arflix.tv.data.repository.effectiveSettingsDataStore
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.transformLatest

private const val MAX_CHANNELS = 320
private const val RELOAD_MS = 5 * 60_000L

/** Cold flow: no work on phones, in kids profiles or when Home is stopped. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun observeHomeGuide(
    context: Context,
    profiles: ProfileManager,
    tv: IptvRepository,
    sports: SportsRepository,
    preferences: SportsPreferencesRepository
): Flow<HomeGuide> {
    val setting = combine(profiles.activeProfileId, context.effectiveSettingsDataStore.data) { id, prefs ->
        id to (prefs[profiles.profileBooleanKeyFor(id, GUIDE_ON_HOME)] ?: true)
    }.distinctUntilChanged()
    val restrictions = combine(tv.observeHiddenGroups(), tv.observeLockedGroups(), tv.observeFavoriteChannels()) {
        hidden, locked, favorites -> Triple(hidden, locked, favorites)
    }.distinctUntilChanged()
    return combine(setting, tv.observeConfig(), restrictions, preferences.follows) { enabled, config, groups, follows ->
        GuideRequest(enabled.first, enabled.second && tv.hasAnyConfiguredSource(config), config, groups, follows)
    }.distinctUntilChanged().transformLatest { request ->
        emit(HomeGuide())
        if (!request.enabled) return@transformLatest
        while (profiles.getProfileIdSync() == request.profile) {
            val now = System.currentTimeMillis()
            val feed = try {
                readHomeGuide(tv, sports, request.profile, request.follows, now)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // Missing or partially refreshed guides must not prevent other Home rows from loading.
                HomeGuide()
            }
            currentCoroutineContext().ensureActive()
            if (profiles.getProfileIdSync() != request.profile) return@transformLatest
            emit(feed)
            val boundary = feed.tiles.values.minOfOrNull { tile ->
                if (tile.program.startUtcMillis > now) tile.program.startUtcMillis else tile.program.endUtcMillis
            }
            val next = minOf(boundary ?: now + 30_000L, now + RELOAD_MS)
            delay((next - System.currentTimeMillis()).coerceAtLeast(1_000L))
        }
    }.distinctUntilChanged().flowOn(Dispatchers.IO)
}

// A changed source or PIN invalidates the old cards, even before the next timer tick.
private data class GuideRequest(
    val profile: String,
    val enabled: Boolean,
    val config: com.arflix.tv.data.repository.IptvConfig,
    val groups: Triple<List<String>, List<String>, List<String>>,
    val follows: List<SportsFollow>
)

private suspend fun readHomeGuide(
    tv: IptvRepository,
    sports: SportsRepository,
    profile: String,
    follows: List<SportsFollow>,
    now: Long
): HomeGuide {
    val zone = ZoneId.systemDefault()
    val end = homeGuideWindow(now, zone).midnight
    // The existing repository checks ownership and restores saved channels without tuning a stream.
    val snapshot = tv.getCachedSnapshotOrNull() ?: return HomeGuide()
    val arrangement = tv.readTvArrangement()
    val hidden = (snapshot.hiddenGroups + arrangement.hiddenGroups).toSet()
    val locked = arrangement.lockedGroups.toSet()
    val favorites = snapshot.favoriteChannels.take(96)
    val known = snapshot.channels.associateBy { it.id }
    val covered = try {
        tv.cachedGuideChannelIds(now, end)
    } catch (_: android.database.sqlite.SQLiteException) {
        // The index may be rebuilding. The cached short guide is still usable.
        emptySet()
    }
    val selected = linkedMapOf<String, IptvChannel>()
    fun accept(channel: IptvChannel) {
        if (selected.size >= MAX_CHANNELS || channel.id in selected) return
        if (homeGuideVisible(channel, hidden, locked)) selected[channel.id] = channel
    }
    val missing = favorites.filterNot { it in known }
    val extra = if (missing.isEmpty()) emptyMap() else tv.pagedChannelsByIds(missing).associateBy { it.id }
    favorites.forEach { id -> (known[id] ?: extra[id])?.let(::accept) }
    // Reserve part of the budget for sports even when movie channels fill the first page.
    val pool = snapshot.channels.asSequence().filter { it.id in covered || it.id in snapshot.nowNext }
    pool.takeWhile { selected.size < MAX_CHANNELS - 72 }.forEach(::accept)
    pool.filter(::likelySportsChannel).takeWhile { selected.size < MAX_CHANNELS }.forEach(::accept)
    pool.takeWhile { selected.size < MAX_CHANNELS }.forEach(::accept)
    if (selected.size < MAX_CHANNELS) {
        val ids = covered.asSequence().filterNot { it in known || it in selected }.take(MAX_CHANNELS).toList()
        if (ids.isNotEmpty()) tv.pagedChannelsByIds(ids).forEach(::accept)
    }
    currentCoroutineContext().ensureActive()
    if (selected.isEmpty()) return HomeGuide()
    val indexed = tv.indexedGuideWindow(selected.keys, now, end)
    val pictures = try {
        sports.cachedMetadata()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        emptyList()
    }
    return buildHomeGuide(profile, selected.values.toList(), snapshot.nowNext, indexed, arrangement.channelNames,
        pictures, now, zone, follows)
}
