package com.atusaye.promedia

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity\nimport android.text.InputType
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
    private var currentTheme = 0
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

    private fun buildUi() {
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16, 16, 16, 12) }
        val header = TextView(this).apply { text = "Pro-Media"; textSize = 27f; gravity = Gravity.CENTER_VERTICAL }
        root.addView(header)
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("Songs", "Playlists", "Radio", "Settings").forEach { label ->
            val b = Button(this).apply { text = label; isAllCaps = false; setOnClickListener { when(label) {
                "Songs" -> showSongs()
                "Playlists" -> showPlaylists()
                "Radio" -> showRadio()
                "Settings" -> showSettings()
            } } }
            tabs.addView(b, LinearLayout.LayoutParams(0, -2, 1f))
        }
        root.addView(tabs)
        status = TextView(this).apply { text = "Scan your music library"; textSize = 13f; setPadding(4, 8, 4, 8) }
        root.addView(status)
        val scroll = ScrollView(this)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val now = TextView(this).apply { text = "NOW PLAYING"; textSize = 12f }
        root.addView(now)
        val seek = SeekBar(this).apply {
            max = 1000
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) player?.let { if (it.duration > 0) it.seekTo((it.duration * progress) / 1000L) }
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }
        root.addView(seek)
        handler.post(object : Runnable {
            override fun run() {
                player?.let { p -> if (p.duration > 0 && !seek.isPressed) seek.progress = ((p.currentPosition * 1000L) / p.duration).toInt() }
                handler.postDelayed(this, 500)
            }
        })
        val controls = LinearLayout(this).apply { gravity = Gravity.CENTER }
        addControl(controls, "−10s", { player?.let { it.seekTo((it.currentPosition - 10_000L).coerceAtLeast(0L)) } })
        addControl(controls, "⏮", { player?.seekToPreviousMediaItem() })
        addControl(controls, "▶ / ⏸", { player?.let { if (it.isPlaying) it.pause() else it.play() } })
        addControl(controls, "⏭", { player?.seekToNextMediaItem() })
        addControl(controls, "+10s", { player?.let { it.seekTo((it.currentPosition + 10_000L).coerceAtMost(if (it.duration > 0) it.duration else it.currentPosition)) } })
        root.addView(controls)
        val extra = LinearLayout(this).apply { gravity = Gravity.CENTER }
        addControl(extra, "Shuffle", { shuffle = !shuffle; player?.shuffleModeEnabled = shuffle; status.text = "Shuffle: $shuffle" })
        addControl(extra, "Repeat", { repeatMode = (repeatMode + 1) % 3; player?.repeatMode = repeatMode; status.text = arrayOf("Repeat off", "Repeat all", "Repeat one")[repeatMode] })
        addControl(extra, "A–B", { setAbRepeat() })
        root.addView(extra)
        setContentView(root)
        applyTheme()
        showSongs()
    }

    private fun addControl(parent: LinearLayout, label: String, action: () -> Unit) {
        parent.addView(Button(this).apply { text = label; isAllCaps = false; setOnClickListener { action() } },
            LinearLayout.LayoutParams(0, -2, 1f))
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
            this.text = text; textSize = 16f; setPadding(12, 15, 12, 15)
            setOnClickListener { action() }
            if (longAction != null) setOnLongClickListener { longAction(); true }
        }
        list.addView(item)
        val line = View(this).apply { setBackgroundColor(themes[currentTheme][1]); layoutParams = LinearLayout.LayoutParams(-1, 1) }
        list.addView(line)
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
        listOf("White & Sky Blue", "Black & Sky Blue", "Metallic Gray & Sky Blue").forEachIndexed { i, label ->
            row(label + if (i == currentTheme) "  ✓" else "", { currentTheme = i; applyTheme(); showSettings() })
        }
        row("Rescan music library", { scanMusic() })
        row("About Pro-Media", { AlertDialog.Builder(this).setMessage("Pro-Media 1.0.0\nMusic and internet radio player\nMinimum Android: 8.0").setPositiveButton("OK", null).show() })
    }

    private fun applyTheme() {
        val t = themes[currentTheme]
        root.setBackgroundColor(t[0])
        fun paint(v: View) {
            if (v is TextView) v.setTextColor(t[2])
            if (v is LinearLayout) for (i in 0 until v.childCount) paint(v.getChildAt(i))
        }
        paint(root)
        status.setTextColor(t[2])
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

    companion object { private const val INPUT_TYPE =  URI_TYPE_PLACEHOLDER }
}
