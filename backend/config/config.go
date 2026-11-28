package config

import (
	"log"
	"os"
	"path/filepath"
	"strings"
)

// Config holds the application configuration
type Config struct {
	Port              string
	ShowsDirs         []string // media roots; each subfolder holds one show's videos and subtitles
	MetadataDir       string   // one folder per show: show.json + season_N.json
	APIKey            string
	VideoFilePattern  string
	SubtitleFilePattern string
	SettingsFile      string
	RemoteCertDir     string
}

// LoadConfig loads the configuration from environment variables or defaults
func LoadConfig() *Config {
	// Get the current working directory
	cwd, _ := os.Getwd()
	
	// Default to parent directory's media folder
	defaultMediaDir := filepath.Join(filepath.Dir(cwd), "media")
	defaultMetadataDir := filepath.Join(cwd, "data", "shows")
	defaultSettingsFile := filepath.Join(cwd, "data", "settings.json")
	defaultRemoteCertDir := filepath.Join(cwd, "data", "atvremote")
	
	config := &Config{
		Port:              getEnv("PORT", "8080"),
		ShowsDirs:         splitList(getEnv("SHOWS_DIRS", defaultMediaDir)),
		MetadataDir:       getEnv("METADATA_DIR", defaultMetadataDir),
		APIKey:            getEnv("API_KEY", "your-secret-token"),
		VideoFilePattern:  getEnv("VIDEO_FILE_PATTERN", "*.mp4,*.mkv,*.avi"),
		SubtitleFilePattern: getEnv("SUBTITLE_FILE_PATTERN", "*.srt,*.vtt"),
		SettingsFile:      getEnv("SETTINGS_FILE", defaultSettingsFile),
		RemoteCertDir:     getEnv("REMOTE_CERT_DIR", defaultRemoteCertDir),
	}

	log.Printf("%+v\n", config)
	return config
}

// getEnv returns the value of an environment variable or a default value
func getEnv(key, defaultValue string) string {
	if value := os.Getenv(key); value != "" {
		return value
	}
	return defaultValue
}

// splitList splits a comma-separated list, dropping empty entries.
func splitList(v string) []string {
	var out []string
	for _, p := range strings.Split(v, ",") {
		if p = strings.TrimSpace(p); p != "" {
			out = append(out, p)
		}
	}
	return out
}
