#!/bin/sh
# OX Kasa derleme hattı — Gradle yok: aapt2 + javac + D8(r8.jar) + zipalign + apksigner.
set -e
cd "$(dirname "$0")"

ANDROID_JAR=${ANDROID_JAR_PATH:-/opt/sdk/platforms/android-34-ext12/android.jar}
R8_JAR=${R8_JAR:-/opt/and/r8.jar}
AAPT2=$(command -v aapt2)
ZIPALIGN=$(command -v zipalign)
APKSIGNER=$(command -v apksigner)

SURUM=$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' app/AndroidManifest.xml | head -1)
KOD=$(sed -n 's/.*android:versionCode="\([^"]*\)".*/\1/p' app/AndroidManifest.xml | head -1)
CIKTI=${1:-/home/agora/APK/OX-Kasa-$SURUM.apk}

rm -rf yap
mkdir -p yap/compiled yap/gen yap/classes yap/dex

echo "==> aapt2 compile"
"$AAPT2" compile --dir app/res -o yap/compiled/res.zip

echo "==> aapt2 link"
"$AAPT2" link \
  -o yap/base.apk \
  -I "$ANDROID_JAR" \
  --manifest app/AndroidManifest.xml \
  -A app/assets \
  --java yap/gen \
  --min-sdk-version 26 \
  --target-sdk-version 34 \
  --version-code "$KOD" \
  --version-name "$SURUM" \
  --auto-add-overlay \
  yap/compiled/res.zip

echo "==> javac"
find app/src yap/gen -name '*.java' > yap/kaynaklar.txt
KUTUPHANE=""
for j in app/libs/*.jar; do
  [ -f "$j" ] && KUTUPHANE="$KUTUPHANE:$j"
done
set +e
javac -nowarn -encoding UTF-8 -source 17 -target 17 \
  -classpath "$ANDROID_JAR$KUTUPHANE" \
  -d yap/classes @yap/kaynaklar.txt > yap/javac.log 2>&1
JAVAC_KOD=$?
set -e
grep -v "^Note:" yap/javac.log | head -60 || true
if [ "$JAVAC_KOD" -ne 0 ]; then
  echo "!! javac başarısız (kod $JAVAC_KOD) — yap/javac.log"
  exit 1
fi
for c in MainActivity Kopru Kasa Kripto Totp Uretici Ayarlar Pano Guncelleme ApkProvider DosyaProvider DosyaDepo Biyo YerelSunucu Json; do
  if [ ! -f "yap/classes/dev/obrix/oxkasa/$c.class" ]; then
    echo "!! eksik sınıf: $c"
    exit 1
  fi
done

echo "==> d8"
find yap/classes -name '*.class' > yap/siniflar.txt
for j in app/libs/*.jar; do
  [ -f "$j" ] && echo "$j" >> yap/siniflar.txt
done
java -cp "$R8_JAR" com.android.tools.r8.D8 --release --min-api 26 --lib "$ANDROID_JAR" \
  --output yap/dex @yap/siniflar.txt

echo "==> paketle"
cp yap/base.apk yap/unsigned.apk
( cd yap/dex && zip -q -X ../unsigned.apk classes.dex )

"$ZIPALIGN" -p -f 4 yap/unsigned.apk yap/aligned.apk

echo "==> imzala"
if [ ! -f keys/oxkasa.jks ]; then
  keytool -genkeypair -v -keystore keys/oxkasa.jks \
    -storepass oxkasa2026 -keypass oxkasa2026 -alias oxkasa \
    -keyalg RSA -keysize 4096 -validity 10950 \
    -dname "CN=OX Kasa, OU=OX Kasa, O=OX Kasa, L=Adana, C=TR" 2>&1 | tail -3
fi

"$APKSIGNER" sign --ks keys/oxkasa.jks --ks-pass pass:oxkasa2026 \
  --key-pass pass:oxkasa2026 --ks-key-alias oxkasa \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --out "$CIKTI" yap/aligned.apk

"$APKSIGNER" verify --print-certs "$CIKTI" | head -4
echo
echo "APK: $CIKTI"
ls -lh "$CIKTI" | awk '{print "boyut:", $5}'
sha256sum "$CIKTI"
