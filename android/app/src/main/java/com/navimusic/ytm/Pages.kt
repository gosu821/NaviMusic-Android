package com.navimusic.ytm

import android.content.Intent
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

// ---------------- Home ----------------

@Composable
fun HomePage() {
    val list = rememberLazyListState()
    val nearEnd by remember { derivedStateOf { (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= list.layoutInfo.totalItemsCount - 3 } }
    LaunchedEffect(nearEnd, Store.homeMore) { if (nearEnd && Store.home.isNotEmpty()) Store.loadHomeMore() }
    LazyColumn(state = list, modifier = Modifier.fillMaxSize()) {
        item { TopBar() }
        if (Store.homeChips.isNotEmpty()) item {
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(Store.homeChips) { c ->
                    Chip(c.optString("title"), c.optBoolean("selected")) {
                        Store.loadHome(if (c.optBoolean("selected")) null else c.optStr("params"))
                    }
                }
            }
        }
        if (Store.home.isEmpty()) {
            item { if (Store.homeLoading) Loading() else RetryBox { Store.loadHome() } }
        }
        for (s in Store.home) shelf(s)
        if (Store.homeLoading && Store.home.isNotEmpty()) item { Loading() }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
fun RetryBox(retry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Chưa tải được", color = Palette.dim)
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = retry) { Text("Thử lại", color = Palette.text) }
    }
}

// ---------------- Explore ----------------

@Composable
fun ExplorePage() {
    LaunchedEffect(Unit) { if (Store.explore == null) Core.cmd("explore") }
    val x = Store.explore
    LazyColumn(Modifier.fillMaxSize()) {
        item { TopBar() }
        if (x == null) {
            item { Loading() }
            return@LazyColumn
        }
        val newAlbums = x.optJSONArray("newAlbums").tiles()
        if (newAlbums.isNotEmpty()) {
            item { SectionTitle("Bản phát hành mới") }
            item { TileRow(newAlbums) }
        }
        val top = x.optJSONArray("top").songs()
        if (top.isNotEmpty()) {
            item { SectionTitle("Bài hát hàng đầu") }
            item { SongGrid(top) }
        }
        val charts = x.optJSONArray("charts").tiles()
        if (charts.isNotEmpty()) {
            item { SectionTitle("Bảng xếp hạng") }
            item { TileRow(charts) }
        }
        for (g in x.optJSONArray("moods").objs()) {
            val moods = g.optJSONArray("moods").objs()
            if (moods.isEmpty()) continue
            item { SectionTitle(g.optString("title")) }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(moods.chunked(3)) { col ->
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (m in col) MoodButton(m)
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun MoodButton(m: JSONObject) {
    val stripe = Color(m.optLong("color").toInt() or 0xFF000000.toInt())
    Row(
        Modifier.width(170.dp).height(48.dp).clip(RoundedCornerShape(6.dp)).background(Palette.raised)
            .clickable { Nav.go(Screen.Mood(m.optString("params"), m.optString("title"))) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(6.dp).fillMaxSize().background(stripe))
        Text(m.optString("title"), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 12.dp))
    }
}

@Composable
fun MoodPage(s: Screen.Mood) {
    val m = Store.mood
    LazyColumn(Modifier.fillMaxSize()) {
        item { TopBar(s.title) }
        if (m == null) item { Loading() } else for (sh in m.second) shelf(sh)
        item { Spacer(Modifier.height(24.dp)) }
    }
}

// ---------------- Library ----------------

@Composable
fun LibraryPage() {
    var tab by remember { mutableStateOf(0) }
    LaunchedEffect(Store.loggedIn) { if (Store.loggedIn && Store.library == null) Core.cmd("library") }
    LazyColumn(Modifier.fillMaxSize()) {
        item { TopBar() }
        if (!Store.loggedIn) {
            item { SignInPrompt() }
            return@LazyColumn
        }
        item {
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val names = listOf("Danh sách phát", "Album", "Nghệ sĩ", "Đã nghe gần đây")
                items(names.size) { i ->
                    Chip(names[i], tab == i) {
                        tab = i
                        if (i == 3) Core.cmd("history")
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        if (tab == 3) {
            if (Store.history.isEmpty()) item { Loading() }
            itemsIndexed(Store.history) { i, s -> SongRow(s, Store.history, i) }
        } else {
            val lib = Store.library
            if (lib == null) {
                item { Loading() }
            } else {
                val tiles = lib.optJSONArray(listOf("playlists", "albums", "artists")[tab]).tiles()
                if (tiles.isEmpty()) item { Empty("Chưa có gì ở đây") }
                items(tiles) { t -> LibraryRow(t) }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun LibraryRow(t: Tile) {
    Row(
        Modifier.fillMaxWidth().clickable { Nav.open(t) }.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(t.art(226), 56.dp, round = t.round)
        Column(Modifier.padding(start = 14.dp)) {
            Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp)
            Text(t.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, color = Palette.dim)
        }
    }
}

@Composable
fun SignInPrompt() {
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Đăng nhập để xem thư viện, danh sách phát và gợi ý của bạn", color = Palette.dim, fontSize = 15.sp)
        Spacer(Modifier.height(16.dp))
        Button(onClick = { NaviApp.instance.signIn() }, colors = ButtonDefaults.buttonColors(containerColor = Palette.text, contentColor = Color.Black)) {
            Text("Đăng nhập")
        }
    }
}

// ---------------- Search ----------------

@Composable
fun SearchPage() {
    var q by remember { mutableStateOf(Store.search?.optString("query") ?: "") }
    var typing by remember { mutableStateOf(Store.search == null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (typing) focus.requestFocus() }
    LaunchedEffect(q, typing) {
        if (typing && q.isNotBlank()) {
            delay(250)
            Core.cmd("suggest", "q" to q)
        }
    }
    fun submit(text: String) {
        if (text.isBlank()) return
        q = text
        typing = false
        Store.searching = true
        Store.search = null
        Core.cmd("search", "q" to text)
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { Nav.back() }) { Icon(Icons.Filled.ArrowBack, "Quay lại") }
            TextField(
                value = q,
                onValueChange = { q = it; typing = true },
                placeholder = { Text("Tìm bài hát, nghệ sĩ, album") },
                singleLine = true,
                modifier = Modifier.weight(1f).focusRequester(focus),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit(q) }),
                shape = RoundedCornerShape(24.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Palette.raised, unfocusedContainerColor = Palette.raised,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                    cursorColor = Palette.text,
                ),
                trailingIcon = {
                    if (q.isNotEmpty()) IconButton(onClick = { q = ""; typing = true; focus.requestFocus() }) { Icon(Icons.Filled.Close, "Xóa") }
                },
            )
        }
        if (typing) {
            LazyColumn(Modifier.fillMaxSize()) {
                items(if (q.isBlank()) emptyList() else Store.suggestions) { term ->
                    Row(
                        Modifier.fillMaxWidth().clickable { submit(term) }.padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Search, null, tint = Palette.dim)
                        Text(term, modifier = Modifier.padding(start = 16.dp), fontSize = 15.sp)
                    }
                }
            }
        } else {
            SearchResults()
        }
    }
}

@Composable
private fun SearchResults() {
    val r = Store.search
    LazyColumn(Modifier.fillMaxSize()) {
        if (r == null) {
            item { if (Store.searching) Loading() else Empty("Không tìm thấy") }
            return@LazyColumn
        }
        r.optJSONObject("top")?.let { top ->
            val t = Tile(top)
            item { SectionTitle("Kết quả hàng đầu") }
            item {
                Row(
                    Modifier.fillMaxWidth().clickable { Nav.open(t) }.padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Cover(t.art(300), 72.dp, round = t.round)
                    Column(Modifier.padding(start = 14.dp).weight(1f)) {
                        Text(t.title, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(t.subtitle, color = Palette.dim, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        val songs = r.optJSONArray("tracks").songs()
        if (songs.isNotEmpty()) {
            item { SectionTitle("Bài hát") }
            itemsIndexed(songs.take(8)) { i, s -> SongRow(s, songs, i) { Store.radio(s) } }
        }
        for ((key, title) in listOf("albums" to "Album", "artists" to "Nghệ sĩ", "playlists" to "Danh sách phát", "community" to "Danh sách phát cộng đồng")) {
            val tiles = r.optJSONArray(key).tiles()
            if (tiles.isEmpty()) continue
            item { SectionTitle(title) }
            item { TileRow(tiles) }
        }
        val videos = r.optJSONArray("videos").songs()
        if (videos.isNotEmpty()) {
            item { SectionTitle("Video") }
            itemsIndexed(videos.take(8)) { i, s -> SongRow(s, videos, i) { Store.radio(s) } }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

// ---------------- Album / playlist ----------------

@Composable
fun CollectionPage(s: Screen.Album) {
    val c = Store.collection
    LazyColumn(Modifier.fillMaxSize()) {
        item { TopBar("") }
        if (c == null) {
            item { if (Store.loadFailed) RetryBox { Nav.back(); Nav.go(s) } else Loading() }
            return@LazyColumn
        }
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                AsyncImage(
                    c.art, null,
                    Modifier.fillMaxWidth(0.7f).aspectRatio(1f).clip(RoundedCornerShape(8.dp)).background(Palette.raised),
                    contentScale = ContentScale.Crop,
                )
                Spacer(Modifier.height(16.dp))
                Text(c.title, fontWeight = FontWeight.Bold, fontSize = 22.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(c.subtitle, color = Palette.dim, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = { if (c.tracks.isNotEmpty()) Store.play(c.tracks, 0) },
                        colors = ButtonDefaults.buttonColors(containerColor = Palette.text, contentColor = Color.Black),
                    ) { Icon(Icons.Filled.PlayArrow, null); Text("Phát") }
                    OutlinedButton(onClick = {
                        if (c.tracks.isNotEmpty()) {
                            val sh = c.tracks.shuffled()
                            Store.play(sh, 0)
                        }
                    }) { Icon(Icons.Filled.Shuffle, null, tint = Palette.text); Text(" Trộn bài", color = Palette.text) }
                }
                c.description?.let {
                    Spacer(Modifier.height(12.dp))
                    Text(it, color = Palette.dim, fontSize = 13.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(10.dp))
            }
        }
        val list = c.tracks.toList()
        itemsIndexed(list) { i, t ->
            SongRow(t, list, i, number = if (c.album) i + 1 else null, playing = t.id == Store.now?.id)
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

// ---------------- Artist ----------------

@Composable
fun ArtistScreen(s: Screen.ArtistPage) {
    val a = Store.artist
    LazyColumn(Modifier.fillMaxSize()) {
        if (a == null) {
            item { TopBar("") }
            item { Loading() }
            return@LazyColumn
        }
        item {
            Box(Modifier.fillMaxWidth().aspectRatio(1.2f)) {
                AsyncImage(a.banner, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Palette.bg))))
                Box(Modifier.align(Alignment.TopStart)) { TopBar("") }
                Text(
                    a.name, fontWeight = FontWeight.Bold, fontSize = 34.sp, maxLines = 2,
                    modifier = Modifier.align(Alignment.BottomStart).padding(16.dp),
                )
            }
        }
        item {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                val line = buildList {
                    if (a.audience > 0) add("%,d người nghe hằng tháng".format(a.audience))
                    if (a.subscribers > 0) add("%,d người đăng ký".format(a.subscribers))
                }.joinToString(" • ")
                Text(line, color = Palette.dim, fontSize = 13.sp, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                a.mix?.let { mix ->
                    Button(
                        onClick = { Store.playPlaylist(mix) },
                        colors = ButtonDefaults.buttonColors(containerColor = Palette.text, contentColor = Color.Black),
                    ) { Icon(Icons.Filled.Radio, null); Text(" Radio") }
                }
                if (a.top.isNotEmpty()) OutlinedButton(onClick = { Store.play(a.top.shuffled(), 0) }) {
                    Icon(Icons.Filled.Shuffle, null, tint = Palette.text); Text(" Trộn bài", color = Palette.text)
                }
            }
        }
        if (a.top.isNotEmpty()) {
            item { SectionTitle("Bài hát hàng đầu") }
            itemsIndexed(a.top.take(5)) { i, t -> SongRow(t, a.top, i) }
        }
        for ((title, tiles) in a.shelves) {
            if (tiles.isEmpty()) continue
            item { SectionTitle(title) }
            item { TileRow(tiles) }
        }
        a.description?.let { d ->
            item { SectionTitle("Giới thiệu") }
            item { Text(d, color = Palette.dim, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp)) }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

// ---------------- ESP32 ----------------

@Composable
fun EspPage() {
    val ctx = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1000); tick++ } }
    val bs = com.navimusic.bridge.BridgeService
    tick.hashCode()
    fun open(extra: String? = null) {
        val i = Intent(ctx, com.navimusic.bridge.MainActivity::class.java)
        if (extra != null) i.putExtra(extra, true)
        ctx.startActivity(i)
    }
    LazyColumn(Modifier.fillMaxSize()) {
        item { TopBar() }
        item {
            Column(
                Modifier.fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(12.dp)).background(Palette.surface).padding(18.dp),
            ) {
                Text("ESP32 NaviMusic", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                Spacer(Modifier.height(8.dp))
                Text(
                    if (bs.connected) "Đã kết nối" else if (bs.isRunning) bs.status else "Chưa chạy",
                    color = if (bs.connected) Color(0xFF3DDC84) else Palette.dim, fontSize = 15.sp,
                )
                if (bs.connected) {
                    val info = buildList {
                        if (bs.espVer.isNotEmpty()) add("Firmware ${bs.espVer}")
                        if (bs.batPct >= 0) add("Pin ${bs.batPct}%" + if (bs.batCharging) " (đang sạc)" else "")
                        if (bs.view != "-") add("Màn hình ${bs.view}")
                    }.joinToString(" • ")
                    if (info.isNotEmpty()) Text(info, color = Palette.dim, fontSize = 13.sp)
                }
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = { open() }, modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Palette.text, contentColor = Color.Black),
                ) { Text("Mở bảng điều khiển ESP32") }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { open("open_update") }, modifier = Modifier.fillMaxWidth()) {
                    Text("Cập nhật firmware ESP32", color = Palette.text)
                }
            }
        }
        item {
            Text(
                "Bảng điều khiển có đủ tính năng của NaviMusic Bridge: kết nối Bluetooth, bản đồ và dẫn đường, chuyển thông báo, cuộc gọi, AOD, widget. Nhạc đang phát ở đây tự hiện lên ESP32.",
                color = Palette.dim, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 20.dp),
            )
        }
    }
}

// ---------------- Settings ----------------

@Composable
fun SettingsPage() {
    val ctx = LocalContext.current
    val u = com.navimusic.bridge.Updater
    val prefs = com.navimusic.bridge.Prefs
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(700); tick++ } }
    tick.hashCode()
    var token by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LazyColumn(Modifier.fillMaxSize()) {
        item { TopBar("Cài đặt") }
        item { SectionTitle("Tài khoản") }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Store.accountPhoto?.let { Cover(it, 48.dp, round = true) }
                Text(
                    if (Store.loggedIn) Store.accountName ?: "Đã đăng nhập" else "Chưa đăng nhập",
                    fontSize = 16.sp, modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                )
                if (Store.loggedIn) {
                    OutlinedButton(onClick = { Core.cmd("logout"); NaviApp.instance.clearCookies() }) { Text("Đăng xuất", color = Palette.text) }
                } else {
                    Button(onClick = { NaviApp.instance.signIn() }, colors = ButtonDefaults.buttonColors(containerColor = Palette.text, contentColor = Color.Black)) { Text("Đăng nhập") }
                }
            }
        }
        item { SectionTitle("NaviMusic TV") }
        item { TvSignIn() }
        item { SectionTitle("Phát nhạc") }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Tự phát bài tương tự", fontSize = 15.sp)
                    Text("Hết hàng chờ thì phát tiếp các bài giống bài đang nghe", color = Palette.dim, fontSize = 12.sp)
                }
                Switch(checked = Store.autoplay, onCheckedChange = { Core.cmd("autoplay", "on" to it) })
            }
        }
        item { SectionTitle("Cập nhật") }
        item {
            val cur = u.appVersion(ctx)
            val latest = prefs.str(ctx, "upd_app_tag")
            val err = prefs.str(ctx, "upd_err")
            val status = when {
                u.progress.isNotEmpty() && (u.checking || busy) -> u.progress
                u.token(ctx).isEmpty() -> "Chưa có GitHub token (chỉ đọc). Dán token bên dưới để nhận bản mới."
                err.isNotEmpty() -> err
                u.appAvail(ctx) -> "Có bản mới $latest (đang dùng $cur)"
                latest.isEmpty() -> "Đang dùng $cur"
                else -> "Đang dùng $cur, đã là bản mới nhất"
            }
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text(status, color = Palette.dim, fontSize = 14.sp)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { NaviApp.instance.updateCheck() }) { Text("Kiểm tra", color = Palette.text) }
                    if (u.appAvail(ctx)) Button(
                        onClick = { busy = true; NaviApp.instance.updateInstall(); scope.launch { delay(3000); busy = false } },
                        colors = ButtonDefaults.buttonColors(containerColor = Palette.text, contentColor = Color.Black),
                    ) { Text("Tải và cài") }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = token, onValueChange = { token = it }, singleLine = true,
                    placeholder = { Text("github_pat_...") },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Palette.text, cursorColor = Palette.text),
                    label = { Text("GitHub token (chỉ lưu trên điện thoại)") },
                )
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = { if (token.isNotBlank()) { NaviApp.instance.updateToken(token); token = "" } }) {
                    Text("Lưu token", color = Palette.text)
                }
            }
        }
        item {
            Spacer(Modifier.height(24.dp))
            Text(
                "NaviMusic YTM ${u.appVersion(ctx)} • lõi ytm-rs (GPL-3.0)",
                color = Palette.faint, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp),
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** Signing the Samsung TV app in: the code it shows, then Google's page. */
@Composable
private fun TvSignIn() {
    val ctx = LocalContext.current
    var code by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    val colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Palette.text, cursorColor = Palette.text)
    Column(Modifier.padding(horizontal = 16.dp)) {
        Text(
            TvLink.status.ifEmpty { "Trên TV bấm Đăng nhập (góc trên bên phải), rồi nhập mã hiện ra." },
            color = Palette.dim, fontSize = 14.sp,
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = code, onValueChange = { code = it.uppercase().take(9) }, singleLine = true,
            label = { Text("Mã trên TV") }, modifier = Modifier.fillMaxWidth(), colors = colors,
        )
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = address, onValueChange = { address = it }, singleLine = true,
            label = { Text("Địa chỉ TV (chỉ khi không tự tìm thấy)") }, modifier = Modifier.fillMaxWidth(), colors = colors,
        )
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = { TvLink.start(ctx.applicationContext, code, address) }, enabled = !TvLink.busy,
            colors = ButtonDefaults.buttonColors(containerColor = Palette.text, contentColor = Color.Black),
        ) { Text("Đăng nhập cho TV") }
    }
}

private var busy by mutableStateOf(false)
