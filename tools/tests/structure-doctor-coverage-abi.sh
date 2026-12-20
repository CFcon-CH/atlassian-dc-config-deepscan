#!/usr/bin/env bash
# Only the Apache-2.0 primitive collection library; no Structure product JAR.
set -euo pipefail
out=${1:?specify a new integers JAR path}
test ! -e "$out"
url=https://repo.maven.apache.org/maven2/com/almworks/integers/integers/1.1.2/integers-1.1.2.jar
sha=63ab6796a60792ddd25fda9a00cf9ca9fb19d73b460ee13907fbc8fe8b7b7e5c
temporary=$(mktemp "$out.XXXXXXXX")
trap 'rm -f -- "$temporary"' EXIT
curl -q -fsSL --proto =https --proto-redir =https --tlsv1.2 \
    --retry 2 --connect-timeout 15 --max-time 120 -o "$temporary" "$url"
if ! printf '%s  %s\n' "$sha" "$temporary" | sha256sum --check --status; then
    printf '%s\n' 'Structure Doctor integers checksum mismatch' >&2
    exit 1
fi
mv -- "$temporary" "$out"
