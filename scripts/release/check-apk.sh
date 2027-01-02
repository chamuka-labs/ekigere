#!/usr/bin/env bash
# Fails unless an APK is a release build of Ekigere, signed by its one release key, that asks for
# no permission beyond the list below.
#   check-apk.sh APK [VERSION_NAME]
# Prints the version code. Needs apksigner and aapt2 from the Android SDK build-tools, found through
# ANDROID_HOME or ANDROID_SDK_ROOT, or already on PATH.
set -euo pipefail

# The signing certificate is fixed for the life of the app id: another key cannot update installed copies,
# and uninstalling deletes the records. A certificate digest is public, it is inside every APK.
CERT_SHA256="${EXPECTED_CERT_SHA256:-72965c7d598ed9f7d8d967635175726f55da272a3e6c43191e20601c68da3292}"
APP_ID="io.github.chamukalabs.ekigere"

# A library can add a permission without anyone noticing, so a new one is added here on purpose. Fewer is fine.
PERMISSIONS="android.permission.ACCESS_BACKGROUND_LOCATION
android.permission.ACCESS_COARSE_LOCATION
android.permission.ACCESS_FINE_LOCATION
android.permission.ACCESS_NETWORK_STATE
android.permission.ACCESS_WIFI_STATE
android.permission.CAMERA
android.permission.FOREGROUND_SERVICE
android.permission.INTERNET
android.permission.RECORD_AUDIO
android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
android.permission.REQUEST_INSTALL_PACKAGES
android.permission.VIBRATE
android.permission.WAKE_LOCK
$APP_ID.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"

fail() { echo "check-apk.sh: $*" >&2; exit 1; }
[ $# -ge 1 ] && [ $# -le 2 ] && [ -f "$1" ] || { echo "usage: check-apk.sh APK [VERSION_NAME]" >&2; exit 2; }
apk=$1
version=${2:-}

sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
if [ -n "$sdk" ]; then
    tools=$(find "$sdk/build-tools" -mindepth 1 -maxdepth 1 -type d 2>/dev/null | sort -V | tail -n 1 || true)
    [ -z "$tools" ] || PATH="$tools:$PATH"
fi
command -v apksigner >/dev/null || fail "apksigner not found"
command -v aapt2 >/dev/null || fail "aapt2 not found"

certs=$(apksigner verify --print-certs "$apk") || fail "apksigner rejects $apk"
# The same key shows once per signing scheme.
digests=$(printf '%s\n' "$certs" | sed -n 's/^.*[Ss]igner.* certificate SHA-256 digest: //p' | tr 'A-F' 'a-f' | sort -u)
[ "$digests" = "$CERT_SHA256" ] || fail "not signed by the release key (got: ${digests:-none})"

badging=$(aapt2 dump badging "$apk")
package=$(printf '%s\n' "$badging" | sed -n 's/^package: //p')
field() { printf '%s\n' "$package" | sed -n "s/.*$1='\([^']*\)'.*/\1/p"; }
[ "$(printf '%s\n' "$package" | sed -n "s/^name='\([^']*\)'.*/\1/p")" = "$APP_ID" ] || fail "the app id is not $APP_ID"
if grep -q '^application-debuggable' <<< "$badging"; then fail "this is a debug build"; fi
extra=$(aapt2 dump permissions "$apk" | sed -n "s/^uses-permission[^:]*: name='\([^']*\)'.*/\1/p" | grep -vxF "$PERMISSIONS" || true)
[ -z "$extra" ] || fail "asks for more than it should: $(tr '\n' ' ' <<< "$extra")"
[ -z "$version" ] || [ "$(field versionName)" = "$version" ] || fail "version is $(field versionName), expected $version"
code=$(field versionCode)
[[ "$code" =~ ^[0-9]+$ ]] || fail "no version code"
echo "$code"
