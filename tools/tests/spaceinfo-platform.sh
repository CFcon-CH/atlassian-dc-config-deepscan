#!/usr/bin/env bash
# Run from the repository root. The argument must be a new output directory.
set -euo pipefail
OUT=${1:?specify a new build directory}
: "${GROOVY_CP:?set GROOVY_CP to the Groovy 3 classpath}"
mkdir -- "$OUT"
FIXTURES=shared/tests/platform
ENDPOINT=dist/confluence/confluenceDCspaceInfo.groovy
SUITE=confluence/tests/confluenceDCspaceInfo.platform.tests.groovy

java_sources() { find "$1" -name '*.java' -print | sort; }
groovy_sources() { find "$1" -name '*.groovy' -print | sort; }
compile() {
  local classpath=$1 target=$2
  shift 2
  java -Dfile.encoding=UTF-8 -cp "$classpath" org.codehaus.groovy.tools.FileSystemCompiler -d "$target" "$@"
}

mapfile -t common_java < <(java_sources "$FIXTURES/java")
javac -d "$OUT/common" "${common_java[@]}"
for namespace in javax jakarta; do
  mapfile -t namespaced < <(java_sources "$FIXTURES/$namespace")
  javac -classpath "$OUT/common" -d "$OUT/$namespace" "${namespaced[@]}"
done
mapfile -t common_groovy < <(groovy_sources "$FIXTURES/groovy")
mapfile -t sal_groovy < <(groovy_sources "$FIXTURES/sal")
compile "$GROOVY_CP" "$OUT/common" "${common_groovy[@]}"
compile "$GROOVY_CP" "$OUT/sal" "${sal_groovy[@]}"

base="$OUT/common:$GROOVY_CP"
compile "$base" "$OUT/endpoint" "$ENDPOINT"
compile "$base:$OUT/sal" "$OUT/suite" "$SUITE"
java -cp "$base:$OUT/sal" groovy.ui.GroovyMain "$FIXTURES/check-types.groovy" \
  "${common_groovy[@]}" "${sal_groovy[@]}" "$SUITE"

# Compile the production script once, then run those exact bytes in each JVM.
# Check the unchanged source against each eligible static classpath as well.
for profile in javax jakarta both no-sal; do
  case "$profile" in
    javax) fixtures="$OUT/javax:$OUT/sal" ;;
    jakarta) fixtures="$OUT/jakarta:$OUT/sal" ;;
    both) fixtures="$OUT/javax:$OUT/jakarta:$OUT/sal" ;;
    no-sal) fixtures="$OUT/jakarta" ;;
  esac
  java -cp "$base:$fixtures" groovy.ui.GroovyMain "$FIXTURES/check-types.groovy" "$ENDPOINT"
  agent=()
  if [[ -n ${JACOCO_AGENT:-} ]]; then
    agent=("-javaagent:$JACOCO_AGENT=destfile=$OUT/$profile.exec,append=false")
  fi
  java "${agent[@]}" -Dfile.encoding=UTF-8 -Dfixture.profile="$profile" \
    -cp "$base:$fixtures:$OUT/endpoint:$OUT/suite" confluenceDCspaceInfo_platform_tests
done