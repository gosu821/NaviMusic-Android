@file:OptIn(ExperimentalMaterial3Api::class)

package com.navimusic.ytm

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

/** Where the app is: a tab, and the pages opened on top of it. */
sealed class Screen {
    object Home : Screen()
    object Explore : Screen()
    object Library : Screen()
    object Esp : Screen()
    object Search : Screen()
    object Settings : Screen()
    data class Album(val id: String, val album: Boolean) : Screen()
    data class ArtistPage(val id: String) : Screen()
    data class Mood(val params: String, val title: String) : Screen()
}

object Nav {
    var tab by mutableStateOf<Screen>(Screen.Home)
    val stack = mutableStateListOf<Screen>()
    var playerOpen by mutableStateOf(false)

    val top: Screen get() = stack.lastOrNull() ?: tab

    fun go(s: Screen) {
        load(s)
        stack.add(s)
        playerOpen = false
    }

    /** Ask the engine for a page's content (again, when going back to it). */
    private fun load(s: Screen) {
        Store.loadFailed = false
        when (s) {
            is Screen.Album -> Core.cmd(if (s.album) "album" else "playlist", "id" to s.id).also { Store.collection = null }
            is Screen.ArtistPage -> Core.cmd("artist", "id" to s.id).also { Store.artist = null }
            is Screen.Mood -> Core.cmd("mood", "params" to s.params).also { Store.mood = null }
            else -> {}
        }
    }

    fun switchTo(s: Screen) {
        stack.clear()
        tab = s
        playerOpen = false
    }

    /** Back: the player, a page, then Home; false at Home (the app goes to the background). */
    fun back(): Boolean {
        if (playerOpen) { playerOpen = false; return true }
        if (stack.isNotEmpty()) {
            stack.removeAt(stack.size - 1)
            stack.lastOrNull()?.let { load(it) }
            return true
        }
        if (tab != Screen.Home) { tab = Screen.Home; return true }
        return false
    }

    /** A card was tapped: open what it stands for, or play it. */
    fun open(t: Tile) {
        when (t.kind) {
            "Song" -> t.song?.let { Store.radio(it) }
            "Album" -> go(Screen.Album(t.targetId, true))
            "Playlist" -> go(Screen.Album(t.targetId, false))
            "Artist" -> go(Screen.ArtistPage(t.targetId))
        }
    }
}

@Composable
fun AppRoot(onExit: () -> Unit) {
    val ctx = LocalContext.current
    BackHandler { if (!Nav.back()) onExit() }
    LaunchedEffect(Store.toastId) {
        Store.toast?.let { if (Store.toastId > 0) Toast.makeText(ctx, it, Toast.LENGTH_SHORT).show() }
    }
    Box(Modifier.fillMaxSize().background(Palette.bg)) {
        Scaffold(
            containerColor = Palette.bg,
            bottomBar = {
                Column {
                    if (Store.now != null) MiniPlayer()
                    BottomTabs()
                }
            },
        ) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                when (val s = Nav.top) {
                    Screen.Home -> HomePage()
                    Screen.Explore -> ExplorePage()
                    Screen.Library -> LibraryPage()
                    Screen.Esp -> EspPage()
                    Screen.Search -> SearchPage()
                    Screen.Settings -> SettingsPage()
                    is Screen.Album -> CollectionPage(s)
                    is Screen.ArtistPage -> ArtistScreen(s)
                    is Screen.Mood -> MoodPage(s)
                }
            }
        }
        AnimatedVisibility(
            visible = Nav.playerOpen && Store.now != null,
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
        ) {
            PlayerPage()
        }
    }
}

/** The bar at the top of each tab: the app's name, search and the account. */
@Composable
fun TopBar(title: String? = null) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (Nav.stack.isNotEmpty()) {
            IconButton(onClick = { Nav.back() }) { Icon(Icons.Filled.ArrowBack, "Quay lại") }
        } else {
            Spacer(Modifier.width(8.dp))
            Box(Modifier.size(26.dp).clip(CircleShape).background(Palette.accent), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.PlayArrow, null, tint = Palette.text, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(6.dp))
        }
        Text(
            title ?: "NaviMusic", fontWeight = FontWeight.Bold, fontSize = if (title == null) 21.sp else 18.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        IconButton(onClick = { if (Nav.top != Screen.Search) Nav.go(Screen.Search) }) { Icon(Icons.Filled.Search, "Tìm kiếm") }
        IconButton(onClick = { if (Nav.top != Screen.Settings) Nav.go(Screen.Settings) }) {
            val photo = Store.accountPhoto
            if (photo != null) {
                AsyncImage(photo, "Tài khoản", Modifier.size(28.dp).clip(CircleShape))
            } else {
                Icon(Icons.Filled.AccountCircle, "Tài khoản")
            }
        }
    }
}

@Composable
private fun BottomTabs() {
    NavigationBar(containerColor = Palette.surface, tonalElevation = 0.dp) {
        val items = listOf(
            Triple(Screen.Home, Icons.Filled.Home, "Trang chủ"),
            Triple(Screen.Explore, Icons.Filled.Explore, "Khám phá"),
            Triple(Screen.Library, Icons.Filled.LibraryMusic, "Thư viện"),
            Triple(Screen.Esp, Icons.Filled.Bluetooth, "ESP32"),
        )
        for ((s, icon, label) in items) {
            NavigationBarItem(
                selected = Nav.tab == s && Nav.stack.isEmpty(),
                onClick = { if (s == Screen.Library && Nav.tab != s) Core.cmd("library"); Nav.switchTo(s) },
                icon = { Icon(icon as ImageVector, label) },
                label = { Text(label, fontSize = 11.sp) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = Palette.text, selectedTextColor = Palette.text,
                    unselectedIconColor = Palette.dim, unselectedTextColor = Palette.dim,
                    indicatorColor = Palette.raised,
                ),
            )
        }
    }
}

@Composable
private fun MiniPlayer() {
    val s = Store.now ?: return
    Column(Modifier.fillMaxWidth().background(Palette.raised).clickable { Nav.playerOpen = true }) {
        val frac = if (Store.duration > 0) (Store.position.toFloat() / Store.duration).coerceIn(0f, 1f) else 0f
        LinearProgressIndicator(
            progress = { frac }, modifier = Modifier.fillMaxWidth().height(2.dp),
            color = Palette.text, trackColor = Palette.faint,
        )
        Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(s.art(), null, Modifier.size(44.dp).clip(RoundedCornerShape(4.dp)), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text(s.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = Palette.dim)
            }
            IconButton(onClick = { Store.toggle() }) {
                Icon(if (Store.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Phát/Tạm dừng", modifier = Modifier.size(30.dp))
            }
            IconButton(onClick = { Store.next() }) { Icon(Icons.Filled.SkipNext, "Bài tiếp") }
        }
    }
}
