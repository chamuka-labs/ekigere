#!/usr/bin/env bash
# Puts a published release on a device over USB. The app itself has no network, so updates come this way.
#   install-release.sh --serial SERIAL [--tag TAG | --newest]
# Without --tag it takes the latest stable release; --newest takes the newest build of main.
# Checks the checksum, where GitHub built it, the signing key and the version before installing. When the
# installed copy is a debug build, its records are first saved to ~/.ekigere/backups, because a release
# build no longer lets adb read them. Never uninstalls.
set -euo pipefail

REPO=chamuka-labs/ekigere
APP=io.github.chamukalabs.ekigere
here=$(cd "$(dirname "$0")" && pwd)
serial="" tag="" newest=""
usage() { echo "usage: install-release.sh --serial SERIAL [--tag TAG | --newest]" >&2; exit 2; }
while [ $# -gt 0 ]; do
    case "$1" in
        --serial) serial=${2:?}; shift 2 ;;
        --tag) tag=${2:?}; shift 2 ;;
        --newest) newest=1; shift ;;
        *) usage ;;
    esac
done
[ -n "$serial" ] || usage
device() { adb -s "$serial" "$@" < /dev/null; }
[ "$(device get-state 2>/dev/null)" = device ] || { echo "No device $serial" >&2; exit 1; }

if [ -z "$tag" ] && [ -n "$newest" ]; then tag=$(gh release list -R "$REPO" --limit 1 --json tagName --jq '.[0].tagName // empty'); fi
if [ -z "$tag" ]; then tag=$(gh release view -R "$REPO" --json tagName --jq .tagName); fi
[[ "$tag" =~ ^v[0-9]+\.[0-9]+\.[0-9]+-main\.[0-9]+$ ]] || { echo "No such release: '$tag'" >&2; exit 1; }

work=$(mktemp -d)
trap 'rm -rf "${work:?}"' EXIT
gh release download "$tag" -R "$REPO" --dir "$work" --pattern ekigere.apk --pattern ekigere.apk.sha256
(cd "$work" && shasum -a 256 -c ekigere.apk.sha256)
gh attestation verify "$work/ekigere.apk" -R "$REPO" --signer-workflow "$REPO/.github/workflows/release.yml" > /dev/null
code=$(bash "$here/release/check-apk.sh" "$work/ekigere.apk" "${tag#v}")

installed=$(device shell dumpsys package "$APP" | tr -d '\r' | sed -n 's/.*versionCode=\([0-9]*\).*/\1/p' | head -n 1)
if [ -n "$installed" ]; then
    [ "$code" -gt "$installed" ] || { echo "The device already has version code $installed; $tag is $code." >&2; exit 1; }
    if device shell dumpsys activity services "$APP" | grep -q RecordingService; then
        echo "A walk is being recorded. End it first." >&2
        exit 1
    fi
    if device shell "run-as $APP true" > /dev/null 2>&1; then
        umask 077
        mkdir -p "$HOME/.ekigere/backups"
        backup="$HOME/.ekigere/backups/$(date +%Y-%m-%d_%H%M%S).tar"
        device shell am force-stop "$APP"
        device exec-out run-as "$APP" tar cf - databases files > "$backup"
        tar tf "$backup" | grep -q '^databases/ekigere.db$' || { echo "The backup holds no records, so nothing was installed." >&2; exit 1; }
        echo "Records saved to $backup"
    else
        echo "This copy cannot be read over USB. Make an export in the app before you go on." >&2
    fi
fi
echo "Installing $tag. Answer any question on the device."
device install -r "$work/ekigere.apk"
device shell dumpsys package "$APP" | grep -m1 versionName
