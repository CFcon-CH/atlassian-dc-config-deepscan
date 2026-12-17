# Jira project configuration: administrator guide

This guide covers [jiraDCprojectConfig.groovy](../dist/jira/jiraDCprojectConfig.groovy), the generated file you install. It inventories the configuration of one Jira Data Center project for handover, audit, or migration planning. The scan does not change Jira configuration or count issues; only the optional minimal report reads an issue count and a last update date.

## Install and open

You need Jira Data Center, ScriptRunner, and membership in `jira-administrators`. Put the Groovy file in the ScriptRunner script root. In **Administration > ScriptRunner > REST Endpoints**, create a **Custom endpoint** from that file and save it. Install it as a file because the script exceeds ScriptRunner's serialized inline setting.

~~~text
https://<jira-base-url>/rest/scriptrunner/latest/custom/projectConfig
~~~

Opening the URL without `project` shows the project picker. Search by key or name, select a project, and bookmark the resulting URL. The checkboxes in the picker select projects for the bulk export described below. Both the GET report and POST export routes are restricted to `jira-administrators`.

## Run a scan

1. Choose a project in the picker, or open `?project=ABC`.
2. Read the HTML report. **Tree** shows the hierarchy and **Table** shows rows. **Expand all**, **Collapse all**, and the node toggles change the browser view.
3. Follow a deep link to inspect its Jira administration page. A missing link can be intentional when a node has no distinct edit page.
4. Use **JSON** or **CSV** to download the selected project's data. **Pick another project** returns to the picker.

| Query parameter | Default | Meaning |
| --- | --- | --- |
| `project=<KEY>` | none | Selects one project. Without it the HTML picker appears even if `format` is supplied. |
| `format=html\|json\|csv` | `html` | Representation for a selected project. |
| `depth=collapsed\|full` | `collapsed` | Initial node expansion. `full` can make the page much larger. |
| `includeInactive=true\|false` | `true` | Include released and archived versions. |
| `report=full\|minimal` | `full` | `minimal` returns the reduced inventory described under **Minimal report**. With `project` one project, without it every project; `format` applies. |

Example: `?project=ABC&format=csv`. This endpoint has no `numbers` parameter. `depth=top` is not a supported value.

## Read the result

**Details** identifies the project. **Issue type scheme** lists types and the default. **Issue type screen scheme** follows types and operations down to screens, tabs, and fields. **Field configuration scheme** shows required, hidden, and renderer settings. **Custom fields** shows project-relevant contexts, options, and defaults; the shared global context is summarized. **Priority scheme** shows available and default priorities.

**Workflow scheme** follows schemes to workflows, statuses, transitions, conditions, validators, post functions, and screens. **Permission scheme**, **notification scheme**, and **issue security scheme** show grants, recipients, and security levels. **Project roles**, **versions**, **components**, and **project properties** expose further settings. **Jira Service Management** appears for a service project and covers portal, request types, queues, and SLAs when available.

A configured value is evidence of configuration, not proof that a particular work item used it. `includeInactive=false` removes some version evidence. Read diagnostics at the affected node: a failed or unsupported read is unknown, not an empty setting. Large membership lists can be capped; check the stated cap before treating a list as complete. Deep links lead to administration views but do not themselves authorize a change.

JSON carries report metadata, project, sections, totals, diagnostics, and notes. CSV is semicolon-separated with one row per configuration node: `path;kind;label;value;id;state;deepLink;linkNote;diagnostics`. These rows are configuration nodes, not work items. Keep diagnostics alongside the exported report.

## Optional Confluence page export

In the HTML report, press **Export to Confluence**. Select a configured Confluence application link, destination space, optional parent page, and title. Review these selections and press **Generate Confluence Page**. This POST writes the detail page on the selected Confluence instance. The page must carry this export's marker before it can be regenerated; unrelated detail pages are protected. Existing **Remark** cells are carried forward. If existing remarks cannot be read safely, the write is refused. Open the returned page to verify the destination and content.

The selected parent also becomes the fixed overview page. Choose the same parent for subsequent exports. An existing export page name updates its row, section links and counts; a new name adds a row. The page ID also prevents a duplicate after a rename. Counts match the detail page, including any truncation. Existing parent text and tables outside the generated overview remain intact. Without a parent, only the detail page is written.

Both writes use the selected authenticated application link. The calling user needs permission to update the parent as well as the detail page. The result links to both pages and reports overview failures or unconfirmed saves separately from detail success. Resolve the problem and re-export; matching by name avoids a duplicate. Keep the managed table and its invisible identity anchors intact; put your own notes outside it. A row whose link was saved without a space key is read as a link into the overview page's own space. A read error names the row by its position and anchor. Older detail pages appear when exported again with that parent.

To restore missing overview rows without exporting again, pick the target, the space and the overview page from the search, then press **Rebuild overview rows**. Over the same application link, the rebuild lists the direct child pages of the overview page (`GET /rest/api/content/{id}/child/page`, paged by its next link), reads each body on its own and takes the row from the detail page itself. All missing rows are added with one save, and each is confirmed after a read back. Existing rows are never replaced: a page that already has a row is reported as present, and a same-title row for another page ID makes the page skipped. Pages without the Jira export marker, Confluence export pages, a project named "unknown" on the page and pages whose sections do not parse are skipped with their reason. A child page that could not be read, or a child list cut at its cap of 20 listing requests (500 pages at the requested 25 per request), makes the result not complete; rows for those pages are unknown, so run the rebuild again.

### Export log

Every successful export of a project, single or bulk and by any administrator, is recorded in the export log of this instance: when, by whom, to which space and page, and under which parent. The picker shows the entry as a mark on the project, and the report page shows it above the export form as **Last export**. The log is read without any request to Confluence.

The log is stored in the application's own settings store (SAL plugin settings, global scope), one small entry per project under the key `cfcon.cfgexport.<product>.<KEY>`; a key that would be longer than 100 characters is stored under its SHA-256. Every node of a Data Center cluster reads the same store from the database. Only the latest export of a project is kept.

The log records exports; it does not follow Confluence. A page or an overview row deleted later is still in the log, so check the overview from the export form when the current state matters. A log entry that cannot be written is reported with the export as **EXPORT LOG NOT UPDATED**; the page itself is written all the same. The export log has not yet been measured on an instance: if the settings store cannot be reached from the endpoint, every page says so and the overview check still works.

### Export several projects at once

The project picker exports a selection of projects in one run, so an instance with hundreds of projects does not need one export per report page.

1. Tick the projects in the picker. **Select all shown** ticks every project the search currently shows, **Clear selection** clears every tick, shown or not.
2. Press **Choose the Confluence target**, then pick the application link, the space and the overview page with the same stages as the single export.
3. Every project in the export log of this instance carries a blue mark such as **exported 2026-10-15 to DOC / Config overview**; hover it for the time, the administrator, the target and the page. Once an overview page is picked, every project that has a row in its overview table also gets a green **in overview** mark. **Select shown, not yet exported** ticks only the shown projects that carry neither mark.
4. Press **Export selected (N)** and confirm. The projects are exported one after the other, never in parallel, because every export updates the same overview table. A progress bar shows how far the run is.

Each project is written exactly as the single export on its report page would write it: the report is read as JSON (`?project=KEY&format=json`) and posted to the same export route, under the title the single export suggests, `Jira project configuration - KEY`. A page with that title is updated and keeps its remarks; otherwise it is created. A parent typed by title is found or created by the first write, and every later write in the run names it by its ID, so one run cannot create the parent twice.

A failed project does not stop the run. After the run, every project that failed or was written with a warning is listed with its reason, and **Retry failed** runs only the failed ones again. Retrying is safe: an existing page is updated, not duplicated. **Stop after the current project** ends the run after the write in progress; the rest is not touched. Keep the tab open until the run has finished: the run happens in the browser, and the page warns before it is closed during a run.

## Minimal report

The minimal report is a reduced inventory of every project: **Project key** (linked to `<jira-base-url>/projects/<KEY>/issues`), **Projektname**, **Projekt-Lead**, **Projekt-Admins**, **Projekt-Kategorie**, **Anzahl Issues**, **Last Issue Update**, **Verwendete Apps**, **Anzahl App-Felder** and **Anzahl Workflow-Erweiterungen**. It is an option on this endpoint, not a separate tool, and it leaves the full report and its export unchanged.

- `?report=minimal` lists every project as HTML, `&format=json` or `&format=csv` as data, and `&project=ABC` narrows it to one project.
- **Projekt-Admins** are the actors of the project role **Administrators**: users by display name and groups by group name. Groups are not expanded. An instance without that role says so in the cell.
- **Anzahl Issues** comes from Jira's issue count per project. **Last Issue Update** is the update date of the most recently updated issue, read with one search that ignores issue security so the value is complete. Where that search is only available with the security of the exporting administrator, the date is marked with `*` as a lower bound. These two values are the only issue data this endpoint reads, and only in the minimal report.
- The three app columns use the attribution rules of the app footprint (`jiraDCappFootprint`), built in; that endpoint does not need to be installed. Apps provided by the system are not counted. **Anzahl App-Felder** counts the distinct custom fields on the project's screens whose field type an app provides. **Anzahl Workflow-Erweiterungen** counts the conditions, validators, pre and post functions an app provides in the workflows of the project's workflow scheme. **Verwendete Apps** names the apps behind both. Schemes and workflows are read once per request and shared between projects; the scan has a budget of 120 seconds, and a project past it says `not measured`.
- A value that could not be read says `unreadable` with the reason; it is never written as empty or zero.

### Export the minimal report

The minimal report writes **no page per project**. It keeps one managed table on the overview page you pick or name, one row per project:

- **Several projects:** in the project picker, tick them, choose the target as for the bulk export, tick **Minimal report** and press **Export selected (N)**. All selected rows are written with **one** save of the overview page.
- **One project:** open its report, tick **Minimal report** in the export form and press the export button. Only that project's row is written; the page title field is not used.

An overview page is required: pick one, or type the title of a new one, which the export creates. The table sits next to the overview table of the full export if that page has one; the two never touch each other.

**Topics (Themengebiete).** A new table starts with the columns **Themengebiet 1** and **Themengebiet 2**. Fill them in, rename them, move them or add further columns directly in the table in the Confluence editor. Every export rewrites only the generated columns, which carry an invisible column anchor, and only in the rows of the exported projects; every other column and every other row is kept verbatim, including lozenges and links. A project exported for the first time gets a row with empty topic cells. Each row carries an invisible anchor with its key in the key cell; keep it there.

The table is read fail-closed: a missing or repeated generated column, a row without its key anchor, two rows with one key, merged cells, a nested table or broken markers refuse the write, and nothing is lost.

A row whose project no longer exists on this instance (archived projects count as existing) is kept and marked **NO LONGER EXISTS**; delete it by hand if it is not needed. If the list of projects cannot be read completely, nothing is marked. The minimal report is not recorded in the export log. With **Minimal report** ticked, the green **in overview** marks show the projects the table holds.

## Limits and troubleshooting

- **403:** sign in as a member of `jira-administrators` and verify the group gate on both routes.
- **No project report:** supply a valid project key. `format=json` without `project` still opens the HTML picker.
- **Partial node or absent link:** read its diagnostic or link note. A failed read is not proof that the setting is absent.
- **Large page:** keep the default collapsed depth and expand only relevant branches.
- **Export refused:** check application link, target permissions, selected space and parent, and the marker on an existing page. Do not bypass a remark-read failure.
- **No project marked as exported:** the blue marks come from the export log; if the log cannot be read, the page says so at the top instead of showing every project as not exported. The green marks need a picked overview page; a typed title that was not picked marks nothing, and an overview table that cannot be read says so in the note above the list.

The GET scan stays on Jira. The explicit page export contacts Confluence. Treat downloaded reports and exported pages as administrator data because they can contain people, configuration values, and links.
