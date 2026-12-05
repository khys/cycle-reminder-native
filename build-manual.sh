#!/bin/bash
# Gradleを使わず Android SDK build-tools だけで debug APK を作るスクリプト
set -e
cd "$(dirname "$0")"
TC="${ANDROID_TOOLCHAIN:-$HOME/workspace/android-toolchain}"
export JAVA_HOME="${JAVA_HOME:-$TC/jdk}"
BT="$TC/sdk/build-tools/34.0.0"
AJAR="$TC/sdk/platforms/android-34/android.jar"
PATH="$JAVA_HOME/bin:$BT:$PATH"
OUT=build-manual; rm -rf "$OUT"; mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "[1/6] aapt2 compile"
aapt2 compile --dir app/src/main/res -o "$OUT/res.zip"
echo "[2/6] aapt2 link"
aapt2 link -o "$OUT/unsigned.apk" -I "$AJAR" --manifest app/src/main/AndroidManifest.xml \
  --java "$OUT/gen" --min-sdk-version 24 --target-sdk-version 34 --version-code 5 --version-name 1.4 "$OUT/res.zip"
echo "[3/6] javac"
find app/src/main/java "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
javac -encoding UTF-8 -source 8 -target 8 -cp "$AJAR" -d "$OUT/classes" @"$OUT/sources.txt" 2>/dev/null || \
javac -encoding UTF-8 -cp "$AJAR" -d "$OUT/classes" @"$OUT/sources.txt"
echo "[4/6] d8"
d8 --lib "$AJAR" --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')
echo "[5/6] package + zipalign"
cp "$OUT/unsigned.apk" "$OUT/withdex.apk"
(cd "$OUT/dex" && zip -q "../withdex.apk" classes.dex)
zipalign -f 4 "$OUT/withdex.apk" "$OUT/aligned.apk"
echo "[6/6] sign (debug key)"
# 既存の ./debug.keystore をそのまま使う (鍵を変えると上書きインストールできなくなるため、
# 無い場合だけ新規生成する)
if [ ! -f ./debug.keystore ]; then
  keytool -genkeypair -keystore ./debug.keystore -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" 2>/dev/null
fi
apksigner sign --ks ./debug.keystore --ks-pass pass:android --key-pass pass:android \
  --out CycleReminder-debug.apk "$OUT/aligned.apk"
apksigner verify --print-certs CycleReminder-debug.apk | head -3
ls -la CycleReminder-debug.apk
