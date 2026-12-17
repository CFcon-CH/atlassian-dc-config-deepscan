# Contributing

## The rules this file lives by

- **A failed read is never rendered as an empty result.** If a value could not be read, the
  report says so at that exact node. An empty section and a broken section must never look
  alike, in any output format.
- **A deep link is never guessed.** Every link shape carries its evidence in a comment at the
  method that builds it. If a shape cannot be evidenced against `actions.xml`, an action
  class, or a literal emitted by a shipped plugin, the node gets no link and names the
  navigation path instead.
- **No issue counting.** This report answers how a project is configured. Adding a JQL search
  changes what the endpoint is and what it costs to run.
- **No outbound call outside the transport section.** CI enforces this, and the enforcement is
  positional: application link use above the transport banner fails the build.
- **javax / jakarta neutral.** Neither namespace may be imported. The `Response` class is
  resolved at runtime in `Http`, and that is the only place that knows about it.

## Existing configuration reports: one file, on purpose

The endpoint is a single Groovy file and stays one, however long it gets. Splitting it
into modules over ScriptRunner script roots, or assembling it from parts at build time,
have both been considered and both were declined.

The reason is what this endpoint is for. An administrator drops one file into the script
root of a customer instance they do not own, points a REST endpoint at it, and gets an
answer. One file to place, one file to remove afterwards, nothing assembled at build time
and nothing to keep in step across a cluster. For an audit tool you run on somebody else's
system, that is half of what makes it usable.

The file is far past the 99 000 character cap on an inline ScriptRunner script, so the
script root is the only way in regardless. That is a consequence of the decision, not the
reason for it: even at a tenth of the size, splitting it would mean handing an
administrator a set of files that have to arrive together and stay in step.

So each existing configuration report is long, and the structure lives inside it: banner comments mark the blocks,
and the Jira-free half is cut out by CI and unit tested. If a section grows unreadable,
make the section smaller. Do not make the file plural.

The Structure Doctor is the deliberate exception. It is installed as one atomic
`jira/structureIssueDoctor.groovy` controller plus the complete `jira/structuredoctor/`
package on every Jira node. Its controller contains REST declarations and dependency
assembly; Jira-free models, analysis, planning, and repair state stay in focused package
files capped at 250 lines. Never copy or update only part of this bundle.

## Layout

Everything above the `END OF THE JIRA-FREE BLOCK` banner is free of Jira types. CI cuts that
block out of the endpoint and compiles it together with the test suite, so the suite always
exercises the shipped source. Anything you add there is testable offline; anything below it
is not.

## Shared sources

The project configuration and the space configuration endpoint, the space information
endpoint and the reachability probe are each deployed as one file, but much of their code is
the same. That code is kept once, under `shared/configscan/`, and
`tools/build-config-endpoints.mjs` inlines it into each endpoint:

- `jira/jiraDCprojectConfig.groovy`, `confluence/confluenceDCspaceConfig.groovy`,
  `confluence/confluenceDCspaceInfo.groovy` and
  `confluence/tools/spaceConfigReachabilityProbe.groovy` are **templates**. A line
  `// @include shared/configscan/X.groovy` takes the classes of that file; a line
  `// @include-members shared/configscan/X.members.groovy` inside a class takes the members
  of the class that file declares.
- The deployable files are generated under `dist/`. Never edit them by hand.
- What differs between the products stays in the template, as a small method the shared code
  calls (for example `Render.productVersion` or `Cx.sectionHeading`), or as the constants
  `Pc.PRODUCT`, `Pc.SUBJECT` and `Pc.SUBJECT_TITLE`.

After changing a template or a shared file:

    node tools/build-config-endpoints.mjs          # regenerate dist/
    node tools/build-config-endpoints.mjs --check  # what CI runs: fails when dist/ is stale

The suites, the parse, scope and type checks and `tools/shared-renderer-drift.py` all run
against the generated files under `dist/`.

## Before opening a pull request

    # parse check
    java -cp "$GROOVY_CP" groovy.ui.GroovyMain tools/parsecheck.groovy dist/jira/jiraDCprojectConfig.groovy

Run `python3 tools/run-config-tests.py` for both configuration endpoints. It runs the
Overview helper static typecheck, the source-derived functional suites and the endpoint
parse checks. `tools/config-overview-typecheck.groovy` typechecks `ConfigOverview` and
`OverviewExport` from each shipped file against its actual platform-free dependencies;
those dependencies are loaded dynamically. This gate fails on static diagnostics and
does not check the remaining helpers or platform-dependent code.

The same runner and the Confluence CI job also execute the actual export branch
against a synthetic persistence lifecycle in
`confluence/tests/confluenceDCspaceConfig.transaction.tests.groovy`. This checks
first-run parent/table creation, repeat exports, rollback and existing write
guards, and statically checks the new transaction adapter against API contract
stubs. It does not replace a live Confluence test or an instance-classpath check.

CI runs these checks, the credential scan and the outbound-call check.
None of that resolves a single Jira or Confluence symbol, so before a release the file is additionally
compiled against a running instance's own classpath and run through the static type checker
against that same classpath. A change that only passes CI is not verified.
