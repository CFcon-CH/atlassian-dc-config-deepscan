#!/usr/bin/env bash
# Run from the repo root; the coverage runner supplies an isolated directory.
set -euo pipefail
out=${1:?specify a new ABI directory}
mapfile -t pins < tools/tests/jira-coverage-abi.lock
for index in "${!pins[@]}"; do
  read -r sha url <<< "${pins[index]}"
  if [[ ! $sha =~ ^[0-9a-f]{64}$ ]]; then
    printf 'Malformed SHA-256 pin on line %d\n' "$((index + 1))" >&2
    exit 1
  fi
done
mkdir -- "$out"
mkdir -- "$out/lib"
for pin in "${pins[@]}"; do
  read -r sha url <<< "$pin"
  name=${url##*/}
  jar="$out/lib/$name"
  # Keep Jira core explicit in the classpath and never load JSM from its parent.
  case "$name" in jira-core-*|jira-servicedesk-api-*) jar="$out/$name" ;; esac
  curl -q -fsSL --proto =https --proto-redir =https --tlsv1.2 \
    --retry 2 --connect-timeout 15 --max-time 120 -o "$jar.download" "$url"
  if ! printf '%s  %s\n' "$sha" "$jar.download" | sha256sum --check --status; then
    printf 'Jira ABI checksum mismatch: %s\n' "$name" >&2
    exit 1
  fi
  mv -- "$jar.download" "$jar"
done
