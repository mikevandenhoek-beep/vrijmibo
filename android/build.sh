#!/bin/sh
# Bouwt de Android-schil: een WebView die https://mikevandenhoek-beep.github.io/vrijmibo/ laadt.
# De app zelf werkt automatisch bij via de site; deze schil alleen opnieuw bouwen als MainActivity of
# de manifest verandert. Verhoog dan versionCode (manifest), SHELL_VERSION (MainActivity) en apkVersion (../config.js).
# Nodig (Ubuntu): sudo apt install aapt dalvik-exchange zipalign apksigner android-sdk-platform-23 openjdk-21-jdk
# Gebruik: KEYSTORE=pad/naar/vrijmibo-release.keystore ./build.sh
set -e
cd "$(dirname "$0")"
J=/usr/lib/android-sdk/platforms/android-23/android.jar
mkdir -p obj bin
aapt package -f -m -J src -M AndroidManifest.xml -S res -I $J
javac --release 8 -Xlint:-options -classpath $J -d obj src/nl/vrijmibo/app/*.java
dalvik-exchange --dex --output=bin/classes.dex obj
aapt package -f -M AndroidManifest.xml -S res -I $J -F bin/unsigned.apk
(cd bin && aapt add unsigned.apk classes.dex)
zipalign -f 4 bin/unsigned.apk bin/aligned.apk
apksigner sign --ks "${KEYSTORE:?zet KEYSTORE}" --ks-key-alias vrijmibo --out ../Vrijmibo.apk bin/aligned.apk
echo "Klaar: Vrijmibo.apk"
