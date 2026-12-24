#!/bin/bash
# builds build/drone-sim.apk with the plain Android tools, no Gradle
set -euo pipefail
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:?}
BT=$(ls -d "$SDK"/build-tools/3[4-9]* | grep -v -- '-rc' | sort -V | tail -1)
PLAT=$(ls -d "$SDK"/platforms/android-3[4-9]* | sort -V | head -1)/android.jar
echo "tools $BT platform $PLAT"
rm -rf build && mkdir -p build/classes build/dex build/gen
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/base.apk -I "$PLAT" --manifest AndroidManifest.xml -A "${ASSETS:-assets}" --java build/gen --min-sdk-version 26 --target-sdk-version 34 --version-code "${VERSION:-1}" --version-name "1.${VERSION:-1}" build/res.zip
javac -encoding UTF-8 --release 11 -classpath "$PLAT" -d build/classes $(find src build/gen -name '*.java')
"$BT/d8" --release --min-api 26 --lib "$PLAT" --output build/dex $(find build/classes -name '*.class')
(cd build/dex && zip -q ../base.apk classes.dex)
"$BT/zipalign" -f -p 4 build/base.apk build/aligned.apk
[ -f test.keystore ] || keytool -genkeypair -keystore test.keystore -storepass android -keypass android -alias test -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Drone simulator test build" 2>/dev/null
"$BT/apksigner" sign --ks test.keystore --ks-pass pass:android --out build/drone-sim.apk build/aligned.apk
"$BT/apksigner" verify --verbose build/drone-sim.apk | head -4
ls -la build/drone-sim.apk
