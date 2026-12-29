package store

import (
	"context"
	"database/sql"
	"errors"
	"math/rand/v2"
	"strings"
	"time"

	"vega/internal/model"
)

type FolderRow struct {
	Library    string
	Path       string
	ParentPath string
	Name       string
	Cover      string
	IsPlaylist bool
	ItemCount  int
	TotalCount int
	DurationMS int64
	SortIndex  int
}

type SubtitleRow struct {
	ID          int64
	MediaID     int64
	Source      string
	Label       string
	Lang        string
	Format      string
	StreamIndex int
	FileName    string
	CreatedAt   int64
}

type MediaRow struct {
	ID         int64
	Library    string
	FolderPath string
	FilePath   string
	FileName   string
	Title      string
	Kind       string
	Ext        string
	Size       int64
	Mtime      int64
	DurationMS int64
	Width      int
	Height     int
	VideoCodec string
	AudioCodec string
	Container  string
	PlayMode   string
	Thumb      string
	HDR        bool
	SortIndex  int
	Subtitles  []SubtitleRow
}

type ScanApply struct {
	Library string
	Folders []FolderRow
	Media   []MediaRow
}

type ScanResult struct {
	Added   int
	Updated int
	Removed int
	Folders int
}

// ApplyScan persists one library scan atomically. Rows carrying an ID are
// updated in place so media IDs (and therefore every user's progress) survive
// rescans; rows without an ID are inserted. Anything not touched by this scan
// is removed together with its progress and subtitle rows.
func (s *Store) ApplyScan(ctx context.Context, apply ScanApply) (ScanResult, error) {
	var res ScanResult
	now := time.Now()
	scanID := now.UnixMilli()
	nowSec := now.Unix()
	tx, err := s.DB.BeginTx(ctx, nil)
	if err != nil {
		return res, err
	}
	defer tx.Rollback()

	for _, f := range apply.Folders {
		_, err := tx.ExecContext(ctx,
			`INSERT INTO folders(library, path, parent_path, name, cover, is_playlist, item_count, total_count, duration_ms, sort_index, scan_id)
			 VALUES(?,?,?,?,?,?,?,?,?,?,?)
			 ON CONFLICT(library, path) DO UPDATE SET
			   parent_path=excluded.parent_path, name=excluded.name, cover=excluded.cover,
			   is_playlist=excluded.is_playlist, item_count=excluded.item_count,
			   total_count=excluded.total_count, duration_ms=excluded.duration_ms,
			   sort_index=excluded.sort_index, scan_id=excluded.scan_id`,
			f.Library, f.Path, f.ParentPath, f.Name, f.Cover, boolInt(f.IsPlaylist), f.ItemCount, f.TotalCount, f.DurationMS, f.SortIndex, scanID)
		if err != nil {
			return res, err
		}
		res.Folders++
	}

	for _, m := range apply.Media {
		var id int64
		if m.ID > 0 {
			_, err := tx.ExecContext(ctx,
				`UPDATE media SET library=?, folder_path=?, file_path=?, file_name=?, title=?, kind=?, ext=?,
				   size=?, mtime=?, duration_ms=?, width=?, height=?, video_codec=?, audio_codec=?, container=?,
				   play_mode=?, thumb=?, hdr=?, sort_index=?, scan_id=?, updated_at=? WHERE id=?`,
				m.Library, m.FolderPath, m.FilePath, m.FileName, m.Title, m.Kind, m.Ext,
				m.Size, m.Mtime, m.DurationMS, m.Width, m.Height, m.VideoCodec, m.AudioCodec, m.Container,
				m.PlayMode, m.Thumb, boolInt(m.HDR), m.SortIndex, scanID, nowSec, m.ID)
			if err != nil {
				return res, err
			}
			id = m.ID
			res.Updated++
		} else {
			r, err := tx.ExecContext(ctx,
				`INSERT INTO media(library, folder_path, file_path, file_name, title, kind, ext,
				   size, mtime, duration_ms, width, height, video_codec, audio_codec, container,
				   play_mode, thumb, hdr, sort_index, scan_id, added_at, updated_at)
				 VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)`,
				m.Library, m.FolderPath, m.FilePath, m.FileName, m.Title, m.Kind, m.Ext,
				m.Size, m.Mtime, m.DurationMS, m.Width, m.Height, m.VideoCodec, m.AudioCodec, m.Container,
				m.PlayMode, m.Thumb, boolInt(m.HDR), m.SortIndex, scanID, nowSec, nowSec)
			if err != nil {
				return res, err
			}
			id, _ = r.LastInsertId()
			res.Added++
		}
		if len(m.Subtitles) > 0 || m.ID > 0 {
			if _, err := tx.ExecContext(ctx,
				`DELETE FROM subtitles WHERE media_id=? AND source IN ('external','embedded')`, id); err != nil {
				return res, err
			}
			for _, sub := range m.Subtitles {
				_, err := tx.ExecContext(ctx,
					`INSERT INTO subtitles(media_id, source, label, lang, format, stream_index, file_name, created_at)
					 VALUES(?,?,?,?,?,?,?,?)`,
					id, sub.Source, sub.Label, sub.Lang, sub.Format, sub.StreamIndex, sub.FileName, nowSec)
				if err != nil {
					return res, err
				}
			}
		}
	}

	r1, err := tx.ExecContext(ctx, `DELETE FROM media WHERE library=? AND scan_id<>?`, apply.Library, scanID)
	if err != nil {
		return res, err
	}
	removed, _ := r1.RowsAffected()
	res.Removed = int(removed)
	if _, err := tx.ExecContext(ctx, `DELETE FROM folders WHERE library=? AND scan_id<>?`, apply.Library, scanID); err != nil {
		return res, err
	}
	// playlist_progress rows pointing at deleted media are cleaned up lazily;
	// remove obvious orphans here as well.
	if _, err := tx.ExecContext(ctx,
		`DELETE FROM playlist_progress WHERE media_id NOT IN (SELECT id FROM media)`); err != nil {
		return res, err
	}
	return res, tx.Commit()
}

func boolInt(b bool) int {
	if b {
		return 1
	}
	return 0
}

// ---------- folder queries ----------

const folderCols = `f.library, f.path, f.name, f.cover, f.is_playlist, f.item_count, f.total_count, f.duration_ms`

func scanFolder(sc interface{ Scan(...any) error }) (model.FolderItem, error) {
	var f model.FolderItem
	var isPL int
	err := sc.Scan(&f.Library, &f.Path, &f.Name, &f.Cover, &isPL, &f.ItemCount, &f.TotalCount, &f.DurationMS)
	f.IsPlaylist = isPL == 1
	return f, err
}

func (s *Store) Folder(ctx context.Context, library, path string) (model.FolderItem, error) {
	row := s.DB.QueryRowContext(ctx, `SELECT `+folderCols+` FROM folders f WHERE f.library=? AND f.path=?`, library, path)
	f, err := scanFolder(row)
	if errors.Is(err, sql.ErrNoRows) {
		return f, ErrNotFound
	}
	return f, err
}

func (s *Store) ChildFolders(ctx context.Context, library, parentPath string) ([]model.FolderItem, error) {
	rows, err := s.DB.QueryContext(ctx,
		`SELECT `+folderCols+` FROM folders f WHERE f.library=? AND f.parent_path=? AND f.path<>'' ORDER BY f.sort_index, f.name COLLATE NOCASE, f.path`, library, parentPath)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make([]model.FolderItem, 0)
	for rows.Next() {
		f, err := scanFolder(rows)
		if err != nil {
			return nil, err
		}
		out = append(out, f)
	}
	return out, rows.Err()
}

// PlaylistProgressFor computes the resume state of one playlist for a user.
func (s *Store) PlaylistProgressFor(ctx context.Context, userID int64, library, folderPath string) (*model.PlaylistProgress, error) {
	var p model.PlaylistProgress
	var completed int
	var sortIndex int
	err := s.DB.QueryRowContext(ctx,
		`SELECT pp.media_id, COALESCE(mp.position_ms,0), COALESCE(NULLIF(mp.duration_ms,0), m.duration_ms),
		        COALESCE(mp.completed,0), pp.updated_at, m.sort_index
		 FROM playlist_progress pp
		 JOIN media m ON m.id=pp.media_id AND m.library=pp.library AND m.folder_path=pp.folder_path
		 LEFT JOIN media_progress mp ON mp.user_id=pp.user_id AND mp.media_id=pp.media_id
		 WHERE pp.user_id=? AND pp.library=? AND pp.folder_path=?`, userID, library, folderPath).
		Scan(&p.MediaID, &p.PositionMS, &p.DurationMS, &completed, &p.UpdatedAt, &sortIndex)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	p.Completed = completed == 1
	var count int
	if err := s.DB.QueryRowContext(ctx,
		`SELECT COUNT(*) FROM media WHERE library=? AND folder_path=?`, library, folderPath).Scan(&count); err != nil {
		return nil, err
	}
	var index int
	if err := s.DB.QueryRowContext(ctx,
		`SELECT COUNT(*) FROM media WHERE library=? AND folder_path=? AND (sort_index < ? OR (sort_index = ? AND id <= ?))`,
		library, folderPath, sortIndex, sortIndex, p.MediaID).Scan(&index); err != nil {
		return nil, err
	}
	p.TrackCount = count
	p.TrackIndex = index
	p.Percent = playlistPercent(index, count, p.PositionMS, p.DurationMS, p.Completed)
	return &p, nil
}

func playlistPercent(index, count int, pos, dur int64, completed bool) float64 {
	if count <= 0 {
		return 0
	}
	if index <= 0 {
		index = 1
	}
	frac := 0.0
	if completed {
		frac = 1
	} else if dur > 0 {
		frac = float64(pos) / float64(dur)
		if frac < 0 {
			frac = 0
		}
		if frac > 1 {
			frac = 1
		}
	}
	pct := (float64(index-1) + frac) / float64(count) * 100
	if pct < 0 {
		pct = 0
	}
	if pct > 100 {
		pct = 100
	}
	return pct
}

// AttachFolderProgress fills Progress on playlist folders for the folder grid.
func (s *Store) AttachFolderProgress(ctx context.Context, userID int64, folders []model.FolderItem) {
	s.attachFolderProgress(ctx, userID, folders)
}

// attachFolderProgress fills Progress on playlist folders for the folder grid.
func (s *Store) attachFolderProgress(ctx context.Context, userID int64, folders []model.FolderItem) {
	for i := range folders {
		if !folders[i].IsPlaylist {
			continue
		}
		p, err := s.PlaylistProgressFor(ctx, userID, folders[i].Library, folders[i].Path)
		if err == nil && p != nil {
			folders[i].Progress = p
		}
	}
}

// ---------- media queries ----------

const mediaCols = `m.id, m.library, m.folder_path, m.title, m.file_name, m.kind, m.ext, m.size, m.duration_ms,
	m.width, m.height, m.video_codec, m.audio_codec, m.container, m.play_mode, m.thumb, m.added_at`

func scanMediaItem(sc interface{ Scan(...any) error }) (model.MediaItem, error) {
	var m model.MediaItem
	err := sc.Scan(&m.ID, &m.Library, &m.FolderPath, &m.Title, &m.FileName, &m.Kind, &m.Ext, &m.Size, &m.DurationMS,
		&m.Width, &m.Height, &m.VideoCodec, &m.AudioCodec, &m.Container, &m.PlayMode, &m.Thumb, &m.AddedAt)
	return m, err
}

// MediaInFolder lists media directly inside a folder with per-user progress.
func (s *Store) MediaInFolder(ctx context.Context, library, folderPath string, userID int64) ([]model.MediaItem, error) {
	rows, err := s.DB.QueryContext(ctx,
		`SELECT `+mediaCols+`, mp.position_ms, mp.duration_ms, mp.completed, mp.updated_at
		 FROM media m LEFT JOIN media_progress mp ON mp.user_id=? AND mp.media_id=m.id
		 WHERE m.library=? AND m.folder_path=? ORDER BY m.sort_index, m.id`, userID, library, folderPath)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make([]model.MediaItem, 0)
	for rows.Next() {
		var m model.MediaItem
		var pos, dur sql.NullInt64
		var comp sql.NullInt64
		var upd sql.NullInt64
		if err := rows.Scan(&m.ID, &m.Library, &m.FolderPath, &m.Title, &m.FileName, &m.Kind, &m.Ext, &m.Size, &m.DurationMS,
			&m.Width, &m.Height, &m.VideoCodec, &m.AudioCodec, &m.Container, &m.PlayMode, &m.Thumb, &m.AddedAt,
			&pos, &dur, &comp, &upd); err != nil {
			return nil, err
		}
		if upd.Valid {
			p := &model.MediaProgress{PositionMS: pos.Int64, DurationMS: dur.Int64, Completed: comp.Int64 == 1, UpdatedAt: upd.Int64}
			if p.DurationMS == 0 {
				p.DurationMS = m.DurationMS
			}
			m.Progress = p
		}
		out = append(out, m)
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}
	for i := range out {
		out[i].Index = i + 1
	}
	return out, nil
}

func (s *Store) MediaByID(ctx context.Context, id, userID int64) (model.MediaDetail, error) {
	var d model.MediaDetail
	var pos, dur, upd sql.NullInt64
	var comp sql.NullInt64
	err := s.DB.QueryRowContext(ctx,
		`SELECT `+mediaCols+`, m.file_path, mp.position_ms, mp.duration_ms, mp.completed, mp.updated_at
		 FROM media m LEFT JOIN media_progress mp ON mp.user_id=? AND mp.media_id=m.id WHERE m.id=?`, userID, id).
		Scan(&d.ID, &d.Library, &d.FolderPath, &d.Title, &d.FileName, &d.Kind, &d.Ext, &d.Size, &d.DurationMS,
			&d.Width, &d.Height, &d.VideoCodec, &d.AudioCodec, &d.Container, &d.PlayMode, &d.Thumb, &d.AddedAt,
			&d.FilePath, &pos, &dur, &comp, &upd)
	if errors.Is(err, sql.ErrNoRows) {
		return d, ErrNotFound
	}
	if err != nil {
		return d, err
	}
	if upd.Valid {
		p := &model.MediaProgress{PositionMS: pos.Int64, DurationMS: dur.Int64, Completed: comp.Int64 == 1, UpdatedAt: upd.Int64}
		if p.DurationMS == 0 {
			p.DurationMS = d.DurationMS
		}
		d.Progress = p
	}
	subs, err := s.ListSubtitles(ctx, id)
	if err != nil {
		return d, err
	}
	d.Subtitles = subs
	return d, nil
}

// MediaFile is the minimal information the media engine needs to stream,
// remux or transcode a file.
type MediaFile struct {
	ID         int64
	Library    string
	Kind       string
	Ext        string
	FilePath   string
	Mtime      int64
	Size       int64
	DurationMS int64
	PlayMode   string
	VideoCodec string
	AudioCodec string
	Width      int
	Height     int
	HDR        bool
}

func (s *Store) MediaFile(ctx context.Context, id int64) (MediaFile, error) {
	var m MediaFile
	var hdr int
	err := s.DB.QueryRowContext(ctx,
		`SELECT id, library, kind, ext, file_path, mtime, size, duration_ms, play_mode, video_codec, audio_codec, width, height, hdr
		 FROM media WHERE id=?`, id).
		Scan(&m.ID, &m.Library, &m.Kind, &m.Ext, &m.FilePath, &m.Mtime, &m.Size, &m.DurationMS, &m.PlayMode,
			&m.VideoCodec, &m.AudioCodec, &m.Width, &m.Height, &hdr)
	m.HDR = hdr == 1
	if errors.Is(err, sql.ErrNoRows) {
		return m, ErrNotFound
	}
	return m, err
}

// ExistingMedia holds the fields reused when a file is unchanged between scans.
type ExistingMedia struct {
	ID         int64
	Mtime      int64
	Size       int64
	DurationMS int64
	Width      int
	Height     int
	VideoCodec string
	AudioCodec string
	Container  string
	PlayMode   string
	Thumb      string
	HDR        bool
}

func (s *Store) ExistingMedia(ctx context.Context, library string) (map[string]ExistingMedia, error) {
	rows, err := s.DB.QueryContext(ctx,
		`SELECT id, file_path, mtime, size, duration_ms, width, height, video_codec, audio_codec, container, play_mode, thumb, hdr
		 FROM media WHERE library=?`, library)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := map[string]ExistingMedia{}
	for rows.Next() {
		var e ExistingMedia
		var p string
		var hdr int
		if err := rows.Scan(&e.ID, &p, &e.Mtime, &e.Size, &e.DurationMS, &e.Width, &e.Height,
			&e.VideoCodec, &e.AudioCodec, &e.Container, &e.PlayMode, &e.Thumb, &hdr); err != nil {
			return nil, err
		}
		e.HDR = hdr == 1
		out[p] = e
	}
	return out, rows.Err()
}

// ScanSubtitles returns the external + embedded subtitle rows of a library
// keyed by media ID so unchanged files keep their embedded tracks.
func (s *Store) ScanSubtitles(ctx context.Context, library string) (map[int64][]SubtitleRow, error) {
	rows, err := s.DB.QueryContext(ctx,
		`SELECT s.id, s.media_id, s.source, s.label, s.lang, s.format, s.stream_index, s.file_name, s.created_at
		 FROM subtitles s JOIN media m ON m.id=s.media_id
		 WHERE m.library=? AND s.source IN ('external','embedded') ORDER BY s.id`, library)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := map[int64][]SubtitleRow{}
	for rows.Next() {
		var r SubtitleRow
		if err := rows.Scan(&r.ID, &r.MediaID, &r.Source, &r.Label, &r.Lang, &r.Format, &r.StreamIndex, &r.FileName, &r.CreatedAt); err != nil {
			return nil, err
		}
		out[r.MediaID] = append(out[r.MediaID], r)
	}
	return out, rows.Err()
}

// AllImageRefs lists every image key referenced by media thumbnails or folder covers.
func (s *Store) AllImageRefs(ctx context.Context) (map[string]bool, error) {
	refs := map[string]bool{}
	rows, err := s.DB.QueryContext(ctx, `SELECT thumb FROM media WHERE thumb<>''`)
	if err != nil {
		return nil, err
	}
	for rows.Next() {
		var k string
		if err := rows.Scan(&k); err == nil && k != "" {
			refs[k] = true
		}
	}
	rows.Close()
	rows, err = s.DB.QueryContext(ctx, `SELECT cover FROM folders WHERE cover<>''`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	for rows.Next() {
		var k string
		if err := rows.Scan(&k); err == nil && k != "" {
			refs[k] = true
		}
	}
	return refs, rows.Err()
}

// ---------- progress ----------

func isBusy(err error) bool {
	if err == nil {
		return false
	}
	msg := strings.ToLower(err.Error())
	return strings.Contains(msg, "sqlite_busy") || strings.Contains(msg, "database is locked") || strings.Contains(msg, "database table is locked")
}

// SaveProgress upserts per-media progress and, when playlistLib is set, the
// playlist resume pointer in the same transaction. A playlist may live at the
// library root (playlistPath == ""), so only playlistLib decides.
// Transient lock contention is retried: losing a progress write is far worse
// than waiting a few milliseconds.
func (s *Store) SaveProgress(ctx context.Context, userID, mediaID, positionMS, durationMS int64, completed bool, playlistLib, playlistPath string) error {
	var err error
	for attempt := 0; attempt < 5; attempt++ {
		err = s.saveProgressOnce(ctx, userID, mediaID, positionMS, durationMS, completed, playlistLib, playlistPath)
		if !isBusy(err) {
			return err
		}
		select {
		case <-ctx.Done():
			return err
		case <-time.After(time.Duration(40*(attempt+1)) * time.Millisecond):
		}
	}
	return err
}

func (s *Store) saveProgressOnce(ctx context.Context, userID, mediaID, positionMS, durationMS int64, completed bool, playlistLib, playlistPath string) error {
	now := time.Now().Unix()
	tx, err := s.DB.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	var exists int
	if err := tx.QueryRowContext(ctx, `SELECT 1 FROM media WHERE id=?`, mediaID).Scan(&exists); err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			return ErrNotFound
		}
		return err
	}
	if positionMS < 0 {
		positionMS = 0
	}
	if durationMS <= 0 {
		_ = tx.QueryRowContext(ctx, `SELECT duration_ms FROM media WHERE id=?`, mediaID).Scan(&durationMS)
	}
	if durationMS > 0 && positionMS > durationMS {
		positionMS = durationMS
	}
	if _, err := tx.ExecContext(ctx,
		`INSERT INTO media_progress(user_id, media_id, position_ms, duration_ms, completed, updated_at)
		 VALUES(?,?,?,?,?,?)
		 ON CONFLICT(user_id, media_id) DO UPDATE SET
		   position_ms=excluded.position_ms, duration_ms=excluded.duration_ms,
		   completed=excluded.completed, updated_at=excluded.updated_at`,
		userID, mediaID, positionMS, durationMS, boolInt(completed), now); err != nil {
		return err
	}
	if playlistLib != "" {
		var pl int
		err := tx.QueryRowContext(ctx, `SELECT is_playlist FROM folders WHERE library=? AND path=?`, playlistLib, playlistPath).Scan(&pl)
		if err == nil && pl == 1 {
			if _, err := tx.ExecContext(ctx,
				`INSERT INTO playlist_progress(user_id, library, folder_path, media_id, updated_at)
				 VALUES(?,?,?,?,?)
				 ON CONFLICT(user_id, library, folder_path) DO UPDATE SET
				   media_id=excluded.media_id, updated_at=excluded.updated_at`,
				userID, playlistLib, playlistPath, mediaID, now); err != nil {
				return err
			}
		}
	}
	return tx.Commit()
}

func (s *Store) ContinueItems(ctx context.Context, userID int64, limit int) ([]model.ContinueItem, error) {
	out := make([]model.ContinueItem, 0, limit)
	// Playlists (series + audiobooks)
	rows, err := s.DB.QueryContext(ctx,
		`SELECT pp.library, pp.folder_path, pp.media_id, f.name, f.cover, m.title, m.thumb,
		        COALESCE(mp.position_ms,0), COALESCE(NULLIF(mp.duration_ms,0), m.duration_ms),
		        COALESCE(mp.completed,0), pp.updated_at
		 FROM playlist_progress pp
		 JOIN folders f ON f.library=pp.library AND f.path=pp.folder_path AND f.is_playlist=1
		 JOIN media m ON m.id=pp.media_id AND m.library=pp.library AND m.folder_path=pp.folder_path
		 LEFT JOIN media_progress mp ON mp.user_id=pp.user_id AND mp.media_id=pp.media_id
		 WHERE pp.user_id=? ORDER BY pp.updated_at DESC LIMIT ?`, userID, limit)
	if err != nil {
		return nil, err
	}
	for rows.Next() {
		var it model.ContinueItem
		var cover, thumb string
		var completed int
		if err := rows.Scan(&it.Library, &it.FolderPath, &it.MediaID, &it.Title, &cover, &it.Subtitle, &thumb,
			&it.PositionMS, &it.DurationMS, &completed, &it.UpdatedAt); err != nil {
			rows.Close()
			return nil, err
		}
		it.Kind = "playlist"
		it.Cover = cover
		if it.Cover == "" {
			it.Cover = thumb
		}
		it.Subtitle = "第 " + itoa(s.trackIndex(ctx, it.Library, it.FolderPath, it.MediaID)) + " 集 · " + it.Subtitle
		out = append(out, it)
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return nil, err
	}
	// Movies
	mrows, err := s.DB.QueryContext(ctx,
		`SELECT m.id, m.folder_path, m.title, m.thumb, mp.position_ms,
		        COALESCE(NULLIF(mp.duration_ms,0), m.duration_ms), mp.updated_at
		 FROM media_progress mp JOIN media m ON m.id=mp.media_id
		 WHERE mp.user_id=? AND m.library='movies' AND mp.completed=0 AND mp.position_ms>3000
		 ORDER BY mp.updated_at DESC LIMIT ?`, userID, limit)
	if err != nil {
		return nil, err
	}
	for mrows.Next() {
		var it model.ContinueItem
		if err := mrows.Scan(&it.MediaID, &it.FolderPath, &it.Title, &it.Cover, &it.PositionMS, &it.DurationMS, &it.UpdatedAt); err != nil {
			mrows.Close()
			return nil, err
		}
		it.Kind = "movie"
		it.Library = model.LibraryMovies
		out = append(out, it)
	}
	mrows.Close()
	if err := mrows.Err(); err != nil {
		return nil, err
	}
	// newest first, then enrich playlist items with track counts / percent
	for i := 0; i < len(out); i++ {
		for j := i + 1; j < len(out); j++ {
			if out[j].UpdatedAt > out[i].UpdatedAt {
				out[i], out[j] = out[j], out[i]
			}
		}
	}
	if len(out) > limit {
		out = out[:limit]
	}
	kept := out[:0]
	for i := range out {
		it := &out[i]
		if it.Kind == "playlist" {
			it.TrackIndex = s.trackIndex(ctx, it.Library, it.FolderPath, it.MediaID)
			it.TrackCount = s.trackCount(ctx, it.Library, it.FolderPath)
			var completed bool
			var pos, dur int64
			err := s.DB.QueryRowContext(ctx,
				`SELECT COALESCE(completed,0), COALESCE(position_ms,0), COALESCE(NULLIF(duration_ms,0), ?)
				 FROM media_progress WHERE user_id=? AND media_id=?`, it.DurationMS, userID, it.MediaID).
				Scan(&completed, &pos, &dur)
			if err == nil {
				it.PositionMS, it.DurationMS = pos, dur
				it.Percent = playlistPercent(it.TrackIndex, it.TrackCount, pos, dur, completed)
			}
			// A playlist whose last item is finished is no longer "in progress".
			if it.Percent >= 99.99 {
				continue
			}
		} else if it.DurationMS > 0 {
			pct := float64(it.PositionMS) / float64(it.DurationMS) * 100
			if pct > 100 {
				pct = 100
			}
			it.Percent = pct
		}
		kept = append(kept, *it)
	}
	return kept, nil
}

func (s *Store) trackIndex(ctx context.Context, library, folderPath string, mediaID int64) int {
	var sortIndex int
	if err := s.DB.QueryRowContext(ctx, `SELECT sort_index FROM media WHERE id=?`, mediaID).Scan(&sortIndex); err != nil {
		return 1
	}
	var n int
	_ = s.DB.QueryRowContext(ctx,
		`SELECT COUNT(*) FROM media WHERE library=? AND folder_path=? AND (sort_index < ? OR (sort_index = ? AND id <= ?))`,
		library, folderPath, sortIndex, sortIndex, mediaID).Scan(&n)
	if n <= 0 {
		n = 1
	}
	return n
}

func (s *Store) trackCount(ctx context.Context, library, folderPath string) int {
	var n int
	_ = s.DB.QueryRowContext(ctx, `SELECT COUNT(*) FROM media WHERE library=? AND folder_path=?`, library, folderPath).Scan(&n)
	return n
}

// ---------- home / library summaries ----------

type LibrarySummary struct {
	Enabled       bool
	ItemCount     int
	PlaylistCount int
	DurationMS    int64
	Covers        []string
}

func (s *Store) LibrarySummary(ctx context.Context, library string, enabled bool) (LibrarySummary, error) {
	sum := LibrarySummary{Enabled: enabled, Covers: []string{}}
	if err := s.DB.QueryRowContext(ctx,
		`SELECT COUNT(*), COALESCE(SUM(duration_ms),0) FROM media WHERE library=?`, library).
		Scan(&sum.ItemCount, &sum.DurationMS); err != nil {
		return sum, err
	}
	if err := s.DB.QueryRowContext(ctx,
		`SELECT COUNT(*) FROM folders WHERE library=? AND is_playlist=1`, library).Scan(&sum.PlaylistCount); err != nil {
		return sum, err
	}
	var rows *sql.Rows
	var err error
	if library == model.LibraryMovies {
		rows, err = s.DB.QueryContext(ctx,
			`SELECT thumb FROM media WHERE library=? AND thumb<>'' ORDER BY added_at DESC, id DESC LIMIT 4`, library)
	} else {
		rows, err = s.DB.QueryContext(ctx,
			`SELECT cover FROM folders WHERE library=? AND is_playlist=1 AND cover<>'' ORDER BY total_count DESC, path LIMIT 4`, library)
	}
	if err != nil {
		return sum, err
	}
	defer rows.Close()
	for rows.Next() {
		var c string
		if err := rows.Scan(&c); err == nil && c != "" {
			sum.Covers = append(sum.Covers, c)
		}
	}
	return sum, rows.Err()
}

// RootStats counts media and playlists under each configured root path.
func (s *Store) RootStats(ctx context.Context, library, rootPath string) (items, playlists int) {
	prefix := strings.TrimRight(rootPath, "/") + "/"
	pat := strings.NewReplacer(`\`, `\\`, `%`, `\%`, `_`, `\_`).Replace(prefix) + "%"
	_ = s.DB.QueryRowContext(ctx,
		`SELECT COUNT(*) FROM media WHERE library=? AND file_path LIKE ? ESCAPE '\'`, library, pat).Scan(&items)
	_ = s.DB.QueryRowContext(ctx,
		`SELECT COUNT(*) FROM folders WHERE library=? AND is_playlist=1 AND path<>'' AND EXISTS (
		    SELECT 1 FROM media m WHERE m.library=folders.library AND m.folder_path=folders.path AND m.file_path LIKE ? ESCAPE '\')`,
		library, pat).Scan(&playlists)
	return items, playlists
}

// ---------- subtitles ----------

func (s *Store) ListSubtitles(ctx context.Context, mediaID int64) ([]model.Subtitle, error) {
	rows, err := s.DB.QueryContext(ctx,
		`SELECT id, media_id, source, label, lang, format FROM subtitles WHERE media_id=? ORDER BY
		 CASE source WHEN 'external' THEN 0 WHEN 'embedded' THEN 1 ELSE 2 END, id`, mediaID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make([]model.Subtitle, 0)
	for rows.Next() {
		var sub model.Subtitle
		if err := rows.Scan(&sub.ID, &sub.MediaID, &sub.Source, &sub.Label, &sub.Lang, &sub.Format); err != nil {
			return nil, err
		}
		sub.Convertible = SubtitleConvertible(sub.Format)
		out = append(out, sub)
	}
	return out, rows.Err()
}

func (s *Store) SubtitleRowByID(ctx context.Context, mediaID, subID int64) (SubtitleRow, error) {
	var r SubtitleRow
	err := s.DB.QueryRowContext(ctx,
		`SELECT id, media_id, source, label, lang, format, stream_index, file_name, created_at
		 FROM subtitles WHERE id=? AND media_id=?`, subID, mediaID).
		Scan(&r.ID, &r.MediaID, &r.Source, &r.Label, &r.Lang, &r.Format, &r.StreamIndex, &r.FileName, &r.CreatedAt)
	if errors.Is(err, sql.ErrNoRows) {
		return r, ErrNotFound
	}
	return r, err
}

func (s *Store) InsertUploadedSubtitle(ctx context.Context, mediaID int64, label, lang, fileName string) (model.Subtitle, error) {
	now := time.Now().Unix()
	res, err := s.DB.ExecContext(ctx,
		`INSERT INTO subtitles(media_id, source, label, lang, format, stream_index, file_name, created_at)
		 VALUES(?,?,?,?,?,?,?,?)`, mediaID, "uploaded", label, lang, "vtt", -1, fileName, now)
	if err != nil {
		return model.Subtitle{}, err
	}
	id, _ := res.LastInsertId()
	return model.Subtitle{ID: id, MediaID: mediaID, Source: "uploaded", Label: label, Lang: lang, Format: "vtt", Convertible: true}, nil
}

func (s *Store) DeleteUploadedSubtitle(ctx context.Context, mediaID, subID int64) (SubtitleRow, error) {
	row, err := s.SubtitleRowByID(ctx, mediaID, subID)
	if err != nil {
		return row, err
	}
	if row.Source != "uploaded" {
		return row, errors.New("只能删除上传的字幕")
	}
	_, err = s.DB.ExecContext(ctx, `DELETE FROM subtitles WHERE id=? AND media_id=?`, subID, mediaID)
	return row, err
}

func (s *Store) MediaFolderPath(ctx context.Context, mediaID int64) (string, error) {
	var p string
	err := s.DB.QueryRowContext(ctx, `SELECT file_path FROM media WHERE id=?`, mediaID).Scan(&p)
	if errors.Is(err, sql.ErrNoRows) {
		return "", ErrNotFound
	}
	return p, err
}

func itoa(n int) string {
	if n == 0 {
		return "0"
	}
	neg := n < 0
	if neg {
		n = -n
	}
	var b [20]byte
	i := len(b)
	for n > 0 {
		i--
		b[i] = byte('0' + n%10)
		n /= 10
	}
	if neg {
		i--
		b[i] = '-'
	}
	return string(b[i:])
}

// ---------- roam (random recommendations) ----------

type roamScope struct {
	library string
	count   int
}

func playModeLabel(mode string) string {
	switch mode {
	case "direct":
		return "直连"
	case "remux":
		return "转封装"
	case "transcode":
		return "转码"
	default:
		return mode
	}
}

// roamCounts returns how many entries can be recommended per library:
// movies with at least one video file, series / audiobooks with at least one
// non-empty playlist folder. An empty or "all" library counts every library.
func (s *Store) roamCounts(ctx context.Context, library string) ([]roamScope, int, error) {
	libs := model.Libraries
	if library != "" && library != "all" {
		libs = []string{library}
	}
	out := make([]roamScope, 0, len(libs))
	total := 0
	for _, lib := range libs {
		var n int
		var err error
		if lib == model.LibraryMovies {
			err = s.DB.QueryRowContext(ctx, `SELECT COUNT(*) FROM media WHERE library='movies' AND kind='video'`).Scan(&n)
		} else {
			err = s.DB.QueryRowContext(ctx, `SELECT COUNT(*) FROM folders WHERE library=? AND is_playlist=1 AND item_count>0`, lib).Scan(&n)
		}
		if err != nil {
			return nil, 0, err
		}
		if n > 0 {
			out = append(out, roamScope{library: lib, count: n})
			total += n
		}
	}
	return out, total, nil
}

// RoamPick returns one random recommendation within the requested library
// scope ("", "all" or a concrete library) together with the number of
// candidates. exclude is a previously returned Key; when it was the only
// candidate the pick falls back to the full set instead of returning nothing.
func (s *Store) RoamPick(ctx context.Context, userID int64, library, exclude string) (*model.RoamItem, int, error) {
	scopes, total, err := s.roamCounts(ctx, library)
	if err != nil {
		return nil, 0, err
	}
	if total == 0 {
		return nil, 0, nil
	}
	it, err := s.roamPickOnce(ctx, userID, scopes, total, exclude)
	if err != nil {
		return nil, total, err
	}
	if it == nil && exclude != "" {
		it, err = s.roamPickOnce(ctx, userID, scopes, total, "")
		if err != nil {
			return nil, total, err
		}
	}
	return it, total, nil
}

func (s *Store) roamPickOnce(ctx context.Context, userID int64, scopes []roamScope, total int, exclude string) (*model.RoamItem, error) {
	r := rand.IntN(total)
	lib := scopes[0].library
	for _, sc := range scopes {
		if r < sc.count {
			lib = sc.library
			break
		}
		r -= sc.count
	}
	if lib == model.LibraryMovies {
		return s.roamMovie(ctx, userID, exclude)
	}
	return s.roamPlaylist(ctx, userID, lib, exclude)
}

func (s *Store) roamMovie(ctx context.Context, userID int64, exclude string) (*model.RoamItem, error) {
	var it model.RoamItem
	var thumb, playMode string
	var height int
	err := s.DB.QueryRowContext(ctx,
		`SELECT id, folder_path, title, COALESCE(thumb,''), COALESCE(play_mode,''), COALESCE(height,0), duration_ms
		 FROM media WHERE library='movies' AND kind='video' AND ('movies:'||id)<>?
		 ORDER BY RANDOM() LIMIT 1`, exclude).
		Scan(&it.MediaID, &it.FolderPath, &it.Title, &thumb, &playMode, &height, &it.DurationMS)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	it.Kind = "movie"
	it.Library = model.LibraryMovies
	it.LibraryLabel = model.LibraryLabel(model.LibraryMovies)
	it.Key = "movies:" + itoa(int(it.MediaID))
	it.Cover = thumb
	it.PlayMode = playMode
	parts := []string{"电影"}
	if height > 0 {
		parts = append(parts, itoa(height)+"p")
	}
	if playMode != "" {
		parts = append(parts, playModeLabel(playMode))
	}
	it.Subtitle = strings.Join(parts, " · ")
	var p model.MediaProgress
	var completed int
	err = s.DB.QueryRowContext(ctx,
		`SELECT position_ms, duration_ms, completed, updated_at FROM media_progress WHERE user_id=? AND media_id=?`, userID, it.MediaID).
		Scan(&p.PositionMS, &p.DurationMS, &completed, &p.UpdatedAt)
	if err == nil {
		p.Completed = completed == 1
		it.Progress = &p
		if p.Completed {
			it.Percent = 100
		} else if it.DurationMS > 0 && p.PositionMS > 0 {
			pct := float64(p.PositionMS) / float64(it.DurationMS) * 100
			if pct > 100 {
				pct = 100
			}
			it.Percent = pct
		}
	} else if !errors.Is(err, sql.ErrNoRows) {
		return nil, err
	}
	return &it, nil
}

func (s *Store) roamPlaylist(ctx context.Context, userID int64, library, exclude string) (*model.RoamItem, error) {
	var it model.RoamItem
	var cover string
	err := s.DB.QueryRowContext(ctx,
		`SELECT path, name, COALESCE(cover,''), item_count, duration_ms
		 FROM folders WHERE library=? AND is_playlist=1 AND item_count>0 AND (library||':'||path)<>?
		 ORDER BY RANDOM() LIMIT 1`, library, exclude).
		Scan(&it.FolderPath, &it.Title, &cover, &it.ItemCount, &it.DurationMS)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	it.Kind = "playlist"
	it.Library = library
	it.LibraryLabel = model.LibraryLabel(library)
	it.Key = library + ":" + it.FolderPath
	if cover == "" {
		var thumb string
		if err := s.DB.QueryRowContext(ctx,
			`SELECT COALESCE(thumb,'') FROM media WHERE library=? AND folder_path=? ORDER BY sort_index, id LIMIT 1`,
			library, it.FolderPath).Scan(&thumb); err == nil {
			cover = thumb
		}
	}
	it.Cover = cover
	parts := []string{model.LibraryLabel(library)}
	if it.ItemCount > 0 {
		parts = append(parts, itoa(it.ItemCount)+" 集")
	}
	it.Subtitle = strings.Join(parts, " · ")
	it.TrackCount = it.ItemCount
	if p, err := s.PlaylistProgressFor(ctx, userID, library, it.FolderPath); err == nil && p != nil {
		it.Percent = p.Percent
		it.TrackIndex = p.TrackIndex
		it.TrackCount = p.TrackCount
		it.MediaID = p.MediaID
	}
	return &it, nil
}
