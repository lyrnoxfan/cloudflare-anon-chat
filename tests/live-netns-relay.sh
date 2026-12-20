#!/usr/bin/env bash
# Isolated virtual networks, not independent hosts/physical LAN/public TURN.
set -euo pipefail
cd "$(dirname "$0")/.."
OUT="${OUT:-$PWD/evidence/stream-relay}"; mkdir -p "$OUT"; export OUT
# Never clean up a namespace/interface/PID file that predates this run.
for ns in ql-stream-a ql-stream-b; do
 if [[ -e /run/netns/$ns ]]; then echo "Refusing existing namespace: $ns" >&2; exit 1; fi
done
for link in ql-sa ql-sb; do
 if sudo ip link show "$link" >/dev/null 2>&1; then echo "Refusing existing interface: $link" >&2; exit 1; fi
done
if [[ -e /dev/shm/ql-stream-turn.pid ]]; then echo 'Refusing existing TURN PID file' >&2; exit 1; fi
TLS_DIR=$(mktemp -d /dev/shm/ql-stream-tls.XXXXXX); export TLS_CERT="$TLS_DIR/cert.pem" TLS_KEY="$TLS_DIR/key.pem"
openssl req -x509 -newkey rsa:2048 -nodes -keyout "$TLS_KEY" -out "$TLS_CERT" -days 1 -subj /CN=isolated.test >/dev/null 2>&1
cleanup(){
 local status=$? failed=0
 trap - EXIT
 {
  echo "Cleanup started; runner status=$status"
  rm -rf "$TLS_DIR"
  if [[ -f /dev/shm/ql-stream-turn.pid ]]; then kill "$(cat /dev/shm/ql-stream-turn.pid)" 2>/dev/null || true; rm -f /dev/shm/ql-stream-turn.pid; fi
  for ns in ql-stream-a ql-stream-b; do
   sudo ip netns pids "$ns" 2>/dev/null | xargs -r sudo kill 2>/dev/null || true
   sudo ip netns del "$ns" 2>/dev/null || true
  done
  sudo ip link del ql-sa 2>/dev/null || true; sudo ip link del ql-sb 2>/dev/null || true
  for ns in ql-stream-a ql-stream-b; do [[ ! -e /run/netns/$ns ]] || failed=1; done
  for link in ql-sa ql-sb; do if sudo ip link show "$link" >/dev/null 2>&1; then failed=1; fi; done
  [[ ! -e "$TLS_DIR" && ! -e /dev/shm/ql-stream-turn.pid ]] || failed=1
  echo "Cleanup verification failed=$failed"
 } > "$OUT/cleanup-shell.txt" 2>&1
 if [[ $failed != 0 ]]; then status=1; fi
 echo "RUNNER_EXIT=$status"
 exit "$status"
}
trap cleanup EXIT
for suffix in a b; do
 ns=ql-stream-$suffix; host=ql-s$suffix; peer=ql-c$suffix
 if [[ $suffix == a ]]; then subnet=1; else subnet=2; fi
 sudo ip netns add "$ns"
 sudo ip link add "$host" type veth peer name "$peer"
 sudo ip link set "$peer" netns "$ns"
 sudo ip addr add 10.251.$subnet.1/24 dev "$host"; sudo ip link set "$host" up
 sudo ip netns exec "$ns" ip addr add 10.251.$subnet.2/24 dev "$peer"
 sudo ip netns exec "$ns" ip link set "$peer" up; sudo ip netns exec "$ns" ip link set lo up
 sudo ip netns exec "$ns" ip route add default via 10.251.$subnet.1

done
# Keep all pre-existing host firewall/forwarding configuration untouched.
test "$(sudo sysctl -n net.ipv4.ip_forward)" = 0
{
 echo 'Isolated namespaces, one Linux host; ip_forward=0'; date -Is
 for ns in ql-stream-a ql-stream-b; do sudo ip netns exec "$ns" ip -br addr; sudo ip netns exec "$ns" ip route; done
 echo 'Negative control: peers cannot route directly'
 if sudo ip netns exec ql-stream-a timeout 3 ping -c1 -W1 10.251.2.2; then echo 'Unexpected direct route'; exit 1; else echo 'Direct A-to-B blocked as required'; fi
} > "$OUT/topology.txt" 2>&1
node tests/live-netns-relay.mjs 2>&1 | tee "$OUT/netns-relay.txt"
