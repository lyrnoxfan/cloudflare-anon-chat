# Android / web host protocol interoperability

Run from a working checkout with Node 22+, JDK 17, and the Android QA support classes already built (`cd android && ./gradlew :app:compileQaJavaWithJavac`). The runner recompiles the current `LiveFileActivity.java` on every run. It uses existing build classes only for other app types, not the Activity being tested.

Place `android-all.jar` (Robolectric Android host runtime), `webrtc.jar` (classes.jar extracted from WebRTC 125.6422.07 AAR), `okhttp.jar` (4.12.0), `okio.jar`, and `kotlin.jar` into one directory. Set `LIVE_INTEROP_DEPS` to it:

```sh
LIVE_INTEROP_DEPS=/path/to/deps tests/native-interop/run.sh
```

`LIVE_INTEROP_APP_CLASSES` optionally replaces the default QA compile output path. The dependency SHA-256 manifest in the evidence bundle identifies the exact jars used for the recorded run. The host clock and BuildConfig are test-only and never enter the application source set.

The harness executes current production Java channel ingress, packet handler, sender tick, error guard and cleanup with a fake DataChannel, byte-array input/output, monotonic host clock and an allocated Activity without lifecycle. It exchanges those messages with the production `LiveTools.fileMessage`, `save` and `pump` methods in Node, with an injected file picker and memory writer. It checks both directions using SHA-256 and exercises 16 KiB chunk boundaries, the 512 KiB window, empty files, premature EOF, bad ACKs, oversized input, cancellation isolation, final receipt failure and numeric metadata limits.

The `save` command simulates a successful Android document-provider callback and connects a memory OutputStream; it does not execute SAF. These tests do not launch Android or a browser, connect WebRTC/ICE/JNI, negotiate SDP, use a real file provider, show a system picker, or test a phone, Wi-Fi or public relay. The 4 GiB case tests metadata only. Byte buffers and IPC deliberately retain data for comparison: these tests are not evidence of bounded memory or server nonstorage. Real transport and OS tests remain separate.

No product defect was reproduced by this suite; no application code is changed by adding it.
