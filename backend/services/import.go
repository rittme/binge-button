package services

import (
	"fmt"
	"log"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strconv"
	"strings"

	"comfort-player-backend/models"
	"comfort-player-backend/utils"
)

var (
	sxxeyyRe        = regexp.MustCompile(`(?i)S(\d+)E(\d+)`)
	legacySeasonRe  = regexp.MustCompile(`(?i)season[ _-]?(\d+)`)
	legacyEpisodeRe = regexp.MustCompile(`(?i)episode[ _-]?(\d+)`)
	titleRe         = regexp.MustCompile(`(?i)S\d+E\d+(?:-?E\d+)*\s+-\s+(.+)$`)
	slugRe          = regexp.MustCompile(`[^a-z0-9]+`)
)

// Slugify turns a folder name into a show ID: "The Office (US)" -> "the-office-us".
func Slugify(name string) string {
	return strings.Trim(slugRe.ReplaceAllString(strings.ToLower(name), "-"), "-")
}

// ScanShow builds episode metadata from the video files in mediaDir, grouped
// by season. It understands Sonarr/Jellyfin names ("Show - S01E02 - Title.mkv")
// and the legacy "season-01/episode-02.mp4" layout. Specials (season 0) and
// files it can't number are skipped.
func ScanShow(mediaDir, videoPattern, subtitlePattern string) (map[int][]models.EpisodeInfo, error) {
	videos, err := utils.FindFiles(mediaDir, videoPattern)
	if err != nil {
		return nil, err
	}
	subtitles, err := utils.FindFiles(mediaDir, subtitlePattern)
	if err != nil {
		return nil, err
	}
	sort.Strings(videos)
	sort.Strings(subtitles)

	seasons := map[int][]models.EpisodeInfo{}
	seen := map[string]string{}
	for _, video := range videos {
		base := strings.TrimSuffix(filepath.Base(video), filepath.Ext(video))
		season, episode, ok := parseEpisode(filepath.Base(filepath.Dir(video)), base)
		if !ok {
			log.Printf("import: skipping %s (no season/episode number)", video)
			continue
		}
		if season == 0 {
			continue
		}
		id := fmt.Sprintf("S%02dE%02d", season, episode)
		if prev, dup := seen[id]; dup {
			log.Printf("import: skipping %s, %s already uses %s", video, prev, id)
			continue
		}
		seen[id] = video

		ep := models.EpisodeInfo{ID: id, File: relSlash(mediaDir, video)}
		if m := titleRe.FindStringSubmatch(base); m != nil {
			ep.Title = strings.TrimSpace(m[1])
		}
		if sub := findSubtitle(mediaDir, video, base, season, episode, subtitles); sub != "" {
			ep.Subtitle = relSlash(mediaDir, sub)
		}
		seasons[season] = append(seasons[season], ep)
	}
	for _, eps := range seasons {
		sort.Slice(eps, func(i, j int) bool { return eps[i].ID < eps[j].ID })
	}
	return seasons, nil
}

// WriteShowMetadata writes show.json and season_N.json for a show into
// metadataDir/<slug>. It refuses to overwrite existing metadata unless force is
// set, so hand-edited titles and intro times are never lost by accident.
func WriteShowMetadata(metadataDir, mediaFolder string, seasons map[int][]models.EpisodeInfo, force bool) (string, error) {
	dir := filepath.Join(metadataDir, Slugify(mediaFolder))
	showFile := filepath.Join(dir, "show.json")
	if utils.FileExists(showFile) && !force {
		return "", fmt.Errorf("%s already exists (use --force to overwrite)", showFile)
	}
	if err := utils.WriteJSON(showFile, models.Show{Name: mediaFolder, Media: mediaFolder}); err != nil {
		return "", err
	}
	for n, eps := range seasons {
		if err := utils.WriteJSON(filepath.Join(dir, "season_"+strconv.Itoa(n)+".json"), eps); err != nil {
			return "", err
		}
	}
	return dir, nil
}

func parseEpisode(dirName, base string) (season, episode int, ok bool) {
	if m := sxxeyyRe.FindStringSubmatch(base); m != nil {
		season, _ = strconv.Atoi(m[1])
		episode, _ = strconv.Atoi(m[2])
		return season, episode, true
	}
	ms, me := legacySeasonRe.FindStringSubmatch(dirName), legacyEpisodeRe.FindStringSubmatch(base)
	if ms == nil || me == nil {
		return 0, 0, false
	}
	season, _ = strconv.Atoi(ms[1])
	episode, _ = strconv.Atoi(me[1])
	return season, episode, true
}

// findSubtitle prefers a sidecar next to the video ("<base>.srt", then
// "<base>.<lang>.srt"), then the legacy "subtitles/season-XX/episode-YY.*" tree.
func findSubtitle(mediaDir, video, base string, season, episode int, subtitles []string) string {
	dir := filepath.Dir(video)
	var tagged string
	for _, sub := range subtitles {
		if filepath.Dir(sub) != dir {
			continue
		}
		name := strings.TrimSuffix(filepath.Base(sub), filepath.Ext(sub))
		if name == base {
			return sub
		}
		if tagged == "" && strings.HasPrefix(name, base+".") {
			tagged = sub
		}
	}
	if tagged != "" {
		return tagged
	}
	for _, ext := range []string{".srt", ".vtt"} {
		legacy := filepath.Join(mediaDir, "subtitles", fmt.Sprintf("season-%02d", season), fmt.Sprintf("episode-%02d%s", episode, ext))
		if _, err := os.Stat(legacy); err == nil {
			return legacy
		}
	}
	return ""
}

func relSlash(dir, path string) string {
	rel, _ := filepath.Rel(dir, path)
	return filepath.ToSlash(rel)
}
