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
# Groovy 3's --indy setting, propagated to embedded GroovyShell compilations
# and platform fixtures as well as to the explicit FileSystemCompiler calls.
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:+$JAVA_TOOL_OPTIONS }-Dgroovy.target.indy=true"
AGENT=$(ls "$JACOCO_DIR"/org.jacoco.agent-*-runtime.jar | head -1)
CLI=$(ls "$JACOCO_DIR"/org.jacoco.cli-*-nodeps.jar | head -1)
SEP=':'
case "$GROOVY_CP" in *';'*) SEP=';' ;; esac
RESULT=build/coverage/groovy.xml
if [[ ${GITHUB_ACTIONS:-} != true ]] && [[ -z ${JIRA_LIB_DIR:-} || -z ${JIRA_CORE_JAR:-} || \
      -z ${CONFLUENCE_LIB_DIR:-} || -z ${H2_JAR:-} || -z ${STRUCTURE_INTEGERS_JAR:-} ]]; then
  RESULT=build/coverage/groovy.partial.xml
  printf '%s\n' 'Incomplete local platform inputs: writing diagnostic coverage, not the Sonar input.'
fi
mkdir -p "$(dirname "$RESULT")"
# JaCoCo can reuse probes and class dumps left by an earlier invocation.
# Keep them private to this run, including when two invocations overlap.
OUT=$(mktemp -d build/coverage/.groovy.XXXXXXXX)
trap 'rm -rf -- "$OUT"' EXIT
# Groovy, the JDK and their dependencies are never ours to cover.
LIBRARIES='groovy.*:groovyjarjar*:org.*:java*:jdk.*:sun.*:com.*:net.*:io.*'
REPORTS=()
BRANCHES=()
DOCTOR_PROBES=()
TOOL_PROBES=()
TOOL_CP="$OUT/branch-tool$SEP$GROOVY_CP$SEP$CLI"
java -Dfile.encoding=UTF-8 -cp "$GROOVY_CP$SEP$CLI" org.codehaus.groovy.tools.FileSystemCompiler \
  -d "$OUT/branch-tool" tools/branch-outcomes.groovy

branch_evidence() { # mode source report classes exec...
  local mode=$1 source=$2 report=$3 classes=$4
  shift 4
  java -Dfile.encoding=UTF-8 \
    "-javaagent:$AGENT=destfile=$report.tool.exec,includes=branch-outcomes*:MethodShape*:SlotAnalyzer*" \
    -cp "$TOOL_CP" branch-outcomes "$classes" "$@" > "$report.branches"
  TOOL_PROBES+=("$report.tool.exec")
  BRANCHES+=("branch:$mode:$source=$report")
}

# One suite under the agent, then a report over the classes it loaded. The
# suites evaluate test stubs more than once under the same class name; JaCoCo
# cannot analyse two different classes of one name together. Discard only
# duplicates from outside the maintained source of this suite.
covered() { # name includes classpath-extra main args...
  local name=$1 includes=$2 extra=$3
  shift 3
  local dir="$OUT/$name"
  local product="$name.groovy" class bytecode source
  if [[ $name == dashboard-filter-editor ]]; then product=dashboardFilterEditor.groovy; fi
  mkdir -p "$dir/dump"
  java -Xmx2g -Dfile.encoding=UTF-8 -DrepoRoot=. \
    "-javaagent:$AGENT=destfile=$dir/jacoco.exec,classdumpdir=$dir/dump,includes=$includes,excludes=$LIBRARIES" \
    -cp "$GROOVY_CP$extra" groovy.ui.GroovyMain "$@"
  (cd "$dir/dump" && find . -name '*.class' | sed 's/\.[0-9a-f]\{16\}\.class$//' | sort | uniq -d) > "$dir/twice.txt"
  while read -r class; do
    for bytecode in "$dir/dump/$class".*.class; do
      source=$(javap -v "$bytecode" | awk -F'"' '/^SourceFile: / { print $2 }')
      if [[ -z $source || $source == "$product" || $name == doctor-* ]]; then
        printf 'Unknown source or duplicate product class %s (%s) in %s\n' "$class" "$source" "$name" >&2
        return 1
      fi
      rm -f -- "$bytecode"
    done
  done < "$dir/twice.txt"
  java -jar "$CLI" report "$dir/jacoco.exec" --classfiles "$dir/dump" --xml "$dir/report.xml" --quiet
  REPORTS+=("$dir/report.xml")
  case "$name" in
    doctor-*) DOCTOR_PROBES+=("$dir/jacoco.exec") ;;
    executable-lines|parsecheck|scopecheck|config-overview-typecheck|structure-doctor-mutation-probe)
      branch_evidence whole "tools/$name.groovy" "$dir/report.xml" "$dir/dump" "$dir/jacoco.exec" ;;
    dashboard-filter-editor)
      branch_evidence whole jira/dashboardFilterEditor.groovy "$dir/report.xml" "$dir/dump" "$dir/jacoco.exec" ;;
  esac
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
  report="$OUT/$name/report.xml"
  cp -- "$OUT/$name/src/$(basename "$endpoint")" "$report.source"
  branch_evidence cut "$endpoint" "$report" "$OUT/$name/dump" "$OUT/$name/jacoco.exec"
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
SOURCES=(jira/structuredoctor/*.groovy)
[[ -f ${SOURCES[0]} ]] || { printf '%s\n' 'No maintained Structure Doctor sources.' >&2; exit 1; }
java -Dfile.encoding=UTF-8 -cp "$GROOVY_CP" org.codehaus.groovy.tools.FileSystemCompiler \
  -d "$OUT/doctor-classes" "${SOURCES[@]}"
for suite in core automation causality proposal application repair http liveAutomation renderer \
             foundation analysis coordinator gateways boundary; do
  covered "doctor-$suite" "structuredoctor.*" "$SEP$OUT/doctor-classes" "jira/tests/structureIssueDoctor.$suite.tests.groovy"
done
node tools/jacoco-reference.mjs "$(command -v java)" "$CLI" "$OUT/doctor-classes" "$OUT/doctor-modules.xml" "${DOCTOR_PROBES[@]}"
branch_evidence modules jira/structuredoctor "$OUT/doctor-modules.xml" "$OUT/doctor-classes" "${DOCTOR_PROBES[@]}"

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
  java -Dfile.encoding=UTF-8 -cp "$GROOVY_CP" groovy.ui.GroovyMain \
    tools/executable-lines.groovy --constants "$dir/endpoint" > "$report.constants"
  REPORTS+=("whole:$endpoint=$report")
  branch_evidence whole "$endpoint" "$report" "$dir/endpoint" "${probes[@]}"
}

structure_doctor_coverage() {
  local dir="$OUT/structure-doctor-platform"
  local report="$dir/capability.xml"
  platform_coverage structure-doctor-platform dist/structuredoctor/structureIssueDoctor.groovy doctor javax jakarta
  node tools/jacoco-reference.mjs "$(command -v java)" "$CLI" "$dir/capability" "$report" "$dir/capability.exec"
  REPORTS+=("$report")
  branch_evidence whole tools/structure-doctor-capability-probe.groovy "$report" "$dir/capability" "$dir/capability.exec"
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

# Test the same compiled reporter used above and include only those reporter probes.
reporter_test_probes="$OUT/branch-reporter.tests.exec"
node tools/tests/fixtures/branch-reporter.mjs "$OUT/branch-reporter-fixtures" "$AGENT" "$TOOL_CP" "$reporter_test_probes"
TOOL_PROBES+=("$reporter_test_probes")
node tools/jacoco-reference.mjs "$(command -v java)" "$CLI" "$OUT/branch-tool" "$OUT/branch-tool.xml" "${TOOL_PROBES[@]}"
branch_evidence whole tools/branch-outcomes.groovy "$OUT/branch-tool.xml" "$OUT/branch-tool" "${TOOL_PROBES[@]}"
REPORTS+=("$OUT/branch-tool.xml")

if [[ $RESULT == build/coverage/groovy.xml ]]; then
  git ls-files '*.groovy' | grep -vE '(^dist/|/tests/)' > "$OUT/maintained.txt"
  BRANCHES+=("inventory=$OUT/maintained.txt")
fi
node tools/config-coverage.mjs report "$OUT/groovy.xml" "${REPORTS[@]}" "${LINES[@]}" "${BRANCHES[@]}"
# Keep the last complete report until its replacement has finished writing.
mv -f -- "$OUT/groovy.xml" "$RESULT"
