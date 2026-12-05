// Command mklogo renders WINDGAP's brand mark with primitives. One geometry,
// four outputs, so the exe icon, the window brand, and the Android launcher can
// never drift apart again:
//
//   - assets/logo.png, the PNG embedded with go:embed for the window and tray
//     icons (supersampled for clean edges);
//   - logo.ico, the multi-size icon rsrc bakes into the executable;
//   - res/mipmap-*/ic_launcher.png (legacy, API 24-25) and
//     ic_launcher_foreground.png (adaptive, API 26+) for the Android app.
//
// The mark is the same shape drawn live in the navigation bar (a cut-corner
// square with a wind stroke) and in the Compose BrandMark, so the icon and the
// in-app brand never drift.
//
// Usage (from the project root):
//
//	go run ./tools/mklogo -png assets/logo.png -ico logo.ico \
//	    -android android/app/src/main/res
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

// shape selects what the mark's silhouette is: the app badge or, for the round
// launcher icon, a plain disc carrying the same stroke.
type shape int

const (
	shapeBadge shape = iota
	shapeDisc
)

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

// insideDisc is the round launcher variant: a circle filling the square.
func insideDisc(x, y float64) bool {
	dx, dy := x-0.5, y-0.5
	return dx*dx+dy*dy <= 0.25
}

func inside(sh shape, x, y float64) bool {
	if sh == shapeDisc {
		return insideDisc(x, y)
	}
	return insideMark(x, y)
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

// render draws the mark at size px with 4x4 supersampling. inset shrinks the
// mark inside the canvas (fraction of the edge left transparent on each side);
// the Android adaptive foreground needs that room for the launcher's mask.
func render(size int, sh shape, inset float64) *image.NRGBA {
	const ss = 4
	img := image.NewNRGBA(image.Rect(0, 0, size, size))
	span := 1 - 2*inset
	for py := 0; py < size; py++ {
		for px := 0; px < size; px++ {
			var rSum, gSum, bSum, aSum float64
			for sy := 0; sy < ss; sy++ {
				for sx := 0; sx < ss; sx++ {
					u := (float64(px) + (float64(sx)+0.5)/ss) / float64(size)
					v := (float64(py) + (float64(sy)+0.5)/ss) / float64(size)
					mx := (u - inset) / span
					my := (v - inset) / span
					var c color.NRGBA
					switch {
					case mx < 0 || mx > 1 || my < 0 || my > 1:
						c = color.NRGBA{}
					case nearStroke(mx, my):
						c = bone
					case inside(sh, mx, my):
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
		if err := png.Encode(&buf, render(s, shapeBadge, 0)); err != nil {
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

func writePNG(path string, img image.Image) error {
	if dir := filepath.Dir(path); dir != "." {
		if err := os.MkdirAll(dir, 0o755); err != nil {
			return err
		}
	}
	f, err := os.Create(path)
	if err != nil {
		return err
	}
	if err := png.Encode(f, img); err != nil {
		f.Close()
		return err
	}
	return f.Close()
}

// writeAndroid emits one PNG per density for the legacy icon, the round icon,
// and the adaptive foreground. Densities are the stock mdpi..xxxhdpi buckets.
func writeAndroid(res string) error {
	densities := []struct {
		name string
		edge int
	}{{"mdpi", 48}, {"hdpi", 72}, {"xhdpi", 96}, {"xxhdpi", 144}, {"xxxhdpi", 192}}
	for _, d := range densities {
		dir := filepath.Join(res, "mipmap-"+d.name)
		if err := writePNG(filepath.Join(dir, "ic_launcher.png"), render(d.edge, shapeBadge, 0)); err != nil {
			return err
		}
		if err := writePNG(filepath.Join(dir, "ic_launcher_round.png"), render(d.edge, shapeDisc, 0)); err != nil {
			return err
		}
		// Adaptive foreground is 108dp; the mark is kept inside the 72dp safe
		// zone (66dp of art, 21dp of air on each side).
		fg := d.edge * 108 / 48
		if err := writePNG(filepath.Join(dir, "ic_launcher_foreground.png"),
			render(fg, shapeBadge, 0.195)); err != nil {
			return err
		}
	}
	return nil
}

func main() {
	pngOut := flag.String("png", "assets/logo.png", "output PNG for go:embed")
	icoOut := flag.String("ico", "logo.ico", "output multi-size icon")
	pngSize := flag.Int("size", 512, "PNG edge length in pixels")
	resDir := flag.String("android", "", "Android res/ directory to fill (optional)")
	flag.Parse()

	if err := writePNG(*pngOut, render(*pngSize, shapeBadge, 0)); err != nil {
		log.Fatal(err)
	}
	if err := writeICO(*icoOut, []int{16, 24, 32, 48, 64, 128, 256}); err != nil {
		log.Fatal(err)
	}
	log.Printf("wrote %s (%dpx) and %s", *pngOut, *pngSize, *icoOut)
	if *resDir != "" {
		if err := writeAndroid(*resDir); err != nil {
			log.Fatal(err)
		}
		log.Printf("wrote Android launcher icons into %s", *resDir)
	}
}
