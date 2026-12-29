package api

import (
	"crypto/sha256"
	"crypto/tls"
	"crypto/x509"
	"encoding/hex"
	"encoding/pem"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"testing"
)

func TestEnsureTLSCertStableAndValid(t *testing.T) {
	dir := t.TempDir()
	info, err := EnsureTLSCert(dir)
	if err != nil {
		t.Fatal(err)
	}
	if !info.Generated {
		t.Fatal("first call should generate a certificate")
	}
	parts := strings.Split(info.Fingerprint, ":")
	if len(parts) != 32 {
		t.Fatalf("unexpected fingerprint format: %q", info.Fingerprint)
	}
	for _, p := range parts {
		if len(p) != 2 || strings.ToUpper(p) != p {
			t.Fatalf("bad fingerprint group %q", p)
		}
	}

	// A second call (e.g. container restart) must reuse the same certificate so
	// the fingerprint pinned by the mobile app keeps working.
	again, err := EnsureTLSCert(dir)
	if err != nil {
		t.Fatal(err)
	}
	if again.Generated || again.Fingerprint != info.Fingerprint {
		t.Fatalf("certificate not stable: %v %q vs %q", again.Generated, again.Fingerprint, info.Fingerprint)
	}

	keyPEM, err := os.ReadFile(info.KeyFile)
	if err != nil {
		t.Fatal(err)
	}
	block, _ := pem.Decode(keyPEM)
	if block == nil {
		t.Fatal("key is not PEM")
	}
	if _, err := x509.ParsePKCS8PrivateKey(block.Bytes); err != nil {
		t.Fatalf("key is not PKCS8: %v", err)
	}
	st, _ := os.Stat(info.KeyFile)
	if st.Mode().Perm() != 0o600 {
		t.Fatalf("private key permissions too open: %v", st.Mode().Perm())
	}
}

func TestTLSServerFingerprintMatches(t *testing.T) {
	info, err := EnsureTLSCert(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	cert, err := tls.LoadX509KeyPair(info.CertFile, info.KeyFile)
	if err != nil {
		t.Fatal(err)
	}
	srv := httptest.NewUnstartedServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_, _ = w.Write([]byte("ok"))
	}))
	srv.TLS = ServerTLSConfig()
	srv.TLS.Certificates = []tls.Certificate{cert}
	srv.StartTLS()
	defer srv.Close()

	if srv.TLS.MinVersion < tls.VersionTLS12 {
		t.Fatal("TLS minimum version too low")
	}

	// Simulate the mobile app's pinning: compute SHA-256 over the raw leaf
	// certificate presented during the handshake and compare with the pin.
	var observed string
	client := srv.Client()
	client.Transport.(*http.Transport).TLSClientConfig = &tls.Config{
		InsecureSkipVerify: true, // replaced by fingerprint verification below
		VerifyPeerCertificate: func(rawCerts [][]byte, _ [][]*x509.Certificate) error {
			sum := sha256.Sum256(rawCerts[0])
			h := strings.ToUpper(hex.EncodeToString(sum[:]))
			var b strings.Builder
			for i := 0; i < len(h); i += 2 {
				if i > 0 {
					b.WriteByte(':')
				}
				b.WriteString(h[i : i+2])
			}
			observed = b.String()
			return nil
		},
	}
	resp, err := client.Get(srv.URL)
	if err != nil {
		t.Fatal(err)
	}
	resp.Body.Close()
	if observed != info.Fingerprint {
		t.Fatalf("handshake fingerprint %q does not match pin %q", observed, info.Fingerprint)
	}
}
