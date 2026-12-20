#!/usr/bin/env bash
# Compile the shipped Doctor with Jira types and either real Structure API or
# the test-only Structure ABI. The suite calls the read boundary directly.
set -euo pipefail
out=${1:?specify a new output directory}
: "${GROOVY_CP:?set GROOVY_CP to the Groovy 3 classpath}"
: "${JIRA_LIB_DIR:?set JIRA_LIB_DIR to the matching ABI directory}"
: "${JIRA_CORE_JAR:?set JIRA_CORE_JAR to the matching Jira core jar}"
: "${STRUCTURE_INTEGERS_JAR:?set STRUCTURE_INTEGERS_JAR to the Structure integers dependency}"
test -d "$JIRA_LIB_DIR"
for jar in "$JIRA_CORE_JAR" "$STRUCTURE_INTEGERS_JAR"; do test -f "$jar"; done
mkdir -- "$out"
structure_api=${STRUCTURE_API_JAR:-}
if [[ -n $structure_api ]]; then
    test -f "$structure_api"
else
    structure_api="$out/structure-stubs"
    mapfile -t sources < <(find jira/tests/platform/structure-abi -name '*.java' -print | sort)
    javac -cp "$STRUCTURE_INTEGERS_JAR" -d "$structure_api" "${sources[@]}"
fi
cp="$GROOVY_CP:$JIRA_CORE_JAR:$structure_api:$STRUCTURE_INTEGERS_JAR"
for jar in "$JIRA_LIB_DIR"/*.jar; do
    case "${jar##*/}" in
        *groovy*.jar|*ws.rs-api*.jar|jsr311-api*.jar) ;;
        *) cp="$cp:$jar" ;;
    esac
done
fixtures=shared/tests/platform
annotations=jira/tests/platform/com/onresolve/scriptrunner/runner/customisers
delegate="$fixtures/groovy/com/onresolve/scriptrunner/runner/rest/common/CustomEndpointDelegate.groovy"
mapfile -t common_java < <(find "$fixtures/java" -name '*.java' -print | sort)
javac -d "$out/fixtures" "$annotations/PluginModule.java" "$annotations/WithPlugin.java" "${common_java[@]}"
java -cp "$cp" org.codehaus.groovy.tools.FileSystemCompiler -d "$out/fixtures" "$delegate"
cp="$out/fixtures:$cp"
java -cp "$cp" org.codehaus.groovy.tools.FileSystemCompiler -d "$out/endpoint" \
    dist/structuredoctor/structureIssueDoctor.groovy
run_suite() {
    local profile=$1 classpath=$2
    shift 2
    local agent=()
    if [[ -n ${JACOCO_AGENT:-} ]]; then
        agent=("-javaagent:$JACOCO_AGENT=destfile=$out/$profile.exec,append=false,excludes=java*:jdk.*:sun.*:com.*:org.*:net.*:io.*:groovy.*:groovyjarjar*:platform.*")
    fi
    java "${agent[@]}" -Dfile.encoding=UTF-8 -cp "$classpath:$cp" "$@"
}

run_suite doctor "$out/endpoint" groovy.ui.GroovyMain jira/tests/structureIssueDoctor.platform.tests.groovy
java -cp "$out/endpoint:$cp" org.codehaus.groovy.tools.FileSystemCompiler -d "$out/routes" \
    jira/tests/structureIssueDoctor.routes.platform.tests.groovy
for namespace in javax jakarta; do
    mapfile -t sources < <(find "$fixtures/$namespace" -name '*.java' -print | sort)
    javac -cp "$out/fixtures" -d "$out/$namespace" "${sources[@]}"
    run_suite "$namespace" "$out/$namespace:$out/endpoint:$out/routes" DoctorRouteSuite "$namespace"
done

java -cp "$cp" org.codehaus.groovy.tools.FileSystemCompiler -d "$out/capability" \
    tools/structure-doctor-capability-probe.groovy
run_suite capability "$out/capability" groovy.ui.GroovyMain tools/tests/structure-doctor-capability-probe.platform.tests.groovy