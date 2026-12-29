package web

import (
	"embed"
	"io/fs"
)

// dist is populated by the Docker build (and by `npm run build` + copy for local builds).
//
//go:embed all:dist
var dist embed.FS

func Dist() fs.FS {
	sub, err := fs.Sub(dist, "dist")
	if err != nil {
		panic(err)
	}
	return sub
}
