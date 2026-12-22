#!/usr/bin/env bash
# Downloads the speech model of the Complete edition and prepares it for the app.
# Needs curl and Python 3 with numpy.
set -euo pipefail

REPO=handy-computer/parakeet-ultra-gguf
REVISION=a1539be1b849ea7463b88343e5277b373d0c4ea9
FILE=parakeet-ultra-Q4_K_M.gguf
SHA256=c69b7a5f9071a7afd8a1818ef7ae542c386c4b01ed0cac380c19a99947646bf9
# The result of repack_model.py is the same everywhere.
PACKED_SHA256=1509044a1b937fe00d07c8d3557237002a847206e81a5baf8df082a0bd7da236

root=$(cd "$(dirname "$0")/.." && pwd)
cache=${MODEL_CACHE:-$HOME/.cache/offline-voice-input/models}
target=$root/speechmodel/src/main/assets/model/included.gguf
matches() { [ -f "$2" ] && echo "$1  $2" | sha256sum --check --status; }

if matches "$PACKED_SHA256" "$target"; then
    echo "The model is already in place."
    exit 0
fi
mkdir -p "$cache" "$(dirname "$target")"
if ! matches "$SHA256" "$cache/$FILE"; then
    curl --fail --location --retry 5 --output "$cache/$FILE.part" \
        "https://huggingface.co/$REPO/resolve/$REVISION/$FILE"
    matches "$SHA256" "$cache/$FILE.part" || { echo "Checksum mismatch" >&2; exit 1; }
    mv "$cache/$FILE.part" "$cache/$FILE"
fi
python3 "$root/tools/repack_model.py" "$cache/$FILE" "$target.part"
matches "$PACKED_SHA256" "$target.part" || { echo "Unexpected result of repack_model.py" >&2; exit 1; }
mv "$target.part" "$target"
echo "Model ready: $target"
