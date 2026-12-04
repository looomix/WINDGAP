//go:build tools

// Keeps the gomobile bind driver in the module graph; gomobile refuses to run
// otherwise. See https://pkg.go.dev/golang.org/x/mobile/cmd/gomobile.
package wgbridge

import _ "golang.org/x/mobile/bind"
