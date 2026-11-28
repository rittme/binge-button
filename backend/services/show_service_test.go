package services

import (
	"errors"
	"os"
	"path/filepath"
	"reflect"
	"testing"

	"comfort-player-backend/config"
	"comfort-player-backend/models"
	"comfort-player-backend/store"
	"comfort-player-backend/utils"
)

func touch(t *testing.T, path string) {
	t.Helper()
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(path, nil, 0o644); err != nil {
		t.Fatal(err)
	}
}

const videoPattern, subtitlePattern = "*.mp4,*.mkv,*.avi", "*.srt,*.vtt"

func TestScanShowSonarrLayout(t *testing.T) {
	dir := t.TempDir()
	touch(t, filepath.Join(dir, "Season 01", "The Office (US) - S01E02 - Diversity Day.mkv"))
	touch(t, filepath.Join(dir, "Season 01", "The Office (US) - S01E02 - Diversity Day.en.srt"))
	touch(t, filepath.Join(dir, "Season 01", "The Office (US) - S01E01 - Pilot.mkv"))
	touch(t, filepath.Join(dir, "Season 02", "The Office (US) - S02E01 - The Dundies.mkv"))
	touch(t, filepath.Join(dir, "Season 00", "The Office (US) - S00E01 - Blooper.mkv"))
	touch(t, filepath.Join(dir, "extras", "trailer.mkv"))

	seasons, err := ScanShow(dir, videoPattern, subtitlePattern)
	if err != nil {
		t.Fatal(err)
	}
	want := map[int][]models.EpisodeInfo{
		1: {
			{ID: "S01E01", Title: "Pilot", File: "Season 01/The Office (US) - S01E01 - Pilot.mkv"},
			{ID: "S01E02", Title: "Diversity Day", File: "Season 01/The Office (US) - S01E02 - Diversity Day.mkv",
				Subtitle: "Season 01/The Office (US) - S01E02 - Diversity Day.en.srt"},
		},
		2: {{ID: "S02E01", Title: "The Dundies", File: "Season 02/The Office (US) - S02E01 - The Dundies.mkv"}},
	}
	if !reflect.DeepEqual(seasons, want) {
		t.Fatalf("got %+v\nwant %+v", seasons, want)
	}
}

func TestScanShowLegacyLayout(t *testing.T) {
	dir := t.TempDir()
	touch(t, filepath.Join(dir, "season-01", "episode-01.mp4"))
	touch(t, filepath.Join(dir, "season-01", "episode-02.mp4"))
	touch(t, filepath.Join(dir, "subtitles", "season-01", "episode-01.srt"))

	seasons, err := ScanShow(dir, videoPattern, subtitlePattern)
	if err != nil {
		t.Fatal(err)
	}
	want := map[int][]models.EpisodeInfo{1: {
		{ID: "S01E01", File: "season-01/episode-01.mp4", Subtitle: "subtitles/season-01/episode-01.srt"},
		{ID: "S01E02", File: "season-01/episode-02.mp4"},
	}}
	if !reflect.DeepEqual(seasons, want) {
		t.Fatalf("got %+v\nwant %+v", seasons, want)
	}
}

// newTestShowService imports a legacy show from root a and a Sonarr show from root b.
func newTestShowService(t *testing.T) (*ShowService, *config.Config) {
	t.Helper()
	tmp := t.TempDir()
	cfg := &config.Config{
		ShowsDirs:   []string{filepath.Join(tmp, "a"), filepath.Join(tmp, "b")},
		MetadataDir: filepath.Join(tmp, "meta"),
	}
	touch(t, filepath.Join(tmp, "a", "The Office", "season-01", "episode-01.mp4"))
	touch(t, filepath.Join(tmp, "b", "Parks (2009)", "Season 01", "Parks - S01E01 - Pilot.mkv"))
	touch(t, filepath.Join(tmp, "b", "Parks (2009)", "Season 01", "Parks - S01E01 - Pilot.srt"))
	for _, s := range []struct{ root, name string }{{"a", "The Office"}, {"b", "Parks (2009)"}} {
		seasons, err := ScanShow(filepath.Join(tmp, s.root, s.name), videoPattern, subtitlePattern)
		if err != nil {
			t.Fatal(err)
		}
		if _, err := WriteShowMetadata(cfg.MetadataDir, s.name, seasons, false); err != nil {
			t.Fatal(err)
		}
	}
	return NewShowService(cfg), cfg
}

func TestShowServiceListAndResolve(t *testing.T) {
	s, cfg := newTestShowService(t)

	shows, err := s.ListShows()
	if err != nil {
		t.Fatal(err)
	}
	if len(shows) != 2 || shows[0].ID != "parks-2009" || shows[1].ID != "the-office" {
		t.Fatalf("shows = %+v", shows)
	}

	info, err := s.GetShowInfo("parks-2009")
	if err != nil {
		t.Fatal(err)
	}
	ep := info.Episodes[0]
	if ep.ID != "parks-2009_S01E01" || ep.VideoURL != "/api/episode/parks-2009_S01E01/video" ||
		ep.SubtitleURL != "/api/episode/parks-2009_S01E01/subtitle" || ep.File != "" || ep.Title != "Pilot" {
		t.Fatalf("episode = %+v", ep)
	}

	video, err := s.GetEpisodeVideoPath("the-office_S01E01")
	if err != nil || video != filepath.Join(cfg.ShowsDirs[0], "The Office", "season-01", "episode-01.mp4") {
		t.Fatalf("video = %q, %v", video, err)
	}
	sub, err := s.GetEpisodeSubtitlePath("parks-2009_S01E01")
	if err != nil || sub != filepath.Join(cfg.ShowsDirs[1], "Parks (2009)", "Season 01", "Parks - S01E01 - Pilot.srt") {
		t.Fatalf("subtitle = %q, %v", sub, err)
	}
	if _, err := s.GetEpisodeSubtitlePath("the-office_S01E01"); err == nil {
		t.Fatal("expected error for episode without subtitle")
	}
}

func TestShowServiceRejectsBadIDsAndPaths(t *testing.T) {
	s, cfg := newTestShowService(t)

	// A hand-edited metadata file pointing outside the media folder.
	evil := []models.EpisodeInfo{{ID: "S09E09", File: "../../../etc/passwd"}}
	if err := utils.WriteJSON(filepath.Join(cfg.MetadataDir, "the-office", "season_9.json"), evil); err != nil {
		t.Fatal(err)
	}

	for _, id := range []string{"the-office_S09E09", "nope_S01E01", "S01E01", "../meta_S01E01", "the-office_S05E05"} {
		if path, err := s.GetEpisodeVideoPath(id); err == nil {
			t.Errorf("%s: expected error, got %q", id, path)
		}
	}
	if _, err := s.GetShowInfo("nope"); !errors.Is(err, ErrShowNotFound) {
		t.Errorf("GetShowInfo(nope) err = %v", err)
	}
	if _, err := WriteShowMetadata(cfg.MetadataDir, "The Office", nil, false); err == nil {
		t.Error("expected WriteShowMetadata to refuse overwriting without force")
	}
}

func TestStateServiceShowSwitch(t *testing.T) {
	st, err := store.Open(filepath.Join(t.TempDir(), "settings.json"))
	if err != nil {
		t.Fatal(err)
	}
	s := NewStateService(st)

	if err := s.UpdateState("a_S01E01", 10); !errors.Is(err, ErrOtherShow) {
		t.Fatalf("update with no show: err = %v", err)
	}
	if err := s.SetShow("a"); err != nil {
		t.Fatal(err)
	}
	if err := s.UpdateState("a_S01E02", 42); err != nil {
		t.Fatal(err)
	}
	if got := s.GetState(); got.ShowID != "a" || got.CurrentEpisodeID != "a_S01E02" || got.PlaybackTimeSeconds != 42 {
		t.Fatalf("state = %+v", got)
	}

	if err := s.SetShow("b"); err != nil {
		t.Fatal(err)
	}
	if got := s.GetState(); got.ShowID != "b" || got.CurrentEpisodeID != "" || got.PlaybackTimeSeconds != 0 {
		t.Fatalf("switch did not reset position: %+v", got)
	}
	if err := s.UpdateState("a_S01E03", 5); !errors.Is(err, ErrOtherShow) {
		t.Fatalf("stale update from old show: err = %v", err)
	}
}
