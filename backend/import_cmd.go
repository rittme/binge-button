package main

import (
	"bufio"
	"flag"
	"fmt"
	"os"
	"path/filepath"
	"strconv"
	"strings"

	"comfort-player-backend/config"
	"comfort-player-backend/services"
	"comfort-player-backend/utils"
)

// runImport implements `main import [--force]`: it asks which media folder to
// import and writes its metadata (show.json + season_N.json) to METADATA_DIR.
func runImport(cfg *config.Config, args []string) error {
	fs := flag.NewFlagSet("import", flag.ContinueOnError)
	force := fs.Bool("force", false, "overwrite existing metadata (loses hand edits)")
	if err := fs.Parse(args); err != nil {
		return err
	}

	type candidate struct{ root, name string }
	var candidates []candidate
	for _, root := range cfg.ShowsDirs {
		entries, err := os.ReadDir(root)
		if err != nil {
			fmt.Fprintf(os.Stderr, "skipping %s: %v\n", root, err)
			continue
		}
		for _, e := range entries {
			if !e.IsDir() || strings.HasPrefix(e.Name(), ".") {
				continue
			}
			imported := utils.FileExists(filepath.Join(cfg.MetadataDir, services.Slugify(e.Name()), "show.json"))
			if imported && !*force {
				continue
			}
			candidates = append(candidates, candidate{root, e.Name()})
		}
	}
	if len(candidates) == 0 {
		return fmt.Errorf("no folders left to import in %v (use --force to re-import)", cfg.ShowsDirs)
	}

	for i, c := range candidates {
		fmt.Printf("%3d) %s  (%s)\n", i+1, c.name, c.root)
	}
	fmt.Print("Import which show? ")
	line, _ := bufio.NewReader(os.Stdin).ReadString('\n')
	n, err := strconv.Atoi(strings.TrimSpace(line))
	if err != nil || n < 1 || n > len(candidates) {
		return fmt.Errorf("invalid choice %q", strings.TrimSpace(line))
	}
	c := candidates[n-1]

	seasons, err := services.ScanShow(filepath.Join(c.root, c.name), cfg.VideoFilePattern, cfg.SubtitleFilePattern)
	if err != nil {
		return err
	}
	if len(seasons) == 0 {
		return fmt.Errorf("no episodes found in %s", filepath.Join(c.root, c.name))
	}
	dir, err := services.WriteShowMetadata(cfg.MetadataDir, c.name, seasons, *force)
	if err != nil {
		return err
	}
	total := 0
	for _, eps := range seasons {
		total += len(eps)
	}
	fmt.Printf("Imported %q: %d seasons, %d episodes -> %s\n", c.name, len(seasons), total, dir)
	fmt.Println("Edit the season_N.json files there to fix titles or add descriptions, then pick the show on /settings.")
	return nil
}
