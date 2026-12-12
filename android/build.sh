#!/bin/sh
# Bouwt Vrijmibo.apk: de webapp uit de repo-root in een WebView.
# Nodig (Ubuntu): sudo apt install aapt dalvik-exchange zipalign apksigner android-sdk-platform-23 openjdk-21-jdk
# Zet de groepscode in android/config.local.js (kopie van ../config.js met een extra regel group: "...").
# Teken met je eigen keystore: KEYSTORE=pad/naar/vrijmibo-release.keystore ./build.sh
set -e
cd "$(dirname "$0")"
J=/usr/lib/android-sdk/platforms/android-23/android.jar
mkdir -p assets/www obj bin
cp -r ../index.html ../firebase.js ../qrcode.js ../fonts ../icon-*.png ../manifest.webmanifest ../sw.js assets/www/
cp config.local.js assets/www/config.js
aapt package -f -m -J src -M AndroidManifest.xml -S res -I $J
javac --release 8 -Xlint:-options -classpath $J -d obj src/nl/vrijmibo/app/*.java
dalvik-exchange --dex --output=bin/classes.dex obj
aapt package -f -M AndroidManifest.xml -S res -A assets -I $J -F bin/unsigned.apk
(cd bin && aapt add unsigned.apk classes.dex)
zipalign -f 4 bin/unsigned.apk bin/aligned.apk
apksigner sign --ks "${KEYSTORE:?zet KEYSTORE}" --ks-key-alias vrijmibo --out Vrijmibo.apk bin/aligned.apk
echo "Klaar: android/Vrijmibo.apk"
