package com.atusaye.promedia

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.res.ColorStateList
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.text.InputType
import android.view.View
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.Executors

data class Track(val title: String, val artist: String, val uri: Uri)

class MainActivity : AppCompatActivity() {
    private lateinit var root: LinearLayout
    private lateinit var list: LinearLayout
    private lateinit var status: TextView
    private lateinit var controllerFuture: ListenableFuture<MediaController>
    private var player: MediaController? = null
    private val tracks = mutableListOf<Track>()
    private val radio = mutableListOf<Pair<String, String>>()
    private val playlists = linkedMapOf<String, MutableList<Track>>()
    private var currentTheme = 1
    private var repeatMode = 0
    private var shuffle = false
    private var abStart = -1L
    private var abEnd = -1L
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    private val themes = arrayOf(
        intArrayOf(0xFFFFFFFF.toInt(), 0xFF38BDF8.toInt(), 0xFF202124.toInt()),
        intArrayOf(0xFF101318.toInt(), 0xFF38BDF8.toInt(), 0xFFF4F7FA.toInt()),
        intArrayOf(0xFF737B84.toInt(), 0xFF38BDF8.toInt(), 0xFFFFFFFF.toInt())
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        playlists["My Playlist"] = mutableListOf()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, token).buildAsync()
        controllerFuture.addListener({ player = controllerFuture.get() }, ContextCompat.getMainExecutor(this))
        buildUi()
        requestAudioPermission()
    }

    private fun requestAudioPermission() {
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
            else Manifest.permission.READ_EXTERNAL_STORAGE
        if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) scanMusic()
        else ActivityCompat.requestPermissions(this, arrayOf(permission), 11)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 11 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) scanMusic()
        else status.text = "Allow music access to show songs on your device."
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radius: Int = 18, stroke: Int? = null): android.graphics.drawable.GradientDrawable {
        return android.graphics.drawable.GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
            if (stroke != null) setStroke(dp(1), stroke)
        }
    }

    private fun buildUi() {
        val bg = 0xFF080B10.toInt()
        val panel = 0xFF111923.toInt()
        val accent = 0xFF38BDF8.toInt()
        val muted = 0xFF8A9AAA.toInt()

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(12))
            setBackgroundColor(bg)
        }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(18))
        }
        val brand = TextView(this).apply {
            text = "PRO-MEDIA"
            textSize = 22f
            letterSpacing = 0.12f
            setTextColor(0xFFF4F8FC.toInt())
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
        }
        val badge = TextView(this).apply {
            text = "  MUSIC PLAYER  "
            textSize = 9f
            letterSpacing = 0.08f
            setTextColor(accent)
            background = rounded(0x2229B6F6, 20, 0x6638BDF8)
            setPadding(dp(9), dp(7), dp(9), dp(7))
        }
        top.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(badge)
        root.addView(top)

        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(0xFF142536.toInt(), 24, 0x5538BDF8)
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }
        TextView(this).apply {
            text = "YOUR SOUND. YOUR SPACE."
            textSize = 11f
            letterSpacing = 0.16f
            setTextColor(accent)
        }.also { hero.addView(it) }
        TextView(this).apply {
            text = "Feel every beat."
            textSize = 25f
            setTextColor(0xFFFFFFFF.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(0, dp(7), 0, dp(4))
        }.also { hero.addView(it) }
        status = TextView(this).apply {
            text = "Your music library is ready when you are."
            textSize = 12f
            setTextColor(0xFFB5C5D3.toInt())
        }
        hero.addView(status)
        root.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })

        val tabsCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(panel, 18)
            setPadding(dp(5), dp(5), dp(5), dp(5))
        }
        listOf("Songs", "Playlists", "Radio", "Settings").forEach { label ->
            val b = TextView(this).apply {
                text = label
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(0xFFDCE8F1.toInt())
                setPadding(dp(5), dp(12), dp(5), dp(12))
                setOnClickListener { when (label) {
                    "Songs" -> showSongs()
                    "Playlists" -> showPlaylists()
                    "Radio" -> showRadio()
                    "Settings" -> showSettings()
                } }
            }
            tabsCard.addView(b, LinearLayout.LayoutParams(0, -2, 1f))
        }
        root.addView(tabsCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        val sectionTitle = TextView(this).apply {
            text = "YOUR LIBRARY"
            textSize = 11f
            letterSpacing = 0.14f
            setTextColor(0xFF9FB2C3.toInt())
            setPadding(dp(3), dp(4), 0, dp(10))
        }
        root.addView(sectionTitle)
        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val playerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(0xFF111923.toInt(), 22, 0x4438BDF8)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        TextView(this).apply {
            text = "NOW PLAYING"
            textSize = 10f
            letterSpacing = 0.16f
            setTextColor(accent)
        }.also { playerCard.addView(it) }
        val seek = SeekBar(this).apply {
            max = 1000
            progressTintList = ColorStateList.valueOf(accent)
            thumbTintList = ColorStateList.valueOf(0xFFEAF8FF.toInt())
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) player?.let { if (it.duration > 0) it.seekTo((it.duration * progress) / 1000L) }
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }
        playerCard.addView(seek)
        handler.post(object : Runnable {
            override fun run() {
                player?.let { p -> if (p.duration > 0 && !seek.isPressed) seek.progress = ((p.currentPosition * 1000L) / p.duration).toInt() }
                handler.postDelayed(this, 500)
            }
        })
        val controls = LinearLayout(this).apply { gravity = Gravity.CENTER; orientation = LinearLayout.HORIZONTAL }
        addControl(controls, "−10", { player?.let { it.seekTo((it.currentPosition - 10_000L).coerceAtLeast(0L)) } })
        addControl(controls, "|◀", { player?.seekToPreviousMediaItem() })
        addControl(controls, "▶ / II", { player?.let { if (it.isPlaying) it.pause() else it.play() } }, true)
        addControl(controls, "▶|", { player?.seekToNextMediaItem() })
        addControl(controls, "+10", { player?.let { it.seekTo((it.currentPosition + 10_000L).coerceAtMost(if (it.duration > 0) it.duration else it.currentPosition)) } })
        playerCard.addView(controls)
        val extras = LinearLayout(this).apply { gravity = Gravity.CENTER; orientation = LinearLayout.HORIZONTAL }
        addControl(extras, "SHUFFLE", { shuffle = !shuffle; player?.shuffleModeEnabled = shuffle; status.text = "Shuffle: $shuffle" })
        addControl(extras, "REPEAT", { repeatMode = (repeatMode + 1) % 3; player?.repeatMode = repeatMode; status.text = arrayOf("Repeat off", "Repeat all", "Repeat one")[repeatMode] })
        addControl(extras, "A–B LOOP", { setAbRepeat() })
        playerCard.addView(extras)
        root.addView(playerCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        setContentView(root)
        showSongs()
    }

    private fun addControl(parent: LinearLayout, label: String, action: () -> Unit, primary: Boolean = false) {
        val button = TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            textSize = if (primary) 13f else 10f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(if (primary) 0xFF06121B.toInt() else 0xFFD9E7F1.toInt())
            background = rounded(if (primary) 0xFF38BDF8.toInt() else 0xFF1B2936.toInt(), 30)
            setPadding(dp(if (primary) 14 else 7), dp(if (primary) 13 else 11), dp(if (primary) 14 else 7), dp(if (primary) 13 else 11))
            setOnClickListener { action() }
        }
        parent.addView(button, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), dp(4), dp(3), dp(4)) })
    }

    private fun scanMusic() {
        tracks.clear()
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media._ID)
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
        val sort = "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"
        try {
            contentResolver.query(collection, projection, selection, null, sort)?.use { c ->
                val titleCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                while (c.moveToNext()) {
                    val id = c.getLong(idCol)
                    tracks.add(Track(c.getString(titleCol) ?: "Unknown", c.getString(artistCol) ?: "Unknown",
                        Uri.withAppendedPath(collection, id.toString())))
                }
            }
            status.text = "${tracks.size} songs found on accessible device storage."
            showSongs()
        } catch (e: Exception) { status.text = "Could not scan music: ${e.localizedMessage}" }
    }

    private fun clearList() { list.removeAllViews() }
    private fun row(text: String, action: () -> Unit, longAction: (() -> Unit)? = null) {
        val item = TextView(this).apply {
            this.text = text
            textSize = 14f
            setLineSpacing(dp(3).toFloat(), 1f)
            setTextColor(0xFFEAF2F8.toInt())
            background = rounded(0xFF111923.toInt(), 16, 0x2238BDF8)
            setPadding(dp(16), dp(15), dp(16), dp(15))
            setOnClickListener { action() }
            if (longAction != null) setOnLongClickListener { longAction(); true }
        }
        list.addView(item, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
    }

    private fun showSongs() {
        clearList()
        tracks.forEachIndexed { index, track ->
            row("${track.title}\n${track.artist}     •     ＋ playlist", { playTracks(tracks, index) }) {
                addTrackToPlaylist(track)
            }
        }
        if (tracks.isEmpty()) row("No songs found. Check music permission or add audio files to your phone/SD card.", {}) 
    }

    private fun playTracks(source: List<Track>, index: Int) {
        val p = player
        if (p == null) { status.text = "Player is starting. Try again in a moment."; return }
        val items = source.map { MediaItem.Builder().setUri(it.uri).setMediaMetadata(
            MediaMetadata.Builder().setTitle(it.title).setArtist(it.artist).build()).build() }
        p.setMediaItems(items, index, 0L); p.prepare(); p.play()
        status.text = "Playing: ${source[index].title}"
    }

    private fun addTrackToPlaylist(track: Track) {
        val names = playlists.keys.toTypedArray()
        AlertDialog.Builder(this).setTitle("Add to playlist").setItems(names) { _, which ->
            playlists[names[which]]?.add(track); status.text = "Added to ${names[which]}"
        }.setPositiveButton("New playlist") { _, _ -> createPlaylist(track) }.show()
    }

    private fun createPlaylist(track: Track? = null) {
        val input = EditText(this).apply { hint = "Playlist name" }
        AlertDialog.Builder(this).setTitle("Create playlist").setView(input)
            .setPositiveButton("Create") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) { playlists[name] = mutableListOf<Track>().also { if (track != null) it.add(track) }; showPlaylists() }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun showPlaylists() {
        clearList()
        row("＋ Create playlist", { createPlaylist() })
        playlists.forEach { (name, songs) ->
            row("$name  •  ${songs.size} songs", {
                if (songs.isNotEmpty()) playTracks(songs, 0) else status.text = "This playlist is empty."
            }, { showPlaylistContents(name) })
        }
        status.text = "Tap a playlist to play it; long-press to manage its songs."
    }

    private fun showPlaylistContents(name: String) {
        clearList()
        val songs = playlists[name] ?: return
        row("＋ Add songs from library", { showSongs() })
        songs.forEachIndexed { i, t ->
            row("${t.title}   •   tap to play   •   long-press to remove", { playTracks(songs, i) }) {
                songs.removeAt(i); showPlaylistContents(name)
            }
        }
        row("← Back to playlists", { showPlaylists() })
    }

    private fun showRadio() {
        clearList()
        row("＋ Add internet radio station", { addRadio() })
        radio.forEach { (name, url) -> row("$name\n$url", {
            player?.let { p ->
                p.setMediaItem(MediaItem.fromUri(url)); p.prepare(); p.play()
                status.text = "Playing radio: $name"
            } ?: run { status.text = "Player is starting. Try again." }
        }, { radio.remove(name to url); showRadio() }) }
        if (radio.isEmpty()) row("No stations saved. Add a station name and direct stream URL.", {})
    }

    private fun addRadio() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 8, 20, 0) }
        val name = EditText(this).apply { hint = "Station name" }
        val url = EditText(this).apply { hint = "Stream URL (https://...)"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI }
        box.addView(name); box.addView(url)
        AlertDialog.Builder(this).setTitle("Add radio station").setView(box)
            .setPositiveButton("Save") { _, _ ->
                val n = name.text.toString().trim(); val u = url.text.toString().trim()
                if (n.isNotEmpty() && (u.startsWith("https://") || u.startsWith("http://"))) { radio.add(n to u); showRadio() }
                else status.text = "Enter a station name and a valid stream URL."
            }.setNegativeButton("Cancel", null).show()
    }

    private fun showSettings() {
        clearList()
        row("Rescan music library\nSearch your phone for audio files", { scanMusic() })
        row("About Pro-Media\nVersion 1.1.0 • Music and internet radio player", {
            AlertDialog.Builder(this).setMessage("Pro-Media 1.1.0\nMusic and internet radio player\nMinimum Android: 8.0").setPositiveButton("OK", null).show()
        })
        status.text = "Make Pro-Media yours. Your music stays on your device."
    }

    private fun setAbRepeat() {
        val p = player ?: return
        if (abStart < 0) {
            abStart = p.currentPosition
            status.text = "A point set. Tap A–B again at the end point."
        } else if (abEnd < 0) {
            abEnd = p.currentPosition
            if (abEnd <= abStart) { abStart = -1; abEnd = -1; status.text = "A–B end must be after start." }
            else {
                status.text = "A–B repeat active. Tap A–B again to clear."
                handler.post(object : Runnable {
                    override fun run() {
                        val current = player
                        if (abStart >= 0 && abEnd > abStart && current != null && current.currentPosition >= abEnd) current.seekTo(abStart)
                        if (abStart >= 0) handler.postDelayed(this, 150)
                    }
                })
            }
        } else {
            abStart = -1; abEnd = -1; status.text = "A–B repeat cleared."
        }
    }

    override fun onDestroy() {
        MediaController.releaseFuture(controllerFuture)
        super.onDestroy()
    }

}
