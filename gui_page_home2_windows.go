//go:build windows

package main

import (
	"math"
	"time"

	"github.com/lxn/walk"
)

// Home is a two-column console rather than a centred poster.
//
//	┌───────────────────────┬──────────────────────────────────────────────┐
//	│ session card          │  出口 IP / 位置 / 延迟  (three plain tiles)   │
//	│  state · clock · IP   │  协议与节点（wide selector）                  │
//	│  [square connect key] │  session chips                                │
//	│  [connect] [settings] │                                              │
//	├───────────────────────┴──────────────────────────────────────────────┤
//	│ 实时流量 — full-width chart, per-direction stats, application share   │
//	└──────────────────────────────────────────────────────────────────────┘
//
// The left column answers "what is happening and what can I do", the right
// column answers "through where, and how fast". Business logic is untouched:
// every control routes to the same action ids the previous layout used.
func (u *natUI) homeLayout() homeGeo {
	g := homeGeo{}
	g.compactW = u.dw <= 1180
	g.compactH = u.dh <= 640
	g.x, g.w = u.contentX(), u.contentW()

	leftW := 344.0
	if g.compactW {
		leftW = 300
	}
	rightX := g.x + leftW + 26
	rightW := g.w - leftW - 26
	g.stackInfos = rightW < 520
	g.cx = rightX + rightW/2

	heroY := 18.0
	g.infoY = heroY
	g.infoH = 96
	if g.compactH {
		g.infoH = 84
	}
	g.badge = 34

	g.ddX = rightX
	g.ddW = rightW
	g.ddH = 48
	if g.compactH {
		g.ddH = 44
	}
	g.ddY = g.infoY + g.infoH + 14

	g.hintH = 22
	g.showHint = true
	g.hintY = g.ddY + g.ddH + 10

	// The traffic panel starts below whichever column is taller.
	colBottom := heroY + u.homePanelH()
	if b := g.hintY + g.hintH + 18; b > colBottom {
		colBottom = b
	}
	g.trafficY = colBottom
	g.trafficH = u.dh - 16 - g.trafficY
	if g.trafficH < 150 {
		g.trafficH = 150
	}

	g.pad = 16
	if g.compactH {
		g.pad = 12
	}
	g.headH = 30
	g.statsW = 264
	if g.compactW {
		g.statsW = 230
	}
	g.statsRow = g.compactH

	availH := g.trafficH - 2*g.pad - g.headH - 10
	bodyMin, shareNoDonut, shareDonut := 150.0, 124.0, 150.0
	if g.compactH {
		bodyMin, shareNoDonut = 132, 96
	}
	const shareGap = 10.0
	g.showShare = u.m.connected && u.m.shareTotal > 0 &&
		availH >= bodyMin+shareGap+shareNoDonut && g.trafficH >= 210
	g.showDonut = g.showShare && !g.statsRow && availH >= bodyMin+shareGap+shareDonut
	g.shareH = 0
	if g.showShare {
		g.shareH = shareNoDonut
		if g.showDonut {
			g.shareH = shareDonut
		}
		g.bodyH = availH - shareGap - g.shareH
	} else {
		g.bodyH = availH
	}
	if g.bodyH < 70 {
		g.bodyH = 70
	}
	g.bodyY = g.trafficY + g.pad + g.headH + 10
	g.shareY = g.bodyY + g.bodyH + shareGap
	return g
}

// homePanelH is the session card's height, in design units.
func (u *natUI) homePanelH() float64 {
	if u.dh <= 640 {
		return 188
	}
	return 200
}

func (u *natUI) paintHome(c *walk.Canvas) {
	g := u.homeLayout()
	u.paintHomeControl(c, g)
	u.paintInfoCard(c, g.ddX, g.infoY, g.ddW, g.infoH, g)
	u.paintHomeDropdown(c, g.ddX, g.ddY, g.ddW, g.ddH)
	u.paintHomeHints(c, g)
	u.paintTrafficCard(c, g.x, g.trafficY, g.w, g.trafficH, g)
}

// paintHomeControl is the left session card: state, clock, exit, the square key
// and the two actions.
func (u *natUI) paintHomeControl(c *walk.Canvas, g homeGeo) {
	x := g.x
	y := g.infoY
	w := g.ddX - x - 26
	h := u.homePanelH()
	u.cardPlain(c, x, y, w, h)

	// Header: a small square bullet and an eyebrow label.
	u.fillRect(c, th.accent, u.r(x+18, y+18, 8, 8))
	u.txt(c, x+32, y+13, w-50, 18, tr("会话"), u.f.f8, th.dim)

	compact := u.dh <= 640
	r := 46.0
	if compact {
		r = 42
	}
	kcx := x + 18 + r
	kcy := y + 38 + r
	u.paintConnectKey(c, kcx, kcy, r)

	// Text column beside the key.
	tx := kcx + r + 14
	tw := x + w - 18 - tx
	state, stCol := tr("未连接"), th.text
	switch {
	case u.m.connecting || u.m.working:
		state, stCol = tr("连接中"), th.warn
	case u.m.connected && u.m.proxyLost:
		state, stCol = tr("直连中"), th.warn
	case u.m.connected:
		state, stCol = tr("已连接"), th.ok
	}
	if tw < 90 {
		tw = 90
	}
	u.txt(c, tx, y+36, tw, 30, state, u.f.f25b, stCol)

	// Session clock: the running time while up, the attempt time while
	// connecting, and a dash when there is nothing to count.
	clock := "—"
	switch {
	case u.m.connected:
		clock = clockText(sessionUptime(u.m.status))
	case (u.m.connecting || u.m.working) && !u.m.connectAt.IsZero():
		d := time.Since(u.m.connectAt)
		if d < time.Hour {
			s := int64(d.Seconds())
			clock = itoa(s/60) + ":" + pad2(s%60)
		} else {
			clock = clockText(d)
		}
	}
	u.txt(c, tx, y+74, tw, 28, clock, u.f.fmonoL, th.dim)

	// Exit address and latency: two quiet lines.
	exit := tr("未接管系统代理")
	if u.m.connected {
		if ip := u.displayIP(); ip != "" {
			exit = ip
		}
	}
	u.txt(c, tx, y+106, tw, 18, exit, u.f.f9, th.text)
	sub := tr("直连")
	if u.m.connected {
		sub = tr("出口")
		if ms := u.m.latency; ms > 0 {
			sub = itoa(ms) + " ms"
		}
	}
	u.txt(c, tx, y+126, tw, 16, sub, u.f.f8, th.faint)

	// Actions pinned to the card's foot.
	by := y + h - 54
	bw := (w - 36 - 10) * 0.62
	label, primary, enabled := tr("连接"), true, true
	switch {
	case u.m.connecting:
		label = tr("取消")
	case u.m.working:
		label, enabled = tr("处理中…"), false
	case u.m.connected:
		label, primary = tr("断开"), false
	}
	u.button(c, x+18, by, bw, 38, "connect", label, primary, enabled)
	u.button(c, x+18+bw+10, by, w-36-bw-10, 38, "go:settings", tr("设置"), false, true)
}

// chamferPath is a square with its four corners cut off, as a closed point list
// in device pixels. It is the key's outline and the same geometry as the brand
// mark: a hard-edged square that is missing its corners rather than rounded.
func (u *natUI) chamferPath(x, y, side, cut float64) []walk.Point {
	c := cut
	s := side
	return []walk.Point{
		u.p(x+c, y), u.p(x+s-c, y),
		u.p(x+s, y+c), u.p(x+s, y+s-c),
		u.p(x+s-c, y+s), u.p(x+c, y+s),
		u.p(x, y+s-c), u.p(x, y+c),
		u.p(x+c, y),
	}
}

// pad2 is a two-digit minute/second field for the attempt clock.
func pad2(v int64) string {
	if v < 10 {
		return "0" + itoa(v)
	}
	return itoa(v)
}

// paintConnectKey is the focal control: a square gate with cut corners, a
// hairline frame, and the power mark. Connected fills it with the accent and
// draws a check; connecting sweeps a single light band down the face; idle keeps
// the recessed surface and a breathing rim.
func (u *natUI) paintConnectKey(c *walk.Canvas, cx, cy, r float64) {
	connecting := u.m.connecting || u.m.working
	connected := u.m.connected && !connecting
	winding := connecting && (!u.m.connecting || u.m.cancelling)
	t := float64(time.Now().UnixNano()) / 1e9
	clickable := (!u.m.working || u.m.connecting) && !u.m.cancelling

	side := 2 * r
	x0, y0 := cx-r, cy-r
	box := u.r(x0, y0, side, side)

	// Breathing rim: an expanding square outline while the state is in motion.
	if connecting && !connected {
		ph := math.Mod(t, 2.2) / 2.2
		u.strokeRound(c, mix(th.window, th.accent, 0.30*(1-ph)),
			u.r(x0-6-ph*10, y0-6-ph*10, side+12+ph*20, side+12+ph*20), panelRadius)
	}
	if u.m.hover == "connect" && clickable {
		u.strokeRound(c, th.accentLine, u.r(x0-4, y0-4, side+8, side+8), panelRadius)
	}

	// Idle keeps the card surface, not th.inset: the corner notches below are
	// punched in th.card, and an inset fill one shade darker turned those four
	// rectangles into bright blocks — the key read as a blank white square with a
	// plus sign behind it. Same colour, and the notches only break the frame.
	fill := th.card
	frame := mix(th.line, th.accent, 0.30)
	glyph := th.accent
	word := th.dim
	switch {
	case connected:
		fill, frame, glyph, word = th.accent, th.accent, th.accentText, th.accentText
	case winding:
		fill, frame, glyph, word = th.warnSoft, th.warn, th.warn, th.warn
	case connecting:
		fill, frame, glyph, word = th.card, th.accent, th.accent, th.accent
	}
	if connected {
		u.fillRound(c, fill, box, panelRadius)
	} else {
		// The cut-corner square is drawn as one closed octagon instead of a
		// rounded rect with the corners painted over: the old punch-out left four
		// bright blocks on the card and broke the frame into a plus sign.
		u.polylineW(c, frame, u.chamferPath(x0, y0, side, 12), 1.2)
	}

	// Connecting: one light band sweeping down the face.
	if connecting && !connected {
		ph := math.Mod(t, 2.0) / 2.0
		bandY := y0 + 8 + ph*(side-16)
		u.fillRect(c, mix(fill, th.accent, 0.30), u.r(x0+8, bandY, side-16, 2))
	}

	g := r * 0.72
	gy := cy - 6
	if connected {
		u.polylineW(c, glyph, []walk.Point{
			u.p(cx-0.32*g, gy+0.02*g),
			u.p(cx-0.06*g, gy+0.30*g),
			u.p(cx+0.36*g, gy-0.26*g),
		}, 0.13*g)
	} else {
		u.powerGlyph(c, cx, gy, g, glyph)
	}

	// The caption names the state, not the verb: the button under the card owns
	// "连接/断开", and a key captioned "连接" above that button read as two
	// identical controls.
	label := tr("待连接")
	switch {
	case connected && u.m.proxyLost:
		label = tr("直连中")
	case connected:
		label = tr("已连通")
	case winding:
		label = tr("断开中")
		if u.m.cancelling {
			label = tr("正在取消")
		}
	case connecting:
		label = tr("连接中")
	}
	u.textC(c, label, u.f.f9, word, u.r(x0+6, y0+side-30, side-12, 20))
	u.addSpot("connect", u.r(x0-6, y0-6, side+12, side+12), clickable)
}
