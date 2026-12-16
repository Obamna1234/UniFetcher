#!/usr/bin/env bash
# Picks the Android signing key from the "release" environment's secrets and hands it to Gradle
# (through $GITHUB_ENV). Usage: choose-signing-key.sh required|optional
#   - UNIFETCH_NEW_* set -> sign with that key
#   - nothing set        -> "required": stop with an error, "optional": build unsigned
# The key that was exposed in Nov 2026 (UNIFETCH_KEYSTORE_*) is gone and is deliberately NOT read here:
# there is no code path that could sign with it, and it must never be added back.
# Inputs (env): NEW_B64 NEW_PW NEW_ALIAS
# The workflow's "Remove signing key" step deletes the key file and blanks these variables again.
set -euo pipefail
mode="${1:-required}"
have_new=""; [ -n "${NEW_B64:-}" ] && [ -n "${NEW_PW:-}" ] && [ -n "${NEW_ALIAS:-}" ] && have_new=1
out="$RUNNER_TEMP/unifetch.jks"
if [ -n "$have_new" ]; then
  echo "$NEW_B64" | base64 --decode > "$out"
  { echo "UNIFETCH_KEYSTORE_FILE=$out"; echo "UNIFETCH_KEYSTORE_PASSWORD=$NEW_PW"; echo "UNIFETCH_KEY_ALIAS=$NEW_ALIAS"; echo "UNIFETCH_KEY_PASSWORD=$NEW_PW"; } >> "$GITHUB_ENV"
  echo "Signing with the new key (UNIFETCH_NEW_*)."
elif [ "$mode" = "required" ]; then
  echo "::error::No signing key in the 'release' environment. Add UNIFETCH_NEW_KEYSTORE_BASE64, UNIFETCH_NEW_KEY_ALIAS and UNIFETCH_NEW_KEYSTORE_PASSWORD (HOW_TO.md section 7)."
  exit 1
else
  echo "No signing key set: building unsigned."
fi
