#!/usr/bin/env bash
# Plants one made-up leak of each kind in a throwaway repository and checks that the hooks stop it
# before it is committed or pushed, and that a clean change goes through. Every leak is put together
# at run time, so this file holds none.
set -uo pipefail
here=$(cd "$(dirname "$0")/.." && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
export HOME="$work/home" GIT_CONFIG_NOSYSTEM=1
mkdir -p "$HOME"
printf 'zanzibarton\n' > "$work/denylist"
export EKIGERE_DENYLIST="$work/denylist"
unset PERSONAL_DENYLIST
git init -q --bare "$work/remote.git"
git init -q -b main "$work/repo"
cd "$work/repo" || exit 2
git config user.name "Example Person"
git config user.email "1+example@users.noreply.github.com"
git remote add origin "$work/remote.git"
mkdir scripts && cp "$here"/scripts/* scripts/
git add -A && git -c core.hooksPath=/dev/null commit -qm "Add the checks" && git push -q origin main
bash scripts/install-hooks.sh > /dev/null
failures=0
check() { # what, expected (blocked|allowed), exit status
    local got=allowed
    [ "$3" -eq 0 ] || got=blocked
    if [ "$got" = "$2" ]; then echo "ok    $1: $got"; else echo "WRONG $1: $got, expected $2"; failures=$((failures + 1)); fi
}
commit_file() { # name, content, expected, what
    printf '%s\n' "$2" > "$1"
    git add -f -- "$1"
    git commit -qm "Change a file" > "$work/out" 2>&1
    check "$4" "$3" $?
    if grep -qiF -- "zanzibarton" "$work/out"; then echo "WRONG $4: the output repeats the private word"; failures=$((failures + 1)); fi
    git reset -q --hard origin/main
    git clean -qfd
}
dot=.
commit_file a.txt "Nothing to see" allowed "a clean file"
commit_file a.txt "made by ZanzibarTon" blocked "a private word in another letter case"
commit_file zanzibarton.txt "x" blocked "a private word in a file name"
commit_file a.kt "LatLon(12${dot}345678, 45${dot}678901)" blocked "a pair of coordinates"
commit_file a.json "{\"lat\": 12${dot}34567}" blocked "a named latitude"
commit_file a.kt "LatLon(0${dot}34567, 45${dot}678901)" blocked "a real place on the equator"
commit_file a.kt "LatLon(0${dot}5001, 0${dot}7001)" allowed "a made-up place near 0, 0"
commit_file a.md "https://maps${dot}app${dot}goo${dot}gl/abc" blocked "a map link"
commit_file walk.gpx "<gpx/>" blocked "a track file"
mkdir -p landpack-out tools/landpack
commit_file landpack-out/meta.json "{}" blocked "a land pack"
mkdir -p tools/landpack
commit_file tools/landpack/build.py "pass" allowed "the land pack builder"
commit_file note.wav "RIFF" blocked "a recording"
commit_file land.geojson "{}" blocked "a map export"
commit_file a.txt "/Users/""somebody/x" blocked "a home folder"
commit_file a.txt "jo@""corp${dot}io" blocked "an email address"
commit_file a.txt "call 07""81 934 265" blocked "a local phone number"
commit_file a.txt "call 0700 000 000" allowed "a made-up phone number"
commit_file a.txt "gh""p_$(printf 'a%.0s' $(seq 36))" blocked "an access token"

# A JPEG whose Exif block points at a GPS place.
python3 - <<'PY'
import struct
ifd = struct.pack("<H", 1) + struct.pack("<HHII", 0x8825, 4, 1, 26) + struct.pack("<I", 0)
body = b"Exif\0\0" + b"II*\0" + struct.pack("<I", 8) + ifd + struct.pack("<HI", 0, 0)
open("p.jpg", "wb").write(b"\xff\xd8\xff\xe1" + struct.pack(">H", len(body) + 2) + body + b"\xff\xd9")
PY
git add p.jpg && git commit -qm "Add a picture" > /dev/null 2>&1
check "a photo that says where it was taken" blocked $?
git reset -q --hard origin/main

echo ok > b.txt && git add b.txt
git commit -qm "Thanks to Zanzibarton" > /dev/null 2>&1
check "a private word in a commit message" blocked $?
git commit -qm "Add b" > /dev/null 2>&1 && git push -q origin main > /dev/null 2>&1
check "a clean push" allowed $?

# Around the commit hook, then a push: the last moment at which stopping helps.
echo "zanzibarton" > c.txt && git add c.txt && git commit -qnm "Add c" && git rm -q c.txt && git commit -qnm "Take c away"
git push -q origin main > /dev/null 2>&1
check "a push whose older commit held a private word" blocked $?
git reset -q --hard origin/main
echo ok > d.txt && git add d.txt && git -c user.email="jo@""corp${dot}io" commit -qnm "Add d"
git push -q origin main > /dev/null 2>&1
check "a push with a real author address" blocked $?
git reset -q --hard origin/main
git push -q origin main:zanzibarton > /dev/null 2>&1
check "a private word in a branch name" blocked $?

[ "$failures" -eq 0 ] || { echo "$failures check(s) failed" >&2; exit 1; }
