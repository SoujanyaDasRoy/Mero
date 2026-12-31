package com.mero.ui.friends

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mero.ui.components.prismEdge
import com.mero.data.friends.Together

/** Circle and letter. Soft enough for the dark theme, with letters dark enough to read on either. */
private val FRIEND_COLOURS = listOf(
    Color(0xFFFFB59D) to Color(0xFF4A1B0C),
    Color(0xFFA6D3A0) to Color(0xFF173404),
    Color(0xFFEDB4E8) to Color(0xFF4A1B4A),
    Color(0xFFA8C7FA) to Color(0xFF0A305F),
    Color(0xFFF2CF7E) to Color(0xFF3F2E00),
    Color(0xFF8ED8D0) to Color(0xFF00382F),
    Color(0xFFFFB1C8) to Color(0xFF5E1133),
    Color(0xFFD0BCFF) to Color(0xFF381E72),
)

/** A friend's initial in their own colour, the same everywhere: there are no profile pictures. Without an [id], it is you. */
@Composable
fun Avatar(name: String, id: Long?, size: Int, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val (back, letter) = if (id == null) scheme.primaryContainer to scheme.onPrimaryContainer else FRIEND_COLOURS[Math.floorMod(id, FRIEND_COLOURS.size)]
    Box(modifier.size(size.dp).clip(CircleShape).background(back), contentAlignment = Alignment.Center) {
        Text(name.trim().take(1).uppercase(), fontWeight = FontWeight.Bold, fontSize = (size * 0.42).sp, lineHeight = (size * 0.5).sp, color = letter)
    }
}

/** A few people overlapping, each with a rim in the colour [behind] them. */
@Composable
fun Avatars(people: List<Pair<String, Long?>>, size: Int, behind: Color, modifier: Modifier = Modifier) = Row(modifier, horizontalArrangement = Arrangement.spacedBy((-size / 3).dp)) {
    people.take(4).forEach { (name, id) -> Box(Modifier.clip(CircleShape).background(behind).padding(2.dp)) { Avatar(name, id, size - 4) } }
}

/** Whom you listen with. Tapped, it opens the Listening together sheet. */
@Composable
fun TogetherPill(with: Together, label: String, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(24.dp)
    Row(
        modifier.height(44.dp).clip(shape).background(scheme.primaryContainer).prismEdge(shape)
            .clickable(onClickLabel = "Open Listening together", onClick = onOpen).padding(start = 8.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Avatars(with.people.take(3).map { it.name to it.id }, 30, scheme.primaryContainer)
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = scheme.onPrimaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
