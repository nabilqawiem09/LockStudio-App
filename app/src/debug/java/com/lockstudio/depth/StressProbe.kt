package com.lockstudio.depth

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState

// Gives scripts/stress_test.py a song to play and changes the look between locks.
class StressProbe : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val number = intent.getIntExtra("n", 0)
        when (intent.action) {
            "play" -> song(context, number, PlaybackState.STATE_PLAYING)
            "pause" -> song(context, number, PlaybackState.STATE_PAUSED)
            "stop" -> { session?.release(); session = null }
            "look" -> look(context, number)
        }
    }

    private fun song(context: Context, number: Int, state: Int) {
        val player = session ?: MediaSession(context.applicationContext, "stress").also { session = it }
        val art = Bitmap.createBitmap(800, 800, Bitmap.Config.ARGB_8888)
        Canvas(art).drawColor(Color.HSVToColor(floatArrayOf(number * 47f % 360f, .7f, .8f)))
        player.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "Song $number")
            .putString(MediaMetadata.METADATA_KEY_ARTIST, "Test").putLong(MediaMetadata.METADATA_KEY_DURATION, 200_000L)
            .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art).build())
        player.setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT)
            .setState(state, 1000L, if (state == PlaybackState.STATE_PLAYING) 1f else 0f).build())
        player.isActive = true
    }

    // Every bit of the number switches one effect, so that all combinations can come up.
    private fun look(context: Context, number: Int) {
        val edit = DepthStore.prefs(context).edit()
        (LockEffects.keys + listOf(LiquidCardGlass.KEY, "media_full_art")).forEachIndexed { i, key ->
            edit.putBoolean(key, number shr i and 1 == 1)
        }
        val modes = MultiStyleDepthClockView.DepthMode.entries
        val clocks = MultiStyleDepthClockView.ClockStyle.gallery()
        edit.putString("depth_mode", modes[number % modes.size].name).putString("clock_style", clocks[number % clocks.size].name)
            .putString(GlassNumerals.KEY, GlassNumerals.choices[number % GlassNumerals.choices.size])
            .putString(NotificationStyle.KEY, NotificationStyle.entries[number / 8 % NotificationStyle.entries.size].id)
            .putBoolean(NotificationFrost.KEY, number / 32 % 2 == 1)
            .putString("smart_notification_theme", if (number / 64 % 2 == 1) "light" else "dark")
            .putBoolean("smart_music_allowed", true)
            .putInt("weather_code", listOf(63, 95, 75, 45)[number % 4]).putLong("weather_cached_at", System.currentTimeMillis())
            .apply()
    }

    companion object {
        private var session: MediaSession? = null
    }
}
