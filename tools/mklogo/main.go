// Command mklogo renders WINDGAP's brand mark with primitives and writes the
// two artifacts the app needs:
//
//   - assets/logo.png, the PNG embedded with go:embed for the window and tray
//     icons (supersampled for clean edges);
//   - logo.ico, the multi-size icon rsrc bakes into the executable.
//
// The mark is the same geometry the Android launcher uses: a rounded pine tile
// with three parallel wind slats, cut by one slanted slit so the tile shows
// through. "Wind through a gap" is the name; drawing it with primitives keeps
// the icon and the in-app brand from drifting.
//
// Usage (from the project root):
//
//	go run ./tools/mklogo -png assets/logo.png -ico logo.ico
package main

import (
	"bytes"
	"encoding/binary"
	"flag"
	"image"
	"image/color"
	"image/png"
	"log"
	"math"
	"os"
	"path/filepath"
)

var (
	pine = color.NRGBA{27, 65, 51, 255}    // #1B4133
	bone = color.NRGBA{246, 240, 226, 255} // #F6F0E2
)

const (
	// Tile geometry, unit square.
	tileRadius = 0.221 // corner radius

	// Slats run left to right and rise to the right; the slope is dy/dx in
	// image coordinates, negative because y grows downwards.
	slatSlope  = -0.246
	slatLeft   = 0.160
	slatRight  = 0.900
	slatHeight = 0.058
	slatFirst  = 0.600 // centre line of the lowest slat at x = 0.5
	slatGap    = 0.130 // centre-to-centre spacing

	// One slit crosses every slat, slightly off vertical.
	slitHalf   = 0.016
	slitCenter = 0.585 // mid-line at y = 0; it drifts left as y grows
	slitDrift  = -0.075
)

// insideTile reports whether a unit-square point is inside the rounded tile.
func insideTile(x, y float64) bool {
	lo, hi := tileRadius, 1-tileRadius
	cx := math.Min(math.Max(x, lo), hi)
	cy := math.Min(math.Max(y, lo), hi)
	dx, dy := x-cx, y-cy
	return dx*dx+dy*dy <= tileRadius*tileRadius
}

// insideSlat reports whether a point falls in one of the wind slats, with the
// slit taken out so the tile shows through it.
func insideSlat(x, y float64) bool {
	if x < slatLeft || x > slatRight {
		return false
	}
	centre := lowestSlatCentre(x)
	for i := 0; i < 3; i++ {
		if math.Abs(y-centre) <= slatHeight/2 {
			return math.Abs(x-slitCentre(y)) > slitHalf
		}
		centre -= slatGap
	}
	return false
}

// lowestSlatCentre is the centre line of the lowest slat at a given x.
func lowestSlatCentre(x float64) float64 {
	return slatFirst + slatSlope*(x-0.5)
}

// slitCentre is the mid-line of the slit at a given y.
func slitCentre(y float64) float64 {
	return slitCenter + slitDrift*y
}

// render draws the mark at size px with 4x4 supersampling.
func render(size int) *image.NRGBA {
	const ss = 4
	img := image.NewNRGBA(image.Rect(0, 0, size, size))
	for py := 0; py < size; py++ {
		for px := 0; px < size; px++ {
			var rSum, gSum, bSum, aSum float64
			for sy := 0; sy < ss; sy++ {
				for sx := 0; sx < ss; sx++ {
					u := (float64(px) + (float64(sx)+0.5)/ss) / float64(size)
					v := (float64(py) + (float64(sy)+0.5)/ss) / float64(size)
					var c color.NRGBA
					switch {
					case insideSlat(u, v):
						c = bone
					case insideTile(u, v):
						c = pine
					default:
						c = color.NRGBA{}
					}
					af := float64(c.A) / 255
					rSum += float64(c.R) * af
					gSum += float64(c.G) * af
					bSum += float64(c.B) * af
					aSum += af
				}
			}
			a := aSum / float64(ss*ss)
			if a <= 0 {
				continue
			}
			img.SetNRGBA(px, py, color.NRGBA{
				R: uint8(math.Round(rSum / aSum)),
				G: uint8(math.Round(gSum / aSum)),
				B: uint8(math.Round(bSum / aSum)),
				A: uint8(math.Round(a * 255)),
			})
		}
	}
	return img
}

// writeICO packs PNG images into an .ico container (PNG-compressed entries are
// valid for every size Windows needs here).
func writeICO(path string, sizes []int) error {
	type entry struct {
		size int
		data []byte
	}
	var entries []entry
	for _, s := range sizes {
		var buf bytes.Buffer
		if err := png.Encode(&buf, render(s)); err != nil {
			return err
		}
		entries = append(entries, entry{s, buf.Bytes()})
	}
	var out bytes.Buffer
	binary.Write(&out, binary.LittleEndian, uint16(0)) // reserved
	binary.Write(&out, binary.LittleEndian, uint16(1)) // type: icon
	binary.Write(&out, binary.LittleEndian, uint16(len(entries)))
	offset := 6 + 16*len(entries)
	for _, e := range entries {
		dim := byte(e.size)
		if e.size >= 256 {
			dim = 0
		}
		out.WriteByte(dim)                                  // width
		out.WriteByte(dim)                                  // height
		out.WriteByte(0)                                    // palette
		out.WriteByte(0)                                    // reserved
		binary.Write(&out, binary.LittleEndian, uint16(1))  // planes
		binary.Write(&out, binary.LittleEndian, uint16(32)) // bpp
		binary.Write(&out, binary.LittleEndian, uint32(len(e.data)))
		binary.Write(&out, binary.LittleEndian, uint32(offset))
		offset += len(e.data)
	}
	for _, e := range entries {
		out.Write(e.data)
	}
	return os.WriteFile(path, out.Bytes(), 0o644)
}

func main() {
	pngOut := flag.String("png", "assets/logo.png", "output PNG for go:embed")
	icoOut := flag.String("ico", "logo.ico", "output multi-size icon")
	pngSize := flag.Int("size", 256, "PNG edge length in pixels")
	flag.Parse()

	if dir := filepath.Dir(*pngOut); dir != "." {
		_ = os.MkdirAll(dir, 0o755)
	}
	f, err := os.Create(*pngOut)
	if err != nil {
		log.Fatal(err)
	}
	if err := png.Encode(f, render(*pngSize)); err != nil {
		log.Fatal(err)
	}
	f.Close()

	if err := writeICO(*icoOut, []int{16, 24, 32, 48, 64, 128, 256}); err != nil {
		log.Fatal(err)
	}
	log.Printf("wrote %s (%dpx) and %s", *pngOut, *pngSize, *icoOut)
}
