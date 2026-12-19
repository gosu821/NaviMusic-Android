package com.navimusic.ytm

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

@Composable
fun Cover(url: String, size: Dp, round: Boolean = false, corner: Dp = 4.dp) {
    AsyncImage(
        url, null,
        Modifier.size(size).clip(if (round) CircleShape else RoundedCornerShape(corner)).background(Palette.raised),
        contentScale = ContentScale.Crop,
    )
}

@Composable
fun SectionTitle(text: String, sub: String? = null) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 22.dp, bottom = 10.dp)) {
        if (!sub.isNullOrEmpty()) Text(sub.uppercase(), color = Palette.dim, fontSize = 12.sp)
        Text(text, fontWeight = FontWeight.Bold, fontSize = 21.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun Loading() {
    Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = Palette.text, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
    }
}

@Composable
fun Empty(text: String) {
    Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
        Text(text, color = Palette.dim)
    }
}

/** A song row: cover, title, artist, and its menu. Tapping plays `list` from it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SongRow(s: Song, list: List<Song>, i: Int, number: Int? = null, playing: Boolean = false, onTap: (() -> Unit)? = null) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth()
            .combinedClickable(onClick = { onTap?.invoke() ?: Store.play(list, i) }, onLongClick = { menu = true })
            .padding(start = 16.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (number != null) {
            Text("$number", color = Palette.dim, fontSize = 14.sp, modifier = Modifier.width(28.dp))
        } else {
            Cover(s.art(), 48.dp)
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                s.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp,
                color = if (playing) Palette.accent else Palette.text,
            )
            val dur = if (s.duration > 0) " • " + fmtTime(s.duration * 1000L) else ""
            Text(s.artist + dur, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, color = Palette.dim)
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Thêm", tint = Palette.dim) }
            SongMenu(s, menu) { menu = false }
        }
    }
}

@Composable
fun SongMenu(s: Song, open: Boolean, close: () -> Unit) {
    DropdownMenu(expanded = open, onDismissRequest = close) {
        DropdownMenuItem(text = { Text("Bắt đầu radio") }, onClick = { close(); Store.radio(s) })
        DropdownMenuItem(text = { Text("Phát tiếp theo") }, onClick = { close(); Store.addNext(s) })
        DropdownMenuItem(text = { Text("Thêm vào hàng chờ") }, onClick = { close(); Store.enqueue(s) })
        DropdownMenuItem(
            text = { Text(if (s.id in Store.liked) "Bỏ thích" else "Thích") },
            onClick = { close(); Store.like(s) },
        )
        s.artists.firstOrNull { it.second != null }?.let { a ->
            DropdownMenuItem(text = { Text("Đi tới nghệ sĩ") }, onClick = { close(); Nav.go(Screen.ArtistPage(a.second!!)) })
        }
        s.album?.second?.let { id ->
            DropdownMenuItem(text = { Text("Đi tới album") }, onClick = { close(); Nav.go(Screen.Album(id, true)) })
        }
    }
}

/** A tile in a row: a square cover (round for an artist) and two lines. */
@Composable
fun TileCard(t: Tile, width: Dp = 150.dp) {
    Column(Modifier.width(width).clickable { Nav.open(t) }) {
        AsyncImage(
            t.art(), null,
            Modifier.fillMaxWidth().aspectRatio(1f)
                .clip(if (t.round) CircleShape else RoundedCornerShape(6.dp)).background(Palette.raised),
            contentScale = ContentScale.Crop,
        )
        Spacer(Modifier.height(8.dp))
        Text(t.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        if (t.subtitle.isNotEmpty()) {
            Text(t.subtitle, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = Palette.dim)
        }
    }
}

@Composable
fun TileRow(tiles: List<Tile>) {
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp)) {
        items(tiles) { TileCard(it) }
    }
}

/** Songs in columns of four, side by side (Quick picks). */
@Composable
fun SongGrid(songs: List<Song>) {
    val rows = minOf(4, songs.size).coerceAtLeast(1)
    LazyHorizontalGrid(
        rows = GridCells.Fixed(rows),
        modifier = Modifier.fillMaxWidth().height((60 * rows).dp),
    ) {
        items(songs.size) { i ->
            Box(Modifier.width(320.dp)) { SongRow(songs[i], songs, i) }
        }
    }
}

fun LazyListScope.shelf(s: Shelf) {
    if (s.tiles.isEmpty() && s.songs.isEmpty()) return
    item { SectionTitle(s.title, s.strapline) }
    item {
        if (s.tiles.isNotEmpty()) TileRow(s.tiles) else SongGrid(s.songs)
    }
}

@Composable
fun Chip(text: String, selected: Boolean, color: Color? = null, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(8.dp))
            .background(if (selected) Palette.text else color ?: Palette.raised)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(text, color = if (selected) Color.Black else Palette.text, fontSize = 14.sp)
    }
}

@Composable
fun FullBox(content: @Composable () -> Unit) = Box(Modifier.fillMaxSize()) { content() }
