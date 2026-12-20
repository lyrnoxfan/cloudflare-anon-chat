# Streaming boundary and isolated relay checks

These are test-only additions based on `5a7476a`. They do not change Android, Worker or browser product behavior, deploy anything, or require production resources.

## Host-only multi-GiB checks

```sh
node --max-old-space-size=96 --test tests/live-stream-boundary.test.mjs
LIVE_INTEROP_DEPS=/path/to/test-jars \
LIVE_INTEROP_APP_CLASSES=/path/to/existing/qa/classes \
  bash tests/native-interop/run.sh
```

The Java harness recompiles the current production `LiveFileActivity.java`. Supporting Android/WebRTC/application classes use the existing documented host-test dependencies, not a device. The added Java check runs under `-Xmx64m`.

The web and Android sender/receiver methods each process deterministic synthetic input of 4 GiB + 17 bytes. A streaming digest sink verifies bytes without allocating or saving the entire file. The checks assert 16 KiB chunks and a 512 KiB unacknowledged window. They test exact 4 GiB and JavaScript-safe metadata boundaries and reject unsafe, negative and fractional lengths. The web suite also rejects overrun, premature end and invalid acknowledgements. These tests do not exercise network, WebRTC, SAF, a real file of that size or Android lifecycle.

## Isolated real WebRTC relay check

Requirements: Linux with root-capable network namespaces, `iproute2`, coturn, strace, OpenSSL, curl, the existing Node/Wrangler dependencies and matching Playwright browser. The script aborts unless host IPv4 forwarding is already disabled; it does not change host forwarding or firewall rules.

```sh
bash tests/live-netns-relay.sh
```

The runner creates only `ql-stream-a`, `ql-stream-b`, their two `ql-s*` veth pairs, a temporary self-signed TLS certificate in `/dev/shm`, local Worker state and test files under `evidence/stream-relay`. It cleans up its network namespaces and processes. TLS validation is bypassed only by the isolated test clients for that local self-signed certificate. Do not point this script at production.

Both real Chromium clients use separate temporary persistent browser profiles (not incognito OPFS) and run on the same Linux host but in separate network namespaces/subnets. A negative control proves that the clients cannot route directly to each other. Both select relay-only ICE; the check requires the selected candidate pair to be relay/relay. The source is a real 512 MiB + 31 byte random file selected through CDP from the local filesystem (avoiding Playwright serializing the entire file). The receiver replaces only the native save dialog with browser OPFS, preserving native `createWritable()`/streaming writes. The test raises the isolated receiver's origin quota to 2 GiB; the CDP session must stay attached for the duration (detaching removes the override). This is test-only and not a product promise. It reads the saved file back as a stream and compares SHA-256, not merely a transfer status.

The check records data-channel chunk/buffer sizes, sampled process RSS, D1 message/upload counts, R2 payload files, ICE statistics and coturn file-operation traces. Source/receiver files intentionally persist at the endpoints. Coturn is a separate process on the same host, configured with an in-memory user database, `/dev/null` log and tmpfs PID file. Its file-operation trace must be assessed separately from endpoint storage. This cannot establish public-provider retention policy or that no operating-system swap/page data ever exists.

## Boundaries

No finite test establishes literally unlimited file size. Protocol metadata is limited to JavaScript safe integer lengths; actual transfers also depend on free destination space, browser/OS quotas, filesystem limits, available memory and network continuity. Resume-after-disconnect is not implemented.

Two virtual subnets on one host are not two physical devices, a real same-Wi-Fi LAN, or public Internet TURN. This suite does not validate Android real-device behavior or add remote control.

## Trace assessment

After the relay runner exits, run `python3 tests/assess-turn-storage.py`. It rejects writable file opens other than `/dev/null` and the tmpfs PID file, and flags pwrite/sync calls for manual review. The raw file-operation traces and a live open-FD snapshot accompany the result. This is bounded process-level evidence, not an audit of a public provider, hypervisor or operating-system swap.

The initial incognito runs failed on OPFS storage quota even when the quota-estimate override reported 2 GiB. Keeping the CDP override attached alone did not fix it. The runner now uses temporary persistent profiles, with native OPFS writes to endpoint storage; these profiles are removed after the clients exit. Neither quota override nor test profile changes alter production code.

The native DataChannel `bufferedAmount` guard is a pre-send threshold, so an observed peak may exceed 512 KiB by one 16 KiB chunk. It is not the unacknowledged-file-data window. The harness allows that one-chunk overshoot and saves integrity evidence before secondary metric assertions. `LIVE_RELAY_TEST_SIZE` selects a smaller exact-byte smoke-test file; the default remains 512 MiB + 31.

## Runner lifecycle recovery (2026-12-01)

The old runner sent SIGTERM to process wrappers only. A 1 MiB diagnostic reproduced the hang after both CDP client disconnect calls returned; a process snapshot still showed the strace/coturn chain. Thus the observed hang was in descendant/process-pipe lifecycle, not the file-integrity assertions or the CDP disconnect calls. The prior 512 MiB functional result remains valid within its documented limits, but its manually terminated runner is not retrospectively a normal success.

The test runner now launches each server in a dedicated process group and stops the complete owned group. CDP disconnects have a bounded wait; each process group receives TERM, then KILL only if still present after the grace period. Browser-server proxy sockets are tracked and destroyed on shutdown, the persistent context closes, and the temporary endpoint profile is removed. `cleanup-node.json` records each outcome and any escalation. The shell trap verifies removal of its named namespaces/veth, TLS directory and TURN PID file, writes `cleanup-shell.txt`, and preserves failure status. A forced cleanup, if ever used, remains explicit in the log and is not reported as graceful child shutdown.

Set `OUT` to a fresh output directory to preserve existing evidence. `LIVE_RELAY_TEST_FAIL_AFTER_BROWSERS=1` intentionally raises a harness assertion after both browser clients start; it exists only for failure-cleanup regression and must exit nonzero. It does not alter product logic.

## Independent-host preparation and current ingress limit

`tests/live-cross-host-client.mjs` is a prepared, syntax-checked two-host Chromium harness. With two clients pointed at the same authorized isolated HTTPS Worker, launch `ROLE=sender BASE=https://<isolated-test-origin> OUT=<sender-output> node tests/live-cross-host-client.mjs`; use its `room-id.txt` as `ROOM` for `ROLE=receiver`. It uses the actual web UI, private-room API, product direct/P2P mode and native OPFS to transfer a real 1 MiB+31-byte random file, and records selected ICE candidates plus sender/receiver hashes. Compare both results; a script being prepared does not mean this test has run.

Two managed VMs with distinct observed Internet egress addresses were prepared. The first VM's local isolated Worker answered HTTP 200, but the documented managed public ingress answered HTTP 403 requiring a platform traffic access token. No client test was started through that refused ingress, and no token was obtained or access control bypassed. The temporary Worker was stopped and its port checked. A supported authenticated private route between the two test clients and an isolated Worker, or another already-authorized nonproduction test target, is still required. This is not evidence of a product defect, failed P2P negotiation, actual cross-network transfer, public TURN verification, or real physical same-Wi-Fi behavior.
