#!/bin/bash
# Local manual build (Gradle daemon is broken in this VM).
# Usage: build-local.sh <versionCode> <versionName>
set -e
VC=${1:?versionCode}
VN=${2:?versionName}
export JAVA_HOME=$HOME/workspace/.toolchain/jdk17
export PATH=$JAVA_HOME/bin:$PATH
BT=$HOME/workspace/.toolchain/android-sdk/build-tools/34.0.0
AJAR=$HOME/workspace/.toolchain/android-sdk/platforms/android-34/android.jar
cd $HOME/workspace/clonenix
W=/tmp/clonenix-build
rm -rf $W && mkdir -p $W/classes $W/dex

sed 's|<manifest |<manifest package="com.eshan.clonenix" |' \
  app/src/main/AndroidManifest.xml > $W/AndroidManifest.xml

$BT/aapt2 compile --dir app/src/main/res -o $W/res.zip
mkdir -p $W/gen
$BT/aapt2 link -o $W/base.apk -I $AJAR --manifest $W/AndroidManifest.xml \
  --min-sdk-version 26 --target-sdk-version 34 \
  --version-code $VC --version-name $VN --java $W/gen $W/res.zip

javac -encoding UTF-8 -source 17 -target 17 -cp "$AJAR:libs/apksig.jar" -d $W/classes \
  app/src/main/java/com/eshan/clonenix/*.java \
  $(find $W/gen -name '*.java')

cd $W/classes && jar cf $W/app.jar . && cd - >/dev/null
$BT/d8 --min-api 26 --lib $AJAR --output $W/dex $W/app.jar libs/apksig.jar

cp $W/base.apk $W/unsigned.apk
cd $W/dex && zip -q $W/unsigned.apk classes*.dex && cd - >/dev/null
$BT/zipalign -f 4 $W/unsigned.apk $W/aligned.apk
$BT/apksigner sign --ks keystore/clonenix-release.p12 --ks-key-alias clonenix \
  --ks-pass file:$HOME/workspace/clonenix-signing-secret.txt \
  --out Clonenix.apk $W/aligned.apk
$BT/apksigner verify --print-certs Clonenix.apk | head -3
$BT/aapt2 dump badging Clonenix.apk | head -4
ls -la Clonenix.apk
