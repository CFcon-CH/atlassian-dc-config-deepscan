#!/usr/bin/env bash
# Runs the offline Groovy suites under JaCoCo and writes SonarQube generic test
# coverage for the maintained sources to build/coverage/groovy.xml.
#
# Needs: java, node, GROOVY_CP (the Groovy classpath, ':' or ';' separated, as
# the CI workflows build it) and JACOCO_DIR (holding the JaCoCo agent and CLI
# jars, org.jacoco.agent-*-runtime.jar and org.jacoco.cli-*-nodeps.jar).
# SpaceInfo also needs javac. Outside GitHub Actions, Jira ProjectConfig needs
# Java 21, JIRA_LIB_DIR (Jira WEB-INF/lib) and JIRA_CORE_JAR (matching core).
# SpaceConfig then uses Java 21, CONFLUENCE_LIB_DIR and H2_JAR.
# Run it from the repository root. A suite that fails fails the script.
set -euo pipefail

: "${GROOVY_CP:?set GROOVY_CP to the Groovy classpath}"
: "${JACOCO_DIR:?set JACOCO_DIR to the directory with the JaCoCo jars}"
AGENT=$(ls "$JACOCO_DIR"/org.jacoco.agent-*-runtime.jar | head -1)
CLI=$(ls "$JACOCO_DIR"/org.jacoco.cli-*-nodeps.jar | head -1)
SEP=':'
case "$GROOVY_CP" in *';'*) SEP=';' ;; esac
RESULT=build/coverage/groovy.xml
mkdir -p "$(dirname "$RESULT")"
# JaCoCo can reuse probes and class dumps left by an earlier invocation.
# Keep them private to this run, including when two invocations overlap.
OUT=$(mktemp -d build/coverage/.groovy.XXXXXXXX)
trap 'rm -rf -- "$OUT"' EXIT
# Groovy, the JDK and their dependencies are never ours to cover.
LIBRARIES='groovy.*:groovyjarjar*:org.*:java*:jdk.*:sun.*:com.*:net.*:io.*'
REPORTS=()

# One suite under the agent, then a report over the classes it loaded. The
# suites evaluate test stubs more than once under the same class name; JaCoCo
# cannot analyse two different classes of one name together, and a test stub
# is never a line to cover, so every class name that occurs twice is skipped.
covered() { # name includes classpath-extra main args...
  local name=$1 includes=$2 extra=$3
  shift 3
  local dir="$OUT/$name"
  mkdir -p "$dir/dump"
  java -Xmx2g -Dfile.encoding=UTF-8 -DrepoRoot=. \
    "-javaagent:$AGENT=destfile=$dir/jacoco.exec,classdumpdir=$dir/dump,includes=$includes,excludes=$LIBRARIES" \
    -cp "$GROOVY_CP$extra" groovy.ui.GroovyMain "$@"
  (cd "$dir/dump" && find . -name '*.class' | sed 's/\.[0-9a-f]\{16\}\.class$//' | sort | uniq -d) > "$dir/twice.txt"
  while read -r class; do
    rm -f "$dir/dump/$class".*.class
  done < "$dir/twice.txt"
  java -jar "$CLI" report "$dir/jacoco.exec" --classfiles "$dir/dump" --xml "$dir/report.xml" --quiet
  REPORTS+=("$dir/report.xml")
}

node tools/build-config-endpoints.mjs --check

# The endpoints with an offline suite: the product-free block at its own line
# numbers and under its own file name.
for endpoint in dist/jira/jiraDCprojectConfig.groovy dist/confluence/confluenceDCspaceConfig.groovy \
                dist/confluence/confluenceDCspaceInfo.groovy confluence/userMacroDeepScan.groovy; do
  name=$(basename "$endpoint" .groovy)
  mkdir -p "$OUT/$name/src"
  node tools/config-coverage.mjs cut "$endpoint" "$OUT/$name/src/$(basename "$endpoint")"
  covered "$name" "*" "" "$OUT/$name/src/$(basename "$endpoint")"
done

# The statement lines of every Groovy file SonarQube analyses as main code,
# so what no suite runs - above all the product half of each endpoint - is
# reported as not covered rather than left out. A template and a shared file
# are counted through the endpoints generated from them.
LINES=()
node tools/config-coverage.mjs endpoints > "$OUT/endpoints.txt"
mapfile -t MAIN < <({ git ls-files '*.groovy' | grep -v '/tests/' | grep -v '^dist/' | grep -v '^shared/' \
                        | grep -vxF -f <(cut -d' ' -f1 "$OUT/endpoints.txt")
                      cut -d' ' -f2 "$OUT/endpoints.txt"
                    } | sort)
for source in "${MAIN[@]}"; do
  lines="$OUT/statements/${source//\//_}.txt"
  mkdir -p "$OUT/statements"
  java -Dfile.encoding=UTF-8 -cp "$GROOVY_CP" groovy.ui.GroovyMain tools/executable-lines.groovy "$source" > "$lines"
  LINES+=("$source=$lines")
done

# The tool that finds those lines has its own suite.
covered executable-lines "*" "" tools/tests/executable-lines.tests.groovy

# This suite compiles the complete dashboard endpoint against offline Jira fixtures.
covered dashboard-filter-editor 'dashboardFilterEditor*:DashboardFilter*' "" \
  jira/tests/dashboardFilterEditor.compilation.tests.groovy

# The checks CI runs on every endpoint, each run in process by its suite.
for tool in parsecheck scopecheck config-overview-typecheck; do
  covered "$tool" "*" "" "tools/tests/$tool.tests.groovy"
done
covered structure-doctor-mutation-probe "*" "" tools/tests/structure-doctor-mutation-probe.tests.groovy

# The Structure Doctor modules, compiled the way CI compiles them.
mkdir -p "$OUT/doctor-classes"
mapfile -t SOURCES < <(find jira/structuredoctor -maxdepth 1 -name '*.groovy' -print | sort)
java -Dfile.encoding=UTF-8 -cp "$GROOVY_CP" org.codehaus.groovy.tools.FileSystemCompiler \
  -d "$OUT/doctor-classes" "${SOURCES[@]}"
for suite in core automation causality proposal application repair http liveAutomation renderer \
             foundation analysis coordinator gateways boundary; do
  covered "doctor-$suite" "structuredoctor.*" "$SEP$OUT/doctor-classes" "jira/tests/structureIssueDoctor.$suite.tests.groovy"
done

platform_coverage() {
  local name=$1 endpoint=$2
  shift 2
  local dir="$OUT/$name"
  local report="$dir/whole.xml"
  JACOCO_AGENT="$AGENT" bash "tools/tests/$name.sh" "$dir"
  local probes=() profile
  for profile in "$@"; do
    probes+=("$dir/$profile.exec")
  done
  node tools/jacoco-reference.mjs "$(command -v java)" "$CLI" "$dir/endpoint" "$report" "${probes[@]}"
  REPORTS+=("whole:$endpoint=$report")
}

structure_doctor_coverage() {
  local dir="$OUT/structure-doctor-platform"
  platform_coverage structure-doctor-platform dist/structuredoctor/structureIssueDoctor.groovy doctor javax jakarta
  node tools/jacoco-reference.mjs "$(command -v java)" "$CLI" "$dir/capability" "$dir/capability.xml" "$dir/capability.exec"
  REPORTS+=("$dir/capability.xml")
}

confluence_coverage() {
  platform_coverage spaceconfig-platform dist/confluence/confluenceDCspaceConfig.groovy javax jakarta
  platform_coverage spaceconfig-probe-platform dist/confluence/tools/spaceConfigReachabilityProbe.groovy javax jakarta
  platform_coverage usermacro-platform confluence/userMacroDeepScan.groovy javax jakarta
}

platform_coverage spaceinfo-platform dist/confluence/confluenceDCspaceInfo.groovy javax jakarta both no-sal
if [[ -n ${CONFLUENCE_LIB_DIR:-} || -n ${H2_JAR:-} ]]; then
  confluence_coverage
elif [[ ${GITHUB_ACTIONS:-} == true ]]; then
  JAVA_21=${JAVA_HOME_21_X64:?GitHub runner must provide a Java 21 JDK}
  confluence_abi="$OUT/confluence-abi"
  bash tools/tests/confluence-coverage-abi.sh "$confluence_abi"
  PATH="$JAVA_21/bin:$PATH" JAVA_HOME="$JAVA_21" CONFLUENCE_LIB_DIR="$confluence_abi/lib" \
    H2_JAR="$confluence_abi/h2-2.3.232.jar" \
    confluence_coverage
else
  printf '%s\n' 'Confluence SpaceConfig platform coverage not run (CONFLUENCE_LIB_DIR and H2_JAR not set).'
fi
if [[ -n ${JIRA_LIB_DIR:-} || -n ${JIRA_CORE_JAR:-} ]]; then
  platform_coverage jira-project-read-platform dist/jira/jiraDCprojectConfig.groovy javax jakarta
elif [[ ${GITHUB_ACTIONS:-} == true ]]; then
  # Keep the rest of the coverage run on the workflow JDK; only Jira needs 21.
  JAVA_21=${JAVA_HOME_21_X64:?GitHub runner must provide a Java 21 JDK}
  abi="$OUT/jira-abi"
  bash tools/tests/jira-coverage-abi.sh "$abi"
  PATH="$JAVA_21/bin:$PATH" JAVA_HOME="$JAVA_21" JIRA_LIB_DIR="$abi/lib" \
    JIRA_CORE_JAR="$abi/jira-core-11.3.1.jar" JSM_API_JAR="$abi/jira-servicedesk-api-11.3.8.jar" \
    platform_coverage jira-project-read-platform dist/jira/jiraDCprojectConfig.groovy javax jakarta
  if [[ -z ${STRUCTURE_API_JAR:-} && -z ${STRUCTURE_INTEGERS_JAR:-} ]]; then
    doctor_integers="$OUT/integers-1.1.2.jar"
    bash tools/tests/structure-doctor-coverage-abi.sh "$doctor_integers"
    PATH="$JAVA_21/bin:$PATH" JAVA_HOME="$JAVA_21" JIRA_LIB_DIR="$abi/lib" \
      JIRA_CORE_JAR="$abi/jira-core-11.3.1.jar" STRUCTURE_INTEGERS_JAR="$doctor_integers" \
      structure_doctor_coverage
  fi
else
  printf '%s\n' 'Jira ProjectConfig platform coverage not run (JIRA_LIB_DIR and JIRA_CORE_JAR not set).'
fi

if [[ -n ${STRUCTURE_API_JAR:-} || -n ${STRUCTURE_INTEGERS_JAR:-} ]]; then
  structure_doctor_coverage
fi

node tools/config-coverage.mjs report "$OUT/groovy.xml" "${REPORTS[@]}" "${LINES[@]}"
# Keep the last complete report until its replacement has finished writing.
mv -f -- "$OUT/groovy.xml" "$RESULT"
