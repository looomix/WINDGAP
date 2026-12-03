// Command mklogo renders WINDGAP's brand mark with primitives and writes the
// two artifacts the app needs:
//
//   - assets/logo.png, the PNG embedded with go:embed for the window and tray
//     icons (supersampled for clean edges);
//   - logo.ico, the multi-size icon rsrc bakes into the executable.
//
// The mark is the same shape drawn live in the navigation bar (a cut-corner
// square with a wind stroke), so the icon and the in-app brand never drift.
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
	pine = color.NRGBA{31, 92, 74, 255}    // #1F5C4A
	bone = color.NRGBA{252, 250, 244, 255} // #FCFAF4
)

// zig are the wind-stroke vertices in unit coordinates.
var zig = [][2]float64{{0.18, 0.70}, {0.40, 0.30}, {0.56, 0.56}, {0.74, 0.24}}

const strokeW = 0.105

// insideMark reports whether a unit-square point is inside the badge: a
// rounded square with the top-right corner cut away.
func insideMark(x, y float64) bool {
	if x > 0.78 && y < 0.18 {
		return false
	}
	if x > 0.90 && y < 0.34 {
		return false
	}
	const r = 0.10
	cx := math.Min(math.Max(x, r), 1-r)
	cy := math.Min(math.Max(y, r), 1-r)
	dx, dy := x-cx, y-cy
	return dx*dx+dy*dy <= r*r
}

// nearStroke reports whether a unit point is within half a stroke width of the
// wind polyline.
func nearStroke(x, y float64) bool {
	for i := 0; i+1 < len(zig); i++ {
		if segDist(x, y, zig[i], zig[i+1]) <= strokeW/2 {
			return true
		}
	}
	return false
}

func segDist(px, py float64, a, b [2]float64) float64 {
	vx, vy := b[0]-a[0], b[1]-a[1]
	wx, wy := px-a[0], py-a[1]
	L := vx*vx + vy*vy
	t := 0.0
	if L > 0 {
		t = (wx*vx + wy*vy) / L
		t = math.Min(1, math.Max(0, t))
	}
	dx, dy := px-(a[0]+t*vx), py-(a[1]+t*vy)
	return math.Hypot(dx, dy)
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
					case nearStroke(u, v):
						c = bone
					case insideMark(u, v):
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
