// TV guide preview fork, December 2026.
package com.arflix.tv.ui.screens.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.arflix.tv.R
import com.arflix.tv.data.model.Category
import com.arflix.tv.data.model.MediaItem
import com.arflix.tv.data.model.safeSportsImage
import com.arflix.tv.ui.screens.tv.live.GuideClock
import com.arflix.tv.ui.screens.tv.live.GuideSport
import com.arflix.tv.ui.screens.tv.live.ProgrammeInfoDialog
import com.arflix.tv.ui.screens.tv.live.SportsTeamMark
import com.arflix.tv.ui.screens.tv.live.programmeReminderId
import com.arflix.tv.ui.screens.tv.live.rememberSportsTeamMark
import com.arflix.tv.ui.screens.tv.live.sportsTeamCode
import com.arflix.tv.ui.skin.focusRingColor
import kotlinx.coroutines.delay
import kotlin.math.abs

internal val LocalHomeGuide = compositionLocalOf { HomeGuide() }
private val LiveRed = Color(0xFFDA0A19)
private val Glass = Color.Black.copy(alpha = .70f)
private val CardShape = RoundedCornerShape(14.dp)

@Composable
private fun guideClockMillis(): Long {
    val now by produceState(initialValue = System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(15_000L - value % 15_000L)
        }
    }
    return now
}

@Composable
internal fun GuideProgrammeDetails(
    tile: GuideTile,
    vm: HomeViewModel,
    onWatch: () -> Unit,
    dismiss: () -> Unit
) {
    val now = guideClockMillis()
    val reminders by vm.guideReminders.collectAsStateWithLifecycle(initialValue = emptyList())
    val reminderId = programmeReminderId(tile.channelId, tile.program)
    val hasReminder = reminders.any { it.eventId == reminderId }
    ProgrammeInfoDialog(
        channelName = tile.channelName,
        program = tile.program,
        nowMillis = now,
        timeRange = GuideClock().range(tile.program.startUtcMillis, tile.program.endUtcMillis),
        reminded = hasReminder,
        canRemind = tile.program.startUtcMillis > now,
        onToggleReminder = { vm.changeGuideReminder(tile, !hasReminder) },
        onWatchChannel = onWatch,
        onDismiss = dismiss
    )
}

/** Keep the Home key handler as the single D-pad owner in all three TV layouts. */
@Composable
internal fun HomeGuideRow(
    category: Category,
    focusedIndex: Int,
    start: Dp,
    reset: Int,
    animate: Boolean,
    onSelect: (MediaItem) -> Unit
) {
    val state = rememberLazyListState(initialFirstVisibleItemIndex = focusedIndex.coerceAtLeast(0))
    val guide = LocalHomeGuide.current
    val now = guideClockMillis()
    val clock = remember(java.util.TimeZone.getDefault().id) { GuideClock() }
    val subtitle = when (category.id) {
        GUIDE_NOW -> R.string.home_guide_now_about
        GUIDE_TONIGHT -> R.string.home_guide_tonight_about
        else -> R.string.home_guide_sports_about
    }
    var lastReset by remember { mutableIntStateOf(reset) }
    LaunchedEffect(focusedIndex, reset, category.items.size) {
        val changed = reset != lastReset
        lastReset = reset
        if (focusedIndex < 0 && !changed) return@LaunchedEffect
        val index = focusedIndex.coerceIn(0, category.items.lastIndex)
        if (animate && !changed && abs(index - state.firstVisibleItemIndex) <= 1) {
            state.animateScrollToItem(index)
        } else state.scrollToItem(index)
    }
    Column(Modifier.fillMaxWidth().testTag("home_rail_${category.id}")) {
        Text(localizedCategoryTitle(category), modifier = Modifier.padding(start = start),
            color = Color.White, fontSize = 19.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(stringResource(subtitle), modifier = Modifier.padding(start = start),
            color = Color(0xFFB4B4BD), fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1)
        LazyRow(
            state = state,
            contentPadding = PaddingValues(start = start, top = 8.dp, bottom = 5.dp,
                end = LocalConfiguration.current.screenWidthDp.dp),
            horizontalArrangement = Arrangement.spacedBy(13.dp),
            userScrollEnabled = false
        ) {
            itemsIndexed(category.items, key = { _, item -> requireNotNull(item.status) }) { index, item ->
                val tile = guide.tiles[item.status.orEmpty()] ?: return@itemsIndexed
                GuideCard(tile, now, clock, index == focusedIndex) { onSelect(item) }
            }
        }
    }
}

@Composable
private fun GuideCard(tile: GuideTile, now: Long, clock: GuideClock, selected: Boolean, select: () -> Unit) {
    val program = tile.program
    val live = program.isLive(now)
    val match = tile.match
    val time = clock.range(program.startUtcMillis, program.endUtcMillis)
    val mark = if (live) stringResource(R.string.home_guide_live) else clock.label(program.startUtcMillis)
    val scale by animateFloatAsState(if (selected) 1.025f else 1f, tween(135), label = "guideFocus")
    val click by rememberUpdatedState(select)
    val ring = focusRingColor()
    Box(Modifier.size(252.dp, 142.dp)
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .then(if (selected) Modifier.border(2.dp, ring(), CardShape) else Modifier)
        .clip(CardShape)
        .background(if (match != null) Color(0xFF271C3D) else Color(0xFF173640))
        .pointerInput(tile.key) { detectTapGestures { click() } }
        .clearAndSetSemantics {
            role = Role.Button
            contentDescription = "${program.title}, ${tile.channelName}, $time, $mark"
            focused = selected
            onClick { click(); true }
        }
    ) {
        if (match != null) StadiumBackdrop()
        safeSportsImage(program.artworkUrl)?.let {
            AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize())
        }
        if (match != null) Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
            listOf(Color(0x934B1421), Color(0x25151B3C), Color(0x968C1532)))))
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            0f to Color.Black.copy(alpha = .42f), .4f to Color.Transparent, 1f to Color.Black.copy(alpha = .96f))))
        if (match == null) {
            val logo = safeSportsImage(tile.logo)
            Box(Modifier.padding(start = 10.dp, top = 8.dp)
                .background(Glass, RoundedCornerShape(7.dp)).padding(horizontal = 6.dp, vertical = 4.dp)) {
                var failed by remember(logo) { mutableStateOf(false) }
                if (logo != null && !failed) {
                    AsyncImage(model = logo, contentDescription = null, contentScale = ContentScale.Fit,
                        onError = { failed = true }, modifier = Modifier.size(42.dp, 26.dp))
                } else {
                    Text(tile.channelName, color = Color.White, fontSize = 10.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 138.dp))
                }
            }
        } else {
            Text(match.tournament ?: stringResource(match.sport.titleRes),
                color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 12.dp, top = 12.dp).width(166.dp))
            match.teams?.let { (home, away) ->
                Row(Modifier.align(Alignment.Center).fillMaxWidth().offset(y = (-6).dp).padding(horizontal = 22.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    TeamMark(home, match.homeBadge, match.sport)
                    Text("VS", fontSize = 19.sp, color = Color.White, fontWeight = FontWeight.Bold)
                    TeamMark(away, match.awayBadge, match.sport)
                }
            }
        }
        Text(mark, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.TopEnd).padding(9.dp)
                .background(if (live) LiveRed else Glass, RoundedCornerShape(12.dp))
                .padding(horizontal = 8.dp, vertical = 3.dp))
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 11.dp, vertical = 9.dp)) {
            Text(program.title, fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold,
                color = Color.White, maxLines = if (match == null) 2 else 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(3.dp))
            Text(if (tile.row == GUIDE_NOW) time else tile.channelName, color = Color(0xFFE4E4EA),
                fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (live && match == null) {
                Spacer(Modifier.height(5.dp))
                Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = .32f))) {
                    Box(Modifier.fillMaxWidth(tile.progress(now)).fillMaxHeight().background(LiveRed))
                }
            }
        }
    }
}

@Composable
private fun TeamMark(name: String, badge: String?, sport: GuideSport) {
    val mark by rememberSportsTeamMark(name, badge, sport)
    Box(Modifier.size(41.dp), contentAlignment = Alignment.Center) {
        when (val value = mark) {
            is SportsTeamMark.Badge -> AsyncImage(value.url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            is SportsTeamMark.Flag -> Text(value.emoji, fontSize = 26.sp)
            SportsTeamMark.None -> Text(sportsTeamCode(name), fontSize = 13.sp, fontWeight = FontWeight.Bold,
                color = Color.White, modifier = Modifier.background(Glass, RoundedCornerShape(8.dp)).padding(5.dp))
        }
    }
}

// A neutral pitch when the provider has no landscape artwork. No bundled club or broadcast assets.
@Composable
private fun StadiumBackdrop() {
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        drawRect(Brush.radialGradient(listOf(Color(0xFF36495F), Color(0xFF10111C)), radius = w * .58f))
        for (i in 0..5) {
            val dx = i * .031f
            val dy = i * .046f
            drawOval(Color.White.copy(alpha = .10f), Offset(w * dx, h * dy),
                Size(w * (1 - 2 * dx), h * (1 - 2 * dy)), style = Stroke(1.8.dp.toPx()))
        }
        val line = Color.White.copy(alpha = .22f)
        drawRect(Color(0xFF254E40), Offset(w * .24f, h * .3f), Size(w * .52f, h * .34f))
        drawRect(line, Offset(w * .24f, h * .3f), Size(w * .52f, h * .34f), style = Stroke(1.dp.toPx()))
        drawLine(line, Offset(w / 2, h * .3f), Offset(w / 2, h * .64f), 1.dp.toPx())
        drawCircle(line, h * .09f, Offset(w / 2, h * .47f), style = Stroke(1.dp.toPx()))
    }
}
