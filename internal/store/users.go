package store

import (
	"context"
	"database/sql"
	"errors"
	"strings"
	"time"

	"vega/internal/model"
)

type UserWithHash struct {
	User         model.User
	PasswordHash string
}

func scanUser(row interface{ Scan(...any) error }) (model.User, string, error) {
	var u model.User
	var hash string
	err := row.Scan(&u.ID, &u.Username, &u.DisplayName, &hash, &u.Role, &u.CreatedAt)
	if err != nil {
		return u, "", err
	}
	return u, hash, nil
}

func (s *Store) CountUsers(ctx context.Context) (int, error) {
	var n int
	err := s.DB.QueryRowContext(ctx, `SELECT COUNT(*) FROM users`).Scan(&n)
	return n, err
}

func (s *Store) CreateUser(ctx context.Context, username, displayName, passwordHash, role string) (model.User, error) {
	now := time.Now().Unix()
	res, err := s.DB.ExecContext(ctx,
		`INSERT INTO users(username, display_name, password_hash, role, created_at, updated_at) VALUES(?,?,?,?,?,?)`,
		username, displayName, passwordHash, role, now, now)
	if err != nil {
		if strings.Contains(strings.ToLower(err.Error()), "unique") {
			return model.User{}, ErrConflict
		}
		return model.User{}, err
	}
	id, _ := res.LastInsertId()
	u, _, err := s.GetUserByID(ctx, id)
	return u, err
}

func (s *Store) GetUserByUsername(ctx context.Context, username string) (model.User, string, error) {
	row := s.DB.QueryRowContext(ctx,
		`SELECT id, username, display_name, password_hash, role, created_at FROM users WHERE username=?`, username)
	u, hash, err := scanUser(row)
	if errors.Is(err, sql.ErrNoRows) {
		return u, "", ErrNotFound
	}
	return u, hash, err
}

func (s *Store) GetUserByID(ctx context.Context, id int64) (model.User, string, error) {
	row := s.DB.QueryRowContext(ctx,
		`SELECT id, username, display_name, password_hash, role, created_at FROM users WHERE id=?`, id)
	u, hash, err := scanUser(row)
	if errors.Is(err, sql.ErrNoRows) {
		return u, "", ErrNotFound
	}
	return u, hash, err
}

func (s *Store) UpdateUserPassword(ctx context.Context, id int64, passwordHash string) error {
	_, err := s.DB.ExecContext(ctx,
		`UPDATE users SET password_hash=?, updated_at=? WHERE id=?`, passwordHash, time.Now().Unix(), id)
	return err
}

func (s *Store) ListUsers(ctx context.Context) ([]model.User, error) {
	rows, err := s.DB.QueryContext(ctx,
		`SELECT id, username, display_name, role, created_at FROM users ORDER BY id`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make([]model.User, 0)
	for rows.Next() {
		var u model.User
		if err := rows.Scan(&u.ID, &u.Username, &u.DisplayName, &u.Role, &u.CreatedAt); err != nil {
			return nil, err
		}
		out = append(out, u)
	}
	return out, rows.Err()
}

func (s *Store) DeleteUser(ctx context.Context, id int64) error {
	res, err := s.DB.ExecContext(ctx, `DELETE FROM users WHERE id=?`, id)
	if err != nil {
		return err
	}
	n, _ := res.RowsAffected()
	if n == 0 {
		return ErrNotFound
	}
	return nil
}

func (s *Store) CountAdmins(ctx context.Context) (int, error) {
	var n int
	err := s.DB.QueryRowContext(ctx, `SELECT COUNT(*) FROM users WHERE role='admin'`).Scan(&n)
	return n, err
}

func (s *Store) CreateSession(ctx context.Context, tokenHash string, userID int64, expiresAt int64, ua, ip string) error {
	now := time.Now().Unix()
	_, err := s.DB.ExecContext(ctx,
		`INSERT INTO sessions(token_hash, user_id, created_at, expires_at, last_seen_at, user_agent, ip)
		 VALUES(?,?,?,?,?,?,?)`, tokenHash, userID, now, expiresAt, now, truncate(ua, 300), truncate(ip, 80))
	return err
}

func (s *Store) SessionUser(ctx context.Context, tokenHash string) (model.User, int64, int64, error) {
	var u model.User
	var expiresAt, lastSeen int64
	err := s.DB.QueryRowContext(ctx,
		`SELECT u.id, u.username, u.display_name, u.role, u.created_at, s.expires_at, s.last_seen_at
		 FROM sessions s JOIN users u ON u.id=s.user_id WHERE s.token_hash=?`, tokenHash).
		Scan(&u.ID, &u.Username, &u.DisplayName, &u.Role, &u.CreatedAt, &expiresAt, &lastSeen)
	if errors.Is(err, sql.ErrNoRows) {
		return u, 0, 0, ErrNotFound
	}
	return u, expiresAt, lastSeen, err
}

func (s *Store) TouchSession(ctx context.Context, tokenHash string, expiresAt, lastSeen int64) error {
	_, err := s.DB.ExecContext(ctx,
		`UPDATE sessions SET expires_at=?, last_seen_at=? WHERE token_hash=?`, expiresAt, lastSeen, tokenHash)
	return err
}

func (s *Store) DeleteSession(ctx context.Context, tokenHash string) error {
	_, err := s.DB.ExecContext(ctx, `DELETE FROM sessions WHERE token_hash=?`, tokenHash)
	return err
}

func (s *Store) DeleteOtherSessions(ctx context.Context, userID int64, keepTokenHash string) error {
	_, err := s.DB.ExecContext(ctx, `DELETE FROM sessions WHERE user_id=? AND token_hash<>?`, userID, keepTokenHash)
	return err
}

func (s *Store) DeleteExpiredSessions(ctx context.Context) error {
	_, err := s.DB.ExecContext(ctx, `DELETE FROM sessions WHERE expires_at < ?`, time.Now().Unix())
	return err
}

// UserStats summarizes a user's watch/listen activity.
func (s *Store) UserStats(ctx context.Context, userID int64) (model.UserStats, error) {
	var st model.UserStats
	err := s.DB.QueryRowContext(ctx,
		`SELECT COALESCE(SUM(CASE WHEN completed=1 THEN 1 ELSE 0 END),0),
		        COALESCE(SUM(CASE WHEN completed=0 AND position_ms>3000 THEN 1 ELSE 0 END),0)
		 FROM media_progress WHERE user_id=?`, userID).Scan(&st.Completed, &st.InProgress)
	return st, err
}

func truncate(s string, n int) string {
	if len(s) <= n {
		return s
	}
	return s[:n]
}
