//go:build windows

package main

import "testing"

// The settings page switched from one tall column to a two-column grid. The
// whole point was that a normal window shows it without scrolling, so that is
// what the test asserts: at a content width above setColMinW the four cards sit
// in two columns and the taller column fits the body.
func TestSettingsGridFits(t *testing.T) {
	u := &natUI{m: newNatModel(), k: 1, dw: 1539}
	if !u.settingsGrid() {
		t.Fatalf("content width %v should be a grid", u.contentW())
	}
	if got := u.settingsContentH(); got > shellBodyH {
		t.Fatalf("two-column settings content %v exceeds body %v", got, shellBodyH)
	}

	conn, routing, exit, look := u.settingsLayout()
	if conn.x != routing.x {
		t.Fatalf("connection and routing must share the left column: %v vs %v", conn.x, routing.x)
	}
	if exit.x != look.x {
		t.Fatalf("exit and appearance must share the right column: %v vs %v", exit.x, look.x)
	}
	if exit.x <= conn.x {
		t.Fatalf("the right column must start after the left: %v vs %v", exit.x, conn.x)
	}
	if routing.y <= conn.y || look.y <= exit.y {
		t.Fatal("the second row must sit below the first")
	}
	// Columns are equal width and separated by exactly the gutter.
	if conn.w != exit.w {
		t.Fatalf("columns must be equal width: %v vs %v", conn.w, exit.w)
	}
	if g := exit.x - (conn.x + conn.w); g != setColGap {
		t.Fatalf("column gutter = %v, want %v", g, setColGap)
	}

	// Turning on LAN sharing grows the connection card; only its own column and
	// the page height may move.
	u.m.set.AllowLan = true
	grownConn, grownRouting, grownExit, _ := u.settingsLayout()
	if grownConn.h <= conn.h {
		t.Fatal("enabling LAN sharing must make the connection card taller")
	}
	if grownExit.y != exit.y || grownExit.h != exit.h {
		t.Fatal("the other column must not move when one card grows")
	}
	if grownRouting.y <= grownConn.y+grownConn.h {
		t.Fatal("the card below must follow the taller one in its column")
	}
}

// A narrow window cannot hold a label and a 228px control side by side, so the
// grid collapses back into one scrolling column instead of overlapping rows.
func TestSettingsGridCollapses(t *testing.T) {
	u := &natUI{m: newNatModel(), k: 1, dw: 900}
	if u.settingsGrid() {
		t.Fatalf("content width %v should not be a grid", u.contentW())
	}
	conn, routing, exit, look := u.settingsLayout()
	for _, b := range []setBox{routing, exit, look} {
		if b.x != conn.x || b.w != conn.w {
			t.Fatalf("single column expected at x=%v w=%v, got x=%v w=%v", conn.x, conn.w, b.x, b.w)
		}
	}
	if !(conn.y < routing.y && routing.y < exit.y && exit.y < look.y) {
		t.Fatal("single column must stack all four cards in order")
	}
	if u.settingsContentH() <= shellBodyH {
		t.Fatal("the stacked page is expected to overflow and scroll")
	}
}
