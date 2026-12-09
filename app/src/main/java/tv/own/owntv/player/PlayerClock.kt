package tv.own.owntv.player

import tv.own.owntv.ui.theme.hudShade
import tv.own.owntv.ui.theme.hudInk
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import tv.own.owntv.R
import tv.own.owntv.ui.format.rememberBestDateFormatter
import tv.own.owntv.ui.format.rememberSystemTimeFormatter

@Composable
internal fun PlayerClock(watchingMs: Long?, modifier: Modifier = Modifier) {
    val formatTime = rememberSystemTimeFormatter()
    val formatDate = rememberBestDateFormatter("EEEdMMM")
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(10_000); nowMs = System.currentTimeMillis() } }

    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(hudShade(0.38f))
            .border(1.dp, hudInk.copy(alpha = 0.10f), RoundedCornerShape(50))
            .padding(horizontal = 18.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (watchingMs != null) {
            ClockRow(
                label = stringResource(R.string.content_clock_programme),
                time = formatTime(watchingMs),
                date = formatDate(watchingMs),
                labelColor = tv.own.owntv.ui.theme.stageAccent.accent,
                timeColor = tv.own.owntv.ui.theme.stageAccent.accent,
                dateColor = tv.own.owntv.ui.theme.stageAccent.accent.copy(alpha = 0.7f),
            )
            Box(Modifier.height(18.dp).width(1.dp).background(hudInk.copy(alpha = 0.18f)))
        }
        ClockRow(
            label = stringResource(R.string.content_clock_current),
            time = formatTime(nowMs),
            date = formatDate(nowMs),
            labelColor = hudInk.copy(alpha = 0.45f),
            timeColor = hudInk,
            dateColor = hudInk.copy(alpha = 0.55f),
        )
    }
}

@Composable
private fun ClockRow(
    label: String,
    time: String,
    date: String,
    labelColor: Color,
    timeColor: Color,
    dateColor: Color,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            label.uppercase(),
            style = tv.own.owntv.ui.theme.stageText(18, 500).copy(letterSpacing = 1.0.sp),
            color = labelColor,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            time,
            style = tv.own.owntv.ui.theme.stageText(26, 600),
            color = timeColor,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Box(
            Modifier
                .size(3.dp)
                .clip(CircleShape)
                .background(dateColor.copy(alpha = 0.6f))
        )
        Text(
            date.uppercase(),
            style = tv.own.owntv.ui.theme.stageText(18, 500).copy(letterSpacing = 0.8.sp),
            color = dateColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
