package main

import (
	"fmt"
	"os"

	"github.com/looomix/windgap-bridge"
)

func main() {
	if len(os.Args) < 9 {
		fmt.Println("usage: nestprobe outPriv outPeer outV4 outEP inPriv inPeer inV4 inEP")
		return
	}
	fmt.Println(wgbridge.ProbeMasqueNest(os.Args[1], os.Args[2], os.Args[3], os.Args[4], os.Args[5], os.Args[6], os.Args[7], os.Args[8]))
}
