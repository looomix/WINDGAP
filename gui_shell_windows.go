//go:build windows

package main

import (
	"time"

	"github.com/lxn/walk"
)

// The shell: a horizontal navigation bar across the top, and the active page
// underneath it. There is no side rail — the brand, the page tabs and the two
// appearance switches share one band, which leaves the full window width to the
// content and makes every page start on the same baseline.
//
// Vertical budget (page-local, i.e. below the nav):
//
//	0..62    page head (title, subtitle, hairline) — home skips it
//	62..     page body
const (
	shellPadX  = 34.0
	shellHeadH = 62.0

	shellBodyY = shellHeadH + 8
	shellBodyH = 700 - shellBodyY - 14
)

// navH is the navigation band's height in design units; painted above the page
// grid (see natUI.sy) so pages keep authoring from y=0.
const navH = 62.0

// sidebarW is kept for the call sites that used to ask the rail for its width.
// The rail is gone, so the content column starts at the page margin.
func (u *natUI) sidebarW() float64 { return 0 }

// maxContentW is the widest the content column ever gets. Beyond it the layout
// stops stretching and centres, which keeps rows readable on a wide monitor
// instead of leaving labels and their values at opposite ends of the screen.
const maxContentW = 1280.0

// contentX is the content column's left edge: centred once the window is wider
// than the readable maximum, otherwise the page margin.
func (u *natUI) contentX() float64 {
	if w := u.contentW(); u.dw-2*shellPadX > w {
		return (u.dw - w) / 2
	}
	return shellPadX
}

// contentW is the content column width in design units, capped at maxContentW.
func (u *natUI) contentW() float64 {
	w := u.dw - 2*shellPadX
	if w > maxContentW {
		w = maxContentW
	}
	return w
}

type navItem struct {
	page, icon, label string
}

var navItems = []navItem{
	{pageHome, "home", "首页"},
	{pageNodes, "nodes", "模式"},
	{pageSettings, "settings", "设置"},
	{pageLogs, "logs", "日志"},
	{pageAbout, "info", "关于"},
}

func (u *natUI) paintShell(c *walk.Canvas) {
	u.paintTopNav(c)
	// Page-switch transition: the incoming page rises ~12 design px into place
	// over 220ms on an ease-out curve. Only the page body moves — the nav,
	// wallpaper, popups and caption stay pinned — and spinLoop keeps the frames
	// coming until the window closes.
	u.ay = 0
	if d := time.Since(u.pageAnimAt); d < 220*time.Millisecond {
		t := float64(d) / float64(220*time.Millisecond)
		e := 1 - (1-t)*(1-t)*(1-t)
		u.ay = int((1 - e) * 12 * u.k)
	}
	// The home page is the poster view: no page head of its own.
	if u.m.page != pageHome {
		u.paintPageHead(c)
	}
	switch u.m.page {
	case pageNodes:
		u.paintNodes(c)
	case pageSettings:
		u.paintSettings(c)
	case pageAbout:
		u.paintAbout(c, u.contentX(), shellBodyY, u.contentW())
	case pageLogs:
		u.paintLogs(c)
	default:
		u.paintHome(c)
	}
	u.ay = 0
	// Open dropdown overlays next, so they sit above the page (and hit-testing
	// scans spots back to front), and the window buttons above everything.
	u.paintDropdownPopups(c)
	u.paintCaption(c, u.dw)
}

// paintWallpaper is the background: flat paper, a fine dot grid, and one long
// hairline that runs behind the content. No aurora, no wave bands — the surface
// is meant to read as a printed sheet, not as glass.
func (u *natUI) paintWallpaper(c *walk.Canvas, pxW, pxH int) {
	u.fillRect(c, th.window, pxRect(0, 0, pxW, pxH))
	const step = 34.0
	dot := mix(th.window, th.text, 0.07)
	for y := step * 0.5; y < u.dh+capH+navH; y += step {
		for x := step * 0.5; x < u.dw; x += step {
			u.fillRect(c, dot, u.r(x, y, 1.2, 1.2))
		}
	}
	// A single diagonal rule across the upper right, at the same weight as a
	// card hairline: the one piece of decoration on the canvas.
	u.line(c, mix(th.window, th.line, 0.55), u.dw*0.62, -10, u.dw+10, u.dh*0.42)
}

// wallpaperAt reproduces the painted background colour at a design point, so
// the connect key can blend its halo from the surface actually behind it.
func (u *natUI) wallpaperAt(x, y float64) walk.Color { return th.window }

// navRowBg painted the active/hover backing for one nav tab. The active tab is
// now marked by the underline drawn in paintTopNav, so only hover needs a hint.

func (u *natUI) paintTopNav(c *walk.Canvas) {
	wpx := u.mw.ClientBoundsPixels().Width
	if wpx < 10 {
		wpx = 1080
	}
	top := u.s(capH)
	h := u.s(navH)
	u.fillRect(c, th.window, pxRect(0, top, wpx, h))
	u.fillRect(c, th.line, pxRect(0, top+h-1, wpx, 1))

	// Brand: mark, wordmark, and the Chinese name as a quiet second line. The
	// nav's inner content shares the page column, so the brand, the tabs and the
	// switches line up with the cards underneath at every window width.
	cx := u.contentX()
	cw := u.contentW()
	const mark = 24.0
	u.drawBrandMark(c, cx, capH+(navH-mark)/2-4, mark)
	u.navTxt(c, "WINDGAP", u.f.f13b, th.text, cx+mark+8, capH+14, 150, 20)
	u.navTxt(c, "风隙 · WARP 客户端", u.f.f8, th.faint, cx+mark+8, capH+33, 180, 16)

	// Tabs.
	nx := cx + 210
	for _, n := range navItems {
		lw := float64(u.measure(c, tr(n.label), u.f.f13))/u.k + 20
		if u.m.page == n.page {
			u.fillRect(c, th.accent, u.capR(nx, capH+navH-3, lw, 2))
		}
		col := th.dim
		switch {
		case u.m.page == n.page:
			col = th.text
		case u.m.hover == "nav:"+n.page:
			col = th.text
		}
		u.navTxt(c, tr(n.label), u.f.f13, col, nx+6, capH+19, lw, 22)
		u.addSpot("nav:"+n.page, u.capR(nx, capH+8, lw, navH-8), true)
		nx += lw + 10
	}

	// Right side: connection state, theme, language.
	state, stCol := tr("未连接"), th.faint
	switch {
	case u.m.connecting:
		state, stCol = tr("连接中…"), th.warn
	case u.m.connected && u.m.proxyLost:
		state, stCol = tr("直连中"), th.warn
	case u.m.connected:
		state, stCol = tr("已连接"), th.ok
	}
	sw := float64(u.measure(c, state, u.f.f9))/u.k + 26
	right := cx + cw
	sx := right - sw - 8 - 64 - 8 - 86
	u.circleFill(c, stCol, sx+7, capH+navH/2, 3.5)
	u.navTxt(c, state, u.f.f9, stCol, sx+16, capH+20, sw-16, 20)

	themeIcon, themeLabel := "sun", tr("浅色")
	switch {
	case u.m.set.Theme == themeDark:
		themeIcon, themeLabel = "moon", tr("深色")
	case u.m.set.Theme == themeAuto:
		themeIcon, themeLabel = "monitor", tr("跟随系统")
	}
	tx := right - 64 - 8 - 86
	u.navPill(c, tx, capH+17, 86, 28, themeIcon, themeLabel, "theme:cycle")
	lx := right - 64
	langLabel := "中文"
	if u.m.set.Lang == langEN {
		langLabel = "EN"
	}
	u.navPill(c, lx, capH+17, 64, 28, "globe", langLabel, "lang:cycle")
}

// navPill is a hairline-bordered square control in the navigation band.
func (u *natUI) navPill(c *walk.Canvas, x, y, w, h float64, icon, label, id string) {
	r := u.capR(x, y, w, h)
	bg := th.window
	if u.m.hover == id {
		bg = th.card
	}
	u.fillRound(c, bg, r, ctrlRadius)
	u.strokeRound(c, th.line, r, ctrlRadius)
	u.capIcon(c, icon, x+9, y+(h-14)/2, 14, th.dim)
	u.navTxt(c, label, u.f.f9, th.text, x+28, y+4, w-32, 20)
	u.addSpot(id, r, true)
}

// navTxt draws a line in the navigation band (window coordinates, not the page
// grid below it).
func (u *natUI) navTxt(c *walk.Canvas, s string, f *walk.Font, col walk.Color, x, y, w, h float64) {
	u.text(c, s, f, col, u.capR(x, y, w, h), walk.TextSingleLine|walk.TextVCenter|walk.TextLeft|walk.TextEndEllipsis)
}

// capIcon draws one of the vector icons inside the caption/navigation band. The
// icon painters work in page coordinates, so the page origin is temporarily
// pulled back by the caption plus nav height and then restored — one place to
// know about the offset instead of a second icon implementation.
func (u *natUI) capIcon(c *walk.Canvas, kind string, x, y, size float64, col walk.Color) {
	save := u.oy
	u.oy = save - u.s(capH+navH)
	u.icon(c, kind, x, y, size, col)
	u.oy = save
}

// drawBrandMark is the WINDGAP mark: a filled square with a cut corner and a
// white wind stroke through it. Drawn with primitives so it stays sharp at any
// DPI and needs no image asset.
func (u *natUI) drawBrandMark(c *walk.Canvas, x, y, size float64) {
	r := u.capR(x, y, size, size)
	u.fillRect(c, th.accent, r)
	// Cut the top-right corner: two small triangles in the paper colour.
	u.fillRect(c, th.window, u.capR(x+size*0.78, y-1, size*0.26, size*0.18))
	u.fillRect(c, th.window, u.capR(x+size*0.9, y-1, size*0.14, size*0.34))
	// Wind stroke: a shallow zig-zag from lower left to upper right.
	p := func(px, py float64) walk.Point { return u.capPoint(px, py) }
	pts := []walk.Point{
		p(x+size*0.18, y+size*0.70),
		p(x+size*0.40, y+size*0.30),
		p(x+size*0.56, y+size*0.56),
		p(x+size*0.74, y+size*0.24),
	}
	u.polylineCap(c, th.accentText, pts, size*0.10)
}

// polylineCap is polylineW in the caption/navigation band coordinates.
func (u *natUI) polylineCap(c *walk.Canvas, col walk.Color, pts []walk.Point, width float64) {
	if len(pts) < 2 {
		return
	}
	pn := u.penW(col, width)
	if pn == nil {
		return
	}
	defer pn.Dispose()
	_ = c.DrawPolylinePixels(pn, pts)
}

func (u *natUI) paintPageHead(c *walk.Canvas) {
	x := u.contentX()
	u.txt(c, x, 6, 240, 14, "WINDGAP / "+tr(u.pageTitle()), u.f.f8, th.faint)
	u.txt(c, x, 20, u.contentW()-40, 28, tr(u.pageTitle()), u.f.f22b, th.text)
	u.txt(c, x, 48, u.contentW()-40, 16, tr(u.pageSubtitle()), u.f.f9, th.dim)
	u.hline(c, x, shellHeadH-1, u.contentW(), th.line)
}

func (u *natUI) pageTitle() string {
	switch u.m.page {
	case pageNodes:
		return "模式"
	case pageSettings:
		return "设置"
	case pageAbout:
		return "关于"
	case pageLogs:
		return "日志"
	default:
		return "首页"
	}
}

func (u *natUI) pageSubtitle() string {
	switch u.m.page {
	case pageNodes:
		return "切换连接模式 · 管理节点与分组"
	case pageSettings:
		return "连接与接管 · 分流规则 · 出口与启动 · 外观"
	case pageAbout:
		return "本程序 · 开源许可 · 客户端更新 · 内核"
	case pageLogs:
		return "运行日志 · 连接记录 · 调试信息"
	default:
		return "快速概览 · 连接状态 · 节点信息"
	}
}
