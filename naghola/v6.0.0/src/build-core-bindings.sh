#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
sdk="${ANDROID_SDK_ROOT:-${ANDROID_HOME:?Set ANDROID_SDK_ROOT}}"
java_tools="${JAVA_HOME:+$JAVA_HOME/bin/}"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
core_sha='b7fb62c65bd3e6138288bbf98c4c82f898f4924c33bce689e56b17fc0cab5dca'
archive="${1:-$tmp/libbox.aar}"
if [[ $# == 0 ]]; then
    curl -fL 'https://github.com/Leadaxe/sing-box-lx/releases/download/v1.14.6-lx.41/libbox-1.14.6-lx.41.aar' -o "$archive"
fi
printf '%s  %s\n' "$core_sha" "$archive" | sha256sum --check
unzip -p "$archive" classes.jar > "$tmp/core.jar"
mkdir "$tmp/bridge" "$tmp/output"
platform="$sdk/platforms/android-35/android.jar"
"$java_tools"javac --release 17 -cp "$platform:$tmp/core.jar" -d "$tmp/bridge" \
    app/src/main/java/app/naghola/proxy/CoreBridge.java app/core-src/app/naghola/proxy/nativecore/LibboxBridge.java
rm -f "$tmp/bridge"/app/naghola/proxy/CoreBridge*.class
"$java_tools"jar cf "$tmp/bridge.jar" -C "$tmp/bridge" .
"$sdk/build-tools/35.0.0/d8" --release --min-api 29 --lib "$platform" --output "$tmp/output" \
    "$tmp/core.jar" "$tmp/bridge.jar"
cp "$tmp/output/classes.dex" app/src/main/assets/core-bindings.dex
