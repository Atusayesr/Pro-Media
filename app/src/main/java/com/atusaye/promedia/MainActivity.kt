package com.atusaye.promedia

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

private data class Track(
    val title: String,
    val artist: String,
    val album: String,
    val albumId: Long,
    val genre: String,
    val uri: Uri
) {
    val artwork: Uri get() = Uri.parse("content://media/external/audio/albumart/$albumId")
}

class MainActivity : AppCompatActivity() {
    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var status: TextView
    private var player: MediaController? = null
    private lateinit var controllerFuture: ListenableFuture<MediaController>
    private val tracks = mutableListOf<Track>()
    private val radio = mutableListOf<Pair<String, String>>()
    private val playlists = linkedMapOf<String, MutableList<Track>>()
    private var currentTheme = 1
    private var abStart = -1L
    private var abEnd = -1L
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var nowArtwork: ImageView? = null
    private var nowTitle: TextView? = null
    private var nowArtist: TextView? = null
    private var nowSeek: SeekBar? = null
    private var nowTime: TextView? = null
    private var nowPlayPause: TextView? = null
    private var nowScreenVisible = false
    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (nowScreenVisible) updateNowPlayingDetails()
        }
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            nowPlayPause?.text = if (isPlaying) "❚❚  Pause" else "▶  Play"
        }
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (nowScreenVisible) updateNowPlayingDetails()
        }
    }

    private data class Palette(val bg: Int, val panel: Int, val accent: Int, val text: Int, val muted: Int, val border: Int)
    private val palettes = listOf(
        Palette(Color.rgb(246,249,252), Color.WHITE, Color.rgb(39,158,218), Color.rgb(24,38,52), Color.rgb(104,119,133), Color.rgb(218,229,238)),
        Palette(Color.rgb(7,12,18), Color.rgb(17,29,41), Color.rgb(56,189,248), Color.rgb(239,246,252), Color.rgb(157,177,194), Color.rgb(36,58,76)),
        Palette(Color.rgb(48,55,63), Color.rgb(65,74,84), Color.rgb(86,190,235), Color.rgb(246,248,250), Color.rgb(190,201,210), Color.rgb(105,119,131))
    )
    private val palette get() = palettes[currentTheme]

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        currentTheme = getSharedPreferences("pro_media", MODE_PRIVATE).getInt("theme", 1).coerceIn(0, 2)
        playlists["My Playlist"] = mutableListOf()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, token).buildAsync()
        controllerFuture.addListener({ try { player = controllerFuture.get(); player?.addListener(playerListener) } catch (_: Exception) { statusOrNull("Player could not start") } }, ContextCompat.getMainExecutor(this))
        buildShell()
        requestAudioPermission()
    }

    private fun statusOrNull(message: String) { if (::status.isInitialized) status.text = message }

    private fun requestAudioPermission() {
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
        if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) scanMusic()
        else ActivityCompat.requestPermissions(this, arrayOf(permission), 11)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 11 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) scanMusic()
        else status.text = "Allow music access to show songs on your device."
    }

    private fun buildShell() {
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(18), dp(18), dp(18)) }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val brand = label("PRO-MEDIA", 25f, true, palette.text)
        brand.letterSpacing = .08f
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(chip("MUSIC PLAYER", palette.accent) {})
        root.addView(header)
        val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(4, 4, 4, 4); background = rounded(palette.panel, 22) }
        listOf("Songs", "Playlists", "Radio", "Settings").forEach { title ->
            nav.addView(chip(title, palette.text) { when(title) { "Songs" -> showSongs(); "Playlists" -> showPlaylists(); "Radio" -> showRadio(); else -> showSettings() } }, LinearLayout.LayoutParams(0, 48, 1f))
        }
        root.addView(nav)
        status = label("Scanning your music library…", 12f, false, palette.muted).apply { setPadding(4, 10, 4, 8) }
        root.addView(status)
        val scroll = ScrollView(this).apply { isFillViewport = true }
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        applyTheme()
        showSongs()
    }

    private fun scanMusic() {
        tracks.clear()
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media._ID)
        val genreMap = mutableMapOf<Long, String>()
        try {
            contentResolver.query(MediaStore.Audio.Genres.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Audio.Genres._ID, MediaStore.Audio.Genres.NAME), null, null, null)?.use { genres ->
                val gid = genres.getColumnIndexOrThrow(MediaStore.Audio.Genres._ID)
                val gname = genres.getColumnIndexOrThrow(MediaStore.Audio.Genres.NAME)
                while (genres.moveToNext()) {
                    val id = genres.getLong(gid); val name = genres.getString(gname) ?: "Unknown genre"
                    val genreUri = Uri.withAppendedPath(MediaStore.Audio.Genres.EXTERNAL_CONTENT_URI, id.toString())
                    val members = Uri.withAppendedPath(genreUri, MediaStore.Audio.Genres.Members.CONTENT_DIRECTORY)
                    contentResolver.query(members, arrayOf(MediaStore.Audio.Genres.Members.AUDIO_ID), null, null, null)?.use { c ->
                        val aid = c.getColumnIndexOrThrow(MediaStore.Audio.Genres.Members.AUDIO_ID)
                        while (c.moveToNext()) genreMap[c.getLong(aid)] = name
                    }
                }
            }
            contentResolver.query(collection, projection, "${MediaStore.Audio.Media.IS_MUSIC} != 0", null, "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC")?.use { c ->
                val title = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE); val artist = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val album = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM); val albumId = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID); val id = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                while (c.moveToNext()) {
                    val audioId = c.getLong(id)
                    tracks.add(Track(c.getString(title) ?: "Unknown title", c.getString(artist) ?: "Unknown artist", c.getString(album) ?: "Unknown album", c.getLong(albumId), genreMap[audioId] ?: "Unknown genre", Uri.withAppendedPath(collection, audioId.toString())))
                }
            }
            status.text = "${tracks.size} songs found on your device."
            showSongs()
        } catch (e: Exception) { status.text = "Could not scan music: ${e.localizedMessage}" }
    }

    private fun showSongs(section: String = "All Songs") {
        nowScreenVisible = false; handler.removeCallbacks(progressRunnable)
        clearContent()
        content.addView(label("YOUR LIBRARY", 12f, true, palette.muted).apply { setPadding(4, 8, 4, 10) })
        val sub = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("All Songs", "Albums", "Artists", "Genres").forEach { name -> sub.addView(chip(name, if (name == section) palette.accent else palette.text) { showSongs(name) }, LinearLayout.LayoutParams(0, 44, 1f)) }
        content.addView(sub)
        when (section) {
            "Albums" -> tracks.groupBy { it.album }.toSortedMap().forEach { (name, songs) -> libraryRow(name, "${songs.first().artist}  ·  ${songs.size} tracks", songs.first()) { playTracks(songs, 0) } }
            "Artists" -> tracks.groupBy { it.artist }.toSortedMap().forEach { (name, songs) -> libraryRow(name, "${songs.size} tracks", songs.first()) { playTracks(songs, 0) } }
            "Genres" -> tracks.groupBy { it.genre }.toSortedMap().forEach { (name, songs) -> libraryRow(name, "${songs.size} tracks", songs.first()) { playTracks(songs, 0) } }
            else -> tracks.forEach { track -> libraryRow(track.title, track.artist, track) { playTracks(tracks, tracks.indexOf(track)) } }
        }
        if (tracks.isEmpty()) content.addView(emptyState("No songs found. Allow music access or add audio files to your phone."))
    }

    private fun libraryRow(title: String, subtitle: String, track: Track, action: () -> Unit) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(12, 10, 12, 10); background = rounded(palette.panel, 18); setOnClickListener { action() } }
        box.addView(artwork(track, 52), LinearLayout.LayoutParams(52, 52))
        val textBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(12, 0, 4, 0) }
        textBox.addView(label(title, 15f, true, palette.text)); textBox.addView(label(subtitle, 12f, false, palette.muted).apply { setPadding(0, 4, 0, 0) })
        box.addView(textBox, LinearLayout.LayoutParams(0, -2, 1f))
        box.addView(chip("＋", palette.accent) { addTrackToPlaylist(track) })
        content.addView(box, marginParams(top = 5, bottom = 5))
    }

    private fun showNowPlaying() {
        clearContent()
        nowScreenVisible = true
        val art = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(palette.panel, 22)
        }
        nowArtwork = art
        content.addView(art, LinearLayout.LayoutParams(-1, (resources.displayMetrics.widthPixels - 72).coerceAtMost(dp(360))).apply {
            setMargins(6, dp(8), 6, dp(18))
        })
        content.addView(label("NOW PLAYING", 12f, true, palette.accent).apply { gravity = Gravity.CENTER })
        nowTitle = label("Loading song…", 22f, true, palette.text).apply { gravity = Gravity.CENTER; setPadding(4, 8, 4, 3) }
        content.addView(nowTitle)
        nowArtist = label("", 15f, false, palette.muted).apply { gravity = Gravity.CENTER; setPadding(4, 0, 4, 12) }
        content.addView(nowArtist)
        nowSeek = SeekBar(this).apply {
            progressTintList = android.content.res.ColorStateList.valueOf(palette.accent)
            thumbTintList = android.content.res.ColorStateList.valueOf(palette.accent)
            max = 1000
        }
        content.addView(nowSeek)
        nowTime = label("0:00                                      0:00", 11f, false, palette.muted)
        content.addView(nowTime)
        nowSeek?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, value: Int, fromUser: Boolean) {
                if (fromUser) player?.let { if (it.duration > 0) it.seekTo(it.duration * value / 1000L) }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        val controls = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(10)) }
        controls.addView(chip("⏮", palette.text) { player?.seekToPreviousMediaItem() }, LinearLayout.LayoutParams(0, dp(54), 1f))
        nowPlayPause = chip("▶  Play", palette.accent) { player?.let { if (it.isPlaying) it.pause() else it.play() } }
        controls.addView(nowPlayPause, LinearLayout.LayoutParams(0, dp(54), 1f))
        controls.addView(chip("⏭", palette.text) { player?.seekToNextMediaItem() }, LinearLayout.LayoutParams(0, dp(54), 1f))
        content.addView(controls)
        val extras = LinearLayout(this).apply { gravity = Gravity.CENTER; orientation = LinearLayout.HORIZONTAL }
        extras.addView(chip("Shuffle", palette.text) { player?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } })
        extras.addView(chip("Repeat", palette.text) { player?.let { it.repeatMode = (it.repeatMode + 1) % 3 } })
        extras.addView(chip("＋ Playlist", palette.text) { currentTrack()?.let { addTrackToPlaylist(it) } })
        extras.addView(chip("A–B Loop", palette.text) { setAbRepeat() })
        content.addView(extras)
        content.addView(chip("← Back to library", palette.accent) { nowScreenVisible = false; showSongs() }, marginParams(top = 12, bottom = 8))
        updateNowPlayingDetails()
        startProgressUpdates()
    }

    private fun currentTrack(): Track? {
        val uri = player?.currentMediaItem?.localConfiguration?.uri ?: return null
        return tracks.firstOrNull { it.uri == uri }
    }

    private fun updateNowPlayingDetails() {
        val p = player ?: return
        val metadata = p.mediaMetadata
        nowTitle?.text = metadata.title?.toString() ?: "No song selected"
        nowArtist?.text = metadata.artist?.toString() ?: "Choose a song from your library"
        nowPlayPause?.text = if (p.isPlaying) "❚❚  Pause" else "▶  Play"
        val track = currentTrack()
        val artUri = track?.artwork ?: metadata.artworkUri
        nowArtwork?.let { image ->
            image.setImageURI(null)
            if (artUri != null) {
                try { image.setImageURI(artUri) } catch (_: Exception) { image.setImageResource(android.R.drawable.ic_media_play) }
            } else image.setImageResource(android.R.drawable.ic_media_play)
        }
        updateProgress()
    }

    private fun startProgressUpdates() {
        handler.removeCallbacks(progressRunnable)
        handler.post(progressRunnable)
    }

    private val progressRunnable = object : Runnable {
        override fun run() {
            if (!nowScreenVisible) return
            updateProgress()
            handler.postDelayed(this, 1000)
        }
    }

    private fun updateProgress() {
        val p = player ?: return
        val duration = p.duration.takeIf { it > 0 } ?: 0L
        nowSeek?.let { if (!it.isPressed) it.progress = if (duration > 0) (p.currentPosition * 1000L / duration).toInt() else 0 }
        nowTime?.text = "${formatTime(p.currentPosition)}                                      ${formatTime(duration)}"
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun formatTime(ms: Long): String { val total = (ms / 1000).toInt(); return String.format("%d:%02d", total / 60, total % 60) }

    private fun playTracks(source: List<Track>, index: Int) {
        val p = player ?: run { status.text = "Player is starting. Try again in a moment."; return }
        if (source.isEmpty()) return
        val items = source.map { t -> MediaItem.Builder().setUri(t.uri).setMediaMetadata(MediaMetadata.Builder().setTitle(t.title).setArtist(t.artist).setAlbumTitle(t.album).setArtworkUri(t.artwork).build()).build() }
        p.setMediaItems(items, index.coerceIn(0, items.lastIndex), 0L); p.prepare(); p.play()
        status.text = "Playing: ${source[index.coerceIn(0, source.lastIndex)].title}"
        showNowPlaying()
    }

    private fun addTrackToPlaylist(track: Track) {
        val names = playlists.keys.toTypedArray()
        AlertDialog.Builder(this).setTitle("Add to playlist").setItems(names) { _, which -> playlists[names[which]]?.add(track); status.text = "Added to ${names[which]}" }
            .setPositiveButton("New playlist") { _, _ -> createPlaylist(track) }.show()
    }

    private fun createPlaylist(track: Track? = null) {
        val input = EditText(this).apply { hint = "Playlist name" }
        AlertDialog.Builder(this).setTitle("Create playlist").setView(input).setPositiveButton("Create") { _, _ ->
            val name = input.text.toString().trim(); if (name.isNotEmpty()) { playlists[name] = mutableListOf<Track>().also { if (track != null) it.add(track) }; showPlaylists() }
        }.setNegativeButton("Cancel", null).show()
    }

    private fun showPlaylists() {
        nowScreenVisible = false; handler.removeCallbacks(progressRunnable)
        clearContent(); content.addView(chip("＋  Create playlist", palette.accent) { createPlaylist() })
        playlists.forEach { (name, songs) ->
            val box = card(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(14, 12, 14, 12) })
            box.addView(label(name, 17f, true, palette.text)); box.addView(label("${songs.size} songs", 12f, false, palette.muted).apply { setPadding(0, 4, 0, 0) })
            box.setOnClickListener { showPlaylistContents(name) }; content.addView(box, marginParams(top = 8))
        }
        if (playlists.isEmpty()) content.addView(emptyState("Create a playlist to organise your music."))
    }

    private fun showPlaylistContents(name: String) {
        clearContent(); content.addView(label(name, 21f, true, palette.text).apply { setPadding(4, 8, 4, 10) })
        val songs = playlists[name] ?: return
        content.addView(chip("＋ Add songs from library", palette.accent) { showSongs() })
        songs.toList().forEachIndexed { i, t ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(10, 8, 6, 8); background = rounded(palette.panel, 16) }
            row.addView(artwork(t, 44), LinearLayout.LayoutParams(44, 44))
            val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(10, 0, 4, 0) }
            labels.addView(label(t.title, 14f, true, palette.text)); labels.addView(label(t.artist, 12f, false, palette.muted))
            row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f)); row.addView(chip("×", palette.text) { songs.remove(t); showPlaylistContents(name) })
            row.setOnClickListener { playTracks(songs, i) }; content.addView(row, marginParams(top = 4, bottom = 4))
        }
        content.addView(chip("← Playlists", palette.accent) { showPlaylists() })
    }

    private fun showRadio() {
        nowScreenVisible = false; handler.removeCallbacks(progressRunnable)
        clearContent(); content.addView(chip("＋ Add internet radio station", palette.accent) { addRadio() })
        radio.forEach { (name, url) -> libraryTextRow(name, url) { player?.let { it.setMediaItem(MediaItem.fromUri(url)); it.prepare(); it.play(); status.text = "Playing radio: $name" } } }
        if (radio.isEmpty()) content.addView(emptyState("No stations saved. Add a station name and direct stream URL."))
    }

    private fun addRadio() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16, 8, 16, 0) }
        val name = EditText(this).apply { hint = "Station name" }; val url = EditText(this).apply { hint = "Stream URL (https://...)" }
        box.addView(name); box.addView(url)
        AlertDialog.Builder(this).setTitle("Add radio station").setView(box).setPositiveButton("Save") { _, _ ->
            val n = name.text.toString().trim(); val u = url.text.toString().trim()
            if (n.isNotEmpty() && (u.startsWith("https://") || u.startsWith("http://"))) { radio.add(n to u); showRadio() } else status.text = "Enter a station name and valid stream URL."
        }.setNegativeButton("Cancel", null).show()
    }

    private fun showSettings() {
        nowScreenVisible = false; handler.removeCallbacks(progressRunnable)
        clearContent(); content.addView(label("APPEARANCE", 12f, true, palette.muted).apply { setPadding(4, 8, 4, 8) })
        listOf("White & Sky Blue", "Black & Sky Blue", "Metallic Gray & Sky Blue").forEachIndexed { i, name ->
            val selected = i == currentTheme
            content.addView(chip(name + if (selected) "   ✓" else "", if (selected) palette.accent else palette.text) {
                currentTheme = i; getSharedPreferences("pro_media", MODE_PRIVATE).edit().putInt("theme", i).apply(); rebuildForTheme()
            }, LinearLayout.LayoutParams(-1, 50))
        }
        content.addView(chip("Rescan music library", palette.text) { scanMusic() }, marginParams(top = 12))
        content.addView(chip("About Pro-Media", palette.text) { AlertDialog.Builder(this).setMessage("Pro-Media 1.2.0\nYour sound. Your space.").setPositiveButton("OK", null).show() })
    }

    private fun rebuildForTheme() { buildShell(); showSettings() }

    private fun libraryTextRow(title: String, subtitle: String, action: () -> Unit) {
        val box = card(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(14, 13, 14, 13); addView(label(title, 15f, true, palette.text)); addView(label(subtitle, 12f, false, palette.muted)) })
        box.setOnClickListener { action() }; content.addView(box, marginParams(top = 5))
    }

    private fun artwork(track: Track, size: Int): ImageView = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = rounded(palette.panel, 12); loadArtwork(this, track) }
    private fun loadArtwork(view: ImageView, track: Track) {
        try { view.setImageURI(track.artwork); if (view.drawable == null) view.setImageResource(android.R.drawable.ic_media_play) }
        catch (_: Exception) { view.setImageResource(android.R.drawable.ic_media_play) }
    }
    private fun emptyState(message: String) = label(message, 14f, false, palette.muted).apply { gravity = Gravity.CENTER; setPadding(18, 36, 18, 36) }
    private fun clearContent() { content.removeAllViews() }
    private fun label(textValue: String, size: Float, bold: Boolean, color: Int) = TextView(this).apply { text = textValue; textSize = size; setTextColor(color); if (bold) setTypeface(typeface, Typeface.BOLD) }
    private fun chip(textValue: String, color: Int, action: () -> Unit) = TextView(this).apply { text = textValue; textSize = 13f; gravity = Gravity.CENTER; setTextColor(color); setPadding(10, 8, 10, 8); background = rounded(palette.panel, 16); setOnClickListener { action() } }
    private fun card(child: LinearLayout) = child.apply { background = rounded(palette.panel, 22) }
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = radius.toFloat() * resources.displayMetrics.density; setStroke((1 * resources.displayMetrics.density).toInt().coerceAtLeast(1), palette.border) }
    private fun marginParams(top: Int = 0, bottom: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, (top * resources.displayMetrics.density).toInt(), 0, (bottom * resources.displayMetrics.density).toInt()) }
    private fun applyTheme() { root.setBackgroundColor(palette.bg); status.setTextColor(palette.muted); window.statusBarColor = palette.bg; window.navigationBarColor = palette.bg; if (Build.VERSION.SDK_INT >= 23) window.decorView.systemUiVisibility = if (currentTheme == 0) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0 }

    private fun setAbRepeat() { val p = player ?: return; if (abStart < 0) { abStart = p.currentPosition; status.text = "A point set. Tap again at the end." } else if (abEnd < 0) { abEnd = p.currentPosition; if (abEnd <= abStart) { abStart = -1; abEnd = -1; status.text = "End point must be after start." } else {
            status.text = "A–B repeat active. Tap A–B Loop again to clear."
            handler.post(object : Runnable {
                override fun run() {
                    val current = player
                    if (abStart >= 0 && abEnd > abStart && current != null && current.currentPosition >= abEnd) current.seekTo(abStart)
                    if (abStart >= 0 && abEnd > abStart) handler.postDelayed(this, 120)
                }
            })
        } } else { abStart = -1; abEnd = -1; status.text = "A–B repeat cleared." } }

    override fun onDestroy() { handler.removeCallbacks(progressRunnable); player?.removeListener(playerListener); if (::controllerFuture.isInitialized) MediaController.releaseFuture(controllerFuture); super.onDestroy() }
}
