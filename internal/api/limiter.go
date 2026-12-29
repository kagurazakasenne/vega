package api

import (
	"sync"
	"time"
)

type loginAttempt struct {
	fails        int
	first        time.Time
	blockedUntil time.Time
}

type loginLimiter struct {
	mu       sync.Mutex
	attempts map[string]*loginAttempt
	maxFails int
	window   time.Duration
}

func newLoginLimiter(maxFails int, window time.Duration) *loginLimiter {
	return &loginLimiter{attempts: map[string]*loginAttempt{}, maxFails: maxFails, window: window}
}

// Allow reports whether a login attempt may proceed and, if blocked, how long
// the caller should wait.
func (l *loginLimiter) Allow(key string) (bool, time.Duration) {
	l.mu.Lock()
	defer l.mu.Unlock()
	now := time.Now()
	a := l.attempts[key]
	if a == nil {
		return true, 0
	}
	if now.Before(a.blockedUntil) {
		return false, time.Until(a.blockedUntil)
	}
	if now.Sub(a.first) > l.window {
		delete(l.attempts, key)
	}
	return true, 0
}

func (l *loginLimiter) Fail(key string) {
	l.mu.Lock()
	defer l.mu.Unlock()
	now := time.Now()
	if len(l.attempts) > 2000 {
		for k, a := range l.attempts {
			if now.After(a.blockedUntil) && now.Sub(a.first) > l.window {
				delete(l.attempts, k)
			}
		}
	}
	a := l.attempts[key]
	if a == nil || now.Sub(a.first) > l.window {
		a = &loginAttempt{first: now}
		l.attempts[key] = a
	}
	a.fails++
	if a.fails >= l.maxFails {
		a.blockedUntil = now.Add(l.window)
		a.fails = 0
		a.first = now
	}
}

func (l *loginLimiter) Reset(key string) {
	l.mu.Lock()
	delete(l.attempts, key)
	l.mu.Unlock()
}
