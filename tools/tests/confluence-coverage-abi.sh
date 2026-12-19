#!/usr/bin/env bash
# Run from the repository root. The report runner owns the isolated directory.
set -euo pipefail
out=${1:?specify a new Confluence ABI directory}
mkdir -- "$out"
mkdir -- "$out/lib"
while read -r sha url; do
  name=${url##*/}
  jar="$out/lib/$name"
  # Keep the fixture database driver distinct from the Confluence ABI.
  case "$name" in h2-2.3.232.jar) jar="$out/$name" ;; esac
  curl -q -fsSL --proto =https --proto-redir =https --tlsv1.2 \
    --retry 2 --connect-timeout 15 --max-time 120 -o "$jar.download" "$url"
  if ! printf '%s  %s\n' "$sha" "$jar.download" | sha256sum --check --status; then
    printf 'Confluence ABI checksum mismatch: %s\n' "$name" >&2
    exit 1
  fi
  mv -- "$jar.download" "$jar"
done < tools/tests/confluence-coverage-abi.lock
