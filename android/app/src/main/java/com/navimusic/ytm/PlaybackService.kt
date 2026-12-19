package com.navimusic.ytm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import java.net.HttpURLConnection
import java.net.URL

/** The notification's, the lock screen's and the headset's buttons, to the engine. */
fun ev(kind: Int, value: Long) {
    when (kind) {
        1 -> Core.cmd("resume")
        2, 6 -> Core.cmd("pause")
        3 -> Core.cmd("toggle")
        4 -> Core.cmd("next")
        5 -> Core.cmd("prev")
        7 -> Core.cmd("seek", "ms" to value)
        8 -> Core.cmd("seek", "ms" to Store.position + 10_000)
        9 -> Core.cmd("seek", "ms" to (Store.position - 10_000).coerceAtLeast(0))
    }
}

/** What plays, to the MediaSession and the notification. */
object Media {
    private var started = false
    fun track(s: Song) {
        val ctx = NaviApp.instance
        if (!started) { started = true; PlaybackService.start(ctx) }
        MediaHub.metadata(ctx, s.title, s.artist, s.album?.first ?: "", s.art(544), s.duration * 1000L)
    }

    fun state(playing: Boolean, pos: Long) = MediaHub.playback(NaviApp.instance, if (playing) 2 else 1, pos)
}

/** Keeps the app (and its music) running with the window closed; shows the media notification. */
class PlaybackService : Service() {
    companion object {
        const val CHANNEL = "playback"
        const val ID = 1
        fun start(ctx: Context) {
            runCatching { ctx.startForegroundService(Intent(ctx, PlaybackService::class.java)) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "play" -> ev(3, 0)
            "next" -> ev(4, 0)
            "prev" -> ev(5, 0)
        }
        val n = MediaHub.notification(this)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(ID, n)
        }
        return START_NOT_STICKY
    }
}

/** The MediaSession: the lock screen, headset buttons, Android Auto and other apps
 * (NaviMusic Bridge reads it for the ESP32) see what plays here. */
object MediaHub {
    private val main = Handler(Looper.getMainLooper())
    private var session: MediaSession? = null
    private var title = ""
    private var artist = ""
    private var album = ""
    private var cover = ""
    private var art: Bitmap? = null
    private var duration = -1L
    private var state = 0
    private var position = -1L

    private fun session(ctx: Context): MediaSession {
        session?.let { return it }
        val s = MediaSession(ctx, "NaviMusicYTM")
        s.setCallback(object : MediaSession.Callback() {
            override fun onPlay() = ev(1, 0)
            override fun onPause() = ev(2, 0)
            override fun onSkipToNext() = ev(4, 0)
            override fun onSkipToPrevious() = ev(5, 0)
            override fun onStop() = ev(6, 0)
            override fun onSeekTo(pos: Long) = ev(7, pos)
            override fun onFastForward() = ev(8, 0)
            override fun onRewind() = ev(9, 0)
        })
        s.setSessionActivity(
            PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
            )
        )
        s.isActive = true
        session = s
        return s
    }

    fun metadata(ctx: Context, t: String, a: String, al: String, c: String, d: Long) = main.post {
        val coverChanged = c != cover
        title = t; artist = a; album = al; cover = c; duration = d
        if (coverChanged) {
            art = null
            if (c.isNotEmpty()) Thread { loadArt(ctx, c) }.start()
        }
        push(ctx)
    }

    fun playback(ctx: Context, s: Int, pos: Long) = main.post {
        state = s; position = pos
        push(ctx)
    }

    private fun loadArt(ctx: Context, url: String) {
        val bmp = runCatching {
            if (url.startsWith("file://")) {
                BitmapFactory.decodeFile(url.removePrefix("file://"))
            } else {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 8000; conn.readTimeout = 8000
                conn.inputStream.use { BitmapFactory.decodeStream(it) }
            }
        }.getOrNull() ?: return
        main.post {
            if (url == cover) {
                art = bmp
                push(ctx)
            }
        }
    }

    private fun push(ctx: Context) {
        val s = session(ctx)
        val md = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, album)
        if (duration > 0) md.putLong(MediaMetadata.METADATA_KEY_DURATION, duration)
        art?.let { md.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) }
        s.setMetadata(md.build())
        val ps = when (state) {
            2 -> PlaybackState.STATE_PLAYING
            1 -> PlaybackState.STATE_PAUSED
            else -> PlaybackState.STATE_STOPPED
        }
        s.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                        PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_STOP
                )
                .setState(ps, if (position >= 0) position else PlaybackState.PLAYBACK_POSITION_UNKNOWN, if (ps == PlaybackState.STATE_PLAYING) 1f else 0f, SystemClock.elapsedRealtime())
                .build()
        )
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(PlaybackService.ID, notification(ctx))
    }

    private fun action(ctx: Context, icon: Int, label: String, act: String, code: Int): Notification.Action {
        val pi = PendingIntent.getService(
            ctx, code, Intent(ctx, PlaybackService::class.java).setAction(act), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(ctx, icon), label, pi).build()
    }

    fun notification(ctx: Context): Notification {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(PlaybackService.CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(PlaybackService.CHANNEL, "Phát nhạc", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val s = session(ctx)
        val playing = state == 2
        val b = Notification.Builder(ctx, PlaybackService.CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title.ifEmpty { "NaviMusic YTM" })
            .setContentText(artist)
            .setOngoing(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(
                PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            )
            .addAction(action(ctx, android.R.drawable.ic_media_previous, "Trước", "prev", 1))
            .addAction(
                action(
                    ctx,
                    if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                    if (playing) "Tạm dừng" else "Phát", "play", 2
                )
            )
            .addAction(action(ctx, android.R.drawable.ic_media_next, "Tiếp", "next", 3))
            .setStyle(Notification.MediaStyle().setMediaSession(s.sessionToken).setShowActionsInCompactView(0, 1, 2))
        art?.let { b.setLargeIcon(it) }
        return b.build()
    }
}
