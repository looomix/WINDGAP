package main

import (
	"bytes"
	"fmt"
	"os"
	"strconv"
	"syscall"
	"time"

	"github.com/metacubex/mihomo/hub"
	"github.com/metacubex/mihomo/log"
)

// Feeds a real mihomo the config the Android app would build, with a socketpair
// standing in for the VpnService descriptor, and prints every log line. This is
// how we see "Start TUN listening error" without a phone.
func main() {
	raw, err := os.ReadFile(os.Args[1])
	if err != nil {
		panic(err)
	}
	fds, err := syscall.Socketpair(syscall.AF_UNIX, syscall.SOCK_DGRAM, 0)
	if err != nil {
		panic(err)
	}
	cfg := bytes.ReplaceAll(raw, []byte("__FD__"), []byte(strconv.Itoa(fds[1])))

	log.SetLevel(log.DEBUG)
	go func() {
		for e := range log.Subscribe() {
			fmt.Printf("[%s] %s\n", e.LogLevel, e.Payload)
		}
	}()

	err = hub.Parse(cfg)
	fmt.Println("hub.Parse ->", err)
	time.Sleep(4 * time.Second)
}
