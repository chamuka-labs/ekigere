#!/bin/sh
# ekigere hook
# scripts/install-hooks.sh copies this file into .git/hooks as pre-commit, commit-msg and pre-push.
# It runs the script of the same name from whichever worktree git was called in.
hook=$(basename "$0")
script="$(git rev-parse --show-toplevel)/scripts/$hook"
if [ ! -f "$script" ]; then
    echo "$hook: scripts/$hook is missing, so nothing can be checked. Nothing was done." >&2
    exit 1
fi
exec bash "$script" "$@"
