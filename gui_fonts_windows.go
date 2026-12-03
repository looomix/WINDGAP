//go:build windows

package main

import (
	_ "embed"
	"os"
	"path/filepath"
	"sync"
	"unsafe"

	"golang.org/x/sys/windows"
)

// The display typeface is shipped with the program rather than assumed to be
// installed: Barlow carries the wordmark, the session clock and every large
// numeric reading, which is what gives WINDGAP a different voice from the
// system UI font used for Chinese body text.
//
//go:embed assets/fonts/Barlow-Regular.ttf
var barlowRegular []byte

//go:embed assets/fonts/Barlow-Medium.ttf
var barlowMedium []byte

//go:embed assets/fonts/Barlow-SemiBold.ttf
var barlowSemiBold []byte

var fontsOnce sync.Once

// installBrandFonts registers the bundled faces for this process only
// (FR_PRIVATE): nothing is installed system-wide, and the files are dropped in
// the temp folder so a portable copy has no extra visible files.
func installBrandFonts() {
	fontsOnce.Do(func() {
		dir := filepath.Join(os.TempDir(), "windgap-fonts")
		if err := os.MkdirAll(dir, 0o755); err != nil {
			return
		}
		files := map[string][]byte{
			"Barlow-Regular.ttf":  barlowRegular,
			"Barlow-Medium.ttf":   barlowMedium,
			"Barlow-SemiBold.ttf": barlowSemiBold,
		}
		gdi32 := windows.NewLazySystemDLL("gdi32.dll")
		add := gdi32.NewProc("AddFontResourceExW")
		const frPrivate = 0x10
		for name, data := range files {
			p := filepath.Join(dir, name)
			if _, err := os.Stat(p); err != nil {
				if err := os.WriteFile(p, data, 0o644); err != nil {
					continue
				}
			}
			ptr, err := windows.UTF16PtrFromString(p)
			if err != nil {
				continue
			}
			add.Call(uintptr(unsafe.Pointer(ptr)), frPrivate, 0)
		}
	})
}
