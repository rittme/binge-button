# Comfort Player Backend

This is the Go backend server for the Comfort Player Android application. It serves TV show episodes and manages playback state for the current show, which plays in a loop. The current show is picked on the settings page.

## Features

- Serve episode information through REST APIs
- Generate episode metadata from your media folders (`go run . import`)
- Persist the current show, episode and playback time in `data/settings.json`
- Stream video files with HTTP range request support for seeking
- Serve subtitle files (SRT/VTT)
- API key authentication
- CORS support

## API Endpoints

### Get Show Information
```
GET /api/show/info
```
Returns information about all episodes and the current playback state.

Response:
```json
{
  "episodes": [
    {
      "id": "the-office_S01E01",
      "title": "The First Episode",
      "videoUrl": "/api/episode/the-office_S01E01/video",
      "subtitleUrl": "/api/episode/the-office_S01E01/subtitle"
    }
  ],
  "currentEpisodeId": "the-office_S01E01",
  "playbackTimeSeconds": 120
}
```

### Update Playback State
```
POST /api/show/state
```
Updates the current episode and playback time. Returns `409` if the episode isn't from the current show.

Request:
```json
{
  "episodeId": "the-office_S01E01",
  "playbackTimeSeconds": 120
}
```

### Stream Episode Video
```
GET /api/episode/{id}/video
```
Streams the video file for the specified episode. Supports HTTP range requests for seeking.

### Get Episode Subtitle
```
GET /api/episode/{id}/subtitle
```
Returns the subtitle file for the specified episode.

## Configuration

The server can be configured using environment variables:

- `PORT` - Server port (default: 8080)
- `SHOWS_DIRS` - Comma-separated media roots. Each subfolder is one show's media (default: ../media)
- `METADATA_DIR` - Show metadata, one folder per show (default: ./data/shows)
- `API_KEY` - API key for authentication (default: your-secret-token)
- `VIDEO_FILE_PATTERN` - Pattern for video files (default: *.mp4,*.mkv,*.avi)
- `SUBTITLE_FILE_PATTERN` - Pattern for subtitle files (default: *.srt,*.vtt)
- `SETTINGS_FILE` - File storing server settings such as known devices (default: ./data/settings.json)
- `REMOTE_CERT_DIR` - Directory for the TV-remote client certificate (default: ./data/atvremote)

## Shows

Media folders (in `SHOWS_DIRS`) and metadata (in `METADATA_DIR`) are separate. Run `go run . import` to create a show's metadata from its media folder. See "Shows: media and metadata" in the main README for the layouts and the JSON format.

## Installation

1. Install Go 1.25 or later
2. Install dependencies:
   ```
   go mod tidy
   ```

## Running the Server

1. Set environment variables as needed
2. Run the server:
   ```
   go run main.go
   ```

Or build and run:
```
go build -o comfort-player-backend
./comfort-player-backend
```

## Authentication

All API endpoints require authentication using an API key in the Authorization header:

```
Authorization: Bearer your-secret-token
```

## State Persistence

The current show, episode and playback time are stored in `data/settings.json` (namespace `playback`). Switching shows resets the position.

## Settings Page & TV Power-Off

Open `http://<server>:8080/settings` in a browser.

The page lists every device that has called `/api/show/*`. If a device is an Android TV, its name and MAC address are read from its remote service, so it keeps its settings when its IP changes.

- **Pair** pairs the server with a device: the TV shows a 6-character code, and you type it into the page. Once paired, the server can act as a network remote for that TV, using the Android TV Remote protocol v2 via [atvremote](https://github.com/jkiddo/atvremote).
- **It's a projector** makes power-off press POWER twice: the first opens the power menu, the second confirms. The wait between them defaults to 1000 ms and can be changed per device (**Delay between presses**) if the second press arrives before the menu is ready.
- **Turn off** sends the power-off to the device right away. It does nothing if the device is already off. After pressing, the server keeps the connection open for up to 10 seconds and waits for the device to report "off". A projector that stays on gets one extra POWER press. The response `result` is `sent` (confirmed off), `already_off`, or `unconfirmed` (keys sent, but the device still reports on).

Endpoints:

| Method | Path | Purpose |
|---|---|---|
| GET | `/api/settings/devices` | List known devices |
| POST | `/api/settings/devices/{id}` | Update a device, e.g. `{"isProjector": true}` |
| DELETE | `/api/settings/devices/{id}` | Forget a device |
| POST | `/api/settings/devices/{id}/pair/start` | Start pairing (TV shows a code) |
| POST | `/api/settings/devices/{id}/pair/finish` | `{"code": "ABC123"}` |
| POST | `/api/settings/devices/{id}/power-off` | Turn a device off |
| POST | `/api/remote/power-off` | Turn off the device making the request (used by TheOfficer's sleep timer) |

Behind a reverse proxy (Nginx Proxy Manager, Traefik, Caddy…): the server reads the client IP from `X-Real-IP` / `X-Forwarded-For`, but only when the request comes from a private or loopback address. Without this, every device would appear with the proxy container's IP (e.g. `172.25.0.2`).

Network requirement: the server must reach the TV on TCP ports **6466** and **6467**. Docker's default bridge network is fine for this.

Settings are stored in `data/settings.json`, with one section per feature (for example `devices`). The client certificate lives in `data/atvremote/`. Both are git-ignored, and the certificate holds a private key.
