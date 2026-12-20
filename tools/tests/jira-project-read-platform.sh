#!/usr/bin/env bash
# Run from the repository root with Java 21 and a version-matched Jira distribution.
# Set JSM_API_JAR to jira-servicedesk-api-11.3.8.jar to also exercise the plugin
# boundary. Keep it off the main classpath so the missing-plugin case still runs.
set -euo pipefail
OUT=${1:?specify a new output directory}
: "${GROOVY_CP:?set GROOVY_CP to the Groovy 3 classpath}"
: "${JIRA_LIB_DIR:?set JIRA_LIB_DIR to the atlassian-jira/WEB-INF/lib directory}"
: "${JIRA_CORE_JAR:?set JIRA_CORE_JAR to the matching jira-core jar}"
test -f "$JIRA_CORE_JAR"
[[ -d "$JIRA_LIB_DIR" ]]
mkdir -- "$OUT"
FIXTURES=shared/tests/platform
ENDPOINT=dist/jira/jiraDCprojectConfig.groovy
SUITE=jira/tests/jiraDCprojectConfig.read.platform.tests.groovy
DELEGATE="$FIXTURES/groovy/com/onresolve/scriptrunner/runner/rest/common/CustomEndpointDelegate.groovy"
HAPI=jira/tests/platform/com/adaptavist/hapi/jira/users/Users.java

cp="$GROOVY_CP:$JIRA_CORE_JAR"
# Only the profile's own HTTP fixture provides JAX-RS. Jira supplies the product ABI.
for jar in "$JIRA_LIB_DIR"/*.jar; do
  case "${jar##*/}" in
    *groovy*.jar|*ws.rs-api*.jar|jsr311-api*.jar) ;;
    *) cp="$cp:$jar" ;;
  esac
done

mapfile -t common_java < <(find "$FIXTURES/java" -name '*.java' -print | sort)
javac -classpath "$cp" -d "$OUT/common" "$HAPI" "${common_java[@]}"
java -cp "$cp" org.codehaus.groovy.tools.FileSystemCompiler -d "$OUT/common" "$DELEGATE"
cp="$OUT/common:$cp"
java -cp "$cp" groovy.ui.GroovyMain "$FIXTURES/check-types.groovy" "$ENDPOINT" "$SUITE"
java -cp "$cp" org.codehaus.groovy.tools.FileSystemCompiler -d "$OUT/endpoint" "$ENDPOINT"
java -cp "$cp" org.codehaus.groovy.tools.FileSystemCompiler -d "$OUT/suite" "$SUITE"
if [[ -n ${JACOCO_AGENT:-} ]]; then
  # Compile even though no offline suite can execute the deployed OSGi probe.
  java -cp "$cp" org.codehaus.groovy.tools.FileSystemCompiler -d "$OUT/capability-probe" \
    tools/structure-doctor-capability-probe.groovy
fi
for namespace in javax jakarta; do
  mapfile -t sources < <(find "$FIXTURES/$namespace" -name '*.java' -print | sort)
  javac -classpath "$OUT/common" -d "$OUT/$namespace" "${sources[@]}"
  agent=()
  if [[ -n ${JACOCO_AGENT:-} ]]; then
    agent=("-javaagent:$JACOCO_AGENT=destfile=$OUT/$namespace.exec,append=false,excludes=java*:jdk.*:sun.*:com.*:org.*:net.*:io.*:groovy.*:groovyjarjar*:platform.*")
  fi
  java "${agent[@]}" -Dfile.encoding=UTF-8 -cp "$OUT/$namespace:$OUT/endpoint:$OUT/suite:$cp" \
    ProjectConfigPlatformSuite "$namespace"
done
