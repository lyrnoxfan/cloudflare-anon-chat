#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
: "${LIVE_INTEROP_DEPS:?set directory containing android-all.jar, webrtc.jar, okhttp.jar, okio.jar and kotlin.jar}"
classes=$(mktemp -d)
trap 'rm -rf "$classes"' EXIT
CP="$LIVE_INTEROP_DEPS/android-all.jar:$LIVE_INTEROP_DEPS/webrtc.jar:$LIVE_INTEROP_DEPS/okhttp.jar:$LIVE_INTEROP_DEPS/okio.jar:$LIVE_INTEROP_DEPS/kotlin.jar:${LIVE_INTEROP_APP_CLASSES:-android/app/build/intermediates/javac/qa/compileQaJavaWithJavac/classes}"
# Compile current Activity source; supporting app classes come from the existing QA build.
javac -cp "$CP" -d "$classes" android/app/src/main/java/com/lyrnox/qingliao/LiveFileActivity.java $(find tests/native-interop -name '*.java')
LIVE_INTEROP_CP="$classes:$CP" node --test tests/live-interop.test.mjs

# Bounded-heap, multi-GiB synthetic stream through actual Android methods.
java -Xmx64m -cp "$classes:$CP" com.lyrnox.qingliao.LiveStreamHostCheck
