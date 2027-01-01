#!/bin/sh
# Builds the APK with the raw SDK tools (modern Gradle plugins reject minSdk 3).
# Needs: ANDROID_HOME with platforms/android-3, platforms/android-4 and
# build-tools/30.0.3 (the last one that ships dx), and JDK 8 as JAVA_HOME.
set -eu
cd "$(dirname "$0")"

BT="$ANDROID_HOME/build-tools/30.0.3"
API3="$ANDROID_HOME/platforms/android-3/android.jar"
API4="$ANDROID_HOME/platforms/android-4/android.jar"
JAVAC="$JAVA_HOME/bin/javac"
JAR="$JAVA_HOME/bin/jar"
JAVA="$JAVA_HOME/bin/java"
BC=1.87
MAVEN=https://repo1.maven.org/maven2

mkdir -p libs
get() { # url file
    [ -f "libs/$2" ] || curl -fsSL --retry 3 -o "libs/$2" "$1"
}
for a in bcprov bctls bcutil; do
    get "$MAVEN/org/bouncycastle/$a-jdk15to18/$BC/$a-jdk15to18-$BC.jar" "$a.jar"
done
get "$MAVEN/com/googlecode/jarjar/jarjar/1.3/jarjar-1.3.jar" jarjar.jar
get "https://github.com/Guardsquare/proguard/releases/download/v7.4.2/proguard-7.4.2.tar.gz" proguard.tar.gz
[ -d libs/proguard-7.4.2 ] || tar xzf libs/proguard.tar.gz -C libs
PROGUARD="libs/proguard-7.4.2/lib/proguard.jar"
(cd libs && sha256sum bcprov.jar bctls.jar bcutil.jar jarjar.jar proguard.tar.gz)
if [ -f libs.sha256 ]; then
    (cd libs && sha256sum -c ../libs.sha256)
fi

rm -rf build
mkdir -p build/gen build/classes build/merged out

echo "== resources"
"$BT/aapt" package -f -m -J build/gen -M AndroidManifest.xml -S res -I "$API4"

echo "== javac (Java 1.5, API 3)"
find src build/gen -name '*.java' > build/sources.txt
"$JAVAC" -encoding UTF-8 -source 1.5 -target 1.5 -Xlint:-options -bootclasspath "$API3" \
    -classpath libs/bcprov.jar:libs/bctls.jar:libs/bcutil.jar -d build/classes @build/sources.txt

echo "== relocate Bouncy Castle (Android ships its own old org.bouncycastle)"
for a in bcprov bcutil bctls; do (cd build/merged && "$JAR" xf "../../libs/$a.jar"); done
rm -rf build/merged/META-INF
cp -r build/classes/. build/merged/
"$JAR" cf build/merged.jar -C build/merged .
"$JAVA" -jar libs/jarjar.jar process jarjar-rules.txt build/merged.jar build/relocated.jar

echo "== shrink"
"$JAVA" -jar "$PROGUARD" -injars build/relocated.jar -outjars build/min.jar \
    -libraryjars "$API3" @proguard.cfg > build/proguard.log 2>&1 || { tail -50 build/proguard.log; exit 1; }

echo "== API 3 compatibility report for the code that survived shrinking"
"$JAVA" -jar "$PROGUARD" -injars build/min.jar -libraryjars "$API3" \
    -dontshrink -dontoptimize -dontobfuscate -dontnote -ignorewarnings > build/api-check.log 2>&1 || true
grep -E "can't find" build/api-check.log | sort | uniq > out/api3-unresolved.txt || true
cat out/api3-unresolved.txt
if grep -E "io\.github\.ahahanoda" out/api3-unresolved.txt; then
    echo "application code references something that API 3 does not have" >&2
    exit 1
fi

echo "== dex"
"$BT/dx" --dex --min-sdk-version=3 --output=build/classes.dex build/min.jar

sign() { # unsigned output
    "$BT/zipalign" -f 4 "$1" build/aligned.apk
    "$BT/apksigner" sign --min-sdk-version 3 --ks "$KEYSTORE" --ks-pass "pass:${KEYSTORE_PASSWORD:-android}" \
        --ks-key-alias "${KEY_ALIAS:-androiddebugkey}" --out "$2" build/aligned.apk
    "$BT/apksigner" verify --min-sdk-version 3 "$2"
}
KEYSTORE="${KEYSTORE:-$PWD/keystore/debug.keystore}"
if [ ! -f "$KEYSTORE" ]; then
    mkdir -p "$(dirname "$KEYSTORE")"
    "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$KEYSTORE" -storepass android -keypass android \
        -alias androiddebugkey -keyalg RSA -keysize 2048 -sigalg SHA1withRSA -validity 10950 \
        -dname "CN=Android Debug,O=Android,C=US"
fi

echo "== package"
"$BT/aapt" package -f -M AndroidManifest.xml -S res -A assets -I "$API4" -F build/unsigned.apk
(cd build && "$BT/aapt" add unsigned.apk classes.dex > /dev/null)
sign build/unsigned.apk out/legacymail.apk
"$BT/aapt" dump badging out/legacymail.apk | head -8
"$BT/dexdump" -f build/classes.dex | grep -E "method_ids_size|class_defs_size|file_size"
ls -l out/legacymail.apk

echo "== device self test APK"
mkdir -p build/test-classes build/test-gen
"$JAVAC" -encoding UTF-8 -source 1.5 -target 1.5 -Xlint:-options -bootclasspath "$API3" \
    -classpath build/classes -d build/test-classes $(find devicetest/src -name '*.java')
"$BT/dx" --dex --min-sdk-version=3 --output=build/test-gen/classes.dex build/test-classes
"$BT/aapt" package -f -M devicetest/AndroidManifest.xml -I "$API4" -F build/test-unsigned.apk
(cd build/test-gen && "$BT/aapt" add ../test-unsigned.apk classes.dex > /dev/null)
sign build/test-unsigned.apk build/selftest.apk
