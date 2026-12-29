package process

import "net/netip"

// AndroidUidResolver is set by the host on Android to query the owner UID of a
// connection via ConnectivityManager.getConnectionOwnerUid (Nudgelane patch).
var AndroidUidResolver func(network string, srcIP netip.Addr, srcPort int, dstIP netip.Addr, dstPort int) (uint32, error)
