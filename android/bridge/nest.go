package wgbridge

// MASQUE in MASQUE.
//
// The desktop build does this in nest.go: one CONNECT-IP tunnel carries the
// QUIC connection of a second CONNECT-IP tunnel. mihomo cannot express it —
// its masque outbound can push TCP/UDP through a tunnel but cannot push its
// own QUIC handshake through another masque outbound (both the direct
// dialer-proxy chain and a socks relay come back with a deadline, the inner
// stream dying with H3_NO_ERROR), because the outer tunnel only forwards
// L3 packets and mihomo has no way to originate the inner QUIC from inside
// those packets.
//
// So this file does exactly what the outer tunnel expects and nothing more:
// it takes the outer CONNECT-IP connection, wraps it in a net.PacketConn that
// speaks IPv4/UDP-in-IPv4, dials the second QUIC connection through it, and
// finally pumps the inner tunnel's IP packets to the VpnService descriptor
// and back. No gVisor stack is involved — WARP is already an L3 tunnel, the
// edge does the routing, so raw packet passthrough is the correct data path.

import (
	"context"
	"crypto/ecdsa"
	"crypto/x509"
	"encoding/base64"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"math/rand"
	"net"
	"net/netip"
	"os"
	"strings"
	"sync"
	"time"

	connectip "github.com/metacubex/connect-ip-go"
	"github.com/metacubex/mihomo/log"
	"github.com/metacubex/mihomo/transport/masque"
	"github.com/metacubex/quic-go"
	"github.com/metacubex/tls"
	"github.com/miekg/dns"
)

const (
	nestSNI     = "consumer-masque.cloudflareclient.com"
	nestConnect = "https://cloudflareaccess.com"
	nestMTU     = 1280
)

// NestConfig is everything both layers need. The two devices are independent
// WARP enrolments: same edge, different keys, different inner addresses.
type NestConfig struct {
	OuterPrivateKey string // base64 DER, SEC1
	OuterPeerKey    string // base64 DER, PKIX
	OuterAddressV4  string // 172.16.0.2
	OuterEndpoint   string // 162.159.198.2
	InnerPrivateKey string
	InnerPeerKey    string
	InnerAddressV4  string
	InnerEndpoint   string
	SNI             string
}

func (c *NestConfig) normalize() {
	if c.SNI == "" {
		c.SNI = nestSNI
	}
	if c.OuterEndpoint == "" {
		c.OuterEndpoint = "162.159.198.2"
	}
	if c.InnerEndpoint == "" {
		c.InnerEndpoint = c.OuterEndpoint
	}
}

func parseKeys(privB64, peerB64, sni string) (*ecdsa.PrivateKey, *tls.Config, error) {
	privDER, err := base64.StdEncoding.DecodeString(privB64)
	if err != nil {
		return nil, nil, fmt.Errorf("private key base64: %w", err)
	}
	priv, err := x509.ParseECPrivateKey(privDER)
	if err != nil {
		return nil, nil, fmt.Errorf("private key DER: %w", err)
	}
	peerDER, err := base64.StdEncoding.DecodeString(peerB64)
	if err != nil {
		return nil, nil, fmt.Errorf("peer key base64: %w", err)
	}
	peerAny, err := x509.ParsePKIXPublicKey(peerDER)
	if err != nil {
		return nil, nil, fmt.Errorf("peer key DER: %w", err)
	}
	peer, ok := peerAny.(*ecdsa.PublicKey)
	if !ok {
		return nil, nil, errors.New("peer key is not ECDSA")
	}
	tlsConf, err := masque.PrepareTlsConfig(priv, peer, sni, true)
	if err != nil {
		return nil, nil, err
	}
	return priv, tlsConf, nil
}

func quicConf() *quic.Config {
	return &quic.Config{
		EnableDatagrams:   true,
		InitialPacketSize: 1242,
		KeepAlivePeriod:   25 * time.Second,
		MaxIdleTimeout:    60 * time.Second,
		// quic-go's default is 5s, which is far too tight for a handshake
		// carried through the outer tunnel on a mobile link: one dropped
		// Initial and the retransmit misses the idle window, and the dial
		// fails with "timeout: no recent network activity" even though the
		// path is fine. Match the 25s dial budget instead.
		HandshakeIdleTimeout: 20 * time.Second,
	}
}

// Tunnel is a live two-layer connection; Close tears both layers down.
type Tunnel struct {
	Outer   *connectip.Conn
	Inner   *connectip.Conn
	localV4 netip.Addr
	cancel  context.CancelFunc
	closers []io.Closer

	// One background reader owns the inner tunnel's datagrams; echo, the exit
	// probe and the TUN pump all draw from innerCh in sequence, so no two
	// receivers compete for a single QUIC datagram.
	innerCh   chan []byte
	innerStop context.CancelFunc
}

func (t *Tunnel) Close() {
	if t.innerStop != nil {
		t.innerStop()
	}
	if t.cancel != nil {
		t.cancel()
	}
	for _, c := range t.closers {
		if c != nil {
			_ = c.Close()
		}
	}
}

// DialNest establishes outer CONNECT-IP, dials the inner QUIC through it and
// establishes the inner CONNECT-IP. On return every packet written to
// Inner.WritePacket leaves through the outer tunnel.
func DialNest(ctx context.Context, cfg NestConfig) (*Tunnel, error) {
	cfg.normalize()

	_, outerTLS, err := parseKeys(cfg.OuterPrivateKey, cfg.OuterPeerKey, cfg.SNI)
	if err != nil {
		return nil, fmt.Errorf("outer credentials: %w", err)
	}
	_, innerTLS, err := parseKeys(cfg.InnerPrivateKey, cfg.InnerPeerKey, cfg.SNI)
	if err != nil {
		return nil, fmt.Errorf("inner credentials: %w", err)
	}

	outerAddr, err := net.ResolveUDPAddr("udp", net.JoinHostPort(cfg.OuterEndpoint, "443"))
	if err != nil {
		return nil, err
	}
	// The outer dial is the one handshake that has no tunnel beneath it yet, so
	// a single dropped Initial on a lossy link used to doom the whole nest even
	// though the path is fine. Retry it on a fresh socket, exactly like the
	// inner layer already does; a dropped reply is simply asked again.
	var (
		outerQuic *quic.Conn
		outerErr  error
		outerPc   net.PacketConn
	)
	for attempt := 0; attempt < 2 && outerQuic == nil; attempt++ {
		pc, err := net.ListenPacket("udp", ":0")
		if err != nil {
			return nil, err
		}
		dialCtx, cancel := context.WithTimeout(ctx, 20*time.Second)
		outerQuic, outerErr = quic.Dial(dialCtx, pc, outerAddr, outerTLS, quicConf())
		cancel()
		if outerErr != nil {
			_ = pc.Close()
			logf("nest: outer quic attempt %d: %v", attempt+1, outerErr)
			continue
		}
		outerPc = pc
	}
	if outerQuic == nil {
		return nil, fmt.Errorf("outer quic: %w", outerErr)
	}

	nestCtx, nestCancel := context.WithTimeout(ctx, 25*time.Second)
	defer nestCancel()
	outerTr, outerConn, err := masque.ConnectTunnel(nestCtx, outerQuic, nestConnect)
	if err != nil {
		_ = outerQuic.CloseWithError(0, "outer failed")
		_ = outerPc.Close()
		return nil, fmt.Errorf("outer connect-ip: %w", err)
	}

	local, err := netip.ParseAddr(firstNonEmpty(cfg.OuterAddressV4, "172.16.0.2"))
	if err != nil {
		_ = outerConn.Close()
		_ = outerTr.Close()
		_ = outerQuic.CloseWithError(0, "bad address")
		_ = outerPc.Close()
		return nil, fmt.Errorf("outer address: %w", err)
	}
	innerLocal, err := netip.ParseAddr(firstNonEmpty(cfg.InnerAddressV4, "172.16.0.2"))
	if err != nil {
		innerLocal = netip.MustParseAddr("172.16.0.2")
	}

	// The inner layer dials through the outer tunnel. It gets its own budget
	// (the outer handshake must not starve it) and one retry: the outer tunnel
	// is already live, so a dropped inner handshake is cheap to redo, and this
	// is exactly the path that used to fail intermittently on mobile links.
	var innerConn *connectip.Conn
	var innerClosers []io.Closer
	var innerErr error
	for attempt := 0; attempt < 2 && innerConn == nil; attempt++ {
		innerCtx, innerCancel := context.WithTimeout(ctx, 25*time.Second)
		innerConn, innerClosers, innerErr = dialInnerLayer(innerCtx, outerConn, local, cfg.InnerEndpoint, innerTLS)
		innerCancel()
	}
	if innerConn == nil {
		_ = outerConn.Close()
		_ = outerTr.Close()
		_ = outerQuic.CloseWithError(0, "inner failed")
		_ = outerPc.Close()
		if innerErr == nil {
			innerErr = errors.New("inner layer failed after retries")
		}
		return nil, fmt.Errorf("inner quic: %w", innerErr)
	}

	t := &Tunnel{
		Outer:   outerConn,
		Inner:   innerConn,
		localV4: innerLocal,
		closers: append(innerClosers,
			outerTr, quicCloser{outerQuic}, outerConn, outerPc),
	}
	readerCtx, readerCancel := context.WithCancel(context.Background())
	t.innerStop = readerCancel
	t.innerCh = make(chan []byte, 32)
	go t.innerReader(readerCtx)
	return t, nil
}

// dialInnerLayer dials the inner QUIC and CONNECT-IP through the live outer
// CONNECT-IP connection, and returns the connection plus everything that must
// be closed to tear that layer down.
func dialInnerLayer(ctx context.Context, outer *connectip.Conn, local netip.Addr, endpoint string, tlsConf *tls.Config) (*connectip.Conn, []io.Closer, error) {
	pc := newUDPOverIP(outer, local, net.JoinHostPort(endpoint, "443"))
	qc, err := quic.Dial(ctx, pc, pc.RemoteAddr(), tlsConf, quicConf())
	if err != nil {
		_ = pc.Close()
		return nil, nil, err
	}
	tr, conn, err := masque.ConnectTunnel(ctx, qc, nestConnect)
	if err != nil {
		_ = qc.CloseWithError(0, "inner connect-ip failed")
		_ = pc.Close()
		return nil, nil, err
	}
	return conn, []io.Closer{tr, quicCloser{qc}, pc}, nil
}

type quicCloser struct{ c *quic.Conn }

func (q quicCloser) Close() error { return q.c.CloseWithError(0, "closed") }

func firstNonEmpty(v, fallback string) string {
	if v == "" {
		return fallback
	}
	return v
}

// ---------------------------------------------------------------- UDP over IP

// udpOverIP presents the outer CONNECT-IP tunnel as a UDP PacketConn, and
// builds the IPv4/UDP packets itself. Only one flow is needed (the inner
// QUIC handshake to the edge), so a single local port and peer are enough.
type udpOverIP struct {
	ip     *connectip.Conn
	local  netip.Addr
	port   uint16
	remote *net.UDPAddr
	sw     []byte
	req    []byte

	mu       sync.Mutex
	closed   bool
	readDead time.Time
	readCh   chan udpPacket
	closeCh  chan struct{}
	once     sync.Once
}

type udpPacket struct {
	payload []byte
	from    *net.UDPAddr
}

func newUDPOverIP(ip *connectip.Conn, local netip.Addr, remote string) *udpOverIP {
	ra, err := net.ResolveUDPAddr("udp", remote)
	if err != nil {
		ra = &net.UDPAddr{IP: net.IPv4zero, Port: 443}
	}
	u := &udpOverIP{
		ip:      ip,
		local:   local,
		port:    uint16(32768 + rand.Intn(20000)),
		remote:  ra,
		readCh:  make(chan udpPacket, 32),
		closeCh: make(chan struct{}),
	}
	u.sw = make([]byte, 0, 64)
	go u.loop()
	return u
}

func (u *udpOverIP) loop() {
	for {
		buf, err := u.ip.ReadPacket()
		if err != nil {
			select {
			case <-u.closeCh:
			default:
				close(u.closeCh)
			}
			return
		}
		src, sport, dport, payload, ok := demuxV4UDP(buf)
		if !ok || dport != u.port {
			continue
		}
		pkt := udpPacket{payload: payload, from: &net.UDPAddr{IP: src.AsSlice(), Port: int(sport)}}
		u.mu.Lock()
		select {
		case u.readCh <- pkt:
		default: // drop when the reader is slow, QUIC retransmits
		}
		u.mu.Unlock()
	}
}

func (u *udpOverIP) ReadFrom(p []byte) (int, net.Addr, error) {
	var deadline <-chan time.Time
	u.mu.Lock()
	if !u.readDead.IsZero() {
		d := time.Until(u.readDead)
		if d <= 0 {
			u.mu.Unlock()
			return 0, nil, os.ErrDeadlineExceeded
		}
		t := time.NewTimer(d)
		defer t.Stop()
		deadline = t.C
	}
	u.mu.Unlock()

	select {
	case pkt := <-u.readCh:
		n := copy(p, pkt.payload)
		return n, pkt.from, nil
	case <-deadline:
		return 0, nil, os.ErrDeadlineExceeded
	case <-u.closeCh:
		return 0, nil, net.ErrClosed
	}
}

func (u *udpOverIP) WriteTo(p []byte, addr net.Addr) (int, error) {
	dst, ok := addr.(*net.UDPAddr)
	if !ok || dst.IP == nil {
		return 0, errors.New("udpOverIP: need UDPAddr")
	}
	dstIP, ok := netip.AddrFromSlice(dst.IP)
	if !ok {
		return 0, errors.New("udpOverIP: bad destination")
	}
	pkt := buildV4UDP(u.local, dstIP, u.port, uint16(dst.Port), p)
	if _, err := u.ip.WritePacket(pkt); err != nil {
		return 0, err
	}
	return len(p), nil
}

func (u *udpOverIP) Close() error {
	u.once.Do(func() { close(u.closeCh) })
	return nil
}

func (u *udpOverIP) LocalAddr() net.Addr {
	return &net.UDPAddr{IP: u.local.AsSlice(), Port: int(u.port)}
}

func (u *udpOverIP) RemoteAddr() net.Addr { return u.remote }

func (u *udpOverIP) SetDeadline(t time.Time) error {
	_ = u.SetReadDeadline(t)
	return nil
}

func (u *udpOverIP) SetReadDeadline(t time.Time) error {
	u.mu.Lock()
	u.readDead = t
	u.mu.Unlock()
	return nil
}

func (u *udpOverIP) SetWriteDeadline(time.Time) error { return nil }

func checksum(data []byte) uint16 {
	var sum uint32
	for i := 0; i+1 < len(data); i += 2 {
		sum += uint32(data[i])<<8 | uint32(data[i+1])
	}
	if len(data)%2 == 1 {
		sum += uint32(data[len(data)-1]) << 8
	}
	for sum>>16 != 0 {
		sum = (sum & 0xffff) + (sum >> 16)
	}
	return ^uint16(sum)
}

// buildV4UDP frames one IPv4/UDP datagram. UDP checksum stays zero, which
// IPv4 explicitly allows and Cloudflare accepts.
func buildV4UDP(src, dst netip.Addr, sport, dport uint16, payload []byte) []byte {
	total := 20 + 8 + len(payload)
	b := make([]byte, total)
	b[0] = 0x45
	binary.BigEndian.PutUint16(b[2:4], uint16(total))
	b[8] = 64
	b[9] = 17 // UDP
	s4 := src.As4()
	d4 := dst.As4()
	copy(b[12:16], s4[:])
	copy(b[16:20], d4[:])
	binary.BigEndian.PutUint16(b[10:12], checksum(b[0:20]))
	binary.BigEndian.PutUint16(b[20:22], sport)
	binary.BigEndian.PutUint16(b[22:24], dport)
	binary.BigEndian.PutUint16(b[24:26], uint16(8+len(payload)))
	copy(b[28:], payload)
	return b
}

// demuxV4UDP slices the UDP payload out of an IPv4 packet; ok is false for
// anything that is not a well-formed IPv4/UDP datagram.
func demuxV4UDP(b []byte) (src netip.Addr, sport, dport uint16, payload []byte, ok bool) {
	if len(b) < 28 || b[0]>>4 != 4 {
		return
	}
	ihl := int(b[0]&0x0f) * 4
	if ihl < 20 || len(b) < ihl+8 {
		return
	}
	if b[9] != 17 {
		return
	}
	src, ok = netip.AddrFromSlice(b[12:16])
	if !ok {
		return
	}
	sport = binary.BigEndian.Uint16(b[ihl : ihl+2])
	dport = binary.BigEndian.Uint16(b[ihl+2 : ihl+4])
	length := int(binary.BigEndian.Uint16(b[ihl+4 : ihl+6]))
	if length < 8 || ihl+length > len(b) {
		return
	}
	payload = b[ihl+8 : ihl+length]
	ok = true
	return
}

// --------------------------------------------------------------- live tunnel

type nestPhase int32

const (
	nestIdle nestPhase = iota
	nestDialing
	nestUp
	nestFailed
)

var (
	nestMu     sync.Mutex
	nestState  nestPhase = nestIdle
	nestErr    string
	nestTunnel *Tunnel
	nestCancel context.CancelFunc

	nestExitMu  sync.Mutex
	nestExitIP  string
	nestExitLoc string
)

// MasqueNestExitIP reports the second-hop egress address the bridge probed
// through the inner tunnel; empty until the probe answers.
func MasqueNestExitIP() string {
	nestExitMu.Lock()
	defer nestExitMu.Unlock()
	return nestExitIP
}

// MasqueNestExitCountry reports the country code the whoami record returned.
func MasqueNestExitCountry() string {
	nestExitMu.Lock()
	defer nestExitMu.Unlock()
	return nestExitLoc
}

// StartMasqueNest brings the two layers up in the background and pumps the
// inner tunnel to the VpnService descriptor. tunFd = -1 keeps the packets in
// memory (used by the host probe).
//
// Dialing takes seconds, so this returns at once: the caller polls
// MasqueNestUp / MasqueNestError instead of blocking the service thread.
func StartMasqueNest(cfg NestConfig, tunFd int) error {
	// The nest path never calls Start(), so without this the bridge's own logf
	// (and the log-file mirror) is never set up: every outer/inner handshake
	// error disappears instead of landing in core.log, leaving the UI with only
	// a generic "外层或内层握手失败". capture() is idempotent and also used by
	// the core path, so the two transports share one subscriber.
	capture()
	nestMu.Lock()
	if nestState == nestDialing || nestState == nestUp {
		nestMu.Unlock()
		return errors.New("masque nest already running")
	}
	nestState, nestErr = nestDialing, ""
	nestExitMu.Lock()
	nestExitIP, nestExitLoc = "", ""
	nestExitMu.Unlock()
	drop := nestTunnel
	nestTunnel = nil
	cancelPrev := nestCancel
	ctx, cancel := context.WithCancel(context.Background())
	nestCancel = cancel
	nestMu.Unlock()

	if drop != nil {
		drop.Close()
	}
	if cancelPrev != nil {
		cancelPrev()
	}

	go func() {
		logf("nest: dialing outer %s", cfg.OuterEndpoint)
		tun, err := DialNest(ctx, cfg)
		if err != nil {
			nestMu.Lock()
			nestState, nestErr = nestFailed, err.Error()
			nestMu.Unlock()
			logf("masque-nest: %v", err)
			return
		}
		nestMu.Lock()
		nestTunnel = tun
		nestMu.Unlock()
		logf("nest: both layers established, probing")

		// An ICMP echo decides whether it is really up: two handshakes can
		// finish while nothing is forwarded.
		probeCtx, probeCancel := context.WithTimeout(ctx, 12*time.Second)
		probeErr := tun.EchoThroughNest(probeCtx)
		probeCancel()
		if probeErr != nil {
			logf("masque-nest: layers up but no echo: %v", probeErr)
			nestMu.Lock()
			nestState, nestErr = nestFailed, "两层已建立但隧道不通："+probeErr.Error()
			nestMu.Unlock()
			tun.Close()
			return
		}

		// Best-effort egress readout through the inner tunnel. A probe failure
		// must not doom a tunnel that already proved it forwards traffic.
		// 14s covers the probe's three 4s attempts plus slack.
		exitCtx, exitCancel := context.WithTimeout(ctx, 14*time.Second)
		exitIP, exitLoc, exitErr := tun.ProbeExit(exitCtx)
		exitCancel()
		nestExitMu.Lock()
		if exitErr != nil {
			nestExitIP, nestExitLoc = "", ""
			logf("nest: exit probe: %v", exitErr)
		} else {
			nestExitIP, nestExitLoc = exitIP, exitLoc
			logf("nest: exit %s · %s", exitIP, exitLoc)
		}
		nestExitMu.Unlock()

		nestMu.Lock()
		nestState = nestUp
		nestMu.Unlock()
		logf("nest: up (echo answered)")

		if err := tun.pump(ctx, tunFd); err != nil {
			logf("masque-nest: pump stopped: %v", err)
			nestMu.Lock()
			if nestState == nestUp {
				nestState, nestErr = nestFailed, "数据面已停止："+err.Error()
			}
			nestMu.Unlock()
		}
	}()
	return nil
}

// StopMasqueNest tears both layers down.
func StopMasqueNest() {
	nestMu.Lock()
	t, cancel := nestTunnel, nestCancel
	nestTunnel, nestCancel, nestState = nil, nil, nestIdle
	nestMu.Unlock()
	nestExitMu.Lock()
	nestExitIP, nestExitLoc = "", ""
	nestExitMu.Unlock()
	if cancel != nil {
		cancel()
	}
	if t != nil {
		t.Close()
	}
}

// MasqueNestUp reports whether both layers are up and forwarding.
func MasqueNestUp() bool {
	nestMu.Lock()
	defer nestMu.Unlock()
	return nestState == nestUp
}

// MasqueNestError is the reason the nest is not up, empty while dialing.
func MasqueNestError() string {
	nestMu.Lock()
	defer nestMu.Unlock()
	return nestErr
}

func (t *Tunnel) pump(ctx context.Context, tunFd int) error {
	if tunFd < 0 {
		<-ctx.Done()
		return nil
	}
	tun := os.NewFile(uintptr(tunFd), "tun")
	if tun == nil {
		return errors.New("bad tun fd")
	}
	go func() {
		buf := make([]byte, nestMTU+64)
		for {
			n, err := tun.Read(buf)
			if err != nil {
				return
			}
			if n <= 0 {
				continue
			}
			if _, err := t.Inner.WritePacket(buf[:n]); err != nil {
				return
			}
		}
	}()
	for ctx.Err() == nil {
		select {
		case <-ctx.Done():
			return ctx.Err()
		case pkt := <-t.innerCh:
			if len(pkt) == 0 {
				continue
			}
			if _, err := tun.Write(pkt); err != nil {
				return err
			}
		}
	}
	return ctx.Err()
}

// innerReader owns the single receive side of the inner tunnel. Packets are
// copied before being handed over, because the connect-ip buffer is reused
// on the next read.
func (t *Tunnel) innerReader(ctx context.Context) {
	for {
		pkt, err := t.Inner.ReadPacket()
		if err != nil {
			return
		}
		payload := append([]byte(nil), pkt...)
		select {
		case <-ctx.Done():
			return
		case t.innerCh <- payload:
		}
	}
}

// EchoThroughNest sends an ICMP echo to 1.1.1.1 through the inner tunnel and
// waits for the reply. It exists so both the host probe and the on-device
// start path can prove the two layers actually forward traffic instead of
// merely finishing their handshakes.
func (t *Tunnel) EchoThroughNest(ctx context.Context) error {
	id := uint16(rand.Intn(65535))
	pkt := buildV4ICMP(t.localV4, netip.MustParseAddr("1.1.1.1"), id, 1)
	if _, err := t.Inner.WritePacket(pkt); err != nil {
		return err
	}

	deadline := time.After(8 * time.Second)
	for {
		select {
		case <-ctx.Done():
			return ctx.Err()
		case <-deadline:
			return errors.New("no ICMP reply in 8s")
		case buf := <-t.innerCh:
			if len(buf) >= 28 && buf[9] == 1 && buf[20] == 0 {
				if binary.BigEndian.Uint16(buf[24:26]) == id {
					return nil
				}
			}
		}
	}
}

// ProbeExit asks Cloudflare's resolver, reached through the inner tunnel, which
// address it sees the query from. The resolver's whoami.cloudflare.net TXT
// debug record answers remote_ip and country_code, so the second-hop egress
// shows up without speaking TCP over the raw L3 tunnel.
//
// A single UDP datagram can drop on a lossy mobile link, and the probe used to
// give up on the first miss — leaving the exit blank while the tunnel was up.
// Retry a couple of times with a fresh query ID and source port, so a dropped
// reply is simply asked again.
func (t *Tunnel) ProbeExit(ctx context.Context) (ip, loc string, err error) {
	var lastErr error
	for attempt := 0; attempt < 3; attempt++ {
		attemptCtx, cancel := context.WithTimeout(ctx, 4*time.Second)
		ip, loc, err = t.probeExitOnce(attemptCtx)
		cancel()
		if err == nil {
			return ip, loc, nil
		}
		lastErr = err
	}
	return "", "", lastErr
}

func (t *Tunnel) probeExitOnce(ctx context.Context) (ip, loc string, err error) {
	q := new(dns.Msg)
	q.SetQuestion(dns.Fqdn("whoami.cloudflare.net"), dns.TypeTXT)
	q.Id = uint16(rand.Intn(65535))
	query, err := q.Pack()
	if err != nil {
		return "", "", err
	}

	sport := uint16(33000 + rand.Intn(20000))
	resolver := netip.MustParseAddr("1.1.1.1")
	pkt := buildV4UDP(t.localV4, resolver, sport, 53, query)
	if _, err = t.Inner.WritePacket(pkt); err != nil {
		return "", "", err
	}

	for {
		select {
		case <-ctx.Done():
			return "", "", ctx.Err()
		case buf := <-t.innerCh:
			_, _, dport, payload, ok := demuxV4UDP(buf)
			if !ok || dport != sport {
				continue
			}
			ans := new(dns.Msg)
			if err = ans.Unpack(payload); err != nil || ans.Id != q.Id {
				continue
			}
			for _, rr := range ans.Answer {
				txt, ok := rr.(*dns.TXT)
				if !ok {
					continue
				}
				for _, line := range txt.Txt {
					key, value, found := strings.Cut(line, ":")
					if !found {
						continue
					}
					switch strings.TrimSpace(key) {
					case "remote_ip":
						ip = strings.TrimSpace(value)
					case "country_code":
						loc = strings.TrimSpace(value)
					}
				}
			}
			if ip == "" {
				return "", "", errors.New("whoami answer carried no remote_ip")
			}
			return ip, loc, nil
		}
	}
}

func buildV4ICMP(src, dst netip.Addr, id, seq uint16) []byte {
	b := make([]byte, 20+8+8)
	b[0] = 0x45
	binary.BigEndian.PutUint16(b[2:4], uint16(len(b)))
	b[8] = 64
	b[9] = 1
	s4, d4 := src.As4(), dst.As4()
	copy(b[12:16], s4[:])
	copy(b[16:20], d4[:])
	binary.BigEndian.PutUint16(b[10:12], checksum(b[0:20]))
	b[20] = 8 // echo request
	binary.BigEndian.PutUint16(b[24:26], id)
	binary.BigEndian.PutUint16(b[26:28], seq)
	copy(b[28:], []byte("windgap!"))
	binary.BigEndian.PutUint16(b[22:24], checksum(b[20:]))
	return b
}

// StartMasqueNestLayers is the gomobile entry: flat string arguments, no
// struct, so the generated Java signature stays simple.
func StartMasqueNestLayers(outerPriv, outerPeer, outerV4, outerEndpoint, innerPriv, innerPeer, innerV4, innerEndpoint, sni string, tunFd int) error {
	return StartMasqueNest(NestConfig{
		OuterPrivateKey: outerPriv, OuterPeerKey: outerPeer, OuterAddressV4: outerV4, OuterEndpoint: outerEndpoint,
		InnerPrivateKey: innerPriv, InnerPeerKey: innerPeer, InnerAddressV4: innerV4, InnerEndpoint: innerEndpoint,
		SNI: sni,
	}, tunFd)
}

func logf(format string, a ...any) { log.Infoln("[nest] "+format, a...) }

// ProbeMasqueNest is the host-side entry point: it brings both layers up,
// sends one ICMP echo through the result and reports what happened.
func ProbeMasqueNest(outerPriv, outerPeer, outerV4, outerEndpoint, innerPriv, innerPeer, innerV4, innerEndpoint string) string {
	cfg := NestConfig{
		OuterPrivateKey: outerPriv, OuterPeerKey: outerPeer, OuterAddressV4: outerV4, OuterEndpoint: outerEndpoint,
		InnerPrivateKey: innerPriv, InnerPeerKey: innerPeer, InnerAddressV4: innerV4, InnerEndpoint: innerEndpoint,
	}
	ctx, cancel := context.WithTimeout(context.Background(), 40*time.Second)
	defer cancel()
	t, err := DialNest(ctx, cfg)
	if err != nil {
		return "dial: " + err.Error()
	}
	defer t.Close()
	if err := t.EchoThroughNest(ctx); err != nil {
		return "layers up, echo failed: " + err.Error()
	}
	return "ok: both layers up, ICMP echo answered"
}
