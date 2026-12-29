package auth

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"sync"
	"time"

	"vega/internal/model"
	"vega/internal/store"
)

var (
	ErrInvalidCredentials = errors.New("用户名或密码错误")
	ErrSetupDone          = errors.New("管理员账号已创建")
	ErrUnauthorized       = errors.New("登录状态已失效，请重新登录")
)

type Service struct {
	db        *store.Store
	params    Params
	ttl       time.Duration
	dummyHash string
	setupMu   sync.Mutex
}

func NewService(db *store.Store, params Params, ttlDays int) (*Service, error) {
	if ttlDays <= 0 {
		ttlDays = 30
	}
	dummy, err := HashPassword("vega-timing-equalizer-not-a-real-password", params)
	if err != nil {
		return nil, err
	}
	return &Service{db: db, params: params, ttl: time.Duration(ttlDays) * 24 * time.Hour, dummyHash: dummy}, nil
}

func (s *Service) Params() Params { return s.params }
func (s *Service) TTL() time.Duration { return s.ttl }

func newToken() (raw, hash string, err error) {
	b := make([]byte, 32)
	if _, err := rand.Read(b); err != nil {
		return "", "", err
	}
	raw = base64.RawURLEncoding.EncodeToString(b)
	return raw, HashToken(raw), nil
}

func HashToken(raw string) string {
	sum := sha256.Sum256([]byte(raw))
	return hex.EncodeToString(sum[:])
}

func (s *Service) Setup(ctx context.Context, username, password, displayName, ua, ip string) (model.User, string, int64, error) {
	s.setupMu.Lock()
	defer s.setupMu.Unlock()
	n, err := s.db.CountUsers(ctx)
	if err != nil {
		return model.User{}, "", 0, err
	}
	if n > 0 {
		return model.User{}, "", 0, ErrSetupDone
	}
	if err := ValidateUsername(username); err != nil {
		return model.User{}, "", 0, err
	}
	if err := ValidatePassword(password); err != nil {
		return model.User{}, "", 0, err
	}
	displayName, err = NormalizeDisplayName(displayName)
	if err != nil {
		return model.User{}, "", 0, err
	}
	hash, err := HashPassword(password, s.params)
	if err != nil {
		return model.User{}, "", 0, err
	}
	user, err := s.db.CreateUser(ctx, username, displayName, hash, "admin")
	if err != nil {
		if errors.Is(err, store.ErrConflict) {
			return model.User{}, "", 0, ErrSetupDone
		}
		return model.User{}, "", 0, err
	}
	raw, tokenHash, err := newToken()
	if err != nil {
		return model.User{}, "", 0, err
	}
	expires := time.Now().Add(s.ttl).Unix()
	if err := s.db.CreateSession(ctx, tokenHash, user.ID, expires, ua, ip); err != nil {
		return model.User{}, "", 0, err
	}
	return user, raw, expires, nil
}

func (s *Service) Login(ctx context.Context, username, password, ua, ip string) (model.User, string, int64, error) {
	user, storedHash, err := s.db.GetUserByUsername(ctx, username)
	if err != nil {
		if errors.Is(err, store.ErrNotFound) {
			// Burn the same Argon2id cost for unknown users so response timing does
			// not reveal whether an account exists.
			_, _ = VerifyPassword(password, s.dummyHash, s.params)
			return model.User{}, "", 0, ErrInvalidCredentials
		}
		return model.User{}, "", 0, err
	}
	ok, needsRehash := VerifyPassword(password, storedHash, s.params)
	if !ok {
		return model.User{}, "", 0, ErrInvalidCredentials
	}
	if needsRehash {
		if newHash, err := HashPassword(password, s.params); err == nil {
			_ = s.db.UpdateUserPassword(ctx, user.ID, newHash)
		}
	}
	raw, tokenHash, err := newToken()
	if err != nil {
		return model.User{}, "", 0, err
	}
	expires := time.Now().Add(s.ttl).Unix()
	if err := s.db.CreateSession(ctx, tokenHash, user.ID, expires, ua, ip); err != nil {
		return model.User{}, "", 0, err
	}
	return user, raw, expires, nil
}

// Authenticate resolves a raw cookie token. The database only ever stores SHA-256(token).
func (s *Service) Authenticate(ctx context.Context, rawToken string) (model.User, error) {
	if rawToken == "" || len(rawToken) > 200 {
		return model.User{}, ErrUnauthorized
	}
	tokenHash := HashToken(rawToken)
	user, expiresAt, lastSeen, err := s.db.SessionUser(ctx, tokenHash)
	if err != nil {
		if errors.Is(err, store.ErrNotFound) {
			return model.User{}, ErrUnauthorized
		}
		return model.User{}, err
	}
	now := time.Now()
	if expiresAt < now.Unix() {
		_ = s.db.DeleteSession(ctx, tokenHash)
		return model.User{}, ErrUnauthorized
	}
	// Sliding expiration, written at most once per hour to keep the SSD quiet.
	if now.Unix()-lastSeen > 3600 || expiresAt-now.Unix() < int64((s.ttl-time.Hour).Seconds()) {
		newExpiry := now.Add(s.ttl).Unix()
		_ = s.db.TouchSession(ctx, tokenHash, newExpiry, now.Unix())
	}
	return user, nil
}

func (s *Service) Logout(ctx context.Context, rawToken string) error {
	if rawToken == "" {
		return nil
	}
	return s.db.DeleteSession(ctx, HashToken(rawToken))
}

func (s *Service) ChangePassword(ctx context.Context, userID int64, currentToken, currentPassword, newPassword string) error {
	if err := ValidatePassword(newPassword); err != nil {
		return err
	}
	_, storedHash, err := s.db.GetUserByID(ctx, userID)
	if err != nil {
		return err
	}
	if ok, _ := VerifyPassword(currentPassword, storedHash, s.params); !ok {
		return ErrInvalidCredentials
	}
	newHash, err := HashPassword(newPassword, s.params)
	if err != nil {
		return err
	}
	if err := s.db.UpdateUserPassword(ctx, userID, newHash); err != nil {
		return err
	}
	return s.db.DeleteOtherSessions(ctx, userID, HashToken(currentToken))
}

func (s *Service) CreateUser(ctx context.Context, username, password, displayName, role string) (model.User, error) {
	if err := ValidateUsername(username); err != nil {
		return model.User{}, err
	}
	if err := ValidatePassword(password); err != nil {
		return model.User{}, err
	}
	displayName, err := NormalizeDisplayName(displayName)
	if err != nil {
		return model.User{}, err
	}
	if role != "admin" && role != "member" {
		role = "member"
	}
	hash, err := HashPassword(password, s.params)
	if err != nil {
		return model.User{}, err
	}
	user, err := s.db.CreateUser(ctx, username, displayName, hash, role)
	if errors.Is(err, store.ErrConflict) {
		return model.User{}, errors.New("用户名已存在")
	}
	return user, err
}
