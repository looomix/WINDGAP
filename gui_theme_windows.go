//go:build windows

package main

import (
	"unsafe"

	"golang.org/x/sys/windows"
	"golang.org/x/sys/windows/registry"

	"github.com/lxn/walk"
)

// uiPalette is every colour the dashboard paints. One struct, two values: a new
// colour is added here and filled in twice, so light and dark cannot drift
// apart, and no paint site invents a colour of its own.
//
// WINDGAP's visual language is "editorial technical": warm paper instead of a
// blue frosted glass, a single deep-pine accent instead of a saturated blue,
// clay as the second accent, hairline rules instead of glass rims, and almost
// no corner rounding. Colour is used for state only; surfaces stay quiet.
type uiPalette struct {
	// Surfaces, from the window down to the smallest control.
	window, sidebar, card, cardHover, line, input walk.Color
	// inset is the recessed surface (stat tiles, wells); overlay is the raised
	// popup surface; line2 the subtler inner border.
	inset, overlay, line2 walk.Color
	// Text: primary, secondary, and the faintest (hints, disabled).
	text, dim, faint walk.Color
	// Accent and status.
	accent, accentText, accentSoft, accentLine walk.Color
	ok, okSoft, warn, warnSoft, bad, badSoft   walk.Color
	// Data-viz accents: clay secondary, a brighter green for download, a muted
	// blue for upload, and two supporting hues for the traffic categories.
	accent2, ok2, up, mag, vio walk.Color
	// Controls. Logs deliberately share the same surface language as the rest.
	chip, chipText, toggleOff walk.Color
	// The connect key's fill, top to bottom.
	connectFrom, connectTo walk.Color
	// The key's idle gradient, top to bottom.
	hexFrom, hexTo walk.Color
}

// Light: "纸" — bone paper, ink text, pine accent. No blue anywhere.
var paletteLight = uiPalette{
	window:      rx(241, 237, 228), // #F1EDE4 warm paper
	sidebar:     rx(233, 228, 216), // unused (no rail) but kept for the struct
	card:        rx(255, 252, 246), // #FFFCF6 surface
	cardHover:   rx(247, 242, 232),
	line:        rx(214, 207, 194), // #D6CFC2 hairline
	line2:       rx(228, 222, 210), // #E4DED2 inner hairline
	input:       rx(251, 248, 240),
	inset:       rx(245, 241, 231), // recessed tiles
	overlay:     rx(255, 253, 248),
	text:        rx(23, 25, 24),    // #171918 ink
	dim:         rx(95, 96, 88),    // #5F6058
	faint:       rx(150, 149, 138), // #96958A
	accent:      rx(31, 92, 74),    // #1F5C4A deep pine
	accentText:  rx(252, 250, 244),
	accentSoft:  rx(227, 235, 228),
	accentLine:  rx(185, 205, 191),
	accent2:     rx(180, 116, 74), // #B4744A clay
	ok:          rx(46, 125, 91),
	ok2:         rx(62, 154, 110),
	okSoft:      rx(228, 239, 231),
	warn:        rx(169, 118, 31),
	warnSoft:    rx(246, 237, 220),
	bad:         rx(163, 63, 48),
	badSoft:     rx(247, 231, 227),
	up:          rx(58, 107, 134),
	mag:         rx(155, 74, 99),
	vio:         rx(93, 84, 128),
	chip:        rx(243, 238, 228),
	chipText:    rx(95, 96, 88),
	toggleOff:   rx(201, 194, 180),
	connectFrom: rx(46, 125, 91),
	connectTo:   rx(22, 69, 58),
	hexFrom:     rx(31, 92, 74),
	hexTo:       rx(18, 58, 46),
}

// Dark: "玄武" — neutral basalt, warm off-white text, mint accent.
var paletteDark = uiPalette{
	window:      rx(17, 19, 18), // #111312
	sidebar:     rx(22, 25, 23),
	card:        rx(26, 29, 27), // #1A1D1B
	cardHover:   rx(34, 38, 35),
	line:        rx(44, 49, 45), // #2C312D
	line2:       rx(36, 40, 36),
	input:       rx(26, 29, 27),
	inset:       rx(23, 26, 24),
	overlay:     rx(32, 36, 31),
	text:        rx(237, 233, 223), // #EDE9DF
	dim:         rx(161, 156, 144),
	faint:       rx(110, 107, 97),
	accent:      rx(121, 199, 166), // #79C7A6 mint
	accentText:  rx(11, 26, 20),
	accentSoft:  rx(30, 44, 37),
	accentLine:  rx(51, 80, 63),
	accent2:     rx(217, 160, 91), // #D9A05B clay
	ok:          rx(98, 190, 141),
	ok2:         rx(127, 211, 165),
	okSoft:      rx(27, 42, 34),
	warn:        rx(223, 174, 92),
	warnSoft:    rx(46, 39, 24),
	bad:         rx(222, 133, 116),
	badSoft:     rx(47, 33, 29),
	up:          rx(127, 169, 196),
	mag:         rx(206, 138, 160),
	vio:         rx(156, 147, 196),
	chip:        rx(29, 33, 30),
	chipText:    rx(161, 156, 144),
	toggleOff:   rx(58, 64, 58),
	connectFrom: rx(78, 163, 124),
	connectTo:   rx(28, 90, 68),
	hexFrom:     rx(78, 163, 124),
	hexTo:       rx(28, 90, 68),
}

func rx(r, g, b byte) walk.Color { return walk.RGB(r, g, b) }

// th is the active palette. The paint code reads it on every frame, so the
// theme is a global rather than a parameter; applyTheme is its only writer.
var th = paletteLight

// Shape constants. WINDGAP is a mostly square interface: cards are cut corners
// rather than rounded bubbles, controls are near-rectangles, and only the
// smallest status dots stay circular.
const (
	cardRadius  = 4.0 // content cards and the large popups
	panelRadius = 6.0 // the protocol selector, popups
	ctrlRadius  = 3.0 // buttons, inputs, chips
)

// pillRad is kept for the few places that genuinely want a full pill (badges,
// status text). Everywhere else ctrlRadius is the house style.
func pillRad(h float64) float64 { return h / 2 }

// navRadius is the top navigation tab's corner radius: square, with an
// underline for the active tab.
const navRadius = 0.0

// darkNow reports whether the UI is currently dark. ThemeAuto defers to the
// system's app-theme preference; anything else is explicit.
func darkNow(set clientSettings) bool {
	switch set.Theme {
	case themeDark:
		return true
	case themeAuto:
		return systemDark()
	default:
		return false
	}
}

// systemDark reads Windows' "app mode" preference. A missing value (older
// builds, locked-down profile) means light, which is also the app default.
func systemDark() bool {
	k, err := registry.OpenKey(registry.CURRENT_USER,
		`Software\Microsoft\Windows\CurrentVersion\Themes\Personalize`, registry.QUERY_VALUE)
	if err != nil {
		return false
	}
	defer k.Close()
	v, _, err := k.GetIntegerValue("AppsUseLightTheme")
	if err != nil {
		return false
	}
	return v == 0
}

// applyTheme makes the palette match the settings and repaints. The dark title
// bar is set separately because it lives on the window, not on the canvas.
func (u *natUI) applyTheme() {
	if darkNow(u.m.set) {
		th = paletteDark
	} else {
		th = paletteLight
	}
	setDarkTitleBar(u.mw, darkNow(u.m.set))
	u.setFrameColor()
	u.invalidate()
}

// setDarkTitleBar switches the non-client area between the light and dark
// title bars. DWMWA_USE_IMMERSIVE_DARK_MODE is 20 on current builds and 19 on
// the first ones that shipped it; both are tried, and a failure is ignored
// (the window simply keeps the default bar).
func setDarkTitleBar(mw *walk.MainWindow, dark bool) {
	if mw == nil {
		return
	}
	dwm := windows.NewLazySystemDLL("dwmapi.dll")
	proc := dwm.NewProc("DwmSetWindowAttribute")
	if err := proc.Find(); err != nil {
		return
	}
	v := int32(0)
	if dark {
		v = 1
	}
	for _, attr := range []uintptr{20, 19} {
		r, _, _ := proc.Call(uintptr(mw.Handle()), attr, uintptr(unsafe.Pointer(&v)), 4)
		if r == 0 {
			return
		}
	}
}
