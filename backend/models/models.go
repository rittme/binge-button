package models

// EpisodeInfo represents a single episode's information
type EpisodeInfo struct {
	ID           string `json:"id"`                    // "S01E01" in metadata, "<showId>_S01E01" in the API
	Title        string `json:"title"`                 // Optional: "The First Episode"
	Description  string `json:"description,omitempty"` // Optional, filled by hand
	VideoURL     string `json:"videoUrl,omitempty"`
	SubtitleURL  string `json:"subtitleUrl,omitempty"` // URL for the .srt or .vtt file
	File         string `json:"file,omitempty"`        // metadata only: video path relative to the show's media folder
	Subtitle     string `json:"subtitle,omitempty"`    // metadata only: subtitle path relative to the show's media folder
	IntroStartMs *int64 `json:"introStartMs,omitempty"`
	IntroEndMs   *int64 `json:"introEndMs,omitempty"`
	OutroStartMs *int64 `json:"outroStartMs,omitempty"`
	OutroEndMs   *int64 `json:"outroEndMs,omitempty"`
}

// Show is one show's show.json in the metadata dir. ID is its folder name.
type Show struct {
	ID    string `json:"id,omitempty"`
	Name  string `json:"name"`
	Media string `json:"media"` // folder name inside one of the media roots
}

// ShowInfoResponse represents the overall show information and current state
type ShowInfoResponse struct {
	Episodes             []EpisodeInfo `json:"episodes"`
	CurrentEpisodeID     string        `json:"currentEpisodeId"`
	PlaybackTimeSeconds  int64         `json:"playbackTimeSeconds"`
}

// PlaybackStateUpdateRequest represents the state to be sent to the server
type PlaybackStateUpdateRequest struct {
	EpisodeID           string `json:"episodeId"`
	PlaybackTimeSeconds int64  `json:"playbackTimeSeconds"`
}

// ServerState represents the server's current state
type ServerState struct {
	ShowID              string `json:"showId"`
	CurrentEpisodeID    string `json:"currentEpisodeId"`
	PlaybackTimeSeconds int64  `json:"playbackTimeSeconds"`
	LastUpdated         int64  `json:"lastUpdated"` // Unix timestamp
}
