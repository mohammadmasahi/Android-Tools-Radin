#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

sdk="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
if [[ -z "$sdk" ]]; then
    printf '%s\n' 'Set ANDROID_SDK_ROOT to the Android SDK directory.' >&2
    exit 1
fi

tools="$sdk/build-tools/35.0.0"
platform="$sdk/platforms/android-35/android.jar"
if [[ ! -x "$tools/aapt2" || ! -f "$platform" ]]; then
    printf '%s\n' 'Install Android SDK Platform 35 and Android Build Tools 35.0.0.' >&2
    exit 1
fi

: "${TG_KEYSTORE:?Path to your Android signing keystore}"
: "${TG_KEYSTORE_PASSWORD:?Password for your Android signing keystore}"
key_alias="${TG_KEY_ALIAS:-tgproxys}"
java_tools="${JAVA_HOME:+$JAVA_HOME/bin/}"
destination="${1:-build/Naghola-proxy.apk}"

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/classes" "$tmp/dex" "$tmp/generated" "$(dirname "$destination")"

sed 's/<manifest /<manifest package="app.naghola.proxy" /' \
    app/src/main/AndroidManifest.xml > "$tmp/AndroidManifest.xml"

"$tools/aapt2" compile --dir app/src/main/res -o "$tmp/resources.zip"
"$tools/aapt2" link -I "$platform" -A app/src/main/assets \
    --manifest "$tmp/AndroidManifest.xml" --min-sdk-version 29 --target-sdk-version 35 \
    --version-code 6 --version-name 6.0.0 --java "$tmp/generated" -o "$tmp/unsigned.apk" "$tmp/resources.zip"

unzip -p app/libs/jna.aar classes.jar > "$tmp/jna.jar"
mkdir -p "$tmp/native/lib"
for abi in arm64-v8a armeabi-v7a x86_64 x86; do
    mkdir -p "$tmp/native/lib/$abi"
    unzip -p app/libs/jna.aar "jni/$abi/libjnidispatch.so" > "$tmp/native/lib/$abi/libjnidispatch.so"
done
unsigned="$(realpath "$tmp/unsigned.apk")"
(cd "$tmp/native" && zip -q -0 -r "$unsigned" lib)

sources=()
while IFS= read -r source; do
    sources+=("$source")
done < <(find app/src/main/java "$tmp/generated" -type f -name '*.java' | sort)
"$java_tools"javac -source 17 -target 17 -Xlint:-options -encoding UTF-8 \
    -classpath "$platform:$tmp/jna.jar" -d "$tmp/classes" "${sources[@]}"
"$java_tools"jar --create --file "$tmp/classes.jar" -C "$tmp/classes" .
"$tools/d8" --release --min-api 29 --lib "$platform" --output "$tmp/dex" "$tmp/classes.jar" "$tmp/jna.jar"
zip -q -j "$tmp/unsigned.apk" "$tmp/dex/classes.dex"
"$tools/zipalign" -P 16 -f 4 "$tmp/unsigned.apk" "$tmp/aligned.apk"
"$tools/apksigner" sign --ks "$TG_KEYSTORE" --ks-key-alias "$key_alias" \
    --ks-pass env:TG_KEYSTORE_PASSWORD --v2-signing-enabled true --v3-signing-enabled true \
    --v4-signing-enabled false --out "$destination" "$tmp/aligned.apk"
"$tools/apksigner" verify "$destination"
printf '%s\n' "$destination"
