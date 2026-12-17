# Atlassian Data Center Configuration and Diagnostics

Six administrator tools built with ScriptRunner REST endpoints for Jira and Confluence Data Center. Use the guide for the tool you installed; they have different URLs, parameters, read coverage, and export behavior.

| Endpoint | Platform | Administrator guide | Source |
| --- | --- | --- | --- |
| Project configuration (projectConfig) | Jira | [Run and interpret a project scan](docs/jira-project-configuration.md) | [Installable file](dist/jira/jiraDCprojectConfig.groovy) |
| Structure Doctor (structureIssueDoctor) | Jira | [Analyse a Structure and review findings](docs/jira-structure-doctor.md) | [Installable bundle](dist/structuredoctor/structureIssueDoctor.groovy) |
| Dashboard filter editor (dashboardFilterEditor) | Jira 11 | [Find dashboards and edit filter JQL](docs/jira-dashboard-filter-editor.md) | [Groovy](jira/dashboardFilterEditor.groovy) |
| Space configuration (spaceConfig) | Confluence | [Survey spaces and inspect one configuration](docs/confluence-space-configuration.md) | [Installable file](dist/confluence/confluenceDCspaceConfig.groovy) |
| Space information (spaceInfo) | Confluence | [Find a space and inspect its pages](docs/confluence-space-information.md) | [Installable file](dist/confluence/confluenceDCspaceInfo.groovy) |
| User macros (userMacros) | Confluence | [Inventory and assess user macros](docs/confluence-user-macros.md) | [Groovy](confluence/userMacroDeepScan.groovy) |

Start with the linked guide for installation, the exact URL, controls, output interpretation, and troubleshooting. The technical sections below retain implementation background. The following project configuration sections apply to the Jira projectConfig endpoint through **Status**; the later **Dashboard filter editor**, **Confluence user macros** and **Structure Doctor Core** sections describe those tools. The Confluence space guides provide the missing end-user workflows.
## What it reports

Every section is expanded, not summarised:

- **Issue type scheme** with its issue types and the default one.
- **Issue type screen scheme**, per issue type, per operation, down to the screen, its tabs
  and the fields on each tab.
- **Field configuration scheme**, per issue type, down to whether each field is required,
  hidden and which renderer it uses. Issue types that resolve to the same configuration are
  grouped under it instead of repeating it.
- **Custom fields** that are configured for this project, meaning a context names it: the
  contexts, the other projects on them, their issue types, option lists and defaults. Fields
  that reach the project only through a global context are counted in one line and not
  listed. That list is identical on every project of the instance, so it answers nothing
  about this one; the line links to where it does belong.
- **Workflow scheme** with every layer, the default layer included, and for each layer the
  workflow, its statuses, and per status every transition with its target, its counts of
  conditions, validators and post functions, and its transition screen.
- **Priorities**: the priority scheme of the project, the priorities it offers in picker
  order, and which one a new issue starts with. Jira models this as a field configuration
  scheme, so it shows up nowhere in the field section.
- **Permission scheme**, grouped by permission, down to the resolved grant. A grant to a
  group lists who is in the group, capped and with the cap stated.
- **Notification scheme**, grouped by event, down to the resolved recipient.
- **Issue security scheme** with every level and who holds it.
- **Project roles** with their actors, **versions** with their picker position and
  **components**, including a component that was deleted but is still attached to issues.
- **Project properties**: the keys apps have written onto this project. Often the only place
  an app behaviour is configured, and visible on no administration screen.
- **Jira Service Management**, on a service project and only on one: the customer portal,
  every request type with the issue type it raises, its portal groups and the fields of its
  customer form, the queues with the filter that defines each one, and the SLA time metrics.
  A project that is not a service project gets no such section rather than an empty one, and
  on an instance without the app the section says so instead of being empty.

Output is HTML by default, and also JSON and CSV. The CSV is the flattened tree, one row per
node, which is the shape that goes into a spreadsheet or an audit record.

## Properties

These are the reason the output is worth trusting.

- **Read-only.** The analysis never writes. The single exception is the Confluence page
  export, which runs only when an administrator explicitly asks for it.
- **No issue counting.** This report answers how a project is configured, never how much
  data it holds. There is no issue search and no JQL, so a run is cheap enough to be
  harmless on a production instance and needs no time budget.
- **No outbound network call during analysis.** Producing a report contacts nothing outside
  your instance, in every format. The only outbound path in the file is the Confluence
  export, and CI proves that it stays inside its own section rather than trusting it to.
- **Admin-gated**, restricted to `jira-administrators` and enforced by ScriptRunner, not by
  the script.
- **A failed read is never rendered as an empty result.** A node with no children and a node
  whose children could not be read look different in the report, and the reason travels with
  the node. An empty section and a broken section never look alike.
- **A deep link is never guessed.** Every link shape in the file is backed by primary
  evidence, recorded at the method that builds it. A link sits only where the configuration
  is edited: a member whose only page views it, or whose link repeats the link of an
  enclosing item, carries none.
- **Grants are resolved through Jira's own scheme type registry**, not through a table of
  type strings kept in the script. What the registry cannot name keeps its raw type and
  parameter: an unresolved id is still true, an invented name would not be.

## Requirements

- Adaptavist ScriptRunner, licensed and installed.
- A member of `jira-administrators`.
- Jira Data Center. The file is **javax / jakarta neutral**: the JAX-RS `Response` class is
  resolved at runtime, so the same file runs on ScriptRunner 8.x and 9.x, which use
  `javax.ws.rs.*`, and on 10.x and above, which use `jakarta.ws.rs.*`.

## Installation

Install the script as a **file in your script root**, not as an inline script.

1. Put `dist/jira/jiraDCprojectConfig.groovy` into your ScriptRunner script root. That is
   the complete, generated file; `jira/jiraDCprojectConfig.groovy` is only its template
   and does not run on its own (see [Shared sources](CONTRIBUTING.md#shared-sources)).
2. Go to **Administration > ScriptRunner > REST Endpoints**.
3. Choose **Custom endpoint**, switch it from inline to **File**, and point it at the file
   you just placed.
4. Save. ScriptRunner registers the endpoint under the name `projectConfig`.

Pasting the code inline does not work here. ScriptRunner stores an inline script as a
serialised configuration property, and that property is capped: saving a large one is
refused with

```
Serialized value cannot be longer than 99,000 characters
```

The refusal happens while the endpoint configuration is saved, before Groovy is compiled or
run, so it is not a Groovy limit. The cap counts the serialised value rather than the
characters in the editor, and escaping adds to it, so a script somewhat below the number can
already be rejected. This one is 348 000 characters, comfortably past it.

A file in the script root has no such cap: the endpoint stores only the reference. It is
also the better home for a script this size, because it can be versioned and diffed instead
of living in a text box.

Call it as an administrator:

```
https://<your-instance>/rest/scriptrunner/latest/custom/projectConfig
```

There is no restriction to set afterwards. The gate is `groups: ["jira-administrators"]`,
declared on both entry points in the file and enforced by ScriptRunner before the script
runs. Leaving that attribute off a ScriptRunner endpoint opens it to everyone,
unauthenticated callers included, so it is not something to configure later and forget.

If your administrators are in a group under another name, change both occurrences. Get it
wrong and the endpoint answers 403 until you correct it, which you can do at any time: the
script is a file you own, and the endpoint configuration is a page every Jira administrator
can reach.

Without a `project` parameter you get the project picker. Choosing a project takes you to a
bookmarkable URL.

## Parameters

| Parameter | Default | Effect |
| --- | --- | --- |
| `project` | none | Project key. Without it, the HTML picker is rendered even when `format` is supplied. |
| `format` | `html` | `html`, `json` or `csv` for a selected project. |
| `depth` | `collapsed` | `collapsed` or `full` controls initial node expansion. |
| `includeInactive` | `true` | Set to `false` to leave out released and archived versions. |

## Deep links, and where they come from

Every link shape was read out of Jira itself on 2026-08-26, not out of documentation and not
out of memory. Two sources, both named at the method that uses them:

- `actions.xml` from `jira-core` gives the path segment, and the URL parameters of an XWork
  action **are** the setters of its action class, so `javap` on that class is the parameter
  evidence.
- For the project administration pages, the literal URL emitted by the shipped
  `jira-admin-project-config-plugin` of a running instance. A literal that Jira itself emits
  outranks any documentation page.

The issue type scheme is linked through `ConfigureOptionSchemes!default.jspa` with `schemeId`
and `fieldId=issuetype`. The request path is shown in an Atlassian Data Center KB article and
the parameters are setters of `ConfigureOptionScheme` in the Jira 10.3.0 Javadoc; that the
alias maps to that class was inferred from its name and package and confirmed by clicking the
link on a Jira Data Center instance on 2026-09-28. Without a scheme id the section falls back
to the list of schemes and says so.

## Export to Confluence

The report can write itself into a Confluence page and update that same page on every later
run. Confluence is a separate instance from Jira, so this travels over a Jira application
link, which is the only outbound path in the file.

- Nothing is read from Confluence until the export button is pressed. Rendering the report
  performs no lookup at all.
- The export is staged: the click lists the Confluence application links, choosing a target
  loads that target's spaces, choosing a space opens the parent page search, and only then
  can a page be written.
- **The Remark column belongs to the administrator.** It is read back from the existing page
  and carried over verbatim. If that read fails for any reason, nothing is written at all.
- A page that does not carry this export's marker is never overwritten, whatever its title.
- A remark whose configuration item has disappeared is kept in a second table rather than
  dropped.
- The row budget of the page is shared between the sections rather than spent in order, so a
  large section cannot starve the ones behind it. A section whose rows were cut keeps its
  heading and says what was cut, on the heading and above its table, and the page names which
  sections those were. No section ever disappears.
- Each section gets its own table inside Confluence's bundled Expand macro, so the page opens
  closed rather than as one wall of rows. Confluence indexes the body of an expand, so the
  page stays searchable while it is collapsed, and the remark read is unaffected: it scans
  every table on the page, whatever is wrapped around it.

## Verification

Both configuration endpoints can maintain a fixed overview on the selected Confluence parent page. An existing export page name updates its row; a new name appends a row with links to the detail page's sections. The detail-page layout and Remarks remain as before. **Rebuild overview rows** restores missing rows from the detail pages already under the overview page, in one save, without replacing an existing row. See the [export architecture](ARCHITECTURE.md) and the [Jira](docs/jira-project-configuration.md) and [Confluence](docs/confluence-space-configuration.md) guides.

The local Confluence export groups parent creation, detail persistence and overview persistence in one SAL transaction. Its transaction error response also covers commit failures; instance behavior still requires verification on the installed ScriptRunner endpoint.

```mermaid
flowchart LR
    Jira[projectConfig] --> Detail[Existing detail export]
    Confluence[spaceConfig] --> Transaction[Confluence: SAL unit of work]
    Transaction --> Detail
    Detail --> Overview[Selected parent: table upsert by export name]
    Overview --> Sections[Links to detail section anchors]
    Children[Detail pages under the parent] --> Rebuild[Rebuild: add missing rows, one save]
    Rebuild --> Overview
```

The offline test suite is compiled together with the Jira-free classes cut out of the
endpoint itself, so it always tests the shipped source rather than a copy that can drift.
See [`jira/tests/README.md`](jira/tests/README.md) for what it covers, what it deliberately
does not, and how to run it.

The suite carries a control implementation of the naive renderer that cannot tell an empty
section from an unreadable one, and asserts on every run that the shipped renderer keeps them
apart where the control collapses them. A suite that has never been red proves nothing, so
the discriminating power is measured rather than assumed.

CI runs a parse check, that suite, a credential scan, and a check that application links are
used only inside the declared transport section.

What CI cannot do is resolve a Jira symbol. Before release the file is additionally compiled
against a running instance's own classpath, and run through the static type checker against
that same classpath.

## Status

Version 0.7. The Jira projectConfig endpoint is in active development and its interface may
still change. What
will not change is the reporting discipline described under Properties: no failed read
rendered as an empty result, no deep link that is not backed by evidence, no issue counting
outside the opt-in minimal report, and no outbound call outside the Confluence export.

**Measured on a production-sized instance**, Jira 11.3.10, on a project with 11 671
configuration items across 14 sections: **1702 ms**, nothing unreadable, one item without a
deep link. The Confluence export wrote that project's page on the same instance.

Still unproven, and named here rather than left to be assumed:

- **The Service Management section now reads end to end**, measured on JSM 21.3.8 with
  ScriptRunner 10.17.0: service desk, customer portal, request types with their fields, queues
  and SLA time metrics. It has been run on one such instance, not on many, so treat the
  coverage as proven and the breadth as not.

  Getting there turned up two things worth knowing before you adapt this file, because both
  are traps rather than typos.

  The first is that **ScriptRunner does not wire every Service Management package.** Its
  `DynamicImport-Package` header names `api`, `api.portal`, `api.requesttype` and
  `api.util.paging`, but not `api.field`, `api.queue` or `api.sla.metrics`, and there is no
  wildcard covering them. `Class.forName(name)` uses the caller's classloader, which for a
  script is ScriptRunner's, so those three raised `ClassNotFoundException` while their
  neighbours resolved: a split that looks like three broken names and is not one. The header
  is identical in 10.14.0 and 10.17.0, so upgrading does not help. The fix is to load each
  type through the classloader of the plugin that exports it, which is safe here only because
  no Service Management type is ever named statically in this file.

  The second is that a helper named `call` is unusable in a file like this. Every reader runs
  inside a closure, and inside a closure an unqualified `call(a, b, c)` binds to
  `Closure.call`, the closure's own invocation operator, not to the static method of the
  enclosing class, so the section died on its first line. It resolves correctly from an
  ordinary method, which is why reading one call site proved nothing about the others. The CI
  refuses a bare `call(` outright.
- **The remark carry-over has been exercised offline but not on an instance.** That needs two
  exports in a row with a remark typed between them. It is the one path that loses an
  administrator's own text if it misbehaves, so treat it as unproven until you have done it
  once on your own instance.
- On a project of that size the exported page hits the row cap: 5000 of 11 671 items. Every
  section keeps its heading and the ones that were cut say so, but more than half of the
  detail reaches the report and not the page.

## Dashboard filter editor

`jira/dashboardFilterEditor.groovy` lets Jira administrators find a dashboard by
name or ID, inspect its referenced saved filters, and edit each filter's JQL on
the same page. It targets **Jira Data Center 11** with ScriptRunner and HAPI `Users`.

- Search dashboard names by case-insensitive substring or match an exact dashboard ID.
- Select a dashboard to list each recognised filter once, with its ID, owner,
  referencing gadget IDs and editable JQL.
- See **Charts und verwendete Filter** for each gadget's named saved filters,
  with links to their JQL editors. Standard pie charts and two-dimensional
  statistics have readable names. Project sources and inline gadget JQL are
  displayed separately from saved filters; source details help diagnose
  unrecognised configurations.
- Validate JQL automatically on load and 500 ms after the last edit. A **green
  circle with a check mark** means valid JQL; invalid queries show Jira's error
  messages. Validation uses Jira's parser and query validator without saving or
  executing an issue search.
- Edit JQL with ScriptRunner's bundled Monaco editor: syntax highlighting,
  common JQL completions, Jira validation markers and Ctrl+Enter to save. Assets
  come from the local ScriptRunner web resource, without a CDN. A plain JQL field
  remains available if Monaco cannot load.
- Save an individual filter directly. The endpoint validates again, checks for
  intervening JQL changes and serialises its own writes across Data Center nodes.
  Both routes require Jira administrator access; POST requests also require a
  session-bound CSRF token.

Saving changes the existing shared filter everywhere it is used, including other
dashboards and subscriptions. Its owner, name and sharing settings remain unchanged.
Standard gadget filter preferences are recognised; app gadgets with their own
configuration storage and filters nested inside other JQL are not automatically
covered. The source overview identifies unverified gadgets and read failures.

Install the script as a ScriptRunner **file** REST endpoint, then open:

```text
https://<jira>/rest/scriptrunner/latest/custom/dashboardFilterEditor
```

Include Jira's context path before `/rest` when applicable. See the
[administrator guide](docs/jira-dashboard-filter-editor.md) for installation,
permissions, coverage, concurrency limits and validation details. Version **1.3.1**
is displayed on the page so the deployed script can be identified.

## Confluence user macros

`confluence/userMacroDeepScan.groovy` answers a different question on the other product:
**what does each user macro in this instance actually do, and can Confluence Cloud do it?**

A migration assessment cannot work from a list of macro names. A user macro is a Velocity
template, and two macros with equally harmless names can differ by everything that matters:
one wraps its body in a styled div, the other reads the logged-in user and decides what to
show. So the report reads every template and reports what it depends on.

### What it reports

Per macro: key, title, description, body type, categories and every declared parameter with
its type, default, aliases and enum values. Then the template itself, verbatim, and an
analysis of it: `$body`, the parameter references, which Velocity context objects it touches,
the directives, the Java and Confluence method calls, HTML, CSS, JavaScript, the hosts it
loads from, the macros it embeds, permission logic and content metadata.

Each macro carries the **signals** that were measured, as plain lines: permission logic,
JavaScript, resource loads with their host, the number of method calls, the context objects.
No classification, no pre-sort, no verdict.

**Why there is no pre-sort any more.** Up to 3.6.0 the report printed a `suggestedClass` per
macro and set `FORGE_REQUIRED` on four of those signals. Measured against the evidenced
assessment it was meant to feed: the pre-sort said `FORGE_REQUIRED` 33 times where the
assessment reached 12. Labelling a verdict "heuristic" does not stop it being read as one,
and a wrong verdict is worse than none. The signals stayed, the verdict went. This is a
breaking change to the output contract, which is what the 4.0.0 in the version is for.

### Two things it gets right that a naive scan does not

**Comments are not code.** Velocity strips them before rendering: a single-line comment
starts with `##` and runs to the end of the line, a block comment runs from `#*` to `*#`.
Atlassian's own guidance recommends a header comment in exactly that shape, so most
templates carry one, and those headers routinely hold a source URL and a ticket key. An
analyser that scans the raw template reports the documentation link as an outbound call and
a commented-out example as live HTML, both of them as measured signals and both of them
false. Every runtime signal here is computed on the code half only. What the comments hold
is reported separately, including the header fields as their own table.

**A header is a claim, not configuration.** Those same headers are written by hand and
nothing enforces them. Two failure modes turn up constantly: fields left on the placeholder
text of Atlassian's own template because it was copied and half filled in, and a
`Macro has a body` answer that answers a different question. Seen on a real macro:
`Macro has a body: Nicht gerendert`, which is a body-processing value, not a yes or a no.
The report names the mismatch instead of printing the header as if it were fact, and the
configuration always wins: `UserMacroConfig` is what the macro is, the header is what
somebody once wrote about it.

**A link is not a call.** A host is only a runtime dependency when the browser fetches from
it: `src=`, a stylesheet link, a CSS `url()`, an `@import`. An `<a href>` is something a
reader clicks. The two are reported as separate signals and never merged into one.

### Which macros are still needed: the administrator marks

Whether a macro is still needed cannot be read off its template. It is knowledge held by the
people running the instance, so the HTML report asks for it before the export: per macro a
**still needed** tick and a free text **remark**.

**An unmarked macro counts as obsolete and is not researched.** That is a deliberate rule and
it removes work, so nothing about it is quiet. The Markdown, JSON and CSV exports state it in
a line of their own, above the inventory: how many macros went unmarked, what follows from
that, and the name of every one of them. In a file that has left the instance, the unassessed
set is a decision already taken.

The interactive page states the same rule as one sentence in the bar at the bottom, next to
the running count of marked macros, the plain statement that **the marks are not saved in
Confluence** (they live in the page, they are lost when it is left) and the export button.
It opens with no alert block and no list of names: no marks is the state every report starts
in, a block that fires on it is read once and skipped from the second report on, and the
table already says per row whether a macro is marked.

The decision and the remark appear per macro in all four formats, and in the Markdown result
table as a column of its own. The remark is text a human typed, so every renderer treats it
exactly like macro content: escaped in HTML, pipe-escaped in Markdown, formula-neutralised in
CSV.

### Output formats

`format=html` is the default report. `format=md` writes one self-contained file for handing
to an analysis agent: the task, the classification scheme, a Velocity context glossary, every
macro with its template and its administrator decision, and an empty result table to fill in.
It opens with an untrusted data boundary, because the macro content in that file was written
by whoever authored the macros and must never be read as instructions. `format=json` and
`format=csv` are there for further processing; CSV cells that begin with `=`, `+`, `-` or `@`
are neutralised so a macro title or a remark cannot become a spreadsheet formula.

**The Save as .md button posts.** The remarks are free text and do not fit in a query string,
and rendering the export in the browser would mean a second copy of a renderer this
repository has a drift gate against. So the button posts the marks back to the same endpoint
and the server renders the file. The browser only saves what comes back.

**The POST changes nothing in Confluence.** It is a rendering call, not a mutation: the
endpoint has no write path at all, in either method. It carries a body because a body is the
only place a page of typed remarks fits. The same `Cache-Control: no-store, private` and
`X-Content-Type-Options: nosniff` headers are on every response of both methods.

**The POST is `application/json`, and that is what gets it past the XSRF filter.**
`XsrfResourceFilter` in `atlassian-rest-common` checks every non-GET request whose media type
is in `XSRFABLE_TYPES`, and that list holds `application/x-www-form-urlencoded`,
`multipart/form-data` and `text/plain`. Those are exactly the three enctypes an HTML form can
produce, and no more - so a form POST cannot get past that filter at all, whatever it carries.
4.0.0 was refused with `XSRF check failed`; 4.0.1 rendered the token into the form as a
hidden field and was **still** refused on the instance, because the token did not resolve
there and the approach was closed either way. 4.1.0 stops trying to fix the form and changes
the transport instead.

A small script on the page therefore collects the marks, posts them as JSON with
`X-Atlassian-Token: no-check`, and saves the Markdown that comes back. `application/json` is
not in `XSRFABLE_TYPES` and the header exempts the request in any case, so either half would
carry it. This is the same transport the two sister endpoints in this repository have used
against the same instance for months.

**The page carries exactly one script block, and what replaces the old no-script promise is
narrower and checkable.** Up to 4.0.1 this page carried no script at all, which mattered
because it renders macro content. That promise is not dropped, it is made precise:

> The script block is a constant. It **never** interpolates macro data - no macro name,
> description, template or remark is ever written into it by the server. The marks are read
> out of the DOM at export time, never embedded.

Macro content still reaches the page through `esc()` only, in HTML text nodes and attributes,
exactly as before. The offline suite renders the same report with macro names carrying
quotes, angle brackets and a literal `</script>` and asserts the block comes out identical to
the one on a page of plain rows.

A refusal is put on the page with its HTTP status and the response body, next to the button.
A silent failure is the defect that cost both earlier attempts: the page looked correct until
the button was pressed.

The old token path - `xsrfField`, `salComponent` and the SAL lookup - is still in the file,
uncalled and annotated with why. It is correct code for an approach that cannot work through
this filter, and deleting it would invite the next reader to try it again.

### What it cannot claim, and the switch that narrows it

`UserMacroLibrary` does not return user macros that a plugin macro of the same name hides.
Its javadoc states this three times. The default answer is therefore the **library-visible**
set, every output says so, and `readComplete` means only that no read error occurred.

`shadowCheck=true` compares that against the stored configuration and names what the library
does not show. This matters more than it sounds: a hidden macro is still stored, and it can
resurface once the shadowing app is gone, which is what a migration does.

The check does not guess the storage key. It reads the named candidate first and, failing
that, enumerates and recognises the store by the shape of its value, so a key nobody guessed
still works.

**Known platform limit.** The enumeration needs `BandanaManager`, deprecated since
Confluence 9.3 and marked for removal in 11.0. It is reached reflectively, so its removal
costs the completeness check and not the endpoint, which then reports UNKNOWN rather than
zero. Measured on a live instance: the documented replacement, `PluginSettings.get(String)`,
returns `null` for the same key that returns the data through Bandana, so it is not a
replacement for this value. Verified with `javap`, `PluginSettings` has `get`, `put` and
`remove` and no way to enumerate keys.

### Requirements and installation

- Adaptavist ScriptRunner, licensed and installed.
- A member of `confluence-administrators`.
- Confluence Data Center. Like the Jira endpoint the file is **javax / jakarta neutral**:
  the JAX-RS `Response` class is resolved at runtime and the query parameters are read
  through the invoker, so the same file runs on ScriptRunner 8.x and 9.x, which use
  `javax.ws.rs.*`, and on 10.x and above, which use `jakarta.ws.rs.*`.

Install it the same way as the Jira endpoint, as a file in your script root. ScriptRunner
registers it under the name `userMacros`.

### Parameters

| Parameter | Default | Effect |
| --- | --- | --- |
| `format` | `html` | `html`, `md`, `json` or `csv` |
| `template` | `true` | Include the Velocity template |
| `analyze` | `true` | Analyse dependencies per template |
| `shadowCheck` | `false` | Compare against the stored configuration for hidden macros |
| `name` | none | Restrict the report to a single macro |

On `POST` the same parameters arrive in a JSON object, together with the marks as a `marks`
array of `{macro, needed, remark}`. A posted value wins over the query string, so the payload
carries the whole request and nothing depends on the URL it was submitted from. A body that
arrives and cannot be read as a JSON object is refused with `400` rather than ignored -
falling back to the GET defaults would render HTML, which the export script would then save
under a `.md` name.

Read-only throughout, `POST` included: no write to the macro store, no outbound network call.
Every response carries `Cache-Control: no-store, private` and `X-Content-Type-Options:
nosniff`, because the templates it returns can hold internal host names and, in the worst
case, credentials.

`shadowCheck` is off by default because key discovery deserialises every stored value in the
global context.

### Status

Version 4.1.0. Measured on an instance with 60 user macros: the completeness check reported
60 stored and 60 visible, so on that instance the library-visible list is the whole set.

Still unproven, and named here rather than left to be assumed:

- **The difference is untested against a real hidden macro.** Every run so far found an empty
  difference. That the comparison reports a discrepancy correctly is covered by the offline
  suite and not by a live instance.
- **The comment split is lexical.** A literal `##` inside a string in a template body is
  treated as the start of a comment, the same way Velocity itself treats it in most
  positions.
- **The running count on the HTML page is a CSS counter, not a measurement.** It stays a
  counter because it needs no script, which since 4.1.0 is a different reason from the one
  that used to forbid one. The authoritative count is the one the server states in the export.
- **The `POST` path was exercised on a live instance twice, and refused twice.** Under 4.0.0
  the request reached `XsrfResourceFilter` without a token and came back `XSRF check failed`;
  registering the same endpoint name for both `GET` and `POST` did work. Under 4.0.1 the
  token was rendered into the form and the export was refused again - the page showed its
  own fail-loud line, so the token had not resolved on that instance. Both are measurements.
- **The 4.1.0 transport is not itself measured on an instance.** What is measured is that the
  same JSON-plus-`no-check` transport has worked from the two sister endpoints in this
  repository against the same instance for months, and that a form POST does not. The offline
  suite proves the payload shape, the marks round trip, the refusal path and the constancy of
  the script block; it cannot prove the filter accepts this request, because the filter is
  not part of the offline block. That remains open until the button is pressed on ScriptRunner.

## Structure Doctor capability probe

`tools/structure-doctor-capability-probe.groovy` is a development-only ScriptRunner probe.
It reports the installed Jira, Advanced Roadmaps, Structure, and Automation versions plus
public service signatures relevant to hierarchy, forest, generator, provenance, revision,
rule, audit, history, preview, lock, and setting reads.

The probe is deliberately read-only. It does not change the global Jira hierarchy,
Automation rules, Jira work items, or Structure configuration. An unresolved service is
reported as `UNAVAILABLE`, a failed reflective read as `FAILED`, and a successful service
read without relevant signatures as `NO_MATCHING_METHODS`. None of those states proves that
a capability is absent from every installed component.

The output contains class and method names but no work-item data, generator payloads, JQL,
credentials, hostnames, or URLs. It is evidence for adapter design, not permission to enable
a writer. Structure or Jira-data repair remains disabled until preview, revision, mutation,
restore, cluster lock, cluster-visible journal, recalculation, and target-state verification
have been proven separately on an authorized disposable target.

## Structure Doctor Core

The Structure Doctor page is restricted to `jira-administrators`. Opening it reads only the
list of Structures. A complete scan starts only after an administrator selects a Structure
and explicitly chooses **Structure analysieren**. A work-item key is optional and limits only
the displayed result; it never limits the snapshot used for safety decisions. The default
Automation audit window is 30 days.

### Single-file ScriptRunner installation

Install only `dist/structuredoctor/structureIssueDoctor.groovy`. It is generated from the
maintained controller plus all 38 files in `jira/structuredoctor/` and must not be edited by
hand.

1. In a configured ScriptRunner Script Root, create the `structuredoctor` folder.
2. Create `structureIssueDoctor.groovy` in that folder.
3. Paste the complete generated file and save it.
4. Configure or rescan the REST endpoint from
   `structuredoctor/structureIssueDoctor.groovy`.

Do not install the modular sources or either development probe. Maintainers rebuild the file
with `node tools/build-structure-doctor-bundle.mjs` and verify that the committed artifact is
current with `node tools/build-structure-doctor-bundle.mjs --check`.

The generated ScriptRunner file deliberately has no `package` declaration and contains no
imports qualified with `structuredoctor.`. Required local static imports are rewritten for
the default package. The `structuredoctor` folder is only the installation location. This
avoids ScriptRunner Script Editor package-resolution errors while the maintained modular
sources keep their normal `package structuredoctor` declarations.

On the proven reference installation, the Doctor reads the global hierarchy through the
Advanced Roadmaps hierarchy API, the complete Structure forest and its generator provenance
through Structure, and visible parent relations through Jira's user-aware issue service. The
new Automation adapter resolves `AutomationConfigService` and `AuditService` from the
Automation plugin, including its own Spring context when the beans are not OSGi-exported.
It reads rules for the projects of permission-checked work items, including global rules,
and pages through audit entries using the native Data Center tenant and a fixed time window.
Rule reads are limited to 100 projects and 500 rules; audit reads to 300 executions. Retention limits,
missing details, repeated or changing pages and unsupported schemas remain explicit gaps.
Only read methods are used; access is independently checked against `jira-administrators`.
Current disabled rules remain in the audit scope for historical evidence, but are not listed
as active rules. If no current rule IDs are available, the audit reader uses a bounded all-rule
time-filtered query and retains only associations to the permission-checked work items. An
empty current configuration is never treated as proof that no historic execution occurred.

The page also accepts an optional official Automation rule-export JSON and an optional
Structure Doctor audit-evidence JSON. Uploaded JSON is bounded, parsed as inert data, retained
only as normalized evidence for the current in-memory plan, and never executed or published.
Without audit evidence, rule-configuration conflicts can still be reported, but a historical
rule execution cannot be graded as a confirmed cause.

The analysis reports every source separately as `COMPLETE`, `INCOMPLETE`, `FAILED`, or
`UNAVAILABLE`. A missing installed API therefore remains visible and cannot be mistaken for
an empty, healthy configuration. The hierarchy behind `PortfolioHierarchy.jspa` and Jira
Automation configuration are strictly read-only. They have no mutation gateway in the Core.

Planning accepts only snapshot, finding-group, retain-occurrence, and selected permanent-row
identifiers. JQL, generator parameters, field values, scripts, and rule configuration are
rejected at the HTTP boundary. Duplicate repair requires the administrator to choose exactly
which physical occurrence remains. Every unselected finding is ignored.

### Reading the analysis report

Each hierarchy observation identifies the work item by key, escaped summary and type. It
compares the actual Structure parent/path with the permission-checked Jira parent and shows
the configured parent level, provenance and physical row. Missing display metadata is named
explicitly; the renderer never performs extra privileged reads. `ORPHAN` is presented as an
unassigned-parent observation, not as proof that Jira requires a parent. Each observation has
its own explanatory investigation step, not a nonfunctional repair checkbox.

Only duplicate groups offer opt-in **De-Dupe** controls. No occurrence is selected by default.
Disabling a group clears its retained occurrence and permanent-row selections; retaining a
permanent row excludes its removal. The page differentiates missing Automation reads from a
successful check with no findings and retains the Structure, key filter and audit window.

The live repair-proposal reader is still unavailable, and Core Apply remains disabled. The
selection checks plan prerequisites but cannot deliver an executable live repair. Live
Automation rule/audit readers are implemented and tested against synthetic API contracts,
but installed-instance verification remains outstanding. Embedded Groovy actions remain
opaque: their payloads are never executed, and loading a rule does not establish its field
effects. Audit associations show rule executions, not confirmed causes or field writes.
The existing explicit JSON fallback remains separate from the live adapter.
The single-file artifact still needs compilation and acceptance on the target ScriptRunner
classpath. Offline checks and a synthetic browser run are not that acceptance.

Repeated analysis replaces the complete response document. The browser script uses a local
function scope so replacement does not redeclare global `const` variables. The regression
covers Structure A, Structure B, planning, another analysis, and retry after an HTTP error.

A yellow `Failed type checking` marker on the first character is a file-level ScriptRunner
static-check failure, not evidence of an error in the comment or first import. Moving the
first token does not fix it. The internal reason requires the checker exception from the
target instance; it is not proven by local compilation. Do not disable checks or remove
security gates to hide the warning.

API references: [AutomationConfigService](https://docs.atlassian.com/software/jira/docs/api/11.0.0/com/codebarrel/automation/api/service/AutomationConfigService.html),
[AuditService](https://docs.atlassian.com/software/jira/docs/api/11.0.0/com/codebarrel/automation/api/service/AuditService.html),
[NativeTenant](https://docs.atlassian.com/software/jira/docs/api/11.0.0/com/codebarrel/jira/NativeTenant.html),
[ScriptRunner static type checking](https://docs.adaptavist.com/sr4js/latest/best-practices/write-code/static-type-checking/).

Every POST endpoint requires `application/json`. Plan, Apply, and the remaining POST endpoints
reject bodies larger than 64 KiB before parsing. Analyze permits up to 22 MiB so that two
individually bounded 5 MiB Automation evidence files still fit after JSON string escaping.
Unknown body and query keys are rejected. Analyze verifies that the selected Structure is
visible before reading its forest; an unresolved optional work-item filter or parent value is
reported as incomplete or not visible without claiming that the work item does not exist
globally.

The Core Apply action is deliberately disabled in this version. It is enabled only after the
installed Jira and Structure APIs have proven complete preview, revision, mutation, restore,
cluster lock, journal, recalculation, and measured target verification on an authorized
disposable test Structure. The existing narrow Parent Link compatibility endpoint retains
its `SET_PARENT_LINK` confirmation contract and is not authority for the new Core writer.

The transactional boundary rejects stale hierarchy, Automation rule, Jira work-item,
Structure, and generator fingerprints. It journals bounded before/after state before the
first write, locks the Structure plus every affected work item, applies one atomic package at
most once, waits for recalculation, verifies the measured target, and restores exact prior
state after a proven mismatch. A verification timeout is `PENDING`; an unverified restoration
is `MANUAL_RECOVERY_REQUIRED`. If the writer explicitly proves that it applied nothing, the
operation becomes terminal `MUTATION_FAILED`. A missing receipt or writer exception has an
unknown target effect and therefore becomes `MANUAL_RECOVERY_REQUIRED`. GET Status reads the
journal without changing it. Repeating the identical POST Apply for a `PENDING` operation
resumes verification under the locks; terminal replays are read-only, while reusing an
operation ID with different inputs is rejected.

`tools/structure-doctor-mutation-probe.groovy` is a separate development probe, not a normal
Doctor endpoint. It refuses to run without an explicitly authorized disposable Structure,
the exact confirmation constant, and the expected snapshot fingerprint. Its adapter performs
only the smallest proven reversible mutation. Restoration runs in `finally`, waits for a new
revision, and must reproduce the original fingerprint. The repository tests this lifecycle
with a synthetic adapter; no live mutation probe is run by CI or by the implementation work.

`tools/jira-typecheck.jsh` compiles a selected script against paths supplied explicitly as
JVM properties. It carries no customer path and fails when the target or required properties
are missing.

## Licence

Apache License 2.0. See [LICENSE](LICENSE) and [NOTICE](NOTICE).
