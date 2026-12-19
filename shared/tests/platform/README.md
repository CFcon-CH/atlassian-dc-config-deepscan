# SpaceInfo offline platform pilot

The suite compiles the unchanged distribution script and runs the same class
files in four separate JVMs: `javax` only, `jakarta` only, both (Jakarta wins),
and Jakarta with SAL's optional `rdbms` classes absent. It checks which types
are actually visible to the endpoint class loader and what concrete namespace
built the response. It does not connect to Jira, Confluence or a database.

The test ScriptRunner base records the declared GET and groups; it does **not**
emulate ScriptRunner's security enforcement. Its explicit typed `spaceInfo`
registration catches misspelled names and mismatched signatures at static-check
time. Runtime tests refuse duplicate routes, missing routes and invalid arity.
Both two- and three-argument dispatch are tested.

The test covers the no-read response for a short query, missing SAL factory,
successful search and a search that raises `SQLException`. The strict JDBC
script checks metadata calls, one read-only executor, exact SQL and bind order,
and closure of every result set, statement and SAL-owned connection. It checks
remaining and unexpected calls even when the endpoint catches an exception.
The same success and failure cases run under both namespaces. The absent-SAL
profile checks the cheap query and missing-type response without loading the
JDBC contract.

## Fixture references

- The two Java fixture trees expose just the members used here. Signature
  reference: `javax.ws.rs:javax.ws.rs-api:2.1.1` and
  `jakarta.ws.rs:jakarta.ws.rs-api:3.1.0` (`Response`, `ResponseBuilder`,
  `RuntimeDelegate` and `MultivaluedMap`). Both trees compile independently with
  `javac` and share only the neutral interface/recording helpers. The fixtures
  do not implement the full JAX-RS APIs or SPI discovery.
- SAL signatures: [ComponentLocator](https://docs.atlassian.com/sal-api/3.1.1/sal-api/apidocs/com/atlassian/sal/api/component/ComponentLocator.html),
  [TransactionalExecutorFactory](https://docs.atlassian.com/sal-api/3.1.1/sal-api/apidocs/com/atlassian/sal/api/rdbms/TransactionalExecutorFactory.html),
  [TransactionalExecutor](https://docs.atlassian.com/sal-api/3.1.1/sal-api/apidocs/com/atlassian/sal/api/rdbms/TransactionalExecutor.html),
  [ConnectionCallback](https://docs.atlassian.com/sal-api/3.1.1/sal-api/apidocs/com/atlassian/sal/api/rdbms/ConnectionCallback.html).
- ScriptRunner signatures/metadata used by the shipped script are described in
  [REST Endpoints](https://docs.adaptavist.com/sr4c/latest/features/rest-endpoints/).

## Run

Set `GROOVY_CP` to the Groovy 3.0.21 classpath (as in CI) and use JDK 17 on Linux
or WSL. The existing Node test glob exercises the matrix in the Sonar job.

```sh
node --test tools/tests/spaceinfo-platform.tests.mjs
```

To retain the endpoint's complete class directory and probe files for offline
comparison, provide `JACOCO_AGENT` and a new result directory to the standalone
runner:

```sh
JACOCO_AGENT=/path/to/org.jacoco.agent-0.8.13-runtime.jar \
  bash tools/tests/spaceinfo-platform.sh /path/to/fresh-output-directory
```

Do not supply the raw results to the Sonar scanner. This pilot does not change
the default Groovy coverage import or claim complete endpoint coverage.

## SpaceConfig platform suite

Use JDK 21, Groovy 3.0.21, the Confluence 10.2.15 `WEB-INF/lib` directory
(or a version-matched ABI subset), and H2 2.3.232:

```sh
CONFLUENCE_LIB_DIR=/path/to/confluence/WEB-INF/lib H2_JAR=/path/to/h2-2.3.232.jar \
  bash tools/tests/spaceconfig-platform.sh /path/to/fresh-output-directory
```

This compiles and type-checks the entire unchanged distribution script and
runs its real registered routes in separate `javax` and `jakarta` JVMs. Typed
component fixtures and process-local H2 schemas exercise the report and the
read-only picker without connecting to Confluence. Missing or unreadable
catalogue data is not silently treated as empty. Invalid JSON and the picker
must not enter the page-write path. The fixture verifies declared route groups,
not ScriptRunner's enforcement of those groups.