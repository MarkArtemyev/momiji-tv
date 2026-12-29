// WireGuard counterpart for an ephemeral Android emulator. The host has only
// a loopback UDP socket. The HTTP listener lives inside the in-memory IP stack.
package main

import (
	"context"
	"crypto/ecdh"
	"crypto/rand"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"net/netip"
	"os"
	"os/signal"
	"runtime"
	"sync/atomic"
	"syscall"
	"time"

	"golang.zx2c4.com/wireguard/conn"
	"golang.zx2c4.com/wireguard/device"
	"golang.zx2c4.com/wireguard/tun/netstack"
)

var (
	server = netip.MustParseAddrPort("10.89.1.1:8080")
	client = netip.MustParseAddr("10.89.1.2")
)

// The stock bind listens on all interfaces. Use only the emulator's host
// loopback alias (10.0.2.2 from inside the AVD) and learn its port on handshake.
type localBind struct {
	socket atomic.Pointer[net.UDPConn]
}

func (b *localBind) Open(port uint16) ([]conn.ReceiveFunc, uint16, error) {
	sock, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1), Port: int(port)})
	if err != nil {
		return nil, 0, err
	}
	if !b.socket.CompareAndSwap(nil, sock) {
		sock.Close()
		return nil, 0, conn.ErrBindAlreadyOpen
	}
	receive := func(packets [][]byte, sizes []int, endpoints []conn.Endpoint) (int, error) {
		for {
			n, addr, err := sock.ReadFromUDPAddrPort(packets[0])
			if err != nil {
				return 0, err
			}
			if addr.Addr().IsLoopback() {
				sizes[0] = n
				endpoints[0] = &conn.StdNetEndpoint{AddrPort: addr}
				return 1, nil
			}
		}
	}
	return []conn.ReceiveFunc{receive}, sock.LocalAddr().(*net.UDPAddr).AddrPort().Port(), nil
}

func (b *localBind) Close() error {
	if sock := b.socket.Swap(nil); sock != nil {
		return sock.Close()
	}
	return nil
}

func (b *localBind) Send(packets [][]byte, endpoint conn.Endpoint) error {
	dst, ok := endpoint.(*conn.StdNetEndpoint)
	if !ok || !dst.Addr().IsLoopback() {
		return conn.ErrWrongEndpointType
	}
	sock := b.socket.Load()
	if sock == nil {
		return net.ErrClosed
	}
	for _, packet := range packets {
		if _, err := sock.WriteToUDPAddrPort(packet, dst.AddrPort); err != nil {
			return err
		}
	}
	return nil
}

func (*localBind) ParseEndpoint(string) (conn.Endpoint, error) {
	return nil, errors.New("static endpoints disabled")
}
func (*localBind) BatchSize() int       { return 1 }
func (*localBind) SetMark(uint32) error { return errors.ErrUnsupported }

func checkRequest(path string, events io.Writer) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		addr, err := netip.ParseAddrPort(r.RemoteAddr)
		if err != nil || addr.Addr() != client || r.Host != server.String() ||
			r.Method != http.MethodGet || r.URL.RequestURI() != path {
			http.NotFound(w, r)
			return
		}
		w.Header().Set("Content-Type", "text/plain; charset=utf-8")
		w.Header().Set("Cache-Control", "no-store")
		if _, err := io.WriteString(w, "MOMIJI_WIRE_OK"); err == nil {
			fmt.Fprintln(events, "{\"event\":\"success\"}")
		}
	})
}

func main() {
	if runtime.GOOS != "linux" || os.Getenv("GITHUB_ACTIONS") != "true" ||
		os.Getenv("RUNNER_ENVIRONMENT") != "github-hosted" || os.Getenv("MOMIJI_WIRE_SMOKE") != "1" {
		fmt.Fprintln(os.Stderr, "WireGuard smoke requires an opted-in GitHub-hosted Linux runner.")
		os.Exit(2)
	}
	if err := run(); err != nil {
		// Never print configuration, IPC errors or keys.
		fmt.Fprintln(os.Stderr, "WireGuard smoke peer could not start or stopped unexpectedly.")
		os.Exit(1)
	}
}

func run() error {
	signal.Ignore(syscall.SIGPIPE)
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	go func() {
		io.Copy(io.Discard, os.Stdin)
		stop()
	}()

	hostKey, err := ecdh.X25519().GenerateKey(rand.Reader)
	if err != nil {
		return err
	}
	guestKey, err := ecdh.X25519().GenerateKey(rand.Reader)
	if err != nil {
		return err
	}
	var nonce [16]byte
	if _, err := rand.Read(nonce[:]); err != nil {
		return err
	}
	path := fmt.Sprintf("/watch-%x", nonce)

	tun, stack, err := netstack.CreateNetTUN([]netip.Addr{server.Addr()}, nil, 1280)
	if err != nil {
		return err
	}
	bind := new(localBind)
	wg := device.NewDevice(tun, bind, device.NewLogger(device.LogLevelSilent, ""))
	defer wg.Close()
	settings := fmt.Sprintf("private_key=%x\npublic_key=%x\nallowed_ip=%s/32\n",
		hostKey.Bytes(), guestKey.PublicKey().Bytes(), client)
	if err := wg.IpcSet(settings); err != nil {
		return err
	}
	if err := wg.Up(); err != nil {
		return err
	}
	sock := bind.socket.Load()
	if sock == nil {
		return net.ErrClosed
	}
	listener, err := stack.ListenTCPAddrPort(server)
	if err != nil {
		return err
	}
	defer listener.Close()

	file, err := os.CreateTemp("", "momiji-wire-*.conf")
	if err != nil {
		return err
	}
	defer os.Remove(file.Name())
	_, err = fmt.Fprintf(file, "[Interface]\nPrivateKey = %s\nAddress = %s/32\nDNS = %s\nMTU = 1280\n\n"+
		"[Peer]\nPublicKey = %s\nAllowedIPs = 0.0.0.0/0\nEndpoint = 10.0.2.2:%d\nPersistentKeepalive = 10\n",
		base64.StdEncoding.EncodeToString(guestKey.Bytes()), client, server.Addr(),
		base64.StdEncoding.EncodeToString(hostKey.PublicKey().Bytes()), sock.LocalAddr().(*net.UDPAddr).Port)
	if closeErr := file.Close(); closeErr != nil {
		return closeErr
	}
	if err != nil {
		return err
	}

	probe := &http.Server{
		ReadTimeout:    5 * time.Second,
		WriteTimeout:   5 * time.Second,
		IdleTimeout:    10 * time.Second,
		MaxHeaderBytes: 16 << 10,
		ErrorLog:       log.New(io.Discard, "", 0),
		Handler:        checkRequest(path, os.Stdout),
	}
	defer probe.Close()
	if err := json.NewEncoder(os.Stdout).Encode(map[string]string{
		"profile": file.Name(),
		"url":     "http://" + server.String() + path,
	}); err != nil {
		return err
	}
	done := make(chan error, 1)
	go func() { done <- probe.Serve(listener) }()
	select {
	case err := <-done:
		return err
	case <-time.After(5 * time.Minute):
		return context.DeadlineExceeded
	case <-ctx.Done():
		return nil
	}
}
