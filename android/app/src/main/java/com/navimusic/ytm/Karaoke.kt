@file:OptIn(ExperimentalLayoutApi::class)

package com.navimusic.ytm

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Synced lyrics the way ytm-rs draws them (its karaoke view, a port of the Better Lyrics
 * look), with ytm-rs's default theme values:
 * - Inter Bold, line height 1.333, the sung line at 37% of the panel's height;
 * - word-synced lines light word by word: a soft-edged sweep (lead 0.1, length 1.6 of the
 *   word), a glow that fades out, letters rising a little and long words swelling;
 * - unsung text white at 30%; the sung line at full size, the others at 95%;
 * - sung words fading back over 0.5 s when the line ends;
 * - line-synced lines fading in whole over 0.33 s;
 * - the scroll easing (0.86, 0, 0.2, 1) over 0.75 s; a finger on the list pauses it 25 s.
 * Times run 150 ms ahead for word timing and 115 ms for line timing, like ytm-rs, and the
 * audio output's latency is taken off.
 */

private const val DIM = 0.3f
private const val REST_SCALE = 0.95f
private const val ANCHOR = 0.37f
private const val SWEEP_LEAD = 0.1f
private const val SWEEP_RATIO = 1.6f
private const val GLOW_RATIO = 1.2f
private const val GLOW_MIN = 1.2f
private const val GLOW_ALPHA = 0.5f
private const val LONG_WORD = 1.5f
private const val FADE_OUT = 0.5f
private const val LINE_FADE = 0.33f

private val EASE = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)
private val EASE_IN_OUT = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)
private val EASE_OUT = CubicBezierEasing(0f, 0f, 0.58f, 1f)
private val SCROLL_EASE = CubicBezierEasing(0.86f, 0f, 0.2f, 1f)

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

/** A word as laid out: its text with the space that follows it in the line. */
private class Tok(val text: String, val t: Float, val d: Float, val bg: Boolean)

/** A line's words, from its timed parts (or its text, for line-synced lyrics). */
private fun tokens(l: Lyric): List<Tok> {
    if (l.words.isEmpty()) {
        return l.text.split(' ').filter { it.isNotEmpty() }.map { Tok("$it ", l.t / 1000f, l.d / 1000f, false) }
    }
    val out = ArrayList<Tok>()
    var at = 0
    for (w in l.words) {
        val core = w.text.trim()
        if (core.isEmpty()) continue
        var text = w.text
        val found = l.text.indexOf(core, at)
        if (found >= 0) {
            at = found + core.length
            if (!text.endsWith(" ") && at < l.text.length && l.text[at] == ' ') text += " "
        } else if (!text.endsWith(" ")) {
            text += " "
        }
        out.add(Tok(text, w.t / 1000f, w.d / 1000f, w.bg))
    }
    return out
}

@Composable
fun Karaoke(lines: List<Lyric>, sync: String, writers: List<String>, modifier: Modifier = Modifier) {
    val wordSync = sync == "Word" && lines.any { it.words.isNotEmpty() }
    val lead = if (wordSync) 150L else 115L
    // The song's clock, in seconds, once per frame; never stepping back for a status read.
    val clock = remember { mutableLongStateOf(Store.clock()) }
    LaunchedEffect(Unit) {
        var last = Store.clock()
        while (true) {
            withFrameMillis {
                val raw = Store.clock() - Store.latency + lead
                last = if (raw < last && last - raw < 250) last else raw
                clock.longValue = last
            }
        }
    }
    // The line being sung: only its change recomposes, not each frame.
    val activeState = remember(lines) {
        derivedStateOf {
            val t = clock.longValue
            var a = -1
            for (i in lines.indices) if (lines[i].t <= t) a = i else break
            a
        }
    }
    val active = activeState.value
    val toks = remember(lines) { lines.map { tokens(it) } }
    val list = rememberLazyListState()
    var userAt by remember { mutableStateOf(0L) }
    LaunchedEffect(list) {
        list.interactionSource.interactions.collect {
            if (it is DragInteraction.Start || it is DragInteraction.Stop) userAt = android.os.SystemClock.uptimeMillis()
        }
    }
    LaunchedEffect(userAt) {
        if (userAt > 0) { kotlinx.coroutines.delay(25_000); userAt = 0L }
    }
    val following = userAt == 0L
    BoxWithConstraints(modifier.fillMaxSize()) {
        val anchor = with(LocalDensity.current) { (maxHeight * ANCHOR).toPx() }
        val anchorDp = maxHeight * ANCHOR
        LaunchedEffect(active, following) {
            if (!following || active < 0) return@LaunchedEffect
            val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == active + 1 }
            if (item != null) {
                list.animateScrollBy(item.offset - anchor, tween(750, easing = SCROLL_EASE))
            } else {
                list.scrollToItem(active + 1)
                list.scrollBy(-anchor)
            }
        }
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize()
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                .drawWithContent {
                    drawContent()
                    drawRect(
                        Brush.verticalGradient(0f to Color.Transparent, 0.07f to Color.Black, 0.88f to Color.Black, 1f to Color.Transparent),
                        blendMode = BlendMode.DstIn,
                    )
                },
        ) {
            item { Spacer(Modifier.height(anchorDp)) }
            itemsIndexed(lines) { i, l ->
                val state = when {
                    i == active -> 0
                    i < active -> -1
                    else -> 1
                }
                LyricLine(l, toks[i], state, if (state == 0 || state == -1 && i == active - 1) clock else null, wordSync) {
                    Store.seek((l.t - lead).coerceAtLeast(0))
                    userAt = 0L
                }
            }
            if (writers.isNotEmpty()) item {
                Text(
                    "Sáng tác: " + writers.joinToString(", "), color = Palette.dim.copy(alpha = 0.6f), fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 24.dp),
                )
            }
            item { Spacer(Modifier.height(maxHeight * 0.6f)) }
        }
        if (!following) {
            Text(
                "Tiếp tục tự cuộn", fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp)
                    .clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.1f))
                    .clickable { userAt = 0L }.padding(horizontal = 18.dp, vertical = 9.dp),
            )
        }
    }
}

private val lineStyle = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 34.sp)
private val bgStyle = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 19.sp, lineHeight = 26.sp)

/**
 * One line. `state`: -1 sung, 0 being sung, 1 to come. `clock` (song seconds in ms) is
 * given to the line being sung and the one just left (its words fading back); the others
 * don't change from frame to frame and aren't redrawn.
 */
@Composable
private fun LyricLine(l: Lyric, toks: List<Tok>, state: Int, clock: State<Long>?, wordSync: Boolean, onTap: () -> Unit) {
    val scale = remember { Animatable(if (state == 0) 1f else REST_SCALE) }
    LaunchedEffect(state) { scale.animateTo(if (state == 0) 1f else REST_SCALE, tween(166, easing = EASE)) }
    val right = l.agent == "v2"
    // When the line stopped being sung, for its words' fade back.
    var leftAt by remember { mutableStateOf(-1L) }
    LaunchedEffect(state) { leftAt = if (state == -1) clock?.value ?: -1L else -1L }
    Column(
        Modifier.fillMaxWidth()
            .graphicsLayer {
                scaleX = scale.value; scaleY = scale.value
                transformOrigin = TransformOrigin(if (right) 1f else 0f, 0.5f)
            }
            .clickable(onClick = onTap)
            .padding(horizontal = 24.dp, vertical = 10.dp),
        horizontalAlignment = if (right) Alignment.End else Alignment.Start,
    ) {
        if (l.instrumental) {
            Dots(l, if (state == 0) clock else null)
            return@Column
        }
        val main = toks.filter { !it.bg }
        val bg = toks.filter { it.bg }
        Words(main, l, lineStyle, state, clock, leftAt, wordSync, right)
        if (bg.isNotEmpty()) {
            Spacer(Modifier.height(2.dp))
            Box(Modifier.graphicsLayer { alpha = 0.78f }) { Words(bg, l, bgStyle, state, clock, leftAt, wordSync, right) }
        }
    }
}

@Composable
private fun Words(toks: List<Tok>, l: Lyric, style: TextStyle, state: Int, clock: State<Long>?, leftAt: Long, wordSync: Boolean, right: Boolean) {
    val em = with(LocalDensity.current) { style.fontSize.toPx() }
    FlowRow(horizontalArrangement = if (right) Arrangement.End else Arrangement.Start) {
        for (w in toks) {
            if (clock == null) {
                // At rest: unsung white, nothing moving.
                Text(w.text, style = style, color = Color.White.copy(alpha = DIM))
            } else {
                LiveWord(w, l, style, state, clock, leftAt, wordSync, em)
            }
        }
    }
}

/** What a word looks like at song time `t` (s): sweep edges, lit opacity, glow, lift, scale, wobble. */
private class Look(var start: Float = -0.2f, var end: Float = -0.1f, var lit: Float = 0f, var glow: Float = 0f, var lift: Float = 0f, var scale: Float = 1f, var tx: Float = 0f, var sx: Float = 1f)

private fun look(w: Tok, l: Lyric, t: Float, state: Int, leftAt: Float, wordSync: Boolean, out: Look) {
    out.start = -0.2f; out.end = -0.1f; out.lit = 0f; out.glow = 0f; out.lift = 0f; out.scale = 1f; out.tx = 0f; out.sx = 1f
    if (state == -1) {
        // Leaving: words already sung fade back to unsung over half a second.
        if (leftAt < 0 || w.t > leftAt) return
        val p = ((t - leftAt) / FADE_OUT).coerceIn(0f, 1f)
        out.start = 1.4f; out.end = 1.5f; out.lit = 1f - EASE.transform(p)
        return
    }
    if (!wordSync) {
        val e = t - l.t / 1000f
        if (e < 0) return
        out.start = 1.4f; out.end = 1.5f; out.lit = EASE.transform((e / LINE_FADE).coerceIn(0f, 1f))
        return
    }
    val e = t - w.t
    if (e < -w.d * SWEEP_LEAD) return
    val d = w.d.coerceAtLeast(0f)
    val sd = d * SWEEP_RATIO
    val p = if (sd <= 0f) 1f else ((e + d * SWEEP_LEAD) / sd).coerceIn(0f, 1f)
    out.start = lerp(-0.2f, 1.4f, p)
    out.end = lerp(-0.1f, 1.5f, p)
    out.lit = 1f
    if (e >= 0) {
        val gd = (d * GLOW_RATIO).coerceAtLeast(GLOW_MIN)
        if (e < gd) out.glow = 1f - EASE.transform(e / gd)
    }
    // The letters' float, for the word as a whole: up to 0.05 em, settling at 0.02 em;
    // a long word swells to 111% on the way.
    val long = d >= LONG_WORD
    val f = (e + d * SWEEP_LEAD) / 0.9f
    if (f > 0) {
        val q = f.coerceAtMost(1f)
        val peak = if (long) 1.11f else 1f
        if (q < 0.4f) {
            val k = EASE_IN_OUT.transform(q / 0.4f)
            out.lift = 0.05f * k; out.scale = lerp(1f, peak, k)
        } else {
            val k = EASE_OUT.transform((q - 0.4f) / 0.6f)
            out.lift = lerp(0.05f, 0.02f, k); out.scale = lerp(peak, 1f, k)
        }
    }
    // The word group's sideways pop over its first second.
    if (!long && e in 0f..1f) {
        val k = EASE.transform(e)
        when {
            k < 0.125f -> { val r = k / 0.125f; out.tx = 0.05f * r; out.sx = lerp(1f, 1.025f, r) }
            k < 0.75f -> { val r = EASE_IN_OUT.transform((k - 0.125f) / 0.625f); out.tx = lerp(0.05f, 0f, r); out.sx = lerp(1.025f, 1f, r) }
        }
    }
}

@Composable
private fun LiveWord(w: Tok, l: Lyric, style: TextStyle, state: Int, clock: State<Long>, leftAt: Long, wordSync: Boolean, em: Float) {
    val lk = remember { Look() }
    fun now(): Look {
        look(w, l, clock.value / 1000f, state, if (leftAt >= 0) leftAt / 1000f else -1f, wordSync, lk)
        return lk
    }
    Box {
        // The glow: the word again, blurred, behind it (Android 12 and up).
        if (android.os.Build.VERSION.SDK_INT >= 31 && state == 0) {
            Text(
                w.text, style = style, color = Color.White,
                modifier = Modifier.graphicsLayer {
                    val k = now()
                    val r = 0.8f * 10f * density * k.glow
                    alpha = GLOW_ALPHA * k.glow
                    renderEffect = if (r > 0.5f) BlurEffect(r, r, TileMode.Decal) else null
                    translationY = -k.lift * em
                    translationX = k.tx * em
                    scaleX = k.scale * k.sx; scaleY = k.scale
                    transformOrigin = TransformOrigin(0f, 1f)
                },
            )
        }
        Text(
            w.text, style = style, color = Color.White,
            modifier = Modifier
                .graphicsLayer {
                    val k = now()
                    translationY = -k.lift * em
                    translationX = k.tx * em
                    scaleX = k.scale * k.sx; scaleY = k.scale
                    transformOrigin = TransformOrigin(0f, 1f)
                    compositingStrategy = CompositingStrategy.Offscreen
                }
                .drawWithContent {
                    drawContent()
                    val k = now()
                    // Sung part white, the rest at 30%: the sweep's soft edge between them.
                    val sung = lerp(DIM, 1f, k.lit)
                    val wpx = size.width
                    drawRect(
                        Brush.horizontalGradient(
                            0f to Color.Black.copy(alpha = sung), 1f to Color.Black.copy(alpha = DIM),
                            startX = k.start * wpx, endX = k.end * wpx, tileMode = TileMode.Clamp,
                        ),
                        blendMode = BlendMode.DstIn,
                    )
                },
        )
    }
}

/** An instrumental break: three dots filling one by one over its length, breathing. */
@Composable
private fun Dots(l: Lyric, clock: State<Long>?) {
    Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (i in 0 until 3) {
            Box(
                Modifier.size(14.dp)
                    .graphicsLayer {
                        val t = (clock?.value ?: 0L) / 1000f
                        val p = if (clock == null || l.d <= 0) 0f else ((t - l.t / 1000f) / (l.d / 1000f)).coerceIn(0f, 1f)
                        val lit = ((p * 3f) - i).coerceIn(0f, 1f)
                        alpha = lerp(DIM, 1f, lit)
                        val breathe = if (clock != null) 1f + 0.12f * kotlin.math.sin(t * 2.6f).toFloat().let { it * it } else 1f
                        scaleX = breathe; scaleY = breathe
                    }
                    .clip(CircleShape).background(Color.White),
            )
        }
    }
}

/** Unsynced lyrics: plain text, a little smaller. */
@Composable
fun PlainLyrics(lines: List<Lyric>, writers: List<String>) {
    LazyColumn(Modifier.fillMaxSize()) {
        item { Spacer(Modifier.height(16.dp)) }
        itemsIndexed(lines) { _, l ->
            Text(
                l.text.ifBlank { " " }, style = lineStyle.copy(fontSize = 22.sp, lineHeight = 30.sp), color = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
            )
        }
        if (writers.isNotEmpty()) item {
            Text("Sáng tác: " + writers.joinToString(", "), color = Palette.dim.copy(alpha = 0.6f), fontSize = 13.sp, modifier = Modifier.padding(24.dp))
        }
        item { Spacer(Modifier.height(120.dp)) }
    }
}
