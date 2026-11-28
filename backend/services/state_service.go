package services

import (
	"errors"
	"sync"
	"time"

	"comfort-player-backend/models"
	"comfort-player-backend/store"
)

// ErrOtherShow means a playback update named an episode that isn't from the
// current show, e.g. a TV still playing the show from before a switch.
var ErrOtherShow = errors.New("episode is not from the current show")

const playbackNamespace, playbackKey = "playback", "current"

// StateService keeps the current show and playback position in the settings store.
type StateService struct {
	store *store.Store
	mu    sync.Mutex // serializes read-modify-write of the state
}

// NewStateService creates a new state service
func NewStateService(st *store.Store) *StateService {
	return &StateService{store: st}
}

// GetState returns the current server state (zero value if none is stored yet).
func (s *StateService) GetState() models.ServerState {
	var state models.ServerState
	s.store.Get(playbackNamespace, playbackKey, &state)
	return state
}

// SetShow makes showID the current show and resets the position to its start.
func (s *StateService) SetShow(showID string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.store.Set(playbackNamespace, playbackKey, models.ServerState{ShowID: showID, LastUpdated: time.Now().Unix()})
}

// UpdateState stores the playback position for an episode of the current show.
func (s *StateService) UpdateState(episodeID string, playbackTimeSeconds int64) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	state := s.GetState()
	if state.ShowID == "" || ShowOfEpisode(episodeID) != state.ShowID {
		return ErrOtherShow
	}
	state.CurrentEpisodeID = episodeID
	state.PlaybackTimeSeconds = playbackTimeSeconds
	state.LastUpdated = time.Now().Unix()
	return s.store.Set(playbackNamespace, playbackKey, state)
}
