# Offline Structure Doctor read tests

GitHub coverage compiles the shipped Doctor on JDK 21 with the same pinned Jira
11.3.1 ABI as ProjectConfig, test-only Structure interfaces and fixtures from
`jira/tests/platform/structure-abi`, and the Apache-2.0 `integers:1.1.2`
library. The runner verifies the library's SHA-256 before using it. No Structure
product JAR is downloaded by the default CI job or included in the repository.
The test fixture defines only the callable API surface and in-memory data needed
by these read tests; it does not emulate a running Structure or ScriptRunner.

To run the fixture path directly, use JDK 21 and Groovy 3.0.21 (including
`groovy-json`) from the repository root:

```sh
GROOVY_CP=/path/to/groovy-classpath \
JIRA_LIB_DIR=/path/to/jira-abi/lib \
JIRA_CORE_JAR=/path/to/jira-core-11.3.1.jar \
STRUCTURE_INTEGERS_JAR=/path/to/integers-1.1.2.jar \
bash tools/tests/structure-doctor-platform.sh doctor-fixture-run
```

For the real-ABI comparison, set `STRUCTURE_API_JAR` to the public
`com.almworks.jira.structure:structure-api:17.15.0` JAR and choose a different
output directory. Its Maven POM has mixed licensing terms; the fixture path
does not depend on that JAR. The real generator constructor also needs the
provided `org.json:json:20070829`, `jackson-core-asl` and `jackson-mapper-asl`
1.9.1, and `javax.xml.bind:jaxb-api:2.3.1` on the local classpath. Use the
matching Jira runtime libraries for the real API; when starting with the thin
Jira ABI, add `slf4j-api` 2.0.17, `spring-beans` and `spring-core` 6.2.12, and
`commons-lang` 2.6 from the Jira distribution. None of those additions is
needed by the CI test fixture.

Set `JACOCO_AGENT` to the JaCoCo runtime agent to collect `doctor.exec`; the
reference classes are in `endpoint/`. Compare both runs with the reference
reporter, using the same product class inventory. The suite exercises the
relationship and forest read boundaries, including generator provenance, but
does not instantiate the ScriptRunner endpoint or prove live plugin compatibility.

Outside GitHub Actions, set the Jira ABI variables and
`STRUCTURE_INTEGERS_JAR` on JDK 21 to opt into Doctor evidence in
`tools/coverage.sh`. Set `STRUCTURE_API_JAR` as well to select the real API.
