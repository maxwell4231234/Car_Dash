#!/bin/bash
# 无 Gradle 直出 APK：aapt2 -> javac -> d8 -> zipalign -> apksigner
set -e
export JAVA_HOME=${JAVA_HOME:-$HOME/.local/opt/jdk-21}
SDK=${ANDROID_HOME:-$HOME/Android/Sdk}
BT=$(ls -d "$SDK"/build-tools/*/ 2>/dev/null | sort -V | tail -1); BT=${BT%/}
PLAT=$(ls -d "$SDK"/platforms/android-*/ 2>/dev/null | sort -V | tail -1); PLAT=${PLAT%/}
ANDROID_JAR="$PLAT/android.jar"
cd "$(dirname "$0")"

echo "JDK        : $JAVA_HOME"
echo "build-tools: $BT"
echo "platform   : $PLAT"

OUT=build
rm -rf "$OUT"
mkdir -p "$OUT"/{classes,gen,dex}

echo "--- aapt2 compile"
"$BT/aapt2" compile --dir res -o "$OUT/res.zip"

echo "--- aapt2 link"
"$BT/aapt2" link -o "$OUT/base.apk" \
  -I "$ANDROID_JAR" \
  --manifest AndroidManifest.xml \
  --java "$OUT/gen" \
  --min-sdk-version 21 \
  --target-sdk-version 29 \
  "$OUT/res.zip"

echo "--- javac"
"$JAVA_HOME/bin/javac" -source 11 -target 11 -nowarn -encoding UTF-8 \
  -classpath "$ANDROID_JAR" -d "$OUT/classes" \
  $(find src "$OUT/gen" -name '*.java')

echo "--- d8"
"$BT/d8" --release --min-api 21 --lib "$ANDROID_JAR" \
  --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')

echo "--- 装 dex"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
python3 - "$OUT/unsigned.apk" "$OUT/dex/classes.dex" <<'PY'
import sys, zipfile
apk, dex = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(apk, "a", zipfile.ZIP_DEFLATED) as z:
    z.write(dex, "classes.dex")
print("classes.dex 已写入", apk)
PY

echo "--- zipalign"
"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

echo "--- 签名"
KS="$HOME/.android/debug.keystore"
VERSION=$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' AndroidManifest.xml | head -1)
APK="CarDash-${VERSION}.apk"
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
  --ks-key-alias androiddebugkey --out "$APK" "$OUT/aligned.apk"

echo
echo "=== 成品 ==="
ls -lh "$APK"
"$BT/apksigner" verify --print-certs "$APK" | head -4
echo "输出: $APK"
