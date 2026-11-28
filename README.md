# Comfort Player

Comfort Player is an Android TV application that plays one TV show in a loop (picked on the server), one episode after the other. This repository contains both the Android frontend (TheOfficer) and the Go backend server.

## Project Structure

```
comfort-player/
├── backend/          # Go backend server
├── TheOfficer/       # Android TV application (Kotlin)
└── media/            # Media files for the server
```

## Features

- **Android TV Optimized**: Built specifically for Android TV with remote control support
- **Continuous Playback**: Automatically plays episodes in sequence
- **State Persistence**: Remembers where you left off across app restarts
- **Subtitle Support**: Automatic subtitle loading for episodes
- **Any Show**: Point it at your Jellyfin/Sonarr library and pick the show on the settings page
- **Remote Control Navigation**: Full D-pad navigation support
- **Brightness Control**: Adjust screen brightness with remote
- **VLC Integration**: Uses VLC media player for robust video playback
- **RESTful API**: Clean backend API for episode management
- **TV / Projector Power-Off**: The server can turn off a paired TV or projector, acting as a network remote

## Backend Server

The backend server is written in Go and provides:

- REST API for episode information and playback state management
- Video streaming with HTTP range request support for seeking
- Subtitle file serving (SRT/VTT)
- JSON-based episode metadata, generated from your media folders
- Persistent playback state storage
- API key authentication
- CORS support
- Web settings page for pairing TVs/projectors and turning them off remotely

### API Endpoints

- `GET /api/show/info` - Get show information and current playback state
- `POST /api/show/state` - Update playback state (current episode and time)
- `GET /api/episode/{id}/video` - Stream episode video
- `GET /api/episode/{id}/subtitle` - Get episode subtitle
- `GET /api/settings/shows` - List imported shows and the current one
- `POST /api/settings/shows/current` - Switch show with `{"id": "the-office-us"}` (resets the position)
- `GET /settings` - Settings page (see [TV & Projector Power-Off](#tv--projector-power-off))
- `GET /api/settings/devices` - List devices that have used the server
- `POST /api/settings/devices/{id}` - Update a device, e.g. `{"isProjector": true}`
- `DELETE /api/settings/devices/{id}` - Forget a device
- `POST /api/settings/devices/{id}/pair/start` - Start pairing (the TV shows a code)
- `POST /api/settings/devices/{id}/pair/finish` - Finish pairing with `{"code": "ABC123"}`
- `POST /api/settings/devices/{id}/power-off` - Turn a device off
- `POST /api/remote/power-off` - Turn off the device making the request

### Running the Backend Server

1. Ensure you have Go 1.25 or later installed
2. Navigate to the `backend` directory
3. Run the initialization script:
   ```bash
   ./init.sh
   ```
4. Start the server:
   ```bash
   ./start_server.sh
   ```
5. To stop the server:
   ```bash
   ./stop_server.sh
   ```

### Backend Configuration

Configure using environment variables:

- `PORT` - HTTP port for the whole server: API, video streaming and the settings page (default: 8080)
- `SHOWS_DIRS` - Comma-separated media roots. Each subfolder is one show's media (default: ../media)
- `METADATA_DIR` - Show metadata, one folder per show (default: ./data/shows)
- `API_KEY` - API key for authentication (default: your-secret-token)
- `VIDEO_FILE_PATTERN` - Pattern for video files (default: *.mp4,*.mkv,*.avi)
- `SUBTITLE_FILE_PATTERN` - Pattern for subtitle files (default: *.srt,*.vtt)
- `SETTINGS_FILE` - File storing server settings such as known devices (default: ./data/settings.json)
- `REMOTE_CERT_DIR` - Directory for the TV-remote client certificate (default: ./data/atvremote)

### TV & Projector Power-Off

An Android app can't turn off the TV it runs on. The server does it instead, by acting as a network remote over the Android TV Remote protocol v2 (via [atvremote](https://github.com/jkiddo/atvremote)).

1. Open the app on the TV once, so the server sees the device.
2. Open `http://<server-ip>:<PORT>/settings` in a browser. The default is `http://<server-ip>:8080/settings`.
3. Click **Pair** next to the device, then type the 6-character code the TV shows.
4. If the device is a projector, tick **It's a projector**. Power-off then presses POWER twice to get past the power menu. The wait between presses defaults to 1 second; raise **Delay between presses** if the projector only shows the menu.
5. Click **Turn off** to test.

Once paired, TheOfficer's sleep timer uses this automatically. When the fade-out ends, the app calls `POST /api/remote/power-off`, and the server turns that device off. If the device isn't paired or can't be reached, the app falls back to locking the screen (needs the accessibility service).

Notes:
- **Device identity:** Android TVs are identified by MAC address, read from their remote service. They keep their pairing and settings when their IP changes. Other devices are tracked by IP.
- **Network:** the server must reach the TV on TCP ports **6466** and **6467**.
- **Reverse proxy:** behind a reverse proxy, the server takes the real client IP from the `X-Real-IP` / `X-Forwarded-For` headers it forwards. If the devices still show a `172.x` address, make sure your proxy sends those headers.
- **Stale entries:** use **Forget** on the settings page to remove devices you no longer use or that have the wrong IP.
- **Storage:** settings live in `data/settings.json`, with one section per feature. The client certificate in `data/atvremote/` holds a private key; both are git-ignored.
- **No login:** the settings page has no login yet, so keep the server on your local network.

## Android TV Application (TheOfficer)

The Android app is built with Kotlin and uses:
- **VLC Media Player**: For robust video playback
- **Jetpack Compose**: Modern Android UI toolkit
- **Retrofit**: For HTTP API communication
- **ViewModel**: For lifecycle-aware data management
- **Android TV Support**: Optimized for TV navigation

### Building the Android App

1. Install Android Studio (latest version recommended)
2. Open the `TheOfficer` directory as an Android Studio project
3. Sync project with Gradle files
4. Build and run on an Android TV device or emulator (API 31+)

Or build a debug APK from the command line:
```bash
cd TheOfficer
./build_apk.sh            # outputs TheOfficer/TheOfficer-debug.apk
adb install -r TheOfficer-debug.apk
```
Gradle 8.x needs a JDK between 17 and 24. If your default Java is newer, point `JAVA_HOME` at an older JDK, for example the JetBrains Runtime 21:
`JAVA_HOME=~/Library/Java/JavaVirtualMachines/jbr-21.0.11/Contents/Home ./build_apk.sh`

### Android TV Features

- **Remote Control Navigation**: Full D-pad support for navigation
- **Auto-hide Controls**: UI controls automatically hide during playback
- **Episode Navigation**: Previous/Next episode buttons
- **Brightness Control**: Adjust brightness using D-pad up/down
- **Playback Resume**: Automatically resumes from last position
- **Subtitle Support**: Automatically loads subtitles if available

## Shows: media and metadata

The server can play any series on disk. One show is **current** at a time, picked on the settings page. A show has two parts, kept in different places:

| | Media | Metadata |
|---|---|---|
| What | the video and subtitle files | the episode list: titles, descriptions, intro/outro times, and where each file is |
| Where | any subfolder of a `SHOWS_DIRS` root, e.g. your Jellyfin/Sonarr TV library (can be read-only) | one folder per show in `METADATA_DIR` (default `data/shows`) |

The server only plays what the metadata lists. It never scans the media while it runs.

### Supported media layouts

```
/tv/The Office (US)/                       # Sonarr / Jellyfin naming
└── Season 01/
    ├── The Office (US) - S01E01 - Pilot.mkv
    └── The Office (US) - S01E01 - Pilot.en.srt   # sidecar subtitle (language tag optional)

media/The Office/                          # legacy layout
├── season-01/episode-01.mp4
└── subtitles/season-01/episode-01.srt
```

Specials (season 0) and files without a season/episode number (extras, trailers) are ignored.

### Importing a show

```bash
docker exec -it comfort-player ./main import      # or: cd backend && go run . import
```

The command lists the media folders that don't have metadata yet and asks which one to import. It then writes:

```
data/shows/the-office-us/
├── show.json        {"name": "The Office (US)", "media": "The Office (US)"}
├── season_1.json
└── season_2.json
```

Each `season_N.json` is an array of episodes:

```json
[
  {
    "id": "S01E01",
    "title": "Pilot",
    "description": "",
    "file": "Season 01/The Office (US) - S01E01 - Pilot.mkv",
    "subtitle": "Season 01/The Office (US) - S01E01 - Pilot.en.srt",
    "introStartMs": 21000,
    "introEndMs": 51000
  }
]
```

- `file` and `subtitle` are relative to the show's media folder. `media` in `show.json` is a folder name looked up in each `SHOWS_DIRS` root in order.
- Titles come from the filename (the text after `SxxEyy - `). Edit the JSON by hand to fix titles or add descriptions. `name` in `show.json` is what the settings page shows.
- Intro/outro times come from [`tools/intro_detect`](tools/intro_detect/README.md).
- Re-running the import on a show that already has metadata needs `--force` and overwrites your hand edits.

The API exposes episodes as `<showId>_S01E01` (e.g. `the-office-us_S01E01`).

### Switching shows

Pick the show on `/settings` → **Show**. Switching starts the new show from its first episode. The TV picks it up the next time the app starts. Until then, the TV's position updates for the old show are rejected (`409`), so they can't overwrite the new position.

### Migrating from the single-show layout

1. Move `media/shows/season-*` and `media/subtitles` into one show folder, e.g. `media/The Office/`.
2. Run `./main import` and pick it.
3. Copy titles and intro/outro times from the old `media/shows/season_*.json` files into the new `data/shows/the-office/season_*.json` files (the IDs are now `S01E01` instead of `Show_S01E01`).
4. Delete `data/state.json`. The position now lives in `data/settings.json` and starts at the first episode.

## Development Setup

### Prerequisites

- **Backend**: Go 1.25+
- **Android App**: Android Studio (latest), Android SDK 31+
- **Media**: Video files and optional subtitle files

### Quick Start

1. **Clone the repository**:
   ```bash
   git clone https://github.com/rittme/comfort-player.git
   cd comfort-player
   ```

2. **Set up the backend**:
   ```bash
   cd backend
   ./init.sh
   ./start_server.sh
   ```

3. **Add a show**: put a series folder under `media/` (see [Shows: media and metadata](#shows-media-and-metadata)), then run `go run . import` in `backend/`

4. **Build and run the Android app**:
   - Open `TheOfficer` in Android Studio
   - Configure the API endpoint in `ApiService.kt`
   - Build and deploy to Android TV device/emulator

## Testing

### Backend Testing
Test the backend API using the provided script:
```bash
cd backend
./test_api.sh
```

### Android Testing
- Use Android Studio's built-in emulator for Android TV
- Test with physical Android TV device for best experience
- Verify remote control navigation works correctly

## Configuration Files

### Network Security (Android)
The app includes network security configuration for HTTP connections in:
`TheOfficer/app/src/main/res/xml/network_security_config.xml`

### API Configuration
Update the base URL in `ApiService.kt` to match your server:
```kotlin
private const val BASE_URL = "http://your-server-ip:8080/"
```

## Troubleshooting

### Common Issues

1. **Video not playing**: Check file paths in JSON files and ensure media files exist
2. **Subtitles not loading**: Verify subtitle files match episode filenames
3. **Network errors**: Check server URL configuration and network connectivity
4. **Device missing from the settings page**: Open the app on the TV so it calls the server. Requests from the server machine itself (localhost) are ignored.
5. **Pairing or power-off fails with "could not reach"**: Make sure the TV is on the same network and its ports 6466/6467 are reachable from the server.
6. **Android TV navigation**: Ensure D-pad navigation is working in emulator/device

### Logs

- **Backend**: Check console output for Go server logs
- **Android**: Use Android Studio's Logcat with tag "PlayerActivity"

## Contributing

1. Fork the repository
2. Create a feature branch
3. Make your changes
4. Test thoroughly on both backend and Android app
5. Submit a pull request

## License

This project is open source and available under the MIT License.
