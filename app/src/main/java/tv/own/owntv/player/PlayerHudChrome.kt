package tv.own.owntv.player

import tv.own.owntv.ui.theme.hudAccent
import tv.own.owntv.ui.theme.hudShade
import tv.own.owntv.ui.theme.hudInk
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import tv.own.owntv.core.live.EpgNowNext
import tv.own.owntv.ui.format.rememberSystemTimeFormatter
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import tv.own.owntv.R
import tv.own.owntv.core.player.PlayerControl
import tv.own.owntv.core.player.ControlCluster
import tv.own.owntv.ui.components.OwnTVIcon
import tv.own.owntv.ui.theme.OwnTVTheme
import tv.own.owntv.ui.theme.animationsOn

/**
 * The HUD's chrome: the top strip, the channel/direct-tune OSD cards, the centre transport and the
 * bottom bar. Split out of [PlayerHud] — behaviour unchanged; these are `internal` rather than
 * file-private only because [PlayerHud] now lives in a sibling file.
 */

// ---------------- Top bar ----------------

@Composable
internal fun TopBar(
    player: PlaybackEngine, isLive: Boolean, chips: List<String>, duration: Long,
    onBack: () -> Unit, modifier: Modifier = Modifier,
    // Live only: the Now/Next guide, rendered at the far end of the same strip.
    trailing: (@Composable () -> Unit)? = null,
    // The clock. Rendered between two equal-weight halves so it lands on the true centre of the screen
    // whatever the channel name and guide card happen to be doing on either side of it.
    centre: (@Composable () -> Unit)? = null,
    // Live: one more line under the channel name (a Sports match's score).
    below: (@Composable () -> Unit)? = null,
    // Live: the LIVE / timeshift state pill, placed cleanly in the top metadata row.
    liveBadge: (@Composable () -> Unit)? = null,
) {
    // Reactive meta so the title row updates instantly on a channel zap (the plain vars aren't observed).
    val meta by player.currentMeta.collectAsStateWithLifecycle()
    val displayTitle = meta.title?.takeIf { it.isNotBlank() }
        ?: meta.episodeNumber?.let { stringResource(R.string.player_episode_number, it) }
        .orEmpty()
    val localizedSubtitle = meta.localizedSubtitle()
    // Films and series: the title art in place of the name, once it has arrived and loaded.
    val titleArt = meta.titleLogoUrl.takeUnless { isLive }
    var titleArtFailed by remember(titleArt) { mutableStateOf(false) }
    val showTitleArt = titleArt != null && !titleArtFailed
    // An episode carries its show's name as the subtitle; a film's name is the title.
    val episode = meta.seasonNumber != null || meta.episodeNumber != null
    val res by player.videoRes.collectAsStateWithLifecycle()
    val ultraHdBadge = !isLive && isUltraHd(res)
    val vodSubtitle = if (isLive) {
        meta.subtitle
    } else {
        buildList {
            localizedSubtitle?.takeIf { it.isNotBlank() && !(showTitleArt && episode) }?.let(::add)
            meta.seasonNumber?.let { add(stringResource(R.string.player_season_number, it)) }
        }.joinToString(stringResource(R.string.content_metadata_separator)).ifBlank { null }
    }
    Row(modifier = modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.Top) {
      // Left half. Equal weight to the right half, so [centre] sits on the real midpoint of the screen
      // rather than the midpoint of whatever space the title happened to leave over.
      Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
        CircleButton(OwnTVIcon.BACK, size = 40, onClick = onBack)
        Spacer(Modifier.width(14.dp))
        // Live: the channel logo sits with the channel NAME (identity), not with the programme — so the
        // whole "which channel am I on" group reads as one unit however wide the TV is.
        if (isLive) {
            ChannelLogo(meta.logoUrl, displayTitle, size = 46)
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            val chipRow: @Composable () -> Unit = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (liveBadge != null) liveBadge()
                    if (ultraHdBadge) res?.let { UltraHdBadge(it) }
                    val durMin = (duration / 60000)
                    val parts = buildList {
                        meta.year?.takeIf { it.isNotBlank() }?.let { add(it) }
                        if (!isLive && durMin > 0) add(stringResource(R.string.player_duration_minutes, durMin))
                        // aspect · resolution · fps · audio — 4K already stands in its badge
                        addAll(if (ultraHdBadge) chips.filterNot { it == res } else chips)
                    }
                    parts.forEachIndexed { i, label ->
                        if (i > 0) Box(Modifier.size(3.dp).clip(CircleShape).background(hudInk.copy(alpha = 0.3f)))
                        Text(label, style = tv.own.owntv.ui.theme.stageText(22, 700), color = hudInk.copy(alpha = 0.5f))
                    }
                    // The LIVE badge has left the top bar: live status belongs beside the timeline that
                    // describes it, so it is now the stateful badge at the right end of the dock's band A.
                }
            }
            // Live stacks the technical chips ABOVE the channel name; VOD keeps title-then-chips.
            if (isLive) {
                chipRow()
                Spacer(Modifier.height(2.dp))
                // Channel number ahead of the name — this is where you look to learn the number of a
                // channel you arrived at by zapping. meta.subtitle carries it ("#123") only while the
                // "Channel numbers" setting is on, so an off setting leaves the name alone.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    meta.subtitle?.takeIf { it.isNotBlank() }?.let {
                        Text(
                            it,
                            style = tv.own.owntv.ui.theme.stageText(32, 600),
                            color = hudInk.copy(alpha = 0.45f),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.width(10.dp))
                    }
                    Text(displayTitle, style = tv.own.owntv.ui.theme.stageText(32, 600), color = hudInk, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                below?.invoke()
            } else {
                if (showTitleArt && titleArt != null) {
                    tv.own.owntv.ui.stage.StageTitleArt(
                        url = titleArt,
                        contentDescription = if (episode) meta.subtitle else displayTitle,
                        onFailed = { titleArtFailed = true },
                        modifier = Modifier.padding(bottom = 4.dp).widthIn(max = 420.dp).fillMaxWidth().height(72.dp),
                    )
                }
                vodSubtitle?.let {
                    Text(it, style = tv.own.owntv.ui.theme.stageText(22, 700), color = hudInk.copy(alpha = 0.45f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                // A film's art is its name; an episode keeps its own name under the show's art.
                if (!showTitleArt || episode) {
                    Text(displayTitle, style = tv.own.owntv.ui.theme.stageText(32, 600), color = hudInk, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(2.dp))
                chipRow()
            }
        }
      } // end left half
      if (centre != null) {
          Spacer(Modifier.width(20.dp))
          centre()
          Spacer(Modifier.width(20.dp))
          // Right half, pushed to the far edge. Same weight as the left, hence the true centring above.
          Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.Top) {
              if (trailing != null) trailing()
          }
      } else if (trailing != null) {
          Spacer(Modifier.width(20.dp))
          Row(horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.Top) {
              trailing()
          }
      }
    }
}

/** The 4K badge of a film or episode: the engine's own resolution label, on gold. */
@Composable
private fun UltraHdBadge(label: String) {
    Text(
        label,
        style = tv.own.owntv.ui.theme.stageText(18, 800),
        color = Color(0xFF1A1300),
        modifier = Modifier.clip(RoundedCornerShape(5.dp)).background(Color(0xFFE2B23C)).padding(horizontal = 8.dp, vertical = 1.dp),
    )
}

/** The channel logo tile, falling back to the first letters of the channel name. */
@Composable
private fun ChannelLogo(logoUrl: String?, title: String?, size: Int, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF004F46)),
        contentAlignment = Alignment.Center,
    ) {
        if (!logoUrl.isNullOrBlank()) AsyncImage(model = logoUrl, contentDescription = null, modifier = Modifier.fillMaxSize())
        else Text((title ?: "?").take(3).uppercase(), style = tv.own.owntv.ui.theme.stageText(22, 700), color = Color(0xFF6FF8E4), fontWeight = FontWeight.Bold)
    }
}

/** The player's channel OSD: channel logo beside its name and number. */
@Composable
internal fun ChannelOsdCard(
    title: String?,
    subtitle: String?,
    logoUrl: String?,
    modifier: Modifier = Modifier,
    /** Now/next under the name on a zap; null (or a channel with no guide) keeps it name-only. */
    guide: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier.widthIn(max = if (guide != null) 420.dp else 340.dp).clip(RoundedCornerShape(14.dp)).background(hudShade(0.55f)).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF004F46)), contentAlignment = Alignment.Center) {
            if (!logoUrl.isNullOrBlank()) AsyncImage(model = logoUrl, contentDescription = null, modifier = Modifier.fillMaxSize())
            else Text((title ?: "?").take(3).uppercase(), style = tv.own.owntv.ui.theme.stageText(22, 700), color = Color(0xFF6FF8E4), fontWeight = FontWeight.Bold)
        }
        Column {
            Text(title ?: "", style = tv.own.owntv.ui.theme.stageText(25, 500), color = hudInk, maxLines = 1, overflow = TextOverflow.Ellipsis)
            subtitle?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = tv.own.owntv.ui.theme.stageText(20, 500), color = hudInk.copy(alpha = 0.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            guide?.invoke()
        }
    }
}

@Composable
internal fun ChannelCard(player: PlaybackEngine, modifier: Modifier = Modifier, guide: (@Composable () -> Unit)? = null) {
    // Collect the reactive meta so the card refreshes the instant a zap changes the channel.
    val meta by player.currentMeta.collectAsStateWithLifecycle()
    val displayTitle = meta.title?.takeIf { it.isNotBlank() }
        ?: meta.episodeNumber?.let { stringResource(R.string.player_episode_number, it) }
        .orEmpty()
    ChannelOsdCard(title = displayTitle, subtitle = meta.localizedSubtitle(), logoUrl = meta.logoUrl, modifier = modifier, guide = guide)
}

/** Direct-tune entry OSD: the number as it's typed, on the same surface (position, radius, scrim) the
 *  channel card uses, so a resolved number simply becomes that card. A blinking caret says "still
 *  accepting digits" and the bar along the bottom drains over the auto-submit window, so the wait is
 *  visible instead of mysterious. [error] turns it into the failure readout for the same number. */
@Composable
internal fun ChannelNumberCard(digits: String, error: String? = null, modifier: Modifier = Modifier) {
    // Animations Off: a steady caret, with no infinite transition started (never a 0 ms one).
    val caretAlpha = if (!animationsOn) 1f else {
        val caret = rememberInfiniteTransition(label = "tuneCaret")
        val blink by caret.animateFloat(
            initialValue = 1f, targetValue = 0f,
            animationSpec = infiniteRepeatable(tween(600, easing = LinearEasing), RepeatMode.Reverse),
            label = "tuneCaretAlpha",
        )
        blink
    }
    val countdown = remember { Animatable(0f) }
    // Captured before the draw lambda: a DrawScope is not a composable, so it can't read the theme.
    val accent = hudAccent
    LaunchedEffect(digits, error) {
        if (error != null) { countdown.snapTo(0f); return@LaunchedEffect }
        countdown.snapTo(1f)
        countdown.animateTo(0f, tween(DIRECT_TUNE_TIMEOUT_MS.toInt(), easing = LinearEasing))
    }
    val track = hudInk.copy(alpha = 0.08f)
    Column(
        modifier.widthIn(min = 148.dp, max = 340.dp).clip(RoundedCornerShape(14.dp)).background(hudShade(0.55f))
            // Painted, not laid out: a real bar would fillMaxWidth and stretch the card to its max width.
            .drawWithContent {
                drawContent()
                val barHeight = 3.dp.toPx()
                val top = Offset(0f, size.height - barHeight)
                drawRect(track, topLeft = top, size = Size(size.width, barHeight))
                drawRect(accent, topLeft = top, size = Size(size.width * countdown.value, barHeight))
            }
            .padding(bottom = 3.dp),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 20.dp, top = 12.dp, bottom = 12.dp)) {
            Text(
                stringResource(R.string.player_channel_label),
                style = tv.own.owntv.ui.theme.stageText(20, 500), color = accent, fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp,
            )
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    digits,
                    style = tv.own.owntv.ui.theme.stageText(43, 400), color = hudInk, fontWeight = FontWeight.Bold,
                    letterSpacing = 3.sp,
                )
                if (error == null) {
                    Box(
                        Modifier.padding(start = 4.dp, bottom = 4.dp).width(3.dp).height(22.dp)
                            .clip(RoundedCornerShape(2.dp)).background(accent.copy(alpha = caretAlpha)),
                    )
                }
            }
            error?.let {
                Text(it, style = tv.own.owntv.ui.theme.stageText(22, 700), color = Color(0xFFFF8A80), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// ---------------- Center transport ----------------

@Composable
internal fun CenterControls(
    player: PlaybackEngine, nav: NavState, isPlaying: Boolean, isLive: Boolean,
    onRewindLive: (() -> Unit)?, onForwardLive: (() -> Unit)?, timeshiftOffset: () -> Int?,
    playFocus: FocusRequester, modifier: Modifier = Modifier,
) {
    val seekStep by player.seekStepMs.collectAsStateWithLifecycle() // Settings -> Seek step
    val rewindMode = onRewindLive != null // this is a catch-up-capable Live channel
    // Read here, not in the HUD root: it ticks every second while rewound.
    val timeshiftOffsetSec = timeshiftOffset()
    val timeshifting = timeshiftOffsetSec != null
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        if (timeshifting) {
            // Counts down as the archive catches up to the live edge; grows if you pause.
            Text(
                if (timeshiftOffsetSec <= 1) stringResource(R.string.player_at_live_edge) else stringResource(R.string.player_behind_live, mmss(timeshiftOffsetSec)),
                style = tv.own.owntv.ui.theme.stageText(25, 600),
                color = hudAccent,
            )
            Spacer(Modifier.height(12.dp))
        }
        TransportCapsule {
            if (nav.hasPrev) CircleButton(OwnTVIcon.SKIP_PREVIOUS, size = 44) { player.previous() }
            when {
                rewindMode -> CircleButton(OwnTVIcon.REWIND, size = 44) { onRewindLive() } // step back into the archive
                !isLive -> CircleButton(OwnTVIcon.REWIND, size = 44) { player.seekBy(-seekStep) }
            }
            CircleButton(if (isPlaying) OwnTVIcon.PAUSE else OwnTVIcon.PLAY, size = 64, primary = true, modifier = Modifier.focusRequester(playFocus)) { player.togglePlayPause() }
            when {
                rewindMode && timeshifting -> CircleButton(OwnTVIcon.FORWARD, size = 44) { onForwardLive?.invoke() } // toward live
                !isLive && !rewindMode -> CircleButton(OwnTVIcon.FORWARD, size = 44) { player.seekBy(seekStep) }
            }
            // "Go to live" is no longer a transport button: it is the Go Live pill at the head of the
            // dock's left cluster, beside the timeline it acts on.
            if (nav.hasNext) CircleButton(OwnTVIcon.SKIP_NEXT, size = 44) { player.next() }
        }
    }
}

// ---------------- Bottom bar ----------------

@Composable
internal fun BottomBar(
    player: PlaybackEngine, isLive: Boolean, position: () -> Long, duration: Long,
    volume: Int, audioCount: Int, subCount: Int, zoomMode: ZoomMode, speedLabel: String,
    onScrubLive: ((Int) -> Unit)?, timeshiftOffset: () -> Int?, onGoToLive: (() -> Unit)?, onOpenJumpBack: (() -> Unit)?,
    liveProgrammes: List<LiveProgramme> = emptyList(),
    liveGaps: () -> List<LongRange> = { emptyList() },
    compatMode: Boolean?, onToggleCompatMode: (() -> Unit)?,
    vodOnExo: Boolean?, onToggleVodEngine: (() -> Unit)?,
    onInfo: (() -> Unit)? = null, infoOn: Boolean = false, onReport: (() -> Unit)? = null,
    favorite: Boolean = false, onToggleFavorite: (() -> Unit)? = null,
    onPreviousChannel: (() -> Unit)? = null,
    onOtherChannels: (() -> Unit)? = null, otherChannelsCount: Int = 0,
    hasSources: Boolean = false,
    onOpenDialog: (HudDialog) -> Unit, onPip: (() -> Unit)?, onAudioMode: (() -> Unit)?,
    onMultiview: (() -> Unit)? = null, onRecordThis: (() -> Unit)? = null, recordingThis: Boolean = false,
    /** Technical chips (engine, aspect, resolution, audio) displayed inside the right column header. */
    chips: List<String> = emptyList(),
    /** Reactive EPG Now/Next for live channels. */
    liveEpgFlow: StateFlow<EpgNowNext?>? = null,
    /** Archive EPG Now/Next when timeshifting. */
    archiveEpgFlow: StateFlow<EpgNowNext?>? = null,
    /** Archive wall-clock instant when timeshifting; null = live edge / VOD. */
    watchingWallMs: (() -> Long?)? = null,
    /** Next queued episode title for VOD. */
    nextUpTitle: String? = null,
    /** Given to whichever timeline is drawn, so Left/Right with the controls hidden can land on it. */
    seekFocus: FocusRequester? = null,
    onBack: () -> Unit, modifier: Modifier = Modifier,
) {
    // Changes only while rewound into the archive. The film position is read lower still, by
    // [VodTimeline], so the tool buttons do not redraw every second.
    val timeshiftOffsetSec = timeshiftOffset()
    // Only whether one runs: the countdown itself ticks every second, and this bar must not.
    val sleepLeft = org.koin.compose.koinInject<SleepTimer>().remainingMs.collectAsStateWithLifecycle()
    val sleepRunning by androidx.compose.runtime.remember { androidx.compose.runtime.derivedStateOf { sleepLeft.value != null } }

    // Metadata for the unified left & right columns
    val meta by player.currentMeta.collectAsStateWithLifecycle()
    val res by player.videoRes.collectAsStateWithLifecycle()
    val displayTitle = meta.title?.takeIf { it.isNotBlank() }
        ?: meta.episodeNumber?.let { stringResource(R.string.player_episode_number, it) }
        .orEmpty()
    val localizedSubtitle = meta.localizedSubtitle()
    val episode = meta.seasonNumber != null || meta.episodeNumber != null
    val vodSubtitle = if (isLive) {
        meta.subtitle
    } else {
        buildList {
            localizedSubtitle?.takeIf { it.isNotBlank() }?.let(::add)
            meta.seasonNumber?.let { add(stringResource(R.string.player_season_number, it)) }
            meta.year?.takeIf { it.isNotBlank() }?.let(::add)
        }.joinToString(stringResource(R.string.content_metadata_separator)).ifBlank { null }
    }
    val ultraHdBadge = !isLive && isUltraHd(res)
    val formatClock = rememberSystemTimeFormatter()
    var wallNow by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(15_000); wallNow = System.currentTimeMillis() } }
    val watchingMs = watchingWallMs?.invoke()
    val activeEpg = if (isLive) {
        val liveEpg = liveEpgFlow?.collectAsStateWithLifecycle()?.value
        val archEpg = archiveEpgFlow?.collectAsStateWithLifecycle()?.value
        if (watchingMs != null && archEpg != null) archEpg else liveEpg
    } else null
    val effectiveNowMs = watchingMs ?: wallNow

    Dock(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // ================= LEFT COLUMN: Identity + Media Controls =================
            Column(
                modifier = Modifier.weight(0.35f).padding(end = 14.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                // Identity header (Channel logo + name + LIVE badge + number, or VOD title/season)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (isLive) {
                        ChannelLogo(meta.logoUrl, displayTitle, size = 46)
                    }
                    Column(Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = if (isLive) displayTitle else (vodSubtitle ?: displayTitle),
                                style = tv.own.owntv.ui.theme.stageText(22, 700),
                                color = hudInk,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (isLive) {
                                LiveStateBadge(timeshiftOffsetSec)
                            }
                        }
                        val subLine = if (isLive) {
                            meta.subtitle?.takeIf { it.isNotBlank() }
                        } else {
                            val durMin = (duration / 60000)
                            if (durMin > 0) stringResource(R.string.player_duration_minutes, durMin) else null
                        }
                        if (!subLine.isNullOrBlank()) {
                            Spacer(Modifier.height(1.dp))
                            Text(
                                text = subLine,
                                style = tv.own.owntv.ui.theme.stageText(18, 500),
                                color = hudInk.copy(alpha = 0.58f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(hudInk.copy(alpha = 0.10f)))
                Spacer(Modifier.height(4.dp))

                // Media controls cluster (Volume, Speed, Subtitles, Audio, Favorite, Catchup, Sources…)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.fillMaxWidth().focusGroup(),
                ) {
                    PlayerControl.clusterFor(tv = true, cluster = ControlCluster.MEDIA).forEach { control ->
                        when (control) {
                            PlayerControl.GO_LIVE -> if (onGoToLive != null && onScrubLive != null) {
                                GoLivePill(enabled = (timeshiftOffsetSec ?: 0) > 1) { onGoToLive() }
                            }
                            PlayerControl.VOLUME ->
                                CtrlButton(volumeIcon(volume), label = stringResource(R.string.player_tool_volume)) { onOpenDialog(HudDialog.VOLUME) }
                            PlayerControl.SPEED ->
                                SpeedButton(label = speedLabel, active = speedLabel != stringResource(R.string.player_speed_normal_short), toolLabel = stringResource(R.string.player_tool_speed)) { onOpenDialog(HudDialog.SPEED) }
                            PlayerControl.SUBTITLES ->
                                CtrlButton(OwnTVIcon.SUBTITLE, badge = subCount.takeIf { it > 0 }, label = stringResource(R.string.player_tool_subtitles)) { onOpenDialog(HudDialog.SUBS) }
                            PlayerControl.AUDIO ->
                                CtrlButton(OwnTVIcon.AUDIO, badge = audioCount.takeIf { it > 1 }, label = stringResource(R.string.player_tool_audio)) { onOpenDialog(HudDialog.AUDIO) }
                            PlayerControl.FAVOURITE -> if (onToggleFavorite != null) {
                                CtrlButton(OwnTVIcon.FAVORITE, active = favorite, activeTint = OwnTVTheme.colors.favorite, label = stringResource(R.string.player_tool_favorite)) { onToggleFavorite() }
                            }
                            PlayerControl.CATCH_UP -> if (onOpenJumpBack != null) {
                                CtrlButton(OwnTVIcon.CATCHUP, label = stringResource(R.string.player_tool_catchup)) { onOpenJumpBack() }
                            }
                            PlayerControl.PREVIOUS_CHANNEL -> if (onPreviousChannel != null) {
                                CtrlButton(OwnTVIcon.HISTORY, label = stringResource(R.string.player_previous_channel)) { onPreviousChannel() }
                            }
                            PlayerControl.OTHER_CHANNELS -> if (onOtherChannels != null) {
                                CtrlButton(OwnTVIcon.LIST, label = stringResource(R.string.sports_other_channels_count, otherChannelsCount)) { onOtherChannels() }
                            }
                            PlayerControl.MATCH -> Unit
                            PlayerControl.SOURCES -> if (hasSources) {
                                CtrlButton(OwnTVIcon.PLAYLIST, label = stringResource(R.string.player_tool_sources)) { onOpenDialog(HudDialog.SOURCES) }
                            }
                            PlayerControl.BRIGHTNESS, PlayerControl.CHANNEL_LIST, PlayerControl.ENGINE,
                            PlayerControl.ASPECT, PlayerControl.QUALITY, PlayerControl.MINI_PLAYER, PlayerControl.AUDIO_ONLY,
                            PlayerControl.MULTIVIEW, PlayerControl.RECORD, PlayerControl.SLEEP_TIMER,
                            PlayerControl.INFO, PlayerControl.REPORT,
                            -> Unit
                        }
                    }
                }
            }

            // Vertical divider between left identity column and right programme/controls column
            Box(
                Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .padding(vertical = 2.dp)
                    .background(hudInk.copy(alpha = 0.14f)),
            )

            // ================= RIGHT COLUMN: Programme/Title + Tech Chips + Clock + Timeline + Next + Tools =================
            Column(
                modifier = Modifier.weight(0.65f).padding(start = 16.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                // Top row: Title & Time range (left) | Technical chips & Clock (right)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        val mainTitle = if (isLive) {
                            activeEpg?.now?.title?.takeIf { it.isNotBlank() } ?: displayTitle
                        } else {
                            displayTitle
                        }
                        Text(
                            text = mainTitle,
                            style = tv.own.owntv.ui.theme.stageText(22, 700),
                            color = hudInk,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val timeRangeText = if (isLive) {
                            activeEpg?.now?.let { entry ->
                                val range = stringResource(
                                    R.string.content_live_time_range,
                                    formatClock(entry.startMs),
                                    formatClock(entry.stopMs),
                                )
                                val remaining = ((entry.stopMs - effectiveNowMs) / 60_000L).toInt()
                                if (remaining in 1..600) {
                                    stringResource(R.string.content_live_time_remaining, range, remaining)
                                } else range
                            }
                        } else if (duration > 0L) {
                            val pos = position()
                            stringResource(
                                R.string.content_live_time_range,
                                formatTime(pos),
                                formatTime(duration),
                            )
                        } else null
                        val timeLeftText = if (!isLive && duration > 0L) {
                            val pos = position()
                            stringResource(R.string.player_time_remaining, formatTime((duration - pos).coerceAtLeast(0)))
                        } else null
                        if (!timeRangeText.isNullOrBlank()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = timeRangeText,
                                    style = tv.own.owntv.ui.theme.stageText(17, 500),
                                    color = hudInk.copy(alpha = 0.62f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (!timeLeftText.isNullOrBlank()) {
                                    Text(
                                        text = timeLeftText,
                                        style = tv.own.owntv.ui.theme.stageText(17, 500),
                                        color = hudInk.copy(alpha = 0.48f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }

                    // Right: Tech badge chips + Current clock time underneath
                    Column(horizontalAlignment = Alignment.End) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            if (ultraHdBadge) res?.let { UltraHdBadge(it) }
                            val displayChips = (if (ultraHdBadge) chips.filterNot { it == res } else chips).take(4)
                            displayChips.forEach { label ->
                                OverlayChip(label)
                            }
                        }
                        Spacer(Modifier.height(3.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (watchingMs != null) {
                                Text(
                                    text = formatClock(watchingMs),
                                    style = tv.own.owntv.ui.theme.stageText(18, 600),
                                    color = hudAccent,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            Text(
                                text = formatClock(wallNow),
                                style = tv.own.owntv.ui.theme.stageText(18, 500),
                                color = hudInk.copy(alpha = 0.72f),
                                maxLines = 1,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))

                // Middle row: Progress / Seek bar
                when {
                    onScrubLive != null -> {
                        LiveTimelineBar(
                            offsetSec = timeshiftOffsetSec ?: 0,
                            programmes = liveProgrammes,
                            liveEdgeMs = wallNow,
                            onScrub = onScrubLive,
                            focusRequester = seekFocus,
                            gaps = liveGaps,
                        )
                    }
                    !isLive && duration > 0L -> {
                        VodTimelineInline(player, position, duration, seekFocus)
                    }
                    isLive -> {
                        val entry = activeEpg?.now
                        val span = if (entry != null) (entry.stopMs - entry.startMs).toFloat() else 0f
                        val progress = if (entry != null && span > 0f) {
                            ((effectiveNowMs - entry.startMs) / span).coerceIn(0f, 1f)
                        } else 0f
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp)
                                .height(3.dp)
                                .clip(RoundedCornerShape(50))
                                .background(hudInk.copy(alpha = 0.18f)),
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth(if (span > 0f) progress else 1f)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(50))
                                    .background(if (span > 0f) hudInk.copy(alpha = 0.9f) else Color(0xFFDC3232).copy(alpha = 0.75f)),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))

                // Bottom row: Next programme / episode (left) | Utility tool buttons (right)
                Row(
                    modifier = Modifier.fillMaxWidth().focusGroup(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    val nextLabel = if (isLive) {
                        activeEpg?.next?.let { stringResource(if (watchingMs != null) R.string.content_archive_then else R.string.content_live_next) }
                    } else {
                        nextUpTitle?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.content_live_next) }
                    }
                    val nextTitle = if (isLive) activeEpg?.next?.title else nextUpTitle?.takeIf { it.isNotBlank() }
                    val nextTime = if (isLive) activeEpg?.next?.let { formatClock(it.startMs) } else null
                    val sep = stringResource(R.string.content_metadata_separator)
                    Row(
                        modifier = Modifier.weight(1f).padding(end = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (!nextLabel.isNullOrBlank() && !nextTitle.isNullOrBlank()) {
                            Text(
                                text = nextLabel.uppercase(),
                                style = tv.own.owntv.ui.theme.stageText(16, 700),
                                color = hudInk.copy(alpha = 0.45f),
                                maxLines = 1,
                            )
                            Text(
                                text = nextTitle,
                                style = tv.own.owntv.ui.theme.stageText(17, 500),
                                color = hudInk.copy(alpha = 0.72f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (!nextTime.isNullOrBlank()) {
                                Text(
                                    text = sep + nextTime,
                                    style = tv.own.owntv.ui.theme.stageText(16, 500),
                                    color = hudInk.copy(alpha = 0.50f),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        PlayerControl.clusterFor(tv = true, cluster = ControlCluster.TOOLS).forEach { control ->
                            when (control) {
                                PlayerControl.ENGINE -> {
                                    if (onToggleCompatMode != null) {
                                        EngineToggle(label = stringResource(if (compatMode == true) R.string.player_engine_mpv else R.string.player_engine_exo), active = compatMode == true, toolLabel = stringResource(R.string.player_tool_engine)) { onToggleCompatMode() }
                                    }
                                    if (onToggleVodEngine != null) {
                                        EngineToggle(label = stringResource(if (vodOnExo == true) R.string.player_engine_exo else R.string.player_engine_mpv), active = vodOnExo == true, toolLabel = stringResource(R.string.player_tool_engine)) { onToggleVodEngine() }
                                    }
                                }
                                PlayerControl.ASPECT ->
                                    CtrlButton(
                                        OwnTVIcon.ASPECT,
                                        active = zoomMode != ZoomMode.FIT,
                                        label = stringResource(R.string.player_tool_aspect),
                                        value = stringResource(zoomMode.labelRes),
                                        onLongClick = { onOpenDialog(HudDialog.ZOOM) },
                                    ) { player.setZoomModeByUser(ZoomMode.entries[(zoomMode.ordinal + 1) % ZoomMode.entries.size]) }
                                PlayerControl.QUALITY -> {
                                    val qualities by player.videoQualities.collectAsStateWithLifecycle()
                                    val pick by player.videoQualityPick.collectAsStateWithLifecycle()
                                    if (qualities.isNotEmpty()) {
                                        CtrlButton(OwnTVIcon.VIDEO, active = pick != null, label = stringResource(R.string.player_tool_quality)) { onOpenDialog(HudDialog.QUALITY) }
                                    }
                                }
                                PlayerControl.MINI_PLAYER -> if (onPip != null) {
                                    CtrlButton(OwnTVIcon.PIP, label = stringResource(R.string.player_tool_mini)) { onPip() }
                                }
                                PlayerControl.AUDIO_ONLY -> if (onAudioMode != null) {
                                    CtrlButton(OwnTVIcon.HEADPHONES, label = stringResource(R.string.player_tool_audio_only)) { onAudioMode() }
                                }
                                PlayerControl.MULTIVIEW -> if (onMultiview != null) {
                                    CtrlButton(OwnTVIcon.LIST_GRID, label = stringResource(R.string.multiview_button)) { onMultiview() }
                                }
                                PlayerControl.RECORD -> if (onRecordThis != null) {
                                    CtrlButton(
                                        OwnTVIcon.LIVE_TV,
                                        active = recordingThis,
                                        activeTint = androidx.compose.ui.graphics.Color(0xFFEF4444),
                                        label = stringResource(
                                            if (recordingThis) R.string.recording_stop else R.string.recording_record,
                                        ),
                                    ) { onRecordThis() }
                                }
                                PlayerControl.SLEEP_TIMER ->
                                    CtrlButton(OwnTVIcon.BEDTIME, active = sleepRunning, label = stringResource(R.string.player_sleep_timer)) { onOpenDialog(HudDialog.SLEEP_TIMER) }
                                PlayerControl.INFO -> if (onInfo != null) {
                                    CtrlButton(OwnTVIcon.INFO, active = infoOn, label = stringResource(R.string.player_tool_info)) { onInfo() }
                                }
                                PlayerControl.REPORT -> if (infoOn && onReport != null) {
                                    CtrlButton(OwnTVIcon.SHARE, label = stringResource(R.string.player_tool_report)) { onReport() }
                                }
                                PlayerControl.GO_LIVE, PlayerControl.VOLUME, PlayerControl.BRIGHTNESS,
                                PlayerControl.SPEED, PlayerControl.SUBTITLES, PlayerControl.AUDIO,
                                PlayerControl.FAVOURITE, PlayerControl.CATCH_UP, PlayerControl.PREVIOUS_CHANNEL,
                                PlayerControl.OTHER_CHANNELS, PlayerControl.MATCH, PlayerControl.SOURCES, PlayerControl.CHANNEL_LIST,
                                -> Unit
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OverlayChip(label: String) {
    Text(
        text = label,
        style = tv.own.owntv.ui.theme.stageText(15, 600),
        color = hudInk.copy(alpha = 0.78f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(hudInk.copy(alpha = 0.08f))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

@Composable
private fun VodTimelineInline(player: PlaybackEngine, position: () -> Long, duration: Long, seekFocus: FocusRequester?) {
    val seekStep by player.seekStepMs.collectAsStateWithLifecycle()
    val buffered by player.bufferedMs.collectAsStateWithLifecycle()
    val pos = position()
    SeekBar(positionMs = pos, durationMs = duration, bufferedMs = buffered, stepMs = seekStep, onSeek = { player.seekBy(it) }, focusRequester = seekFocus)
}

private fun volumeIcon(volume: Int): OwnTVIcon = when {
    volume == 0 -> OwnTVIcon.VOLUME_MUTE
    volume < 50 -> OwnTVIcon.VOLUME_LOW
    else -> OwnTVIcon.VOLUME_HIGH
}

/** A film's seek bar and its two time caps — the only part of the dock that needs the position, so the
 *  only part that recomposes as it ticks. */
@Composable
private fun VodTimeline(player: PlaybackEngine, position: () -> Long, duration: Long, seekFocus: FocusRequester?) {
    val seekStep by player.seekStepMs.collectAsStateWithLifecycle() // Settings -> Seek step
    val buffered by player.bufferedMs.collectAsStateWithLifecycle()
    val pos = position()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TimeCap(formatTime(pos), Alignment.Start)
        Spacer(Modifier.width(12.dp))
        Box(Modifier.weight(1f)) {
            SeekBar(positionMs = pos, durationMs = duration, bufferedMs = buffered, stepMs = seekStep, onSeek = { player.seekBy(it) }, focusRequester = seekFocus)
        }
        Spacer(Modifier.width(12.dp))
        TimeCap(stringResource(R.string.player_time_remaining, formatTime((duration - pos).coerceAtLeast(0))), Alignment.End)
    }
}

/** Next-episode countdown card: "Next episode in Ns" + title, with Play now / Cancel. Play now advances
 *  immediately; Cancel suppresses the automatic advance for the current item. [seconds] is read inside,
 *  so the countdown redraws this card rather than the whole HUD. */
@Composable
internal fun NextEpisodeCard(
    seconds: () -> Int,
    title: String,
    playFocus: FocusRequester,
    onPlayNow: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .widthIn(max = 360.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(hudShade(0.82f))
            .padding(horizontal = 18.dp, vertical = 14.dp),
    ) {
        Text(
            stringResource(R.string.player_next_episode, seconds()),
            style = tv.own.owntv.ui.theme.stageText(25, 600),
            color = hudAccent,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            title,
            style = tv.own.owntv.ui.theme.stageText(25, 500),
            color = hudInk,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            tv.own.owntv.ui.stage.StageButton(
                stringResource(R.string.player_play_now),
                onClick = onPlayNow,
                modifier = Modifier.focusRequester(playFocus),
                icon = OwnTVIcon.PLAY,
                tinted = true,
            )
            tv.own.owntv.ui.stage.StageButton(
                stringResource(R.string.common_cancel),
                onClick = onCancel,
                icon = OwnTVIcon.CLOSE,
            )
        }
    }
}
