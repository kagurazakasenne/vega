package auth

import (
	"crypto/rand"
	"crypto/subtle"
	"encoding/base64"
	"errors"
	"fmt"
	"strconv"
	"strings"
	"unicode/utf8"

	"golang.org/x/crypto/argon2"
)

// Params follows the Argon2id format recommended by OWASP, raised above the
// minimum cost: 64 MiB memory, 3 passes, 4 lanes, 16-byte salt, 32-byte key.
type Params struct {
	Memory  uint32
	Time    uint32
	Threads uint8
	SaltLen uint32
	KeyLen  uint32
}

func DefaultParams(memoryMiB, time uint32, threads uint8) Params {
	if memoryMiB < 19 {
		memoryMiB = 19
	}
	if time < 1 {
		time = 1
	}
	if threads < 1 {
		threads = 1
	}
	return Params{Memory: memoryMiB * 1024, Time: time, Threads: threads, SaltLen: 16, KeyLen: 32}
}

func HashPassword(password string, p Params) (string, error) {
	salt := make([]byte, p.SaltLen)
	if _, err := rand.Read(salt); err != nil {
		return "", err
	}
	key := argon2.IDKey([]byte(password), salt, p.Time, p.Memory, p.Threads, p.KeyLen)
	return fmt.Sprintf("$argon2id$v=%d$m=%d,t=%d,p=%d$%s$%s",
		argon2.Version, p.Memory, p.Time, p.Threads,
		base64.RawStdEncoding.EncodeToString(salt),
		base64.RawStdEncoding.EncodeToString(key)), nil
}

// VerifyPassword checks a password against an encoded hash and reports whether
// the stored parameters are weaker than the current policy (so it can rehash).
func VerifyPassword(password, encoded string, want Params) (ok bool, needsRehash bool) {
	parts := strings.Split(encoded, "$")
	if len(parts) != 6 || parts[1] != "argon2id" {
		return false, false
	}
	var version int
	if _, err := fmt.Sscanf(parts[2], "v=%d", &version); err != nil || version != argon2.Version {
		return false, false
	}
	var memory, time uint32
	var threads uint8
	if _, err := fmt.Sscanf(parts[3], "m=%d,t=%d,p=%d", &memory, &time, &threads); err != nil {
		return false, false
	}
	salt, err := base64.RawStdEncoding.DecodeString(parts[4])
	if err != nil {
		return false, false
	}
	key, err := base64.RawStdEncoding.DecodeString(parts[5])
	if err != nil || len(key) == 0 || memory == 0 || time == 0 || threads == 0 {
		return false, false
	}
	got := argon2.IDKey([]byte(password), salt, time, memory, threads, uint32(len(key)))
	if subtle.ConstantTimeCompare(got, key) != 1 {
		return false, false
	}
	rehash := memory < want.Memory || time < want.Time || uint32(len(salt)) < want.SaltLen || uint32(len(key)) < want.KeyLen
	return true, rehash
}

var (
	ErrWeakPassword = errors.New("密码至少需要 10 个字符，最多 128 个字符")
	ErrBadUsername  = errors.New("用户名需为 3–32 位字母、数字、点、下划线或连字符，且以字母或数字开头")
	ErrBadName      = errors.New("显示名称需为 1–40 个字符")
)

func ValidatePassword(password string) error {
	n := utf8.RuneCountInString(password)
	if n < 10 || len(password) > 128 || strings.TrimSpace(password) == "" {
		return ErrWeakPassword
	}
	return nil
}

func ValidateUsername(username string) error {
	if len(username) < 3 || len(username) > 32 {
		return ErrBadUsername
	}
	for i, r := range username {
		ok := (r >= 'a' && r <= 'z') || (r >= 'A' && r <= 'Z') || (r >= '0' && r <= '9')
		if i > 0 {
			ok = ok || r == '_' || r == '.' || r == '-'
		}
		if !ok {
			return ErrBadUsername
		}
	}
	return nil
}

func NormalizeDisplayName(name string) (string, error) {
	name = strings.TrimSpace(name)
	n := utf8.RuneCountInString(name)
	if n < 1 || n > 40 {
		return "", ErrBadName
	}
	return name, nil
}

func ParseParamsForTest(encoded string) (m, t uint32, p uint8) {
	parts := strings.Split(encoded, "$")
	if len(parts) >= 4 {
		for _, kv := range strings.Split(parts[3], ",") {
			bits := strings.SplitN(kv, "=", 2)
			if len(bits) != 2 {
				continue
			}
			v, _ := strconv.Atoi(bits[1])
			switch bits[0] {
			case "m":
				m = uint32(v)
			case "t":
				t = uint32(v)
			case "p":
				p = uint8(v)
			}
		}
	}
	return
}
