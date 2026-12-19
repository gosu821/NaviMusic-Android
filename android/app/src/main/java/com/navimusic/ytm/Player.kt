package com.navimusic.ytm

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

/**
 * The full player, pulled up from the mini player, laid out like YT Music's (cover, then
 * Up next and Lyrics as tabs) and drawn like ytm-rs's now playing: the cover blurred over
 * the whole screen behind it, a soft glow under the cover, ytm-rs's karaoke lyrics.
 */
@Composable
fun PlayerPage() {
    val s = Store.now ?: return
    var panel by remember { mutableStateOf(0) }   // 0 cover, 1 up next, 2 lyrics
    Box(Modifier.fillMaxSize().background(Palette.bg).clickable(enabled = false) {}) {
        // ytm-rs's full-bleed backdrop: the cover, blurred, dimmed towards the bottom.
        AsyncImage(
            s.art(226), null, Modifier.fillMaxSize().blur(80.dp), contentScale = ContentScale.Crop, alpha = 0.6f,
        )
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x66000000), Color(0x99000000), Color(0xE6000000)))))
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { if (panel != 0) panel = 0 else Nav.playerOpen = false }) {
                    Icon(Icons.Filled.KeyboardArrowDown, "Thu nhỏ", modifier = Modifier.size(30.dp))
                }
                Spacer(Modifier.weight(1f))
                var menu by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Thêm") }
                    SongMenu(s, menu) { menu = false }
                }
            }
            if (panel != 0) {
                // Lyrics and Up next: the song in a row on top, as YT Music has it.
                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Cover(s.art(), 44.dp, corner = 6.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(s.title, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(s.artist, color = Palette.dim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    LikeButton(s)
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (panel) {
                    1 -> UpNext()
                    2 -> LyricsView()
                    else -> Box(Modifier.fillMaxSize().padding(horizontal = 28.dp), contentAlignment = Alignment.Center) {
                        AsyncImage(
                            s.art(720), null,
                            Modifier.fillMaxWidth().aspectRatio(1f)
                                .shadow(32.dp, RoundedCornerShape(10.dp), ambientColor = Color.White.copy(alpha = 0.25f), spotColor = Color.Black)
                                .clip(RoundedCornerShape(10.dp)).background(Palette.raised),
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
            }
            Controls(s, compact = panel != 0)
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                PanelTab("Tiếp theo", panel == 1) { panel = if (panel == 1) 0 else 1 }
                PanelTab("Lời bài hát", panel == 2) { panel = if (panel == 2) 0 else 2 }
            }
        }
    }
}

@Composable
private fun LikeButton(s: Song) {
    IconButton(onClick = { Store.like(s) }) {
        val liked = s.id in Store.liked
        Icon(if (liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, "Thích", tint = if (liked) Palette.accent else Palette.text)
    }
}

@Composable
private fun PanelTab(text: String, on: Boolean, onClick: () -> Unit) {
    Text(
        text.uppercase(), fontSize = 13.sp, fontWeight = FontWeight.Bold,
        color = if (on) Palette.text else Palette.dim,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 12.dp),
    )
}

@Composable
private fun Controls(s: Song, compact: Boolean) {
    var drag by remember { mutableStateOf<Float?>(null) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
        if (!compact) Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(s.title, fontWeight = FontWeight.Bold, fontSize = 21.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    s.artist, color = Palette.dim, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable {
                        s.artists.firstOrNull { it.second != null }?.second?.let { Nav.go(Screen.ArtistPage(it)) }
                    },
                )
            }
            LikeButton(s)
        }
        val dur = Store.duration.coerceAtLeast(1)
        val pos = drag ?: (Store.position.toFloat() / dur).coerceIn(0f, 1f)
        Slider(
            value = pos,
            onValueChange = { drag = it },
            onValueChangeFinished = { drag?.let { Store.seek((it * dur).toLong()) }; drag = null },
            colors = SliderDefaults.colors(thumbColor = Palette.text, activeTrackColor = Palette.text, inactiveTrackColor = Palette.faint),
        )
        Row(Modifier.fillMaxWidth()) {
            Text(fmtTime((pos * dur).toLong()), color = Palette.dim, fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            Text(if (Store.duration > 0) fmtTime(Store.duration) else "--:--", color = Palette.dim, fontSize = 12.sp)
        }
        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { Core.cmd("shuffle") }) { Icon(Icons.Filled.Shuffle, "Trộn bài") }
            IconButton(onClick = { Store.prev() }) { Icon(Icons.Filled.SkipPrevious, "Bài trước", modifier = Modifier.size(38.dp)) }
            Box(
                Modifier.size(72.dp).clip(CircleShape).background(Palette.text).clickable { Store.toggle() },
                contentAlignment = Alignment.Center,
            ) {
                if (Store.loading && !Store.playing) {
                    CircularProgressIndicator(color = Color.Black, strokeWidth = 3.dp, modifier = Modifier.size(32.dp))
                } else {
                    Icon(
                        if (Store.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Phát/Tạm dừng",
                        tint = Color.Black, modifier = Modifier.size(42.dp),
                    )
                }
            }
            IconButton(onClick = { Store.next() }) { Icon(Icons.Filled.SkipNext, "Bài tiếp", modifier = Modifier.size(38.dp)) }
            IconButton(onClick = { Core.cmd("repeat", "mode" to (Store.repeat + 1) % 3) }) {
                Icon(
                    if (Store.repeat == 2) Icons.Filled.RepeatOne else Icons.Filled.Repeat, "Lặp lại",
                    tint = if (Store.repeat == 0) Palette.dim else Palette.text,
                )
            }
        }
    }
}

@Composable
private fun UpNext() {
    val list = rememberLazyListState()
    LaunchedEffect(Unit) { if (Store.index > 0) list.scrollToItem(Store.index) }
    LazyColumn(state = list, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
        itemsIndexed(Store.queue) { i, t ->
            SongRow(t, Store.queue, i, playing = i == Store.index) { Core.cmd("playAt", "index" to i) }
        }
    }
}

@Composable
private fun LyricsView() {
    val now = Store.now
    if (now == null || Store.lyricsFor != now.id) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Loading() }
        return
    }
    val lines = Store.lyrics
    when {
        lines.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Empty("Chưa có lời cho bài này") }
        Store.lyricsSync == "None" -> PlainLyrics(lines, Store.lyricsWriters)
        else -> key(now.id) { Karaoke(lines, Store.lyricsSync, Store.lyricsWriters) }
    }
}
