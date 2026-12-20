# Pro-Media

Android music and internet-radio player starter project.

- Minimum Android: 8.0 (API 26)
- Package: `com.atusaye.promedia`
- Three themes: White/Sky Blue, Black/Sky Blue, Metallic Gray/Sky Blue
- Scans indexed music from shared internal/external storage using MediaStore
- Media3 playback service for background audio and system media controls
- Custom in-memory playlists and user-added radio stream URLs
- Shuffle, repeat modes and A–B section repeat

## Build
Open this project in Android Studio, or push it to GitHub and run **Actions → Build Pro-Media APK**.
The APK is uploaded as a workflow artifact.

Note: this is the first functional starter build. Playlist and radio-station data currently reset when the app process is cleared; persistent saving, SD-card folder picker, seek bar, and full device testing are planned for the next iteration. Radio URLs must be direct audio stream URLs, not ordinary station web pages.
