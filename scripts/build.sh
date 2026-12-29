#!/usr/bin/env bash
# Builds the standalone Android application cr_standalone.apk (no Gradle).
set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
APP_DIR="$(cd "$SCRIPT_DIR/../app" && pwd)"
cd "$APP_DIR"
SDK="${ANDROID_SDK_ROOT:-/home/motrax/agy/revers/Tools/android-sdk}"
BT="$SDK/build-tools/34.0.0"
PLATFORM="$SDK/platforms/android-34/android.jar"
JDK="${JAVA_HOME:-/home/motrax/agy/revers/Tools/jdk-21}"
export PATH="$JDK/bin:$PATH"

# Project rule: every build must pass the host-side test suite first.
"$SCRIPT_DIR/test.sh"

rm -rf gen/* classes/* build/*
mkdir -p gen classes build

python3 "$SCRIPT_DIR/gen_data.py"

"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -I "$PLATFORM" --manifest AndroidManifest.xml -o build/unsigned.apk \
    --java gen -A assets build/res.zip

find src gen -name '*.java' > build/sources.txt
if ! javac -source 8 -target 8 -encoding UTF-8 -classpath "$PLATFORM" -d classes @build/sources.txt > build/javac.log 2>&1; then
    cat build/javac.log
    exit 1
fi

find classes -name '*.class' > build/classes.txt
"$BT/d8" --min-api 26 --lib "$PLATFORM" --output build @build/classes.txt

cp build/unsigned.apk build/withdex.apk
python3 - <<'PY'
import zipfile
apk = 'build/withdex.apk'
with zipfile.ZipFile(apk, 'a', zipfile.ZIP_DEFLATED) as z:
    z.write('build/classes.dex', 'classes.dex')
PY

"$BT/zipalign" -p -f 4 build/withdex.apk build/aligned.apk

if [ ! -f debug.keystore ]; then
    "$JDK/bin/keytool" -genkeypair -keystore debug.keystore -storepass android \
        -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 \
        -validity 10000 -dname "CN=CR Tracker Standalone,O=Android,C=US" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks debug.keystore --ks-pass pass:android --key-pass pass:android \
    --out cr_standalone.apk build/aligned.apk
ls -la cr_standalone.apk
