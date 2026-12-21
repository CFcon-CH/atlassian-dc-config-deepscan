#!/usr/bin/env bash
set -euo pipefail

usage() {
  printf '%s\n' \
    'Usage: ci/deepscan-test-run.sh candidate.tar baseline.tar NEW_EVIDENCE_DIR' \
    'Inputs must be trusted, unprefixed Git tree archives (git archive --format=tar).' \
    'Docker Desktop does not share the home directory: this runner uses docker create and docker cp for inputs and evidence, not bind mounts (-v).' \
    'Build: /usr/local/bin/docker build -t deepscan-qa-t77473478:groovy3021 -f ci/deepscan-test.Dockerfile ci'
}

run_gates() {
  local endpoint check
  for endpoint in dist/jira/jiraDCprojectConfig.groovy dist/confluence/confluenceDCspaceConfig.groovy; do
    for check in parsecheck scopecheck config-overview-typecheck; do
      java -Dfile.encoding=UTF-8 -cp "$GROOVY_CP" groovy.ui.GroovyMain "tools/$check.groovy" "$endpoint"
    done
  done
  java -Dfile.encoding=UTF-8 -DrepoRoot=. -cp "$GROOVY_CP" \
    groovy.ui.GroovyMain tools/tests/config-overview-typecheck.tests.groovy
  node tools/build-config-endpoints.mjs --check
  python3 tools/shared-renderer-drift.py
}

run_in_container() {
  local mode
  GROOVY_CP=$(find /opt/groovy/groovy-3.0.21/lib -name '*.jar' ! -name '*jaxb*' -print0 \
    | sort -z | tr '\0' ':' )
  export GROOVY_CP="${GROOVY_CP%:}"
  cd /qa
  {
    uname -m
    id -u
    java -version
    "$JAVA_HOME_21_X64/bin/java" -version
    node --version
    git --version
    sha256sum candidate.tar baseline.tar
  } > evidence/toolchain.log 2>&1

  for mode in candidate baseline; do
    printf 'Running %s suites\n' "$mode"
    mkdir "$mode"
    tar -xf "$mode.tar" -C "$mode"
    (
      cd "$mode"
      git init -q
      git add -f .
      git write-tree > "../evidence/$mode.tree"
      mkdir -p build/coverage
      node --test --experimental-test-coverage --test-coverage-include='tools/*.mjs' \
        --test-reporter=spec --test-reporter-destination=stdout \
        --test-reporter=lcov --test-reporter-destination=build/coverage/node.lcov \
        tools/tests/*.mjs > "../evidence/$mode.node.log" 2>&1
      cp build/coverage/node.lcov "../evidence/$mode.node.lcov"
      if [[ $mode == candidate ]]; then
        run_gates > "../evidence/$mode.gates.log" 2>&1
      fi
      bash tools/coverage.sh > "../evidence/$mode.log" 2>&1
      cp build/coverage/groovy.xml "../evidence/$mode.xml"
    )
  done
}

if [[ $# == 1 && $1 == --in-container ]]; then
  run_in_container
  exit
fi
if [[ $# == 1 && $1 == --help ]]; then
  usage
  exit 0
fi
if [[ $# != 3 || ! -f $1 || ! -r $1 || ! -f $2 || ! -r $2 ]]; then
  usage >&2
  exit 2
fi

# Docker Desktop does not share the home directory. Stage files with docker cp
# into a created container, and copy evidence back before removing it.
docker=/usr/local/bin/docker
image=deepscan-qa-t77473478:groovy3021
mkdir -- "$3"
evidence=$(cd -- "$3" && pwd -P)
container=$("$docker" create --workdir /qa/evidence --entrypoint /bin/bash \
  "$image" /qa/replay.sh --in-container)
trap '"$docker" rm -f "$container" >/dev/null' EXIT
"$docker" cp -- "$0" "$container:/qa/replay.sh"
"$docker" cp -- "$1" "$container:/qa/candidate.tar"
"$docker" cp -- "$2" "$container:/qa/baseline.tar"

# Save the actual container status and keep partial evidence on test failure.
start_status=0
"$docker" start --attach "$container" > "$evidence/container.log" 2>&1 || start_status=$?
"$docker" inspect --format '{{.State.ExitCode}}' "$container" > "$evidence/container.exit"
"$docker" cp "$container:/qa/evidence/." "$evidence/"
read -r status < "$evidence/container.exit"
printf 'Container exit: %s; evidence: %s\n' "$status" "$evidence"
if [[ $status != 0 ]]; then
  exit "$status"
fi
exit "$start_status"
