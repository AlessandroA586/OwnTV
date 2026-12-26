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
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import tv.own.owntv.ui.format.rememberSystemTimeFormatter
import tv.own.owntv.ui.theme.OwnTVTheme
import tv.own.owntv.ui.theme.animationsOn

// ---------------- Top bar (Minimalist back button only) ----------------

@Composable
internal fun TopBar(
    player: PlaybackEngine, isLive: Boolean, chips: List<String>, duration: Long,
    onBack: () -> Unit, modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    centre: (@Composable () -> Unit)? = null,
    below: (@Composable () -> Unit)? = null,
    liveBadge: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircleButton(OwnTVIcon.BACK, size = 40, onClick = onBack)
        Spacer(Modifier.weight(1f))
        if (trailing != null) {
            trailing()
        }
    }
}

/** The channel logo tile, falling back to the first letters of the channel name. */
@Composable
internal fun ChannelLogo(logoUrl: String?, title: String?, size: Int, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF004F46)),
        contentAlignment = Alignment.Center,
    ) {
        if (!logoUrl.isNullOrBlank()) AsyncImage(model = logoUrl, contentDescription = null, modifier = Modifier.fillMaxSize())
        else Text((title ?: "?").take(3).uppercase(), style = tv.own.owntv.ui.theme.stageText(18, 700), color = Color(0xFF6FF8E4), fontWeight = FontWeight.Bold)
    }
}

/** The player's channel OSD: channel logo beside its name and number. */
@Composable
internal fun ChannelOsdCard(
    title: String?,
    subtitle: String?,
    logoUrl: String?,
    modifier: Modifier = Modifier,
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
    val meta by player.currentMeta.collectAsStateWithLifecycle()
    val displayTitle = meta.title?.takeIf { it.isNotBlank() }
        ?: meta.episodeNumber?.let { stringResource(R.string.player_episode_number, it) }
        ?: ""
    ChannelOsdCard(title = displayTitle, subtitle = meta.localizedSubtitle(), logoUrl = meta.logoUrl, modifier = modifier, guide = guide)
}

@Composable
internal fun ChannelNumberCard(digits: String, error: String? = null, modifier: Modifier = Modifier) {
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
    val accent = hudAccent
    LaunchedEffect(digits, error) {
        if (error != null) { countdown.snapTo(0f); return@LaunchedEffect }
        countdown.snapTo(1f)
        countdown.animateTo(0f, tween(DIRECT_TUNE_TIMEOUT_MS.toInt(), easing = LinearEasing))
    }
    val track = hudInk.copy(alpha = 0.08f)
    Column(
        modifier.widthIn(min = 148.dp, max = 340.dp).clip(RoundedCornerShape(14.dp)).background(hudShade(0.55f))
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
    val seekStep by player.seekStepMs.collectAsStateWithLifecycle()
    val rewindMode = onRewindLive != null
    val timeshiftOffsetSec = timeshiftOffset()
    val timeshifting = timeshiftOffsetSec != null
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        if (timeshifting) {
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
                rewindMode -> CircleButton(OwnTVIcon.REWIND, size = 44) { onRewindLive() }
                !isLive -> CircleButton(OwnTVIcon.REWIND, size = 44) { player.seekBy(-seekStep) }
            }
            CircleButton(if (isPlaying) OwnTVIcon.PAUSE else OwnTVIcon.PLAY, size = 64, primary = true, modifier = Modifier.focusRequester(playFocus)) { player.togglePlayPause() }
            when {
                rewindMode && timeshifting -> CircleButton(OwnTVIcon.FORWARD, size = 44) { onForwardLive?.invoke() }
                !isLive && !rewindMode -> CircleButton(OwnTVIcon.FORWARD, size = 44) { player.seekBy(seekStep) }
            }
            if (nav.hasNext) CircleButton(OwnTVIcon.SKIP_NEXT, size = 44) { player.next() }
        }
    }
}

// ---------------- Bottom bar (3-Column Floating Card Design) ----------------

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
    seekFocus: FocusRequester? = null,
    chips: List<String> = emptyList(),
    watchingWallMs: Long? = null,
    onBack: () -> Unit, modifier: Modifier = Modifier,
) {
    val meta by player.currentMeta.collectAsStateWithLifecycle()
    val displayTitle = meta.title?.takeIf { it.isNotBlank() }
        ?: meta.episodeNumber?.let { stringResource(R.string.player_episode_number, it) }
        ?: ""
    val timeshiftOffsetSec = timeshiftOffset()
    val sleepLeft = org.koin.compose.koinInject<SleepTimer>().remainingMs.collectAsStateWithLifecycle()
    val sleepRunning by remember { androidx.compose.runtime.derivedStateOf { sleepLeft.value != null } }
    val clock = rememberSystemTimeFormatter()
    val nowMs = watchingWallMs ?: System.currentTimeMillis()
    val currentProg = remember(liveProgrammes, nowMs / 60_000L) {
        if (isLive) liveProgrammes.firstOrNull { nowMs in it.startMs..it.endMs } else null
    }
    val nextProg = remember(liveProgrammes, currentProg) {
        if (isLive && currentProg != null) {
            liveProgrammes.firstOrNull { it.startMs >= currentProg.endMs }
        } else null
    }
    val nextUpTitle by player.nextUpTitle.collectAsStateWithLifecycle()

    Dock(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 18.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // ================= COLUMNA IZQUIERDA (Identidad + Controles multimedia) =================
            Column(
                modifier = Modifier.weight(0.30f).padding(end = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ChannelLogo(meta.logoUrl, displayTitle, size = 42)
                    Column(Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                displayTitle,
                                style = tv.own.owntv.ui.theme.stageText(22, 700),
                                color = hudInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (isLive) LiveStateBadge(timeshiftOffsetSec)
                        }
                        val subLine = if (isLive) {
                            meta.subtitle?.takeIf { it.isNotBlank() }
                        } else {
                            meta.year?.takeIf { it.isNotBlank() } ?: meta.localizedSubtitle()
                        }
                        subLine?.let {
                            Text(
                                it,
                                style = tv.own.owntv.ui.theme.stageText(16, 500),
                                color = hudInk.copy(alpha = 0.55f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.focusGroup(),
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
                            PlayerControl.SOURCES -> if (hasSources) {
                                CtrlButton(OwnTVIcon.PLAYLIST, label = stringResource(R.string.player_tool_sources)) { onOpenDialog(HudDialog.SOURCES) }
                            }
                            else -> Unit
                        }
                    }
                }
            }

            // Divisor vertical 1
            Box(Modifier.fillMaxHeight().padding(vertical = 4.dp).width(1.dp).background(hudInk.copy(alpha = 0.14f)))

            // ================= COLUMNA CENTRAL (Programa / Barra de progreso / Siguiente) =================
            Column(
                modifier = Modifier.weight(0.40f).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (isLive) {
                    val progTitle = currentProg?.title?.takeIf { it.isNotBlank() } ?: displayTitle
                    Text(
                        progTitle.uppercase(),
                        style = tv.own.owntv.ui.theme.stageText(20, 700),
                        color = hudInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (currentProg != null) {
                        val remMin = ((currentProg.endMs - nowMs) / 60_000L).coerceAtLeast(0L)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(clock(currentProg.startMs), style = tv.own.owntv.ui.theme.stageText(15, 500), color = hudInk.copy(alpha = 0.6f), maxLines = 1)
                            Text(clock(currentProg.endMs), style = tv.own.owntv.ui.theme.stageText(15, 500), color = hudInk.copy(alpha = 0.6f), maxLines = 1)
                            Text(stringResource(R.string.player_duration_minutes, remMin), style = tv.own.owntv.ui.theme.stageText(15, 500), color = hudInk.copy(alpha = 0.6f), maxLines = 1)
                        }
                    }
                    when {
                        onScrubLive != null -> LiveTimelineBar(
                            offsetSec = timeshiftOffsetSec ?: 0,
                            programmes = liveProgrammes,
                            liveEdgeMs = System.currentTimeMillis(),
                            onScrub = onScrubLive,
                            focusRequester = seekFocus,
                            gaps = liveGaps,
                        )
                        currentProg != null -> {
                            val total = (currentProg.endMs - currentProg.startMs).coerceAtLeast(1L)
                            val frac = ((nowMs - currentProg.startMs).toFloat() / total.toFloat()).coerceIn(0f, 1f)
                            Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)).background(hudInk.copy(alpha = 0.22f))) {
                                Box(Modifier.fillMaxWidth(frac).fillMaxHeight().clip(RoundedCornerShape(50)).background(hudInk))
                            }
                        }
                        else -> {
                            Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)).background(hudInk.copy(alpha = 0.22f)))
                        }
                    }
                    if (nextProg != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                nextProg.title.uppercase(),
                                style = tv.own.owntv.ui.theme.stageText(14, 500),
                                color = hudInk.copy(alpha = 0.55f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Text(
                                clock(nextProg.startMs),
                                style = tv.own.owntv.ui.theme.stageText(14, 500),
                                color = hudInk.copy(alpha = 0.55f),
                                maxLines = 1,
                            )
                        }
                    }
                } else {
                    val vodTitle = buildList {
                        meta.seasonNumber?.let { add(stringResource(R.string.player_season_number, it)) }
                        meta.episodeNumber?.let { add(stringResource(R.string.player_episode_number, it)) }
                    }.joinToString(stringResource(R.string.content_metadata_separator)).ifBlank { displayTitle }
                    Text(
                        vodTitle.uppercase(),
                        style = tv.own.owntv.ui.theme.stageText(20, 700),
                        color = hudInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (duration > 0) {
                        VodTimeline(player, position, duration, seekFocus)
                    }
                    nextUpTitle?.takeIf { it.isNotBlank() }?.let {
                        Text(
                            it.uppercase(),
                            style = tv.own.owntv.ui.theme.stageText(14, 500),
                            color = hudInk.copy(alpha = 0.55f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Divisor vertical 2
            Box(Modifier.fillMaxHeight().padding(vertical = 4.dp).width(1.dp).background(hudInk.copy(alpha = 0.14f)))

            // ================= COLUMNA DERECHA (Chips técnicos + Hora + Herramientas) =================
            Column(
                modifier = Modifier.weight(0.30f).padding(start = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.End,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        chips.take(4).forEach { chip ->
                            Box(
                                modifier = Modifier
                                    .border(1.dp, hudInk.copy(alpha = 0.25f), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    chip,
                                    style = tv.own.owntv.ui.theme.stageText(13, 600),
                                    color = hudInk.copy(alpha = 0.8f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        clock(nowMs),
                        style = tv.own.owntv.ui.theme.stageText(16, 600),
                        color = hudInk.copy(alpha = 0.9f),
                        maxLines = 1,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.focusGroup(),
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
                                    activeTint = Color(0xFFEF4444),
                                    label = stringResource(if (recordingThis) R.string.recording_stop else R.string.recording_record),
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
                            else -> Unit
                        }
                    }
                }
            }
        }
    }
}

private fun volumeIcon(volume: Int): OwnTVIcon = when {
    volume == 0 -> OwnTVIcon.VOLUME_MUTE
    volume < 50 -> OwnTVIcon.VOLUME_LOW
    else -> OwnTVIcon.VOLUME_HIGH
}

@Composable
private fun VodTimeline(player: PlaybackEngine, position: () -> Long, duration: Long, seekFocus: FocusRequester?) {
    val seekStep by player.seekStepMs.collectAsStateWithLifecycle()
    val buffered by player.bufferedMs.collectAsStateWithLifecycle()
    val pos = position()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TimeCap(formatTime(pos), Alignment.Start)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            SeekBar(positionMs = pos, durationMs = duration, bufferedMs = buffered, stepMs = seekStep, onSeek = { player.seekBy(it) }, focusRequester = seekFocus)
        }
        Spacer(Modifier.width(8.dp))
        TimeCap(stringResource(R.string.player_time_remaining, formatTime((duration - pos).coerceAtLeast(0))), Alignment.End)
    }
}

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
            overflow = TextOverflow.Ellipsis,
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
