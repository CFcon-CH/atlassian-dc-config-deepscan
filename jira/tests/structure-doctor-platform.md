# Offline Structure Doctor relationship tests

From the repository root, use JDK 21, Groovy 3.0.21 (including `groovy-json`),
the Jira 11.3.1 ABI used by the ProjectConfig platform suite, the public
`com.almworks.jira.structure:structure-api:17.15.0` library, and its
`com.almworks.integers:integers:1.1.2` dependency:

```sh
GROOVY_CP=/path/to/groovy-classpath \
JIRA_LIB_DIR=/path/to/jira-abi/lib \
JIRA_CORE_JAR=/path/to/jira-core-11.3.1.jar \
STRUCTURE_API_JAR=/path/to/structure-api-17.15.0.jar \
STRUCTURE_INTEGERS_JAR=/path/to/integers-1.1.2.jar \
bash tools/tests/structure-doctor-platform.sh doctor-platform-run
```

Use a fresh output directory. Set `JACOCO_AGENT` to the JaCoCo runtime agent
to obtain `doctor.exec`; the reference classes are in `endpoint/`. The suite
compiles the unmodified bundle and tests the relationship read boundary. It does
not instantiate the ScriptRunner endpoint or claim live plugin compatibility.

To include the same evidence in the local generic coverage report, pass both
Structure JAR variables and the Jira ABI variables to `tools/coverage.sh`
with JDK 21. Without Structure JARs, the standard report is unchanged.