package auth

import (
	"strings"
	"testing"
)

func TestArgon2idHashAndVerify(t *testing.T) {
	p := DefaultParams(64, 3, 4)
	hash, err := HashPassword("correct horse battery staple", p)
	if err != nil {
		t.Fatal(err)
	}
	if !strings.HasPrefix(hash, "$argon2id$v=19$m=65536,t=3,p=4$") {
		t.Fatalf("unexpected hash format: %s", hash)
	}
	if ok, rehash := VerifyPassword("correct horse battery staple", hash, p); !ok || rehash {
		t.Fatalf("expected valid password without rehash, got ok=%v rehash=%v", ok, rehash)
	}
	if ok, _ := VerifyPassword("wrong password", hash, p); ok {
		t.Fatal("wrong password must not verify")
	}
	if ok, rehash := VerifyPassword("correct horse battery staple", hash, DefaultParams(96, 3, 4)); !ok || !rehash {
		t.Fatalf("expected rehash flag for stronger params, got ok=%v rehash=%v", ok, rehash)
	}
	m, tm, par := ParseParamsForTest(hash)
	if m != 65536 || tm != 3 || par != 4 {
		t.Fatalf("params mismatch: %d %d %d", m, tm, par)
	}
}

func TestValidatePassword(t *testing.T) {
	if ValidatePassword("short") == nil {
		t.Fatal("short password should be rejected")
	}
	if err := ValidatePassword("1234567890"); err != nil {
		t.Fatalf("10-char password should pass: %v", err)
	}
	if ValidatePassword(strings.Repeat("a", 129)) == nil {
		t.Fatal("overlong password should be rejected")
	}
}

func TestValidateUsername(t *testing.T) {
	for _, ok := range []string{"admin", "kali_01", "a.b-c"} {
		if err := ValidateUsername(ok); err != nil {
			t.Fatalf("%q should be valid: %v", ok, err)
		}
	}
	for _, bad := range []string{"ab", "_admin", "管理员", "has space", "a/b"} {
		if ValidateUsername(bad) == nil {
			t.Fatalf("%q should be invalid", bad)
		}
	}
}
