#!/usr/bin/env bash
# Run from the repository root with JDK 21 and Confluence 10.2.15's WEB-INF/lib.
set -euo pipefail
OUT=${1:?specify a new output directory}
: "${GROOVY_CP:?set GROOVY_CP to the Groovy 3 classpath}"
: "${CONFLUENCE_LIB_DIR:?set CONFLUENCE_LIB_DIR to Confluence WEB-INF/lib}"
: "${H2_JAR:?set H2_JAR to h2-2.3.232.jar}"
[[ -f "$H2_JAR" ]]
shopt -s nullglob
core=("$CONFLUENCE_LIB_DIR"/*confluence-10.2.15.jar)
if (( ${#core[@]} != 1 )); then
  printf '%s\n' 'Expected exactly one Confluence 10.2.15 core JAR.' >&2
  exit 1
fi
mkdir -- "$OUT"
fixtures=shared/tests/platform
case ${2:-config} in
  config) endpoint=dist/confluence/confluenceDCspaceConfig.groovy
          suite=confluence/tests/confluenceDCspaceConfig.platform.tests.groovy
          main=SpaceConfigPlatformSuite ;;
  probe)  endpoint=dist/confluence/tools/spaceConfigReachabilityProbe.groovy
          suite=confluence/tests/spaceConfigReachabilityProbe.platform.tests.groovy
          main=SpaceConfigReachabilityPlatformSuite ;;
  macros) endpoint=confluence/userMacroDeepScan.groovy
          suite=confluence/tests/userMacroDeepScan.platform.tests.groovy
          main=UserMacroPlatformSuite ;;
  *) printf '%s\n' 'Unknown Confluence platform suite.' >&2; exit 1 ;;
esac
cp="$GROOVY_CP:$H2_JAR"
# Use the plugin's own neutral Response adapter and PR 21's SAL host seam.
for jar in "$CONFLUENCE_LIB_DIR"/*.jar; do
  case "${jar##*/}" in
    *groovy*.jar|*ws.rs-api*.jar|jsr311-api*.jar|h2-*.jar) ;;
    *) cp="$cp:$jar" ;;
  esac
done
mapfile -t common_java < <(find "$fixtures/java" -name '*.java' -print | sort)
mapfile -t common_groovy < <(find "$fixtures/groovy" "$fixtures/sal" -name '*.groovy' -print | sort)
javac -d "$OUT/common" "${common_java[@]}"
compile() {
  java -Dfile.encoding=UTF-8 -cp "$1" org.codehaus.groovy.tools.FileSystemCompiler -d "$2" "${@:3}"
}
compile "$GROOVY_CP" "$OUT/common" "${common_groovy[@]}"
cp="$OUT/common:$cp"
java -Dfile.encoding=UTF-8 -cp "$cp" groovy.ui.GroovyMain "$fixtures/check-types.groovy" "$endpoint" "$suite"
compile "$cp" "$OUT/endpoint" "$endpoint"
compile "$cp" "$OUT/suite" "$suite"
for namespace in javax jakarta; do
  mapfile -t namespaced < <(find "$fixtures/$namespace" -name '*.java' -print | sort)
  javac -classpath "$OUT/common" -d "$OUT/$namespace" "${namespaced[@]}"
  agent=()
  if [[ -n ${JACOCO_AGENT:-} ]]; then
    agent=("-javaagent:$JACOCO_AGENT=destfile=$OUT/$namespace.exec,append=false,excludes=java*:jdk.*:sun.*:com.*:org.*:net.*:io.*:groovy.*:groovyjarjar*:platform.*")
  fi
  java "${agent[@]}" -Dfile.encoding=UTF-8 -cp "$OUT/$namespace:$OUT/endpoint:$OUT/suite:$cp" \
    "$main" "$namespace"
done
