/*
 * GENERATED FILE - DO NOT EDIT.
 * Source: tools/build-config-endpoints.mjs
 * TEMPLATE jira/jiraDCprojectConfig.groovy
 * INPUT shared/configscan/Pc.members.groovy
 * INPUT shared/configscan/Http.groovy
 * INPUT shared/configscan/Nd.members.groovy
 * INPUT shared/configscan/Report.members.groovy
 * INPUT shared/configscan/Render.members.groovy
 * INPUT shared/configscan/Cx.members.groovy
 * INPUT shared/configscan/ConfigOverview.groovy
 * INPUT shared/configscan/OverviewExport.groovy
 * INPUT shared/configscan/MinimalReport.groovy
 * INPUT shared/configscan/RemarkRead.groovy
 * INPUT shared/configscan/ExportOutcome.groovy
 * INPUT shared/configscan/ExportLog.groovy
 * Deploy THIS file. The template above is not complete on its own.
 */
/* =============================================================================
 * Jira Data Center - Project Configuration Deep Scan
 * ScriptRunner Custom REST Endpoint. Admin-gated. Strictly read-only; the only
 * write is the opt-in Confluence page export described below.
 *
 * Version
 *   Declared once as Pc.VERSION below and printed by every output channel: the
 *   HTML report, the JSON, the CSV and the generated Confluence page. The number
 *   lives in exactly one place, so this header cannot drift away from the code.
 *
 * Purpose
 *   One project in, its complete configuration out. Not a list of the scheme
 *   names a project happens to use - every configuration item is expanded down
 *   to its own inner configuration, and every node carries a deep link to the
 *   exact administration screen where it is maintained.
 *
 *   Issue type scheme down to its issue types. Issue type screen scheme down to
 *   issue type, operation, screen, tab and field. Field configuration scheme down
 *   to the behaviour of each field. Custom field contexts that actually apply to
 *   this project, with their options and defaults. Workflow scheme with every
 *   layer and that layer's workflow, its statuses and transitions. Permission,
 *   notification and issue security schemes down to the resolved grant. Roles
 *   with their actors, versions, components. The priority scheme with the default
 *   for new issues. The project properties apps have written, which no
 *   administration screen shows.
 *
 *   On a service project, and only on one, the Service Management section adds the
 *   customer portal, every request type with the issue type it raises, its portal
 *   groups and the fields of its customer form, the queues with the filter that
 *   defines each one, and the SLA time metrics.
 *
 * What this endpoint deliberately does NOT do
 *   No issue counting, no issue search, no JQL. This report answers "how is this
 *   project configured", never "how much data is in it". That keeps the run cheap
 *   enough to be harmless on a production instance and removes the time budget
 *   the sibling app-footprint endpoint needs.
 *
 *   The one exception is opt-in and separate: report=minimal (see "Minimal
 *   report" below) reads two issue values per project, the issue count and the
 *   date of the latest update. The full report never does.
 *
 * Platform
 *   javax / jakarta neutral. The JAX-RS Response class is resolved at runtime and
 *   the closure parameter is untyped, so no jakarta.* or javax.* import is present.
 *   The namespace a ScriptRunner script needs follows the SCRIPTRUNNER version,
 *   not the Jira version: ScriptRunner 10.x and above use jakarta.ws.rs.*, 8.x to
 *   9.x use javax.ws.rs.*. This file runs on either line without being edited.
 *
 * Parameters
 *   project=<KEY>             none      the project to report on. Without it the
 *                                       endpoint renders the project picker.
 *   format=html|json|csv      default html
 *   depth=full|collapsed      default collapsed   collapsed opens the sections
 *                                                  and leaves every card inside
 *                                                  them closed; full opens all
 *   includeInactive=true|false default true   archived versions, inactive
 *                                             workflows, hidden fields
 *   report=full|minimal       default full   minimal is the reduced inventory:
 *                                            key, name, lead, administrators,
 *                                            category, issue count, latest update,
 *                                            used apps, app fields, app workflow
 *                                            extensions.
 *                                            Without project= it lists every
 *                                            project; format html|json|csv apply.
 *
 * Reporting discipline
 *   A failed read is never rendered as an empty child list. A node with no
 *   children and a node whose children could not be read look different in the
 *   report, and the reason travels inside the node rather than only in the log.
 *
 *   A deep link that is not backed by primary evidence is never guessed. Such a
 *   node carries no link and states the navigation path in plain words instead.
 *   The provenance of every link shape used here is recorded in Dl below.
 *
 *   The exported Confluence page puts each section table inside the bundled Expand
 *   macro, so the page opens closed. That is presentation only: the read that
 *   carries administrators' remarks over scans every table on the page and keys on
 *   the path, whatever is wrapped around it.
 * ========================================================================== */

import com.atlassian.applinks.api.ApplicationLink
import com.atlassian.applinks.api.ApplicationLinkRequestFactory
import com.atlassian.applinks.api.ApplicationLinkService
import com.atlassian.applinks.api.ApplicationType
import com.atlassian.applinks.api.CredentialsRequiredException

import com.atlassian.jira.avatar.Avatar
import com.atlassian.jira.bc.project.component.ProjectComponent
import com.atlassian.jira.bc.project.component.ProjectComponentManager
import com.atlassian.jira.component.ComponentAccessor
import com.atlassian.jira.config.properties.ApplicationProperties
import com.atlassian.jira.entity.property.EntityPropertyType
import com.atlassian.jira.entity.property.JsonEntityPropertyManager
import com.atlassian.jira.event.type.EventType
import com.atlassian.jira.event.type.EventTypeManager
import com.atlassian.jira.bc.issue.search.SearchService
import com.atlassian.jira.issue.CustomFieldManager
import com.atlassian.jira.issue.RendererManager
import com.atlassian.jira.issue.customfields.CustomFieldType
import com.atlassian.jira.issue.customfields.manager.OptionsManager
import com.atlassian.jira.issue.customfields.option.Option
import com.atlassian.jira.issue.fields.CustomField
import com.atlassian.jira.issue.fields.config.FieldConfig
import com.atlassian.jira.issue.fields.config.FieldConfigScheme
import com.atlassian.jira.issue.fields.config.manager.IssueTypeSchemeManager
import com.atlassian.jira.issue.fields.config.manager.PrioritySchemeManager
import com.atlassian.jira.issue.fields.layout.field.FieldConfigurationScheme
import com.atlassian.jira.issue.fields.layout.field.FieldLayout
import com.atlassian.jira.issue.fields.layout.field.FieldLayoutItem
import com.atlassian.jira.issue.fields.layout.field.FieldLayoutManager
import com.atlassian.jira.issue.fields.renderer.JiraRendererPlugin
import com.atlassian.jira.issue.fields.screen.FieldScreen
import com.atlassian.jira.issue.fields.screen.FieldScreenScheme
import com.atlassian.jira.issue.fields.screen.FieldScreenSchemeItem
import com.atlassian.jira.issue.fields.screen.FieldScreenLayoutItem
import com.atlassian.jira.issue.fields.screen.FieldScreenTab
import com.atlassian.jira.issue.fields.screen.issuetype.IssueTypeScreenScheme
import com.atlassian.jira.issue.fields.screen.issuetype.IssueTypeScreenSchemeEntity
import com.atlassian.jira.issue.fields.screen.issuetype.IssueTypeScreenSchemeManager
import com.atlassian.jira.issue.issuetype.IssueType
import com.atlassian.jira.issue.priority.Priority
import com.atlassian.jira.issue.operation.IssueOperations
import com.atlassian.jira.issue.operation.ScreenableIssueOperation
import com.atlassian.jira.issue.security.IssueSecurityLevel
import com.atlassian.jira.issue.security.IssueSecurityLevelManager
import com.atlassian.jira.issue.security.IssueSecuritySchemeManager
import com.atlassian.jira.issue.security.IssueSecurityTypeManager
import com.atlassian.jira.issue.status.Status
import com.atlassian.jira.notification.NotificationSchemeManager
import com.atlassian.jira.notification.NotificationTypeManager
import com.atlassian.jira.permission.PermissionSchemeManager
import com.atlassian.jira.permission.PermissionTypeManager
import com.atlassian.jira.project.Project
import com.atlassian.jira.project.ProjectCategory
import com.atlassian.jira.project.ProjectManager
import com.atlassian.jira.project.type.ProjectType
import com.atlassian.jira.project.type.ProjectTypeKey
import com.atlassian.jira.project.type.ProjectTypeManager
import com.atlassian.jira.project.version.Version
import com.atlassian.jira.project.version.VersionManager
import com.atlassian.jira.scheme.Scheme
import com.atlassian.jira.scheme.SchemeEntity
import com.atlassian.jira.security.JiraAuthenticationContext
import com.atlassian.jira.security.groups.GroupManager
import com.atlassian.jira.security.roles.ProjectRole
import com.atlassian.jira.security.roles.ProjectRoleActors
import com.atlassian.jira.security.roles.ProjectRoleManager
import com.atlassian.jira.security.roles.RoleActor
import com.atlassian.jira.user.ApplicationUser
import com.atlassian.jira.application.ApplicationRole
import com.atlassian.jira.application.ApplicationRoleManager
import com.atlassian.jira.util.BuildUtilsInfo
import com.atlassian.jira.util.I18nHelper
import com.atlassian.jira.util.Page
import com.atlassian.jira.util.PageRequests
import com.atlassian.jira.web.bean.PagerFilter
import com.atlassian.plugin.Plugin
import com.atlassian.jira.workflow.AssignableWorkflowScheme
import com.atlassian.jira.workflow.DraftWorkflowScheme
import com.atlassian.jira.workflow.JiraWorkflow
import com.atlassian.jira.workflow.WorkflowManager
import com.atlassian.jira.workflow.WorkflowSchemeManager

import com.opensymphony.workflow.loader.ActionDescriptor
import com.opensymphony.workflow.loader.ResultDescriptor
import com.opensymphony.workflow.loader.StepDescriptor

import com.atlassian.sal.api.component.ComponentLocator
import com.atlassian.sal.api.net.Request

import com.adaptavist.hapi.jira.users.Users
import com.onresolve.scriptrunner.runner.rest.common.CustomEndpointDelegate

import org.codehaus.groovy.runtime.InvokerHelper

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import groovy.transform.BaseScript

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

@BaseScript CustomEndpointDelegate delegate

/* =============================================================================
 * Utility - deliberately free of any Jira type so it stays unit-testable
 * ========================================================================== */

class Pc {

    static final String NA = "\u2014"

    /* The single place the report version lives. The file header points here and
     * every output channel prints this constant, so a report always names the
     * build that produced it. */
    static final String VERSION = "0.7"

    /* Node states. A node is not just present or absent: it can be present but
     * unreadable, and the report has to keep those apart.
     *
     * REDACTED is the fifth, and it is not a variant of the other four. A value
     * withheld on purpose is neither missing nor broken, and a reader who cannot
     * tell those apart will go looking for a failure that never happened - or
     * worse, take a redaction for an absence and conclude nothing is stored
     * there. Only the Confluence report withholds values today. */
    static final String READ = "read"
    static final String UNREADABLE = "unreadable"
    static final String ABSENT = "absent"
    static final String TRUNCATED = "truncated"
    static final String REDACTED = "redacted"

    static String html(Object value) {
        if (value == null) {
            return ""
        }
        return value.toString()
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")
    }

    static String csv(Object value) {
        if (value == null) {
            return "\"\""
        }
        return "\"" + value.toString().replace("\"", "\"\"") + "\""
    }

    static String text(Object value) {
        if (value == null) {
            return null
        }
        String out = value.toString().trim()
        return out.isEmpty() ? null : out
    }

    static String orNa(Object value) {
        String out = text(value)
        return out == null ? NA : out
    }

    /* URL-encoding for a path segment. A project key is uppercase alphanumeric in
     * practice, but the key of an archived or imported project is not guaranteed
     * to be, and a raw key in a path is how a link silently breaks. */
    static String urlPath(String value) {
        return urlQuery(value).replace("+", "%20")
    }

    /* The Charset overload cannot fail, unlike the one that names the charset
     * by a string, so there is no unreachable fallback to keep. */
    static String urlQuery(String value) {
        return value == null ? "" : URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8)
    }

    /* The base URL without its trailing slash, so every caller can concatenate a
     * path that starts with one and no link ends up with a double slash. */
    static String trimBase(String baseUrl) {
        String out = text(baseUrl)
        if (out == null) {
            return ""
        }
        while (out.endsWith("/")) {
            out = out.substring(0, out.length() - 1)
        }
        return out
    }

    /* queryParams is the JAX-RS MultivaluedMap, and naming that type would drag
     * either javax.ws.rs or jakarta.ws.rs into this file - the one dependency this
     * endpoint exists without, so that a single file runs on ScriptRunner 8 and
     * on ScriptRunner 10. The call is therefore made through the invoker, which is
     * both namespace-neutral and resolvable by the static type checker. */
    static String stringParam(Object queryParams, String name, String defaultValue) {
        Object raw = queryParams == null ? null : duck(queryParams, "getFirst", name)
        if (raw == null) {
            return defaultValue
        }
        String value = raw.toString().trim()
        return value.isEmpty() ? defaultValue : value
    }

    static boolean booleanParam(Object queryParams, String name, boolean defaultValue) {
        String value = stringParam(queryParams, name, null)
        if (value == null) {
            return defaultValue
        }
        value = value.toLowerCase(Locale.ROOT)
        if (value in ["true", "1", "yes", "on"]) {
            return true
        }
        if (value in ["false", "0", "no", "off"]) {
            return false
        }
        return defaultValue
    }

    /* Self-referencing report link. Keys with a null value drop out, so the URL
     * only ever carries the parameters that differ from the defaults. */
    static String link(Map<String, Object> base, Map<String, Object> overrides) {
        Map<String, Object> merged = new LinkedHashMap<String, Object>(base)
        if (overrides != null) {
            merged.putAll(overrides)
        }
        StringBuilder out = new StringBuilder("?")
        boolean first = true
        Iterator<Map.Entry<String, Object>> entryCursor = merged.entrySet().iterator()
        while (entryCursor.hasNext()) {
            Map.Entry<String, Object> entry = entryCursor.next()
            if (entry.value == null) {
                continue
            }
            if (!first) {
                out.append("&")
            }
            out.append(urlQuery(entry.key)).append("=").append(urlQuery(entry.value.toString()))
            first = false
        }
        return out.length() == 1 ? "?" : out.toString()
    }

    /* "1 grants" is the kind of detail that makes a reader distrust the numbers next
     * to it. */
    /* A machine kind turned into a column header. Every node carries one, so the
     * headers come from the data rather than from a hand-maintained list that would
     * drift the moment a section gains a level. The prefix of the level above is
     * removed because the table already says it: serviceDeskRequestTypeFieldEntry
     * under serviceDeskRequestType reads as "Field entry", not as the whole chain
     * again. */
    static String humanKind(String kind, String prefix) {
        String rest = text(kind)
        if (rest == null) {
            return "Item"
        }
        /* Compared word by word rather than character by character. A container is
         * routinely the plural of what it holds - serviceDeskRequestTypeFields over
         * serviceDeskRequestTypeFieldEntry - and startsWith sees nothing in common
         * past the "s", so the header came out as the whole chain again. On word
         * boundaries the shared part is obvious and what remains is "Field entry". */
        List<String> mine = camelWords(rest)
        List<String> theirs = camelWords(text(prefix))
        int shared = 0
        while (shared < mine.size() && shared < theirs.size()
               && mine.get(shared).equalsIgnoreCase(theirs.get(shared))) {
            shared++
        }
        /* A kind that is entirely contained in the level above keeps its own name.
         * An empty header would say less than a repetitive one. So words is never
         * empty: rest is non-blank text, mine holds at least one word, and a prefix
         * that would consume all of them is not stripped. */
        List<String> words = (shared == 0 || shared >= mine.size())
            ? mine : mine.subList(shared, mine.size())
        StringBuilder out = new StringBuilder()
        Iterator<String> wordsCursor = words.iterator()
        while (wordsCursor.hasNext()) {
            String word = wordsCursor.next()
            if (out.length() > 0) {
                out.append(' ')
            }
            out.append(word.toLowerCase())
        }
        String joined = out.toString()
        return String.valueOf(Character.toUpperCase(joined.charAt(0))) + joined.substring(1)
    }

    private static List<String> camelWords(String value) {
        List<String> words = new ArrayList<String>()
        if (value == null) {
            return words
        }
        StringBuilder word = new StringBuilder()
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i)
            if (Character.isUpperCase(c) && word.length() > 0) {
                words.add(word.toString())
                word = new StringBuilder()
            }
            word.append(c)
        }
        // text() supplies either null or a non-empty value; every turn appends c.
        words.add(word.toString())
        return words
    }

    static String plural(int count, String noun) {
        return String.valueOf(count) + " " + noun + (count == 1 ? "" : "s")
    }

    static String flag(boolean value) {
        return value ? "yes" : "no"
    }

    /* Reading a bean property that may not exist on this Jira line. Everything
     * the report shows about scheme grants comes out of Jira's own type registry
     * rather than out of a hard-coded table of type strings, and the shape of
     * that registry differs between versions: what is an interface on one line is
     * an enum on another. Asking the object whether it answers a method, instead
     * of declaring which interface it must implement, is what lets one file serve
     * both. A miss returns null and the caller falls back to the raw value. */
    static Object duck(Object target, String method, Object argument) {
        return duckAll(target, method, argument == null ? new Object[0] : ([argument] as Object[]))
    }

    /* Written against InvokerHelper rather than as target."$name"() on purpose.
     * A dynamic method name is invisible to the static type checker and shows up
     * as an error in the ScriptRunner editor, which is the one place an
     * administrator reads this file before running it. This form does the same
     * thing and stays checkable. */
    static Object duckAll(Object target, String method, Object[] arguments) {
        if (target == null) {
            return null
        }
        try {
            return InvokerHelper.invokeMethod(target, method, arguments)
        } catch (MissingMethodException ignored) {
            return null
        } catch (Exception ignored) {
            return null
        }
    }

    static String timestamp() {
        return ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z"))
    }

    /* The product this endpoint reports on, and what one report is about. The
     * shared renderer words its text with these, so the text of both endpoints
     * is written once. SUBJECT is also the JSON key the subject is reported under. */
    static final String PRODUCT = "Jira"
    static final String SUBJECT = "project"
    static final String SUBJECT_TITLE = "Project"

    /* ---- escaping and formatting --------------------------------------- */

    static String number(Number value, Locale loc) {
        if (value == null) {
            return NA
        }
        return String.format(loc == null ? Locale.ENGLISH : loc, "%,d", value.longValue())
    }

    /* ---- query parameters ---------------------------------------------- */

    /* The assignee type is stored as a number. The constants are
     * com.atlassian.jira.project.AssigneeTypes, verified against jira-api 10.3.19
     * and 11.3.8: PROJECT_DEFAULT 0, COMPONENT_LEAD 1, PROJECT_LEAD 2,
     * UNASSIGNED 3. An unknown number is reported as itself, never guessed into
     * one of the four. */
    static String assigneeType(Long value) {
        if (value == null) {
            return NA
        }
        switch (value.longValue()) {
            case 0L: return "Project default"
            case 1L: return "Component lead"
            case 2L: return "Project lead"
            case 3L: return "Unassigned"
            default: return "Unknown (" + value.toString() + ")"
        }
    }

    static String dateText(Date value) {
        return value == null ? NA : new java.text.SimpleDateFormat("yyyy-MM-dd").format(value)
    }

}

/* =============================================================================
 * The HTTP response, built without naming a JAX-RS namespace
 *
 * The namespace a ScriptRunner script needs follows the ScriptRunner version, not
 * the Jira version: 10.x and above use jakarta.ws.rs.*, 8.x to 9.x use
 * javax.ws.rs.*. Importing either one would tie this file to one of the two lines.
 * The class is therefore resolved at runtime and the builder chain is driven
 * through the invoker.
 *
 * Keeping that in one class rather than at each of the four call sites has a
 * second effect that matters more than the tidiness: the whole thing becomes
 * testable off-instance, because a fake response class is enough to prove the
 * chain is built in the right order with the right arguments.
 * ========================================================================== */

class Http {

    static final String HTML = "text/html; charset=UTF-8"
    static final String JSON = "application/json; charset=UTF-8"
    static final String CSV = "text/csv; charset=UTF-8"

    static Class resolveResponseClass() {
        try {
            return Class.forName("jakarta.ws.rs.core.Response")
        } catch (ClassNotFoundException ignored) {
            return Class.forName("javax.ws.rs.core.Response")
        }
    }

    /* status 200 goes through ok(entity), anything else through
     * status(code).entity(entity), because that is the shape JAX-RS offers. */
    static Object build(Class responseClass, int status, String entity,
                        String contentType, Map<String, String> headers) {
        Object builder
        if (status == 200) {
            builder = Pc.duckAll(responseClass, "ok", [entity] as Object[])
        } else {
            builder = Pc.duckAll(responseClass, "status", [Integer.valueOf(status)] as Object[])
            builder = Pc.duckAll(builder, "entity", [entity] as Object[])
        }
        builder = Pc.duckAll(builder, "type", [contentType] as Object[])
        if (headers != null) {
            Iterator<Map.Entry<String, String>> headerCursor = headers.entrySet().iterator()
            while (headerCursor.hasNext()) {
                Map.Entry<String, String> header = headerCursor.next()
                builder = Pc.duckAll(builder, "header",
                    [header.getKey(), header.getValue()] as Object[])
            }
        }
        return Pc.duckAll(builder, "build", new Object[0])
    }

    static Object ok(Class responseClass, String entity, String contentType) {
        return build(responseClass, 200, entity, contentType, null)
    }

    /* A JSON answer with any status. */
    static Object json(Class responseClass, int status, Map<String, Object> payload) {
        return build(responseClass, status, JsonOutput.prettyPrint(JsonOutput.toJson(payload)), JSON, null)
    }

    /* The refusal every stage of the POST branch answers with: nothing was
     * written, the stage it stopped at, why, and how long it took to get there. */
    static Object failure(Class responseClass, int status, String stage, String message, long started) {
        Map<String, Object> payload = new LinkedHashMap<String, Object>()
        payload.put("ok", Boolean.FALSE)
        payload.put("written", Boolean.FALSE)
        payload.put("stage", stage)
        payload.put("error", message)
        payload.put("executionMs", Long.valueOf(System.currentTimeMillis() - started))
        return json(responseClass, status, payload)
    }

    /* A successful stage of the POST branch: its data plus the time it took. */
    static Object answer(Class responseClass, Map<String, Object> data, long started) {
        data.put("executionMs", Long.valueOf(System.currentTimeMillis() - started))
        return ok(responseClass, JsonOutput.prettyPrint(JsonOutput.toJson(data)), JSON)
    }
}

/* =============================================================================
 * Deep links
 *
 * Every shape below is backed by primary evidence read on 2026-08-26, not by
 * recollection. Two sources were used and both are named per entry:
 *
 *   actions.xml + action class setters
 *       jira-core 10.3.19. The alias in actions.xml gives the path segment, and
 *       the URL parameters of an XWork action ARE the setters of its action
 *       class, so `javap` on the class is the parameter evidence.
 *
 *   shipped plugin descriptors and templates
 *       read out of a running Jira 11.3.8, 681 plugin jars scanned for the
 *       literal URL. A literal that Jira itself emits is stronger evidence than
 *       any documentation page.
 *
 * A shape that could not be evidenced does not get invented here. The builder
 * returns null and the caller states the navigation path in words instead.
 * ========================================================================== */

class Dl {

    /* Kept out of the constructors so the whole class stays a pure function of
     * its inputs and the test suite can drive it without a Jira instance. */
    String base

    Dl(String baseUrl) {
        this.base = Pc.trimBase(baseUrl)
    }

    private String admin(String tail) {
        return base + "/secure/admin/" + tail
    }

    private String projectConfig(String projectKey, String tail) {
        String key = Pc.urlPath(projectKey)
        if (key.isEmpty()) {
            return null
        }
        return base + "/plugins/servlet/project-config/" + key + (tail == null ? "" : "/" + tail)
    }

    /* ---- project pages -------------------------------------------------- */
    /* Evidence: com.atlassian.jira.jira-admin-project-config-plugin-11.3.8.jar,
     * atlassian-plugin.xml, web-item URLs. The plugin emits exactly these tails. */

    String projectSummary(String key) { return projectConfig(key, "summary") }
    String projectFields(String key) { return projectConfig(key, "fields") }
    String projectScreens(String key) { return projectConfig(key, "screens") }
    String projectWorkflows(String key) { return projectConfig(key, "workflows") }
    String projectPermissions(String key) { return projectConfig(key, "permissions") }
    String projectNotifications(String key) { return projectConfig(key, "notifications") }
    String projectIssueSecurity(String key) { return projectConfig(key, "issuesecurity") }
    String projectRoles(String key) { return projectConfig(key, "roles") }
    String projectPriorities(String key) { return projectConfig(key, "priorities") }
    String projectVersions(String key) { return projectConfig(key, "administer-versions") }
    String projectComponents(String key) { return projectConfig(key, "administer-components") }

    /* ---- Jira Service Management ---------------------------------------- */

    /* Evidence: servicedesk-project-ui-plugin-21.3.8-REL-0001.jar,
     * servicedesk/settings-app.xml, web-item link
     * <link>/servicedesk/admin/$projectKeyEncoded/request-types</link>, and the same
     * shape for /sla. That the tail hangs off the context path and not off
     * /plugins/servlet is confirmed by soy/confluence-knowledge-base.soy in the same
     * jar, which writes the sibling address as
     * {contextPath()}/servicedesk/admin/{$projectKey}/portal-settings. */
    private String serviceDeskAdmin(String projectKey, String tail) {
        String key = Pc.urlPath(projectKey)
        if (key.isEmpty()) {
            return null
        }
        return base + "/servicedesk/admin/" + key + "/" + tail
    }

    String serviceDeskRequestTypes(String key) { return serviceDeskAdmin(key, "request-types") }
    String serviceDeskSla(String key) { return serviceDeskAdmin(key, "sla") }
    String serviceDeskPortalSettings(String key) { return serviceDeskAdmin(key, "portal-settings") }

    /* Evidence: jira-servicedesk-21.3.8-REL-0001.jar,
     * META-INF/plugin-descriptors/sd-routes.xml, which routes
     * /agent/{projectKey}/queues/{queueId} to
     * /secure/ServiceDeskQueues.jspa?projectKey={projectKey}&queueId={queueId}.
     * The target of the route is the address that survives, so it is the one used. */
    String serviceDeskQueues(String key) {
        String value = Pc.text(key)
        return value == null ? null : base + "/secure/ServiceDeskQueues.jspa?projectKey=" + Pc.urlQuery(value)
    }

    String serviceDeskQueue(String key, Object queueId) {
        String parent = serviceDeskQueues(key)
        String id = Pc.text(queueId)
        return (parent == null || id == null) ? null : parent + "&queueId=" + Pc.urlQuery(id)
    }

    /* Evidence: literal /plugins/servlet/project-config/${project.key}/issuetypes/${issueType.id}
     * found in a shipped template of the running instance.
     * No longer linked from the report, see OP-1458: that page only views the
     * issue type, nothing about it is edited there. Kept for its tests. */
    String projectIssueType(String key, Object issueTypeId) {
        String id = Pc.text(issueTypeId)
        if (id == null) {
            return null
        }
        return projectConfig(key, "issuetypes/" + Pc.urlPath(id))
    }

    /* ---- scheme and configuration pages --------------------------------- */

    /* Evidence: alias ConfigureFieldScreen, setter setId(Long). */
    String screen(Object id) {
        String value = Pc.text(id)
        return value == null ? null : admin("ConfigureFieldScreen.jspa?id=" + Pc.urlQuery(value))
    }

    /* Evidence: alias ConfigureFieldScreenScheme, setId(Long) on
     * AbstractFieldScreenSchemeAction. */
    String screenScheme(Object id) {
        String value = Pc.text(id)
        return value == null ? null : admin("ConfigureFieldScreenScheme.jspa?id=" + Pc.urlQuery(value))
    }

    /* Evidence: literal ConfigureIssueTypeScreenScheme.jspa?id, 21 occurrences in
     * the shipped plugins of the running instance. */
    String issueTypeScreenScheme(Object id) {
        String value = Pc.text(id)
        return value == null ? null : admin("ConfigureIssueTypeScreenScheme.jspa?id=" + Pc.urlQuery(value))
    }

    /* Evidence: alias ConfigureFieldLayout, setId(Long) on
     * AbstractConfigureFieldLayout. This is a field configuration. */
    String fieldConfiguration(Object id) {
        String value = Pc.text(id)
        return value == null ? null : admin("ConfigureFieldLayout.jspa?id=" + Pc.urlQuery(value))
    }

    /* Evidence: alias ConfigureFieldLayoutScheme, setId(Long). */
    String fieldConfigurationScheme(Object id) {
        String value = Pc.text(id)
        return value == null ? null : admin("ConfigureFieldLayoutScheme.jspa?id=" + Pc.urlQuery(value))
    }

    /* Evidence: alias ViewCustomFields in the instance's own actions.xml. */
    String customFields() {
        return admin("ViewCustomFields.jspa")
    }

    /* Evidence: alias ConfigureCustomField, setCustomFieldId(Long) and
     * setFieldConfigSchemeId(Long). The second parameter opens the context. */
    String customField(Object numericId) {
        String value = Pc.text(numericId)
        return value == null ? null : admin("ConfigureCustomField.jspa?customFieldId=" + Pc.urlQuery(value))
    }

    String customFieldContext(Object numericId, Object fieldConfigSchemeId) {
        String field = Pc.text(numericId)
        String context = Pc.text(fieldConfigSchemeId)
        if (field == null || context == null) {
            return null
        }
        return admin("ConfigureCustomField.jspa?customFieldId=" + Pc.urlQuery(field) +
            "&fieldConfigSchemeId=" + Pc.urlQuery(context))
    }

    /* Evidence: alias EditPermissions on class admin.permission.ProjectPermissions,
     * setter setSchemeId(long). */
    String permissionScheme(Object schemeId) {
        String value = Pc.text(schemeId)
        return value == null ? null : admin("EditPermissions.jspa?schemeId=" + Pc.urlQuery(value))
    }

    /* Evidence: alias EditNotifications, setSchemeId(Long) inherited from
     * com.atlassian.jira.scheme.AbstractSchemeAwareAction. */
    String notificationScheme(Object schemeId) {
        String value = Pc.text(schemeId)
        return value == null ? null : admin("EditNotifications!default.jspa?schemeId=" + Pc.urlQuery(value))
    }

    /* Evidence: alias EditIssueSecurities, setSchemeId(Long) inherited, plus the
     * class's own setLevelId(Long). */
    String issueSecurityScheme(Object schemeId) {
        String value = Pc.text(schemeId)
        return value == null ? null : admin("EditIssueSecurities!default.jspa?schemeId=" + Pc.urlQuery(value))
    }

    /* No longer linked from the report, see OP-1458: it opens the page of the
     * scheme the level sits in, which the scheme's own link already opens. Kept
     * for its tests. */
    String issueSecurityLevel(Object schemeId, Object levelId) {
        String scheme = Pc.text(schemeId)
        String level = Pc.text(levelId)
        if (scheme == null || level == null) {
            return null
        }
        return admin("EditIssueSecurities!default.jspa?schemeId=" + Pc.urlQuery(scheme) +
            "&levelId=" + Pc.urlQuery(level))
    }

    /* Evidence: literal EditWorkflowScheme.jspa?schemeId={$schemeId} in a shipped
     * soy template of the running instance. */
    String workflowScheme(Object schemeId) {
        String value = Pc.text(schemeId)
        return value == null ? null : admin("workflows/EditWorkflowScheme.jspa?schemeId=" + Pc.urlQuery(value))
    }

    /* Evidence: literal ViewWorkflowSteps.jspa?workflowName=${wfName}${urlPost} in
     * a jira-core template. workflowMode selects live or draft; "live" is the
     * published workflow, which is the one a configuration report describes. */
    String workflow(String workflowName, boolean draft) {
        String value = Pc.text(workflowName)
        if (value == null) {
            return null
        }
        return admin("workflows/ViewWorkflowSteps.jspa?workflowName=" + Pc.urlQuery(value) +
            "&workflowMode=" + (draft ? "draft" : "live"))
    }

    /* Evidence: Atlassian KB "Jira throws java.lang.NumberFormatException: null
     * when creating Issue type scheme" (Data Center only) shows the request path
     * /secure/admin/ConfigureOptionSchemes!default.jspa for creating and editing an
     * issue type scheme. Javadoc Jira 10.3.0:
     * com.atlassian.jira.web.action.admin.issuetypes.ConfigureOptionScheme extends
     * AbstractManageIssueTypeOptionsAction, with the fields schemeId and fieldId,
     * the setters setSchemeId and setFieldId, and doDefault(). Javadoc 10.3.0
     * constant-values: IssueFieldConstants.ISSUE_TYPE = "issuetype".
     * NOT evidenced verbatim: that the alias ConfigureOptionSchemes maps to that
     * class. It is inferred from the matching name and package, so this address is
     * UNVERIFIED on an instance until the acceptance click. (OP-1458) */
    String issueTypeScheme(Object schemeId) {
        String id = Pc.text(schemeId)
        return id == null ? null : admin("ConfigureOptionSchemes!default.jspa?schemeId=" +
            Pc.urlQuery(id) + "&fieldId=issuetype")
    }

    /* The fallback when there is no scheme or no scheme id to address. The alias
     * ManageIssueTypeSchemes is evidenced in actions.xml and opens the list of
     * schemes, so the link text says "issue type schemes" rather than "open in
     * Jira": a reader who lands on a list after clicking a label that promised one
     * scheme concludes the report pointed at the wrong thing. */
    String issueTypeSchemes() {
        return admin("ManageIssueTypeSchemes.jspa")
    }

    String issueTypeSchemeUnavailableNote() {
        return "Administration > Issues > Issue type schemes. The scheme of this project " +
            "could not be addressed, so this link opens the list."
    }
}

/* =============================================================================
 * The report tree
 *
 * One recursive node type carries the whole report. Everything the renderers
 * need is on it, so a new section is a new subtree and never a new renderer.
 * ========================================================================== */

class Nd {

    /* Machine-readable node type, e.g. "issueTypeScheme", "screen", "field". Used
     * by the JSON consumer and by the CSV path column, never shown as a label. */
    String kind = "node"

    /* What the administrator reads. */
    String label

    /* Optional scalar value of this node, e.g. "required" or a date. */
    String value

    /* The Jira-internal id, when the object has one. Printed because it is what
     * an administrator needs when they go looking in the database. */
    String id

    /* Absolute URL, or null. */
    String deepLink

    /* Set exactly when deepLink is null and the node could have had one. Says in
     * plain words where the item is maintained. */
    String linkNote

    /* read, unreadable, absent or truncated. A node whose children could not be
     * read is NOT the same as a node without children, and this field is the only
     * thing keeping those apart. */
    String state = Pc.READ

    /* Suppressed read errors at this node. They travel with the node, so a
     * failure surfaces exactly where it happened rather than in a global list
     * nobody reads. */
    List<String> diagnostics = new ArrayList<String>()

    /* Things worth saying that are NOT failures: an inactive role actor, a grant
     * type the registry did not know, a workflow layer for an issue type this
     * project does not carry. They used to share the diagnostics list, which made
     * the report announce "3 reads were suppressed" when nothing had failed. A
     * report that cries wolf about its own reliability is worse than one that says
     * nothing, because the next real failure is then read as noise. */
    List<String> notes = new ArrayList<String>()

    List<Nd> children = new ArrayList<Nd>()

    Nd(String kind, String label) {
        this.kind = kind
        this.label = label
    }

    static Nd of(String kind, String label) {
        return new Nd(kind, label)
    }

    Nd val(Object value) {
        this.value = Pc.text(value)
        return this
    }

    Nd ident(Object id) {
        this.id = Pc.text(id)
        return this
    }

    /* A link is attached with the note that applies when it is absent, so the two
     * can never drift apart: passing a null link without a note is what produces
     * an unexplained missing link. */
    /* What the link is called. Left unset it reads "open in Jira" on a section and
     * "open" on a node, which is right when the link lands exactly on the item.
     * When it can only land nearby, that difference belongs in the text a reader
     * clicks. */
    String linkLabel

    Nd linkAs(String label) {
        this.linkLabel = Pc.text(label)
        return this
    }

    Nd link(String url, String noteIfMissing) {
        String candidate = Pc.text(url)
        if (candidate == null) {
            this.deepLink = null
            this.linkNote = Pc.text(noteIfMissing)
        } else {
            this.deepLink = candidate
            this.linkNote = null
        }
        return this
    }

    Nd add(Nd child) {
        if (child != null) {
            children.add(child)
        }
        return this
    }

    Nd addAll(Collection<Nd> items) {
        if (items != null) {
            Iterator<Nd> itemsCursor = items.iterator()
            while (itemsCursor.hasNext()) {
                Nd item = itemsCursor.next()
                add(item)
            }
        }
        return this
    }

    Nd note(String text) {
        String out = Pc.text(text)
        if (out != null) {
            notes.add(out)
        }
        return this
    }

    /* The failure reason belongs to the node, not only to the log. */
    Nd failed(String reason) {
        this.state = Pc.UNREADABLE
        if (Pc.text(reason) != null) {
            diagnostics.add(reason)
        }
        return this
    }

    Nd absent(String reason) {
        this.state = Pc.ABSENT
        if (Pc.text(reason) != null) {
            this.value = reason
        }
        return this
    }

    boolean isReadable() {
        return Pc.READ.equals(state)
    }

    /* The distinct ids of one node kind anywhere below here. Distinct, because the
     * same screen scheme is reached once per issue type that maps to it, and a
     * summary that counted those visits would report six screen schemes where the
     * project has two. */
    Set<String> idsOfKind(String wanted) {
        Set<String> found = new LinkedHashSet<String>()
        collectIds(wanted, found)
        return found
    }

    private void collectIds(String wanted, Set<String> found) {
        if (wanted.equals(kind)) {
            found.add(id == null ? label : id)
        }
        Iterator<Nd> childrenCursor = children.iterator()
        while (childrenCursor.hasNext()) {
            Nd child = childrenCursor.next()
            child.collectIds(wanted, found)
        }
    }

    int countDescendants() {
        int total = children.size()
        Iterator<Nd> childCursor = children.iterator()
        while (childCursor.hasNext()) {
            Nd child = childCursor.next()
            total += child.countDescendants()
        }
        return total
    }

    /* Every diagnostic in the subtree, prefixed with the path it sits on, so the
     * report can show one honest list without losing where each entry came from. */
    /* Grouped by text, not listed one per node. A note that is true of one item is a
     * finding; the same sentence repeated four hundred times is a property of the
     * instance, and printing it four hundred times buries every other finding on the
     * page. Nothing is lost by grouping: the path of every occurrence is kept, and
     * the note itself still sits on its own node in the tree. */
    void collectNotes(String path, Map<String, List<String>> into) {
        String here = path == null || path.isEmpty() ? Pc.orNa(label) : path + " > " + Pc.orNa(label)
        Iterator<String> notesCursor = notes.iterator()
        while (notesCursor.hasNext()) {
            String entry = notesCursor.next()
            group(into, entry, here)
        }
        Iterator<Nd> childrenCursor = children.iterator()
        while (childrenCursor.hasNext()) {
            Nd child = childrenCursor.next()
            child.collectNotes(here, into)
        }
    }

    void collectDiagnostics(String path, Map<String, List<String>> into) {
        String here = path == null || path.isEmpty() ? Pc.orNa(label) : path + " > " + Pc.orNa(label)
        Iterator<String> diagnosticsCursor = diagnostics.iterator()
        while (diagnosticsCursor.hasNext()) {
            String entry = diagnosticsCursor.next()
            group(into, entry, here)
        }
        Iterator<Nd> childrenCursor = children.iterator()
        while (childrenCursor.hasNext()) {
            Nd child = childrenCursor.next()
            child.collectDiagnostics(here, into)
        }
    }

    static void group(Map<String, List<String>> into, String text, String path) {
        List<String> where = into.get(text)
        if (where == null) {
            where = new ArrayList<String>()
            into.put(text, where)
        }
        where.add(path)
    }

    Map<String, Object> toMap() {
        Map<String, Object> out = new LinkedHashMap<String, Object>()
        out.put("kind", kind)
        out.put("label", label)
        if (value != null) {
            out.put("value", value)
        }
        if (id != null) {
            out.put("id", id)
        }
        if (deepLink != null) {
            out.put("deepLink", deepLink)
        }
        if (linkNote != null) {
            out.put("linkNote", linkNote)
        }
        if (linkLabel != null) {
            out.put("linkLabel", linkLabel)
        }
        out.put("state", state)
        if (!diagnostics.isEmpty()) {
            out.put("diagnostics", new ArrayList<String>(diagnostics))
        }
        if (!notes.isEmpty()) {
            out.put("notes", new ArrayList<String>(notes))
        }
        if (!children.isEmpty()) {
            List<Map<String, Object>> kids = new ArrayList<Map<String, Object>>()
            Iterator<Nd> childrenCursor = children.iterator()
            while (childrenCursor.hasNext()) {
                Nd child = childrenCursor.next()
                kids.add(child.toMap())
            }
            out.put("children", kids)
        }
        return out
    }

}

/* =============================================================================
 * The report
 * ========================================================================== */

class Report {

    String version = Pc.VERSION

    String generatedAt = Pc.timestamp()

    long executionMs = 0L

    String instanceTitle

    String instanceBaseUrl

    /* The export log entry of this project, or why it could not be read. Shown on
     * the export form only; it is not part of the report model or its JSON. */
    Map<String, Object> lastExport

    String lastExportProblem

    /* Top-level sections, each the root of one subtree. */
    List<Nd> sections = new ArrayList<Nd>()

    /* Failures that could not be attached to any single node, e.g. a component
     * that could not be obtained at all. Deliberately small: a diagnostic that
     * belongs to a node lives on that node. */
    List<String> globalDiagnostics = new ArrayList<String>()

    Nd section(String kind, String label) {
        Nd node = Nd.of(kind, label)
        sections.add(node)
        return node
    }

    int nodeCount() {
        int total = 0
        Iterator<Nd> sectionsCursor = sections.iterator()
        while (sectionsCursor.hasNext()) {
            Nd node = sectionsCursor.next()
            total += 1 + node.countDescendants()
        }
        return total
    }

    int unreadableCount() {
        int total = 0
        Iterator<Nd> nodeCursor = sections.iterator()
        while (nodeCursor.hasNext()) {
            Nd node = nodeCursor.next()
            total += countUnreadable(node)
        }
        return total
    }

    /* Only UNREADABLE counts. ABSENT is a measured absence - a transition with no
     * screen, a project with no category - and counting those as failures made a
     * healthy project report dozens of reads that never failed, on the summary card,
     * in the JSON totals and on the exported page, while the diagnostics list right
     * next to it correctly said nothing had been suppressed. Claiming failures that
     * did not happen is the same defect as hiding ones that did. */
    private int countUnreadable(Nd node) {
        int total = Pc.UNREADABLE.equals(node.state) ? 1 : 0
        Iterator<Nd> childCursor = node.children.iterator()
        while (childCursor.hasNext()) {
            Nd child = childCursor.next()
            total += countUnreadable(child)
        }
        return total
    }

    int unlinkedCount() {
        int total = 0
        Iterator<Nd> sectionsCursor = sections.iterator()
        while (sectionsCursor.hasNext()) {
            Nd node = sectionsCursor.next()
            total += countUnlinked(node)
        }
        return total
    }

    private int countUnlinked(Nd node) {
        int total = node.linkNote != null ? 1 : 0
        Iterator<Nd> childCursor = node.children.iterator()
        while (childCursor.hasNext()) {
            Nd child = childCursor.next()
            total += countUnlinked(child)
        }
        return total
    }

    /* A link that repeats the link of an enclosing node sends the reader to the
     * page they already have one level up, so the member carries none: no link,
     * no note, no label. Run once over the finished report, before any rendering,
     * so that the tree, the table, the CSV and the JSON all show the same thing.
     * The note is cleared along with the link, which keeps unlinkedCount meaning
     * "a link was expected and is unavailable": a dropped repeat was never
     * unavailable. (OP-1458) */
    static void dropRepeatedLinks(Report report) {
        Iterator<Nd> sectionCursor = report.sections.iterator()
        while (sectionCursor.hasNext()) {
            Nd section = sectionCursor.next()
            dropRepeatedLink(section, new ArrayList<String>())
        }
    }

    static void dropRepeatedLink(Nd node, List<String> above) {
        if (node.deepLink != null && above.contains(node.deepLink)) {
            node.deepLink = null
            node.linkNote = null
            node.linkLabel = null
        }
        /* The link this node keeps is pushed for its subtree and popped after it,
         * so a sibling is never compared against another sibling's link. */
        String kept = node.deepLink
        if (kept != null) {
            above.add(kept)
        }
        Iterator<Nd> childCursor = node.children.iterator()
        while (childCursor.hasNext()) {
            Nd child = childCursor.next()
            dropRepeatedLink(child, above)
        }
        if (kept != null) {
            above.remove(above.size() - 1)
        }
    }

    Map<String, List<String>> notesByText() {
        Map<String, List<String>> out = new LinkedHashMap<String, List<String>>()
        Iterator<Nd> sectionsCursor = sections.iterator()
        while (sectionsCursor.hasNext()) {
            Nd node = sectionsCursor.next()
            node.collectNotes("", out)
        }
        return out
    }

    Map<String, List<String>> diagnosticsByText() {
        Map<String, List<String>> out = new LinkedHashMap<String, List<String>>()
        /* A global diagnostic belongs to the run rather than to a node, so it carries
         * no path. The empty path is what says so. */
        Iterator<String> globalDiagnosticsCursor = globalDiagnostics.iterator()
        while (globalDiagnosticsCursor.hasNext()) {
            String entry = globalDiagnosticsCursor.next()
            Nd.group(out, entry, "")
        }
        Iterator<Nd> sectionsCursor = sections.iterator()
        while (sectionsCursor.hasNext()) {
            Nd node = sectionsCursor.next()
            node.collectDiagnostics("", out)
        }
        return out
    }

    /* The flat form every output channel other than the tree uses. It is a summary,
     * and it says so: a text that occurred more than once carries its count and the
     * first place it occurred rather than being repeated. The tree in the same
     * payload still carries each note on its own node, so this loses nothing. */
    static List<String> summarise(Map<String, List<String>> grouped) {
        List<String> out = new ArrayList<String>()
        Iterator<Map.Entry<String, List<String>>> entryCursor = grouped.entrySet().iterator()
        while (entryCursor.hasNext()) {
            Map.Entry<String, List<String>> entry = entryCursor.next()
            List<String> where = entry.getValue()
            String first = where.isEmpty() ? "" : Pc.orNa(where.get(0))
            if (where.size() == 1) {
                out.add(Pc.NA.equals(first) ? entry.getKey() : first + ": " + entry.getKey())
                continue
            }
            out.add(entry.getKey() + " [" + String.valueOf(where.size()) + " items, first: " + first + "]")
        }
        return out
    }

    List<String> allNotes() {
        return summarise(notesByText())
    }

    List<String> allDiagnostics() {
        return summarise(diagnosticsByText())
    }

    Map<String, Object> toMap() {
        Map<String, Object> out = new LinkedHashMap<String, Object>()
        out.put("reportVersion", version)
        out.put("generatedAt", generatedAt)
        out.put("executionMs", Long.valueOf(executionMs))
        Map<String, Object> instance = new LinkedHashMap<String, Object>()
        instance.put("title", instanceTitle)
        instance.put("baseUrl", instanceBaseUrl)
        putProductVersion(instance)
        out.put("instance", instance)
        out.put(Pc.SUBJECT, subjectMap())
        List<Map<String, Object>> nodes = new ArrayList<Map<String, Object>>()
        Iterator<Nd> sectionsCursor = sections.iterator()
        while (sectionsCursor.hasNext()) {
            Nd node = sectionsCursor.next()
            nodes.add(node.toMap())
        }
        out.put("sections", nodes)
        out.put("diagnostics", allDiagnostics())
        out.put("notes", allNotes())
        Map<String, Object> totals = new LinkedHashMap<String, Object>()
        totals.put("nodes", Integer.valueOf(nodeCount()))
        totals.put("unreadable", Integer.valueOf(unreadableCount()))
        totals.put("unlinked", Integer.valueOf(unlinkedCount()))
        out.put("totals", totals)
        return out
    }

    String jiraVersion
    String jiraBuild

    String projectKey
    String projectName
    String projectId

    String subjectKey() {
        return projectKey
    }

    String subjectName() {
        return projectName
    }

    private void putProductVersion(Map<String, Object> instance) {
        instance.put("jiraVersion", jiraVersion)
        instance.put("jiraBuild", jiraBuild)
    }

    private Map<String, Object> subjectMap() {
        Map<String, Object> project = new LinkedHashMap<String, Object>()
        project.put("key", projectKey)
        project.put("name", projectName)
        project.put("id", projectId)
        return project
    }

}

/* =============================================================================
 * Renderers - pure functions of the report, so the suite can drive them offline
 * ========================================================================== */

class Render {

    static String json(Report report) {
        return JsonOutput.prettyPrint(JsonOutput.toJson(report.toMap()))
    }

    /* One row per node. A tree in CSV is never pretty, but this is the shape that
     * goes into a spreadsheet and into an audit record. */
    static String csv(Report report) {
        StringBuilder out = new StringBuilder()
        out.append("path;kind;label;value;id;state;deepLink;linkNote;diagnostics\n")
        Iterator<Nd> nodeCursor = report.sections.iterator()
        while (nodeCursor.hasNext()) {
            Nd node = nodeCursor.next()
            csvNode(out, node, "")
        }
        return out.toString()
    }

    private static void csvNode(StringBuilder out, Nd node, String parentPath) {
        String path = parentPath.isEmpty() ? Pc.orNa(node.label) : parentPath + " > " + Pc.orNa(node.label)
        out.append(Pc.csv(path)).append(";")
        out.append(Pc.csv(node.kind)).append(";")
        out.append(Pc.csv(node.label)).append(";")
        out.append(Pc.csv(node.value)).append(";")
        out.append(Pc.csv(node.id)).append(";")
        out.append(Pc.csv(node.state)).append(";")
        out.append(Pc.csv(node.deepLink)).append(";")
        out.append(Pc.csv(node.linkNote)).append(";")
        out.append(Pc.csv(node.diagnostics.isEmpty() ? null : node.diagnostics.join(" | "))).append("\n")
        Iterator<Nd> childCursor = node.children.iterator()
        while (childCursor.hasNext()) {
            Nd child = childCursor.next()
            csvNode(out, child, path)
        }
    }

    private static String summaryCards(Report report) {
        StringBuilder out = new StringBuilder()
        out.append("<div class=\"summary-grid\">")
        out.append(card(String.valueOf(report.sections.size()), "sections"))
        out.append(card(String.valueOf(report.nodeCount()), "configuration items"))
        out.append(card(String.valueOf(report.unreadableCount()), "could not be read"))
        out.append(card(String.valueOf(report.unlinkedCount()), "without a deep link"))
        out.append("</div>\n")
        return out.toString()
    }

    private static String card(String value, String label) {
        return "<div class=\"summary-card\"><div class=\"summary-value\">" + Pc.html(value) +
            "</div><div class=\"summary-label\">" + Pc.html(label) + "</div></div>"
    }

    private static String button(String href, String label, boolean on) {
        return "<a class=\"button" + (on ? " on" : "") + "\" href=\"" + Pc.html(href) + "\">" +
            Pc.html(label) + "</a>"
    }

    /* Both cards summarise rather than enumerate. A report that lists one line per
     * occurrence is unreadable the moment a single sentence is true of hundreds of
     * items, which is the normal case on an instance with hundreds of custom fields.
     * One line per distinct text, with how many items it is true of and the first few
     * of them, is the same information in a form somebody can actually read. */
    private static final int MAX_CARD_ENTRIES = 200

    private static final int MAX_CARD_PATHS = 3

    private static String diagnosticsCard(Report report) {
        return summaryCard("diag diag-warn", report.diagnosticsByText(),
            "Each one is also marked at the item it belongs to. " +
            "A suppressed read is not a measured absence.",
            "read was suppressed", "reads were suppressed")
    }

    private static String summaryCard(String css, Map<String, List<String>> grouped,
                                      String lead, String singular, String plural) {
        if (grouped.isEmpty()) {
            return ""
        }
        int total = 0
        Iterator<List<String>> whereCursor = grouped.values().iterator()
        while (whereCursor.hasNext()) {
            List<String> where = whereCursor.next()
            total += where.size()
        }
        StringBuilder out = new StringBuilder()
        out.append("<div class=\"").append(css).append("\"><strong>")
        out.append(String.valueOf(total)).append(" ").append(total == 1 ? singular : plural)
        if (grouped.size() < total) {
            out.append(", ").append(String.valueOf(grouped.size())).append(" of them distinct")
        }
        out.append(".</strong> ").append(lead).append("<ul>")
        int shown = 0
        Iterator<Map.Entry<String, List<String>>> entryCursor = grouped.entrySet().iterator()
        while (entryCursor.hasNext()) {
            Map.Entry<String, List<String>> entry = entryCursor.next()
            if (shown >= MAX_CARD_ENTRIES) {
                break
            }
            shown++
            List<String> where = entry.getValue()
            out.append("<li>")
            if (where.size() > 1) {
                out.append("<strong>").append(String.valueOf(where.size())).append("&#215;</strong> ")
            }
            out.append(Pc.html(entry.getKey()))
            out.append(pathList(where))
            out.append("</li>")
        }
        if (grouped.size() > shown) {
            out.append("<li class=\"muted\">").append(String.valueOf(grouped.size() - shown))
            out.append(" further kinds are not listed here. Every one of them is still marked ")
            out.append("at its own item, and all of them are in the JSON output.</li>")
        }
        out.append("</ul></div>\n")
        return out.toString()
    }

    /* Where a text occurred. A global entry carries no path, and an empty list is
     * then correct rather than missing. */
    private static String pathList(List<String> where) {
        List<String> named = new ArrayList<String>()
        Iterator<String> pathCursor = where.iterator()
        while (pathCursor.hasNext()) {
            String path = pathCursor.next()
            if (path != null && !path.trim().isEmpty()) {
                named.add(path)
            }
        }
        if (named.isEmpty()) {
            return ""
        }
        StringBuilder out = new StringBuilder("<div class=\"muted\">")
        int shown = 0
        Iterator<String> namedCursor = named.iterator()
        while (namedCursor.hasNext()) {
            String path = namedCursor.next()
            if (shown >= MAX_CARD_PATHS) {
                break
            }
            if (shown > 0) {
                out.append("; ")
            }
            out.append(Pc.html(path))
            shown++
        }
        if (named.size() > shown) {
            out.append(" and ").append(String.valueOf(named.size() - shown)).append(" more")
        }
        return out.append("</div>").toString()
    }

    /* A section is closed until it is asked for. A project of any size produces
     * twelve sections and thousands of nodes, and a page that opens with all of them
     * unfolded cannot be read at all: the first thing an administrator needs is the
     * list of sections and how much sits in each. What matters while a section is
     * closed is written on its header, so a closed section is never mistaken for an
     * empty or a broken one. */
    /* Kept apart from the diagnostics card on purpose. These are observations, not
     * failures, and mixing them made the report announce suppressed reads that never
     * happened. */
    private static String notesCard(Report report) {
        return summaryCard("diag diag-info", report.notesByText(),
            "Nothing failed to read here. Each one is also marked at the item it belongs to.",
            "observation", "observations")
    }

    /* The same subtree as a flat table. A tree is the honest shape of this data and
     * stays the default, but a table is what gets scanned for one value, sorted in a
     * spreadsheet and pasted into a hand-over document. Both are rendered into the
     * page and the toggle only switches which one is shown, so neither view can go
     * stale against the other. */
    private static String sectionTable(Nd node, boolean expandAll) {
        StringBuilder out = new StringBuilder()
        out.append("<div class=\"view-table hidden\">")
        /* Children that carry a value of their own rather than a subtree share one
         * table under the section's own name. Every other child gets a table to
         * itself, because its subtree is a set of records of one kind and that is
         * what a table can actually hold. */
        List<Nd> loose = new ArrayList<Nd>()
        List<Nd> branches = new ArrayList<Nd>()
        Iterator<Nd> childCursor = node.children.iterator()
        while (childCursor.hasNext()) {
            Nd child = childCursor.next()
            if (child.children.isEmpty() || !child.isReadable()) {
                loose.add(child)
            } else {
                branches.add(child)
            }
        }
        /* The section heading is already on the page, so the pooled children need no
         * heading of their own. Every branch names itself once, and everything below
         * it is nested under that name rather than prefixed with it. */
        if (!loose.isEmpty()) {
            out.append(subTable(loose, node.kind))
        }
        Iterator<Nd> branchesCursor = branches.iterator()
        while (branchesCursor.hasNext()) {
            Nd branch = branchesCursor.next()
            out.append(recordOpen(0, expandAll))
            out.append(tableHeading(branch, 0))
            emitTables(branch.children, 0, branch.kind, expandAll, out)
            out.append("</details>")
        }
        if (loose.isEmpty() && branches.isEmpty()) {
            out.append("<p class=\"linknote\">Nothing to tabulate.</p>")
        }
        out.append("</div>")
        return out.toString()
    }

    /* How deep the cut goes. One table per record, not one table listing every
     * record with its name repeated down the first column: the name only means
     * something inside its own record, and a collection table over all of them
     * cannot be read as documentation.
     *
     * Split when every member is a container AND at least one of them contains a
     * container of its own. Measured against the four nodes of a Service Management
     * section, which is why it is this condition and not a row threshold:
     *
     *   Request types    all seven are containers, each holds "Fields on the
     *                    customer form"                      -> split, seven tables
     *   Queues           all twelve are containers, but a queue holds only leaves
     *                    -> do NOT split, or you get twelve tables of two rows
     *   Customer portal  its member is a leaf                 -> do not split
     *   one request type five leaves and one container        -> do not split, the
     *                    levels below stay columns
     *
     * A row threshold would have been the obvious alternative and the worse one: it
     * needs a number per section and drifts the moment a section grows. */
    private static boolean shouldSplit(List<Nd> members) {
        boolean anyLeaf = false
        boolean anyContainer = false
        boolean holdsContainer = false
        Iterator<Nd> membersCursor = members.iterator()
        while (membersCursor.hasNext()) {
            Nd member = membersCursor.next()
            if (member.children.isEmpty() || !member.isReadable()) {
                anyLeaf = true
                continue
            }
            anyContainer = true
            Iterator<Nd> childCursor = member.children.iterator()
            while (childCursor.hasNext()) {
                Nd child = childCursor.next()
                if (!child.children.isEmpty()) {
                    holdsContainer = true
                }
            }
        }
        /* Mixed membership is the clearest case of all: a container sitting among
         * leaves is a different kind of record than its neighbours, and a table may
         * hold one kind. A request type carries five properties and one group of
         * form fields; leaving them together is what put "Fields on the customer
         * form" on fifteen consecutive rows. */
        if (anyLeaf && anyContainer) {
            return true
        }
        return anyContainer && holdsContainer
    }

    /* Emits the tables for one group. The group's own name is printed once, as a
     * heading, and never again - not on every row, which was the first defect, and
     * not as a breadcrumb on every table heading, which is the same defect one level
     * up and was the second. Each level names itself exactly once. */
    private static void emitTables(List<Nd> members, int depth, String ownerKind,
                                   boolean expandAll, StringBuilder out) {
        if (members.isEmpty()) {
            return
        }
        if (!shouldSplit(members)) {
            out.append(subTable(members, ownerKind))
            return
        }
        /* A member that cannot be read, or that has nothing below it, has no table of
         * its own to fill. Those are pooled rather than dropped - a failed read must
         * never disappear because of where it happened to sit. They come first
         * because they are the record's own properties; the groups follow. */
        List<Nd> pooled = new ArrayList<Nd>()
        Iterator<Nd> memberCursor = members.iterator()
        while (memberCursor.hasNext()) {
            Nd member = memberCursor.next()
            if (member.children.isEmpty() || !member.isReadable()) {
                pooled.add(member)
            }
        }
        if (!pooled.isEmpty()) {
            out.append(subTable(pooled, ownerKind))
        }
        Iterator<Nd> membersCursor = members.iterator()
        while (membersCursor.hasNext()) {
            Nd member = membersCursor.next()
            if (member.children.isEmpty() || !member.isReadable()) {
                continue
            }
            /* Wrapped, not merely indented. An indent is a claim that these things
             * belong together; an element that encloses them is the thing itself,
             * and it lets a single rule run down the whole record so the reader sees
             * where it starts and ends without counting pixels. It also takes the
             * indentation off an adjacent-sibling selector, which only ever reached
             * the one table that happened to follow the heading. */
            int level = depth + 1
            out.append(recordOpen(level, expandAll))
            out.append(tableHeading(member, level))
            emitTables(member.children, level, member.kind, expandAll, out)
            out.append("</details>")
        }
    }

    /* Each record encloses its own tables and can be collapsed. An indent is a claim
     * that things belong together; a collapsed record IS the thing, so nobody has to
     * read a margin to see where it starts and ends. It is also what the Confluence
     * export already does with expand macros, so the two channels agree in shape and
     * not only in content.
     *
     * Only the record level starts collapsed. The group above it stays open, or a
     * reader would need two clicks to see anything, and the group below it stays
     * open, because opening a record should show what hangs off it - that is the
     * whole point of opening it. Expand all still reaches every one of them. */
    private static String recordOpen(int level, boolean expandAll) {
        boolean open = expandAll || level != 1
        StringBuilder out = new StringBuilder()
        out.append("<details class=\"rec lvl-").append(String.valueOf(level > 2 ? 2 : level))
        out.append("\"").append(open ? " open" : "").append(">")
        return out.toString()
    }

    /* The heading is the summary, so it is also the click target. Written as a
     * heading element inside it, so the document still has an outline for anyone
     * navigating by structure. Capped at h6 because HTML has no deeper heading and a
     * fabricated one would not be one. */
    private static String tableHeading(Nd node, int depth) {
        int level = 4 + depth
        String tag = "h" + String.valueOf(level > 6 ? 6 : level)
        StringBuilder out = new StringBuilder()
        out.append("<summary class=\"table-head lvl-")
        out.append(String.valueOf(depth > 2 ? 2 : depth)).append("\">")
        out.append("<span class=\"twisty tw-closed\">&#9656;</span>")
        out.append("<span class=\"twisty tw-open\">&#9662;</span>")
        out.append("<").append(tag).append(">").append(Pc.html(Pc.orNa(node.label)))
        out.append(" <span class=\"muted\">").append(Pc.plural(node.countDescendants(), "item")).append("</span>")
        out.append("</").append(tag).append(">")
        /* A container is a node like any other: the tree prints its value, state,
         * id, link and notes beside its label, and a heading that showed only the
         * label made the table the poorer of two views of the same data. Inline
         * after the heading element, so the outline stays a list of names. */
        if (node.value != null) {
            out.append(" <span class=\"node-value\">")
            out.append(valueHtml(node.value, SECTION_VALUE_CLAMP)).append("</span>")
        }
        out.append(tableState(node))
        out.append(tableId(node))
        out.append(tableLink(node))
        out.append(tableRemarks(node, true))
        out.append("</summary>")
        return out.toString()
    }

    /* The link of a node as the tree prints it: the deep link under its label, or
     * the reason there is none. Leading space included, empty when neither. */
    private static String tableLink(Nd node) {
        StringBuilder out = new StringBuilder()
        if (node.deepLink != null) {
            out.append(" <a href=\"").append(Pc.html(node.deepLink))
            out.append("\" target=\"_blank\" rel=\"noreferrer\">")
            out.append(Pc.html(node.linkLabel == null ? "open" : node.linkLabel)).append("</a>")
        } else if (node.linkNote != null) {
            out.append(" <span class=\"node-nolink\" title=\"").append(Pc.html(node.linkNote))
            out.append("\">no link</span>")
        }
        return out.toString()
    }

    /* The id of a node as the tree prints it. Leading space included, empty when
     * the node has none. */
    private static String tableId(Nd node) {
        if (node.id == null) {
            return ""
        }
        return " <span class=\"node-id mono\">id " + Pc.html(node.id) + "</span>"
    }

    /* The state badge, only for a node that was not read. */
    private static String tableState(Nd node) {
        if (node.isReadable()) {
            return ""
        }
        StringBuilder out = new StringBuilder()
        out.append(" <span class=\"state state-").append(Pc.html(node.state)).append("\">")
        out.append(Pc.html(stateLabel(node.state))).append("</span>")
        return out.toString()
    }

    /* Diagnostics and notes, muted beneath the value. Spans, not divs: a heading
     * lives in a summary, which may only hold phrasing content. withDiagnostics is
     * false where the diagnostics already stand in for a missing value. */
    private static String tableRemarks(Nd node, boolean withDiagnostics) {
        StringBuilder out = new StringBuilder()
        if (withDiagnostics) {
            Iterator<String> diagnosticsCursor = node.diagnostics.iterator()
            while (diagnosticsCursor.hasNext()) {
                String entry = diagnosticsCursor.next()
                out.append("<span class=\"node-diag table-remark\">").append(Pc.html(entry)).append("</span>")
            }
        }
        Iterator<String> notesCursor = node.notes.iterator()
        while (notesCursor.hasNext()) {
            String entry = notesCursor.next()
            out.append("<span class=\"node-note table-remark\">").append(Pc.html(entry)).append("</span>")
        }
        return out.toString()
    }

    /* The header of one level. Level zero is the record itself, so the table's own
     * name is the honest header for it. Below that the kind decides, and a level
     * whose nodes do not agree on a kind is a mixed level: "Aspect" is what such a
     * level is, and inventing a more specific word for it would be a guess. */
    private static String levelHeader(List<List<Nd>> chains, int level, String ownerKind) {
        /* Always from the kind, never from the heading above. The heading sits
         * directly over the table and says what the group is; a first column that
         * repeated it would be the same word twice on the same screen. */
        String kind = null
        String parent = null
        boolean mixed = false
        boolean parentMixed = false
        Iterator<List<Nd>> chainsCursor = chains.iterator()
        while (chainsCursor.hasNext()) {
            List<Nd> chain = chainsCursor.next()
            if (chain.size() <= level) {
                continue
            }
            String here = chain.get(level).kind
            if (kind == null) {
                kind = here
            } else if (!kind.equals(here)) {
                mixed = true
            }
            /* The first level has no ancestor inside the chain, but it does have
             * one: the container this table belongs to. Without it the header of a
             * split-off group came out as the whole chain again, because there was
             * nothing left to strip against. */
            if (level == 0) {
                if (parent == null) {
                    parent = ownerKind
                }
            } else {
                String above = chain.get(level - 1).kind
                if (parent == null) {
                    parent = above
                } else if (!parent.equals(above)) {
                    parentMixed = true
                }
            }
        }
        if (kind == null || mixed) {
            return "Aspect"
        }
        return Pc.humanKind(kind, parentMixed ? null : parent)
    }

    /* One row per configuration value. A container contributes no row of its own:
     * its label becomes a column on the rows beneath it, and a summary value such as
     * "15 fields" is an aggregate that a table computes rather than stores.
     *
     * The exception is not negotiable. A node that could not be read stays a row even
     * when it has children, because a failure that vanishes because it happened to
     * sit on a branch is precisely the absence-that-was-never-measured this report
     * exists to prevent. */
    private static void collectRows(Nd node, List<Nd> trail, List<List<Nd>> chains, List<Nd> rows) {
        List<Nd> here = new ArrayList<Nd>(trail)
        here.add(node)
        boolean leaf = node.children.isEmpty()
        if (leaf || !node.isReadable()) {
            rows.add(node)
            chains.add(here)
        }
        if (leaf) {
            return
        }
        Iterator<Nd> childCursor = node.children.iterator()
        while (childCursor.hasNext()) {
            Nd child = childCursor.next()
            collectRows(child, here, chains, rows)
        }
    }

    private static String treeNode(Nd node, boolean expandAll, int level) {
        StringBuilder out = new StringBuilder()
        boolean hasChildren = !node.children.isEmpty()
        /* Collapsed is the default. A deep scan of a real project is thousands of
         * nodes, and a page that opens with all of them expanded is a wall, not a
         * report. Every twisty is one click, and Expand all is one click for the
         * whole page. */
        boolean collapse = hasChildren && !expandAll
        out.append("<li class=\"node node-").append(Pc.html(node.kind)).append("\">")
        out.append("<div class=\"node-line\">")
        if (hasChildren) {
            out.append("<button class=\"twisty\" type=\"button\" aria-expanded=\"")
            out.append(collapse ? "false" : "true").append("\">")
            out.append(collapse ? "&#9656;" : "&#9662;").append("</button>")
        } else {
            out.append("<span class=\"twisty-spacer\"></span>")
        }
        out.append("<span class=\"node-label\">").append(Pc.html(Pc.orNa(node.label))).append("</span>")
        if (hasChildren) {
            /* A collapsed node that does not say how much it hides invites the
             * reader to assume it hides nothing. */
            out.append("<span class=\"node-count muted\">")
            out.append(String.valueOf(node.countDescendants())).append("</span>")
        }
        if (node.value != null) {
            out.append("<span class=\"node-value\">").append(valueHtml(node.value)).append("</span>")
        }
        if (node.id != null) {
            out.append("<span class=\"node-id mono\">id ").append(Pc.html(node.id)).append("</span>")
        }
        if (node.deepLink != null) {
            out.append("<a class=\"node-link\" href=\"").append(Pc.html(node.deepLink))
            out.append("\" target=\"_blank\" rel=\"noreferrer\">")
            out.append(Pc.html(node.linkLabel == null ? "open" : node.linkLabel)).append("</a>")
        } else if (node.linkNote != null) {
            out.append("<span class=\"node-nolink\" title=\"").append(Pc.html(node.linkNote))
            out.append("\">no link</span>")
        }
        if (!node.isReadable()) {
            out.append("<span class=\"state state-").append(Pc.html(node.state)).append("\">")
            out.append(Pc.html(stateLabel(node.state))).append("</span>")
        }
        out.append("</div>")
        Iterator<String> diagnosticsCursor = node.diagnostics.iterator()
        while (diagnosticsCursor.hasNext()) {
            String entry = diagnosticsCursor.next()
            out.append("<div class=\"node-diag\">").append(Pc.html(entry)).append("</div>")
        }
        Iterator<String> notesCursor = node.notes.iterator()
        while (notesCursor.hasNext()) {
            String entry = notesCursor.next()
            out.append("<div class=\"node-note\">").append(Pc.html(entry)).append("</div>")
        }
        if (hasChildren) {
            out.append("<ul class=\"tree").append(collapse ? " hidden" : "").append("\">")
            Iterator<Nd> childCursor = node.children.iterator()
            while (childCursor.hasNext()) {
                Nd child = childCursor.next()
                out.append(treeNode(child, expandAll, level + 1))
            }
            out.append("</ul>")
        }
        out.append("</li>")
        return out.toString()
    }

    /* A configuration value is whatever an administrator or another app put there.
     * The Scalpel scheme merger, for example, writes its whole provenance record
     * into a scheme description, participant id list included: several thousand
     * characters with no space in them. Rendered raw that has no break opportunity
     * and runs straight out of the card, taking the layout with it.
     *
     * Long values are therefore clamped into a details element. Nothing is dropped
     * - the full text is one click away and is in the JSON and the CSV either way -
     * but the page stays readable. Truncating without saying so would be the other,
     * worse answer. */
    static final int VALUE_CLAMP = 200

    /* A section heading is a heading. Its value is the scheme description, which on a
     * scheme maintained by a tool is a fingerprint blob thousands of characters long,
     * and two hundred of those pushed the table another line down the page before the
     * reader had seen a single row. The rest is one click away, unchanged. */
    static final int SECTION_VALUE_CLAMP = 120

    static String valueHtml(Object value) {
        return valueHtml(value, VALUE_CLAMP)
    }

    static String valueHtml(Object value, int clamp) {
        String text = Pc.text(value)
        if (text == null) {
            return ""
        }
        if (text.length() <= clamp) {
            return Pc.html(text)
        }
        StringBuilder out = new StringBuilder()
        out.append("<details class=\"long\"><summary>")
        out.append("<span class=\"clamped\">").append(Pc.html(text.substring(0, clamp)))
        out.append("&#8230;</span>")
        out.append("<span class=\"more\">show all (").append(String.valueOf(text.length()))
        out.append(" characters)</span></summary>")
        out.append("<div class=\"long-body\">").append(Pc.html(text)).append("</div>")
        out.append("</details>")
        return out.toString()
    }

    /* The export log mark of one row. Rendered empty and hidden when the project is
     * not in the log, so the bulk export can fill it in after it wrote the page. */
    static String logMark(String label, String detail) {
        StringBuilder out = new StringBuilder()
        out.append("<span class=\"log-mark").append(label == null ? " hidden" : "").append("\"")
        if (detail != null) {
            out.append(" title=\"").append(Pc.html(detail)).append("\"")
        }
        out.append(">").append(label == null ? "" : Pc.html(label)).append("</span>")
        return out.toString()
    }

    static String html(Report report, Map<String, Object> activeParams, boolean expandAll) {
        StringBuilder out = new StringBuilder()
        out.append("<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n")
        out.append("<meta charset=\"UTF-8\">\n")
        out.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n")
        out.append("<title>").append(Pc.SUBJECT_TITLE).append(" configuration - ")
        out.append(Pc.html(report.subjectKey())).append("</title>\n")
        out.append(style())
        out.append("</head>\n<body>\n<div class=\"page\">\n")
        out.append(header(report))
        out.append(instanceCard(report))
        out.append(summaryCards(report))
        out.append(toolbar(activeParams, expandAll))
        out.append(exportCardFor(report, activeParams))
        out.append(diagnosticsCard(report))
        out.append(notesCard(report))
        Iterator<Nd> nodeCursor = report.sections.iterator()
        while (nodeCursor.hasNext()) {
            Nd node = nodeCursor.next()
            out.append(section(node, expandAll))
        }
        out.append(footer(report))
        out.append("</div>\n").append(script()).append("</body>\n</html>\n")
        return out.toString()
    }

    private static String header(Report report) {
        StringBuilder out = new StringBuilder()
        out.append("<div class=\"page-header\"><div>")
        out.append("<h1 class=\"page-title\">").append(Pc.html(Pc.orNa(report.subjectName())))
        out.append(" <span class=\"muted\">(").append(Pc.html(Pc.orNa(report.subjectKey()))).append(")</span></h1>")
        out.append("<div class=\"page-subtitle\">Complete configuration of this ").append(Pc.SUBJECT).append(". ")
        out.append("Every item is expanded to its own configuration and linked to the screen where it is maintained.")
        out.append("</div></div></div>\n")
        return out.toString()
    }

    private static String instanceCard(Report report) {
        StringBuilder out = new StringBuilder()
        out.append("<div class=\"instance\">")
        out.append("<div><strong>Instance</strong> ").append(Pc.html(Pc.orNa(report.instanceTitle))).append("</div>")
        /* The base URL is what identifies the instance once the report has left it.
         * An exported page or a printed PDF that names a title and a version but not
         * the address describes some instance of the product, not this one. */
        String baseUrl = Pc.text(report.instanceBaseUrl)
        out.append("<div><strong>Address</strong> ")
        if (baseUrl == null) {
            out.append("<span class=\"state state-unreadable\">could not be read</span>")
        } else {
            out.append("<a href=\"").append(Pc.html(baseUrl))
            out.append("\" target=\"_blank\" rel=\"noreferrer\">").append(Pc.html(baseUrl)).append("</a>")
        }
        out.append("</div>")
        out.append(productVersion(report))
        out.append("<div><strong>Report</strong> v").append(Pc.html(report.version)).append("</div>")
        out.append("<div><strong>Generated</strong> ").append(Pc.html(report.generatedAt)).append("</div>")
        out.append("<div><strong>Runtime</strong> ").append(Pc.html(String.valueOf(report.executionMs))).append(" ms</div>")
        out.append("</div>\n")
        return out.toString()
    }

    private static String toolbar(Map<String, Object> activeParams, boolean expandAll) {
        StringBuilder out = new StringBuilder()
        out.append("<div class=\"actions\">")
        /* Expanding and collapsing happens in the page. The link below is the
         * bookmarkable variant of the same thing, for a URL that should open fully
         * expanded for somebody else. */
        out.append("<button class=\"button\" type=\"button\" onclick=\"expandAll(true)\">Expand all</button>")
        out.append("<button class=\"button\" type=\"button\" onclick=\"expandAll(false)\">Collapse all</button>")
        out.append("<button id=\"viewTree\" class=\"button on\" type=\"button\" onclick=\"setView('tree')\">Tree</button>")
        out.append("<button id=\"viewTable\" class=\"button\" type=\"button\" onclick=\"setView('table')\">Table</button>")
        /* There is deliberately no button that turns depth=full ON. It used to be
         * one click away, and one click was enough to pin "everything expanded"
         * into the URL, into a bookmark, and into every later visit - at which
         * point the collapsed default is simply never seen again. Expanding is a
         * thing you do to the page in front of you, not a setting you carry around,
         * so Expand all above does it and leaves the URL alone. The parameter still
         * exists for a link somebody hands to somebody else, and when it is active
         * the way back out of it is right here. The same holds for every other
         * parameter an endpoint adds through modeButtons. */
        if (expandAll) {
            out.append(button(Pc.link(activeParams, [depth: null]),
                "Leave always-expanded mode", true))
        }
        out.append(modeButtons(activeParams))
        out.append(button(Pc.link(activeParams, [format: "json"]), "JSON", false))
        out.append(button(Pc.link(activeParams, [format: "csv"]), "CSV", false))
        out.append(button(Pc.link([:], [:]), "Pick another " + Pc.SUBJECT, false))
        out.append("</div>\n")
        return out.toString()
    }

    private static String section(Nd node, boolean expandAll) {
        StringBuilder out = new StringBuilder()
        boolean open = expandAll
        out.append("<div class=\"section\">")
        out.append("<div class=\"section-head\" role=\"button\" tabindex=\"0\" aria-expanded=\"")
        out.append(open ? "true" : "false").append("\">")
        out.append("<button class=\"twisty section-twisty\" type=\"button\" tabindex=\"-1\">")
        out.append(open ? "&#9662;" : "&#9656;").append("</button>")
        out.append("<h2 class=\"section-title\">").append(Pc.html(Pc.orNa(node.label))).append("</h2>")
        if (!node.children.isEmpty()) {
            /* The section counts itself, the way the headline figure and the exported
             * page do. Counting only the descendants made every section header one
             * short of what the page above it claimed: on a real project the fourteen
             * headers added up to 11 657 while the headline said 11 671, and the same
             * section then showed a different number in Confluence than in the report
             * it came from. Inside the tree the count on an inner node stays the number
             * of things it hides, which is what a reader of a collapsed node asks. */
            out.append("<span class=\"section-count muted\">")
            out.append(String.valueOf(1 + node.countDescendants())).append(" items</span>")
        }
        /* A section that could not be read says so on its header, where it stays
         * visible while the section is closed. Behind the fold, a failed read turns
         * into something the reader has to go looking for. */
        if (!node.isReadable()) {
            out.append("<span class=\"state state-").append(Pc.html(node.state)).append("\">")
            out.append(Pc.html(stateLabel(node.state))).append("</span>")
        } else if (node.children.isEmpty()) {
            out.append("<span class=\"muted empty\">nothing configured</span>")
        }
        if (node.deepLink != null) {
            out.append("<a class=\"jump\" href=\"").append(Pc.html(node.deepLink))
            out.append("\" target=\"_blank\" rel=\"noreferrer\">")
            out.append(Pc.html(node.linkLabel == null ? "open in " + Pc.PRODUCT : node.linkLabel)).append("</a>")
        }
        out.append("</div>")

        out.append("<div class=\"section-body").append(open ? "" : " hidden").append("\">")
        if (node.value != null) {
            out.append("<div class=\"section-value\">")
            out.append(valueHtml(node.value, SECTION_VALUE_CLAMP)).append("</div>")
        }
        if (node.linkNote != null) {
            out.append("<div class=\"linknote\">").append(Pc.html(node.linkNote)).append("</div>")
        }
        out.append(sectionNotes(node))
        if (node.children.isEmpty()) {
            if (node.isReadable()) {
                out.append("<div class=\"muted empty\">Nothing configured here.</div>")
            }
        } else {
            out.append("<ul class=\"tree view-tree\">")
            Iterator<Nd> childCursor = node.children.iterator()
            while (childCursor.hasNext()) {
                Nd child = childCursor.next()
                out.append(treeNode(child, expandAll, 1))
            }
            out.append("</ul>")
            out.append(sectionTable(node, expandAll))
        }
        out.append("</div>")
        out.append("</div>\n")
        return out.toString()
    }

    /* One table over one set of like records. members are the records; everything
     * below each of them becomes columns, not a longer string in one cell. */
    private static String subTable(List<Nd> members, String ownerKind) {
        List<Nd> rows = new ArrayList<Nd>()
        List<List<Nd>> chains = new ArrayList<List<Nd>>()
        Iterator<Nd> membersCursor = members.iterator()
        while (membersCursor.hasNext()) {
            Nd member = membersCursor.next()
            collectRows(member, new ArrayList<Nd>(), chains, rows)
        }
        if (rows.isEmpty()) {
            return ""
        }
        int depth = 0
        Iterator<List<Nd>> chainCursor = chains.iterator()
        while (chainCursor.hasNext()) {
            List<Nd> chain = chainCursor.next()
            if (chain.size() > depth) {
                depth = chain.size()
            }
        }
        StringBuilder out = new StringBuilder()
        /* No heading of its own. The caller printed the name of the group this table
         * belongs to, once, and repeating it here would be the third place the same
         * word appears. */
        out.append("<table class=\"flat\"><thead><tr>")
        for (int level = 0; level < depth; level++) {
            out.append("<th class=\"col-level\">")
            out.append(Pc.html(levelHeader(chains, level, ownerKind))).append("</th>")
        }
        /* A column that is empty on every row says nothing and reads like a
         * measurement, so State and the link column appear only when some row in
         * this table has something to put there. */
        boolean anyState = false
        boolean anyLink = false
        Iterator<Nd> rowsCursor = rows.iterator()
        while (rowsCursor.hasNext()) {
            Nd row = rowsCursor.next()
            anyState = anyState || !row.isReadable()
            anyLink = anyLink || row.deepLink != null || row.linkNote != null
        }
        out.append("<th class=\"col-value\">Value</th>")
        if (anyState) {
            out.append("<th class=\"col-state\">State</th>")
        }
        if (anyLink) {
            out.append("<th class=\"col-link\">In ").append(Pc.PRODUCT).append("</th>")
        }
        out.append("</tr></thead><tbody>")
        for (int i = 0; i < rows.size(); i++) {
            Nd row = rows.get(i)
            List<Nd> chain = chains.get(i)
            out.append("<tr>")
            for (int level = 0; level < depth; level++) {
                out.append("<td class=\"col-level\">")
                if (chain.size() > level) {
                    /* Written out on every row on purpose. A repeated ancestor down a
                     * column is what a sort, a filter and a pivot consume; the same
                     * repetition inside one text cell was the defect. An empty cell
                     * here means the level does not apply to this record, not that
                     * something was not read - the State column is what says that. */
                    out.append(Pc.html(Pc.orNa(chain.get(level).label)))
                }
                out.append("</td>")
            }
            /* A failed read records its reason as a diagnostic rather than a value,
             * and the tree prints it at the node. A table row that said only "could
             * not be read" would be poorer than the tree at the one point where it
             * matters most, so the reason takes the value cell when there is no
             * value. What is never allowed is a blank cell: blank cannot be told
             * apart from a value nobody managed to read, which is the distinction
             * this whole report rests on. */
            String cell = valueHtml(row.value)
            boolean diagnosed = cell.isEmpty() && !row.diagnostics.isEmpty()
            if (diagnosed) {
                cell = valueHtml(String.join("; ", row.diagnostics))
            }
            out.append("<td class=\"col-value\">")
            out.append(cell.isEmpty() ? Pc.html(Pc.NA) : cell).append(tableId(row))
            /* A value does not make the reason of a failed read any less true, and a
             * note belongs at its node, not only in the card at the top. */
            out.append(tableRemarks(row, !diagnosed)).append("</td>")
            if (anyState) {
                out.append("<td class=\"col-state\">").append(tableState(row).trim()).append("</td>")
            }
            if (anyLink) {
                out.append("<td class=\"col-link\">").append(tableLink(row).trim()).append("</td>")
            }
            out.append("</tr>")
        }
        out.append("</tbody></table>")
        return out.toString()
    }

    static String stateLabel(String state) {
        if (Pc.UNREADABLE.equals(state)) {
            return "could not be read"
        }
        if (Pc.ABSENT.equals(state)) {
            return "not configured"
        }
        if (Pc.TRUNCATED.equals(state)) {
            return "shortened"
        }
        if (Pc.REDACTED.equals(state)) {
            return "withheld"
        }
        return "read"
    }

    private static String footer(Report report) {
        return "<div class=\"footer muted\">" + Pc.SUBJECT_TITLE + " configuration report v" + Pc.html(report.version) +
            ". Read-only: producing this report changes nothing and contacts nothing outside this instance.</div>\n"
    }

    /* ---- what the shared renderer leaves to this product ---------------- */

    private static String exportCardFor(Report report, Map<String, Object> activeParams) {
        return exportCard(report)
    }

    private static String productVersion(Report report) {
        StringBuilder out = new StringBuilder()
        out.append("<div><strong>Jira</strong> ").append(Pc.html(Pc.orNa(report.jiraVersion)))
        if (Pc.text(report.jiraBuild) != null) {
            out.append(" (build ").append(Pc.html(report.jiraBuild)).append(")")
        }
        return out.append("</div>").toString()
    }

    /* The Jira report has no parameter beyond depth that a link can pin. */
    private static String modeButtons(Map<String, Object> activeParams) {
        return ""
    }

    /* Section notes are collected into the notes card at the top of the Jira
     * report; nothing extra goes under a section heading. */
    private static String sectionNotes(Nd node) {
        return ""
    }

    /* ---- HTML ----------------------------------------------------------- */

    /* The picker. Rendered by the same endpoint when no project was named, so the
     * administrator never has to know a project key by heart. */
    static String picker(Report shell, List<Map<String, String>> projects, String selfPath) {
        StringBuilder out = new StringBuilder()
        out.append("<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n<meta charset=\"UTF-8\">\n")
        out.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n")
        out.append("<title>Project configuration</title>\n").append(style())
        out.append("</head>\n<body>\n<div class=\"page\">\n")
        out.append("<div class=\"page-header\"><div>")
        out.append("<h1 class=\"page-title\">Project configuration</h1>")
        out.append("<div class=\"page-subtitle\">Pick a project. The report expands every configuration ")
        out.append("item of that project and links each one to the screen where it is maintained.</div>")
        out.append("</div></div>\n")
        out.append(instanceCard(shell))
        out.append(projectPicker(projects, selfPath))
        if (!projects.isEmpty()) {
            out.append(bulkExportCard())
        }
        if (!shell.globalDiagnostics.isEmpty()) {
            out.append("<div class=\"diag diag-warn\"><strong>Some reads were suppressed.</strong><ul>")
            Iterator<String> entryCursor = shell.globalDiagnostics.iterator()
            while (entryCursor.hasNext()) {
                String entry = entryCursor.next()
                out.append("<li>").append(Pc.html(entry)).append("</li>")
            }
            out.append("</ul></div>\n")
        }
        out.append("</div>\n").append(pickerScript()).append("</body>\n</html>\n")
        return out.toString()
    }

    /* Every project is in the page and visible. The list scrolls inside its own box
     * (.project-list) and the search narrows it, which is instant because nothing
     * is fetched per keystroke. There used to be a cap of forty visible rows; on an
     * instance with a hundred projects it hid the rest behind the search field, and
     * an administrator who cannot see every project cannot pick from all of them.
     * The Confluence endpoint dropped the same cap for the same reason. */
    static String projectPicker(List<Map<String, String>> projects, String selfPath) {
        StringBuilder out = new StringBuilder()
        out.append("<div class=\"export-card\">")
        out.append("<div class=\"export-title\">Choose a project</div>")
        out.append("<div class=\"export-grid\">")
        out.append("<label class=\"export-field\">Search by key or name")
        out.append("<input id=\"projectQuery\" class=\"wide\" type=\"search\" autocomplete=\"off\" ")
        out.append("placeholder=\"Type a project key or part of a name...\" ")
        out.append("oninput=\"filterProjects()\" onkeydown=\"pickFirstProject(event)\"></label>")
        out.append("<div class=\"export-chosen\" id=\"projectCount\">")
        out.append(Pc.html(countLine(projects.size(), projects.size())))
        out.append("</div></div>")

        /* The selection feeds the bulk export below the list. Selecting is all the
         * checkboxes do: nothing is read or written until that export is started. */
        out.append("<div class=\"bulk-select\">")
        out.append("<button class=\"button\" type=\"button\" onclick=\"selectShown('all')\">Select all shown</button>")
        out.append("<button class=\"button\" type=\"button\" onclick=\"selectShown('new')\">")
        out.append("Select shown, not yet exported</button>")
        out.append("<button class=\"button\" type=\"button\" onclick=\"selectShown('none')\">Clear selection</button>")
        out.append("<span class=\"bulk-count\" id=\"bulkCount\">0 selected</span>")
        int logged = 0
        Iterator<Map<String, String>> projectRowCursor = projects.iterator()
        while (projectRowCursor.hasNext()) {
            Map<String, String> project = projectRowCursor.next()
            if (project.get("logLabel") != null) {
                logged++
            }
        }
        out.append("<span class=\"bulk-count\" id=\"logNote\">")
        out.append(Pc.html(String.valueOf(logged) + " of " + String.valueOf(projects.size()) +
            " projects are in the export log."))
        out.append("</span>")
        out.append("<span class=\"bulk-count\" id=\"exportedNote\">")
        out.append("Pick an overview page in the export below to check the projects against its table.</span>")
        out.append("</div>")

        out.append("<div id=\"projectResults\" class=\"export-results project-list\">")
        Iterator<Map<String, String>> projectOptionCursor = projects.iterator()
        while (projectOptionCursor.hasNext()) {
            Map<String, String> project = projectOptionCursor.next()
            out.append(projectRow(project, selfPath))
        }
        out.append("</div>")
        out.append("<div id=\"projectEmpty\" class=\"export-empty hidden\">No project matches that search.</div>")

        out.append("<div class=\"export-note\">The report reads configuration only: no issue is counted ")
        out.append("and no search is run, so the run is harmless on a production instance.</div>")
        out.append("</div>\n")
        return out.toString()
    }

    /* One project in the picker. The row carries the title the single export
     * suggests for this project, computed here by the same Cx.title, so a bulk
     * export writes to exactly the page a single export of the project would update. */
    static String projectRow(Map<String, String> project, String selfPath) {
        String key = Pc.orNa(project.get("key"))
        String name = Pc.orNa(project.get("name"))
        String logLabel = project.get("logLabel")
        StringBuilder out = new StringBuilder()
        out.append("<div class=\"project-row").append(logLabel == null ? "" : " is-logged")
        out.append("\" data-key=\"").append(Pc.html(key))
        out.append("\" data-title=\"").append(Pc.html(Cx.title(key)))
        out.append("\" data-find=\"").append(Pc.html((key + " " + name).toLowerCase(Locale.ROOT))).append("\">")
        out.append("<input type=\"checkbox\" class=\"bulk-pick\" onchange=\"selectionChanged()\" aria-label=\"Select ")
        out.append(Pc.html(key)).append("\">")
        out.append("<a class=\"export-hit\" href=\"")
        out.append(Pc.html(selfPath)).append("?project=").append(Pc.html(Pc.urlQuery(key)))
        out.append("\"><strong>").append(Pc.html(key)).append("</strong> ")
        out.append(Pc.html(name)).append("</a>")
        out.append("<span class=\"bulk-marks\">")
        out.append(logMark(logLabel, project.get("logDetail")))
        out.append("<span class=\"bulk-mark hidden\" title=\"The picked overview table holds a row for this project.\">in overview</span>")
        out.append("</span>")
        out.append("</div>")
        return out.toString()
    }

    /* The bulk export: the same target, space and parent stages as the single
     * export on the report page, then one write per selected project, one after the
     * other. Each write is the single export's own request with the single export's
     * default title, so nothing here can write a page the single export would not. */
    static String bulkExportCard() {
        String actions = """            <div class="export-note">
                Each selected project is written as its own page, titled the way the single export
                suggests it: <strong>${Pc.html(Cx.DEFAULT_TITLE_PREFIX)}KEY</strong>. A page with that title
                is updated and its remarks are kept; otherwise it is created. The projects are exported one
                after the other, never in parallel, because every export updates the same overview table.
                Keep this tab open until the run has finished.
            </div>
            <label class="export-note"><input id="bulkMinimal" type="checkbox" onchange="exportTargetChanged()">
                <strong>Minimal report</strong>: write no page per project, only one row per selected project into the minimal
                table on the overview page, in one save. The generated columns are rewritten; every other column of
                that table (topics, Themengebiete) is kept.
            </label>
            <div class="export-grid">
                <button id="bulkRun" class="button" type="button" disabled onclick="startBulk()">Export selected (0)</button>
                <button id="bulkStop" class="button hidden" type="button" onclick="stopBulk()">Stop after the current project</button>
                <button id="bulkRetry" class="button hidden" type="button" onclick="retryBulk()">Retry failed</button>
                <button id="exportRebuild" class="button" type="button" disabled onclick="rebuildOverview()">Rebuild overview rows</button>
            </div>
"""
        return """<div class="export-card">
    <div class="export-title">Export selected projects to Confluence</div>
    <div class="export-note">
        Writes one Confluence page per selected project over a Jira application link, exactly as the
        export on a project's report does. The <strong>Remark</strong> column of an existing page is read
        back and carried over; if that read fails, that project is not written. A page that does not carry
        this export's marker is never overwritten. The selected parent keeps the overview table, one row
        per project. Nothing is read from Confluence until the button below is pressed.
    </div>
    <div class="export-grid">
        <button id="exportOpen" class="button" type="button" onclick="openExport()">Choose the Confluence target</button>
    </div>
${exportSettings(actions)}    <div id="exportStatus" class="export-status muted">Not written yet.</div>
    <div id="bulkProgress" class="bulk-progress hidden">
        <div class="bulk-track"><div id="bulkBar" class="bulk-fill"></div></div>
        <div id="bulkText" class="bulk-text"></div>
    </div>
    <ul id="bulkResults" class="bulk-results"></ul>
    <input id="exportSpace" type="hidden" value="">
    <input id="exportParent" type="hidden" value="">
</div>
"""
    }

    /* Rendered on the server for the first paint and recomputed in the browser on
     * every keystroke. The two must agree, so the wording lives here and the script
     * below mirrors it; the offline suite checks this one, which is the one a reader
     * without JavaScript ever sees. There is no "showing the first N" tail: every
     * matching row is visible. */
    static String countLine(int matching, int total) {
        if (matching == 0) {
            return "no match out of " + String.valueOf(total) + " projects"
        }
        if (matching == total) {
            return String.valueOf(total) + " projects"
        }
        return String.valueOf(matching) + " of " + String.valueOf(total) + " projects match"
    }

    /* The picker carries its own script rather than the report's: it has no tree to
     * fold and no export to stage, and shipping the whole thing here would mean two
     * pages sharing code only one of them can use. */
    private static String pickerScript() {
        return """<script>
function projectCountLine(matching, total) {
    if (matching === 0) { return 'no match out of ' + total + ' projects'; }
    if (matching === total) { return total + ' projects'; }
    return matching + ' of ' + total + ' projects match';
}

function filterProjects() {
    var query = (document.getElementById('projectQuery').value || '').trim().toLowerCase();
    var rows = document.querySelectorAll('#projectResults .project-row');
    var matching = 0;
    for (var i = 0; i < rows.length; i++) {
        var isHit = query === '' || rows[i].getAttribute('data-find').indexOf(query) >= 0;
        if (isHit) { matching++; }
        rows[i].classList.toggle('hidden', !isHit);
    }
    document.getElementById('projectCount').textContent = projectCountLine(matching, rows.length);
    document.getElementById('projectEmpty').classList.toggle('hidden', matching !== 0);
}

/* Enter opens the first hit. Typing a key you already know should not need the
   mouse for the last step. */
function pickFirstProject(event) {
    if (event.key !== 'Enter') { return; }
    event.preventDefault();
    var first = document.querySelector('#projectResults .project-row:not(.hidden) .export-hit');
    if (first) { window.location.href = first.getAttribute('href'); }
}

""" + exportStageScript() + """
/* ---- Bulk export ---------------------------------------------------------
   One write per selected project, strictly one after the other: every write also
   updates the same overview table, and two writes racing for it would refuse
   each other. Each write is the single export's own request: the report as JSON,
   the same target fields, and the title the row carries, which the server
   computed with the single export's own default. */
var bulkItems = null;
var bulkStopping = false;
var bulkFailed = [];
var bulkOverviewUrl = null;
var exportedTitles = Object.create(null);
var exportedSeq = 0;

function bulkRows() { return document.querySelectorAll('#projectResults .project-row'); }
function titleKey(space, title) { return String(space).toLowerCase() + '|' + String(title).toLowerCase(); }

/* "all" and "new" act on the rows the filter shows; "none" clears every row,
   shown or not, so a selection made under an earlier filter cannot linger unseen.
   "new" leaves out what the export log lists and what the picked overview lists. */
function selectShown(mode) {
    var rows = bulkRows();
    for (var i = 0; i < rows.length; i++) {
        var box = rows[i].querySelector('.bulk-pick');
        if (mode === 'none') { box.checked = false; continue; }
        if (rows[i].classList.contains('hidden')) { continue; }
        box.checked = mode === 'all' ||
            (!rows[i].classList.contains('is-exported') && !rows[i].classList.contains('is-logged'));
    }
    selectionChanged();
}
function selectedItems() {
    var rows = bulkRows();
    var items = [];
    for (var i = 0; i < rows.length; i++) {
        if (!rows[i].querySelector('.bulk-pick').checked) { continue; }
        items.push({ key: rows[i].getAttribute('data-key'), title: rows[i].getAttribute('data-title'), row: rows[i] });
    }
    return items;
}
function selectionChanged() {
    var count = selectedItems().length;
    el('bulkCount').textContent = count + ' selected';
    var run = el('bulkRun');
    run.textContent = 'Export selected (' + count + ')';
    run.disabled = bulkItems !== null || count === 0 || !el('exportSpace').value;
}

/* Marks come from the overview table of the picked parent page and from nothing
   else: a project is marked when that table holds a row for its default title.
   Without a picked overview nothing is marked, and a failed read says so rather
   than leaving every row looking unexported. */
function exportTargetChanged() {
    exportedSeq++;
    exportedTitles = Object.create(null);
    paintExported();
    var parentId = el('exportParent').value.trim();
    var spaceKey = el('exportSpace').value;
    if (parentId && spaceKey) {
        loadExported(parentId, spaceKey);
    } else {
        el('exportedNote').textContent = 'Pick an overview page in the export below to check the projects against its table.';
    }
    selectionChanged();
}
function loadExported(parentId, spaceKey) {
    var seq = exportedSeq;
    el('exportedNote').textContent = 'Reading the overview on page ' + parentId + '...';
    exportPost({ action: 'exported', mode: minimalOn() ? 'minimal' : 'full', applicationLinkId: el('exportTarget').value, spaceKey: spaceKey, parentPageId: parentId }).then(function (result) {
        if (seq !== exportedSeq) { return; }
        var body = result.body || {};
        if (!result.ok || body.ok !== true) {
            el('exportedNote').textContent = 'Already exported projects are NOT marked: ' +
                (body.error || 'the overview could not be read.');
            return;
        }
        var held = body.minimalKeys || [];
        for (var k = 0; k < held.length; k++) { exportedTitles['key:' + held[k]] = true; }
        var exports = body.exports || [];
        for (var i = 0; i < exports.length; i++) {
            exportedTitles[titleKey(exports[i].space || body.spaceKey, exports[i].title)] = true;
        }
        var marked = paintExported();
        el('exportedNote').textContent = marked + ' of ' + bulkRows().length + ' projects already have a row in the overview "' +
            (body.parentTitle || parentId) + '".';
    }).catch(function (error) {
        if (seq === exportedSeq) { el('exportedNote').textContent = 'Already exported projects are NOT marked: ' + error; }
    });
}
function paintExported() {
    var spaceKey = el('exportSpace').value;
    var rows = bulkRows();
    var marked = 0;
    for (var i = 0; i < rows.length; i++) {
        var hit = minimalOn() ? exportedTitles['key:' + rows[i].getAttribute('data-key')] === true
            : exportedTitles[titleKey(spaceKey, rows[i].getAttribute('data-title'))] === true;
        if (hit) { marked++; }
        markRow(rows[i], hit);
    }
    return marked;
}
/* The export log mark of a row, filled in from the entry the server wrote. */
function markLogged(row, label, detail) {
    var mark = row.querySelector('.log-mark');
    mark.textContent = label;
    mark.title = detail;
    mark.classList.remove('hidden');
    row.classList.add('is-logged');
    var rows = bulkRows();
    var logged = 0;
    for (var i = 0; i < rows.length; i++) { if (rows[i].classList.contains('is-logged')) { logged++; } }
    el('logNote').textContent = logged + ' of ' + rows.length + ' projects are in the export log.';
}
function markRow(row, exported) {
    row.classList.toggle('is-exported', exported);
    row.querySelector('.bulk-mark').classList.toggle('hidden', !exported);
}

/* What a minimal write answered, as one status line. */
function minimalOutcome(body) {
    var table = body.table || {};
    var warnings = body.warnings || [];
    var updated = table.state === 'updated';
    var text = updated
        ? 'Minimal table updated: ' + (body.keys || []).length + ' row(s) on "' + (body.parentTitle || body.parentPageId) + '".'
        : 'MINIMAL TABLE NOT CONFIRMED. ' + (table.reason || 'The table could not be read back.');
    if (body.parentAction === 'created') { text += ' The overview page was created by this run.'; }
    if (warnings.length > 0) { text += ' ' + warnings.join(' '); }
    return { tone: updated && warnings.length === 0 ? 'good' : 'warn', text: text, updated: updated };
}
function showMinimal(body) {
    var outcome = minimalOutcome(body);
    var status = say(outcome.tone, outcome.text);
    if (body.parentPageUrl) {
        var link = document.createElement('a');
        link.href = body.parentPageUrl;
        link.target = '_blank';
        link.rel = 'noopener';
        link.textContent = ' Open the overview';
        status.appendChild(link);
    }
    return outcome;
}
function minimalOn() { var box = el('bulkMinimal'); return !!(box && box.checked); }
/* The minimal report: one request, one save of the overview page, for every selected project. */
function runMinimal(items) {
    var parentId = el('exportParent').value.trim();
    var parentTitle = parentId ? '' : el('exportParentQuery').value.trim();
    if (!parentId && !parentTitle) { say('bad', 'Pick the overview page, or type the title of a new one: the minimal report writes only that page.'); return; }
    if (!window.confirm('Write ' + items.length + ' project(s) into the minimal table on "' + el('exportParentQuery').value.trim() +
            '" in space ' + el('exportSpace').value + '? The overview page is saved once; no other page is written.')) { return; }
    var keys = [];
    for (var i = 0; i < items.length; i++) { keys.push(items[i].key); }
    bulkItems = items;
    lockTarget(true);
    selectionChanged();
    say('muted', 'Writing ' + keys.length + ' row(s) into the minimal table...');
    exportPost({ action: 'minimal', applicationLinkId: el('exportTarget').value, spaceKey: el('exportSpace').value, parentPageId: parentId, parentTitle: parentTitle, keys: keys }).then(function (result) {
        bulkItems = null;
        lockTarget(false);
        var body = result.body || {};
        if (!result.ok || body.ok !== true) {
            say('bad', 'Nothing was written (' + result.status + '): ' + (body.error || 'unknown error'));
            selectionChanged();
            return;
        }
        adoptParent(body);
        var outcome = showMinimal(body);
        if (outcome.updated) {
            var written = body.keys || [];
            for (var j = 0; j < items.length; j++) {
                if (written.indexOf(items[j].key) >= 0) { exportedTitles['key:' + items[j].key] = true; markRow(items[j].row, true); }
            }
        }
        selectionChanged();
    }).catch(function (error) {
        bulkItems = null;
        lockTarget(false);
        selectionChanged();
        say('bad', 'The request failed, so whether the table changed is unknown: ' + error);
    });
}
function startBulk() {
    var items = selectedItems();
    var spaceKey = el('exportSpace').value;
    if (items.length === 0) { say('bad', 'Select at least one project first.'); return; }
    if (!spaceKey) { say('bad', 'Select a space first.'); return; }
    if (minimalOn()) { runMinimal(items); return; }
    var parentId = el('exportParent').value.trim();
    var parentTitle = el('exportParentQuery').value.trim();
    var where = parentId ? 'under the page "' + parentTitle + '" (id ' + parentId + ')'
        : (parentTitle ? 'under the page "' + parentTitle + '", created if it does not exist yet'
            : 'at the top level of the space, without an overview');
    if (!window.confirm('Export ' + items.length + ' project(s) to space ' + spaceKey + ', ' + where +
            '? Each one is written as its own page, one after the other.')) { return; }
    runBulk(items);
}
function runBulk(items) {
    bulkItems = items;
    bulkStopping = false;
    bulkFailed = [];
    var tally = { created: 0, updated: 0, warned: 0, failed: 0 };
    lockTarget(true);
    el('bulkResults').innerHTML = '';
    el('bulkProgress').classList.remove('hidden');
    el('bulkStop').disabled = false;
    el('bulkStop').classList.remove('hidden');
    el('bulkRetry').classList.add('hidden');
    selectionChanged();
    say('muted', 'Exporting ' + items.length + ' project(s). Keep this tab open.');
    var index = 0;
    function step() {
        if (bulkStopping || index >= items.length) { finishBulk(items, index, tally); return; }
        var item = items[index];
        showProgress(index, items.length, item.key, tally);
        exportOne(item).then(function (outcome) {
            index++;
            record(item, outcome, tally);
            step();
        });
    }
    step();
}

/* Never rejects: every way a write can end is an outcome in the list. A report
   that could not be read means nothing was sent; a write request that failed in
   transit means the page may or may not have changed, and it says so. */
function exportOne(item) {
    var reportUrl = window.location.pathname + '?project=' + encodeURIComponent(item.key) + '&format=json';
    return fetch(reportUrl, { credentials: 'same-origin', headers: { 'Accept': 'application/json' } }).then(function (response) {
        if (!response.ok) { throw new Error('HTTP ' + response.status); }
        return response.json();
    }).then(function (payload) {
        payload.applicationLinkId = el('exportTarget').value;
        payload.spaceKey = el('exportSpace').value;
        payload.parentPageId = el('exportParent').value.trim();
        payload.parentTitle = payload.parentPageId ? '' : el('exportParentQuery').value.trim();
        payload.title = item.title;
        return exportPost(payload).then(function (result) {
            return writeOutcome(item, result);
        }, function (error) {
            return { state: 'failed', reason: 'The write request failed, so whether the page changed is unknown: ' + error };
        });
    }, function (error) {
        return { state: 'failed', reason: 'The report could not be read, so nothing was sent: ' + error };
    });
}
function writeOutcome(item, result) {
    var body = result.body || {};
    if (!result.ok || body.ok !== true) {
        return { state: 'failed', reason: 'Nothing was written (' + result.status + '): ' + (body.error || 'unknown error') };
    }
    adoptParent(body);
    if (body.parentPageUrl) { bulkOverviewUrl = body.parentPageUrl; }
    var notes = [];
    if (body.parentApplied === 'false') {
        notes.push('PARENT NOT APPLIED. ' + (body.parentAppliedReason || 'The page was not moved under the parent page.'));
    } else if (body.parentApplied === 'unknown') {
        notes.push('PARENT NOT CONFIRMED. ' + (body.parentAppliedReason || 'The position could not be read back.'));
    }
    var exportLog = body.exportLog || {};
    if (exportLog.state === 'recorded') {
        markLogged(item.row, exportLog.label, exportLog.detail);
    } else {
        notes.push('EXPORT LOG NOT UPDATED. ' + (exportLog.reason || 'The server did not report it.'));
    }
    var overview = body.overview || { state: 'skipped' };
    if (overview.state === 'updated') {
        exportedTitles[titleKey(body.spaceKey, body.title)] = true;
        markRow(item.row, true);
    } else if (overview.state === 'failed' || overview.state === 'unknown') {
        notes.push('DETAIL PAGE WRITTEN; OVERVIEW ' + (overview.state === 'failed' ? 'FAILED. ' : 'NOT CONFIRMED. ') +
            (overview.reason || ''));
    }
    return { state: notes.length > 0 ? 'warn' : 'ok', action: body.action, reason: notes.join(' '), pageUrl: body.pageUrl };
}

/* A parent typed by title is found or created by the first write. Every later
   write in the run then names it by its id, so the run cannot create a second
   parent of the same title. */
function adoptParent(body) {
    if (el('exportParent').value || !body.parentPageId) { return; }
    el('exportParent').value = body.parentPageId;
    if (body.parentTitle) { el('exportParentQuery').value = body.parentTitle; }
    el('exportParentChosen').textContent = 'Parent page: ' + (body.parentTitle || '') + ' (id ' + body.parentPageId +
        (body.parentAction === 'created' ? ', created by this run)' : ')');
}
function record(item, outcome, tally) {
    if (outcome.state === 'failed') {
        tally.failed++;
        bulkFailed.push(item);
    } else {
        if (outcome.action === 'created') { tally.created++; } else { tally.updated++; }
        if (outcome.state === 'warn') { tally.warned++; }
    }
    if (outcome.state === 'ok') { return; }
    var line = document.createElement('li');
    line.className = outcome.state === 'failed' ? 'bad' : 'warn';
    line.textContent = item.key + ': ' + outcome.reason;
    if (outcome.pageUrl) {
        var link = document.createElement('a');
        link.href = outcome.pageUrl;
        link.target = '_blank';
        link.rel = 'noopener';
        link.textContent = ' Open the page';
        line.appendChild(link);
    }
    el('bulkResults').appendChild(line);
}
function tallyText(tally) {
    return tally.created + ' created, ' + tally.updated + ' updated, ' + tally.warned + ' with a warning, ' +
        tally.failed + ' failed.';
}
function showProgress(done, total, key, tally) {
    el('bulkBar').style.width = (total === 0 ? 0 : Math.round(done * 100 / total)) + '%';
    el('bulkText').textContent = (key ? 'Exporting ' + (done + 1) + ' of ' + total + ': ' + key + '. '
        : done + ' of ' + total + ' handled. ') + tallyText(tally);
}
function finishBulk(items, reached, tally) {
    var stopped = reached < items.length;
    bulkItems = null;
    lockTarget(false);
    el('bulkStop').classList.add('hidden');
    showProgress(reached, items.length, null, tally);
    el('bulkRetry').textContent = 'Retry failed (' + bulkFailed.length + ')';
    el('bulkRetry').classList.toggle('hidden', bulkFailed.length === 0);
    var tone = tally.failed > 0 ? 'bad' : (tally.warned > 0 || stopped ? 'warn' : 'good');
    var text = (stopped ? 'Stopped after ' + reached + ' of ' + items.length + ' project(s); the rest was not touched. '
        : 'Finished ' + items.length + ' project(s). ') + tallyText(tally);
    if (tally.failed > 0) {
        text += ' The failed ones are listed below. Retrying them is safe: an existing page is updated, not duplicated.';
    }
    var status = say(tone, text);
    if (bulkOverviewUrl) {
        var indexLink = document.createElement('a');
        indexLink.href = bulkOverviewUrl;
        indexLink.target = '_blank';
        indexLink.rel = 'noopener';
        indexLink.textContent = ' Open the overview';
        status.appendChild(indexLink);
    }
    selectionChanged();
}
function stopBulk() {
    bulkStopping = true;
    el('bulkStop').disabled = true;
    say('muted', 'Stopping after the current project...');
}
function retryBulk() {
    var items = bulkFailed.slice();
    if (items.length > 0) { runBulk(items); }
}
/* The target cannot move under a running export: every write of one run goes
   to the same space and the same overview. The fields are disabled, and the hit
   lists are emptied along with any parent search still pending, because a hit
   left on screen could still be clicked and move the rest of the run. */
function lockTarget(locked) {
    var ids = ['exportTarget', 'exportSpaceQuery', 'exportParentQuery'];
    for (var i = 0; i < ids.length; i++) { el(ids[i]).disabled = locked; }
    if (el('bulkMinimal')) { el('bulkMinimal').disabled = locked; }
    el('exportRebuild').disabled = locked || !el('exportParent').value;
    if (!locked) { return; }
    if (exportPageTimer) { window.clearTimeout(exportPageTimer); }
    exportPageSeq++;
    el('exportSpaceResults').innerHTML = '';
    el('exportParentResults').innerHTML = '';
}
window.addEventListener('beforeunload', function (event) {
    if (bulkItems === null) { return; }
    event.preventDefault();
    event.returnValue = '';
});
</script>
"""
    }

    /* The export is staged behind its own button on purpose. Rendering the report
     * contacts nothing; the click is what lists the application links, choosing a
     * target loads that target's spaces, choosing a space opens the parent search,
     * and only then can a page be written. Each stage is one POST to this same
     * endpoint. Nothing leaves this instance until the button is pressed. */
    /* What the export log says about this project, above the export form. */
    static String lastExportLine(Report report) {
        if (report.lastExport != null) {
            return "Last export: " + ExportLog.detail(report.lastExport)
        }
        if (report.lastExportProblem != null) {
            return "The export log could not be read, so an earlier export is not shown: " + report.lastExportProblem
        }
        return "This project is not in the export log of this instance yet."
    }

    static String exportCard(Report report) {
        String payload = Pc.html(JsonOutput.toJson(report.toMap()))
        String lastLine = Pc.html(lastExportLine(report))
        String defaultTitle = Pc.html(Cx.title(report.projectKey))
        String actions = """            <label class="export-note"><input id="exportMinimal" type="checkbox" onchange="exportModeChanged()">
                <strong>Minimal report</strong>: write no page, only this project's row into the minimal table on the
                selected overview page. The generated columns are rewritten; every other column of that table
                (topics, Themengebiete) is kept.
            </label>
            <div class="export-grid">
                <label class="export-field">Page title
                    <input id="exportTitle" class="wide" type="text" value="${defaultTitle}">
                </label>
                <button id="exportRun" class="button" type="button" onclick="exportToConfluence()">Generate Confluence Page</button>
                <button id="exportRebuild" class="button" type="button" disabled onclick="rebuildOverview()">Rebuild overview rows</button>
            </div>
"""
        return """<div class="export-card">
    <div class="export-title">Export to Confluence</div>
    <div class="export-note">
        Writes this configuration report into a Confluence page over a Jira application link and updates
        that same page on every later run. The <strong>Remark</strong> column stays untouched: it is read
        back from the existing page and carried over verbatim. If that read fails, nothing is written at
        all. A remark whose configuration item has disappeared is kept in a second table rather than
        dropped. A page that does not carry this export's marker is never overwritten. Nothing is read
        from Confluence until the button below is pressed.
        The selected parent keeps an overview table: an existing export name updates its row,
        and a new export adds a row with section links. Without a parent, only the detail page is written.
    </div>
    <div class="export-note" id="exportLastLine">${lastLine}</div>
    <div class="export-grid">
        <button id="exportOpen" class="button" type="button" onclick="openExport()">Export to Confluence</button>
    </div>
${exportSettings(actions)}    <div id="exportStatus" class="export-status muted">Not written yet.</div>
    <input id="exportPayload" type="hidden" value="${payload}">
    <input id="exportSpace" type="hidden" value="">
    <input id="exportParent" type="hidden" value="">
</div>
"""
    }

    /* The target, space and parent stages of the export form. The report page and
     * the project picker show the same stages; only the row of buttons at the end
     * differs, so it is passed in. */
    static String exportSettings(String actions) {
        return """    <div id="exportSettings" class="export-settings hidden">
        <div class="export-grid">
            <label class="export-field">Target Confluence
                <select id="exportTarget" onchange="targetChosen()"></select>
            </label>
            <div class="export-chosen" id="exportTargetNote">Reading the application links...</div>
        </div>
        <div id="exportSpaceStage" class="export-stage hidden">
            <div class="export-grid">
                <label class="export-field">Space - search by name or key
                    <input id="exportSpaceQuery" class="wide" type="search" autocomplete="off"
                           placeholder="Type at least ${Cx.MIN_SEARCH_CHARS} characters..." oninput="searchSpaces()"
                           onkeydown="pickFirstHit(event, 'exportSpaceResults')">
                </label>
                <div class="export-chosen" id="exportSpaceChosen">No space selected.</div>
            </div>
            <div id="exportSpaceResults" class="export-results"></div>
        </div>
        <div id="exportPageStage" class="export-stage hidden">
            <div class="export-grid">
                <label class="export-field">Parent page / overview - search by title (optional)
                    <input id="exportParentQuery" class="wide" type="search" autocomplete="off"
                           placeholder="Type at least ${Cx.MIN_SEARCH_CHARS} characters..." oninput="parentTyped()"
                           onkeydown="pickFirstHit(event, 'exportParentResults')">
                </label>
                <div class="export-chosen" id="exportParentChosen">No parent page: the page is created at the top level of the space.</div>
            </div>
            <div id="exportParentResults" class="export-results"></div>
""" + actions + """        </div>
    </div>
"""
    }

    private static String style() {
        return """<style>
:root {
    --page-bg: #f7f8f9;
    --surface: #ffffff;
    --surface-subtle: #f7f8f9;
    --text: #172b4d;
    --text-subtle: #626f86;
    --border: #dcdfe4;
    --border-subtle: #ebecf0;
    --blue: #0c66e4;
    --blue-soft: #e9f2ff;
    --green: #216e4e;
    --yellow: #7f5f01;
    --yellow-soft: #fff7d6;
    --yellow-border: #f5cd47;
    --red: #ae2e24;
    --red-soft: #ffeceb;
    --red-border: #ffd5d2;
    --purple-border: #b8acf6;
    --shadow: 0 1px 2px rgba(9, 30, 66, .08), 0 1px 3px rgba(9, 30, 66, .06);
}
* { box-sizing: border-box; }
body {
    margin: 0;
    background: var(--page-bg);
    color: var(--text);
    font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, Helvetica, Arial, sans-serif;
    font-size: 14px;
    line-height: 1.45;
}
.page { max-width: 1580px; margin: 0 auto; padding: 28px 32px 40px; }
.mono { font-family: ui-monospace, SFMono-Regular, "SF Mono", Menlo, Consolas, monospace; font-size: 12px; }
.muted { color: var(--text-subtle); }
.hidden { display: none !important; }
.page-header { display: flex; justify-content: space-between; align-items: flex-start; gap: 24px; margin-bottom: 20px; }
.page-title { margin: 0 0 4px; font-size: 22px; font-weight: 600; letter-spacing: -.01em; }
.page-subtitle { color: var(--text-subtle); font-size: 13px; max-width: 900px; }
.instance {
    background: var(--surface); border: 1px solid var(--border); border-radius: 6px;
    padding: 10px 14px; margin: 12px 0 20px; box-shadow: var(--shadow);
    display: flex; flex-wrap: wrap; gap: 6px 28px;
}
.instance div { font-size: 13px; }
.instance strong { font-weight: 600; }
.actions { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 18px; }
.button {
    display: inline-block; padding: 6px 12px; border-radius: 4px; border: 1px solid var(--border);
    background: var(--surface); color: var(--text); text-decoration: none; font-size: 13px; font-weight: 500;
    cursor: pointer;
}
.button:hover { background: var(--surface-subtle); }
.button.on { background: var(--blue-soft); border-color: var(--blue); color: var(--blue); }
.summary-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(150px, 1fr)); gap: 12px; margin-bottom: 16px; }
.summary-card { background: var(--surface); border: 1px solid var(--border); border-radius: 6px; padding: 14px 16px; box-shadow: var(--shadow); }
.summary-value { font-size: 24px; font-weight: 600; letter-spacing: -.02em; }
.summary-label { color: var(--text-subtle); font-size: 12px; margin-top: 2px; }
.diag { border-radius: 6px; padding: 12px 16px; margin-bottom: 16px; font-size: 13px;
    background: var(--blue-soft); border: 1px solid var(--purple-border); }
.diag-warn { background: var(--yellow-soft); border-color: var(--yellow-border); }
.diag ul { margin: 8px 0 0; padding-left: 20px; }
.diag li { margin: 2px 0; }
.export-card { background: var(--surface); border: 1px solid var(--border); border-radius: 6px;
    padding: 14px 18px; margin-bottom: 18px; box-shadow: var(--shadow); }
.export-grid { display: flex; flex-wrap: wrap; gap: 12px; align-items: flex-end; }
.export-field { display: flex; flex-direction: column; gap: 4px; color: var(--text-subtle);
    font-size: 11px; font-weight: 700; text-transform: uppercase; letter-spacing: .035em; }
.export-field select { height: 34px; padding: 0 10px; border: 1px solid var(--border);
    border-radius: 4px; min-width: 340px; font-size: 13px; color: var(--text); background: var(--surface); }
.export-note { color: var(--text-subtle); font-size: 13px; max-width: 1080px; margin-top: 10px; }
.section { background: var(--surface); border: 1px solid var(--border); border-radius: 6px;
    padding: 14px 18px 16px; margin-bottom: 16px; box-shadow: var(--shadow); }
.section-head { display: flex; align-items: baseline; gap: 12px; }
.section-title { margin: 0; font-size: 16px; font-weight: 600; }
.section-value { color: var(--text-subtle); font-size: 13px; margin-top: 2px; }
.jump, .node-link { font-size: 12px; color: var(--blue); text-decoration: none; }
.jump:hover, .node-link:hover { text-decoration: underline; }
.linknote { color: var(--text-subtle); font-size: 12px; margin-top: 4px; font-style: italic; }
.empty { font-size: 13px; margin-top: 8px; }
ul.tree { list-style: none; margin: 8px 0 0; padding-left: 0; }
ul.tree ul.tree { margin: 0; padding-left: 20px; border-left: 1px solid var(--border-subtle); }
.node-line { display: flex; align-items: baseline; gap: 8px; padding: 2px 0; flex-wrap: wrap; }
.node-label { font-weight: 500; }
.node-value { color: var(--text-subtle); font-size: 13px; }
.node-id { color: var(--text-subtle); }
.node-nolink { font-size: 12px; color: var(--yellow); border-bottom: 1px dotted var(--yellow); cursor: help; }
.node-diag { font-size: 12px; color: var(--red); background: var(--red-soft);
    border: 1px solid var(--red-border); border-radius: 4px; padding: 2px 8px; margin: 2px 0 2px 22px; }
.node-note { font-size: 12px; color: var(--text-subtle); background: var(--surface-subtle);
    border: 1px solid var(--border-subtle); border-radius: 4px; padding: 2px 8px; margin: 2px 0 2px 22px; }
.state { font-size: 11px; font-weight: 700; text-transform: uppercase; letter-spacing: .03em; }
.state-unreadable { color: var(--red); }
.state-absent { color: var(--text-subtle); }
.state-truncated { color: var(--yellow); }
.twisty { border: 0; background: transparent; cursor: pointer; color: var(--text-subtle);
    font-size: 12px; padding: 0; width: 14px; }
.twisty-spacer { display: inline-block; width: 14px; }
.footer { font-size: 12px; margin-top: 24px; }
.section-count { font-size: 12px; }
.node-count { font-size: 11px; color: var(--text-subtle); background: var(--surface-subtle);
    border: 1px solid var(--border-subtle); border-radius: 8px; padding: 0 6px; }
table.flat { border-collapse: collapse; width: 100%; margin-top: 10px; font-size: 13px; }
table.flat th, table.flat td { border: 1px solid var(--border-subtle); padding: 5px 8px;
    text-align: left; vertical-align: top; }
table.flat th { background: var(--surface-subtle); font-weight: 600; position: sticky; top: 0; }
table.flat tr:nth-child(even) td { background: var(--surface-subtle); }
.view-table { overflow-x: auto; }
.project-list { max-height: 460px; overflow-y: auto; margin-top: 10px; }
.project-list .export-hit { display: block; }
.project-list .export-hit strong { display: inline-block; min-width: 90px; font-family: ui-monospace,
    SFMono-Regular, "SF Mono", Menlo, Consolas, monospace; }
.section-head { cursor: pointer; user-select: none; gap: 10px; }
.section-head:hover .section-title { color: var(--blue); }
.section-head .twisty { font-size: 13px; }
.section-title { flex: 0 1 auto; }
/* Addressed by class, never by column position. These rules used to name
   nth-child(4) and nth-child(5); when a column was removed, State slid from the
   fourth position to the third, silently lost its nowrap and started rendering as
   "NOT CONFIGURE / D" with the break in the middle of the word. A positional
   selector cannot tell that it is now pointing at a different column, so it goes on
   styling the wrong one without any sign. A class moves with its cell. */
table.flat th.col-state, table.flat td.col-state,
table.flat th.col-link, table.flat td.col-link { white-space: nowrap; width: 1%; }
table.flat td.col-link { text-align: right; }
table.flat td.col-level { white-space: normal; font-size: 12px; }
table.flat td.col-value { min-width: 140px; }
/* A record encloses its own tables. The indentation lives on the enclosing element,
   not on an adjacent-sibling selector: that one only ever reached the single table
   that happened to follow the heading, and silently missed everything after it. */
details.rec { margin: 0; }
details.rec.lvl-1, details.rec.lvl-2 { padding-left: 14px; border-left: 2px solid var(--border-subtle); }
/* Proximity does the grouping, so the gaps must disagree with each other. What
   belongs together sits closer than what does not - equal gaps at both levels was
   why the nesting could be read past. */
details.rec.lvl-1 { margin-top: 26px; }
details.rec.lvl-2 { margin-top: 8px; margin-bottom: 14px; }
details.rec[open] > summary { margin-bottom: 2px; }

summary.table-head { cursor: pointer; list-style: none; padding: 3px 0; }
summary.table-head::-webkit-details-marker { display: none; }
summary.table-head h4, summary.table-head h5, summary.table-head h6 {
    display: inline; margin: 0; font-weight: 600; }
summary.table-head .muted { font-weight: 400; font-size: 12px; color: var(--text-subtle); }
/* The same two glyphs as the tree, swapped rather than rotated, and carried in the
   markup instead of a CSS content string. Written as a CSS escape it was read by
   Groovy first, where a backslash followed by digits is an octal escape - the page
   ended up with a control character and the literal text "B8". A glyph that has to
   survive two escaping layers is a glyph in the wrong place. */
summary.table-head .tw-open { display: none; }
details.rec[open] > summary.table-head .tw-open { display: inline-block; }
details.rec[open] > summary.table-head .tw-closed { display: none; }
summary.table-head:hover { background: var(--surface-subtle); }
.table-head.lvl-0 h4 { font-size: 15px; }
.table-head.lvl-1 h5 { font-size: 13px; }
.table-head.lvl-2 h6 { font-size: 12px; text-transform: uppercase; letter-spacing: .04em; }
details.rec > table.flat { margin-bottom: 4px; }
/* Notes and diagnostics in a table sit under the value they belong to, not indented
   to the tree's twisty column. */
.table-remark { display: block; margin: 2px 0 0; }
.section-value, .node-value, .linknote, table.flat td, .node-diag {
    overflow-wrap: anywhere; word-break: break-word;
}
.node-line { min-width: 0; }
details.long { display: inline; }
details.long > summary { cursor: pointer; list-style: none; display: inline; }
details.long > summary::-webkit-details-marker { display: none; }
details.long .more { color: var(--blue); font-size: 12px; margin-left: 6px; white-space: nowrap; }
details.long[open] .clamped { display: none; }
details.long .long-body { margin-top: 6px; padding: 8px 10px; background: var(--surface-subtle);
    border: 1px solid var(--border-subtle); border-radius: 4px; font-size: 12px;
    max-height: 320px; overflow: auto; }
.export-card {
    background: var(--surface); border: 1px solid var(--border); border-radius: 6px;
    padding: 14px 18px; margin-bottom: 18px; box-shadow: var(--shadow);
}
.export-title { font-size: 15px; font-weight: 600; margin-bottom: 4px; }
.export-note { color: var(--text-subtle); font-size: 13px; max-width: 1080px; }
.export-grid { display: flex; flex-wrap: wrap; gap: 12px; align-items: flex-end; margin-top: 12px; }
.export-field {
    display: flex; flex-direction: column; gap: 4px; color: var(--text-subtle);
    font-size: 11px; font-weight: 700; text-transform: uppercase; letter-spacing: .035em;
}
.export-field input, .export-field select {
    height: 34px; padding: 0 10px; border: 1px solid var(--border); border-radius: 4px;
    background: var(--surface); color: var(--text); font-size: 14px; font-weight: 400;
    text-transform: none; letter-spacing: 0;
}
.export-field select { min-width: 300px; }
.export-field input.wide { min-width: 320px; }
.export-card button.button { cursor: pointer; height: 34px; }
.export-card button.button[disabled] { opacity: .55; cursor: not-allowed; }
.export-status { margin-top: 10px; font-size: 12px; }
.export-settings { margin-top: 14px; padding-top: 12px; border-top: 1px solid var(--border-subtle); }
.export-stage { margin-top: 10px; padding-top: 10px; border-top: 1px dashed var(--border-subtle); }
.export-chosen { align-self: flex-end; padding-bottom: 8px; color: var(--text-subtle); font-size: 12px; }
.export-results { margin-top: 8px; max-width: 680px; }
.export-hit {
    display: block; width: 100%; margin-bottom: 4px; padding: 6px 10px; text-align: left;
    border: 1px solid var(--border); border-radius: 4px; background: var(--surface-subtle);
    color: var(--text); font-size: 13px; cursor: pointer;
}
.export-hit:hover { border-color: var(--blue); background: var(--blue-soft); }
.export-empty { color: var(--text-subtle); font-size: 12px; font-style: italic; }
.bulk-select { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; margin-top: 10px; }
.bulk-count { color: var(--text-subtle); font-size: 12px; }
.project-row { display: grid; grid-template-columns: 16px minmax(0, 1fr) minmax(0, 440px); gap: 8px; align-items: center;
    margin-bottom: 4px; }
.project-row .export-hit { margin-bottom: 0; }
.project-row .bulk-pick { width: 16px; height: 16px; margin: 0; cursor: pointer; }
.bulk-marks { display: flex; gap: 4px; min-width: 0; }
.bulk-mark { padding: 1px 6px; border: 1px solid var(--green); border-radius: 3px; color: var(--green); font-size: 11px;
    white-space: nowrap; }
.log-mark { padding: 1px 6px; border: 1px solid var(--blue); border-radius: 3px; background: var(--blue-soft);
    color: var(--blue); font-size: 11px; white-space: nowrap; cursor: help; }
.bulk-progress { margin-top: 10px; max-width: 680px; }
.bulk-track { height: 8px; overflow: hidden; border-radius: 4px; background: var(--border-subtle); }
.bulk-fill { width: 0; height: 100%; background: var(--blue); transition: width .2s; }
.bulk-text { margin-top: 6px; color: var(--text-subtle); font-size: 12px; }
.bulk-results { margin: 8px 0 0; padding-left: 18px; font-size: 12px; }
.bulk-results li.bad { color: var(--red); }
.bulk-results li.warn { color: var(--yellow); }
</style>
"""
    }

    /* The only script on the page. It collapses and expands, nothing else: no
     * fetch, no external resource, no state that outlives the tab. */
    private static String script() {
        return """<script>
function toggleSection(section, force) {
    if (!section) { return; }
    var body = section.querySelector(':scope > .section-body');
    if (!body) { return; }
    var open = force === undefined ? body.classList.contains('hidden') : force;
    body.classList.toggle('hidden', !open);
    var head = section.querySelector(':scope > .section-head');
    if (head) { head.setAttribute('aria-expanded', open ? 'true' : 'false'); }
    var chevron = section.querySelector(':scope > .section-head > .twisty');
    if (chevron) { chevron.innerHTML = open ? '&#9662;' : '&#9656;'; }
}

document.addEventListener('click', function (event) {
    /* The whole section header is the hit area, which is why the link inside it has
       to be excluded by hand: clicking "open in Jira" must open Jira, not fold the
       section away underneath the click. */
    var head = event.target.closest('.section-head');
    if (head && !event.target.closest('a')) {
        toggleSection(head.closest('.section'));
        return;
    }
    var button = event.target.closest('.twisty');
    if (!button) { return; }
    var item = button.closest('li.node');
    if (!item) { return; }
    var list = item.querySelector(':scope > ul.tree');
    if (!list) { return; }
    var open = list.classList.toggle('hidden') === false;
    button.setAttribute('aria-expanded', open ? 'true' : 'false');
    button.innerHTML = open ? '&#9662;' : '&#9656;';
});

function setTwisty(item, open) {
    var list = item.querySelector(':scope > ul.tree');
    if (!list) { return; }
    list.classList.toggle('hidden', !open);
    var button = item.querySelector(':scope > .node-line > .twisty');
    if (button) {
        button.setAttribute('aria-expanded', open ? 'true' : 'false');
        button.innerHTML = open ? '&#9662;' : '&#9656;';
    }
}

document.addEventListener('keydown', function (event) {
    if (event.key !== 'Enter' && event.key !== ' ') { return; }
    var head = event.target.closest ? event.target.closest('.section-head') : null;
    if (!head) { return; }
    event.preventDefault();
    toggleSection(head.closest('.section'));
});

function expandAll(open) {
    var sections = document.querySelectorAll('.section');
    for (var s = 0; s < sections.length; s++) { toggleSection(sections[s], open); }
    var items = document.querySelectorAll('li.node');
    for (var i = 0; i < items.length; i++) { setTwisty(items[i], open); }
    /* The table view collapses too, or the button would mean one thing in one view
       and nothing in the other. */
    var records = document.querySelectorAll('details.rec');
    for (var r = 0; r < records.length; r++) { records[r].open = open; }
}

/* Both views are already in the page. Switching only changes which one is shown,
   so the table can never drift away from the tree it was built from. */
function setView(name) {
    var wantTable = name === 'table';
    var trees = document.querySelectorAll('.view-tree');
    var tables = document.querySelectorAll('.view-table');
    for (var i = 0; i < trees.length; i++) { trees[i].classList.toggle('hidden', wantTable); }
    for (var j = 0; j < tables.length; j++) { tables[j].classList.toggle('hidden', !wantTable); }
    var treeButton = document.getElementById('viewTree');
    var tableButton = document.getElementById('viewTable');
    if (treeButton) { treeButton.classList.toggle('on', !wantTable); }
    if (tableButton) { tableButton.classList.toggle('on', wantTable); }
}

""" + exportStageScript() + """/* Stage 4. The write. */
/* What a minimal write answered, as one status line. */
function minimalOutcome(body) {
    var table = body.table || {};
    var warnings = body.warnings || [];
    var updated = table.state === 'updated';
    var text = updated
        ? 'Minimal table updated: ' + (body.keys || []).length + ' row(s) on "' + (body.parentTitle || body.parentPageId) + '".'
        : 'MINIMAL TABLE NOT CONFIRMED. ' + (table.reason || 'The table could not be read back.');
    if (body.parentAction === 'created') { text += ' The overview page was created by this run.'; }
    if (warnings.length > 0) { text += ' ' + warnings.join(' '); }
    return { tone: updated && warnings.length === 0 ? 'good' : 'warn', text: text, updated: updated };
}
function showMinimal(body) {
    var outcome = minimalOutcome(body);
    var status = say(outcome.tone, outcome.text);
    if (body.parentPageUrl) {
        var link = document.createElement('a');
        link.href = body.parentPageUrl;
        link.target = '_blank';
        link.rel = 'noopener';
        link.textContent = ' Open the overview';
        status.appendChild(link);
    }
    return outcome;
}
function exportModeChanged() { el('exportTitle').disabled = el('exportMinimal').checked; }
function exportMinimalRow(payload) {
    var button = el('exportRun');
    if (!payload.parentPageId && !payload.parentTitle) { say('bad', 'Pick the overview page, or type the title of a new one: the minimal report writes only that page.'); return; }
    button.disabled = true;
    say('muted', 'Writing the row into the minimal table...');
    exportPost({ action: 'minimal', applicationLinkId: payload.applicationLinkId, spaceKey: payload.spaceKey, parentPageId: payload.parentPageId,
            parentTitle: payload.parentTitle, keys: [payload.project.key] }).then(function (result) {
        button.disabled = false;
        var body = result.body || {};
        if (!result.ok || body.ok !== true) {
            say('bad', 'Nothing was written (' + result.status + '): ' + (body.error || 'unknown error'));
            return;
        }
        showMinimal(body);
    }).catch(function (error) {
        button.disabled = false;
        say('bad', 'The request failed, so whether the table changed is unknown: ' + error);
    });
}
function exportToConfluence() {
    var button = el('exportRun');
    function fail(text) { say('bad', text); }
    var payload;
    try { payload = JSON.parse(el('exportPayload').value); }
    catch (error) { fail('Export payload could not be read: ' + error); return; }
    payload.applicationLinkId = el('exportTarget').value;
    payload.spaceKey = el('exportSpace').value;
    /* Either the id of a page that was picked, or the title that was typed and
       never picked - never both. The server refuses a request that carries two
       parent instructions, so the choice is made here and only here. */
    payload.parentPageId = el('exportParent').value.trim();
    payload.parentTitle = payload.parentPageId ? '' : el('exportParentQuery').value.trim();
    payload.title = el('exportTitle').value.trim();
    if (!payload.applicationLinkId) { fail('Select the target Confluence first.'); return; }
    if (!payload.spaceKey) { fail('Select a space first.'); return; }
    if (el('exportMinimal') && el('exportMinimal').checked) { exportMinimalRow(payload); return; }
    if (!payload.title) { fail('Enter a page title first.'); return; }
    button.disabled = true;
    say('muted', 'Writing page...');
    exportPost(payload).then(function (result) {
        button.disabled = false;
        var body = result.body || {};
        if (!result.ok || body.ok !== true) {
            fail('Nothing was written (' + result.status + '): ' + (body.error || 'unknown error'));
            return;
        }
        var version = body.pageVersion === null ? 'unknown' : body.pageVersion;
        /* Found and created are reported apart. An administrator who reads
           "found" believes the parent was already there and stops looking for
           the page this run has just made. */
        var parent = '';
        if (body.parentAction === 'created') {
            parent = ' Parent page created: "' + body.parentTitle + '" (id ' + body.parentPageId + ').';
        } else if (body.parentAction === 'found') {
            parent = ' Parent page found: "' + body.parentTitle + '" (id ' + body.parentPageId + ').';
        }
        /* A parent that was named and not applied is said plainly, and the line
           stops reading as a plain success. A silent mismatch is the worst outcome
           here: the run looks like it worked and the report is not where it was
           put. The three states are compared as strings on purpose - "unknown" is
           not a failure and is never reported as one. */
        var tone = 'good';
        if (body.parentApplied === 'false') {
            tone = 'bad';
            parent += ' PARENT NOT APPLIED. ' +
                (body.parentAppliedReason || 'The page was not moved under the parent page.');
        } else if (body.parentApplied === 'unknown') {
            tone = 'warn';
            parent += ' PARENT NOT CONFIRMED. ' +
                (body.parentAppliedReason || 'The position could not be read back.');
        }
        var overview = body.overview || { state: 'skipped' };
        var overviewText = '';
        if (overview.state === 'updated') {
            overviewText = ' Overview updated.';
        } else if (overview.state === 'failed' || overview.state === 'unknown') {
            if (tone === 'good') { tone = 'warn'; }
            overviewText = ' DETAIL PAGE WRITTEN; OVERVIEW ' +
                (overview.state === 'failed' ? 'FAILED. ' : 'NOT CONFIRMED. ') + (overview.reason || '');
        }
        var exportLog = body.exportLog || {};
        var logText = '';
        if (exportLog.state === 'recorded') {
            el('exportLastLine').textContent = 'Last export: ' + exportLog.detail;
        } else {
            if (tone === 'good') { tone = 'warn'; }
            logText = ' EXPORT LOG NOT UPDATED. ' + (exportLog.reason || 'The server did not report it.');
        }
        var status = say(tone, 'Page ' + body.action + ': "' + body.title + '" in ' + body.spaceKey +
            ' (version ' + version + '). Remark read: ' + body.remarkRead +
            ', carried over: ' + body.remarksCarried + ' of ' + body.remarksRead +
            ', without a matching item: ' + body.orphanedRemarks + '.' + parent + overviewText + logText);
        if (body.pageUrl) {
            var link = document.createElement('a');
            link.href = body.pageUrl;
            link.target = '_blank';
            link.rel = 'noopener';
            link.textContent = ' Open the page';
            status.appendChild(link);
        }
        if (body.parentPageUrl && overview.state !== 'skipped') {
            var indexLink = document.createElement('a');
            indexLink.href = body.parentPageUrl;
            indexLink.target = '_blank';
            indexLink.rel = 'noopener';
            indexLink.textContent = ' Open the overview';
            status.appendChild(indexLink);
        }
    }).catch(function (error) {
        button.disabled = false;
        fail('Request failed, nothing was written: ' + error);
    });
}
</script>
"""
    }

    /* The staged lookups of the export: target, space, parent. The report page and
     * the project picker both use them, so a fix to one stage reaches both pages.
     * The picker lists many projects and reacts when the target moves, through
     * exportTargetChanged; the report page defines no such function. */
    static String exportStageScript() {
        return """var exportSpaceList = [];
var exportPageSeq = 0;
var exportPageTimer = null;

function el(id) { return document.getElementById(id); }
/* Called whenever the space or the overview page changes. Only a page that lists
   several projects defines exportTargetChanged; on the report page this does nothing. */
function exportTargetMoved() {
    if (typeof exportTargetChanged === 'function') { exportTargetChanged(); }
}
function say(cssClass, text) {
    var node = el('exportStatus');
    node.className = 'export-status ' + cssClass;
    node.textContent = text;
    return node;
}
function exportPost(payload) {
    return fetch(window.location.pathname, {
        method: 'POST',
        credentials: 'same-origin',
        headers: { 'Content-Type': 'application/json', 'X-Atlassian-Token': 'no-check' },
        body: JSON.stringify(payload)
    }).then(function (response) {
        return response.json().then(function (parsed) { return { ok: response.ok, status: response.status, body: parsed }; });
    });
}
function hit(label, onPick) {
    var button = document.createElement('button');
    button.type = 'button';
    button.className = 'export-hit';
    button.textContent = label;
    button.onclick = onPick;
    return button;
}
function emptyNote(text) {
    var note = document.createElement('div');
    note.className = 'export-empty';
    note.textContent = text;
    return note;
}
/* Enter picks the first hit. The results are buttons in document order, so the
   first one in the box is the first match. Enter with no hit does nothing, the
   default is always suppressed so Enter can never submit or reload the page, and
   picking a hit with the mouse keeps working unchanged. */
function pickFirstHit(event, boxId) {
    if (event.key !== 'Enter') { return; }
    event.preventDefault();
    var first = el(boxId).querySelector('.export-hit');
    if (first) { first.click(); }
}

/* Stage 1. The first lookup of the whole report: which Confluence links exist. */
function openExport() {
    el('exportOpen').disabled = true;
    el('exportSettings').classList.remove('hidden');
    say('muted', 'Reading the Confluence application links...');
    exportPost({ action: 'links' }).then(function (result) {
        var body = result.body || {};
        var select = el('exportTarget');
        if (!result.ok || body.ok !== true) {
            el('exportSettings').classList.add('hidden');
            el('exportOpen').disabled = false;
            say('bad', body.error || 'The Confluence application links could not be read.');
            return;
        }
        var links = body.links || [];
        select.innerHTML = '';
        if (links.length > 1) { select.appendChild(new Option('Select a Confluence...', '')); }
        for (var i = 0; i < links.length; i++) {
            var label = links[i].name + (links[i].primary ? ' (primary)' : '') +
                (links[i].displayUrl ? ' - ' + links[i].displayUrl : '');
            var option = new Option(label, links[i].id);
            if (links[i].primary || links.length === 1) { option.selected = true; }
            select.appendChild(option);
        }
        el('exportTargetNote').textContent = links.length === 1
            ? 'One Confluence application link, preselected.'
            : String(links.length) + ' Confluence application links configured.';
        say('muted', 'Pick the target Confluence, then the space.');
        targetChosen();
    }).catch(function (error) {
        el('exportOpen').disabled = false;
        say('bad', 'The Confluence application links could not be read: ' + error);
    });
}

/* Stage 2. A target was picked, so that target's spaces may be listed. */
function targetChosen() {
    el('exportSpace').value = '';
    el('exportRebuild').disabled = true;
    el('exportSpaceQuery').value = '';
    el('exportSpaceResults').innerHTML = '';
    el('exportSpaceChosen').textContent = 'No space selected.';
    el('exportPageStage').classList.add('hidden');
    exportSpaceList = [];
    exportTargetMoved();
    if (!el('exportTarget').value) { el('exportSpaceStage').classList.add('hidden'); return; }
    el('exportSpaceStage').classList.remove('hidden');
    say('muted', 'Reading the spaces of the selected Confluence...');
    exportPost({ action: 'spaces', applicationLinkId: el('exportTarget').value }).then(function (result) {
        var body = result.body || {};
        if (!result.ok || body.ok !== true) {
            el('exportSpaceStage').classList.add('hidden');
            say('bad', body.error || 'The Confluence space list could not be read.');
            return;
        }
        exportSpaceList = body.spaces || [];
        say('muted', String(exportSpaceList.length) + ' space(s) available' +
            (body.truncated === true ? ', and the list is truncated - the instance has more' : '') +
            '. Type at least ${Cx.MIN_SEARCH_CHARS} characters to search by name or key.');
    }).catch(function (error) {
        el('exportSpaceStage').classList.add('hidden');
        say('bad', 'The Confluence space list could not be read: ' + error);
    });
}

/* Stage 3a. Search, not a dropdown: only matches are ever put into the page. */
function searchSpaces() {
    var query = el('exportSpaceQuery').value.trim().toLowerCase();
    var box = el('exportSpaceResults');
    box.innerHTML = '';
    if (query.length < ${Cx.MIN_SEARCH_CHARS}) { return; }
    var shown = 0;
    for (var i = 0; i < exportSpaceList.length && shown < ${Cx.SEARCH_LIMIT}; i++) {
        var space = exportSpaceList[i];
        if (space.name.toLowerCase().indexOf(query) < 0 && space.key.toLowerCase().indexOf(query) < 0) { continue; }
        box.appendChild(hit(space.name + '  (' + space.key + ')', chooseSpace(space)));
        shown++;
    }
    if (shown === 0) { box.appendChild(emptyNote('No space matches "' + query + '".')); }
}
function chooseSpace(space) {
    return function () {
        el('exportSpace').value = space.key;
        el('exportSpaceQuery').value = space.name;
        el('exportSpaceResults').innerHTML = '';
        el('exportSpaceChosen').textContent = 'Space: ' + space.name + ' (' + space.key + ')';
        /* A parent search that is still running belongs to the previous space, so
           it is discarded here as well - otherwise its answer would drop a list of
           foreign pages into the field of the space just picked. */
        if (exportPageTimer) { window.clearTimeout(exportPageTimer); }
        exportPageSeq++;
        el('exportParent').value = '';
        el('exportRebuild').disabled = true;
        el('exportParentQuery').value = '';
        el('exportParentResults').innerHTML = '';
        el('exportParentChosen').textContent = 'No parent page: the page is created at the top level of the space.';
        el('exportPageStage').classList.remove('hidden');
        say('muted', 'Space ' + space.key + ' selected. Pick a parent page or leave it empty, then generate.');
        exportTargetMoved();
    };
}

/* Stage 3b. The parent field has no button: typing is what starts the search,
   after a short idle pause rather than on every keystroke. The list that comes
   back STAYS until an entry is picked or the field falls below the minimum - a
   list that disappears while it is being read cannot confirm anything, which is
   what made the previous version unusable. Out-of-order answers are dropped, so
   a slow answer to an older term never replaces the list of the current one. */
function parentTyped() {
    /* Editing the term drops the picked parent, so a stale id can never travel
       with a title the administrator has since changed. What travels then is the
       title, and the generating run adopts or creates that page. */
    var hadParent = el('exportParent').value !== '';
    el('exportParent').value = '';
    el('exportRebuild').disabled = true;
    if (hadParent) { exportTargetMoved(); }
    var query = el('exportParentQuery').value.trim();
    el('exportParentChosen').textContent = query
        ? 'Parent page "' + query + '": pick it below if it is listed, otherwise it is created when the page is generated.'
        : 'No parent page: the page is created at the top level of the space.';
    if (exportPageTimer) { window.clearTimeout(exportPageTimer); }
    if (query.length < ${Cx.MIN_SEARCH_CHARS}) {
        /* Bumping the sequence here discards an answer that is still in flight,
           so an empty field never fills back up on its own. */
        exportPageSeq++;
        el('exportParentResults').innerHTML = '';
        return;
    }
    exportPageTimer = window.setTimeout(searchParents, ${Cx.SEARCH_IDLE_MS});
}
function searchParents() {
    var query = el('exportParentQuery').value.trim();
    var box = el('exportParentResults');
    if (query.length < ${Cx.MIN_SEARCH_CHARS}) { box.innerHTML = ''; return; }
    var seq = ++exportPageSeq;
    exportPost({
        action: 'pages',
        applicationLinkId: el('exportTarget').value,
        spaceKey: el('exportSpace').value,
        query: query
    }).then(function (result) {
        if (seq !== exportPageSeq) { return; }
        var body = result.body || {};
        box.innerHTML = '';
        if (!result.ok || body.ok !== true) {
            box.appendChild(emptyNote(body.error || 'The page search failed.'));
            return;
        }
        var pages = body.pages || [];
        if (pages.length === 0) {
            box.appendChild(emptyNote('Not found - will be created'));
            return;
        }
        for (var i = 0; i < pages.length; i++) {
            box.appendChild(hit(pages[i].title + '  #' + pages[i].id, chooseParent(pages[i])));
        }
        if (body.truncated === true) {
            box.appendChild(emptyNote('More pages match than are listed here. Type more of the title to narrow it down.'));
        }
    }).catch(function (error) {
        if (seq === exportPageSeq) {
            box.innerHTML = '';
            box.appendChild(emptyNote('The page search failed: ' + error));
        }
    });
}
function chooseParent(page) {
    return function () {
        el('exportParent').value = page.id;
        el('exportParentQuery').value = page.title;
        el('exportParentResults').innerHTML = '';
        el('exportParentChosen').textContent = 'Parent page: ' + page.title + ' (id ' + page.id + ')';
        el('exportRebuild').disabled = false;
        exportTargetMoved();
    };
}

/* Rebuild: restores the overview rows that are missing, from the detail pages
   already under the picked overview page. It needs a PICKED page: a typed title
   asks the server to create a parent, and a rebuild never creates one. Only the
   pages that were not added are listed, each with its reason. */
function rebuildOverview() {
    var button = el('exportRebuild');
    var parentId = el('exportParent').value.trim();
    if (!parentId) { say('bad', 'Pick the overview page from the search first.'); return; }
    button.disabled = true;
    say('muted', 'Reading the child pages of the overview...');
    exportPost({ action: 'rebuild-overview', applicationLinkId: el('exportTarget').value, spaceKey: el('exportSpace').value, parentPageId: parentId }).then(function (result) {
        button.disabled = false;
        var body = result.body || {};
        if (!result.ok || body.ok !== true) {
            say('bad', 'Nothing was written (' + result.status + '): ' + (body.error || 'unknown error'));
            return;
        }
        var overview = body.overview || {};
        var counts = body.counts || {};
        var tone = { failed: 'bad', unknown: 'warn', updated: 'good' }[overview.state] || 'muted';
        var text = 'Overview ' + overview.state + ': ' + counts.added + ' added, ' + counts.present + ' present, ' +
            counts.skipped + ' skipped of ' + body.children + ' child page(s)' +
            (overview.pageVersion == null ? '' : ' (version ' + overview.pageVersion + ')') + '.';
        if (overview.reason) { text += ' ' + overview.reason; }
        /* A child that was not read is not a child without a missing row. */
        if (body.complete !== true) {
            if (tone !== 'bad') { tone = 'warn'; }
            text += ' NOT COMPLETE: ' + counts.unread + ' child page(s) were not read' +
                (body.truncated === true ? ' and the child list is cut' : '') +
                '; rows for them are UNKNOWN, run the rebuild again.';
        }
        if (counts.unconfirmed > 0) {
            text += ' ' + counts.unconfirmed + ' row(s) could not be confirmed after the write.';
        }
        exportTargetMoved();
        var status = say(tone, text);
        if (body.parentPageUrl) {
            var indexLink = document.createElement('a');
            indexLink.href = body.parentPageUrl;
            indexLink.target = '_blank';
            indexLink.rel = 'noopener';
            indexLink.textContent = ' Open the overview';
            status.appendChild(indexLink);
        }
        var list = document.createElement('ul');
        var pages = body.pages || [];
        for (var i = 0; i < pages.length; i++) {
            if (pages[i].result === 'added') { continue; }
            var item = document.createElement('li');
            item.textContent = (pages[i].title || ('page ' + pages[i].pageId)) + ': ' + pages[i].result +
                (pages[i].reason ? ' - ' + pages[i].reason : '');
            list.appendChild(item);
        }
        if (list.childNodes.length > 0) { status.appendChild(list); }
    }).catch(function (error) {
        button.disabled = false;
        say('bad', 'The request failed, so the overview state is unknown; open it before rebuilding again: ' + error);
    });
}

"""
    }
}

/* =============================================================================
 * Confluence page export - storage format and remark carry-over
 *
 * The report can be written into a Confluence page and that same page is updated
 * on every later run. Two rules make that safe enough to point at a production
 * space:
 *
 *   A page is only ever updated when it carries the marker below. A page this
 *   export did not create is never rewritten, whatever its title.
 *
 *   The Remark column belongs to the administrator, not to this export. It is
 *   read back from the existing page and carried over verbatim, and if that read
 *   fails for any reason NOTHING is written. A remark that cannot be read is a
 *   remark that must not be overwritten.
 *
 * Everything here is a pure function of its input, so the whole export is
 * exercised by the offline suite without a Confluence instance in sight.
 * ========================================================================== */

class Cx {

    /* Bumping this string orphans every existing page, which is the point: a page
     * written by an older, differently shaped export is not silently adopted. */
    static final String MARKER = "cfcon-project-config-export/1"

    static final String COL_PATH = "Path"

    static final String COL_ITEM = "Item"

    static final String COL_VALUE = "Value"

    static final String COL_STATE = "State"

    static final String COL_REMARK = "Remark"

    static final int MAX_PAYLOAD_CHARS = 4000000

    static final int MAX_TITLE_CHARS = 255

    static final int MAX_ROWS = 5000

    /* A request carries either the id of a picked parent or the title of one to
     * be created, never both. The refusal text is a constant so the offline
     * suite can assert on the contract rather than on a copy of the sentence. */
    static final String PARENT_BOTH = "The request carries a parent page id and a parent page title at the same time. " +
        "Exactly one of them is expected: the id of a page that was picked, or the title of a page to create. " +
        "Nothing is written."

    static String parentProblem(String parentId, String parentTitle, String reportTitle) {
        String id = parentId == null ? "" : parentId.trim()
        String parent = parentTitle == null ? "" : parentTitle.trim()
        String report = reportTitle == null ? "" : reportTitle.trim()
        if (!id.isEmpty() && !parent.isEmpty()) {
            return PARENT_BOTH
        }
        if (parent.length() > MAX_TITLE_CHARS) {
            return "The parent page title exceeds " + String.valueOf(MAX_TITLE_CHARS) + " characters."
        }
        /* A page cannot be its own parent, and Confluence titles are unique per
         * space, so the two titles being equal has no outcome that works. Caught
         * here rather than halfway through: otherwise the container page is
         * created first and the report write then fails on the duplicate title,
         * leaving a page behind that nothing was ever filed under. */
        if (!parent.isEmpty() && parent.equalsIgnoreCase(report)) {
            return "The parent page and the report page carry the same title \"" + parent +
                "\". A page cannot be its own parent. Nothing is written."
        }
        return ""
    }

    /* What this run does about the position of the report page.
     *
     * A parent named in THIS run - picked from the search or created from a typed
     * title - is an instruction, and it is carried out even when the report page
     * already exists. That is the defect this replaces: the parent was applied on
     * the create branch only, so a second run rewrote the report and left it
     * wherever it was, while the response still reported the parent.
     *
     * The protection the old guard was built for is kept, narrowed to the case it
     * actually covers: a run that names no parent does not touch the position, so
     * a page an administrator moved by hand stays moved. */
    static final String MOVE_REQUESTED = "move"

    static final String MOVE_NOT_REQUESTED = "not-requested"

    static final String MOVE_ALREADY_THERE = "already-there"

    /* Pure decision, no instance needed, so the offline suite checks the rule and
     * not a run that happened to behave. An unknown current position resolves to
     * "move": carrying out the instruction is the safe direction, and only a
     * positive match skips. The skip exists so an unchanged repeat run does not
     * rewrite the page into the position it already holds. */
    static String moveDecision(String requestedParentId, String currentParentId) {
        String requested = requestedParentId == null ? "" : requestedParentId.trim()
        if (requested.isEmpty()) {
            return MOVE_NOT_REQUESTED
        }
        String current = currentParentId == null ? "" : currentParentId.trim()
        if (!current.isEmpty() && current.equals(requested)) {
            return MOVE_ALREADY_THERE
        }
        return MOVE_REQUESTED
    }

    /* Three states and no fourth. They are strings rather than a JSON boolean with
     * a special case, because a browser that writes if (!body.parentApplied) reads
     * a mixed boolean-or-string field as a success - which is exactly the silent
     * mismatch this measurement exists to prevent. */
    static final String PARENT_APPLIED_TRUE = "true"

    static final String PARENT_APPLIED_FALSE = "false"

    static final String PARENT_APPLIED_UNKNOWN = "unknown"

    /* The verdict on the position, and it is a measurement or it is nothing.
     *
     * "true"    - the read-back answered and named the requested parent.
     * "false"   - the read-back answered and named something else, or nothing.
     * "unknown" - the read-back itself did not answer.
     *
     * A failed or empty read is never reported as a successful move, and never as
     * a failed one either: neither was measured, so neither is claimed. applied
     * stays null when this run named no parent, because then there is no question
     * to answer and the position was deliberately left alone.
     *
     * A move call that returned without throwing is a report about itself and is
     * deliberately not an input here. moveError only sharpens the wording of a
     * verdict that was measured either way. */
    static Map<String, Object> parentOutcome(String requestedParentId, boolean readBackOk,
                                             String actualParentId, String moveError) {
        Map<String, Object> out = new LinkedHashMap<String, Object>()
        out.put("applied", null)
        out.put("reason", null)

        String requested = requestedParentId == null ? "" : requestedParentId.trim()
        if (requested.isEmpty()) {
            return out
        }

        String failure = moveError == null ? "" : moveError.trim()

        if (!readBackOk) {
            out.put("applied", PARENT_APPLIED_UNKNOWN)
            out.put("reason", "The report page was written, but its position could not be read back" +
                (failure.isEmpty() ? "" : " and the move reported \"" + failure + "\"") +
                ", so whether it sits under the parent page was not measured. Open the parent page and " +
                "check before relying on this run.")
            return out
        }

        String actual = actualParentId == null ? "" : actualParentId.trim()
        if (actual.equals(requested)) {
            out.put("applied", PARENT_APPLIED_TRUE)
            return out
        }

        out.put("applied", PARENT_APPLIED_FALSE)
        out.put("reason", "The report page was written, but it does not sit under the parent page that was " +
            "requested: it sits " + (actual.isEmpty() ? "at the top level of the space" : "under page " + actual) +
            "." + (failure.isEmpty() ? "" : " The move reported \"" + failure + "\"."))
        return out
    }

    /* Search stages. The page search asks Confluence for at most this many titles
     * and refuses a shorter term, so a single keystroke never pulls a whole space
     * back. The space list is filtered against the same minimum in the browser. */
    static final int SEARCH_LIMIT = 25

    static final int MIN_SEARCH_CHARS = 2

    /* Idle pause before a typed title is searched for. The parent field has no
     * button, so the search is what typing does - but not once per keystroke:
     * that is a call per character and a list that is rebuilt faster than it can
     * be read. */
    static final int SEARCH_IDLE_MS = 300

    /* Confluence hands empty cells back self-closed after an editor round trip,
     * so both forms are matched. The self-closing alternative has to come first,
     * otherwise <td/> is consumed by the open-tag branch and swallows the row. */
    static final java.util.regex.Pattern TBODY = java.util.regex.Pattern.compile("(?s)<tbody[^>]*>(.*?)</tbody>")

    static final java.util.regex.Pattern ROW = java.util.regex.Pattern.compile("(?s)<tr[^>]*>(.*?)</tr>")

    static final java.util.regex.Pattern CELL = java.util.regex.Pattern.compile("(?s)<t[hd][^>]*/>|<t[hd][^>]*>(.*?)</t[hd]>")

    static final java.util.regex.Pattern TAG = java.util.regex.Pattern.compile("<[^>]+>")

    static String plainText(String cellHtml) {
        if (cellHtml == null) {
            return ""
        }
        String value = TAG.matcher(cellHtml).replaceAll(" ")
        value = value.replace("&nbsp;", " ").replace("&#160;", " ").replace("\u00A0", " ")
        value = value.replace("&lt;", "<").replace("&gt;", ">")
        value = value.replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
        value = value.replace("&amp;", "&")
        return value.replaceAll("\\s+", " ").trim()
    }

    /* Whitespace, a non-breaking space and the wrappers an editor leaves behind
     * carry no remark. Anything else that is still a tag does: a status
     * lozenge, an image, an emoticon, a link. */
    static final java.util.regex.Pattern LAYOUT_TAG =
        java.util.regex.Pattern.compile("(?i)</?(?:p|br|div|span)(?:\\s[^>]*)?/?>")

    /* A cell is empty only when it holds neither text nor element content.
     * Deciding that on the plain text alone dropped every cell whose markup
     * carries no text node, and the row was not even counted as read. */
    static boolean isEmptyCell(String cellHtml) {
        if (cellHtml == null) {
            return true
        }
        if (!plainText(cellHtml).isEmpty()) {
            return false
        }
        String rest = LAYOUT_TAG.matcher(cellHtml).replaceAll("")
        rest = rest.replace("&nbsp;", "").replace("&#160;", "").replace("\u00A0", "")
        return rest.trim().isEmpty()
    }

    /* The placeholder written into a row that carries no remark: a grey status
     * lozenge the administrator edits instead of building one. The Confluence
     * status macro takes a colour and a title and carries no body. */
    static final String REMARK_SEED =
        "<ac:structured-macro ac:name=\"status\" ac:schema-version=\"1\">" +
        "<ac:parameter ac:name=\"colour\">Grey</ac:parameter>" +
        "<ac:parameter ac:name=\"title\">TBD</ac:parameter>" +
        "</ac:structured-macro>"

    static final java.util.regex.Pattern MACRO_ID =
        java.util.regex.Pattern.compile("\\s+ac:macro-id=\"[^\"]*\"")

    /* The seed is this export's own markup, never an administrator's note, so it
     * reads back as no remark. An editor round trip stamps a macro-id onto
     * every macro and may wrap the cell in a paragraph, so the comparison is made
     * on the normalised form. Change the colour or the title and it is a remark
     * again, carried over verbatim like any other. */
    static boolean isRemarkSeed(String cellHtml) {
        if (cellHtml == null) {
            return false
        }
        String value = cellHtml.trim()
        if (value.startsWith("<p>") && value.endsWith("</p>")) {
            value = value.substring(3, value.length() - 4).trim()
        }
        value = MACRO_ID.matcher(value).replaceAll("")
        return value.replaceAll(">\\s+<", "><").trim() == REMARK_SEED
    }

    static List<String> cellsOf(String rowHtml) {
        List<String> cells = new ArrayList<String>()
        if (rowHtml == null) {
            return cells
        }
        java.util.regex.Matcher matcher = CELL.matcher(rowHtml)
        while (matcher.find()) {
            String inner = matcher.group(1)
            cells.add(inner == null ? "" : inner)
        }
        return cells
    }

    static int headerIndex(List<String> header, String name) {
        for (int i = 0; i < header.size(); i++) {
            if (plainText(header.get(i)).equalsIgnoreCase(name)) {
                return i
            }
        }
        return -1
    }

    /* Exception class plus message. Both the remark read and the write path
     * report a failure in exactly this wording. */
    static String errorDetail(Throwable error) {
        String detail = error.getClass().getSimpleName()
        String message = error.getMessage()
        if (message != null && !message.trim().isEmpty()) {
            detail = detail + ": " + message.trim()
        }
        return detail
    }

    /* The read is a set of regular expressions over the page markup, and a regular
     * expression cannot see nesting. A table placed inside a Remark cell therefore
     * ends the enclosing table early: every remark below it is dropped, seeded again
     * on the next write, and an administrator's text is gone without anything having
     * reported a failure. That is the one outcome this export must never produce, so
     * nesting is detected before the read starts and refused. */
    static boolean hasNestedTableBody(String storage) {
        int depth = 0
        int at = 0
        while (at < storage.length()) {
            int open = storage.indexOf("<tbody", at)
            int close = storage.indexOf("</tbody", at)
            if (open < 0 && close < 0) {
                return false
            }
            if (open >= 0 && (close < 0 || open < close)) {
                depth++
                if (depth > 1) {
                    return true
                }
                at = open + 6
            } else {
                depth--
                at = close + 7
            }
        }
        return false
    }

    static String str(Map<String, Object> source, String key, String fallback) {
        Object raw = source == null ? null : source.get(key)
        if (raw == null) {
            return fallback
        }
        String value = raw.toString().trim()
        return value.isEmpty() ? fallback : value
    }

    static boolean flag(Map<String, Object> source, String key) {
        Object raw = source == null ? null : source.get(key)
        if (raw instanceof Boolean) {
            return ((Boolean) raw).booleanValue()
        }
        return raw != null && raw.toString().trim().equalsIgnoreCase("true")
    }

    static Map<String, Object> sub(Map<String, Object> source, String key) {
        Object raw = source == null ? null : source.get(key)
        return raw instanceof Map ? copyMap((Map<?, ?>) raw) : new LinkedHashMap<String, Object>()
    }

    static Map<String, Object> copyMap(Map<?, ?> source) {
        Map<String, Object> result = new LinkedHashMap<String, Object>()
        if (source == null) {
            return result
        }
        Iterator<?> entryCursor = source.entrySet().iterator()
        while (entryCursor.hasNext()) {
            Map.Entry<?, ?> entry = (Map.Entry<?, ?>) entryCursor.next()
            Object rawKey = entry.getKey()
            if (rawKey != null) {
                result.put(rawKey.toString(), entry.getValue())
            }
        }
        return result
    }

    static List<Map<String, Object>> rowsOf(Map<String, Object> source, String key) {
        List<Map<String, Object>> result = new ArrayList<Map<String, Object>>()
        Object raw = source == null ? null : source.get(key)
        if (!(raw instanceof List)) {
            return result
        }
        Iterator<?> rawCursor = ((List<?>) raw).iterator()
        while (rawCursor.hasNext()) {
            Object element = rawCursor.next()
            if (element instanceof Map) {
                result.add(copyMap((Map<?, ?>) element))
            }
        }
        return result
    }

    static String linkCell(String deepLink, String linkNote) {
        if (deepLink != null && !deepLink.trim().isEmpty()) {
            return "<a href=\"" + esc(deepLink) + "\">open</a>"
        }
        if (linkNote != null && !linkNote.trim().isEmpty()) {
            return esc(linkNote)
        }
        return ""
    }

    /* The row budget belongs to the page, and spending it in section order let the
     * first big section starve every section behind it. A starved section did not
     * appear at all, not even by name, so a reader could not tell a section that is
     * not configured from one that was cut away - which is the single thing this
     * report exists not to do.
     *
     * The budget is shared instead. Every section is offered an equal part; a section
     * that needs less than its part gives the remainder back, and the remainder is
     * offered to the sections that want more. Smallest first, so the giving back
     * happens before the taking. A section that is still cut keeps its heading and
     * says what was cut, on the heading and above its table. */
    static List<Integer> shareBudget(List<Integer> sizes, int total) {
        List<Integer> allowance = new ArrayList<Integer>()
        for (int i = 0; i < sizes.size(); i++) {
            allowance.add(Integer.valueOf(0))
        }
        List<Integer> order = new ArrayList<Integer>()
        for (int i = 0; i < sizes.size(); i++) {
            order.add(Integer.valueOf(i))
        }
        order.sort { Integer left, Integer right ->
            return sizes.get(left.intValue()).intValue() - sizes.get(right.intValue()).intValue()
        }
        int left = total
        int remaining = sizes.size()
        /* remaining counts the sizes still to serve, one per pass, so it is at
         * least 1 in every pass and the division below is always defined. */
        Iterator<Integer> orderCursor = order.iterator()
        while (orderCursor.hasNext()) {
            Integer index = orderCursor.next()
            /* Math.floorDiv, not "/". Groovy divides two ints into a BigDecimal, which
             * the static type checker rejects here and which would otherwise hand out
             * fractional rows. */
            int share = Math.floorDiv(left, remaining)
            int want = sizes.get(index.intValue()).intValue()
            int give = want < share ? want : share
            allowance.set(index.intValue(), Integer.valueOf(give))
            left -= give
            remaining--
        }
        return allowance
    }

    /* This page is long by design, and a long page is read by nobody. Every table
     * therefore sits inside Confluence's own Expand macro, which renders collapsed.
     * It is storage-format markup of a bundled macro, so nothing has to be installed
     * for the page to work, and the body of an expand is indexed like any other
     * content - the page stays searchable while it is closed. The body stays a plain
     * table, which is what the remark read looks for. */
    static String expandOpen(String title) {
        return "<ac:structured-macro ac:name=\"expand\"><ac:parameter ac:name=\"title\">" +
            esc(title) + "</ac:parameter><ac:rich-text-body>"
    }

    static String expandClose() {
        return "</ac:rich-text-body></ac:structured-macro>"
    }

    static String headerRow(List<String> names) {
        StringBuilder out = new StringBuilder("<tr>")
        Iterator<String> namesCursor = names.iterator()
        while (namesCursor.hasNext()) {
            String name = namesCursor.next()
            out.append("<th>").append(esc(name)).append("</th>")
        }
        return out.append("</tr>").toString()
    }

    static String cell(String html) {
        return "<td>" + (html == null || html.isEmpty() ? "" : html) + "</td>"
    }

    /* Storage format is XHTML, so an unescaped angle bracket from a scheme name is
     * not a cosmetic problem: it produces a page Confluence refuses to save. */
    static String esc(Object value) {
        if (value == null) {
            return ""
        }
        return value.toString()
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")
    }

    /* ---- the POST body ------------------------------------------------------ */

    /* The POST body as the export expects it, or why it is refused: a map that
     * holds "request" when the body is usable, and "status" and "error" when it
     * is not. The size is checked before the parse, so an oversized body never
     * reaches the JSON parser. */
    static Map<String, Object> readRequest(Object body) {
        Map<String, Object> out = new LinkedHashMap<String, Object>()
        String requestBody = body == null ? null : body.toString()
        if (requestBody == null || requestBody.trim().isEmpty()) {
            return refusedRequest(out, 400, "The request body is empty. The export payload is expected as JSON.")
        }
        if (requestBody.length() > MAX_PAYLOAD_CHARS) {
            return refusedRequest(out, 413, "The export payload exceeds " +
                String.valueOf(MAX_PAYLOAD_CHARS) + " characters.")
        }
        Object parsed
        try {
            parsed = new groovy.json.JsonSlurper().parseText(requestBody)
        } catch (Exception error) {
            return refusedRequest(out, 400, "The request body is not valid JSON: " + error.getClass().getSimpleName())
        }
        if (!(parsed instanceof Map)) {
            return refusedRequest(out, 400, "The request body must be a JSON object.")
        }
        out.put("request", copyMap((Map<?, ?>) parsed))
        return out
    }

    private static Map<String, Object> refusedRequest(Map<String, Object> out, int status, String error) {
        out.put("status", Integer.valueOf(status))
        out.put("error", error)
        return out
    }

    /* ---- the answer of a write ---------------------------------------------- */

    /* The answer of a page search in spaceKey: the pages found and whether the
     * search limit cut the list. */
    static Map<String, Object> pagesAnswer(String spaceKey, Map<String, Object> found) {
        Map<String, Object> answer = new LinkedHashMap<String, Object>()
        answer.put("ok", Boolean.TRUE)
        answer.put("action", "pages")
        answer.put("spaceKey", spaceKey)
        answer.put("pages", found.get("pages"))
        answer.put("truncated", found.get("truncated"))
        return answer
    }

    /* The 409 of a write that a failed remark read stopped. This is the only path
     * to a write and a FAILED read never passes it: no create, no update, and the
     * reason in the answer. */
    static Map<String, Object> readRefusal(RemarkRead read, String spaceKey, String title, long started) {
        Map<String, Object> refusal = new LinkedHashMap<String, Object>()
        refusal.put("ok", Boolean.FALSE)
        refusal.put("written", Boolean.FALSE)
        refusal.put("stage", "read")
        refusal.put("error", read.reason)
        refusal.put("remarkRead", read.outcome)
        refusal.put("remarkReadDetail", read.asMap())
        refusal.put("spaceKey", spaceKey)
        refusal.put("title", title)
        refusal.put("executionMs", Long.valueOf(System.currentTimeMillis() - started))
        return refusal
    }

    /* What the answer of a written page says about its parent and the remarks it
     * carried, in the order the export form reads them. */
    static void putWriteOutcome(Map<String, Object> response, String moveDecision, Map parentVerdict,
                                RemarkRead read, ExportOutcome outcome) {
        response.put("parentMove", moveDecision)
        response.put("parentApplied", parentVerdict.get("applied"))
        response.put("parentAppliedReason", parentVerdict.get("reason"))
        response.put("remarkRead", read.outcome)
        response.put("remarkReadDetail", read.asMap())
        response.put("remarksRead", Integer.valueOf(outcome.remarksRead))
        response.put("remarksCarried", Integer.valueOf(outcome.remarksCarried))
        response.put("orphanedRemarks", Integer.valueOf(outcome.orphanKeys.size()))
        response.put("orphanedKeys", outcome.orphanKeys)
    }

    /* ---- reading a page back, the steps both layouts share ----------------- */

    /* What every remark read refuses before it looks at a single table: a page
     * this export did not write, and a table nested inside a cell, which the read
     * cannot attribute to a row. Null when the page may be read. */
    static String unreadablePage(String storage) {
        if (storage == null || storage.trim().isEmpty()) {
            return "The existing page has an empty body. It was not produced by this export, so it is not overwritten."
        }
        if (!storage.contains(MARKER)) {
            return "The existing page does not carry the export marker \"" + MARKER + "\". It was not produced by this export, so it is not overwritten."
        }
        if (hasNestedTableBody(storage)) {
            return "A table is nested inside another table on the existing page. This read " +
                "works on the page markup and cannot tell which row such a remark belongs to, so " +
                "nothing is written. Take the nested table out of the Remark cell and export again."
        }
        return null
    }

    static List<String> tableRows(String tableBody) {
        List<String> rows = new ArrayList<String>()
        java.util.regex.Matcher rowMatcher = ROW.matcher(tableBody)
        while (rowMatcher.find()) {
            rows.add(rowMatcher.group(1))
        }
        return rows
    }

    /* A row with fewer cells than the columns the read needs means the table was
     * edited out of shape. Null when the row is wide enough. */
    static String shortRow(int index, List<String> cells, int required) {
        if (cells.size() >= required) {
            return null
        }
        return "Row " + String.valueOf(index) + " of a remark table carries " + String.valueOf(cells.size()) +
            " cell(s) where " + String.valueOf(required) + " are needed. The table structure was changed; nothing is written."
    }

    static List<String> textsOf(Map<String, Object> source, String key) {
        List<String> result = new ArrayList<String>()
        Object raw = source == null ? null : source.get(key)
        if (!(raw instanceof List)) {
            return result
        }
        Iterator<?> elementCursor = ((List<?>) raw).iterator()
        while (elementCursor.hasNext()) {
            Object element = elementCursor.next()
            if (element != null) {
                result.add(element.toString())
            }
        }
        return result
    }

    /* The payload is the report the GET branch serialised for this run, so the page
     * shows exactly the tree the administrator saw. It travels through the browser,
     * which means an administrator could tamper with it - the same administrator
     * who may edit any page they can reach anyway. Everything is escaped on the way
     * into storage format, and the remark carry-over is unaffected by it: remarks
     * come from the existing page and are read there. */
    static ExportOutcome render(Map<String, Object> request, RemarkRead read) {
        ExportOutcome outcome = new ExportOutcome()
        outcome.remarksRead = read == null ? 0 : read.remarks.size()

        Map<String, Object> subject = sub(request, Pc.SUBJECT)
        Map<String, Object> instance = sub(request, "instance")
        Map<String, Object> totals = sub(request, "totals")
        Map<String, Object> options = sub(request, "options")
        boolean valuesRequested = flag(options, "values")

        StringBuilder out = new StringBuilder()

        out.append("<p>Complete configuration of ").append(Pc.SUBJECT).append(" <strong>")
        out.append(esc(str(subject, "name", "unknown"))).append("</strong> (")
        out.append(esc(str(subject, "key", "?"))).append(") on ")
        out.append(esc(str(instance, "title", "this instance")))
        out.append(", ").append(Pc.PRODUCT).append(" ")
        out.append(esc(str(instance, Pc.PRODUCT.toLowerCase(Locale.ROOT) + "Version", "unknown version")))
        out.append(". Generated ").append(esc(str(request, "generatedAt", "unknown")))
        out.append(" by the ").append(Pc.SUBJECT).append(" configuration report v")
        out.append(esc(str(request, "reportVersion", "?"))).append(".</p>")

        out.append("<p>")
        out.append(esc(str(totals, "nodes", "0"))).append(" configuration items, ")
        out.append(esc(str(totals, "unreadable", "0"))).append(" of them unreadable, ")
        out.append(esc(str(totals, "unlinked", "0"))).append(" without a deep link. ")
        out.append("An unreadable item is not an empty one: it is an item whose configuration ")
        out.append("could not be read, and it is marked as such in the State column.</p>")

        out.append(pageIntro(valuesRequested))

        out.append("<p>The <strong>").append(esc(COL_REMARK)).append("</strong> column belongs to you. ")
        out.append("It is read back and carried over on every later run of this export. ")
        out.append("Everything else on this page is overwritten each time.</p>")

        /* Rows first, so the truncation notice can be placed above the tables it
         * applies to rather than below them, where it would be read too late. Rows
         * are grouped by section so that each section gets its own table, but the
         * paths are made unique across the whole page rather than per table: a
         * remark is carried over by its path, and the read refuses a path that
         * carries text more than once anywhere on the page. */
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>()
        List<List<Map<String, Object>>> grouped = new ArrayList<List<Map<String, Object>>>()
        List<Map<String, Object>> sections = rowsOf(request, "sections")
        List<Map<String, Object>> kept = new ArrayList<Map<String, Object>>()
        /* A section never flattens to nothing: a node without children is a row
         * itself, and a node with children yields the rows of each of them. */
        Iterator<Map<String, Object>> sectionsCursor = sections.iterator()
        while (sectionsCursor.hasNext()) {
            Map<String, Object> section = sectionsCursor.next()
            List<Map<String, Object>> sectionRows = flattenSection(section)
            grouped.add(sectionRows)
            kept.add(section)
            /* The same row objects, not copies: making the paths unique below has to
             * be visible in both views. */
            rows.addAll(sectionRows)
        }
        makePathsUnique(rows)

        List<Integer> sizes = new ArrayList<Integer>()
        Iterator<List<Map<String, Object>>> groupedCursor = grouped.iterator()
        while (groupedCursor.hasNext()) {
            List<Map<String, Object>> sectionRows = groupedCursor.next()
            sizes.add(Integer.valueOf(sectionRows.size()))
        }
        List<Integer> allowance = shareBudget(sizes, MAX_ROWS)

        List<String> cutSections = new ArrayList<String>()
        for (int i = 0; i < grouped.size(); i++) {
            if (grouped.get(i).size() > allowance.get(i).intValue()) {
                cutSections.add(str(kept.get(i), "label", "Section"))
            }
        }
        if (!cutSections.isEmpty()) {
            outcome.warnings.add("Cut to " + String.valueOf(MAX_ROWS) + " of " +
                String.valueOf(rows.size()) + " rows, in: " + cutSections.join(", "))
            out.append("<p><strong>This page is not complete.</strong> It carries ")
            out.append(String.valueOf(MAX_ROWS)).append(" of ").append(String.valueOf(rows.size()))
            out.append(" configuration items. Every section is on the page and keeps its ")
            out.append("heading; the ones whose rows were cut say so on their own heading, and ")
            out.append("those are: ").append(esc(cutSections.join(", "))).append(". ")
            out.append("What is cut is in the report itself and in its CSV and JSON output; it ")
            out.append("is missing from this page, not from the ").append(Pc.SUBJECT).append(".</p>")
        }

        Set<String> used = new LinkedHashSet<String>()
        for (int i = 0; i < grouped.size(); i++) {
            List<Map<String, Object>> sectionRows = grouped.get(i)
            int allowed = allowance.get(i).intValue()
            List<Map<String, Object>> visible = sectionRows.size() > allowed
                ? sectionRows.subList(0, allowed) : sectionRows
            boolean sectionCut = visible.size() < sectionRows.size()

            /* The heading is taken from the section node, because a section cut
             * to nothing still has to carry its own name. How it is worded and
             * what goes under it beside the table is each endpoint's own layout. */
            Map<String, Object> member = kept.get(i)
            String heading = sectionHeading(member)
            String countText = sectionCut
                ? String.valueOf(visible.size()) + " of " + Pc.plural(sectionRows.size(), "item") + ", the rest is cut"
                : Pc.plural(visible.size(), "item")
            Map<String, String> summary = ConfigOverview.section(member, i, heading, countText)
            outcome.sections.add(summary)
            out.append(ConfigOverview.anchor(summary.get("anchor")))
            out.append(expandOpen(headingText(heading, countText)))
            out.append(sectionLead(member))
            if (sectionCut) {
                out.append("<p><strong>This section is not complete.</strong> It carries ")
                out.append(String.valueOf(visible.size())).append(" of ")
                out.append(String.valueOf(sectionRows.size())).append(" items.</p>")
            }
            out.append(sectionNotes(member))
            out.append(rowTableFor(visible, read, used, outcome, valuesRequested))
            out.append(expandClose())
        }

        /* A page with no table at all cannot be read back, and an unreadable page is
         * never overwritten - so an empty report would brick its own export on the
         * next run. The header alone is enough for the read to succeed. */
        if (grouped.isEmpty()) {
            out.append(rowTableFor(new ArrayList<Map<String, Object>>(), read, used, outcome, valuesRequested))
        }

        /* A remark whose row is gone is not deleted. The configuration it commented
         * on may come back, and even if it does not, an administrator's own words
         * are not this export's to discard. */
        List<String> orphans = new ArrayList<String>()
        if (read != null) {
            Iterator<Map.Entry<String, String>> entryCursor = read.remarks.entrySet().iterator()
            while (entryCursor.hasNext()) {
                Map.Entry<String, String> entry = entryCursor.next()
                if (!used.contains(entry.getKey())) {
                    orphans.add(entry.getKey())
                }
            }
        }
        if (!orphans.isEmpty()) {
            outcome.orphanKeys.addAll(orphans)
            out.append("<h2>Remarks without a matching item</h2>")
            out.append("<p>These remarks were carried over from the previous version of this page, ")
            out.append(orphanExplanation())
            out.append("They are kept here rather than dropped. Delete a row to be rid of it.</p>")
            out.append(expandOpen("Remarks without a matching item (" +
                Pc.plural(orphans.size(), "remark") + ")"))
            out.append("<table><tbody>")
            out.append(headerRow([COL_PATH, COL_REMARK]))
            Iterator<String> orphansCursor = orphans.iterator()
            while (orphansCursor.hasNext()) {
                String key = orphansCursor.next()
                out.append("<tr>").append(cell(esc(key)))
                out.append(cell(read.remarks.get(key))).append("</tr>")
            }
            out.append("</tbody></table>")
            out.append(expandClose())
        }

        List<String> notes = textsOf(request, "notes")
        if (!notes.isEmpty()) {
            out.append("<h2>Observations</h2>")
            out.append("<p>Nothing failed to read here. These are things worth knowing about ")
            out.append("the configuration itself.</p>")
            out.append(expandOpen("Observations (" + Pc.plural(notes.size(), "note") + ")"))
            out.append("<ul>")
            Iterator<String> notesCursor = notes.iterator()
            while (notesCursor.hasNext()) {
                String entry = notesCursor.next()
                out.append("<li>").append(esc(entry)).append("</li>")
            }
            out.append("</ul>")
            out.append(expandClose())
        }

        List<String> diagnostics = textsOf(request, "diagnostics")
        if (!diagnostics.isEmpty()) {
            out.append("<h2>Suppressed reads</h2>")
            out.append("<p>Each entry is a read that failed. It is not an absence of configuration.</p>")
            out.append(expandOpen("Suppressed reads (" + Pc.plural(diagnostics.size(), "failed read") + ")"))
            out.append("<ul>")
            Iterator<String> diagnosticsCursor = diagnostics.iterator()
            while (diagnosticsCursor.hasNext()) {
                String entry = diagnosticsCursor.next()
                out.append("<li>").append(esc(entry)).append("</li>")
            }
            out.append("</ul>")
            out.append(expandClose())
        }

        out.append("<p><em>").append(esc(pageMarker())).append("</em></p>")

        outcome.storage = out.toString()
        return outcome
    }

    /* Two sibling nodes can carry the same label - two grants of the same type under
     * one permission produce the identical path - and the path is the key a remark is
     * carried over by. Left alone, that key stamped one administrator's remark onto
     * every row sharing the path, counted it once per row, and on the run after that
     * the parser found the same path twice with text in both and refused to write
     * anything ever again. Fail-closed, so no text was lost, but the export bricked
     * itself two runs after the first remark. A repeated path therefore gets an
     * ordinal, which is stable as long as the configuration is. Where the rows of
     * an endpoint carry level labels too, suffixLevels moves the ordinal there. */
    static void makePathsUnique(List<Map<String, Object>> rows) {
        Map<String, Integer> seen = new LinkedHashMap<String, Integer>()
        Iterator<Map<String, Object>> rowsCursor = rows.iterator()
        while (rowsCursor.hasNext()) {
            Map<String, Object> row = rowsCursor.next()
            String path = str(row, "path", "")
            Integer count = seen.get(path)
            if (count == null) {
                seen.put(path, Integer.valueOf(1))
                continue
            }
            int next = count.intValue() + 1
            seen.put(path, Integer.valueOf(next))
            String suffix = " #" + String.valueOf(next)
            row.put("path", path + suffix)
            suffixLevels(row, suffix)
        }
    }

    /* ---- what the shared page renderer leaves to this product ----------- */

    /* The Jira page carries no property values and its tables need no word on
     * their shape beyond the column headers. */
    private static String pageIntro(boolean valuesRequested) {
        return ""
    }

    private static List<Map<String, Object>> flattenSection(Map<String, Object> section) {
        List<Map<String, Object>> sectionRows = new ArrayList<Map<String, Object>>()
        flatten(section, "", sectionRows)
        return sectionRows
    }

    /* The section node is the first row of its own table here, so its label is
     * the heading an administrator recognises from the report. */
    private static String sectionHeading(Map<String, Object> member) {
        return str(member, "label", "Section")
    }

    private static String headingText(String heading, String countText) {
        return heading + " (" + countText + ")"
    }

    private static String sectionLead(Map<String, Object> member) {
        return ""
    }

    private static String sectionNotes(Map<String, Object> member) {
        return ""
    }

    private static String rowTableFor(List<Map<String, Object>> rows, RemarkRead read, Set<String> used,
                                      ExportOutcome outcome, boolean valuesRequested) {
        return rowTable(rows, read, used, outcome)
    }

    private static String orphanExplanation() {
        return "but the configuration item they belong to is no longer in the project. "
    }

    private static String pageMarker() {
        return MARKER
    }

    /* A Jira row carries its identity in one Path string and has no level labels
     * for an ordinal to travel on. */
    private static void suffixLevels(Map<String, Object> row, String suffix) {
        // nothing to carry: the path above is the whole identity
    }

    static final String COL_LINK = "In Jira"

    static final String DEFAULT_TITLE_PREFIX = "Jira project configuration - "

    /* A deep scan of a large project runs into five figures of rows. Past this cap
     * the page would stop being readable and would start failing to save, so the
     * table is cut - and the cut is stated in the page itself, because a shortened
     * table that looks complete is worse than no table. */
    /* Ten seconds to reach the far side, two minutes to let it finish. The asymmetry
     * is deliberate: an unreachable Confluence should fail fast, a busy one should be
     * waited for.
     *
     * They live on this class rather than at script level because a typed variable
     * declared at the top level of a Groovy script is a local of run() and is not
     * visible inside the script's own methods. That compiles perfectly and then
     * fails at runtime with MissingPropertyException, inside a catch block that
     * would have reported it as "the call to Confluence failed". */
    static final int CONNECT_TIMEOUT_MS = 10000
    static final int READ_TIMEOUT_MS = 120000

    static String title(String projectKey) {
        String key = projectKey == null ? "" : projectKey.trim()
        String candidate = DEFAULT_TITLE_PREFIX + (key.isEmpty() ? "unknown project" : key)
        return candidate.length() > MAX_TITLE_CHARS ? candidate.substring(0, MAX_TITLE_CHARS) : candidate
    }

    /* ---- Parent position ---------------------------------------------------- */

    /* The direct parent named by a Confluence content response, kept apart from the
     * case where no ancestors arrived at all. Ancestors run from the root of the
     * space downwards, so the direct parent is the last entry that names an id.
     *
     * measured=true with a null parentId means the response carried an ancestor
     * array and it was empty, so the page sits at the top level of the space - a
     * real measurement. measured=false means the response carried no ancestor
     * array at all, which measures nothing and must never be read as "the page has
     * no parent". rowsOf is deliberately not used here: it answers an absent key
     * and an empty array with the same empty list, and that is the one distinction
     * this method exists to make. */
    static Map<String, Object> innermostAncestor(Map<String, Object> content) {
        Map<String, Object> out = new LinkedHashMap<String, Object>()
        out.put("measured", Boolean.FALSE)
        out.put("parentId", null)
        if (content == null) {
            return out
        }
        Object node = content.get("ancestors")
        if (!(node instanceof List)) {
            return out
        }
        out.put("measured", Boolean.TRUE)
        List<Object> rows = (List<Object>) node
        for (int i = rows.size() - 1; i >= 0; i--) {
            Object row = rows.get(i)
            if (!(row instanceof Map)) {
                continue
            }
            Object id = ((Map<String, Object>) row).get("id")
            if (id != null && !String.valueOf(id).trim().isEmpty()) {
                out.put("parentId", String.valueOf(id).trim())
                return out
            }
        }
        return out
    }

    /* Initial body of a parent created by this export. The detail remains on
     * its child page; the overview updater owns its separate managed table. */
    static final String PARENT_BODY = "<p>Container page for the Jira project configuration export. " +
        "It was created by that export because the chosen parent page did not exist yet. " +
        "The report itself is the child page below; this page maintains the configuration overview table.</p>"

    /* Space picker paging. 20 pages of 200 covers every instance we have seen;
     * past that the picker reports itself truncated rather than showing a short
     * list that looks complete. */
    static final int SPACE_PAGE_SIZE = 200
    static final int MAX_SPACE_PAGES = 20

    /* Child listing of the overview page for a rebuild. 25 is the documented
     * default of child/page; no maximum is documented, and the next link absorbs
     * a smaller server cap. 20 pages of 25 children, then the list is truncated. */
    static final int CHILD_PAGE_SIZE = 25
    static final int MAX_CHILD_PAGES = 20

    /* A CQL string literal ends at a quote, and CQL documents "*" and "?" as
     * wildcards and "~" as an operator character, but documents no escaping rule
     * for literals. Everything that could change the meaning of a query is
     * therefore removed rather than escaped, and the caller appends the one
     * wildcard it wants - which also makes a leading wildcard impossible, as the
     * CQL text-search documentation requires. */
    static final String CQL_STRIP = "\"\\*?~\n\r"

    static String cqlTerm(String value) {
        if (value == null) {
            return ""
        }
        StringBuilder out = new StringBuilder()
        for (int i = 0; i < value.length(); i++) {
            String character = value.substring(i, i + 1)
            out.append(CQL_STRIP.contains(character) ? " " : character)
        }
        return out.toString().trim()
    }

    /* A space key is an identifier, not a search term, and must never go through
     * cqlTerm(): that sanitiser drops "~", so the personal space "~cfaysal"
     * silently became the key "cfaysal", which exists nowhere. Confluence then
     * answers zero hits and no error, and the mistake is invisible. The key is
     * therefore checked instead of cleaned, and a key that fails the check is
     * refused by name rather than searched for in a mangled form.
     *
     * The set below is a whitelist. A leading "~" marks a personal space; after
     * it stands the user key, which is not documented to be alphanumeric, so the
     * punctuation user keys are known to carry is admitted as well. Nothing in
     * the set can end a CQL string literal or act as a wildcard, which is what
     * cqlTerm() was protecting against in the first place. */
    static final String SPACE_KEY_CHARS =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZ" + "abcdefghijklmnopqrstuvwxyz" + "0123456789" + "_-.@"

    /* Empty on success, otherwise the reason in words. A reason rather than a
     * boolean, so the caller can name the offending value AND say what is wrong
     * with it - "invalid space key" sends an administrator guessing. */
    static String spaceKeyProblem(String value) {
        String key = value == null ? "" : value.trim()
        if (key.isEmpty()) {
            return "it is empty"
        }
        String body = key.startsWith("~") ? key.substring(1) : key
        if (body.isEmpty()) {
            return "a personal space key carries the user key after the tilde, \"~\" on its own is not a key"
        }
        for (int i = 0; i < body.length(); i++) {
            String character = body.substring(i, i + 1)
            if (SPACE_KEY_CHARS.contains(character)) {
                continue
            }
            if (character == "~") {
                return "only a leading tilde is allowed, and it marks a personal space"
            }
            if (character.trim().isEmpty()) {
                return "a space key contains no whitespace"
            }
            return "the character \"" + character + "\" is not allowed in a space key"
        }
        return ""
    }

    /* Reads every remark table on the page, not just the first one: the
     * orphaned-remark table is a second table and its notes have to survive
     * as well. Anything unexpected is FAILED, never an empty success. */
    static RemarkRead parseRemarks(String storage) {
        RemarkRead read = new RemarkRead()

        try {
            String refusal = unreadablePage(storage)
            if (refusal != null) {
                return read.fail(refusal)
            }

            int tablesMatched = 0
            java.util.regex.Matcher bodyMatcher = TBODY.matcher(storage)

            while (bodyMatcher.find()) {
                List<String> rows = tableRows(bodyMatcher.group(1))
                if (rows.isEmpty()) {
                    continue
                }

                List<String> header = cellsOf(rows.get(0))
                int keyIndex = headerIndex(header, COL_PATH)
                int remarkIndex = headerIndex(header, COL_REMARK)
                if (keyIndex < 0 || remarkIndex < 0) {
                    continue
                }
                tablesMatched++

                int required = Math.max(keyIndex, remarkIndex) + 1
                for (int i = 1; i < rows.size(); i++) {
                    List<String> cells = cellsOf(rows.get(i))
                    if (cells.isEmpty()) {
                        continue
                    }
                    String tooShort = shortRow(i, cells, required)
                    if (tooShort != null) {
                        return read.fail(tooShort)
                    }

                    String key = plainText(cells.get(keyIndex))
                    String remarkHtml = cells.get(remarkIndex).trim()
                    if (key.isEmpty() || isEmptyCell(remarkHtml) || isRemarkSeed(remarkHtml)) {
                        continue
                    }
                    if (read.remarks.containsKey(key)) {
                        return read.fail("Path \"" + key + "\" carries more than one remark on the existing page. That is ambiguous; nothing is written.")
                    }
                    read.remarks.put(key, remarkHtml)
                }
            }

            if (tablesMatched == 0) {
                return read.fail("No table with the columns \"" + COL_PATH + "\" and \"" + COL_REMARK +
                    "\" was found on the existing page. The read is inconclusive; nothing is written.")
            }

            read.outcome = RemarkRead.PARSED
            return read
        } catch (Throwable error) {
            return read.fail("The remark read failed (" + errorDetail(error) + "); nothing is written.")
        }
    }

    /* ---- Payload accessors (the POST body is JSON, so nothing is assumed) --- */

    static long lng(Map<String, Object> source, String key) {
        Object raw = source == null ? null : source.get(key)
        if (raw instanceof Number) {
            return ((Number) raw).longValue()
        }
        if (raw == null) {
            return 0L
        }
        try {
            return Long.parseLong(raw.toString().trim())
        } catch (NumberFormatException ignored) {
            return 0L
        }
    }

    /* A payload figure, formatted the way the report itself formats it. */
    static String numberOf(Map<String, Object> source, String key, Locale locale) {
        return Pc.number(Long.valueOf(lng(source, key)), locale)
    }

    /* ---- Rendering ---------------------------------------------------------- */

    /* The path is the carry-over key, so it has to be stable across runs. It is
     * built from labels rather than from ids because an administrator who renames a
     * scheme expects the remark to follow the name they see, and because the same
     * report has to work on an instance where ids differ. */
    static void flatten(Map<String, Object> node, String parentPath, List<Map<String, Object>> rows) {
        if (node == null) {
            return
        }
        String label = str(node, "label", "")
        String path = parentPath.isEmpty() ? label : parentPath + " > " + label
        Map<String, Object> row = new LinkedHashMap<String, Object>()
        row.put("path", path)
        row.put("label", label)
        row.put("value", str(node, "value", ""))
        row.put("state", str(node, "state", "read"))
        row.put("deepLink", str(node, "deepLink", null))
        row.put("linkNote", str(node, "linkNote", null))
        rows.add(row)
        Iterator<Map<String, Object>> childCursor = rowsOf(node, "children").iterator()
        while (childCursor.hasNext()) {
            Map<String, Object> child = childCursor.next()
            flatten(child, path, rows)
        }
    }

    static String stateText(String state) {
        if ("unreadable".equals(state)) {
            return "could not be read"
        }
        if ("absent".equals(state)) {
            return "not configured"
        }
        if ("truncated".equals(state)) {
            return "shortened"
        }
        return ""
    }

    /* One table per section, so each of them can sit inside its own collapsed
     * macro. The remark carry-over is unaffected by the split: the read scans every
     * table on the page and keys on the path, which is unique page-wide.
     *
     * NOTE: this is still the flat form the HTML view was built out of - one row per
     * node, containment carried in a path string, an Item column. The HTML view no
     * longer works that way. Bringing the two back into line is deliberately blocked
     * on proving the remark carry-over against a live instance first, because this
     * is the one path that can lose an administrator's own text. */
    static String rowTable(List<Map<String, Object>> rows, RemarkRead read,
                           Set<String> used, ExportOutcome outcome) {
        StringBuilder out = new StringBuilder("<table><tbody>")
        out.append(headerRow([COL_PATH, COL_ITEM, COL_VALUE, COL_STATE, COL_LINK, COL_REMARK]))
        Iterator<Map<String, Object>> rowCursor = rows.iterator()
        while (rowCursor.hasNext()) {
            Map<String, Object> row = rowCursor.next()
            String path = str(row, "path", "")
            String remark = read == null ? null : read.remarks.get(path)
            if (remark != null) {
                used.add(path)
                outcome.remarksCarried++
            }
            out.append("<tr>")
            out.append(cell(esc(path)))
            out.append(cell(esc(str(row, "label", ""))))
            out.append(cell(esc(str(row, "value", ""))))
            out.append(cell(esc(stateText(str(row, "state", "read")))))
            out.append(cell(linkCell(str(row, "deepLink", null), str(row, "linkNote", null))))
            out.append(cell(remark == null ? REMARK_SEED : remark))
            out.append("</tr>")
        }
        return out.append("</tbody></table>").toString()
    }

}

class ConfigOverview {
    static String prefix(String product) { 'cfcon-overview-' + product + '-' }
    static String anchor(String name) {
        '<ac:structured-macro ac:name="anchor"><ac:parameter ac:name="">' + Cx.esc(name) +
            '</ac:parameter></ac:structured-macro>'
    }
    static String marker(String product, String part) { '<p>' + anchor(prefix(product) + part) + '</p>' }
    static String encode(String key) { Base64.urlEncoder.withoutPadding().encodeToString(key.getBytes('UTF-8')) }
    static Map<String, String> section(Map node, int index, String label, String count) {
        String key = Cx.str(node, 'kind', 'section-' + index)
        [key: key, column: Pc.humanKind(key, null), label: label,
         anchor: 'cfcon-config-section-' + encode(key), count: count]
    }
    static java.util.regex.Pattern anchors(String namePattern) {
        java.util.regex.Pattern.compile('(?s)(?:<p\\b[^>]*>\\s*)?<ac:structured-macro\\b(?=[^>]*\\bac:name="anchor")[^>]*>\\s*' +
            '<ac:parameter\\b[^>]*>\\s*(' + namePattern + ')\\s*</ac:parameter>\\s*</ac:structured-macro>(?:\\s*</p>)?')
    }
    static List<Map<String, Object>> matches(String body, String namePattern) {
        List<Map<String, Object>> result = []
        def matcher = anchors(namePattern).matcher(body)
        while (matcher.find()) { result.add([start: matcher.start(), end: matcher.end(), name: matcher.group(1)]) }
        result
    }
    static String attr(String markup, String name) {
        def matcher = java.util.regex.Pattern.compile('(?:^|\\s)' + java.util.regex.Pattern.quote(name) + '\\s*=\\s*"([^"]*)"').matcher(markup)
        if (!matcher.find()) { return null }
        decode(matcher.group(1))
    }
    /* Inverse of Cx.esc, named and numeric, so text an editor re-serialised still reads as written. */
    static String decode(String markup) {
        Map<String, String> entities = [amp: '&', lt: '<', gt: '>', quot: '"', apos: "'"]
        markup.replaceAll(/&(#(?:x[0-9a-fA-F]+|[0-9]+)|amp|lt|gt|quot|apos);/) { String encoded, String entity ->
            if (entities.containsKey(entity)) { return entities.get(entity) }
            boolean hex = entity.startsWith('#x')
            new String(Character.toChars(Integer.parseInt(entity.substring(hex ? 2 : 1), hex ? 16 : 10)))
        }
    }
    static String text(String cell) { Cx.plainText(anchors('[^<]*').matcher(cell).replaceAll('')) }
    static Map<String, String> rowIdentity(List<String> cells, String product, String space) {
        List<Map<String, Object>> marks = matches(cells.get(0), java.util.regex.Pattern.quote(prefix(product) + 'row-') + '[0-9]+')
        def resource = java.util.regex.Pattern.compile('<ri:page\\b[^>]*/>').matcher(cells.get(0))
        if (marks.size() != 1 || !resource.find()) { throw new IllegalArgumentException('the row anchor or page link is missing or ambiguous.') }
        String target = resource.group()
        if (resource.find()) { throw new IllegalArgumentException('the row has multiple page targets.') }
        String title = attr(target, 'ri:content-title')
        /* ri:space-key is optional in storage format; omitted (or empty) means the containing page's space. */
        String linkSpace = attr(target, 'ri:space-key') ?: space
        if (!title) { throw new IllegalArgumentException('the page link has no ri:content-title.') }
        String name = (String) marks.get(0).name
        [id: name.substring((prefix(product) + 'row-').length()), title: title, space: linkSpace]
    }
    /* Row errors name the position and anchor, so an admin can find the cell to fix. */
    static IllegalArgumentException rowError(int position, List<String> cells, String product, String reason) {
        List<Map<String, Object>> marks = matches(cells.get(0), java.util.regex.Pattern.quote(prefix(product) + 'row-') + '[0-9]+')
        new IllegalArgumentException('Overview row ' + position + (marks.size() == 1 ? ' (' + marks.get(0).name + ')' : '') + ': ' + reason)
    }
    static Map<String, Object> read(String body, String product, String space) {
        if (body == null) { throw new IllegalArgumentException('Overview body could not be read.') }
        if (!space) { throw new IllegalArgumentException('Overview space is unknown.') }
        if (body.contains('cfcon-space-config-export/1') || body.contains('cfcon-project-config-export/1')) {
            throw new IllegalArgumentException('A detail export cannot be used as its own overview.')
        }
        List<Map<String, Object>> starts = matches(body, java.util.regex.Pattern.quote(prefix(product) + 'start'))
        List<Map<String, Object>> ends = matches(body, java.util.regex.Pattern.quote(prefix(product) + 'end'))
        if (starts.isEmpty() && ends.isEmpty() && !body.contains(prefix(product))) {
            return [before: body, after: '', columns: [], rows: []]
        }
        if (starts.size() != 1 || ends.size() != 1 || (starts.get(0).end as int) > (ends.get(0).start as int)) {
            throw new IllegalArgumentException('Overview table markers are missing, duplicated or out of order.')
        }
        String block = body.substring(starts.get(0).end as int, ends.get(0).start as int)
        def table = java.util.regex.Pattern.compile('(?s)^\\s*<table\\b[^>]*>\\s*<tbody\\b[^>]*>(.*?)</tbody>\\s*</table>\\s*$').matcher(block)
        if (!table.matches()) { throw new IllegalArgumentException('Overview table is malformed.') }
        String tableBody = table.group(1)
        if (tableBody.contains('<table')) { throw new IllegalArgumentException('Overview table is nested.') }
        List<List<String>> rows = []
        def rowMatcher = Cx.ROW.matcher(tableBody)
        int consumed = 0
        while (rowMatcher.find()) {
            if (!tableBody.substring(consumed, rowMatcher.start()).trim().isEmpty()) { throw new IllegalArgumentException('Unexpected overview table content.') }
            String row = rowMatcher.group(1)
            String where = rows.isEmpty() ? 'Overview header row' : 'Overview row ' + rows.size()
            if (row =~ /(?i)\b(?:rowspan|colspan)\s*=/) { throw new IllegalArgumentException(where + ' uses merged cells, which cannot be updated safely.') }
            List<String> cells = Cx.cellsOf(row)
            if (cells.isEmpty()) { throw new IllegalArgumentException(where + ' has no cells.') }
            rows.add(cells)
            consumed = rowMatcher.end()
        }
        if (!tableBody.substring(consumed).trim().isEmpty() || rows.isEmpty()) { throw new IllegalArgumentException('Overview header is missing.') }
        List<String> header = rows.remove(0)
        List<Map<String, String>> columns = []
        Set<String> keys = [] as Set
        for (int i = 1; i < header.size(); i++) {
            List<Map<String, Object>> marks = matches(header.get(i), java.util.regex.Pattern.quote(prefix(product) + 'col-') + '[A-Za-z0-9_-]+')
            if (marks.size() != 1) { throw new IllegalArgumentException('Overview column identity is missing or ambiguous.') }
            String name = (String) marks.get(0).name
            byte[] decoded = Base64.urlDecoder.decode(name.substring((prefix(product) + 'col-').length()))
            String key = new String(decoded, 'UTF-8')
            if (!keys.add(key)) { throw new IllegalArgumentException('Overview contains duplicate columns.') }
            columns.add([key: key, html: header.get(i)])
        }
        if (text(header.get(0)) != (product == 'jira' ? 'Project' : 'Space')) {
            throw new IllegalArgumentException('Overview header is not this exporter\'s header.')
        }
        Set<String> ids = [] as Set
        Set<String> titles = [] as Set
        for (int i = 0; i < rows.size(); i++) {
            List<String> row = rows.get(i)
            if (row.size() != header.size()) { throw rowError(i + 1, row, product, 'the row has the wrong number of cells.') }
            Map<String, String> identity
            try { identity = rowIdentity(row, product, space) }
            catch (IllegalArgumentException error) { throw rowError(i + 1, row, product, error.getMessage()) }
            if (!ids.add(identity.id) || !titles.add(identity.space.toLowerCase(Locale.ROOT) + '\n' + identity.title.toLowerCase(Locale.ROOT))) {
                throw rowError(i + 1, row, product, 'the row repeats the export identity of an earlier row.')
            }
        }
        [before: body.substring(0, starts.get(0).start as int), after: body.substring(ends.get(0).end as int), columns: columns, rows: rows]
    }
    /* The export identities an overview already lists, so a list of projects or spaces can
     * mark what was exported before. Read only, through the same parse an update takes: a
     * table this exporter would refuse to update is refused here as well, never shown as
     * an overview without exports. */
    static List<Map<String, String>> exported(String body, String product, String space) {
        Map<String, Object> model = read(body, product, space)
        List<Map<String, String>> identities = []
        Iterator<List<String>> rowCursor = ((List<List<String>>) model.rows).iterator()
        while (rowCursor.hasNext()) {
            List<String> row = rowCursor.next()
            identities.add(rowIdentity(row, product, space))
        }
        identities
    }
    static String link(String title, String space, String label, String sectionAnchor) {
        '<ac:link' + (sectionAnchor ? ' ac:anchor="' + Cx.esc(sectionAnchor) + '"' : '') + '>' +
            '<ri:page ri:content-title="' + Cx.esc(title) + '" ri:space-key="' + Cx.esc(space) + '"/>' +
            '<ac:link-body>' + Cx.esc(label) + '</ac:link-body></ac:link>'
    }
    static String upsert(String body, String product, String pageId, String title, String space, String label, List<Map<String, String>> sections) {
        if (!(pageId ==~ /[0-9]+/) || !title || !space) { throw new IllegalArgumentException('Export page identity is incomplete.') }
        Map<String, Object> model = read(body, product, space)
        List<Map<String, String>> columns = (List<Map<String, String>>) model.columns
        List<List<String>> rows = (List<List<String>>) model.rows
        Map<String, Map<String, String>> byKey = [:]
        Iterator<Map<String, String>> sectionCursor = sections.iterator()
        while (sectionCursor.hasNext()) {
            Map<String, String> section = sectionCursor.next()
            if (byKey.put(section.key, section) != null) { throw new IllegalArgumentException('Export contains duplicate section identities.') }
            if (!columns.any { it.key == section.key }) {
                columns.add([key: section.key, html: anchor(prefix(product) + 'col-' + encode(section.key)) + Cx.esc(section.column)])
                rows.each { it.add('') }
            }
        }
        List<Integer> found = []
        for (int i = 0; i < rows.size(); i++) {
            Map<String, String> identity = rowIdentity(rows.get(i), product, space)
            if (identity.id == pageId || (identity.space.equalsIgnoreCase(space) && identity.title.equalsIgnoreCase(title))) { found.add(i) }
        }
        if (found.size() > 1) { throw new IllegalArgumentException('Export name and page ID match different overview rows.') }
        List<String> row = [anchor(prefix(product) + 'row-' + pageId) + link(title, space, label, null)]
        Iterator<Map<String, String>> columnsCursor = columns.iterator()
        while (columnsCursor.hasNext()) {
            Map<String, String> column = columnsCursor.next()
            Map<String, String> section = byKey.get(column.key)
            row.add(section == null ? '' : link(title, space, section.label + ' (' + section.count + ')', section.anchor))
        }
        if (found.isEmpty()) { rows.add(row) } else { rows.set(found.get(0), row) }
        StringBuilder out = new StringBuilder(model.before.toString())
        out.append(marker(product, 'start')).append('<table><tbody><tr><th>').append(product == 'jira' ? 'Project' : 'Space').append('</th>')
        columns.each { out.append('<th>').append(it.html).append('</th>') }
        out.append('</tr>')
        rows.each { cells ->
            out.append('<tr>')
            cells.each { out.append('<td>').append(it).append('</td>') }
            out.append('</tr>')
        }
        out.append('</tbody></table>').append(marker(product, 'end')).append(model.after).toString()
    }
    static boolean confirmed(String body, String product, String pageId, String title, String space, String label, List<Map<String, String>> sections) {
        Map<String, Object> model = read(body, product, space)
        List<Map<String, String>> columns = (List<Map<String, String>>) model.columns
        List<List<String>> rows = (List<List<String>>) model.rows
        List<String> row = rows.find { rowIdentity(it, product, space).id == pageId }
        if (row == null) { return false }
        Map<String, String> identity = rowIdentity(row, product, space)
        if (identity.title != title || identity.space != space || text(row.get(0)) != Cx.plainText(Cx.esc(label))) { return false }
        Iterator<Map<String, String>> sectionCursor = sections.iterator()
        while (sectionCursor.hasNext()) {
            Map<String, String> section = sectionCursor.next()
            int column = columns.findIndexOf { it.key == section.key }
            if (column < 0) { return false }
            String cell = row.get(column + 1)
            def resource = java.util.regex.Pattern.compile('<ri:page\\b[^>]*/>').matcher(cell)
            def target = java.util.regex.Pattern.compile('<ac:link\\b[^>]*>').matcher(cell)
            if (text(cell) != Cx.plainText(Cx.esc(section.label + ' (' + section.count + ')')) || !resource.find() || !target.find() ||
                attr(resource.group(), 'ri:content-title') != title || (attr(resource.group(), 'ri:space-key') ?: space) != space ||
                attr(target.group(), 'ac:anchor') != section.anchor) { return false }
        }
        true
    }
    /* A section anchor is written immediately before its Expand, and the Expand title is the overview cell text. */
    static final java.util.regex.Pattern SECTION_EXPAND = java.util.regex.Pattern.compile(
        '(?s)\\s*<ac:structured-macro\\b(?=[^>]*\\bac:name="expand")[^>]*>\\s*<ac:parameter\\b(?=[^>]*\\bac:name="title")[^>]*>(.*?)</ac:parameter>')
    /* The label and sections upsert received when this detail page was exported, read back off the page itself.
     * Anything that does not parse exactly refuses the page: a guessed row is worse than a missing one. */
    static Map<String, Object> detail(String body, String product) {
        String own = product == 'jira' ? 'cfcon-project-config-export/1' : 'cfcon-space-config-export/1'
        String foreign = product == 'jira' ? 'cfcon-space-config-export/1' : 'cfcon-project-config-export/1'
        String noun = product == 'jira' ? 'project' : 'space'
        if (body == null || !body.contains(own)) {
            throw new IllegalArgumentException(body != null && body.contains(foreign)
                ? 'The page is an export of the other product; rebuild it from that endpoint.'
                : 'The page does not carry the ' + product + ' export marker.')
        }
        def header = java.util.regex.Pattern.compile('(?s)<p>Complete configuration of ' + noun + ' <strong>(.*?)</strong> \\(').matcher(body)
        if (!header.find()) { throw new IllegalArgumentException('The page header names no ' + noun + '.') }
        /* The renderer writes "unknown" when the payload had no name; the row label then came from elsewhere. */
        String label = decode(header.group(1))
        if (label == 'unknown') { throw new IllegalArgumentException('The ' + noun + ' name is not on the page.') }
        List<Map<String, String>> sections = []
        Set<String> keys = [] as Set
        Iterator<Map<String, Object>> markCursor = matches(body, 'cfcon-config-section-[A-Za-z0-9_-]+').iterator()
        while (markCursor.hasNext()) {
            Map<String, Object> mark = markCursor.next()
            String name = (String) mark.name
            def heading = SECTION_EXPAND.matcher(body)
            heading.region(mark.end as int, body.length())
            if (!heading.lookingAt()) { throw new IllegalArgumentException('Section anchor ' + name + ' is not followed by its heading.') }
            /* The count never contains a parenthesis, so the label ends at the LAST " (", as in memberLabelOf. */
            String title = decode(heading.group(1))
            int cut = title.lastIndexOf(' (')
            if (cut < 0 || !title.endsWith(')')) { throw new IllegalArgumentException('Section heading "' + title + '" has no count.') }
            String key = new String(Base64.urlDecoder.decode(name.substring('cfcon-config-section-'.length())), 'UTF-8')
            if (!keys.add(key)) { throw new IllegalArgumentException('The page repeats section ' + key + '.') }
            sections.add(section([kind: key], sections.size(), title.substring(0, cut), title.substring(cut + 2, title.length() - 1)))
        }
        [label: label, sections: sections]
    }
    /* Adds a row only for a page the overview does not know yet. A row with the same page ID, or with the same
     * title and another page ID, is left exactly as it is: a rebuild restores what is missing, it never decides
     * between two pages. Entries are [id, title, label, sections]; results keep their order. */
    static Map<String, Object> rebuild(String body, String product, String space, List<Map<String, Object>> entries) {
        String merged = body
        List<Map<String, Object>> results = []
        int added = 0
        Iterator<Map<String, Object>> entriesCursor = entries.iterator()
        while (entriesCursor.hasNext()) {
            Map<String, Object> entry = entriesCursor.next()
            String id = (String) entry.get('id')
            String title = (String) entry.get('title')
            Map<String, Object> result = [pageId: id, title: title, result: 'skipped', reason: null]
            results.add(result)
            boolean present = false
            String claimed = null
            Iterator<List<String>> rowCursor = ((List<List<String>>) read(merged, product, space).rows).iterator()
            while (rowCursor.hasNext()) {
                List<String> row = rowCursor.next()
                Map<String, String> identity = rowIdentity(row, product, space)
                if (identity.id == id) { present = true }
                else if (identity.space.equalsIgnoreCase(space) && identity.title.equalsIgnoreCase(title)) { claimed = identity.id }
            }
            if (present) {
                result.put('result', 'present')
                result.put('reason', 'The overview already has a row for this page; it is left as it is.')
            } else if (claimed != null) {
                result.put('reason', 'A row with this title already points to page ' + claimed + '.')
            } else {
                try {
                    merged = upsert(merged, product, id, title, space, (String) entry.get('label'), (List<Map<String, String>>) entry.get('sections'))
                    result.put('result', 'added')
                    added++
                } catch (IllegalArgumentException error) { result.put('reason', error.getMessage()) }
            }
        }
        [body: merged, results: results, added: added]
    }
}

class OverviewExport {
    static Map maintain(String product, String parentId, String pageId, String title, String space, String label,
                        List<Map<String, String>> sections, Closure reader, Closure writer) {
        if (!parentId) { return [state: 'skipped', reason: 'No overview page was selected.'] }
        String stage = 'read'
        try {
            Map page = (Map) reader.call()
            Object pageVersion = page.version
            if (page.ok != Boolean.TRUE || page.id != parentId || page.spaceKey != space || page.title == null ||
                !(pageVersion instanceof Number) || ((Number) pageVersion).intValue() < 1 || page.storage == null || parentId == pageId) {
                return [state: 'failed', reason: 'Overview identity, body or version could not be confirmed. ' + (page.error ?: '')]
            }
            String merged = ConfigOverview.upsert(page.storage.toString(), product, pageId, title, space, label, sections)
            stage = 'write'
            Map saved
            try { saved = (Map) writer.call(page, merged) }
            catch (Exception error) { saved = [ok: false, error: Cx.errorDetail(error)] }
            if (saved.refused == Boolean.TRUE) { return [state: 'failed', reason: 'Overview write was refused: ' + (saved.error ?: 'write refused')] }
            stage = 'verify'
            Map measured = (Map) reader.call()
            Object measuredVersion = measured.version
            if (measured.ok != Boolean.TRUE || measured.id != parentId || measured.spaceKey != space ||
                !(measuredVersion instanceof Number) || ((Number) measuredVersion).intValue() <= ((Number) pageVersion).intValue() ||
                !ConfigOverview.confirmed(measured.storage as String, product, pageId, title, space, label, sections)) {
                return [state: 'unknown', reason: 'Overview row could not be confirmed after the write. ' + (saved.error ?: '')]
            }
            [state: 'updated', reason: null, pageId: parentId, pageVersion: measured.version]
        } catch (Exception error) {
            [state: stage == 'verify' ? 'unknown' : 'failed', reason: 'Overview ' + stage + ': ' + Cx.errorDetail(error)]
        }
    }
    /* Same stages as maintain, but for all missing rows at once: one merged body, ONE save, so a parent with many
     * children holds one optimistic-lock window instead of one per row. Each added row is still confirmed on its
     * own after the readback. Every entry gets a result, also when nothing was written. */
    static Map rebuild(String product, String parentId, String space, List<Map<String, Object>> entries,
                       Closure reader, Closure writer) {
        String stage = 'read'
        List<Map<String, Object>> results = untouched(entries, 'Nothing was written: the overview was not updated.')
        try {
            Map page = (Map) reader.call()
            Object pageVersion = page.version
            if (page.ok != Boolean.TRUE || page.id != parentId || page.spaceKey != space || page.title == null ||
                !(pageVersion instanceof Number) || ((Number) pageVersion).intValue() < 1 || page.storage == null) {
                return [state: 'failed', reason: 'Overview identity, body or version could not be confirmed. ' + (page.error ?: ''), results: results]
            }
            Map<String, Object> merged = ConfigOverview.rebuild(page.storage.toString(), product, space, entries)
            results = (List<Map<String, Object>>) merged.results
            if (((Number) merged.added).intValue() == 0) {
                return [state: 'unchanged', reason: null, pageId: parentId, pageVersion: pageVersion, results: results]
            }
            stage = 'write'
            Map saved
            try { saved = (Map) writer.call(page, merged.body) }
            catch (Exception error) { saved = [ok: false, error: Cx.errorDetail(error)] }
            if (saved.refused == Boolean.TRUE) {
                mark(results, 'added', 'skipped', 'The overview write was refused.')
                return [state: 'failed', reason: 'Overview write was refused: ' + (saved.error ?: 'write refused'), results: results]
            }
            stage = 'verify'
            Map measured = (Map) reader.call()
            Object measuredVersion = measured.version
            boolean saveSeen = measured.ok == Boolean.TRUE && measured.id == parentId && measured.spaceKey == space &&
                measuredVersion instanceof Number && ((Number) measuredVersion).intValue() > ((Number) pageVersion).intValue()
            int unconfirmed = 0
            for (int i = 0; i < results.size(); i++) {
                Map<String, Object> result = results.get(i)
                Map<String, Object> entry = entries.get(i)
                if (result.get('result') != 'added') { continue }
                if (!saveSeen || !ConfigOverview.confirmed(measured.storage as String, product, (String) entry.get('id'),
                        (String) entry.get('title'), space, (String) entry.get('label'), (List<Map<String, String>>) entry.get('sections'))) {
                    result.put('result', 'unconfirmed')
                    result.put('reason', 'The row could not be confirmed after the write.')
                    unconfirmed++
                }
            }
            if (unconfirmed > 0) {
                return [state: 'unknown', reason: 'Overview rows could not be confirmed after the write. ' + (saved.error ?: ''),
                        pageId: parentId, pageVersion: measuredVersion, results: results]
            }
            [state: 'updated', reason: null, pageId: parentId, pageVersion: measuredVersion, results: results]
        } catch (Exception error) {
            /* After the save was sent, an added row is unconfirmed, never "not written". */
            mark(results, 'added', stage == 'verify' ? 'unconfirmed' : 'skipped', 'Overview ' + stage + ': ' + Cx.errorDetail(error))
            [state: stage == 'verify' ? 'unknown' : 'failed', reason: 'Overview ' + stage + ': ' + Cx.errorDetail(error), results: results]
        }
    }
    static List<Map<String, Object>> untouched(List<Map<String, Object>> entries, String reason) {
        List<Map<String, Object>> results = []
        Iterator<Map<String, Object>> entriesCursor = entries.iterator()
        while (entriesCursor.hasNext()) {
            Map<String, Object> entry = entriesCursor.next()
            results.add([pageId: entry.get('id'), title: entry.get('title'), result: 'skipped', reason: reason] as Map<String, Object>)
        }
        results
    }
    static void mark(List<Map<String, Object>> results, String from, String to, String reason) {
        Iterator<Map<String, Object>> resultsCursor = results.iterator()
        while (resultsCursor.hasNext()) {
            Map<String, Object> result = resultsCursor.next()
            if (result.get('result') == from) { result.put('result', to); result.put('reason', reason) }
        }
    }
    /* Per-result totals for the endpoint response; a result value nobody counted would vanish from the summary. */
    static Map<String, Integer> counts(List<Map<String, Object>> pages) {
        Map<String, Integer> totals = [added: 0, present: 0, skipped: 0, unread: 0, unconfirmed: 0]
        Iterator<Map<String, Object>> pagesCursor = pages.iterator()
        while (pagesCursor.hasNext()) {
            Map<String, Object> page = pagesCursor.next()
            String result = String.valueOf(page.get('result'))
            totals.put(result, (totals.get(result) ?: 0) + 1)
        }
        totals
    }
    /* The answer of an overview rebuild. The rebuild results are merged into the
     * parsed child pages first, so every page reports what happened to it. `where`
     * names the target, the parent, its children and whether that list was cut,
     * in the order the answer carries them; a rebuild is complete only when the
     * list was not cut and every child page was read. */
    static Map<String, Object> rebuildAnswer(Map<String, Object> where, Map rebuild,
                                             List<Map<String, Object>> parsedPages, List<Map<String, Object>> pages) {
        List<Map<String, Object>> results = (List<Map<String, Object>>) rebuild.get('results')
        for (int i = 0; i < parsedPages.size(); i++) {
            parsedPages.get(i).putAll(results.get(i))
        }
        Map<String, Integer> totals = counts(pages)
        Map<String, Object> payload = new LinkedHashMap<String, Object>()
        payload.put('ok', Boolean.TRUE)
        payload.put('action', 'rebuild-overview')
        payload.putAll(where)
        payload.put('complete', Boolean.valueOf(where.get('truncated') != Boolean.TRUE && totals.get('unread') == 0))
        payload.put('overview', [state: rebuild.get('state'), reason: rebuild.get('reason'),
            pageVersion: rebuild.get('pageVersion')])
        payload.put('pages', pages)
        payload.put('counts', totals)
        payload
    }
}

/* The minimal report: one managed table on the selected overview page, one row per
 * project or space, with the inventory columns of the requirement. The generated
 * columns carry a column anchor and are rewritten by every export; every other
 * column is the administrators' (topics, Themengebiete) and is kept verbatim, cell
 * by cell, keyed by the row anchor that holds the project or space key. Pure and
 * identical in both endpoints; the product names the column set. */
class MinimalReport {
    static final String GONE = 'NO LONGER EXISTS'
    /* The topic columns a new table starts with, as in the requirement. */
    static final List<String> DEFAULT_TOPICS = ['Themengebiet 1', 'Themengebiet 2']
    static final String NOTE = 'Generated by the minimal report. The generated columns are rewritten by every export. ' +
        'Every other column is yours: add, rename and fill in topics (Themengebiete) here, they are kept.'
    static final String GONE_LOZENGE = '<ac:structured-macro ac:name="status"><ac:parameter ac:name="colour">Red</ac:parameter>' +
        '<ac:parameter ac:name="title">' + GONE + '</ac:parameter></ac:structured-macro>'
    static final java.util.regex.Pattern GONE_MARK = java.util.regex.Pattern.compile(
        '(?s)\\s*<ac:structured-macro\\b(?=[^>]*\\bac:name="status")[^>]*>(?:(?!</ac:structured-macro>).)*?' +
        java.util.regex.Pattern.quote(GONE) + '(?:(?!</ac:structured-macro>).)*?</ac:structured-macro>')
    static final java.util.regex.Pattern MERGED = java.util.regex.Pattern.compile('(?i)\\b(?:rowspan|colspan)\\s*=')
    static final int MAX_KEYS = 5000
    static final String PARENT_BODY = '<p>Overview page of the minimal report. It was created by that export because the ' +
        'chosen overview page did not exist yet. The table below is maintained by the export.</p>'

    /* Id and heading of every generated column, in table order. */
    static final List<List<String>> JIRA_COLUMNS = [
        ['key', 'Project key'], ['name', 'Projektname'], ['lead', 'Projekt-Lead'], ['admins', 'Projekt-Admins'],
        ['category', 'Projekt-Kategorie'], ['issues', 'Anzahl Issues'], ['lastUpdate', 'Last Issue Update'],
        ['apps', 'Verwendete Apps'], ['appFields', 'Anzahl App-Felder'], ['workflowExtensions', 'Anzahl Workflow-Erweiterungen']]
    static final List<List<String>> CONFLUENCE_COLUMNS = [
        ['key', 'Bereichskey'], ['name', 'Bereichsname'], ['description', 'Bereichsbeschreibung'], ['category', 'Kategorie'],
        ['admins', 'Administratoren'], ['pages', 'Anzahl Seiten'], ['apps', 'Verwendete Apps'],
        ['appMacros', 'Anzahl App-Makros'], ['userMacros', 'Anzahl User-Makros']]

    static boolean jira(String product) { product == 'jira' }
    static List<List<String>> columns(String product) { jira(product) ? JIRA_COLUMNS : CONFLUENCE_COLUMNS }
    static String prefix(String product) { 'cfcon-minimal-' + product + '-' }
    static String marker(String product, String part) { '<p>' + ConfigOverview.anchor(prefix(product) + part) + '</p>' }
    static String encode(String key) { Base64.urlEncoder.withoutPadding().encodeToString(key.getBytes('UTF-8')) }
    static String href(String product, String baseUrl, String key) {
        if (baseUrl == null || baseUrl.trim().isEmpty() || key == null || key.trim().isEmpty()) { return null }
        String base = baseUrl.trim()
        while (base.endsWith('/')) { base = base.substring(0, base.length() - 1) }
        String path = URLEncoder.encode(key.trim(), 'UTF-8').replace('+', '%20')
        jira(product) ? base + '/projects/' + path + '/issues' : base + '/display/' + path + '/'
    }

    /* One payload value: [value: text or list, state: read|absent|failed|partial|notMeasured, note].
     * A failed or unmeasured read says so in the cell; it is never written as empty or zero. */
    static String shown(Object raw) {
        Map<String, Object> entry = raw instanceof Map ? (Map<String, Object>) raw : ([value: raw] as Map<String, Object>)
        Object content = entry.get('value')
        if (content instanceof Collection) {
            List<String> parts = []
            Iterator<?> contentCursor = ((Collection) content).iterator()
            while (contentCursor.hasNext()) {
                Object part = contentCursor.next()
                if (part != null && !String.valueOf(part).trim().isEmpty()) {
                    parts.add(String.valueOf(part).trim())
                }
            }
            return parts.join(', ')
        }
        content == null ? '' : String.valueOf(content).trim()
    }
    static String state(Object raw) {
        Object value = raw instanceof Map ? ((Map) raw).get('state') : null
        value == null ? 'read' : String.valueOf(value)
    }
    static String cell(String product, String baseUrl, String id, Object raw) {
        String state = state(raw)
        Object noteValue = raw instanceof Map ? ((Map) raw).get('note') : null
        String note = noteValue == null || String.valueOf(noteValue).trim().isEmpty() ? '' : ': ' + String.valueOf(noteValue).trim()
        if (state == 'failed') { return '<em>' + Cx.esc('unreadable' + note) + '</em>' }
        if (state == 'notMeasured') { return '<em>' + Cx.esc('not measured' + note) + '</em>' }
        if (state == 'absent') { return '' }
        String text = shown(raw)
        String body = Cx.esc(state == 'partial' && !text.isEmpty() ? text + ' *' : text)
        String link = id == 'key' ? href(product, baseUrl, text) : null
        link == null ? body : '<a href="' + Cx.esc(link) + '">' + body + '</a>'
    }
    /* The cell of one generated column; the key cell also carries the row anchor. */
    static String generated(String product, String baseUrl, String id, Map<String, Object> item) {
        String html = cell(product, baseUrl, id, item.get(id))
        id == 'key' ? ConfigOverview.anchor(prefix(product) + 'row-' + encode(shown(item.get('key')))) + html : html
    }

    /* The managed table, read fail-closed. Without a table: header is null. */
    static Map<String, Object> read(String body, String product) {
        if (body == null) { throw new IllegalArgumentException('The overview body could not be read.') }
        String pre = prefix(product)
        List<Map<String, Object>> starts = ConfigOverview.matches(body, java.util.regex.Pattern.quote(pre + 'start'))
        List<Map<String, Object>> ends = ConfigOverview.matches(body, java.util.regex.Pattern.quote(pre + 'end'))
        if (starts.isEmpty() && ends.isEmpty() && !body.contains(pre)) {
            return [before: body, after: '', header: null, ids: [:], rows: []] as Map<String, Object>
        }
        if (starts.size() != 1 || ends.size() != 1 || (starts.get(0).end as int) > (ends.get(0).start as int)) {
            throw new IllegalArgumentException('The minimal table markers are missing, duplicated or out of order.')
        }
        String block = body.substring(starts.get(0).end as int, ends.get(0).start as int)
        java.util.regex.Matcher table = java.util.regex.Pattern.compile(
            '(?s)^\\s*(?:<p>[^<]*</p>\\s*)?<table\\b[^>]*>\\s*<tbody\\b[^>]*>(.*?)</tbody>\\s*</table>\\s*$').matcher(block)
        if (!table.matches()) { throw new IllegalArgumentException('The minimal table is malformed.') }
        String tableBody = table.group(1)
        if (tableBody.contains('<table')) { throw new IllegalArgumentException('A table is nested inside the minimal table.') }
        List<List<String>> rows = []
        java.util.regex.Matcher rowMatcher = Cx.ROW.matcher(tableBody)
        int consumed = 0
        while (rowMatcher.find()) {
            if (!tableBody.substring(consumed, rowMatcher.start()).trim().isEmpty()) { throw new IllegalArgumentException('Unexpected content in the minimal table.') }
            if (MERGED.matcher(rowMatcher.group(1)).find()) { throw new IllegalArgumentException('The minimal table uses merged cells, which cannot be updated safely.') }
            rows.add(Cx.cellsOf(rowMatcher.group(1)))
            consumed = rowMatcher.end()
        }
        if (!tableBody.substring(consumed).trim().isEmpty() || rows.isEmpty()) { throw new IllegalArgumentException('The minimal table has no header.') }
        List<String> header = rows.remove(0)
        Map<String, Integer> ids = new LinkedHashMap<String, Integer>()
        for (int i = 0; i < header.size(); i++) {
            List<Map<String, Object>> marks = ConfigOverview.matches(header.get(i), java.util.regex.Pattern.quote(pre + 'col-') + '[A-Za-z0-9]+')
            if (marks.size() > 1) { throw new IllegalArgumentException('A heading of the minimal table carries more than one column anchor.') }
            if (marks.size() == 1) {
                String id = ((String) marks.get(0).name).substring((pre + 'col-').length())
                if (ids.put(id, Integer.valueOf(i)) != null) { throw new IllegalArgumentException('The generated column ' + id + ' appears twice.') }
            }
        }
        Iterator<List<String>> columnCursor = columns(product).iterator()
        while (columnCursor.hasNext()) {
            List<String> column = columnCursor.next()
            if (!ids.containsKey(column.get(0))) {
                throw new IllegalArgumentException('The generated column "' + column.get(1) + '" is missing from the minimal table. Restore it; nothing is written.')
            }
        }
        int keyColumn = ids.get('key').intValue()
        Set<String> keys = new HashSet<String>()
        for (int i = 0; i < rows.size(); i++) {
            List<String> row = rows.get(i)
            if (row.size() != header.size()) { throw new IllegalArgumentException('Row ' + (i + 1) + ' of the minimal table has ' + row.size() + ' cells under ' + header.size() + ' headings.') }
            String key = rowKey(row.get(keyColumn), product)
            if (key == null) { throw new IllegalArgumentException('Row ' + (i + 1) + ' of the minimal table has no row anchor in its key cell.') }
            if (!keys.add(key)) { throw new IllegalArgumentException('The key ' + key + ' has two rows in the minimal table.') }
        }
        [before: body.substring(0, starts.get(0).start as int), after: body.substring(ends.get(0).end as int),
         header: header, ids: ids, rows: rows] as Map<String, Object>
    }
    static String rowKey(String keyCell, String product) {
        List<Map<String, Object>> marks = ConfigOverview.matches(keyCell, java.util.regex.Pattern.quote(prefix(product) + 'row-') + '[A-Za-z0-9_-]+')
        if (marks.size() != 1) { return null }
        new String(Base64.urlDecoder.decode(((String) marks.get(0).name).substring((prefix(product) + 'row-').length())), 'UTF-8')
    }
    /* The keys a minimal request names: trimmed, blanks dropped, each one once,
     * in the order they were picked. */
    static List<String> requestedKeys(Object raw) {
        List<String> keys = new ArrayList<String>()
        if (raw instanceof List) {
            Iterator<?> rawCursor = ((List) raw).iterator()
            while (rawCursor.hasNext()) {
                Object rawKey = rawCursor.next()
                String key = Pc.text(rawKey)
                if (key != null && !keys.contains(key)) {
                    keys.add(key)
                }
            }
        }
        return keys
    }
    /* Why a minimal request cannot be written for these keys, or null. */
    static String keysProblem(List<String> keys) {
        if (keys.isEmpty()) {
            return 'No ' + Pc.SUBJECT + ' was selected for the minimal table. Nothing is written.'
        }
        if (keys.size() > MAX_KEYS) {
            return 'More than ' + MAX_KEYS + ' ' + Pc.SUBJECT + 's in one request. Nothing is written.'
        }
        return null
    }
    /* The JSON answer of the minimal report. A report for one project or space
     * carries that subject and its row under subjectField and "minimal", a
     * report for all of them carries the rows. extra holds what one product
     * adds after the instance. */
    static Map<String, Object> payload(String product, String generatedAt, Map instance, Map<String, Object> extra,
                                       String subjectField, boolean single, List<Map<String, Object>> rows,
                                       long started) {
        Map<String, Object> payload = new LinkedHashMap<String, Object>()
        payload.put('ok', Boolean.TRUE)
        payload.put('report', 'minimal')
        payload.put('product', product)
        payload.put('reportVersion', Pc.VERSION)
        payload.put('generatedAt', generatedAt)
        payload.put('instance', instance)
        payload.putAll(extra)
        if (single) {
            payload.put(subjectField, rows.get(0).get(subjectField))
            payload.put('minimal', rows.get(0).get('minimal'))
        } else {
            payload.put('rows', rows)
        }
        payload.put('executionMs', Long.valueOf(System.currentTimeMillis() - started))
        return payload
    }
    /* The keys the table holds, so a list of projects or spaces can mark them. */
    static List<String> keys(String body, String product) {
        Map<String, Object> model = read(body, product)
        List<String> found = []
        if (model.header == null) { return found }
        int keyColumn = ((Map<String, Integer>) model.ids).get('key').intValue()
        Iterator<List<String>> rowCursor = ((List<List<String>>) model.rows).iterator()
        while (rowCursor.hasNext()) {
            List<String> row = rowCursor.next()
            found.add(rowKey(row.get(keyColumn), product))
        }
        found
    }

    /* The table with every item's generated cells rewritten and every other cell kept. A new
     * table starts with DEFAULT_TOPICS. Rows of keys not in existingKeys are marked, never
     * removed; without a complete key list nothing is marked. */
    static String merge(String body, String product, String baseUrl, List<Map<String, Object>> items, Set<String> existingKeys) {
        Map<String, Object> model = read(body, product)
        List<String> header = (List<String>) model.header
        Map<String, Integer> ids = (Map<String, Integer>) model.ids
        List<List<String>> rows = (List<List<String>>) model.rows
        if (header == null) {
            header = []
            ids = new LinkedHashMap<String, Integer>()
            Iterator<List<String>> columnCursor = columns(product).iterator()
            while (columnCursor.hasNext()) {
                List<String> column = columnCursor.next()
                ids.put(column.get(0), Integer.valueOf(header.size()))
                header.add(ConfigOverview.anchor(prefix(product) + 'col-' + column.get(0)) + Cx.esc(column.get(1)))
            }
            Iterator<String> topicCursor = DEFAULT_TOPICS.iterator()
            while (topicCursor.hasNext()) {
                String topic = topicCursor.next()
                header.add(Cx.esc(topic))
            }
        }
        int keyColumn = ids.get('key').intValue()
        Map<String, List<String>> byKey = new HashMap<String, List<String>>()
        Iterator<List<String>> rowsCursor = rows.iterator()
        while (rowsCursor.hasNext()) {
            List<String> row = rowsCursor.next()
            byKey.put(rowKey(row.get(keyColumn), product), row)
        }
        List<List<String>> added = []
        Iterator<Map<String, Object>> itemsCursor = items.iterator()
        while (itemsCursor.hasNext()) {
            Map<String, Object> item = itemsCursor.next()
            String key = shown(item.get('key'))
            if (key.isEmpty()) { throw new IllegalArgumentException('An item without a key cannot be written.') }
            List<String> row = byKey.get(key)
            if (row == null) {
                row = new ArrayList<String>()
                for (int i = 0; i < header.size(); i++) { row.add('') }
                byKey.put(key, row)
                added.add(row)
            }
            Iterator<List<String>> columnCursor = columns(product).iterator()
            while (columnCursor.hasNext()) {
                List<String> column = columnCursor.next()
                row.set(ids.get(column.get(0)).intValue(), generated(product, baseUrl, column.get(0), item))
            }
        }
        added.sort { List<String> left, List<String> right -> rowKey(left.get(keyColumn), product).compareToIgnoreCase(rowKey(right.get(keyColumn), product)) }
        rows.addAll(added)
        if (existingKeys != null) {
            Iterator<List<String>> statusRowCursor = rows.iterator()
            while (statusRowCursor.hasNext()) {
                List<String> row = statusRowCursor.next()
                String clean = GONE_MARK.matcher(row.get(keyColumn)).replaceAll('')
                row.set(keyColumn, existingKeys.contains(rowKey(clean, product)) ? clean : clean + ' ' + GONE_LOZENGE)
            }
        }
        StringBuilder out = new StringBuilder(model.before.toString())
        out.append(marker(product, 'start')).append('<p>').append(Cx.esc(NOTE)).append('</p><table><tbody><tr>')
        Iterator<String> headerCursor = header.iterator()
        while (headerCursor.hasNext()) {
            String heading = headerCursor.next()
            out.append('<th>').append(heading).append('</th>')
        }
        out.append('</tr>')
        Iterator<List<String>> outputRowCursor = rows.iterator()
        while (outputRowCursor.hasNext()) {
            List<String> row = outputRowCursor.next()
            out.append('<tr>')
            Iterator<String> valueCursor = row.iterator()
            while (valueCursor.hasNext()) {
                String value = valueCursor.next()
                out.append('<td>').append(value).append('</td>')
            }
            out.append('</tr>')
        }
        out.append('</tbody></table>').append(marker(product, 'end')).append(model.after).toString()
    }

    /* The keys whose generated cells do not read back as written. */
    static List<String> unconfirmed(String body, String product, String baseUrl, List<Map<String, Object>> items) {
        Map<String, Object> model = read(body, product)
        List<String> missing = []
        if (model.header == null) {
            Iterator<Map<String, Object>> itemCursor = items.iterator()
            while (itemCursor.hasNext()) {
                Map<String, Object> item = itemCursor.next()
                missing.add(shown(item.get('key')))
            }
            return missing
        }
        Map<String, Integer> ids = (Map<String, Integer>) model.ids
        int keyColumn = ids.get('key').intValue()
        Map<String, List<String>> byKey = new HashMap<String, List<String>>()
        Iterator<List<String>> rowCursor = ((List<List<String>>) model.rows).iterator()
        while (rowCursor.hasNext()) {
            List<String> row = rowCursor.next()
            byKey.put(rowKey(row.get(keyColumn), product), row)
        }
        Iterator<Map<String, Object>> itemsCursor = items.iterator()
        while (itemsCursor.hasNext()) {
            Map<String, Object> item = itemsCursor.next()
            String key = shown(item.get('key'))
            List<String> row = byKey.get(key)
            boolean same = row != null
            Iterator<List<String>> columnCursor = columns(product).iterator()
            while (columnCursor.hasNext()) {
                List<String> column = columnCursor.next()
                if (!same) { break }
                same = ConfigOverview.text(row.get(ids.get(column.get(0)).intValue())) == ConfigOverview.text(generated(product, null, column.get(0), item))
            }
            if (!same) { missing.add(key) }
        }
        missing
    }

    /* Read, merge, one versioned save, read back: the stages of OverviewExport.maintain. */
    static Map<String, Object> update(String parentId, String space, Closure reader, Closure writer, Closure merger, Closure checker) {
        String stage = 'read'
        try {
            Map page = (Map) reader.call()
            Object pageVersion = page.version
            if (page.ok != Boolean.TRUE || page.id != parentId || page.spaceKey != space ||
                !(pageVersion instanceof Number) || ((Number) pageVersion).intValue() < 1 || page.storage == null) {
                return [state: 'failed', reason: 'Overview identity, body or version could not be confirmed. ' + (page.error ?: '')] as Map<String, Object>
            }
            String merged = (String) merger.call(page.storage.toString())
            stage = 'write'
            Map saved
            try { saved = (Map) writer.call(page, merged) }
            catch (Exception error) { saved = [ok: false, error: Cx.errorDetail(error)] }
            if (saved.refused == Boolean.TRUE) { return [state: 'failed', reason: 'Overview write was refused: ' + (saved.error ?: 'write refused')] as Map<String, Object> }
            stage = 'verify'
            Map measured = (Map) reader.call()
            Object measuredVersion = measured.version
            List<String> missing = measured.ok == Boolean.TRUE ? (List<String>) checker.call(measured.storage as String) : null
            if (measured.ok != Boolean.TRUE || measured.id != parentId || !(measuredVersion instanceof Number) ||
                ((Number) measuredVersion).intValue() <= ((Number) pageVersion).intValue() || missing == null || !missing.isEmpty()) {
                return [state: 'unknown', reason: 'The minimal table could not be confirmed after the write' +
                    (missing ? ' for ' + missing.join(', ') : '') + '. ' + (saved.error ?: '')] as Map<String, Object>
            }
            [state: 'updated', reason: null, pageId: parentId, pageVersion: measuredVersion] as Map<String, Object>
        } catch (Exception error) {
            [state: stage == 'verify' ? 'unknown' : 'failed', reason: 'Minimal table ' + stage + ': ' + Cx.errorDetail(error)] as Map<String, Object>
        }
    }

    /* GET ?report=minimal&format=csv: one row per object, the values as the table shows them. */
    static String csv(String product, List<Map<String, Object>> rows) {
        StringBuilder out = new StringBuilder()
        List<String> header = new ArrayList<String>()
        Iterator<List<String>> columnCursor = columns(product).iterator()
        while (columnCursor.hasNext()) {
            List<String> column = columnCursor.next()
            header.add(Pc.csv(column.get(1)))
        }
        out.append(header.join(";")).append("\n")
        Iterator<Map<String, Object>> rowsCursor = rows.iterator()
        while (rowsCursor.hasNext()) {
            Map<String, Object> row = rowsCursor.next()
            Map<String, Object> values = Cx.sub(row, "minimal")
            List<String> cells = new ArrayList<String>()
            Iterator<List<String>> cellColumnCursor = columns(product).iterator()
            while (cellColumnCursor.hasNext()) {
                List<String> column = cellColumnCursor.next()
                cells.add(Pc.csv(Cx.plainText(cell(product, null, column.get(0), values.get(column.get(0))))))
            }
            out.append(cells.join(";")).append("\n")
        }
        out.toString()
    }

    static String htmlPage(String product, String baseUrl, String heading, String generatedAt, List<Map<String, Object>> rows) {
        StringBuilder out = new StringBuilder()
        out.append("<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n<meta charset=\"UTF-8\">\n")
        out.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n")
        out.append("<title>").append(Pc.html(heading)).append("</title>\n<style>")
        out.append("body{font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;margin:24px;color:#172b4d}")
        out.append("table{border-collapse:collapse}th,td{border:1px solid #dfe1e6;padding:6px 10px;text-align:left;vertical-align:top}")
        out.append("th{background:#f4f5f7}em{color:#6b778c}</style>\n</head>\n<body>\n")
        out.append("<h1>").append(Pc.html(heading)).append("</h1>\n<p>Generated ").append(Pc.html(generatedAt))
        out.append(" by the minimal report v").append(Pc.html(Pc.VERSION)).append(". A value marked * is a lower bound.</p>\n")
        out.append("<table><thead><tr>")
        Iterator<List<String>> columnCursor = columns(product).iterator()
        while (columnCursor.hasNext()) {
            List<String> column = columnCursor.next()
            out.append("<th>").append(Pc.html(column.get(1))).append("</th>")
        }
        out.append("</tr></thead><tbody>\n")
        Iterator<Map<String, Object>> rowsCursor = rows.iterator()
        while (rowsCursor.hasNext()) {
            Map<String, Object> row = rowsCursor.next()
            Map<String, Object> values = Cx.sub(row, "minimal")
            out.append("<tr>")
            Iterator<List<String>> cellColumnCursor = columns(product).iterator()
            while (cellColumnCursor.hasNext()) {
                List<String> column = cellColumnCursor.next()
                out.append("<td>").append(cell(product, baseUrl, column.get(0), values.get(column.get(0)))).append("</td>")
            }
            out.append("</tr>\n")
        }
        out.append("</tbody></table>\n</body>\n</html>\n")
        out.toString()
    }
}

/* What a remark read found, and whether writing is allowed at all.
 *
 * The three outcomes are kept distinguishable on purpose: a failed read must
 * never look like "this page has no remarks yet", because the caller would then
 * render an empty Remark column and overwrite every administrator note. */
class RemarkRead {

    static final String NONE = "none"
    static final String PARSED = "parsed"
    static final String FAILED = "failed"

    String outcome = NONE
    String reason
    String pageId
    int pageVersion

    Map<String, String> remarks = new LinkedHashMap<String, String>()

    /* The single gate every write path has to pass. FAILED never gets through. */
    boolean isWriteAllowed() {
        return outcome == NONE || outcome == PARSED
    }

    RemarkRead fail(String why) {
        outcome = FAILED
        reason = why
        remarks.clear()
        return this
    }

    Map<String, Object> asMap() {
        Map<String, Object> result = new LinkedHashMap<String, Object>()
        result.put("outcome", outcome)
        result.put("reason", reason)
        result.put("remarks", Integer.valueOf(remarks.size()))
        result.put("pageId", pageId)
        result.put("pageVersion", Integer.valueOf(pageVersion))
        return result
    }
}

/* Rendered storage format plus what happened to the carried-over remarks. */
class ExportOutcome {
    List<Map<String, String>> sections
    String storage
    int remarksRead
    int remarksCarried
    List<String> orphanKeys
    List<String> warnings

    ExportOutcome() {
        sections = []
        orphanKeys = new ArrayList<String>()
        warnings = new ArrayList<String>()
    }
}

/* The export log: one small entry per exported project or space, so every
 * administrator sees what was exported, when, by whom and where, in any browser
 * and without a request to Confluence. The entries live in the application's own
 * settings store (SAL PluginSettings, global scope), which every node of a Data
 * Center cluster reads from the same database. There is one entry per item rather
 * than one list: two administrators exporting at the same time write different
 * keys, so neither can overwrite the other's entry.
 *
 * The log is a record of exports, not of what Confluence holds today. A page or an
 * overview row deleted later is still in the log; the overview check of the export
 * form reads the overview itself and is the one to trust for the current state.
 *
 * This class names no platform type. The settings store is resolved by name and
 * called by name, through a locator the endpoint passes in, so the class stays
 * testable offline and a store this instance does not provide is a reported
 * failure, never a broken endpoint. NOT YET MEASURED on an instance: that SAL's
 * PluginSettingsFactory resolves from a ScriptRunner endpoint here, and that its
 * global settings take these keys. The settings key is kept to 100 characters or
 * fewer because the key columns of the settings tables are not measured either;
 * an item key that would make it longer is stored under its SHA-256, and the entry
 * still names the real key. */
class ExportLog {
    static final String FACTORY = 'com.atlassian.sal.api.pluginsettings.PluginSettingsFactory'
    static final String PREFIX = 'cfcon.cfgexport.'
    static final int MAX_KEY = 100
    static final int MAX_FAILURES_SHOWN = 5

    static String settingsKey(String product, String itemKey) {
        String plain = PREFIX + product + '.' + itemKey
        if (plain.length() <= MAX_KEY) { return plain }
        byte[] digest = java.security.MessageDigest.getInstance('SHA-256').digest(itemKey.getBytes('UTF-8'))
        return PREFIX + product + '.h.' + digest.encodeHex().toString()
    }

    static String stamp() {
        return java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC)
            .format(java.time.format.DateTimeFormatter.ofPattern('yyyy-MM-dd HH:mm')) + ' UTC'
    }

    /* Resolve the factory type by name through the given class loaders, ask the
     * locator for that component, then for its global settings. */
    static Map<String, Object> open(List<ClassLoader> loaders, Closure locate) {
        Class factoryType = null
        List<String> misses = new ArrayList<String>()
        Iterator<ClassLoader> loadersCursor = loaders.iterator()
        while (loadersCursor.hasNext()) {
            ClassLoader loader = loadersCursor.next()
            if (loader == null) { continue }
            try {
                factoryType = Class.forName(FACTORY, true, loader)
                break
            } catch (Throwable error) {
                misses.add(error.getClass().getSimpleName())
            }
        }
        if (factoryType == null) {
            return [ok: false, error: 'The settings store type ' + FACTORY + ' is not visible from this script (' +
                misses.join(', ') + ').'] as Map<String, Object>
        }
        Object factory
        try {
            factory = locate.call(factoryType)
        } catch (Throwable error) {
            return [ok: false, error: 'The settings store could not be obtained: ' + why(error)] as Map<String, Object>
        }
        if (factory == null) {
            return [ok: false, error: 'The settings store resolved to no component.'] as Map<String, Object>
        }
        try {
            Object settings = InvokerHelper.invokeMethod(factory, 'createGlobalSettings', null)
            if (settings == null) {
                return [ok: false, error: 'The settings store returned no global settings.'] as Map<String, Object>
            }
            return [ok: true, settings: settings] as Map<String, Object>
        } catch (Throwable error) {
            return [ok: false, error: 'The global settings could not be opened: ' + why(error)] as Map<String, Object>
        }
    }

    static Map<String, Object> entry(String product, String itemKey, String exportedAt, String by,
                                     Map<String, Object> target) {
        Map<String, Object> out = new LinkedHashMap<String, Object>()
        out.put('v', Integer.valueOf(1))
        out.put('product', product)
        out.put('key', itemKey)
        out.put('exportedAt', exportedAt)
        out.put('by', by)
        Iterator<String> fieldCursor = (['target', 'spaceKey', 'pageId', 'title', 'parentPageId', 'parentTitle']).iterator()
        while (fieldCursor.hasNext()) {
            String field = fieldCursor.next()
            Object value = target.get(field)
            out.put(field, value == null ? null : value.toString())
        }
        return out
    }

    /* A stored value that is absent is "not in the log". A value that is there and
     * cannot be read, or names another item, is refused: it is not "not exported". */
    static Map<String, Object> decode(Object stored, String product, String itemKey) {
        if (stored == null || (stored instanceof String && ((String) stored).isEmpty())) { return null }
        if (!(stored instanceof String)) {
            throw new IllegalArgumentException('the stored value is not text but ' + stored.getClass().getSimpleName() + '.')
        }
        Object parsed
        try {
            parsed = new groovy.json.JsonSlurper().parseText((String) stored)
        } catch (Exception error) {
            throw new IllegalArgumentException('the stored value is not valid JSON.')
        }
        if (!(parsed instanceof Map)) { throw new IllegalArgumentException('the stored value is not an entry.') }
        Map<String, Object> found = (Map<String, Object>) parsed
        if (product != found.get('product') || itemKey != found.get('key')) {
            throw new IllegalArgumentException('the stored entry names another item.')
        }
        return found
    }

    /* Write one entry and read it back. Only an entry seen again is "recorded". */
    static Map<String, Object> write(Object settings, String product, String itemKey, Map<String, Object> logEntry) {
        String key = settingsKey(product, itemKey)
        try {
            InvokerHelper.invokeMethod(settings, 'put', [key, JsonOutput.toJson(logEntry)] as Object[])
        } catch (Throwable error) {
            return [state: 'failed', reason: 'The export log could not be written: ' + why(error)] as Map<String, Object>
        }
        try {
            Map<String, Object> back = decode(InvokerHelper.invokeMethod(settings, 'get', key), product, itemKey)
            if (back == null || back.get('exportedAt') != logEntry.get('exportedAt')) {
                return [state: 'unknown', reason: 'The export log entry was written but not seen again on reading it back.'] as Map<String, Object>
            }
            return [state: 'recorded', entry: back, label: label(back), detail: detail(back)] as Map<String, Object>
        } catch (Throwable error) {
            return [state: 'unknown', reason: 'The export log entry was written but could not be read back: ' + why(error)] as Map<String, Object>
        }
    }

    /* One read per item. Failures are collected, never folded into "not exported". */
    static Map<String, Object> read(Object settings, String product, List<String> itemKeys) {
        Map<String, Map<String, Object>> entries = new LinkedHashMap<String, Map<String, Object>>()
        List<String> failures = new ArrayList<String>()
        Iterator<String> itemKeysCursor = itemKeys.iterator()
        while (itemKeysCursor.hasNext()) {
            String itemKey = itemKeysCursor.next()
            if (itemKey == null) { continue }
            try {
                Map<String, Object> found = decode(InvokerHelper.invokeMethod(settings, 'get', settingsKey(product, itemKey)), product, itemKey)
                if (found != null) { entries.put(itemKey, found) }
            } catch (IllegalArgumentException refusal) {
                failures.add(itemKey + ': ' + refusal.getMessage())
            } catch (Throwable error) {
                failures.add(itemKey + ': ' + why(error))
            }
        }
        return [entries: entries, failures: failures] as Map<String, Object>
    }

    /* The failures of a read in one sentence, the first few named. */
    static String failureLine(List<String> failures, String noun) {
        if (failures.isEmpty()) { return null }
        List<String> shown = failures.size() > MAX_FAILURES_SHOWN ? failures.subList(0, MAX_FAILURES_SHOWN) : failures
        return 'The export log could not be read for ' + failures.size() + ' ' + noun + '(s), so they are not marked ' +
            'even if they were exported: ' + shown.join('; ') + (failures.size() > shown.size() ? '; ...' : '')
    }

    static String label(Map<String, Object> logEntry) {
        String stamp = text(logEntry.get('exportedAt'))
        String day = stamp == null ? '?' : (stamp.length() >= 10 ? stamp.substring(0, 10) : stamp)
        String parent = text(logEntry.get('parentTitle'))
        return 'exported ' + day + ' to ' + (text(logEntry.get('spaceKey')) ?: '?') + (parent == null ? '' : ' / ' + parent)
    }

    static String detail(Map<String, Object> logEntry) {
        String target = text(logEntry.get('target'))
        String parent = text(logEntry.get('parentTitle'))
        return 'Exported ' + (text(logEntry.get('exportedAt')) ?: 'at an unknown time') +
            ' by ' + (text(logEntry.get('by')) ?: 'an unknown user') + ' to ' +
            (target == null ? '' : target + ', ') + 'space ' + (text(logEntry.get('spaceKey')) ?: '?') +
            ', page "' + (text(logEntry.get('title')) ?: '?') + '"' +
            (parent == null ? '' : ' under "' + parent + '"') +
            '. From the export log of this instance; the overview check reads the overview itself.'
    }

    private static String text(Object value) {
        if (value == null) { return null }
        String out = value.toString().trim()
        return out.isEmpty() ? null : out
    }

    private static String why(Throwable error) {
        String message = error.getMessage()
        return error.getClass().getSimpleName() + (message == null || message.isEmpty() ? '' : ': ' + message)
    }
}

/* =============================================================================
 * END OF THE JIRA-FREE BLOCK
 *
 * Everything above this line is free of Jira types on purpose: CI cuts exactly
 * that block out of this file and compiles it together with the test suite, so
 * the suite always exercises the shipped source instead of a copy that can drift.
 * Everything below touches Jira and can only be verified on an instance.
 * ========================================================================== */

/* =============================================================================
 * The scan
 *
 * One method per section of the report. Every method returns a node, never
 * throws, and never turns a failed read into an empty result: the reason is
 * attached to the node it belongs to, which is what lets the reader tell
 * "nothing is configured here" from "this could not be read".
 * ========================================================================== */

class Scan {

    Project project
    Dl links
    I18nHelper i18n

    Scan(Project project, Dl links, I18nHelper i18n) {
        this.project = project
        this.links = links
        this.i18n = i18n
    }

    /* The single place a read is allowed to fail. A caller that writes its own
     * try/catch will eventually write one that swallows, and a swallowed read is
     * how a report starts claiming an absence it never measured. */
    private static Nd guard(Nd node, Closure body) {
        try {
            body.call(node)
        } catch (Exception error) {
            node.failed(describe(error))
        }
        return node
    }

    private static String describe(Throwable error) {
        String message = Pc.text(error.getMessage())
        return "Read failed: " + error.getClass().getSimpleName() +
            (message == null ? "" : " - " + message)
    }

    private static String constantName(Object constant) {
        if (constant == null) {
            return Pc.NA
        }
        Object name = Pc.duck(constant, "getName", null)
        return name == null ? constant.toString() : name.toString()
    }

    private static String userLabel(ApplicationUser user) {
        if (user == null) {
            return null
        }
        String display = Pc.text(user.getDisplayName())
        String name = Pc.text(user.getName())
        if (display == null) {
            return name
        }
        return name == null ? display : display + " (" + name + ")"
    }

    /* ---- 1. issue type scheme -------------------------------------------- */

    Nd issueTypeScheme() {
        Nd node = Nd.of("issueTypeScheme", "Issue types")
        /* The list of schemes and its note are the fallback. Once the scheme is
         * known, the section links the scheme itself, which is where its issue
         * types are edited; see Dl.issueTypeScheme for the evidence and for the
         * one part of it that is still unverified. The issue types below carry no
         * link of their own: the project's issue type page only views them. */
        node.link(links.issueTypeSchemes(), links.issueTypeSchemeUnavailableNote())
            .linkAs("open issue type schemes")
        return guard(node) { Nd self ->
            IssueTypeSchemeManager manager = ComponentAccessor.getComponent(IssueTypeSchemeManager)
            if (manager == null) {
                self.failed("IssueTypeSchemeManager is not available in this instance.")
                return
            }
            FieldConfigScheme scheme = manager.getConfigScheme(project)
            if (scheme == null) {
                self.absent("No issue type scheme is associated with this project.")
                return
            }
            self.label = "Issue types: " + Pc.orNa(scheme.getName())
            self.ident(scheme.getId())
            String schemeLink = links.issueTypeScheme(scheme.getId())
            if (schemeLink != null) {
                self.link(schemeLink, null).linkAs("open issue type scheme")
            }
            if (Pc.text(scheme.getDescription()) != null) {
                self.val(scheme.getDescription())
            }

            IssueType defaultType = null
            try {
                defaultType = manager.getDefaultIssueType(project)
            } catch (Exception ignored) {
                /* The default issue type is a convenience, not the scheme. If the
                 * accessor is not available on this line the scheme still reports
                 * in full, and the reader is told which single fact is missing. */
            }
            Nd defaultNode = Nd.of("issueTypeDefault", "Default issue type")
            if (defaultType == null) {
                defaultNode.absent("No default issue type, or it could not be read")
            } else {
                defaultNode.val(defaultType.getName()).ident(defaultType.getId())
            }
            self.add(defaultNode)

            Collection<IssueType> types = manager.getIssueTypesForProject(project)
            if (types == null || types.isEmpty()) {
                self.add(Nd.of("issueType", "Issue types").absent("The scheme contains no issue type."))
                return
            }
            Iterator<IssueType> typeCursor = types.iterator()
            while (typeCursor.hasNext()) {
                IssueType type = typeCursor.next()
                Nd typeNode = Nd.of("issueType", type.getName())
                typeNode.ident(type.getId())
                typeNode.val(type.isSubTask() ? "sub-task" : "standard")
                if (Pc.text(type.getDescription()) != null) {
                    typeNode.add(Nd.of("issueTypeDescription", "Description").val(type.getDescription()))
                }
                self.add(typeNode)
            }
        }
    }

    /* ---- 2. issue type screen scheme, down to the field ------------------- */

    Nd issueTypeScreenScheme() {
        Nd node = Nd.of("issueTypeScreenScheme", "Screens")
        node.link(links.projectScreens(project.getKey()), null)
        return guard(node) { Nd self ->
            IssueTypeScreenSchemeManager manager =
                ComponentAccessor.getComponent(IssueTypeScreenSchemeManager)
            if (manager == null) {
                self.failed("IssueTypeScreenSchemeManager is not available in this instance.")
                return
            }
            IssueTypeScreenScheme scheme = manager.getIssueTypeScreenScheme(project)
            if (scheme == null) {
                self.absent("No issue type screen scheme is associated with this project.")
                return
            }
            self.label = "Screens: " + Pc.orNa(scheme.getName())
            self.ident(scheme.getId())
            self.link(links.issueTypeScreenScheme(scheme.getId()), null)
            if (Pc.text(scheme.getDescription()) != null) {
                self.val(scheme.getDescription())
            }

            Collection<IssueTypeScreenSchemeEntity> entities = scheme.getEntities()
            if (entities == null || entities.isEmpty()) {
                self.add(Nd.of("issueTypeScreenSchemeEntry", "Entries")
                    .absent("The scheme has no entry, not even a default."))
                return
            }

            /* The entry whose issue type id is null is the default entry, the one
             * that catches every issue type without an explicit row. Sorting it to
             * the front is how the report reads the way the administration screen
             * reads. */
            List<IssueTypeScreenSchemeEntity> ordered = new ArrayList<IssueTypeScreenSchemeEntity>(entities)
            ordered.sort { IssueTypeScreenSchemeEntity left, IssueTypeScreenSchemeEntity right ->
                String a = left.getIssueTypeId()
                String b = right.getIssueTypeId()
                if (a == null && b == null) { return 0 }
                if (a == null) { return -1 }
                if (b == null) { return 1 }
                return a.compareTo(b)
            }

            /* The screen scheme is the level the administration screen puts first,
             * and it is the level a question is actually about: which screens does
             * this project use, and for what. Hanging it under the issue type buried
             * it two levels deep AND repeated the whole screen tree once per issue
             * type that maps to the same scheme. So the scheme is the node, and the
             * issue types it serves are listed on it. */
            Map<String, FieldScreenScheme> schemesById = new LinkedHashMap<String, FieldScreenScheme>()
            Map<String, List<String>> usedBy = new LinkedHashMap<String, List<String>>()
            List<String> withoutScheme = new ArrayList<String>()

            Iterator<IssueTypeScreenSchemeEntity> orderedEntityCursor = ordered.iterator()
            while (orderedEntityCursor.hasNext()) {
                IssueTypeScreenSchemeEntity entry = orderedEntityCursor.next()
                String label = "Default (every other issue type)"
                try {
                    IssueType type = entry.getIssueTypeObject()
                    if (type != null) {
                        label = type.getName()
                    }
                } catch (Exception ignored) {
                    label = "issue type " + Pc.orNa(entry.getIssueTypeId())
                }
                FieldScreenScheme screenScheme = null
                try {
                    screenScheme = entry.getFieldScreenScheme()
                } catch (Exception error) {
                    self.diagnostics.add("The screen scheme for " + label + " could not be read: " +
                        describe(error))
                    continue
                }
                if (screenScheme == null) {
                    withoutScheme.add(label)
                    continue
                }
                String key = String.valueOf(screenScheme.getId())
                if (!schemesById.containsKey(key)) {
                    schemesById.put(key, screenScheme)
                    usedBy.put(key, new ArrayList<String>())
                }
                usedBy.get(key).add(label)
            }

            Iterator<Map.Entry<String, FieldScreenScheme>> screenSchemeCursor = schemesById.entrySet().iterator()
            while (screenSchemeCursor.hasNext()) {
                Map.Entry<String, FieldScreenScheme> entry = screenSchemeCursor.next()
                Nd schemeNode = screenSchemeNode(entry.getValue())
                List<String> users = usedBy.get(entry.getKey())
                schemeNode.children.add(0, Nd.of("appliesTo", "Used by issue types")
                    .val(users.isEmpty() ? "nothing" : users.join(", ")))
                self.add(schemeNode)
            }

            if (!withoutScheme.isEmpty()) {
                /* An entry that names no screen scheme is a real configuration state,
                 * not a read failure, and it is worth seeing: those issue types fall
                 * back to whatever Jira decides. */
                self.add(Nd.of("issueTypeScreenSchemeEntry", "Issue types with no screen scheme")
                    .val(withoutScheme.join(", ")))
            }

            /* What is underneath has to be visible while the section is shut. A
             * header that says only "Screens" answers none of the questions an
             * administrator opens this section with. */
            Set<String> schemes = new LinkedHashSet<String>()
            Set<String> screens = new LinkedHashSet<String>()
            Iterator<Nd> childCursor = self.children.iterator()
            while (childCursor.hasNext()) {
                Nd child = childCursor.next()
                schemes.addAll(child.idsOfKind("screenScheme"))
                screens.addAll(child.idsOfKind("screen"))
                if ("screenScheme".equals(child.kind)) {
                    schemes.add(child.id == null ? child.label : child.id)
                }
            }
            List<String> summary = new ArrayList<String>()
            summary.add(Pc.plural(schemes.size(), "screen scheme"))
            summary.add(Pc.plural(screens.size(), "screen"))
            summary.add(Pc.plural(ordered.size(), "issue type entry").replace("entrys", "entries"))
            String description = Pc.text(self.value)
            self.val(summary.join(", ") + (description == null ? "" : ". " + description))
        }
    }

    Nd screenSchemeNode(FieldScreenScheme screenScheme) {
        Nd node = Nd.of("screenScheme", "Screen scheme: " + Pc.orNa(screenScheme.getName()))
        node.ident(screenScheme.getId())
        node.link(links.screenScheme(screenScheme.getId()), null)
        return guard(node) { Nd self ->
            if (Pc.text(screenScheme.getDescription()) != null) {
                self.val(screenScheme.getDescription())
            }
            Collection<FieldScreenSchemeItem> items = screenScheme.getFieldScreenSchemeItems()
            if (items == null || items.isEmpty()) {
                self.add(Nd.of("screenSchemeItem", "Operations")
                    .absent("The screen scheme maps no operation."))
                return
            }
            List<FieldScreenSchemeItem> ordered = new ArrayList<FieldScreenSchemeItem>(items)
            ordered.sort { FieldScreenSchemeItem left, FieldScreenSchemeItem right ->
                return operationRank(left) <=> operationRank(right)
            }
            Iterator<FieldScreenSchemeItem> itemCursor = ordered.iterator()
            while (itemCursor.hasNext()) {
                FieldScreenSchemeItem item = itemCursor.next()
                Nd operationNode = Nd.of("screenSchemeItem", "Operation: " + operationLabel(item))
                guard(operationNode) { Nd inner ->
                    FieldScreen screen = item.getFieldScreen()
                    if (screen == null) {
                        inner.absent("The operation maps to no screen.")
                        return
                    }
                    inner.add(screenNode(screen))
                }
                self.add(operationNode)
            }
        }
    }

    /* The three screenable operations have stable ids on IssueOperations, which is
     * what this compares against. The default entry, whose operation is null, sorts
     * first because that is where the administration screen puts it. */
    private static int operationRank(FieldScreenSchemeItem item) {
        ScreenableIssueOperation operation = null
        try {
            operation = item.getIssueOperation()
        } catch (Exception ignored) {
            return 9
        }
        if (operation == null) {
            return 0
        }
        Long id = operation.getId()
        if (id == null) {
            return 8
        }
        if (id == IssueOperations.CREATE_ISSUE_OPERATION.getId()) { return 1 }
        if (id == IssueOperations.EDIT_ISSUE_OPERATION.getId()) { return 2 }
        if (id == IssueOperations.VIEW_ISSUE_OPERATION.getId()) { return 3 }
        return 7
    }

    private static String operationLabel(FieldScreenSchemeItem item) {
        ScreenableIssueOperation operation = null
        try {
            operation = item.getIssueOperation()
        } catch (Exception ignored) {
            return "unknown"
        }
        if (operation == null) {
            return "Default (every other operation)"
        }
        Long id = operation.getId()
        if (id != null) {
            if (id == IssueOperations.CREATE_ISSUE_OPERATION.getId()) { return "Create" }
            if (id == IssueOperations.EDIT_ISSUE_OPERATION.getId()) { return "Edit" }
            if (id == IssueOperations.VIEW_ISSUE_OPERATION.getId()) { return "View" }
        }
        /* An operation this file does not know is named by whatever Jira calls it
         * rather than folded into one of the three above. */
        String name = null
        try {
            name = Pc.text(item.getIssueOperationName())
        } catch (Exception ignored) {
            name = null
        }
        return name == null ? ("operation " + String.valueOf(id)) : name
    }

    Nd screenNode(FieldScreen screen) {
        Nd node = Nd.of("screen", "Screen: " + Pc.orNa(screen.getName()))
        node.ident(screen.getId())
        node.link(links.screen(screen.getId()), null)
        return guard(node) { Nd self ->
            if (Pc.text(screen.getDescription()) != null) {
                self.val(screen.getDescription())
            }
            List<FieldScreenTab> tabs = screen.getTabs()
            if (tabs == null || tabs.isEmpty()) {
                self.add(Nd.of("screenTab", "Tabs").absent("The screen has no tab."))
                return
            }
            Iterator<FieldScreenTab> tabCursor = tabs.iterator()
            while (tabCursor.hasNext()) {
                FieldScreenTab tab = tabCursor.next()
                Nd tabNode = Nd.of("screenTab", "Tab: " + Pc.orNa(tab.getName()))
                tabNode.ident(tab.getId())
                /* The order of the returned list is not the contract; the position is.
                 * On a screen the order of the tabs and of the fields on them is part
                 * of the configuration, so it is read rather than assumed. */
                tabNode.val("position " + String.valueOf(tab.getPosition()))
                guard(tabNode) { Nd inner ->
                    List<FieldScreenLayoutItem> layoutItems = tab.getFieldScreenLayoutItems()
                    if (layoutItems == null || layoutItems.isEmpty()) {
                        inner.absent("The tab carries no field.")
                        return
                    }
                    Iterator<FieldScreenLayoutItem> layoutItemCursor = layoutItems.iterator()
                    while (layoutItemCursor.hasNext()) {
                        FieldScreenLayoutItem layoutItem = layoutItemCursor.next()
                        Nd fieldNode = Nd.of("screenField", fieldLabel(layoutItem))
                        fieldNode.val(Pc.orNa(layoutItem.getFieldId()) +
                            " (position " + String.valueOf(layoutItem.getPosition()) + ")")
                        inner.add(fieldNode)
                    }
                }
                self.add(tabNode)
            }
        }
    }

    private static String fieldLabel(FieldScreenLayoutItem layoutItem) {
        try {
            Object field = layoutItem.getOrderableField()
            Object name = Pc.duck(field, "getName", null)
            if (name != null) {
                return name.toString()
            }
        } catch (Exception ignored) {
            /* A field whose module is gone still has an id, and the id is the thing
             * an administrator needs in order to find what left it behind. */
        }
        return Pc.orNa(layoutItem.getFieldId())
    }

    /* ---- 3. field configuration scheme ------------------------------------ */

    Nd fieldConfigurationScheme() {
        Nd node = Nd.of("fieldConfigurationScheme", "Fields")
        node.link(links.projectFields(project.getKey()), null)
        return guard(node) { Nd self ->
            FieldLayoutManager manager = ComponentAccessor.getComponent(FieldLayoutManager)
            if (manager == null) {
                self.failed("FieldLayoutManager is not available in this instance.")
                return
            }
            FieldConfigurationScheme scheme = manager.getFieldConfigurationScheme(project)
            if (scheme == null) {
                self.label = "Fields: System Default Field Configuration"
                self.val("No scheme is associated, so every issue type uses the system default.")
            } else {
                self.label = "Fields: " + Pc.orNa(scheme.getName())
                self.ident(scheme.getId())
                self.link(links.fieldConfigurationScheme(scheme.getId()), null)
                if (Pc.text(scheme.getDescription()) != null) {
                    self.val(scheme.getDescription())
                }
            }

            Collection<IssueType> types = projectIssueTypes()
            if (types.isEmpty()) {
                self.add(Nd.of("fieldConfiguration", "Field configurations")
                    .failed("The issue types of this project could not be read, " +
                        "so no field configuration could be resolved."))
                return
            }

            /* Several issue types usually share one field configuration. Printing
             * the configuration once per issue type would repeat hundreds of field
             * rows and hide the actual grouping, so the issue types are collected
             * under the configuration they resolve to. */
            Map<String, List<IssueType>> byLayout = new LinkedHashMap<String, List<IssueType>>()
            Map<String, FieldLayout> layouts = new LinkedHashMap<String, FieldLayout>()
            Iterator<IssueType> typeCursor = types.iterator()
            while (typeCursor.hasNext()) {
                IssueType type = typeCursor.next()
                try {
                    FieldLayout layout = manager.getFieldLayout(project, type.getId())
                    String key = layout == null ? "none" : String.valueOf(layout.getId())
                    if (!byLayout.containsKey(key)) {
                        byLayout.put(key, new ArrayList<IssueType>())
                        layouts.put(key, layout)
                    }
                    byLayout.get(key).add(type)
                } catch (Exception error) {
                    self.diagnostics.add("The field configuration for issue type " +
                        Pc.orNa(type.getName()) + " could not be resolved: " + describe(error))
                }
            }

            Iterator<Map.Entry<String, List<IssueType>>> layoutCursor = byLayout.entrySet().iterator()
            while (layoutCursor.hasNext()) {
                Map.Entry<String, List<IssueType>> entry = layoutCursor.next()
                FieldLayout layout = layouts.get(entry.getKey())
                List<String> names = new ArrayList<String>()
                Iterator<IssueType> layoutTypeCursor = entry.getValue().iterator()
                while (layoutTypeCursor.hasNext()) {
                    IssueType type = layoutTypeCursor.next()
                    names.add(type.getName())
                }
                Nd layoutNode = fieldConfigurationNode(layout)
                layoutNode.add(Nd.of("appliesTo", "Applies to issue types").val(names.join(", ")))
                self.add(layoutNode)
            }
        }
    }

    Nd fieldConfigurationNode(FieldLayout layout) {
        if (layout == null) {
            return Nd.of("fieldConfiguration", "Field configuration")
                .absent("No field configuration resolved for these issue types.")
        }
        String name = Pc.text(layout.getName())
        Nd node = Nd.of("fieldConfiguration",
            "Field configuration: " + (name == null ? "System Default Field Configuration" : name))
        node.ident(layout.getId())
        node.link(links.fieldConfiguration(layout.getId()),
            layout.getId() == null
                ? "Administration > Issues > Field configurations. The system default has no id to link to."
                : null)
        return guard(node) { Nd self ->
            if (Pc.text(layout.getDescription()) != null) {
                self.val(layout.getDescription())
            }
            List<FieldLayoutItem> items = layout.getFieldLayoutItems()
            if (items == null || items.isEmpty()) {
                self.add(Nd.of("fieldBehaviour", "Fields").absent("The configuration lists no field."))
                return
            }
            List<FieldLayoutItem> ordered = new ArrayList<FieldLayoutItem>(items)
            ordered.sort { FieldLayoutItem left, FieldLayoutItem right ->
                String a = fieldLayoutItemName(left)
                String b = fieldLayoutItemName(right)
                return a.compareToIgnoreCase(b)
            }
            Iterator<FieldLayoutItem> itemCursor = ordered.iterator()
            while (itemCursor.hasNext()) {
                FieldLayoutItem item = itemCursor.next()
                Nd fieldNode = Nd.of("fieldBehaviour", fieldLayoutItemName(item))
                guard(fieldNode) { Nd inner ->
                    List<String> parts = new ArrayList<String>()
                    parts.add(item.isRequired() ? "required" : "optional")
                    parts.add(item.isHidden() ? "hidden" : "visible")
                    String renderer = rendererName(item.getRendererType())
                    if (renderer != null) {
                        parts.add("renderer " + renderer)
                    }
                    inner.val(parts.join(", "))
                    String description = Pc.text(item.getRawFieldDescription())
                    if (description != null) {
                        inner.add(Nd.of("fieldDescription", "Description").val(description))
                    }
                }
                self.add(fieldNode)
            }
        }
    }

    /* The renderer type stored on a field is a plugin key, and a plugin key is not
     * what the field configuration screen shows. The readable name comes from the
     * renderer's own module descriptor. If it cannot be resolved the raw key stays,
     * which is exactly what was printed before - so a failure here loses nothing and
     * invents nothing. */
    private String rendererName(String rendererType) {
        String raw = Pc.text(rendererType)
        if (raw == null) {
            return null
        }
        try {
            RendererManager manager = ComponentAccessor.getComponent(RendererManager)
            JiraRendererPlugin renderer = manager == null ? null : manager.getRendererForType(raw)
            String readable = renderer == null
                ? null : Pc.text(Pc.duck(renderer.getDescriptor(), "getName", null))
            return readable == null ? raw : readable + " (" + raw + ")"
        } catch (Exception ignored) {
            return raw
        }
    }

    private static String fieldLayoutItemName(FieldLayoutItem item) {
        Object field = null
        try {
            field = item.getOrderableField()
        } catch (Exception ignored) {
            return "unknown field"
        }
        Object name = Pc.duck(field, "getName", null)
        if (name != null) {
            return name.toString()
        }
        Object id = Pc.duck(field, "getId", null)
        return id == null ? "unknown field" : id.toString()
    }

    /* ---- 4. custom field contexts that apply to this project -------------- */

    Nd customFields() {
        Nd node = Nd.of("customFields", "Custom fields")
        node.link(links.projectFields(project.getKey()), null)
        return guard(node) { Nd self ->
            CustomFieldManager manager = ComponentAccessor.getCustomFieldManager()
            OptionsManager optionsManager = ComponentAccessor.getComponent(OptionsManager)
            if (manager == null) {
                self.failed("CustomFieldManager is not available in this instance.")
                return
            }
            List<String> issueTypeIds = new ArrayList<String>()
            Iterator<IssueType> projectTypeCursor = projectIssueTypes().iterator()
            while (projectTypeCursor.hasNext()) {
                IssueType type = projectTypeCursor.next()
                issueTypeIds.add(type.getId())
            }
            if (issueTypesFailure != null) {
                self.failed("The issue types of this project could not be read (" +
                    issueTypesFailure + "), so the custom fields in scope could not be determined.")
                return
            }
            List<CustomField> fields = manager.getCustomFieldObjects(project.getId(), issueTypeIds)
            if (fields == null || fields.isEmpty()) {
                self.absent("No custom field is in scope for this project.")
                return
            }
            List<CustomField> ordered = new ArrayList<CustomField>(fields)
            ordered.sort { CustomField left, CustomField right ->
                String a = left.getName() == null ? "" : left.getName()
                String b = right.getName() == null ? "" : right.getName()
                return a.compareToIgnoreCase(b)
            }

            /* "In scope" is not the same question as "configured here". A field whose
             * only context is global is in scope for this project and for every other
             * project on the instance, in exactly the same way. On an instance with
             * eight hundred custom fields that is eight hundred fields, each expanded
             * into its contexts, and the handful that somebody actually configured for
             * this project is lost in the middle of them. The two are separated, and
             * only the project's own are expanded. */
            List<CustomField> configuredHere = new ArrayList<CustomField>()
            List<CustomField> everywhere = new ArrayList<CustomField>()
            Iterator<CustomField> availableFieldCursor = ordered.iterator()
            while (availableFieldCursor.hasNext()) {
                CustomField field = availableFieldCursor.next()
                if (namesThisProject(field)) {
                    configuredHere.add(field)
                } else {
                    everywhere.add(field)
                }
            }
            self.val(Pc.plural(fields.size(), "custom field") + " in scope, " +
                String.valueOf(configuredHere.size()) + " of them configured for this project")

            Nd ownNode = Nd.of("customFieldGroup", "Configured for this project")
            ownNode.link(links.projectFields(project.getKey()), null)
            if (configuredHere.isEmpty()) {
                ownNode.absent("No custom field carries a context that names this project. " +
                    "Every field in scope reaches it through a context that reaches every project.")
            } else {
                ownNode.val(Pc.plural(configuredHere.size(), "custom field"))
                Iterator<CustomField> configuredFieldCursor = configuredHere.iterator()
                while (configuredFieldCursor.hasNext()) {
                    CustomField field = configuredFieldCursor.next()
                    ownNode.add(customFieldNode(field, optionsManager))
                }
            }
            self.add(ownNode)

            /* Counted, not listed. These fields reach this project through a context
             * that reaches every project, so the list is identical on every project on
             * the instance and says nothing about this one. Eight hundred rows of it in
             * a project configuration report are eight hundred rows the reader has to
             * skip past to find the answer they came for. The number is worth knowing,
             * the list is not, and the link goes where the list actually lives. */
            Nd globalNode = Nd.of("customFieldGroup", "Reaching this project from a global context")
            globalNode.link(links.customFields(), null)
            if (everywhere.isEmpty()) {
                globalNode.absent("None. Every custom field in scope is configured for this project.")
            } else {
                globalNode.val(Pc.plural(everywhere.size(), "custom field") +
                    ", not listed here: the same list applies to every project on this instance")
            }
            self.add(globalNode)
        }
    }

    /* Whether any context of this field names this project by id. A global context is
     * deliberately not enough: it names no project at all, it names all of them. */
    private boolean namesThisProject(CustomField field) {
        List<FieldConfigScheme> schemes = field.getConfigurationSchemes()
        if (schemes == null) {
            return false
        }
        Iterator<FieldConfigScheme> schemeCursor = schemes.iterator()
        while (schemeCursor.hasNext()) {
            FieldConfigScheme scheme = schemeCursor.next()
            try {
                if (scheme.isGlobal() || scheme.isAllProjects()) {
                    continue
                }
                List<Long> ids = scheme.getAssociatedProjectIds()
                if (ids != null && ids.contains(project.getId())) {
                    return true
                }
            } catch (Exception ignored) {
                /* An association that cannot be read counts as naming the project.
                 * Expanding a field that turns out to be global costs a few rows;
                 * collapsing one that was configured here loses the answer. */
                return true
            }
        }
        return false
    }

    Nd customFieldNode(CustomField field, OptionsManager optionsManager) {
        Nd node = Nd.of("customField", Pc.orNa(field.getName()))
        node.ident(field.getId())
        node.link(links.customField(field.getIdAsLong()), null)
        return guard(node) { Nd self ->
            Object type = field.getCustomFieldType()
            String typeName = Pc.text(Pc.duck(type, "getName", null))
            self.val(typeName == null ? field.getId() : typeName)

            Object searcher = field.getCustomFieldSearcher()
            String searcherName = Pc.text(Pc.duck(searcher, "getDescriptor", null) == null
                ? null : Pc.duck(Pc.duck(searcher, "getDescriptor", null), "getName", null))
            self.add(Nd.of("customFieldSearcher", "Searcher")
                .val(searcherName == null ? "not set or not readable" : searcherName))

            if (Pc.text(field.getDescription()) != null) {
                self.add(Nd.of("customFieldDescription", "Description").val(field.getDescription()))
            }

            List<FieldConfigScheme> schemes = field.getConfigurationSchemes()
            if (schemes == null || schemes.isEmpty()) {
                self.add(Nd.of("customFieldContext", "Contexts")
                    .absent("The field has no context, so it applies nowhere."))
                return
            }
            int shown = 0
            Iterator<FieldConfigScheme> schemeCursor = schemes.iterator()
            while (schemeCursor.hasNext()) {
                FieldConfigScheme scheme = schemeCursor.next()
                if (!appliesToProject(scheme)) {
                    continue
                }
                shown++
                self.add(customFieldContextNode(field, scheme, optionsManager))
            }
            if (shown == 0) {
                /* The field is in scope for the project but none of its contexts
                 * claims the project by id. That is a real state worth naming
                 * rather than an empty list. */
                self.add(Nd.of("customFieldContext", "Contexts")
                    .absent("No context of this field names this project, although the field " +
                        "is reported as in scope. Check the context configuration."))
            }
        }
    }

    private boolean appliesToProject(FieldConfigScheme scheme) {
        try {
            if (scheme.isGlobal() || scheme.isAllProjects()) {
                return true
            }
            List<Long> ids = scheme.getAssociatedProjectIds()
            return ids != null && ids.contains(project.getId())
        } catch (Exception ignored) {
            /* When the association cannot be read, the context is shown rather than
             * hidden: an unreadable association must not silently remove a context
             * from the report. */
            return true
        }
    }

    Nd customFieldContextNode(CustomField field, FieldConfigScheme scheme, OptionsManager optionsManager) {
        Nd node = Nd.of("customFieldContext", "Context: " + Pc.orNa(scheme.getName()))
        node.ident(scheme.getId())
        node.link(links.customFieldContext(field.getIdAsLong(), scheme.getId()), null)
        return guard(node) { Nd self ->
            if (Pc.text(scheme.getDescription()) != null) {
                self.val(scheme.getDescription())
            }

            self.add(contextScopeNode(scheme))

            Nd typeNode = Nd.of("contextIssueTypes", "Applies to issue types")
            if (scheme.isAllIssueTypes()) {
                typeNode.val("every issue type")
            } else {
                Collection<IssueType> types = scheme.getAssociatedIssueTypes()
                List<String> names = new ArrayList<String>()
                if (types != null) {
                    Iterator<IssueType> typeCursor = types.iterator()
                    while (typeCursor.hasNext()) {
                        IssueType type = typeCursor.next()
                        if (type != null) {
                            names.add(type.getName())
                        }
                    }
                }
                typeNode.val(names.isEmpty() ? "no issue type" : names.join(", "))
            }
            self.add(typeNode)

            Map<String, FieldConfig> configs = scheme.getConfigs()
            if (configs == null || configs.isEmpty()) {
                self.add(Nd.of("contextConfig", "Configuration")
                    .absent("The context carries no configuration."))
                return
            }
            Set<Long> seen = new LinkedHashSet<Long>()
            Iterator<Map.Entry<String, FieldConfig>> configCursor = configs.entrySet().iterator()
            while (configCursor.hasNext()) {
                Map.Entry<String, FieldConfig> entry = configCursor.next()
                FieldConfig config = entry.getValue()
                if (config == null || !seen.add(config.getId())) {
                    continue
                }
                self.add(fieldConfigNode(field, config, optionsManager))
            }
        }
    }

    /* A context that names other projects is the single most consequential thing on
     * this page: a change made here reaches every one of them, and the administrator
     * reading this report can see none of them from the screen they are on. The keys
     * used to be a comma-joined string, which is unreachable - a node carries one
     * link, so a list inside one node can carry none. Each project is its own node
     * now, with its name and a link into that project. */
    private static final int MAX_CONTEXT_PROJECTS = 50

    private Nd contextScopeNode(FieldConfigScheme scheme) {
        Nd node = Nd.of("contextScope", "Applies to projects")
        return guard(node) { Nd self ->
            if (scheme.isGlobal() || scheme.isAllProjects()) {
                /* Said in the value, not as a note. On an instance with four hundred
                 * custom fields this is true of four hundred default contexts, and a
                 * note repeated four hundred times is not an observation - it buries
                 * every real one under itself. */
                self.val("every project on this instance, not only this one")
                return
            }
            List<Project> projects = scheme.getAssociatedProjectObjects()
            if (projects == null || projects.isEmpty()) {
                self.absent("No project. This context applies nowhere.")
                return
            }
            self.val(Pc.plural(projects.size(), "project"))
            int shown = 0
            Iterator<Project> associatedCursor = projects.iterator()
            while (associatedCursor.hasNext()) {
                Project associated = associatedCursor.next()
                if (shown >= MAX_CONTEXT_PROJECTS) {
                    break
                }
                shown++
                Nd projectNode = Nd.of("contextProject", Pc.orNa(associated.getKey()))
                projectNode.ident(associated.getId())
                projectNode.link(links.projectSummary(associated.getKey()), null)
                String name = Pc.orNa(associated.getName())
                /* Which of them is the project this report is about. In a list of
                 * forty keys that is not obvious, and it is the first thing the
                 * reader looks for. */
                boolean isThisProject = associated.getId() != null &&
                    associated.getId().equals(project.getId())
                projectNode.val(isThisProject ? name + " - this project" : name)
                self.add(projectNode)
            }
            if (projects.size() > shown) {
                self.state = Pc.TRUNCATED
                self.note("Only the first " + String.valueOf(shown) + " of " +
                    String.valueOf(projects.size()) + " projects are listed. The rest are on " +
                    "the context, not missing from it.")
            }
        }
    }

    Nd fieldConfigNode(CustomField field, FieldConfig config, OptionsManager optionsManager) {
        Nd node = Nd.of("contextConfig", "Configuration: " + Pc.orNa(config.getName()))
        node.ident(config.getId())
        return guard(node) { Nd self ->
            if (Pc.text(config.getDescription()) != null) {
                self.val(config.getDescription())
            }
            self.add(defaultValueNode(field, config))
            if (optionsManager == null) {
                self.add(Nd.of("contextOptions", "Options")
                    .failed("OptionsManager is not available, so options could not be read."))
                return
            }
            Object options = null
            try {
                options = optionsManager.getOptions(config)
            } catch (Exception error) {
                self.add(Nd.of("contextOptions", "Options").failed(describe(error)))
                return
            }
            if (options == null || ((Collection) options).isEmpty()) {
                /* A field type without options is the normal case, not a defect.
                 * Saying so beats an empty node the reader has to interpret. */
                self.add(Nd.of("contextOptions", "Options")
                    .absent("This field type carries no option list."))
                return
            }
            Nd optionsNode = Nd.of("contextOptions", "Options")
            optionsNode.val(String.valueOf(((Collection) options).size()) + " options")
            Iterator<?> rawCursor = ((Collection) options).iterator()
            while (rawCursor.hasNext()) {
                Object raw = rawCursor.next()
                optionsNode.add(optionNode((Option) raw))
            }
            self.add(optionsNode)
        }
    }

    /* What a field is pre-filled with in this context. It is per context, not per
     * field, so two projects can see different defaults on the same field and the
     * field list alone never shows it. The value is whatever the field type stores -
     * an Option, a date, a user - so it is rendered through the type rather than
     * assumed to be a string. A type that has no default says so; a read that failed
     * says something else. */
    private Nd defaultValueNode(CustomField field, FieldConfig config) {
        Nd node = Nd.of("contextDefault", "Default value")
        return guard(node) { Nd self ->
            /* The field is handed in rather than read back out of the FieldConfig.
             * FieldConfig.getCustomField() is deprecated since Jira 8.15 in favour of
             * getConfigurableField(), and ConfigurableField exposes no field type at
             * all - reaching one through it means an unchecked cast back to
             * CustomField, which is the deprecated call with the warning removed. The
             * caller already holds the field, so nothing has to be asked for twice. */
            CustomFieldType type = field == null ? null : field.getCustomFieldType()
            if (type == null) {
                self.failed("The field type of this context could not be resolved, " +
                    "so its default value was not read.")
                return
            }
            Object value = type.getDefaultValue(config)
            if (value == null) {
                self.absent("No default. The field starts empty.")
                return
            }
            if (value instanceof Collection) {
                List<String> parts = new ArrayList<String>()
                Iterator<?> elementCursor = ((Collection<?>) value).iterator()
                while (elementCursor.hasNext()) {
                    Object element = elementCursor.next()
                    parts.add(defaultValueText(element))
                }
                self.val(parts.isEmpty() ? "No default. The field starts empty." : parts.join(", "))
                return
            }
            self.val(defaultValueText(value))
        }
    }

    /* An Option prints as its value rather than as its class name, and everything
     * else falls back to what the object itself says it is. */
    private static String defaultValueText(Object value) {
        if (value == null) {
            return Pc.NA
        }
        if (value instanceof Option) {
            return Pc.orNa(((Option) value).getValue())
        }
        Object userName = Pc.duck(value, "getDisplayName", null)
        if (userName != null) {
            return userName.toString()
        }
        return Pc.orNa(value)
    }

    private Nd optionNode(Option option) {
        Nd node = Nd.of("contextOption", Pc.orNa(option.getValue()))
        node.ident(option.getOptionId())
        Boolean disabled = option.getDisabled()
        if (Boolean.TRUE.equals(disabled)) {
            node.val("disabled")
        }
        List<Option> children = option.getChildOptions()
        if (children != null) {
            Iterator<Option> childCursor = children.iterator()
            while (childCursor.hasNext()) {
                Option child = childCursor.next()
                node.add(optionNode(child))
            }
        }
        return node
    }

    /* ---- 5. workflow scheme, every layer ---------------------------------- */

    Nd workflowScheme() {
        Nd node = Nd.of("workflowScheme", "Workflows")
        node.link(links.projectWorkflows(project.getKey()), null)
        return guard(node) { Nd self ->
            WorkflowSchemeManager schemeManager = ComponentAccessor.getComponent(WorkflowSchemeManager)
            WorkflowManager workflowManager = ComponentAccessor.getComponent(WorkflowManager)
            if (schemeManager == null || workflowManager == null) {
                self.failed("The workflow managers are not available in this instance.")
                return
            }
            AssignableWorkflowScheme scheme = schemeManager.getWorkflowSchemeObj(project)
            if (scheme == null) {
                self.absent("No workflow scheme is associated with this project.")
                return
            }
            self.label = "Workflows: " + Pc.orNa(scheme.getName())
            self.ident(scheme.getId())
            self.link(links.workflowScheme(scheme.getId()), null)
            if (Pc.text(scheme.getDescription()) != null) {
                self.val(scheme.getDescription())
            }

            /* getMappings holds the explicit rows; the default row is separate and
             * is what every issue type without a row resolves to. Both are layers,
             * so both are reported, and the default is named as such rather than
             * being silently applied to a list of issue types. */
            Map<String, String> mappings = new LinkedHashMap<String, String>()
            try {
                Map<String, String> raw = scheme.getMappings()
                if (raw != null) {
                    mappings.putAll(raw)
                }
            } catch (Exception error) {
                self.diagnostics.add("The explicit workflow layers could not be read: " + describe(error))
            }

            String defaultWorkflow = null
            try {
                defaultWorkflow = scheme.getActualDefaultWorkflow()
            } catch (Exception error) {
                self.diagnostics.add("The default workflow could not be read: " + describe(error))
            }

            Map<String, String> issueTypeNames = new LinkedHashMap<String, String>()
            Iterator<IssueType> typeCursor = projectIssueTypes().iterator()
            while (typeCursor.hasNext()) {
                IssueType type = typeCursor.next()
                issueTypeNames.put(type.getId(), type.getName())
            }
            boolean issueTypesKnown = issueTypesFailure == null
            if (!issueTypesKnown) {
                self.diagnostics.add("The issue types of this project could not be read (" +
                    issueTypesFailure + "), so a layer cannot be checked against them.")
            }

            /* A draft is an edited copy of this scheme that has not been published.
             * The live layers below are what runs today; the draft is what somebody
             * left half-finished, and it is invisible on every screen except the
             * scheme's own. Naming who left it and when is the point. */
            Nd draftNode = Nd.of("workflowSchemeDraft", "Unpublished draft")
            guard(draftNode) { Nd inner ->
                if (!schemeManager.hasDraft(scheme)) {
                    inner.absent("The scheme has no unpublished draft.")
                    return
                }
                DraftWorkflowScheme draft = schemeManager.getDraftForParent(scheme)
                if (draft == null) {
                    inner.failed("The scheme reports a draft that could not be read.")
                    return
                }
                inner.ident(draft.getId())
                List<String> facts = new ArrayList<String>()
                ApplicationUser modifier = draft.getLastModifiedUser()
                facts.add(modifier == null
                    ? "last changed by an unknown user" : "last changed by " + userLabel(modifier))
                if (draft.getLastModifiedDate() != null) {
                    facts.add("on " + Pc.dateText(draft.getLastModifiedDate()))
                }
                inner.val(facts.join(", "))
                inner.note("The draft is not in effect. What the layers below describe is what runs.")
            }
            self.add(draftNode)

            Nd defaultLayer = Nd.of("workflowLayer", "Layer: default (every other issue type)")
            if (defaultWorkflow == null) {
                defaultLayer.absent("No default workflow, or it could not be read")
            } else {
                defaultLayer.add(workflowNode(workflowManager, defaultWorkflow))
            }
            self.add(defaultLayer)

            Iterator<Map.Entry<String, String>> entryCursor = mappings.entrySet().iterator()
            while (entryCursor.hasNext()) {
                Map.Entry<String, String> entry = entryCursor.next()
                String issueTypeId = entry.getKey()
                /* The mapping carries the default workflow under a null issue type
                 * id. That is the same layer the block above already reported by
                 * name, so rendering it again would produce a second, nameless
                 * "issue type null" row for a layer that is neither nameless nor a
                 * second one. */
                if (issueTypeId == null) {
                    continue
                }
                String name = issueTypeNames.get(issueTypeId)
                Nd layer = Nd.of("workflowLayer",
                    "Layer: issue type " + (name == null ? String.valueOf(issueTypeId) : name))
                layer.ident(issueTypeId)
                if (name == null && issueTypesKnown) {
                    /* A layer for an issue type the project does not carry is not a
                     * read failure and not nothing: it is a configuration leftover,
                     * and naming it is the point of the report. Only claimed when the
                     * issue types were actually read - otherwise the report would
                     * invent leftovers out of its own blind spot. */
                    layer.note("This layer maps an issue type that is not in the " +
                        "issue type scheme of this project.")
                }
                layer.add(workflowNode(workflowManager, entry.getValue()))
                self.add(layer)
            }
        }
    }

    Nd workflowNode(WorkflowManager workflowManager, String workflowName) {
        Nd node = Nd.of("workflow", "Workflow: " + Pc.orNa(workflowName))
        node.link(links.workflow(workflowName, false), null)
        return guard(node) { Nd self ->
            JiraWorkflow workflow = workflowManager.getWorkflow(workflowName)
            if (workflow == null) {
                self.failed("The workflow scheme names a workflow that could not be loaded.")
                return
            }
            List<String> facts = new ArrayList<String>()
            try {
                facts.add(workflow.isActive() ? "active" : "inactive")
            } catch (Exception ignored) {
                facts.add("active state not readable")
            }
            try {
                facts.add(workflow.isSystemWorkflow() ? "system" : "custom")
            } catch (Exception ignored) {
                facts.add("system state not readable")
            }
            try {
                if (workflow.hasDraftWorkflow()) {
                    facts.add("has an unpublished draft")
                }
            } catch (Exception ignored) {
                /* Draft state is an extra, and its absence must not cost the
                 * whole workflow node. */
            }
            self.val(facts.join(", "))
            if (Pc.text(workflow.getDescription()) != null) {
                self.add(Nd.of("workflowDescription", "Description").val(workflow.getDescription()))
            }

            List<Status> statuses = workflow.getLinkedStatusObjects()
            if (statuses == null || statuses.isEmpty()) {
                self.add(Nd.of("workflowStatus", "Statuses").absent("The workflow has no linked status."))
                return
            }
            Iterator<Status> statusCursor = statuses.iterator()
            while (statusCursor.hasNext()) {
                Status status = statusCursor.next()
                self.add(statusNode(workflow, status))
            }

            /* Global and initial transitions belong to no single status, so they
             * would vanish if only the per-status lists were printed. */
            self.add(looseTransitions(workflow))
        }
    }

    private Nd statusNode(JiraWorkflow workflow, Status status) {
        Nd node = Nd.of("workflowStatus", "Status: " + Pc.orNa(status.getName()))
        node.ident(status.getId())
        return guard(node) { Nd self ->
            Object category = status.getStatusCategory()
            String categoryName = Pc.text(Pc.duck(category, "getName", null))
            self.val(categoryName == null ? "category not readable" : "category " + categoryName)

            StepDescriptor step = workflow.getLinkedStep(status)
            if (step == null) {
                self.failed("The status is linked to no workflow step.")
                return
            }
            self.add(metaAttributes("workflowStatusProperties", "Status properties",
                step.getMetaAttributes(), null))
            List actions = step.getActions()
            if (actions == null || actions.isEmpty()) {
                /* A status with no transition of its own is the normal shape of a
                 * Jira Software simplified workflow: those move issues with global
                 * transitions, which belong to the workflow rather than to any one
                 * status. Reporting that as "not configured" accuses a working
                 * configuration of a defect. Only a status that has neither is a real
                 * dead end, and that one is worth saying out loud. */
                int loose = looseActionCount(workflow)
                Nd transitions = Nd.of("workflowTransition", "Transitions")
                if (loose > 0) {
                    transitions.val("None of its own. This workflow moves issues with " +
                        Pc.plural(loose, "global or initial transition") +
                        ", listed under \"Global and initial transitions\".")
                } else {
                    transitions.absent("No transition leaves this status, and the workflow " +
                        "defines no global or initial transition either. An issue that reaches " +
                        "this status cannot leave it.")
                }
                self.add(transitions)
                return
            }
            Iterator<?> rawCursor = actions.iterator()
            while (rawCursor.hasNext()) {
                Object raw = rawCursor.next()
                self.add(transitionNode(workflow, (ActionDescriptor) raw, status))
            }
        }
    }

    /* How many transitions belong to the workflow rather than to a status. Read the
     * same way looseTransitions reads them, so the two can never disagree. A read that
     * fails counts as zero here on purpose: the caller only uses it to decide which of
     * two sentences to print, and the group below reports the failure properly. */
    private static int looseActionCount(JiraWorkflow workflow) {
        try {
            Object descriptor = workflow.getDescriptor()
            List globals = (List) Pc.duck(descriptor, "getGlobalActions", null)
            List initials = (List) Pc.duck(descriptor, "getInitialActions", null)
            return (globals == null ? 0 : globals.size()) + (initials == null ? 0 : initials.size())
        } catch (Exception ignored) {
            return 0
        }
    }

    private Nd looseTransitions(JiraWorkflow workflow) {
        Nd node = Nd.of("workflowTransitionGroup", "Global and initial transitions")
        return guard(node) { Nd self ->
            List<ActionDescriptor> loose = new ArrayList<ActionDescriptor>()
            Object descriptor = workflow.getDescriptor()
            List globals = (List) Pc.duck(descriptor, "getGlobalActions", null)
            List initials = (List) Pc.duck(descriptor, "getInitialActions", null)
            if (globals != null) {
                Iterator<?> globalActionCursor = globals.iterator()
                while (globalActionCursor.hasNext()) {
                    Object raw = globalActionCursor.next()
                    loose.add((ActionDescriptor) raw)
                }
            }
            if (initials != null) {
                Iterator<?> initialActionCursor = initials.iterator()
                while (initialActionCursor.hasNext()) {
                    Object raw = initialActionCursor.next()
                    loose.add((ActionDescriptor) raw)
                }
            }
            if (loose.isEmpty()) {
                self.absent("The workflow has no global and no initial transition.")
                return
            }
            /* A global or initial transition belongs to no status, so there is no
             * status for a self transition to stay in and none is claimed. */
            Iterator<ActionDescriptor> actionCursor = loose.iterator()
            while (actionCursor.hasNext()) {
                ActionDescriptor action = actionCursor.next()
                self.add(transitionNode(workflow, action, null))
            }
        }
    }

    /* Workflow properties. Jira keeps them as meta attributes on the step or on the
     * transition, and they are what makes a status read-only, what hides a transition
     * from the UI, and what an app hangs its own behaviour on. Nothing else in this
     * report shows them. The one attribute that is already reported as the transition
     * screen is skipped here rather than printed twice. */
    private static Nd metaAttributes(String kind, String label, Map meta, String skipKey) {
        Nd node = Nd.of(kind, label)
        if (meta == null || meta.isEmpty()) {
            return node.absent("No property is set.")
        }
        List<Nd> entries = new ArrayList<Nd>()
        Iterator<?> metadataCursor = meta.entrySet().iterator()
        while (metadataCursor.hasNext()) {
            Object rawEntry = metadataCursor.next()
            Map.Entry<?, ?> entry = (Map.Entry<?, ?>) rawEntry
            String key = Pc.text(entry.getKey())
            if (key == null || key.equals(skipKey)) {
                continue
            }
            entries.add(Nd.of(kind + "Entry", key).val(Pc.orNa(entry.getValue())))
        }
        if (entries.isEmpty()) {
            return node.absent("No property is set.")
        }
        /* One property does not need a row of its own plus a parent row that says there
         * is one. Every status of every workflow carries jira.status.id, so that shape
         * cost two rows per status for a value that fits in one. */
        if (entries.size() == 1) {
            Nd only = entries.get(0)
            return node.val(Pc.orNa(only.label) + " = " + Pc.orNa(only.value))
        }
        node.val(Pc.plural(entries.size(), "property"))
        node.addAll(entries)
        return node
    }

    private Nd transitionNode(JiraWorkflow workflow, ActionDescriptor action, Status origin) {
        Nd node = Nd.of("workflowTransition", "Transition: " + Pc.orNa(action.getName()))
        node.ident(action.getId())
        return guard(node) { Nd self ->
            self.val(targetText(workflow, action, origin))

            /* Named, not counted. "4 post functions" tells an administrator that
             * something happens on this transition without telling them what, which
             * is the one thing they opened the transition to find out. A list that
             * could not be read still says so rather than reporting nothing. */
            self.add(descriptorGroup("workflowCondition", "Conditions", conditions(action)))
            self.add(descriptorGroup("workflowValidator", "Validators", safeList(action.getValidators())))
            self.add(descriptorGroup("workflowFunction", "Pre functions", preFunctions(action)))
            self.add(descriptorGroup("workflowFunction", "Post functions", postFunctions(action)))

            Map meta = action.getMetaAttributes()
            Object screenId = meta == null ? null : meta.get(JiraWorkflow.ACTION_SCREEN_ATTRIBUTE)
            Nd screenNode = Nd.of("workflowScreen", "Transition screen")
            if (screenId == null) {
                screenNode.absent("No screen, the transition happens without a form")
            } else {
                screenNode.val("screen " + screenId.toString()).ident(screenId)
                screenNode.link(links.screen(screenId), null)
            }
            self.add(screenNode)
            self.add(metaAttributes("workflowTransitionProperties", "Transition properties",
                action.getMetaAttributes(), JiraWorkflow.ACTION_SCREEN_ATTRIBUTE))
        }
    }

    /* One node per condition, validator or post function, named the way the workflow
     * itself names it. A null list means the read failed and says so; an empty list
     * means there really is none. */
    private static Nd descriptorGroup(String kind, String label, List<Object> items) {
        Nd node = Nd.of(kind, label)
        if (items == null) {
            return node.failed("The list could not be read, so this is not an empty list.")
        }
        if (items.isEmpty()) {
            return node.absent("none")
        }
        node.val(Pc.plural(items.size(), "entry").replace("entrys", "entries"))
        Iterator<?> itemCursor = items.iterator()
        while (itemCursor.hasNext()) {
            Object item = itemCursor.next()
            Nd child = Nd.of(kind + "Item", descriptorLabel(item))
            String type = Pc.text(Pc.duck(item, "getType", null))
            if (type != null) {
                child.val(type)
            }
            node.add(child)
        }
        return node
    }

    /* The workflow descriptor keeps the implementation in its arguments rather than
     * in a name: class.name for a scripted or built-in entry, full.module.key for one
     * that comes from a plugin module. Both are printed as they are found, and the
     * type is the fallback - nothing here is translated into a friendlier name that
     * would no longer match what the workflow XML says. */
    private static String descriptorLabel(Object descriptor) {
        Object rawArgs = Pc.duck(descriptor, "getArgs", null)
        if (rawArgs instanceof Map) {
            Map<?, ?> args = (Map<?, ?>) rawArgs
            String moduleKey = Pc.text(args.get("full.module.key"))
            if (moduleKey != null) {
                return moduleKey
            }
            String className = Pc.text(args.get("class.name"))
            if (className != null) {
                int dot = className.lastIndexOf(".")
                return dot < 0 ? className : className.substring(dot + 1)
            }
        }
        String name = Pc.text(Pc.duck(descriptor, "getName", null))
        if (name != null) {
            return name
        }
        String type = Pc.text(Pc.duck(descriptor, "getType", null))
        return type == null ? "unnamed entry" : type
    }

    private static List<Object> safeList(Object list) {
        if (list == null) {
            return new ArrayList<Object>()
        }
        try {
            return new ArrayList<Object>((Collection) list)
        } catch (Exception ignored) {
            return null
        }
    }

    /* Conditions hang under a restriction and may nest inside further condition
     * groups, so the tree is flattened. The accessor for that nesting is not
     * identical across osworkflow builds, which is why it is asked for rather than
     * declared. */
    private static List<Object> conditions(ActionDescriptor action) {
        try {
            Object restriction = action.getRestriction()
            if (restriction == null) {
                return new ArrayList<Object>()
            }
            Object group = Pc.duck(restriction, "getConditionsDescriptor", null)
            if (group == null) {
                return null
            }
            List<Object> flat = new ArrayList<Object>()
            flattenConditions(group, flat)
            return flat
        } catch (Exception ignored) {
            return null
        }
    }

    private static void flattenConditions(Object group, List<Object> flat) {
        Object raw = Pc.duck(group, "getConditions", null)
        if (!(raw instanceof Collection)) {
            return
        }
        Iterator<?> entryCursor = ((Collection) raw).iterator()
        while (entryCursor.hasNext()) {
            Object entry = entryCursor.next()
            if (Pc.duck(entry, "getConditions", null) instanceof Collection) {
                flattenConditions(entry, flat)
            } else {
                flat.add(entry)
            }
        }
    }

    /* A pre-function runs before the transition, a post-function after it, and both
     * exist twice over: once on the action and once on its unconditional result.
     * They used to be reported together under the heading "Post functions", which
     * put every pre-function under a name that says the opposite of what it does.
     * Each list is now collected under its own heading. A read that fails returns
     * null and is reported as a failed read rather than as an empty list. */
    private static List<Object> preFunctions(ActionDescriptor action) {
        return functionsOf(action, true)
    }

    private static List<Object> postFunctions(ActionDescriptor action) {
        return functionsOf(action, false)
    }

    private static List<Object> functionsOf(ActionDescriptor action, boolean before) {
        try {
            List<Object> all = new ArrayList<Object>()
            List<Object> onAction = safeList(before ? action.getPreFunctions() : action.getPostFunctions())
            if (onAction == null) {
                return null
            }
            all.addAll(onAction)
            ResultDescriptor result = action.getUnconditionalResult()
            if (result != null) {
                List<Object> onResult = safeList(before ? result.getPreFunctions() : result.getPostFunctions())
                if (onResult == null) {
                    return null
                }
                all.addAll(onResult)
            }
            return all
        } catch (Exception ignored) {
            return null
        }
    }

    /* Where a transition leaves the issue. OSWorkflow writes no step attribute on a
     * result that does not change step, and ResultDescriptor then answers 0: that is
     * the field's initial value in the shipped bytecode, guarded by a protected
     * hasStep flag with no public accessor. A Jira step id is positive, so a step of
     * zero or less is a transition that stays where it is - not a step that could not
     * be read. Telling those two apart matters, because the old code printed "target
     * not readable" for both and put a read failure where there was none. The three
     * ways this can genuinely fail are now named separately from each other. */
    private static String targetText(JiraWorkflow workflow, ActionDescriptor action, Status origin) {
        try {
            ResultDescriptor result = action.getUnconditionalResult()
            if (result == null) {
                return "the transition names no result, so its target is unknown"
            }
            int stepId = result.getStep()
            if (stepId <= 0) {
                return origin == null
                    ? "stays in the status it started from"
                    : "stays in " + Pc.orNa(origin.getName())
            }
            Object descriptor = workflow.getDescriptor()
            Object step = Pc.duck(descriptor, "getStep", Integer.valueOf(stepId))
            if (step == null) {
                return "target step " + String.valueOf(stepId) + " is not in this workflow"
            }
            Status status = workflow.getLinkedStatus((StepDescriptor) step)
            return status == null
                ? "target step " + String.valueOf(stepId) + " is linked to no status"
                : "to " + status.getName()
        } catch (Exception error) {
            return "target not readable: " + error.getClass().getSimpleName()
        }
    }

    /* ---- 6. permission scheme --------------------------------------------- */

    Nd permissionScheme() {
        Nd node = Nd.of("permissionScheme", "Permissions")
        node.link(links.projectPermissions(project.getKey()), null)
        return guard(node) { Nd self ->
            PermissionSchemeManager manager = ComponentAccessor.getComponent(PermissionSchemeManager)
            if (manager == null) {
                self.failed("PermissionSchemeManager is not available in this instance.")
                return
            }
            Scheme scheme = manager.getSchemeFor(project)
            if (scheme == null) {
                self.absent("No permission scheme is associated with this project.")
                return
            }
            self.label = "Permissions: " + Pc.orNa(scheme.getName())
            self.ident(scheme.getId())
            self.link(links.permissionScheme(scheme.getId()), null)
            if (Pc.text(scheme.getDescription()) != null) {
                self.val(scheme.getDescription())
            }

            Object typeManager = ComponentAccessor.getComponent(PermissionTypeManager)
            Collection<SchemeEntity> entities = scheme.getEntities()
            if (entities == null || entities.isEmpty()) {
                self.add(Nd.of("permission", "Permissions")
                    .absent("The scheme grants nothing to anybody."))
                return
            }

            /* Grouped by permission, because that is the question an administrator
             * arrives with: who can do X here. */
            Map<String, List<SchemeEntity>> byPermission = new TreeMap<String, List<SchemeEntity>>()
            Iterator<SchemeEntity> permissionEntityCursor = entities.iterator()
            while (permissionEntityCursor.hasNext()) {
                SchemeEntity entity = permissionEntityCursor.next()
                String permission = String.valueOf(entity.getEntityTypeId())
                if (!byPermission.containsKey(permission)) {
                    byPermission.put(permission, new ArrayList<SchemeEntity>())
                }
                byPermission.get(permission).add(entity)
            }
            Iterator<Map.Entry<String, List<SchemeEntity>>> permissionCursor = byPermission.entrySet().iterator()
            while (permissionCursor.hasNext()) {
                Map.Entry<String, List<SchemeEntity>> entry = permissionCursor.next()
                Nd permissionNode = Nd.of("permission", permissionLabel(entry.getKey()))
                permissionNode.ident(entry.getKey())
                permissionNode.val(Pc.plural(entry.getValue().size(), "grant"))
                Iterator<SchemeEntity> permissionGrantCursor = entry.getValue().iterator()
                while (permissionGrantCursor.hasNext()) {
                    SchemeEntity entity = permissionGrantCursor.next()
                    permissionNode.add(grantNode(entity, typeManager))
                }
                self.add(permissionNode)
            }
        }
    }

    /* ---- 7. notification scheme ------------------------------------------- */

    Nd notificationScheme() {
        Nd node = Nd.of("notificationScheme", "Notifications")
        node.link(links.projectNotifications(project.getKey()), null)
        return guard(node) { Nd self ->
            NotificationSchemeManager manager = ComponentAccessor.getComponent(NotificationSchemeManager)
            if (manager == null) {
                self.failed("NotificationSchemeManager is not available in this instance.")
                return
            }
            Scheme scheme = manager.getSchemeFor(project)
            if (scheme == null) {
                self.absent("No notification scheme is associated with this project, " +
                    "so this project sends no notification.")
                return
            }
            self.label = "Notifications: " + Pc.orNa(scheme.getName())
            self.ident(scheme.getId())
            self.link(links.notificationScheme(scheme.getId()), null)
            if (Pc.text(scheme.getDescription()) != null) {
                self.val(scheme.getDescription())
            }

            Object typeManager = ComponentAccessor.getComponent(NotificationTypeManager)
            EventTypeManager eventTypeManager = ComponentAccessor.getComponent(EventTypeManager)
            Collection<SchemeEntity> entities = scheme.getEntities()
            if (entities == null || entities.isEmpty()) {
                self.add(Nd.of("event", "Events").absent("The scheme notifies nobody about anything."))
                return
            }
            Map<String, List<SchemeEntity>> byEvent = new LinkedHashMap<String, List<SchemeEntity>>()
            Iterator<SchemeEntity> notificationEntityCursor = entities.iterator()
            while (notificationEntityCursor.hasNext()) {
                SchemeEntity entity = notificationEntityCursor.next()
                String event = eventLabel(eventTypeManager, entity.getEntityTypeId())
                if (!byEvent.containsKey(event)) {
                    byEvent.put(event, new ArrayList<SchemeEntity>())
                }
                byEvent.get(event).add(entity)
            }
            Iterator<Map.Entry<String, List<SchemeEntity>>> eventCursor = byEvent.entrySet().iterator()
            while (eventCursor.hasNext()) {
                Map.Entry<String, List<SchemeEntity>> entry = eventCursor.next()
                Nd eventNode = Nd.of("event", entry.getKey())
                eventNode.val(Pc.plural(entry.getValue().size(), "recipient"))
                Iterator<SchemeEntity> eventNotificationCursor = entry.getValue().iterator()
                while (eventNotificationCursor.hasNext()) {
                    SchemeEntity entity = eventNotificationCursor.next()
                    eventNode.add(grantNode(entity, typeManager))
                }
                self.add(eventNode)
            }
        }
    }

    private static String eventLabel(EventTypeManager manager, Object entityTypeId) {
        if (entityTypeId == null) {
            return "unknown event"
        }
        if (manager == null) {
            return "event " + entityTypeId.toString()
        }
        try {
            EventType type = manager.getEventType(Long.valueOf(entityTypeId.toString()))
            if (type == null) {
                return "event " + entityTypeId.toString()
            }
            /* A custom event is one somebody added, and it fires only where a post
             * function or a listener was wired to fire it. That is worth telling
             * apart from the events Jira ships with. */
            return type.isSystemEventType() ? type.getName() : type.getName() + " (custom event)"
        } catch (Exception ignored) {
            return "event " + entityTypeId.toString()
        }
    }

    /* ---- 8. issue security scheme ----------------------------------------- */

    Nd issueSecurityScheme() {
        Nd node = Nd.of("issueSecurityScheme", "Issue security")
        node.link(links.projectIssueSecurity(project.getKey()), null)
        return guard(node) { Nd self ->
            IssueSecuritySchemeManager manager = ComponentAccessor.getComponent(IssueSecuritySchemeManager)
            if (manager == null) {
                self.failed("IssueSecuritySchemeManager is not available in this instance.")
                return
            }
            Scheme scheme = manager.getSchemeFor(project)
            if (scheme == null) {
                self.absent("No issue security scheme is associated, " +
                    "so no issue in this project carries a security level.")
                return
            }
            self.label = "Issue security: " + Pc.orNa(scheme.getName())
            self.ident(scheme.getId())
            self.link(links.issueSecurityScheme(scheme.getId()), null)
            if (Pc.text(scheme.getDescription()) != null) {
                self.val(scheme.getDescription())
            }

            Object typeManager = ComponentAccessor.getComponent(IssueSecurityTypeManager)
            IssueSecurityLevelManager levelManager =
                ComponentAccessor.getComponent(IssueSecurityLevelManager)

            Map<String, List<SchemeEntity>> byLevel = new LinkedHashMap<String, List<SchemeEntity>>()
            Collection<SchemeEntity> entities = scheme.getEntities()
            if (entities != null) {
                Iterator<SchemeEntity> securityEntityCursor = entities.iterator()
                while (securityEntityCursor.hasNext()) {
                    SchemeEntity entity = securityEntityCursor.next()
                    String level = String.valueOf(entity.getEntityTypeId())
                    if (!byLevel.containsKey(level)) {
                        byLevel.put(level, new ArrayList<SchemeEntity>())
                    }
                    byLevel.get(level).add(entity)
                }
            }

            List<IssueSecurityLevel> levels = null
            if (levelManager != null) {
                try {
                    levels = levelManager.getIssueSecurityLevels(scheme.getId().longValue())
                } catch (Exception error) {
                    self.diagnostics.add("The security levels could not be read: " + describe(error))
                }
            }
            if (levels == null || levels.isEmpty()) {
                self.add(Nd.of("issueSecurityLevel", "Levels")
                    .absent("The scheme defines no level, or the levels could not be read."))
                return
            }
            /* Which level a new issue gets when nobody picks one. It is set per
             * project rather than per scheme, so it cannot be read off the scheme and
             * is invisible in a list of levels. A null default is a real answer: it
             * means a new issue carries no security level at all. */
            Long defaultLevel = null
            boolean defaultLevelKnown = false
            if (levelManager != null) {
                try {
                    defaultLevel = levelManager.getDefaultSecurityLevel(project)
                    defaultLevelKnown = true
                } catch (Exception error) {
                    self.diagnostics.add("The default security level of this project could not be " +
                        "read: " + describe(error))
                }
            }
            Nd defaultNode = Nd.of("issueSecurityDefault", "Default level for new issues")
            if (!defaultLevelKnown) {
                defaultNode.failed("The default security level could not be read.")
            } else if (defaultLevel == null) {
                defaultNode.absent("None. A new issue carries no security level unless one is chosen.")
            } else {
                defaultNode.ident(defaultLevel)
                String defaultName = null
                Iterator<IssueSecurityLevel> candidateLevelCursor = levels.iterator()
                while (candidateLevelCursor.hasNext()) {
                    IssueSecurityLevel candidate = candidateLevelCursor.next()
                    if (candidate.getId() != null &&
                            candidate.getId().longValue() == defaultLevel.longValue()) {
                        defaultName = candidate.getName()
                    }
                }
                defaultNode.val(defaultName == null
                    ? "level " + String.valueOf(defaultLevel) + ", which this scheme does not define"
                    : defaultName)
                if (defaultName == null) {
                    defaultNode.note("The default names a level that this scheme does not define.")
                }
            }
            self.add(defaultNode)

            Iterator<IssueSecurityLevel> levelCursor = levels.iterator()
            while (levelCursor.hasNext()) {
                IssueSecurityLevel level = levelCursor.next()
                Nd levelNode = Nd.of("issueSecurityLevel", "Level: " + Pc.orNa(level.getName()))
                levelNode.ident(level.getId())
                List<String> levelFacts = new ArrayList<String>()
                if (defaultLevelKnown && defaultLevel != null && level.getId() != null &&
                        level.getId().longValue() == defaultLevel.longValue()) {
                    levelFacts.add("default for new issues")
                }
                if (Pc.text(level.getDescription()) != null) {
                    levelFacts.add(level.getDescription())
                }
                if (!levelFacts.isEmpty()) {
                    levelNode.val(levelFacts.join(" - "))
                }
                List<SchemeEntity> members = byLevel.get(String.valueOf(level.getId()))
                if (members == null || members.isEmpty()) {
                    levelNode.add(Nd.of("issueSecurityMember", "Members")
                        .absent("Nobody is granted this level."))
                } else {
                    Iterator<SchemeEntity> levelMemberCursor = members.iterator()
                    while (levelMemberCursor.hasNext()) {
                        SchemeEntity entity = levelMemberCursor.next()
                        levelNode.add(grantNode(entity, typeManager))
                    }
                }
                self.add(levelNode)
            }
        }
    }

    /* ADMINISTER_PROJECTS is what the database stores; "Administer Projects" is what
     * the administration screen shows and what an administrator is looking for. Both
     * are printed, because the key is what a support conversation or a database query
     * needs. The readable half comes out of Jira's own permission registry and its
     * own translations, so it matches the screen instead of a table kept here. */
    private String permissionLabel(String key) {
        String raw = Pc.text(key)
        if (raw == null) {
            return "unknown permission"
        }
        try {
            Object manager = ComponentAccessor.getComponent(
                Class.forName("com.atlassian.jira.security.plugin.ProjectPermissionTypesManager"))
            if (manager == null || i18n == null) {
                return raw
            }
            Object permissionKey = Class.forName("com.atlassian.jira.security.plugin.ProjectPermissionKey")
                .getConstructor(String).newInstance(raw)
            Object option = Pc.duck(manager, "withKey", permissionKey)
            if (option == null || !Boolean.TRUE.equals(Pc.duck(option, "isDefined", null))) {
                return raw
            }
            Object permission = Pc.duck(option, "get", null)
            String nameKey = Pc.text(Pc.duck(permission, "getNameI18nKey", null))
            if (nameKey == null) {
                return raw
            }
            String name = Pc.text(i18n.getText(nameKey))
            /* An unresolved i18n key comes back as the key itself. Printing that would
             * replace a readable constant with an unreadable one. */
            if (name == null || name.equals(nameKey)) {
                return raw
            }
            return name + " (" + raw + ")"
        } catch (Throwable ignored) {
            return raw
        }
    }

    /* ---- the grant, resolved through Jira's own type registry -------------- */

    /* No table of type strings lives in this file. The scheme type registry is
     * asked for the display name of the type and for the display form of the
     * parameter, which is exactly what the administration screen shows. When the
     * registry cannot answer, the raw type and parameter are printed rather than
     * being dropped or guessed at. */
    private Nd grantNode(SchemeEntity entity, Object typeManager) {
        String rawType = Pc.orNa(entity.getType())
        String parameter = Pc.text(entity.getParameter())

        Object schemeType = null
        if (typeManager != null) {
            schemeType = Pc.duck(typeManager, "getSchemeType", entity.getType())
            if (schemeType == null) {
                schemeType = Pc.duck(typeManager, "getNotificationType", entity.getType())
            }
        }

        String typeLabel = Pc.text(Pc.duck(schemeType, "getDisplayName", null))
        Nd node = Nd.of("grant", typeLabel == null ? rawType : typeLabel)
        node.ident(entity.getId())

        if (parameter == null) {
            return node
        }
        String rendered = Pc.text(Pc.duck(schemeType, "getArgumentDisplay", parameter))
        if (rendered == null) {
            rendered = resolveParameter(entity.getType(), parameter)
        }
        node.val(rendered == null ? parameter : rendered)
        if (typeLabel == null) {
            node.note("The scheme type registry did not know the type '" + rawType +
                "', so the raw type and parameter are shown.")
        }
        if (rawType.toLowerCase(Locale.ROOT).contains("group")) {
            node.add(groupMembers(parameter))
        }
        return node
    }

    /* A grant to a group names the group, and the group is the one thing on this page
     * whose contents an administrator cannot see from here. Who is actually in it is
     * the answer they came for. The list is capped hard: jira-software-users can be
     * five figures, and a report that pastes it is unusable and slow. What the cap cut
     * is stated, so a shortened list is never mistaken for the whole one. */
    private static final int MAX_GROUP_MEMBERS = 25

    private Nd groupMembers(String groupName) {
        Nd node = Nd.of("grantGroupMembers", "Members of " + Pc.orNa(groupName))
        return guard(node) { Nd self ->
            GroupManager manager = ComponentAccessor.getComponent(GroupManager)
            if (manager == null) {
                self.failed("GroupManager is not available, so the members were not read.")
                return
            }
            int total = manager.getUsersInGroupCount(groupName)
            if (total <= 0) {
                self.absent("The group is empty, so this grant reaches nobody.")
                return
            }
            Page<ApplicationUser> page = manager.getUsersInGroup(groupName, Boolean.TRUE,
                PageRequests.request(Long.valueOf(0L), Integer.valueOf(MAX_GROUP_MEMBERS)))
            List<ApplicationUser> members = page == null ? null : page.getValues()
            if (members == null) {
                self.failed("The group has " + Pc.plural(total, "member") +
                    ", but they could not be listed.")
                return
            }
            self.val(Pc.plural(total, "member"))
            Iterator<ApplicationUser> memberCursor = members.iterator()
            while (memberCursor.hasNext()) {
                ApplicationUser member = memberCursor.next()
                self.add(Nd.of("grantGroupMember", userLabel(member))
                    .val(member.isActive() ? "active" : "inactive"))
            }
            if (total > members.size()) {
                self.state = Pc.TRUNCATED
                self.note("Only the first " + String.valueOf(members.size()) + " of " +
                    String.valueOf(total) + " members are listed. The rest are in the group, " +
                    "not missing from it.")
            }
        }
    }

    /* The three parameter kinds this report can resolve on its own when the
     * registry declines. Anything else keeps its raw value: an unresolved id is
     * still true, an invented name would not be. */
    private String resolveParameter(String type, String parameter) {
        if (type == null) {
            return null
        }
        try {
            if (type.toLowerCase(Locale.ROOT).contains("role")) {
                ProjectRoleManager roleManager = ComponentAccessor.getComponent(ProjectRoleManager)
                if (roleManager != null) {
                    ProjectRole role = roleManager.getProjectRole(Long.valueOf(parameter))
                    if (role != null) {
                        return "project role " + role.getName()
                    }
                }
            }
            if (type.toLowerCase(Locale.ROOT).contains("user")) {
                /* HAPI rather than ComponentAccessor, which is what the ScriptRunner
                 * editor asks for here. Both getByKey and getByName return the same
                 * ApplicationUser, so this is a straight substitution and not a change
                 * of behaviour: a scheme grant stores either a user key or a user
                 * name depending on its age, so both are still tried, in that order. */
                ApplicationUser user = Users.getByKey(parameter)
                if (user == null) {
                    user = Users.getByName(parameter)
                }
                if (user != null) {
                    return userLabel(user)
                }
            }
        } catch (Exception ignored) {
            /* Falling through to the raw parameter is the correct outcome here. */
        }
        return null
    }

    /* ---- 9. project roles -------------------------------------------------- */

    Nd projectRoles() {
        Nd node = Nd.of("projectRoles", "Roles")
        node.link(links.projectRoles(project.getKey()), null)
        return guard(node) { Nd self ->
            ProjectRoleManager manager = ComponentAccessor.getComponent(ProjectRoleManager)
            if (manager == null) {
                self.failed("ProjectRoleManager is not available in this instance.")
                return
            }
            Collection<ProjectRole> roles = manager.getProjectRoles()
            if (roles == null || roles.isEmpty()) {
                self.absent("This instance defines no project role.")
                return
            }
            Iterator<ProjectRole> roleCursor = roles.iterator()
            while (roleCursor.hasNext()) {
                ProjectRole role = roleCursor.next()
                Nd roleNode = Nd.of("projectRole", Pc.orNa(role.getName()))
                roleNode.ident(role.getId())
                if (Pc.text(role.getDescription()) != null) {
                    roleNode.val(role.getDescription())
                }
                guard(roleNode) { Nd inner ->
                    ProjectRoleActors actors = manager.getProjectRoleActors(role, project)
                    Set<RoleActor> roleActors = actors == null ? null : actors.getRoleActors()
                    if (roleActors == null || roleActors.isEmpty()) {
                        inner.absent("Nobody holds this role in this project.")
                        return
                    }
                    Iterator<RoleActor> actorCursor = roleActors.iterator()
                    while (actorCursor.hasNext()) {
                        RoleActor actor = actorCursor.next()
                        Nd actorNode = Nd.of("roleActor", Pc.orNa(actor.getDescriptor()))
                        actorNode.val(Pc.orNa(actor.getType()))
                        actorNode.ident(actor.getId())
                        if (!actor.isActive()) {
                            actorNode.note("This actor is marked inactive.")
                        }
                        inner.add(actorNode)
                    }
                }
                self.add(roleNode)
            }
        }
    }

    /* ---- 10. versions and components --------------------------------------- */

    Nd versions(boolean includeInactive) {
        Nd node = Nd.of("versions", "Versions")
        node.link(links.projectVersions(project.getKey()), null)
        return guard(node) { Nd self ->
            VersionManager manager = ComponentAccessor.getComponent(VersionManager)
            if (manager == null) {
                self.failed("VersionManager is not available in this instance.")
                return
            }
            Collection<Version> versions = manager.getVersions(project.getId())
            if (versions == null || versions.isEmpty()) {
                self.absent("This project has no version.")
                return
            }
            int hidden = 0
            Iterator<Version> versionCursor = versions.iterator()
            while (versionCursor.hasNext()) {
                Version version = versionCursor.next()
                if (!includeInactive && (version.isArchived() || version.isReleased())) {
                    hidden++
                    continue
                }
                Nd versionNode = Nd.of("version", Pc.orNa(version.getName()))
                versionNode.ident(version.getId())
                List<String> facts = new ArrayList<String>()
                facts.add(version.isReleased() ? "released" : "unreleased")
                if (version.isArchived()) {
                    facts.add("archived")
                }
                /* The order versions appear in on every picker is configuration, not
                 * an accident of the query that read them. */
                if (version.getSequence() != null) {
                    facts.add("position " + String.valueOf(version.getSequence()))
                }
                if (version.getStartDate() != null) {
                    facts.add("starts " + Pc.dateText(version.getStartDate()))
                }
                if (version.getReleaseDate() != null) {
                    facts.add("due " + Pc.dateText(version.getReleaseDate()))
                }
                versionNode.val(facts.join(", "))
                if (Pc.text(version.getDescription()) != null) {
                    versionNode.add(Nd.of("versionDescription", "Description").val(version.getDescription()))
                }
                self.add(versionNode)
            }
            if (hidden > 0) {
                /* What a filter removed is stated, so a shortened list can never be
                 * mistaken for the whole list. */
                self.add(Nd.of("filtered", "Hidden by includeInactive=false")
                    .val(String.valueOf(hidden) + " released or archived versions")
                    .absent(String.valueOf(hidden) + " released or archived versions are not shown"))
            }
        }
    }

    Nd components() {
        Nd node = Nd.of("components", "Components")
        node.link(links.projectComponents(project.getKey()), null)
        return guard(node) { Nd self ->
            ProjectComponentManager manager = ComponentAccessor.getComponent(ProjectComponentManager)
            if (manager == null) {
                self.failed("ProjectComponentManager is not available in this instance.")
                return
            }
            Collection<ProjectComponent> components = manager.findAllForProject(project.getId())
            if (components == null || components.isEmpty()) {
                self.absent("This project has no component.")
                return
            }
            Iterator<ProjectComponent> componentCursor = components.iterator()
            while (componentCursor.hasNext()) {
                ProjectComponent component = componentCursor.next()
                Nd componentNode = Nd.of("component", Pc.orNa(component.getName()))
                componentNode.ident(component.getId())
                guard(componentNode) { Nd inner ->
                    List<String> facts = new ArrayList<String>()
                    facts.add("default assignee " + Pc.assigneeType(Long.valueOf(component.getAssigneeType())))
                    ApplicationUser lead = component.getComponentLead()
                    facts.add(lead == null ? "no lead" : "lead " + userLabel(lead))
                    if (component.isArchived()) {
                        facts.add("archived")
                    }
                    /* A component marked deleted is still attached to the issues that
                     * carried it. Gone from the pickers, not gone from the data, which
                     * is exactly what a configuration report exists to surface. */
                    if (component.isDeleted()) {
                        facts.add("deleted, but still on existing issues")
                    }
                    inner.val(facts.join(", "))
                    if (Pc.text(component.getDescription()) != null) {
                        inner.add(Nd.of("componentDescription", "Description")
                            .val(component.getDescription()))
                    }
                }
                self.add(componentNode)
            }
        }
    }

    /* ---- 11. priority scheme ----------------------------------------------- */

    /* Which priorities this project offers and which one a new issue starts with.
     * Jira models this as a field configuration scheme rather than as a scheme of its
     * own, so it appears nowhere in the field section. A project that was never given
     * a scheme of its own still has one, and which one is part of the answer. */
    Nd priorityScheme() {
        Nd node = Nd.of("priorityScheme", "Priorities")
        node.link(links.projectPriorities(project.getKey()), null)
        return guard(node) { Nd self ->
            PrioritySchemeManager manager = ComponentAccessor.getComponent(PrioritySchemeManager)
            if (manager == null) {
                self.failed("PrioritySchemeManager is not available in this instance.")
                return
            }
            FieldConfigScheme scheme = manager.getScheme(project)
            if (scheme == null) {
                self.absent("No priority scheme is associated with this project.")
                return
            }
            self.label = "Priorities: " + Pc.orNa(scheme.getName())
            self.ident(scheme.getId())
            if (Pc.text(scheme.getDescription()) != null) {
                self.val(scheme.getDescription())
            }
            if (manager.isDefaultScheme(scheme)) {
                self.note("This is the default priority scheme, shared by every project that " +
                    "was never given one of its own. A change here reaches all of them.")
            }

            FieldConfig config = manager.getFieldConfigForDefaultMapping(scheme)
            if (config == null) {
                self.add(Nd.of("priority", "Priorities").failed(
                    "The scheme carries no configuration, so its priorities were not read."))
                return
            }
            List<String> ids = manager.getOptions(config)
            if (ids == null || ids.isEmpty()) {
                self.add(Nd.of("priority", "Priorities").absent("The scheme offers no priority."))
                return
            }
            String defaultId = manager.getDefaultOption(config)

            Map<String, Priority> byId = new LinkedHashMap<String, Priority>()
            Collection<Priority> priorities = manager.getPrioritiesFromIds(ids)
            if (priorities != null) {
                Iterator<Priority> priorityCursor = priorities.iterator()
                while (priorityCursor.hasNext()) {
                    Priority priority = priorityCursor.next()
                    byId.put(priority.getId(), priority)
                }
            }
            /* The order of the id list is the order of the picker, so it is kept
             * rather than sorted into something more readable. */
            Iterator<String> idCursor = ids.iterator()
            while (idCursor.hasNext()) {
                String id = idCursor.next()
                Priority priority = byId.get(id)
                Nd priorityNode = Nd.of("priority",
                    priority == null ? "priority " + Pc.orNa(id) : Pc.orNa(priority.getName()))
                priorityNode.ident(id)
                if (priority == null) {
                    priorityNode.failed("The scheme names a priority that could not be resolved.")
                    self.add(priorityNode)
                    continue
                }
                List<String> facts = new ArrayList<String>()
                if (id.equals(defaultId)) {
                    facts.add("default for new issues")
                }
                if (Pc.text(priority.getDescription()) != null) {
                    facts.add(priority.getDescription())
                }
                if (!facts.isEmpty()) {
                    priorityNode.val(facts.join(" - "))
                }
                self.add(priorityNode)
            }
            if (defaultId == null) {
                self.add(Nd.of("priorityDefault", "Default for new issues")
                    .absent("The scheme names no default priority."))
            }
        }
    }

    /* ---- 12. project entity properties ------------------------------------- */

    /* Where apps keep their per-project configuration. Nothing else in this report
     * can see it, and on an instance with apps it is often the only place a behaviour
     * is configured at all. Only the keys are listed: a value can be an arbitrarily
     * large JSON document, and this report is a map of what is configured rather than
     * a dump of it. */
    Nd projectProperties() {
        Nd node = Nd.of("projectProperties", "Project properties")
        node.link(null, "On no administration screen. Apps write these through the REST API, " +
            "and /rest/api/2/project/{key}/properties reads them back.")
        return guard(node) { Nd self ->
            JsonEntityPropertyManager manager = ComponentAccessor.getComponent(JsonEntityPropertyManager)
            if (manager == null) {
                self.failed("JsonEntityPropertyManager is not available in this instance.")
                return
            }
            String entityName = EntityPropertyType.PROJECT_PROPERTY.getDbEntityName()
            List<String> keys = manager.findKeys(entityName, project.getId())
            if (keys == null || keys.isEmpty()) {
                self.absent("No app has stored a property on this project.")
                return
            }
            self.val(Pc.plural(keys.size(), "property key"))
            Iterator<String> keyCursor = keys.iterator()
            while (keyCursor.hasNext()) {
                String key = keyCursor.next()
                self.add(Nd.of("projectProperty", Pc.orNa(key)))
            }
        }
    }

    /* ---- 13. Jira Service Management, only on a service project ------------ */

    static final String SERVICE_DESK_TYPE = "service_desk"

    /* Service Management clamps a page request at
     * DefaultPagingLimits.MAX_GENERAL_THINGS_RETURNED, which is 100 in
     * jira-servicedesk-api 11.3.8. Asking for more returns the cap without saying
     * so, so the cap is what gets asked for and hasNextPage() decides whether the
     * answer was complete. */
    static final int JSM_PAGE_LIMIT = 100

    /* The plugin key from the app's own atlassian-plugin.xml, not from memory. */
    static final String JSM_PLUGIN_KEY = "com.atlassian.servicedesk"

    /* Every Service Management type is reached by name rather than by import: the
     * app is optional, and a class that is not there must not stop this file from
     * loading on an instance that never had it. Unlike Pc.duckAll this call does not
     * swallow. A failure has to reach the enclosing guard and be printed as a failed
     * read, because swallowed it would render as a service desk with no request
     * types - a failure dressed up as a measured absence.
     *
     * The name matters and must not be shortened back to "call". Every reader below
     * runs inside a guardOptional closure, and inside a closure an unqualified
     * call(a, b, c) resolves to Closure.call - the closure's own invocation operator -
     * rather than to a static method of the enclosing class. The whole section died on
     * its first line for exactly that reason, with the closure itself named as the
     * receiver: "No signature of method: Scan$_serviceDesk_closure27.call() ... for
     * argument types: (ServiceDeskServiceImpl, String, [Ljava.lang.Object;)". It went
     * unnoticed because in an ordinary method - jsmResults is one - the same call
     * resolves correctly. Only the closure context shadows it, and every read lives
     * there. */
    private static Object jsmCall(Object target, String method, Object[] arguments) {
        return InvokerHelper.invokeMethod(target, method, arguments)
    }

    /* Every Service Management type is loaded through the classloader of the plugin
     * that exports it, never through Class.forName(name), which uses the caller's.
     * The caller here is the script, and its loader hangs off ScriptRunner's bundle,
     * which does not import every Service Management package. Measured in the
     * DynamicImport-Package header of the running ScriptRunner bundle: api,
     * api.portal, api.requesttype and api.util.paging are named, api.field,
     * api.queue and api.sla.metrics are not, and there is no wildcard covering them.
     * That is exactly the split the report showed - three sections reading, three
     * raising ClassNotFoundException. The list is identical in 10.14.0 and 10.17.0,
     * so it is not something a ScriptRunner upgrade resolves.
     *
     * Going around the import boundary is safe here only because no Service
     * Management type is ever named statically in this file. Every call goes through
     * jsmCall reflectively, so a class loaded by a foreign loader is never assigned
     * to a variable whose type came from ours, and the identity mismatch that would
     * normally make this a bad idea cannot arise.
     *
     * With the app absent the plugin is not found and the caller's loader is used, so
     * the failure is the same ClassNotFoundException as before rather than a
     * different and less obvious one. */
    private static Class<?> jsmClass(String className) {
        Plugin plugin = ComponentAccessor.getPluginAccessor().getPlugin(JSM_PLUGIN_KEY)
        ClassLoader loader = (plugin == null) ? null : plugin.getClassLoader()
        return (loader == null) ? Class.forName(className)
                                : Class.forName(className, false, loader)
    }

    private static Object jsmService(String className) {
        return ComponentAccessor.getOSGiComponentInstanceOfType(jsmClass(className))
    }

    /* Evidence for the argument order: javap -c of SimplePagedRequest shows the
     * (int, int) constructor writing the first argument to start and the second to
     * limit. */
    private static Object jsmPage(int limit) {
        Class<?> type = jsmClass("com.atlassian.servicedesk.api.util.paging.SimplePagedRequest")
        return type.getConstructor(Integer.TYPE, Integer.TYPE)
            .newInstance(Integer.valueOf(0), Integer.valueOf(limit))
    }

    /* The same contract as guard, widened to Throwable. A half-present optional app
     * raises linkage errors rather than exceptions, and one of those would otherwise
     * take the whole report down instead of failing a single node. */
    private static Nd guardOptional(Nd node, Closure body) {
        try {
            body.call(node)
        } catch (Throwable error) {
            String message = Pc.text(error.getMessage())
            node.failed("Read failed: " + error.getClass().getSimpleName() +
                (message == null ? "" : " - " + message))
        }
        return node
    }

    /* Reads the results out of a PagedResponse and says so when there were more.
     * A page that was cut is marked as shortened, never as complete. */
    private static List<Object> jsmResults(Object pagedResponse, Nd node, String what) {
        List<Object> items = new ArrayList<Object>()
        if (pagedResponse == null) {
            return items
        }
        Object raw = jsmCall(pagedResponse, "getResults", new Object[0])
        if (raw instanceof Collection) {
            Iterator<?> elementCursor = ((Collection<?>) raw).iterator()
            while (elementCursor.hasNext()) {
                Object element = elementCursor.next()
                items.add(element)
            }
        }
        Object more = Pc.duckAll(pagedResponse, "hasNextPage", new Object[0])
        if (more instanceof Boolean && ((Boolean) more).booleanValue()) {
            node.state = Pc.TRUNCATED
            node.note("More than " + String.valueOf(JSM_PAGE_LIMIT) + " " + what +
                " exist. This report shows the first " + String.valueOf(JSM_PAGE_LIMIT) +
                "; the rest is in the project, not missing from it.")
        }
        return items
    }

    /* Returns null on a project that is not a service project, and the caller leaves
     * the section out entirely: a software project has no service desk, and an empty
     * section would suggest it has one that is unconfigured. If the project type
     * cannot be read the section is shown, because leaving it out would assert
     * something that was never measured. */
    Nd serviceDesk() {
        String projectType = null
        try {
            ProjectTypeKey typeKey = project.getProjectTypeKey()
            projectType = typeKey == null ? null : Pc.text(typeKey.getKey())
        } catch (Exception ignored) {
            projectType = null
        }
        if (projectType != null && !SERVICE_DESK_TYPE.equals(projectType)) {
            return null
        }

        Nd node = Nd.of("serviceDesk", "Jira Service Management")
        node.link(links.serviceDeskRequestTypes(project.getKey()),
            "Project settings > Request types, inside the project itself.")
        if (projectType == null) {
            node.note("The project type could not be read, so this section is shown rather than " +
                "left out. Leaving it out would claim this is not a service project, and that " +
                "was never measured.")
        }

        try {
            jsmClass("com.atlassian.servicedesk.api.ServiceDeskService")
        } catch (Throwable ignored) {
            node.absent("Jira Service Management is not installed on this instance.")
            return node
        }

        return guardOptional(node) { Nd self ->
            Object service = jsmService("com.atlassian.servicedesk.api.ServiceDeskService")
            if (service == null) {
                self.failed("Jira Service Management is installed but its ServiceDeskService " +
                    "could not be obtained from the plugin system.")
                return
            }
            ApplicationUser user = ComponentAccessor.getJiraAuthenticationContext().getLoggedInUser()

            Object desk
            try {
                desk = jsmCall(service, "getServiceDeskForProject", [user, project] as Object[])
            } catch (Throwable error) {
                /* The API throws rather than returning null when a project carries no
                 * service desk. That is an absence, not a failed read, and it is the
                 * only exception here that may be read as one. */
                if (error.getClass().getSimpleName().startsWith("NoSuchEntity")) {
                    self.absent("This project carries no service desk.")
                    return
                }
                throw error
            }
            if (desk == null) {
                self.absent("This project carries no service desk.")
                return
            }
            Object deskId = jsmCall(desk, "getId", new Object[0])
            self.val("Service desk " + Pc.orNa(deskId)).ident(deskId)

            self.add(portalNode(user))
            self.add(requestTypesNode(user, deskId))
            self.add(queuesNode(user, deskId))
            self.add(timeMetricsNode(user, desk))
        }
    }

    /* The portal an unlicensed customer sees. Name and description are what the API
     * exposes; the rest of the portal settings page is not in it. */
    private Nd portalNode(ApplicationUser user) {
        Nd node = Nd.of("serviceDeskPortal", "Customer portal")
        node.link(links.serviceDeskPortalSettings(project.getKey()),
            "Project settings > Portal settings.")
        return guardOptional(node) { Nd self ->
            Object service = jsmService("com.atlassian.servicedesk.api.portal.PortalService")
            if (service == null) {
                self.failed("PortalService could not be obtained from the plugin system.")
                return
            }
            Object portal = jsmCall(service, "getPortalForProject", [user, project] as Object[])
            if (portal == null) {
                self.absent("This project carries no customer portal.")
                return
            }
            self.val(Pc.orNa(jsmCall(portal, "getName", new Object[0])))
            self.ident(jsmCall(portal, "getId", new Object[0]))
            String description = Pc.text(jsmCall(portal, "getDescription", new Object[0]))
            self.add(description == null
                ? Nd.of("serviceDeskPortalField", "Description").absent("No description")
                : Nd.of("serviceDeskPortalField", "Description").val(description))
        }
    }

    /* Request types, each with the issue type it raises, the portal groups it sits
     * in, and the fields its customer form asks for. */
    private Nd requestTypesNode(ApplicationUser user, Object deskId) {
        Nd node = Nd.of("serviceDeskRequestTypes", "Request types")
        node.link(links.serviceDeskRequestTypes(project.getKey()),
            "Project settings > Request types.")
        return guardOptional(node) { Nd self ->
            Object service = jsmService("com.atlassian.servicedesk.api.requesttype.RequestTypeService")
            if (service == null) {
                self.failed("RequestTypeService could not be obtained from the plugin system.")
                return
            }
            Object builder = jsmCall(service, "newQueryBuilder", new Object[0])
            jsmCall(builder, "serviceDesk", [toInteger(deskId)] as Object[])
            jsmCall(builder, "pagedRequest", [jsmPage(JSM_PAGE_LIMIT)] as Object[])
            Object query = jsmCall(builder, "build", new Object[0])
            List<Object> types = jsmResults(
                jsmCall(service, "getRequestTypes", [user, query] as Object[]), self, "request types")
            if (types.isEmpty()) {
                self.absent("This service desk offers no request type.")
                return
            }
            self.val(Pc.plural(types.size(), "request type"))

            Map<String, String> issueTypeNames = issueTypeNamesById()
            Object fieldService = null
            try {
                fieldService = jsmService("com.atlassian.servicedesk.api.field.RequestTypeFieldService")
            } catch (Throwable error) {
                self.diagnostics.add("The request type fields could not be read: " +
                    error.getClass().getSimpleName() + ". The request types themselves are complete.")
            }
            Iterator<?> typeCursor = types.iterator()
            while (typeCursor.hasNext()) {
                Object type = typeCursor.next()
                self.add(requestTypeNode(user, type, deskId, issueTypeNames, fieldService))
            }
        }
    }

    private Nd requestTypeNode(ApplicationUser user, Object type, Object deskId,
                               Map<String, String> issueTypeNames, Object fieldService) {
        Nd node = Nd.of("serviceDeskRequestType", Pc.orNa(Pc.duckAll(type, "getName", new Object[0])))
        node.link(links.serviceDeskRequestTypes(project.getKey()),
            "Project settings > Request types.")
        return guardOptional(node) { Nd self ->
            Object typeId = jsmCall(type, "getId", new Object[0])
            self.ident(typeId)

            String description = Pc.text(jsmCall(type, "getDescription", new Object[0]))
            self.add(description == null
                ? Nd.of("serviceDeskRequestTypeField", "Description").absent("No description")
                : Nd.of("serviceDeskRequestTypeField", "Description").val(description))

            String help = Pc.text(jsmCall(type, "getHelpText", new Object[0]))
            self.add(help == null
                ? Nd.of("serviceDeskRequestTypeField", "Help text").absent("No help text")
                : Nd.of("serviceDeskRequestTypeField", "Help text").val(help))

            Object issueTypeId = jsmCall(type, "getIssueTypeId", new Object[0])
            String issueTypeKey = Pc.text(issueTypeId)
            Nd issueTypeNode = Nd.of("serviceDeskRequestTypeField", "Raises issue type")
            issueTypeNode.ident(issueTypeId)
            if (issueTypeKey == null) {
                issueTypeNode.failed("The request type names no issue type.")
            } else if (issueTypeNames.containsKey(issueTypeKey)) {
                issueTypeNode.val(issueTypeNames.get(issueTypeKey))
            } else if (issueTypesFailure != null) {
                issueTypeNode.failed("The issue type could not be named: " + issueTypesFailure)
            } else {
                issueTypeNode.val("Issue type " + issueTypeKey)
                issueTypeNode.note("This issue type is not in the issue type scheme of this project, " +
                    "so the request type cannot currently be raised.")
            }
            self.add(issueTypeNode)

            Object groups = Pc.duckAll(type, "getGroups", new Object[0])
            Nd groupNode = Nd.of("serviceDeskRequestTypeField", "Portal groups")
            if (groups instanceof Collection && !((Collection) groups).isEmpty()) {
                List<String> names = new ArrayList<String>()
                Iterator<?> groupCursor = ((Collection<?>) groups).iterator()
                while (groupCursor.hasNext()) {
                    Object group = groupCursor.next()
                    names.add(Pc.orNa(Pc.duckAll(group, "getName", new Object[0])))
                }
                groupNode.val(names.join(", "))
            } else {
                groupNode.absent("In no portal group")
            }
            self.add(groupNode)

            /* getRestrictionStatus is a default method that older versions do not
             * carry, so it is read through the swallowing accessor and the node is
             * left out entirely when it is not there. An absent method is not a
             * visibility of "none". */
            Object restriction = Pc.duckAll(type, "getRestrictionStatus", new Object[0])
            if (restriction != null) {
                self.add(Nd.of("serviceDeskRequestTypeField", "Visibility")
                    .val(String.valueOf(restriction)))
            }

            self.add(requestTypeFieldsNode(user, deskId, typeId, fieldService))
        }
    }

    /* The customer form of one request type. It is reached through its own service,
     * so a field read that fails leaves the request type itself intact. */
    private Nd requestTypeFieldsNode(ApplicationUser user, Object deskId, Object typeId, Object fieldService) {
        Nd node = Nd.of("serviceDeskRequestTypeFields", "Fields on the customer form")
        node.link(links.serviceDeskRequestTypes(project.getKey()),
            "Project settings > Request types, then the fields of this request type.")
        if (fieldService == null) {
            node.failed("RequestTypeFieldService could not be obtained from the plugin system, " +
                "so the fields of this request type were not read.")
            return node
        }
        return guardOptional(node) { Nd self ->
            Object builder = jsmCall(fieldService, "newQueryBuilder", new Object[0])
            jsmCall(builder, "serviceDesk", [toInteger(deskId)] as Object[])
            jsmCall(builder, "requestType", [toInteger(typeId)] as Object[])
            Object meta = jsmCall(fieldService, "getCustomerRequestCreateMeta",
                [user, jsmCall(builder, "build", new Object[0])] as Object[])
            if (meta == null) {
                self.failed("The customer form of this request type could not be read.")
                return
            }

            List<String> facts = new ArrayList<String>()
            Object onBehalf = Pc.duckAll(meta, "canRaiseOnBehalfOf", new Object[0])
            if (onBehalf instanceof Boolean) {
                facts.add("raise on behalf of: " + Pc.flag(((Boolean) onBehalf).booleanValue()))
            }
            Object participants = Pc.duckAll(meta, "canAddRequestParticipants", new Object[0])
            if (participants instanceof Boolean) {
                facts.add("add participants: " + Pc.flag(((Boolean) participants).booleanValue()))
            }

            Object rawFields = jsmCall(meta, "requestTypeFields", new Object[0])
            List<Object> fields = new ArrayList<Object>()
            if (rawFields instanceof Collection) {
                Iterator<?> rawFieldCursor = ((Collection<?>) rawFields).iterator()
                while (rawFieldCursor.hasNext()) {
                    Object element = rawFieldCursor.next()
                    fields.add(element)
                }
            }
            if (fields.isEmpty()) {
                self.absent("The customer form asks for no field" +
                    (facts.isEmpty() ? "" : " (" + facts.join(", ") + ")"))
                return
            }
            facts.add(0, Pc.plural(fields.size(), "field"))
            self.val(facts.join(", "))

            Iterator<?> requestFieldCursor = fields.iterator()
            while (requestFieldCursor.hasNext()) {
                Object field = requestFieldCursor.next()
                Object fieldId = Pc.duckAll(field, "fieldId", new Object[0])
                Nd fieldNode = Nd.of("serviceDeskRequestTypeFieldEntry",
                    Pc.orNa(Pc.duckAll(field, "name", new Object[0])))
                fieldNode.ident(fieldId == null ? null : String.valueOf(fieldId))
                List<String> detail = new ArrayList<String>()
                Object required = Pc.duckAll(field, "required", new Object[0])
                if (required instanceof Boolean) {
                    detail.add(((Boolean) required).booleanValue() ? "required" : "optional")
                }
                String fieldDescription = Pc.text(Pc.duckAll(field, "description", new Object[0]))
                if (fieldDescription != null) {
                    detail.add(fieldDescription)
                }
                Object values = Pc.duckAll(field, "validValues", new Object[0])
                if (values instanceof Collection && !((Collection) values).isEmpty()) {
                    List<String> labels = new ArrayList<String>()
                    Iterator<?> validValueCursor = ((Collection<?>) values).iterator()
                    while (validValueCursor.hasNext()) {
                        Object value = validValueCursor.next()
                        labels.add(Pc.orNa(Pc.duckAll(value, "label", new Object[0])))
                    }
                    detail.add("values: " + labels.join(", "))
                }
                fieldNode.val(detail.isEmpty() ? Pc.NA : detail.join(" - "))
                self.add(fieldNode)
            }
        }
    }

    /* Queues, with the filter that defines each one and the columns it shows.
     * Reading the definition of a queue is configuration; running it is not, so the
     * issue count is switched off explicitly rather than left to a default. */
    private Nd queuesNode(ApplicationUser user, Object deskId) {
        Nd node = Nd.of("serviceDeskQueues", "Queues")
        node.link(links.serviceDeskQueues(project.getKey()), null)
        return guardOptional(node) { Nd self ->
            Object service = jsmService("com.atlassian.servicedesk.api.queue.QueueService")
            if (service == null) {
                self.failed("QueueService could not be obtained from the plugin system.")
                return
            }
            Object builder = jsmCall(service, "newQueueQueryBuilder", new Object[0])
            jsmCall(builder, "serviceDeskId", [toInteger(deskId)] as Object[])
            jsmCall(builder, "includeIssueCount", [Boolean.FALSE] as Object[])
            jsmCall(builder, "pagedRequest", [jsmPage(JSM_PAGE_LIMIT)] as Object[])
            Object query = jsmCall(builder, "build", new Object[0])
            List<Object> queues = jsmResults(
                jsmCall(service, "getQueues", [user, query] as Object[]), self, "queues")
            if (queues.isEmpty()) {
                self.absent("This service desk defines no queue.")
                return
            }
            self.val(Pc.plural(queues.size(), "queue"))
            Iterator<?> queueCursor = queues.iterator()
            while (queueCursor.hasNext()) {
                Object queue = queueCursor.next()
                Object queueId = Pc.duckAll(queue, "getId", new Object[0])
                Nd queueNode = Nd.of("serviceDeskQueue",
                    Pc.orNa(Pc.duckAll(queue, "getName", new Object[0])))
                queueNode.ident(queueId)
                queueNode.link(links.serviceDeskQueue(project.getKey(), queueId), null)
                String jql = Pc.text(Pc.duckAll(queue, "getJql", new Object[0]))
                queueNode.add(jql == null
                    ? Nd.of("serviceDeskQueueField", "Definition").failed("The queue names no filter.")
                    : Nd.of("serviceDeskQueueField", "Definition").val(jql))
                Object columns = Pc.duckAll(queue, "getFields", new Object[0])
                Nd columnNode = Nd.of("serviceDeskQueueField", "Columns")
                if (columns instanceof Collection && !((Collection) columns).isEmpty()) {
                    List<String> names = new ArrayList<String>()
                    Iterator<?> columnCursor = ((Collection<?>) columns).iterator()
                    while (columnCursor.hasNext()) {
                        Object column = columnCursor.next()
                        names.add(String.valueOf(column))
                    }
                    columnNode.val(names.join(", "))
                } else {
                    columnNode.absent("No column is configured")
                }
                queueNode.add(columnNode)
                self.add(queueNode)
            }
        }
    }

    /* The time metrics an SLA is measured in. Their goals, calendars and start,
     * pause and stop conditions are not in the public API of this version, so they
     * are named as unread rather than left unmentioned. */
    private Nd timeMetricsNode(ApplicationUser user, Object desk) {
        Nd node = Nd.of("serviceDeskSla", "SLA time metrics")
        node.link(links.serviceDeskSla(project.getKey()), null)
        return guardOptional(node) { Nd self ->
            Object service = jsmService("com.atlassian.servicedesk.api.sla.metrics.TimeMetricService")
            if (service == null) {
                self.failed("TimeMetricService could not be obtained from the plugin system.")
                return
            }
            Object raw = jsmCall(service, "getTimeMetrics", [user, desk] as Object[])
            List<Object> metrics = new ArrayList<Object>()
            if (raw instanceof Collection) {
                Iterator<?> rawMetricCursor = ((Collection<?>) raw).iterator()
                while (rawMetricCursor.hasNext()) {
                    Object element = rawMetricCursor.next()
                    metrics.add(element)
                }
            }
            if (metrics.isEmpty()) {
                self.absent("This service desk measures no SLA.")
                return
            }
            self.val(Pc.plural(metrics.size(), "time metric"))
            self.note("Goals, calendars and the start, pause and stop conditions of a metric are " +
                "not exposed by the Service Management API of this version. They are on the SLA " +
                "page, not missing from the project.")
            Iterator<?> metricCursor = metrics.iterator()
            while (metricCursor.hasNext()) {
                Object metric = metricCursor.next()
                Nd metricNode = Nd.of("serviceDeskSlaMetric",
                    Pc.orNa(Pc.duckAll(metric, "getName", new Object[0])))
                metricNode.ident(Pc.duckAll(metric, "getId", new Object[0]))
                metricNode.link(links.serviceDeskSla(project.getKey()), null)
                List<String> facts = new ArrayList<String>()
                Object visible = Pc.duckAll(metric, "isCustomerVisible", new Object[0])
                if (visible instanceof Boolean) {
                    facts.add("visible to customers: " + Pc.flag(((Boolean) visible).booleanValue()))
                }
                Object customFieldId = Pc.duckAll(metric, "getCustomFieldId", new Object[0])
                if (customFieldId != null) {
                    facts.add("custom field " + String.valueOf(customFieldId))
                }
                metricNode.val(facts.isEmpty() ? Pc.NA : facts.join(", "))
                self.add(metricNode)
            }
        }
    }

    /* The Service Management API hands out numeric ids as Integer and takes them
     * back the same way. Anything else that arrives here is converted rather than
     * cast, so a Long from one call can be handed to a builder that wants an int. */
    private static Integer toInteger(Object value) {
        if (value instanceof Integer) {
            return (Integer) value
        }
        if (value instanceof Number) {
            return Integer.valueOf(((Number) value).intValue())
        }
        String text = Pc.text(value)
        return text == null ? null : Integer.valueOf(Integer.parseInt(text))
    }

    private Map<String, String> issueTypeNamesById() {
        Map<String, String> names = new LinkedHashMap<String, String>()
        Iterator<IssueType> typeCursor = projectIssueTypes().iterator()
        while (typeCursor.hasNext()) {
            IssueType type = typeCursor.next()
            String id = Pc.text(type.getId())
            if (id != null) {
                names.put(id, type.getName())
            }
        }
        return names
    }

    /* ---- shared ------------------------------------------------------------ */

    /* The issue types of this project, read once and reused. A failure here is
     * reported by every caller that needed it rather than being hidden in one. */
    private Collection<IssueType> cachedIssueTypes = null

    /* Set when the read failed. An empty list on its own cannot tell a caller whether
     * this project has no issue types or whether nobody could find out, and three
     * sections depend on the answer: the workflow section would otherwise accuse every
     * mapped layer of pointing at an issue type the project does not carry, and the
     * custom field section would report "no custom field is in scope" - a swallowed
     * failure rendered as a measured absence, which is the one thing this report
     * exists not to do. */
    String issueTypesFailure = null

    Collection<IssueType> projectIssueTypes() {
        if (cachedIssueTypes != null) {
            return cachedIssueTypes
        }
        try {
            IssueTypeSchemeManager manager = ComponentAccessor.getComponent(IssueTypeSchemeManager)
            if (manager == null) {
                issueTypesFailure = "IssueTypeSchemeManager is not available in this instance."
                cachedIssueTypes = new ArrayList<IssueType>()
                return cachedIssueTypes
            }
            Collection<IssueType> types = manager.getIssueTypesForProject(project)
            cachedIssueTypes = types == null ? new ArrayList<IssueType>() : types
        } catch (Exception error) {
            issueTypesFailure = describe(error)
            cachedIssueTypes = new ArrayList<IssueType>()
        }
        return cachedIssueTypes
    }
}

/* =============================================================================
 * REST Endpoint
 * ========================================================================== */

projectConfig(
    httpMethod: "GET",
    groups: ["jira-administrators"]
) { queryParams ->

    long started = System.currentTimeMillis()

    /* ---- JAX-RS Response, resolved at runtime (javax / jakarta neutral) --- */

    Class responseClass = Http.resolveResponseClass()

    /* ---- Parameters ------------------------------------------------------ */

    String projectKey = Pc.stringParam(queryParams, "project", null)
    String format = Pc.stringParam(queryParams, "format", "html").toLowerCase(Locale.ROOT)
    String depth = Pc.stringParam(queryParams, "depth", "collapsed").toLowerCase(Locale.ROOT)
    boolean includeInactive = Pc.booleanParam(queryParams, "includeInactive", true)
    boolean expandAll = depth == "full"

    Map<String, Object> activeParams = [
        project: projectKey,
        format: format == "html" ? null : format,
        depth: expandAll ? "full" : null,
        includeInactive: includeInactive ? null : "false"
    ] as LinkedHashMap

    /* ---- Instance identity ----------------------------------------------- */

    Report report = new Report()

    try {
        ApplicationProperties applicationProperties = ComponentAccessor.getApplicationProperties()
        report.instanceBaseUrl = applicationProperties.getJiraBaseUrl()
        report.instanceTitle = applicationProperties.getString("jira.title")
    } catch (Exception error) {
        report.globalDiagnostics.add("Instance identity could not be read: " + error.getClass().getSimpleName())
    }

    try {
        BuildUtilsInfo buildInfo = ComponentAccessor.getComponent(BuildUtilsInfo)
        if (buildInfo != null) {
            report.jiraVersion = buildInfo.getVersion()
            report.jiraBuild = buildInfo.getCurrentBuildNumber()
        }
    } catch (Exception error) {
        report.globalDiagnostics.add("Jira version could not be read: " + error.getClass().getSimpleName())
    }

    Dl links = new Dl(report.instanceBaseUrl)

    ProjectManager projectManager = ComponentAccessor.getProjectManager()

    /* ---- Minimal report: its own representation, picker and full report untouched */

    if (Pc.stringParam(queryParams, "report", "full").toLowerCase(Locale.ROOT) == "minimal") {
        return minimalResponse(responseClass, report, projectManager, projectKey, format, started)
    }

    /* ---- No project named: render the picker ------------------------------ */

    if (projectKey == null) {
        List<Map<String, String>> rows = new ArrayList<Map<String, String>>()
        try {
            List<Project> all = new ArrayList<Project>(projectManager.getProjectObjects())
            all.sort { Project left, Project right ->
                String a = left.getName() == null ? "" : left.getName()
                String b = right.getName() == null ? "" : right.getName()
                return a.compareToIgnoreCase(b)
            }
            Iterator<Project> allProjectCursor = all.iterator()
            while (allProjectCursor.hasNext()) {
                Project project = allProjectCursor.next()
                Map<String, String> row = new LinkedHashMap<String, String>()
                row.put("key", project.getKey())
                row.put("name", project.getName())
                rows.add(row)
            }
        } catch (Exception error) {
            /* An empty project list and a failed read must not look alike. The
             * picker says which of the two happened. */
            report.globalDiagnostics.add("The project list could not be read: " +
                error.getClass().getSimpleName() + ". This is a failed read, not an empty instance.")
        }
        /* The export log marks what was exported before, for every administrator and
         * without a request to Confluence. A log that cannot be read is said on the
         * page; it never shows every project as not exported. */
        if (!rows.isEmpty()) {
            Map<String, Object> logStore = exportLogStore()
            if (logStore.get("ok") != Boolean.TRUE) {
                report.globalDiagnostics.add("The export log is not available, so no project is marked from it: " +
                    String.valueOf(logStore.get("error")) + " The overview check of the bulk export still works.")
            } else {
                List<String> keys = new ArrayList<String>()
                Iterator<Map<String, String>> pickerMarkCursor = rows.iterator()
                while (pickerMarkCursor.hasNext()) {
                    Map<String, String> row = pickerMarkCursor.next()
                    keys.add(row.get("key"))
                }
                Map<String, Object> logRead = ExportLog.read(logStore.get("settings"), "jira", keys)
                Map<String, Map<String, Object>> logEntries = (Map<String, Map<String, Object>>) logRead.get("entries")
                Iterator<Map<String, String>> pickerStateCursor = rows.iterator()
                while (pickerStateCursor.hasNext()) {
                    Map<String, String> row = pickerStateCursor.next()
                    Map<String, Object> logEntry = logEntries.get(row.get("key"))
                    if (logEntry != null) {
                        row.put("logLabel", ExportLog.label(logEntry))
                        row.put("logDetail", ExportLog.detail(logEntry))
                    }
                }
                String logFailures = ExportLog.failureLine((List<String>) logRead.get("failures"), "project")
                if (logFailures != null) {
                    report.globalDiagnostics.add(logFailures)
                }
            }
        }
        report.executionMs = System.currentTimeMillis() - started
        String page = Render.picker(report, rows, "")
        return Http.ok(responseClass, page, Http.HTML)
    }

    /* ---- Resolve the project --------------------------------------------- */

    Project project = null
    try {
        project = projectManager.getProjectObjByKeyIgnoreCase(projectKey)
    } catch (Exception error) {
        report.globalDiagnostics.add("Project lookup failed: " + error.getClass().getSimpleName())
    }

    if (project == null) {
        Map<String, Object> payload = new LinkedHashMap<String, Object>()
        payload.put("ok", Boolean.FALSE)
        payload.put("error", "No project with key " + projectKey + " was found, or it could not be read.")
        payload.put("diagnostics", report.globalDiagnostics)
        payload.put("executionMs", Long.valueOf(System.currentTimeMillis() - started))
        return Http.build(responseClass, 404,
            JsonOutput.prettyPrint(JsonOutput.toJson(payload)), Http.JSON, null)
    }

    report.projectKey = project.getKey()
    report.projectName = project.getName()
    report.projectId = project.getId() == null ? null : project.getId().toString()

    /* ---- Section: project details ----------------------------------------- */

    Nd details = report.section("projectDetails", "Details")
    details.link(links.projectSummary(project.getKey()), null)

    details.add(Nd.of("projectField", "Key").val(project.getKey()))
    details.add(Nd.of("projectField", "Name").val(project.getName()))
    details.add(Nd.of("projectField", "Id").val(project.getId()))

    try {
        String original = project.getOriginalKey()
        if (Pc.text(original) != null && original != project.getKey()) {
            details.add(Nd.of("projectField", "Original key").val(original))
        }
    } catch (Exception error) {
        details.add(Nd.of("projectField", "Original key").failed(
            "Read failed: " + error.getClass().getSimpleName()))
    }

    details.add(Nd.of("projectField", "Description").val(Pc.orNa(project.getDescription())))
    details.add(Nd.of("projectField", "URL").val(Pc.orNa(project.getUrl())))

    try {
        /* The address incoming mail for this project is collected from. It is
         * configuration an administrator cannot see anywhere in the project itself. */
        String email = Pc.text(project.getEmail())
        details.add(email == null
            ? Nd.of("projectField", "Project email").absent("None set")
            : Nd.of("projectField", "Project email").val(email))
    } catch (Exception error) {
        details.add(Nd.of("projectField", "Project email").failed(
            "Read failed: " + error.getClass().getSimpleName()))
    }

    try {
        ApplicationUser lead = project.getProjectLead()
        Nd node = Nd.of("projectField", "Lead")
        if (lead == null) {
            node.absent("No lead set")
        } else {
            node.val(lead.getDisplayName() + " (" + lead.getName() + ")")
            if (!lead.isActive()) {
                node.note("This user is inactive. Everything that falls back to the project " +
                    "lead - default assignee, lead-based notifications - falls back to a " +
                    "user who cannot log in.")
            }
            /* Whether the lead can even open this project. A lead without a licensed
             * application role is a common leftover after a licence change, and
             * nothing on the project screens says so. */
            Nd accessNode = Nd.of("projectField", "Lead application access")
            try {
                ApplicationRoleManager roleManager = ComponentAccessor.getComponent(ApplicationRoleManager)
                if (roleManager == null) {
                    accessNode.failed("ApplicationRoleManager is not available in this instance.")
                } else {
                    Set<ApplicationRole> roles = roleManager.getRolesForUser(lead)
                    List<String> names = new ArrayList<String>()
                    if (roles != null) {
                        Iterator<ApplicationRole> roleCursor = roles.iterator()
                        while (roleCursor.hasNext()) {
                            ApplicationRole role = roleCursor.next()
                            names.add(Pc.orNa(role.getName()))
                        }
                    }
                    if (names.isEmpty()) {
                        accessNode.absent("None. The lead holds no licensed application role.")
                    } else {
                        accessNode.val(names.join(", "))
                    }
                }
            } catch (Exception inner) {
                accessNode.failed("Read failed: " + inner.getClass().getSimpleName())
            }
            node.add(accessNode)
        }
        details.add(node)
    } catch (Exception error) {
        details.add(Nd.of("projectField", "Lead").failed("Read failed: " + error.getClass().getSimpleName()))
    }

    try {
        details.add(Nd.of("projectField", "Default assignee").val(Pc.assigneeType(project.getAssigneeType())))
    } catch (Exception error) {
        details.add(Nd.of("projectField", "Default assignee").failed(
            "Read failed: " + error.getClass().getSimpleName()))
    }

    try {
        ProjectTypeKey typeKey = project.getProjectTypeKey()
        Nd node = Nd.of("projectField", "Project type")
        if (typeKey == null) {
            node.absent("No project type set")
        } else {
            String rendered = typeKey.getKey()
            try {
                ProjectTypeManager projectTypeManager = ComponentAccessor.getComponent(ProjectTypeManager)
                if (projectTypeManager != null) {
                    /* getByKey returns io.atlassian.fugue.Option. It is read through
                     * duck typing so this file needs no fugue import and keeps
                     * working if the return type changes shape. */
                    Object option = projectTypeManager.getByKey(typeKey)
                    if (option != null && option.isDefined()) {
                        ProjectType type = (ProjectType) option.get()
                        rendered = type.getFormattedKey() + " (" + typeKey.getKey() + ")"
                    }
                }
            } catch (Exception inner) {
                node.diagnostics.add("The readable project type name could not be resolved: " +
                    inner.getClass().getSimpleName() + ". The raw key is shown.")
            }
            node.val(rendered)
        }
        details.add(node)
    } catch (Exception error) {
        details.add(Nd.of("projectField", "Project type").failed(
            "Read failed: " + error.getClass().getSimpleName()))
    }

    try {
        ProjectCategory category = project.getProjectCategoryObject()
        Nd node = Nd.of("projectField", "Category")
        if (category == null) {
            node.absent("No category")
        } else {
            node.val(category.getName()).ident(category.getId())
        }
        details.add(node)
    } catch (Exception error) {
        details.add(Nd.of("projectField", "Category").failed("Read failed: " + error.getClass().getSimpleName()))
    }

    try {
        /* A project avatar that is not a system one was uploaded by somebody, which
         * makes it project configuration rather than a default. */
        Avatar avatar = project.getAvatar()
        Nd node = Nd.of("projectField", "Avatar")
        if (avatar == null) {
            node.absent("No avatar")
        } else {
            node.ident(avatar.getId())
            node.val(avatar.isSystemAvatar()
                ? "a system avatar" : "uploaded: " + Pc.orNa(avatar.getFileName()))
        }
        details.add(node)
    } catch (Exception error) {
        details.add(Nd.of("projectField", "Avatar").failed(
            "Read failed: " + error.getClass().getSimpleName()))
    }

    try {
        /* When the project was made and when its settings were last touched. It
         * dates every finding in this report, and it is the first thing anybody
         * asks about a project nobody remembers creating. */
        Nd node = Nd.of("projectField", "Created")
        node.val(project.getCreatedAt() == null ? Pc.NA : Pc.dateText(project.getCreatedAt()))
        details.add(node)
    } catch (Exception error) {
        details.add(Nd.of("projectField", "Created").failed(
            "Read failed: " + error.getClass().getSimpleName()))
    }

    try {
        Nd node = Nd.of("projectField", "Last updated")
        List<String> facts = new ArrayList<String>()
        if (project.getLastUpdatedAt() != null) {
            facts.add(Pc.dateText(project.getLastUpdatedAt()))
        }
        ApplicationUser updatedBy = project.getLastUpdatedBy()
        if (updatedBy != null) {
            /* userLabel lives on Scan and is out of reach here, so the same shape is
             * written out: display name with the user name in brackets. */
            facts.add("by " + updatedBy.getDisplayName() + " (" + updatedBy.getName() + ")")
        }
        if (facts.isEmpty()) {
            node.absent("Never recorded")
        } else {
            node.val(facts.join(", "))
        }
        details.add(node)
    } catch (Exception error) {
        details.add(Nd.of("projectField", "Last updated").failed(
            "Read failed: " + error.getClass().getSimpleName()))
    }


    try {
        Nd node = Nd.of("projectField", "Archived").val(project.isArchived() ? "yes" : "no")
        if (project.isArchived()) {
            ApplicationUser by = project.getArchivedBy()
            Date on = project.getArchivedDate()
            node.add(Nd.of("projectField", "Archived by").val(by == null ? Pc.NA : by.getDisplayName()))
            node.add(Nd.of("projectField", "Archived on").val(on == null ? Pc.NA : on.toString()))
        }
        details.add(node)
    } catch (Exception error) {
        details.add(Nd.of("projectField", "Archived").failed("Read failed: " + error.getClass().getSimpleName()))
    }

    /* ---- The configuration itself ----------------------------------------- */

    /* Every section is independent and none of them throws, so one unreadable
     * subsystem costs exactly its own section and never the report. */

    I18nHelper i18n = null
    try {
        JiraAuthenticationContext authenticationContext = ComponentAccessor.getJiraAuthenticationContext()
        i18n = authenticationContext == null ? null : authenticationContext.getI18nHelper()
    } catch (Exception error) {
        report.globalDiagnostics.add("The i18n helper could not be obtained: " +
            error.getClass().getSimpleName() + ". Names are shown untranslated.")
    }

    Scan scan = new Scan(project, links, i18n)

    report.sections.add(scan.issueTypeScheme())
    report.sections.add(scan.issueTypeScreenScheme())
    report.sections.add(scan.fieldConfigurationScheme())
    report.sections.add(scan.customFields())
    report.sections.add(scan.priorityScheme())
    report.sections.add(scan.workflowScheme())
    report.sections.add(scan.permissionScheme())
    report.sections.add(scan.notificationScheme())
    report.sections.add(scan.issueSecurityScheme())
    report.sections.add(scan.projectRoles())
    report.sections.add(scan.versions(includeInactive))
    report.sections.add(scan.components())
    report.sections.add(scan.projectProperties())
    /* The Service Management section exists only on a service project. On anything
     * else scan.serviceDesk() returns null and the section is left out rather than
     * rendered empty: an empty section reads as a service desk nobody configured. */
    Nd serviceDeskSection = scan.serviceDesk()
    if (serviceDeskSection != null) {
        report.sections.add(serviceDeskSection)
    }

    Report.dropRepeatedLinks(report)
    report.executionMs = System.currentTimeMillis() - started

    /* ---- Emit -------------------------------------------------------------- */

    if (format == "json") {
        return Http.ok(responseClass, Render.json(report), Http.JSON)
    }
    if (format == "csv") {
        Map<String, String> headers = new LinkedHashMap<String, String>()
        headers.put("Content-Disposition",
            "attachment; filename=\"project-config-" + report.projectKey + ".csv\"")
        return Http.build(responseClass, 200, Render.csv(report), Http.CSV, headers)
    }
    /* Only the HTML page shows the export form, so only it reads the export log. */
    Map<String, Object> projectLogStore = exportLogStore()
    if (projectLogStore.get("ok") != Boolean.TRUE) {
        report.lastExportProblem = String.valueOf(projectLogStore.get("error"))
    } else {
        Map<String, Object> projectLogRead = ExportLog.read(projectLogStore.get("settings"), "jira", [report.projectKey])
        report.lastExport = ((Map<String, Map<String, Object>>) projectLogRead.get("entries")).get(report.projectKey)
        report.lastExportProblem = ExportLog.failureLine((List<String>) projectLogRead.get("failures"), "project")
    }
    return Http.ok(responseClass, Render.html(report, activeParams, expandAll), Http.HTML)
}

/* =============================================================================
 * Confluence application link transport
 *
 * The only outbound path in this file. A Jira JVM holds no Confluence type, so
 * the space list, the existence check and the write all travel over the Jira
 * application link. Every helper here returns a result map and never throws:
 * a failed call must arrive at the caller as a failure, never as an empty
 * answer that a later branch could mistake for "nothing there".
 * ========================================================================== */

/* The concrete Confluence application type, resolved at runtime instead of being
 * imported. The applinks API documents
 * com.atlassian.applinks.api.application.confluence.ConfluenceApplicationType as a
 * public interface extending ApplicationType since applinks 3.0, and that is what
 * makes the typed getApplicationLinks(Class) and getPrimaryApplicationLink(Class)
 * usable here instead of a class-name string comparison. Whether ScriptRunner
 * exposes that sub-package on a given instance is NOT documented, so a missing
 * class degrades to the old simple-name match rather than breaking the endpoint -
 * the same runtime resolution the JAX-RS Response class uses above. */
Class<? extends ApplicationType> confluenceApplicationType() {
    try {
        return (Class<? extends ApplicationType>)
            Class.forName("com.atlassian.applinks.api.application.confluence.ConfluenceApplicationType")
    } catch (Throwable ignored) {
        return null
    }
}

/* Reading one link, each getter guarded on its own: a half-configured link must
 * shorten the label, not abort the list. */
String confluenceLinkId(ApplicationLink link) {
    try {
        return link == null || link.getId() == null ? null : link.getId().get()
    } catch (Exception ignored) {
        return null
    }
}

String confluenceLinkName(ApplicationLink link) {
    try {
        String name = link == null ? null : link.getName()
        return name == null || name.trim().isEmpty() ? "Confluence" : name
    } catch (Exception ignored) {
        return "Confluence"
    }
}

String confluenceLinkUrl(ApplicationLink link) {
    try {
        Object url = link == null ? null : link.getDisplayUrl()
        return url == null ? null : url.toString()
    } catch (Exception ignored) {
        return null
    }
}

/* Every Confluence application link this Jira has, primary first, then by name.
 *
 * This used to return the first link whose type simple-name matched, silently. On
 * an instance with two Confluence links the export could write to the wrong site
 * with no way to tell, so the administrator now picks the target and the picked id
 * travels with every later stage of the same export.
 *
 * The ApplicationId is passed inside one export cycle only and is NEVER persisted.
 * The applinks documentation states on getId() that the id changes when an
 * administrator upgrades the remote application to use Unified Application Links,
 * and that a plugin storing the id has to listen for ApplicationLinksIDChangedEvent.
 * Nothing here outlives the request, so no listener is needed - do not start
 * storing this id without adding that listener. */
Map<String, Object> confluenceApplicationLinks() {
    Map<String, Object> result = new LinkedHashMap<String, Object>()
    List<ApplicationLink> links = new ArrayList<ApplicationLink>()
    result.put("ok", Boolean.FALSE)
    result.put("error", null)
    result.put("links", links)
    result.put("primaryId", null)
    result.put("typed", Boolean.FALSE)
    result.put("seen", Integer.valueOf(-1))
    result.put("seenTypes", "")

    ApplicationLinkService service = null
    try {
        service = ComponentLocator.getComponent(ApplicationLinkService)
    } catch (Exception error) {
        result.put("error", "The application link service could not be read (" + Cx.errorDetail(error) + ").")
        return result
    }
    if (service == null) {
        result.put("error", "The application link service is not available in this Jira instance.")
        return result
    }

    Class<? extends ApplicationType> type = confluenceApplicationType()
    result.put("typed", Boolean.valueOf(type != null))
    String primaryId = null

    try {
        if (type != null) {
            Iterator<ApplicationLink> typedLinkCursor = service.getApplicationLinks(type).iterator()
            while (typedLinkCursor.hasNext()) {
                ApplicationLink link = typedLinkCursor.next()
                if (link != null) {
                    links.add(link)
                }
            }
            try {
                primaryId = confluenceLinkId(service.getPrimaryApplicationLink(type))
            } catch (Exception ignored) {
                primaryId = null
            }
        }

        /* The typed lookup only works if this script and the applinks plugin resolve
         * the very same ConfluenceApplicationType class. Across OSGi class loaders
         * that is not guaranteed, and a mismatch returns an EMPTY LIST rather than an
         * error, which reads as "no link configured" on an instance that plainly has
         * one. Measured on jira-test 2026-08-22. So whenever the typed lookup finds
         * nothing, fall back to the untyped scan that confluence-addon-analysis.groovy
         * has used in production for years. The reported flag follows the path that
         * actually produced the list, not the one that was attempted. */
        if (links.isEmpty()) {
            result.put("typed", Boolean.FALSE)
            primaryId = null
            int seen = 0
            Set<String> seenTypes = new TreeSet<String>()
            Iterator<ApplicationLink> availableLinkCursor = service.getApplicationLinks().iterator()
            while (availableLinkCursor.hasNext()) {
                ApplicationLink link = availableLinkCursor.next()
                if (link == null) {
                    continue
                }
                seen++
                String typeName = link.getType() == null ? "unknown" : link.getType().getClass().getSimpleName()
                seenTypes.add(typeName)
                if (typeName == "ConfluenceApplicationTypeImpl" || typeName.contains("Confluence")) {
                    links.add(link)
                }
            }
            /* What the instance actually offered, so a refusal is a measurement and
             * not a dead end. Without this the administrator is told to create a link
             * that may already exist. */
            result.put("seen", Integer.valueOf(seen))
            result.put("seenTypes", seenTypes.isEmpty() ? "none" : seenTypes.join(", "))
        }
    } catch (Exception error) {
        result.put("error", "The Confluence application links could not be listed (" +
            Cx.errorDetail(error) + ").")
        return result
    }

    /* Without the typed lookup the primary comes from the link itself, which the
     * applinks API documents as isPrimary(). */
    if (primaryId == null) {
        Iterator<ApplicationLink> selectedLinkCursor = links.iterator()
        while (selectedLinkCursor.hasNext()) {
            ApplicationLink link = selectedLinkCursor.next()
            boolean primary = false
            try {
                primary = link.isPrimary()
            } catch (Exception ignored) {
                primary = false
            }
            if (primary) {
                primaryId = confluenceLinkId(link)
                break
            }
        }
    }

    final String preselected = primaryId
    links.sort { ApplicationLink a, ApplicationLink b ->
        boolean aPrimary = preselected != null && preselected == confluenceLinkId(a)
        boolean bPrimary = preselected != null && preselected == confluenceLinkId(b)
        if (aPrimary != bPrimary) {
            return aPrimary ? -1 : 1
        }
        return confluenceLinkName(a).compareToIgnoreCase(confluenceLinkName(b))
    }

    result.put("ok", Boolean.TRUE)
    result.put("primaryId", primaryId)
    return result
}

/* The target the administrator picked, plus its request factory. The id is matched
 * inside the Confluence list rather than handed to getApplicationLink(ApplicationId),
 * so a request naming a link of any other type resolves to nothing instead of to a
 * foreign target. Every stage - space search, page search and write - resolves the
 * same way, so they cannot disagree about where they are pointing. */
Map<String, Object> confluenceTarget(List<ApplicationLink> links, String applicationLinkId) {
    Map<String, Object> result = new LinkedHashMap<String, Object>()
    result.put("ok", Boolean.FALSE)
    result.put("error", null)
    result.put("link", null)
    result.put("factory", null)

    if (applicationLinkId == null || applicationLinkId.trim().isEmpty()) {
        result.put("error", "No target Confluence was selected, so there is nowhere to look and nothing is written.")
        return result
    }

    ApplicationLink link = null
    Iterator<ApplicationLink> candidateLinkCursor = links.iterator()
    while (candidateLinkCursor.hasNext()) {
        ApplicationLink candidate = candidateLinkCursor.next()
        String id = confluenceLinkId(candidate)
        if (id != null && id == applicationLinkId) {
            link = candidate
            break
        }
    }
    if (link == null) {
        result.put("error", "The selected Confluence application link is not among this instance's Confluence links. " +
            "Reopen the export and pick the target again. Nothing is written.")
        return result
    }

    ApplicationLinkRequestFactory factory = null
    try {
        factory = link.createAuthenticatedRequestFactory()
    } catch (Exception error) {
        result.put("error", "The Confluence application link \"" + confluenceLinkName(link) + "\" did not hand out an " +
            "authenticated request factory (" + Cx.errorDetail(error) + "). Nothing is written.")
        return result
    }
    if (factory == null) {
        result.put("error", "The Confluence application link \"" + confluenceLinkName(link) + "\" did not hand out an " +
            "authenticated request factory. Nothing is written.")
        return result
    }

    result.put("ok", Boolean.TRUE)
    result.put("link", link)
    result.put("factory", factory)
    return result
}

/* Browse URL of a written page, built from the link's own address. */
String confluencePageUrl(ApplicationLink link, String pageId) {
    if (link == null || pageId == null || pageId.trim().isEmpty()) {
        return null
    }
    Object base = null
    try {
        base = link.getDisplayUrl()
    } catch (Exception ignored) {
        base = null
    }
    if (base == null) {
        try {
            base = link.getRpcUrl()
        } catch (Exception ignored) {
            return null
        }
    }
    if (base == null) {
        return null
    }
    String prefix = base.toString()
    while (prefix.endsWith("/")) {
        prefix = prefix.substring(0, prefix.length() - 1)
    }
    return prefix + "/pages/viewpage.action?pageId=" + pageId
}

/* One authenticated call. The three failure modes an administrator actually
 * meets are separated: no factory, no authorisation for the impersonated user,
 * and a refusal from Confluence itself. */
Map<String, Object> confluenceCall(ApplicationLinkRequestFactory factory, Request.MethodType method, String url, String jsonBody) {
    Map<String, Object> result = new LinkedHashMap<String, Object>()
    result.put("ok", Boolean.FALSE)
    result.put("error", null)
    result.put("json", null)

    if (factory == null) {
        result.put("error", "The Confluence application link exists but did not hand out an authenticated request factory.")
        return result
    }

    String raw = null
    try {
        def request = factory.createRequest(method, url)
        request.addHeader("Accept", "application/json")
        /* The default read timeout is tuned for small REST calls. A configuration
         * report of a large project is a storage document of several megabytes, and
         * Confluence spends real time parsing and storing one. Measured on a test
         * instance 2026-08-26: the write failed with SocketTimeoutException while
         * Confluence was still working, which reads to an administrator as "the
         * export is broken" when in fact nothing had gone wrong yet. Connecting is
         * kept short, because a link that cannot be reached should fail fast; only
         * the reading side waits. */
        request.setConnectionTimeout(Cx.CONNECT_TIMEOUT_MS)
        request.setSoTimeout(Cx.READ_TIMEOUT_MS)
        if (jsonBody != null && !jsonBody.isEmpty()) {
            request.addHeader("Content-Type", "application/json")
            request.setRequestBody(jsonBody)
        }
        raw = request.execute()
    } catch (CredentialsRequiredException ignored) {
        result.put("error", "Confluence did not accept the impersonated call: this Jira user has not authorised the " +
            "Confluence application link yet. Authorise it once from a page that offers the link's authentication " +
            "prompt, then run the export again.")
        return result
    } catch (Exception error) {
        String detail = Cx.errorDetail(error)
        String message = "The call to Confluence failed for " + url + " (" + detail + ")."
        /* A 401 over an application link is almost never a wrong path. This factory
         * impersonates the calling Jira user on the Confluence side, so the usual
         * cause is that this user has no account there, or none with permission.
         * Measured on a customer instance 2026-08-22: link found and preselected,
         * space call 401, user did not exist in Confluence. Saying so turns a dead
         * end into the next step. */
        if (detail != null && detail.contains("401")) {
            message = message + " A 401 here means Confluence refused the call, not that the address was wrong. " +
                "The export calls Confluence as the Jira user who runs it, so check that this user exists in " +
                "Confluence and may read spaces there."
        }
        result.put("error", message)
        return result
    }

    if (raw == null || raw.trim().isEmpty()) {
        result.put("error", "Confluence returned an empty response for " + url + ".")
        return result
    }

    Object parsed = null
    try {
        parsed = new JsonSlurper().parseText(raw)
    } catch (Exception error) {
        result.put("error", "Confluence returned a response that is not JSON for " + url +
            " (" + Cx.errorDetail(error) + ").")
        return result
    }
    if (!(parsed instanceof Map)) {
        result.put("error", "Confluence returned a JSON value that is not an object for " + url + ".")
        return result
    }

    /* A Confluence REST refusal carries statusCode and message in the body. It is
     * not documented that execute() throws on a 4xx, so the body is inspected as
     * well - a refusal must never pass as a successful empty answer. */
    Map<String, Object> json = Cx.copyMap((Map<?, ?>) parsed)
    Object statusCode = json.get("statusCode")
    if (statusCode instanceof Number && ((Number) statusCode).intValue() >= 400) {
        /* Timeouts and server errors may follow a persisted write. Only known
         * validation, access and version refusals may skip overview readback. */
        result.put("refused", [400, 401, 403, 404, 409].contains(((Number) statusCode).intValue()))
        result.put("error", "Confluence refused the call to " + url + " with HTTP " +
            String.valueOf(((Number) statusCode).intValue()) + ": " + Cx.str(json, "message", "no message"))
        return result
    }

    result.put("ok", Boolean.TRUE)
    result.put("json", json)
    return result
}

/* Every current space, paged. GET /rest/api/space is documented with start and
 * limit; the loop stops when a page comes back shorter than the page size, and
 * the page cap keeps a changed paging contract from turning into an endless
 * loop. A truncated list says so rather than looking complete. */
Map<String, Object> confluenceSpaces(ApplicationLinkRequestFactory factory) {
    Map<String, Object> result = new LinkedHashMap<String, Object>()
    List<Map<String, Object>> spaces = new ArrayList<Map<String, Object>>()
    result.put("ok", Boolean.FALSE)
    result.put("error", null)
    result.put("spaces", spaces)
    result.put("truncated", Boolean.FALSE)

    Set<String> seen = new HashSet<String>()
    int start = 0

    for (int page = 0; page < Cx.MAX_SPACE_PAGES; page++) {
        String url = "/rest/api/space?status=current&limit=" + String.valueOf(Cx.SPACE_PAGE_SIZE) +
            "&start=" + String.valueOf(start)
        Map<String, Object> call = confluenceCall(factory, Request.MethodType.GET, url, null)
        if (call.get("ok") != Boolean.TRUE) {
            result.put("error", call.get("error"))
            return result
        }

        Map<String, Object> json = (Map<String, Object>) call.get("json")
        List<Map<String, Object>> rows = Cx.rowsOf(json, "results")
        Iterator<Map<String, Object>> labelRowCursor = rows.iterator()
        while (labelRowCursor.hasNext()) {
            Map<String, Object> row = labelRowCursor.next()
            String key = Cx.str(row, "key", "")
            if (key.isEmpty() || !seen.add(key)) {
                continue
            }
            Map<String, Object> space = new LinkedHashMap<String, Object>()
            space.put("key", key)
            space.put("name", Cx.str(row, "name", key))
            spaces.add(space)
        }

        /* Confluence caps a page at its own configured maximum, which can be smaller
         * than the one asked for. Comparing the row count against the requested size
         * therefore ends the loop on the first page of an instance with a low cap and
         * reports a short list as the whole list, with nothing marked as cut. The
         * server's own paging is the authority instead: a next link means there is
         * more, its absence means there is not. The cursor advances by the rows that
         * actually came back, so a capped page skips nothing. */
        boolean hasNext = Cx.str(Cx.sub(json, "_links"), "next", "").length() > 0
        if (!hasNext || rows.isEmpty()) {
            result.put("ok", Boolean.TRUE)
            return result
        }
        start += rows.size()
    }

    result.put("ok", Boolean.TRUE)
    result.put("truncated", Boolean.TRUE)
    return result
}

/* ---- Minimal report ----------------------------------------------------------
 *
 * The reduced report: per project the columns of the requirement, for the
 * minimal table on the selected overview page (see MinimalReport). It is
 * the ONLY place in this endpoint that reads issue data, and it reads exactly two
 * values: the issue count, through the IssueManager call jiraDCappFootprint uses,
 * and the latest update, through one search with one result.
 *
 * NOT VERIFIED against the Jira Javadoc, which was not reachable when this was
 * written: SearchService.searchOverrideSecurity and the SearchResults getter. Both
 * are therefore called dynamically. A search that only runs with the security filter
 * of the exporting administrator is reported as a lower bound (*), and a search that
 * does not run at all as unreadable, never as a project without issues. */

Map<String, Object> minimalContext() {
    Map<String, Object> context = new LinkedHashMap<String, Object>()
    ProjectRoleManager roleManager = null
    try {
        roleManager = ComponentAccessor.getComponent(ProjectRoleManager)
    } catch (Throwable ignored) {
        roleManager = null
    }
    ProjectRole adminRole = null
    String roleProblem = null
    if (roleManager == null) {
        roleProblem = "ProjectRoleManager is not available in this instance."
    } else {
        try {
            adminRole = roleManager.getProjectRole("Administrators")
            if (adminRole == null) {
                roleProblem = "This instance has no project role named Administrators."
            }
        } catch (Throwable error) {
            roleProblem = "The project role Administrators could not be read: " + Cx.errorDetail(error)
        }
    }
    context.put("roleManager", roleManager)
    context.put("adminRole", adminRole)
    context.put("roleProblem", roleProblem)
    try {
        context.put("issueManager", ComponentAccessor.getIssueManager())
    } catch (Throwable ignored) {
        context.put("issueManager", null)
    }
    try {
        context.put("searchService", ComponentAccessor.getComponent(SearchService))
    } catch (Throwable ignored) {
        context.put("searchService", null)
    }
    context.put("user", ComponentAccessor.getJiraAuthenticationContext().getLoggedInUser())
    context.put("appIndex", minimalAppIndex())
    return context
}

/* One value read on its own: a failure costs this one cell and says why. */
Map<String, Object> minimalRead(Closure body) {
    try {
        return (Map<String, Object>) body.call()
    } catch (Throwable error) {
        return [state: "failed", note: Cx.errorDetail(error)] as Map<String, Object>
    }
}

Map<String, Object> minimalLastUpdate(String projectKey, Map<String, Object> context) {
    /* Every platform call below goes through the invoker: the editor's static type check
     * resolves nothing on an Object, and these are the calls this file could not verify. */
    Object search = context.get("searchService")
    Object user = context.get("user")
    if (search == null) {
        return [state: "failed", note: "SearchService is not available in this instance."] as Map<String, Object>
    }
    String jql = "project = \"" + projectKey.replace("\"", "") + "\" ORDER BY updated DESC"
    Object parsed = InvokerHelper.invokeMethod(search, "parseQuery", [user, jql] as Object[])
    if (InvokerHelper.getProperty(parsed, "valid") != Boolean.TRUE) {
        return [state: "failed", note: "The search for the latest update could not be parsed."] as Map<String, Object>
    }
    Object query = InvokerHelper.getProperty(parsed, "query")
    Object results
    boolean complete = true
    try {
        results = InvokerHelper.invokeMethod(search, "searchOverrideSecurity", [user, query, new PagerFilter(1)] as Object[])
    } catch (MissingMethodException ignored) {
        results = InvokerHelper.invokeMethod(search, "search", [user, query, new PagerFilter(1)] as Object[])
        complete = false
    }
    /* getResults since Jira 8, getIssues before. */
    Object found
    try {
        found = InvokerHelper.invokeMethod(results, "getResults", new Object[0])
    } catch (MissingMethodException ignored) {
        found = InvokerHelper.invokeMethod(results, "getIssues", new Object[0])
    }
    if (!(found instanceof List) || ((List) found).isEmpty()) {
        return [state: "absent"] as Map<String, Object>
    }
    Object updated = InvokerHelper.invokeMethod(((List) found).get(0), "getUpdated", new Object[0])
    if (!(updated instanceof Date)) {
        return [state: "absent"] as Map<String, Object>
    }
    String text = new java.text.SimpleDateFormat("dd.MM.yyyy").format((Date) updated)
    return complete
        ? [value: text] as Map<String, Object>
        : [value: text, state: "partial", note: "read with the issue security of the exporting administrator"] as Map<String, Object>
}

/* ---- Minimal report: app footprint per project -------------------------------
 *
 * The three app columns, with the attribution rules of jiraDCappFootprint and
 * without needing it installed. Apps that are system-provided are not apps here.
 *
 *   App fields: distinct custom fields on the screens of the project (its issue
 *   type screen scheme down to every tab) whose field type comes from an app. A
 *   type key is "<plugin key>:<module key>"; the longest installed plugin key it
 *   starts with owns it.
 *
 *   Workflow extensions: conditions, validators, pre and post functions in the
 *   workflows of the project's workflow scheme that an app provides. Owner by
 *   full.module.key (longest plugin key prefix, post functions only carry it), else
 *   by class.name against the workflow module implementation classes, else by the
 *   module class - the order and the reasons are recorded in the footprint.
 *
 *   Used apps: the apps behind both.
 *
 * Every scheme and every workflow is read once per request and shared between the
 * projects that use it. The walk has its own time budget; a project past it says
 * "not measured" instead of a number. */

Map<String, Object> minimalAppIndex() {
    Map<String, Object> index = new LinkedHashMap<String, Object>()
    Set<String> pluginKeys = new LinkedHashSet<String>()
    Map<String, String> appNames = new HashMap<String, String>()
    Map<String, String> implementationOwners = new HashMap<String, String>()
    Map<String, String> moduleOwners = new HashMap<String, String>()
    index.put("pluginKeys", pluginKeys)
    index.put("appNames", appNames)
    index.put("implementationOwners", implementationOwners)
    index.put("moduleOwners", moduleOwners)
    index.put("screens", new HashMap<String, Map<String, Object>>())
    index.put("workflows", new HashMap<String, Map<String, Object>>())
    index.put("deadline", Long.valueOf(System.currentTimeMillis() + 120000L))
    index.put("problem", null)
    try {
        Object metadata = null
        try {
            metadata = ComponentAccessor.getComponent(Class.forName("com.atlassian.plugin.metadata.PluginMetadataManager"))
        } catch (Throwable ignored) {
            metadata = null
        }
        Object plugins = Pc.duck(ComponentAccessor.getPluginAccessor(), "getPlugins", null)
        if (!(plugins instanceof Collection)) {
            index.put("problem", "the installed apps could not be listed")
            return index
        }
        Iterator<?> pluginCursor = ((Collection) plugins).iterator()
        while (pluginCursor.hasNext()) {
            Object plugin = pluginCursor.next()
            String key = Pc.text(Pc.duck(plugin, "getKey", null))
            if (key == null) {
                continue
            }
            pluginKeys.add(key)
            if (Pc.duck(metadata, "isSystemProvided", plugin) != Boolean.TRUE) {
                String name = Pc.text(Pc.duck(plugin, "getName", null))
                appNames.put(key, name == null ? key : name)
            }
            Object descriptors = Pc.duck(plugin, "getModuleDescriptors", null)
            if (!(descriptors instanceof Collection)) {
                continue
            }
            Iterator<?> descriptorCursor = ((Collection) descriptors).iterator()
            while (descriptorCursor.hasNext()) {
                Object descriptor = descriptorCursor.next()
                Object implementation = Pc.duck(descriptor, "getImplementationClass", null)
                if (implementation instanceof Class) {
                    String className = ((Class) implementation).getName()
                    if (!className.startsWith("java.") && !className.startsWith("groovy.")) {
                        implementationOwners.putIfAbsent(className, key)
                    }
                }
                Object moduleClass = Pc.duck(descriptor, "getModuleClass", null)
                if (moduleClass instanceof Class) {
                    String className = ((Class) moduleClass).getName()
                    if (!className.startsWith("java.") && !className.startsWith("groovy.")) {
                        moduleOwners.putIfAbsent(className, key)
                    }
                }
            }
        }
    } catch (Throwable error) {
        index.put("problem", "the installed apps could not be read (" + Cx.errorDetail(error) + ")")
    }
    return index
}

/* The installed plugin key a full key starts with, the longest one winning. */
String minimalOwner(String fullKey, Set<String> pluginKeys, String separator) {
    if (fullKey == null) {
        return null
    }
    String best = null
    Iterator<String> pluginKeyCursor = pluginKeys.iterator()
    while (pluginKeyCursor.hasNext()) {
        String key = pluginKeyCursor.next()
        if (fullKey.startsWith(key + separator) && (best == null || key.length() > best.length())) {
            best = key
        }
    }
    return best
}

/* App custom fields on the screens of one issue type screen scheme: field id to owning app. */
Map<String, String> minimalScreenFields(IssueTypeScreenScheme scheme, Map<String, Object> index) {
    Set<String> pluginKeys = (Set<String>) index.get("pluginKeys")
    Map<String, String> appNames = (Map<String, String>) index.get("appNames")
    Map<String, String> found = new LinkedHashMap<String, String>()
    Set<String> fieldIds = new LinkedHashSet<String>()
    Iterator<IssueTypeScreenSchemeEntity> entityCursor = scheme.getEntities().iterator()
    while (entityCursor.hasNext()) {
        IssueTypeScreenSchemeEntity entity = entityCursor.next()
        FieldScreenScheme screenScheme = entity.getFieldScreenScheme()
        if (screenScheme == null) {
            continue
        }
        Iterator<FieldScreenSchemeItem> itemCursor = screenScheme.getFieldScreenSchemeItems().iterator()
        while (itemCursor.hasNext()) {
            FieldScreenSchemeItem item = itemCursor.next()
            FieldScreen screen = item.getFieldScreen()
            if (screen == null) {
                continue
            }
            Iterator<FieldScreenTab> tabCursor = screen.getTabs().iterator()
            while (tabCursor.hasNext()) {
                FieldScreenTab tab = tabCursor.next()
                Iterator<FieldScreenLayoutItem> layoutItemCursor = tab.getFieldScreenLayoutItems().iterator()
                while (layoutItemCursor.hasNext()) {
                    FieldScreenLayoutItem layoutItem = layoutItemCursor.next()
                    String fieldId = layoutItem.getFieldId()
                    if (fieldId != null && fieldId.startsWith("customfield_")) {
                        fieldIds.add(fieldId)
                    }
                }
            }
        }
    }
    CustomFieldManager fields = ComponentAccessor.getCustomFieldManager()
    Iterator<String> fieldIdCursor = fieldIds.iterator()
    while (fieldIdCursor.hasNext()) {
        String fieldId = fieldIdCursor.next()
        CustomField field = fields.getCustomFieldObject(fieldId)
        CustomFieldType type = field == null ? null : field.getCustomFieldType()
        String owner = minimalOwner(type == null ? null : type.getKey(), pluginKeys, ":")
        if (owner != null && appNames.containsKey(owner)) {
            found.put(fieldId, appNames.get(owner))
        }
    }
    return found
}

/* Every condition, validator and function entry of one workflow descriptor. */
void minimalEntries(Object node, List<Object> sink, int depth) {
    if (node == null || depth > 12) {
        return
    }
    Iterator<String> actionChainCursor = ["getValidators", "getPreFunctions", "getPostFunctions"].iterator()
    while (actionChainCursor.hasNext()) {
        String chain = actionChainCursor.next()
        Object entries = Pc.duck(node, chain, null)
        if (entries instanceof List) {
            sink.addAll((List) entries)
        }
    }
    Object conditions = Pc.duck(node, "getConditions", null)
    if (conditions instanceof List) {
        Iterator<?> conditionCursor = ((List) conditions).iterator()
        while (conditionCursor.hasNext()) {
            Object member = conditionCursor.next()
            if (Pc.duck(member, "getConditions", null) instanceof List) {
                minimalEntries(member, sink, depth + 1)
            } else if (member != null) {
                sink.add(member)
            }
        }
    }
    minimalEntries(Pc.duck(Pc.duck(node, "getRestriction", null), "getConditionsDescriptor", null), sink, depth + 1)
    minimalEntries(Pc.duck(node, "getUnconditionalResult", null), sink, depth + 1)
    Object conditional = Pc.duck(node, "getConditionalResults", null)
    if (conditional instanceof List) {
        Iterator<?> conditionalResultCursor = ((List) conditional).iterator()
        while (conditionalResultCursor.hasNext()) {
            Object result = conditionalResultCursor.next()
            minimalEntries(result, sink, depth + 1)
        }
    }
}

/* App extension points of one workflow: their number and the apps behind them. */
Map<String, Object> minimalWorkflow(JiraWorkflow workflow, Map<String, Object> index) {
    Set<String> pluginKeys = (Set<String>) index.get("pluginKeys")
    Map<String, String> appNames = (Map<String, String>) index.get("appNames")
    Map<String, String> implementationOwners = (Map<String, String>) index.get("implementationOwners")
    Map<String, String> moduleOwners = (Map<String, String>) index.get("moduleOwners")
    List<Object> entries = new ArrayList<Object>()
    Iterator<?> workflowActionCursor = workflow.getAllActions().iterator()
    while (workflowActionCursor.hasNext()) {
        Object action = workflowActionCursor.next()
        minimalEntries(action, entries, 0)
    }
    Object descriptor = workflow.getDescriptor()
    Object steps = Pc.duck(descriptor, "getSteps", null)
    if (steps instanceof List) {
        Iterator<?> workflowStepCursor = ((List) steps).iterator()
        while (workflowStepCursor.hasNext()) {
            Object step = workflowStepCursor.next()
            Iterator<String> stepChainCursor = ["getPreFunctions", "getPostFunctions"].iterator()
            while (stepChainCursor.hasNext()) {
                String chain = stepChainCursor.next()
                Object stepEntries = Pc.duck(step, chain, null)
                if (stepEntries instanceof List) {
                    entries.addAll((List) stepEntries)
                }
            }
        }
    }
    minimalEntries(Pc.duck(descriptor, "getGlobalConditions", null), entries, 0)
    int count = 0
    Set<String> apps = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER)
    Iterator<?> descriptorEntryCursor = entries.iterator()
    while (descriptorEntryCursor.hasNext()) {
        Object entry = descriptorEntryCursor.next()
        Object args = Pc.duck(entry, "getArgs", null)
        if (!(args instanceof Map)) {
            continue
        }
        Object fullKey = ((Map) args).get("full.module.key")
        Object className = ((Map) args).get("class.name")
        /* full.module.key is plugin key and module key with no separator. */
        String owner = minimalOwner(fullKey == null ? null : fullKey.toString(), pluginKeys, "")
        if (owner == null && className != null) {
            owner = implementationOwners.get(className.toString())
            if (owner == null) {
                owner = moduleOwners.get(className.toString())
            }
        }
        if (owner != null && appNames.containsKey(owner)) {
            count++
            apps.add(appNames.get(owner))
        }
    }
    Map<String, Object> result = new LinkedHashMap<String, Object>()
    result.put("count", Integer.valueOf(count))
    result.put("apps", apps)
    return result
}

/* The three app columns of one project. */
void minimalApps(Project project, Map<String, Object> context, Map<String, Object> row) {
    Map<String, Object> index = (Map<String, Object>) context.get("appIndex")
    String problem = index == null ? "the app index was not built" : Pc.text(index.get("problem"))
    if (problem == null && System.currentTimeMillis() > ((Long) index.get("deadline")).longValue()) {
        problem = "the 120 s budget of the app scan was used up before this project"
    }
    if (problem != null) {
        Map<String, Object> missing = [state: "notMeasured", note: problem] as Map<String, Object>
        row.put("apps", missing)
        row.put("appFields", missing)
        row.put("workflowExtensions", missing)
        return
    }
    Set<String> apps = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER)
    Map<String, Object> fieldsValue
    try {
        IssueTypeScreenScheme scheme = ComponentAccessor.getIssueTypeScreenSchemeManager().getIssueTypeScreenScheme(project)
        Map<String, Map<String, Object>> screens = (Map<String, Map<String, Object>>) index.get("screens")
        String schemeKey = scheme == null ? "" : String.valueOf(scheme.getId())
        if (!screens.containsKey(schemeKey)) {
            screens.put(schemeKey, [fields: scheme == null ? new LinkedHashMap<String, String>() : minimalScreenFields(scheme, index)] as Map<String, Object>)
        }
        Map<String, String> fields = (Map<String, String>) screens.get(schemeKey).get("fields")
        apps.addAll(fields.values())
        fieldsValue = [value: String.valueOf(fields.size())] as Map<String, Object>
    } catch (Throwable error) {
        fieldsValue = [state: "failed", note: Cx.errorDetail(error)] as Map<String, Object>
    }
    Map<String, Object> workflowsValue
    try {
        AssignableWorkflowScheme scheme = ComponentAccessor.getComponent(WorkflowSchemeManager).getWorkflowSchemeObj(project)
        Set<String> names = new LinkedHashSet<String>()
        if (scheme != null) {
            Map<String, String> mappings = scheme.getMappings()
            if (mappings != null) {
                names.addAll(mappings.values())
            }
            String fallback = scheme.getActualDefaultWorkflow()
            if (fallback != null) {
                names.add(fallback)
            }
        }
        WorkflowManager workflowManager = ComponentAccessor.getComponent(WorkflowManager)
        Map<String, Map<String, Object>> cache = (Map<String, Map<String, Object>>) index.get("workflows")
        int count = 0
        Iterator<String> nameCursor = names.iterator()
        while (nameCursor.hasNext()) {
            String name = nameCursor.next()
            if (name == null) {
                continue
            }
            if (!cache.containsKey(name)) {
                JiraWorkflow workflow = workflowManager.getWorkflow(name)
                cache.put(name, workflow == null ? ([count: Integer.valueOf(0), apps: new TreeSet<String>()] as Map<String, Object>)
                    : minimalWorkflow(workflow, index))
            }
            Map<String, Object> walked = cache.get(name)
            count += ((Integer) walked.get("count")).intValue()
            apps.addAll((Set<String>) walked.get("apps"))
        }
        workflowsValue = [value: String.valueOf(count)] as Map<String, Object>
    } catch (Throwable error) {
        workflowsValue = [state: "failed", note: Cx.errorDetail(error)] as Map<String, Object>
    }
    boolean complete = fieldsValue.get("state") == null && workflowsValue.get("state") == null
    row.put("apps", apps.isEmpty() && complete ? ([state: "absent"] as Map<String, Object>)
        : ([value: new ArrayList<String>(apps), state: complete ? "read" : "partial",
            note: complete ? null : "a part of the app scan failed"] as Map<String, Object>))
    row.put("appFields", fieldsValue)
    row.put("workflowExtensions", workflowsValue)
}

Map<String, Object> minimalRow(Project project, Map<String, Object> context) {
    Map<String, Object> row = new LinkedHashMap<String, Object>()
    row.put("key", [value: project.getKey()])
    row.put("name", [value: project.getName()])
    row.put("lead", minimalRead { ->
        ApplicationUser lead = project.getProjectLead()
        return lead == null ? [state: "absent"] : [value: lead.getDisplayName()]
    })
    row.put("admins", minimalRead { ->
        ProjectRole role = (ProjectRole) context.get("adminRole")
        if (role == null) {
            return [state: "failed", note: String.valueOf(context.get("roleProblem"))]
        }
        ProjectRoleActors actors = ((ProjectRoleManager) context.get("roleManager")).getProjectRoleActors(role, project)
        Set<RoleActor> roleActors = actors == null ? null : actors.getRoleActors()
        List<String> names = new ArrayList<String>()
        if (roleActors != null) {
            Iterator<RoleActor> actorCursor = roleActors.iterator()
            while (actorCursor.hasNext()) {
                RoleActor actor = actorCursor.next()
                String name = Pc.text(actor.getDescriptor())
                if (name != null && !names.contains(name)) {
                    names.add(name)
                }
            }
        }
        names.sort(String.CASE_INSENSITIVE_ORDER)
        return names.isEmpty() ? [state: "absent"] : [value: names]
    })
    row.put("category", minimalRead { ->
        ProjectCategory category = project.getProjectCategoryObject()
        return category == null ? [state: "absent"] : [value: category.getName()]
    })
    row.put("issues", minimalRead { ->
        Object issueManager = context.get("issueManager")
        if (issueManager == null) {
            return [state: "failed", note: "IssueManager is not available in this instance."]
        }
        return [value: String.valueOf(InvokerHelper.invokeMethod(issueManager, "getIssueCountForProject", [project.getId()] as Object[]))]
    })
    row.put("lastUpdate", minimalRead { -> minimalLastUpdate(project.getKey(), context) })
    minimalApps(project, context, row)
    return row
}

/* Every project key this instance holds, archived ones included, so a row is marked as
 * no longer existing only for a project that is really gone. Null when either list could
 * not be read: an incomplete list marks nothing. */
Set<String> minimalExistingKeys(ProjectManager projectManager) {
    try {
        Set<String> keys = new HashSet<String>()
        List<Project> active = projectManager.getProjectObjects()
        List<Project> archived = projectManager.getArchivedProjects()
        if (active == null || archived == null) {
            return null
        }
        Iterator<Project> activeProjectCursor = active.iterator()
        while (activeProjectCursor.hasNext()) {
            Project project = activeProjectCursor.next()
            if (project != null && project.getKey() != null) {
                keys.add(project.getKey())
            }
        }
        Iterator<Project> archivedProjectCursor = archived.iterator()
        while (archivedProjectCursor.hasNext()) {
            Project project = archivedProjectCursor.next()
            if (project != null && project.getKey() != null) {
                keys.add(project.getKey())
            }
        }
        return keys
    } catch (Throwable ignored) {
        return null
    }
}

/* GET ?report=minimal. With project= one project, without it every project. A read;
 * it never writes. The JSON of one project is the payload the bulk export posts. */
Object minimalResponse(Class responseClass, Report report, ProjectManager projectManager, String projectKey,
                       String format, long started) {
    Map<String, Object> context = minimalContext()
    List<Project> projects = new ArrayList<Project>()
    try {
        if (projectKey != null) {
            Project project = projectManager.getProjectObjByKeyIgnoreCase(projectKey)
            if (project == null) {
                Map<String, Object> missing = [ok: false, error: "No project with key " + projectKey + " was found, or it could not be read."] as Map<String, Object>
                return Http.build(responseClass, 404, JsonOutput.prettyPrint(JsonOutput.toJson(missing)), Http.JSON, null)
            }
            projects.add(project)
        } else {
            projects.addAll(projectManager.getProjectObjects())
            projects.sort { Project left, Project right -> String.valueOf(left.getKey()).compareToIgnoreCase(String.valueOf(right.getKey())) }
        }
    } catch (Throwable error) {
        Map<String, Object> failed = [ok: false, error: "The project list could not be read: " + Cx.errorDetail(error) +
            ". This is a failed read, not an empty instance."] as Map<String, Object>
        return Http.build(responseClass, 500, JsonOutput.prettyPrint(JsonOutput.toJson(failed)), Http.JSON, null)
    }
    List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>()
    Iterator<Project> matchingProjectCursor = projects.iterator()
    while (matchingProjectCursor.hasNext()) {
        Project project = matchingProjectCursor.next()
        Map<String, Object> entry = new LinkedHashMap<String, Object>()
        entry.put("project", [key: project.getKey(), name: project.getName()])
        entry.put("minimal", minimalRow(project, context))
        rows.add(entry)
    }
    String generatedAt = Pc.timestamp()
    if (format == "csv") {
        return Http.ok(responseClass, MinimalReport.csv("jira", rows), Http.CSV)
    }
    if (format == "json") {
        Map<String, Object> payload = MinimalReport.payload("jira", generatedAt,
            [title: report.instanceTitle, baseUrl: report.instanceBaseUrl, jiraVersion: report.jiraVersion],
            [:] as Map<String, Object>, "project", projectKey != null, rows, started)
        return Http.ok(responseClass, JsonOutput.prettyPrint(JsonOutput.toJson(payload)), Http.JSON)
    }
    return Http.ok(responseClass, MinimalReport.htmlPage("jira", report.instanceBaseUrl, "Jira projects, minimal report", generatedAt, rows), Http.HTML)
}

/* The export log store of this instance: SAL's PluginSettingsFactory, reached by
 * name and asked for its global settings. NOT YET MEASURED from a ScriptRunner
 * endpoint on Jira; ExportLog reports a store it cannot reach instead of failing.
 * The OSGi lookup is tried first because SAL is a plugin-provided service; the
 * plain component lookup is the fallback. */
Map<String, Object> exportLogStore() {
    return ExportLog.open([ComponentAccessor.class.getClassLoader(), Thread.currentThread().getContextClassLoader(),
        ExportLog.class.getClassLoader()], { Class type ->
        Object found = null
        try {
            found = ComponentAccessor.getOSGiComponentInstanceOfType(type)
        } catch (Throwable ignored) {
            found = null
        }
        return found != null ? found : ComponentAccessor.getComponent(type)
    })
}

/* The same authenticated application link as the detail export. Read the body,
 * version and identity together, then update only the overview body. */
Map<String, Object> confluenceOverviewRead(ApplicationLinkRequestFactory factory, String parentId) {
    Map<String, Object> call = confluenceCall(factory, Request.MethodType.GET,
        "/rest/api/content/" + parentId + "?expand=body.storage,version,space", null)
    if (call.get("ok") != Boolean.TRUE) { return [ok: false, error: call.get("error")] }
    Map<String, Object> json = (Map<String, Object>) call.get("json")
    Map<String, Object> storage = Cx.sub(Cx.sub(json, "body"), "storage")
    if (Cx.str(json, "type", "") != "page" || !storage.containsKey("value") || storage.get("value") == null) {
        return [ok: false, error: "The overview page storage body did not arrive."]
    }
    return [ok: true, id: Cx.str(json, "id", ""), title: Cx.str(json, "title", ""),
        spaceKey: Cx.str(Cx.sub(json, "space"), "key", ""),
        version: Cx.sub(json, "version").get("number"), storage: storage.get("value")]
}

Map<String, Object> confluenceOverviewWrite(ApplicationLinkRequestFactory factory, Map page, String storage) {
    Map payload = [id: page.get("id"), type: "page", title: page.get("title"),
        body: [storage: [value: storage, representation: "storage"]],
        version: [number: ((Number) page.get("version")).intValue() + 1, minorEdit: true]]
    Map<String, Object> call = confluenceCall(factory, Request.MethodType.PUT,
        "/rest/api/content/" + page.get("id"), JsonOutput.toJson(payload))
    return [ok: call.get("ok") == Boolean.TRUE, refused: call.get("refused"), error: call.get("error")]
}

/* The direct children of the overview page, for a rebuild. GET
 * /rest/api/content/{id}/child/page returns direct children only and pages with
 * start and limit. No body is expanded: a batch of detail pages of several MB each
 * in one parse is the memory risk, so each body is read on its own afterwards.
 * The next link drives the loop, as for the spaces. A listing whose results are
 * not a list is a failed read, never a page without children, and a row without
 * a page ID stays in the list with an empty ID so the caller reports it unread. */
Map<String, Object> confluenceChildPages(ApplicationLinkRequestFactory factory, String parentId) {
    Map<String, Object> result = new LinkedHashMap<String, Object>()
    List<Map<String, Object>> children = new ArrayList<Map<String, Object>>()
    result.put("ok", Boolean.FALSE)
    result.put("error", null)
    result.put("children", children)
    result.put("truncated", Boolean.FALSE)

    Set<String> seen = new HashSet<String>()
    int start = 0

    for (int page = 0; page < Cx.MAX_CHILD_PAGES; page++) {
        String url = "/rest/api/content/" + parentId + "/child/page?limit=" + String.valueOf(Cx.CHILD_PAGE_SIZE) +
            "&start=" + String.valueOf(start)
        Map<String, Object> call = confluenceCall(factory, Request.MethodType.GET, url, null)
        if (call.get("ok") != Boolean.TRUE) {
            result.put("error", call.get("error"))
            return result
        }

        Map<String, Object> json = (Map<String, Object>) call.get("json")
        if (!(json.get("results") instanceof List)) {
            result.put("error", "The child listing of page " + parentId + " did not arrive as a list.")
            return result
        }
        List<Map<String, Object>> rows = Cx.rowsOf(json, "results")
        if (rows.size() != ((List<?>) json.get("results")).size()) {
            result.put("error", "The child listing of page " + parentId + " carried an entry that is not a page.")
            return result
        }
        Iterator<Map<String, Object>> refreshRowCursor = rows.iterator()
        while (refreshRowCursor.hasNext()) {
            Map<String, Object> row = refreshRowCursor.next()
            String id = Cx.str(row, "id", "")
            if (!(id ==~ /[0-9]+/)) {
                id = ""
            } else if (!seen.add(id)) {
                continue
            }
            Map<String, Object> child = new LinkedHashMap<String, Object>()
            child.put("id", id)
            child.put("title", Cx.str(row, "title", ""))
            children.add(child)
        }

        boolean hasNext = Cx.str(Cx.sub(json, "_links"), "next", "").length() > 0
        if (!hasNext || rows.isEmpty()) {
            result.put("ok", Boolean.TRUE)
            return result
        }
        start += rows.size()
    }

    result.put("ok", Boolean.TRUE)
    result.put("truncated", Boolean.TRUE)
    return result
}

/* The parent page, resolved and located. A parent that does not exist or sits in
 * another space is refused before anything is written. */
Map<String, Object> confluenceParentPage(ApplicationLinkRequestFactory factory, String parentId) {
    Map<String, Object> result = new LinkedHashMap<String, Object>()
    result.put("ok", Boolean.FALSE)
    result.put("error", null)
    result.put("spaceKey", null)
    result.put("title", null)

    Map<String, Object> call = confluenceCall(factory, Request.MethodType.GET,
        "/rest/api/content/" + parentId + "?expand=space", null)
    if (call.get("ok") != Boolean.TRUE) {
        result.put("error", "The parent page " + parentId + " could not be read from Confluence: " +
            String.valueOf(call.get("error")))
        return result
    }

    Map<String, Object> json = (Map<String, Object>) call.get("json")
    String id = Cx.str(json, "id", "")
    if (id.isEmpty()) {
        result.put("error", "There is no Confluence page with the ID " + parentId + ".")
        return result
    }

    String parentSpace = Cx.str(Cx.sub(json, "space"), "key", "")
    if (parentSpace.isEmpty()) {
        result.put("error", "The space of the parent page " + parentId + " could not be read, so its location " +
            "cannot be confirmed. Nothing is written.")
        return result
    }

    result.put("ok", Boolean.TRUE)
    result.put("spaceKey", parentSpace)
    result.put("title", Cx.str(json, "title", ""))
    return result
}

/* Parent page candidates, searched by title inside one space, so the administrator
 * never has to look up a raw page id. GET /rest/api/content/search takes a cql
 * query; the CQL reference documents the fields type, space and title, documents
 * "~" (CONTAINS) on title, and documents "*" as the multi-character wildcard that
 * must not be the first character of a term. The answer is the same paginated
 * content collection the existence check already reads, so results is parsed the
 * same way. An empty result set is an empty result set; every failure carries its
 * reason instead. */
Map<String, Object> confluenceSearchPages(ApplicationLinkRequestFactory factory, String spaceKey, String query) {
    Map<String, Object> result = new LinkedHashMap<String, Object>()
    List<Map<String, Object>> pages = new ArrayList<Map<String, Object>>()
    result.put("ok", Boolean.FALSE)
    result.put("error", null)
    result.put("pages", pages)
    result.put("truncated", Boolean.FALSE)

    /* The space key is validated, not sanitised. It used to run through cqlTerm()
     * exactly like the search term below, which cost every personal space its
     * leading tilde and turned the search into one over a space that does not
     * exist - answered with zero hits and no error. Only the title is a search
     * term and only the title is still cleaned. */
    String space = spaceKey == null ? "" : spaceKey.trim()
    String spaceProblem = Cx.spaceKeyProblem(space)
    if (!spaceProblem.isEmpty()) {
        result.put("error", "The space key \"" + String.valueOf(spaceKey) + "\" cannot be searched in: " +
            spaceProblem + ".")
        return result
    }
    String term = Cx.cqlTerm(query)
    if (term.isEmpty()) {
        result.put("error", "The search term holds nothing that can be searched for.")
        return result
    }

    String cql = "type=page and space=\"" + space + "\" and title~\"" + term + "*\""
    String url = "/rest/api/content/search?limit=" + String.valueOf(Cx.SEARCH_LIMIT) +
        "&cql=" + URLEncoder.encode(cql, "UTF-8")
    Map<String, Object> call = confluenceCall(factory, Request.MethodType.GET, url, null)
    if (call.get("ok") != Boolean.TRUE) {
        result.put("error", "The page search in \"" + spaceKey + "\" failed: " + String.valueOf(call.get("error")))
        return result
    }

    Map<String, Object> searchJson = (Map<String, Object>) call.get("json")
    List<Map<String, Object>> rows = Cx.rowsOf(searchJson, "results")
    /* Saying that a list was cut is the point: a silently shortened list reads as
     * "that is everything". The server's next link is the authority, because
     * Confluence may cap the page below the limit that was asked for, in which case a
     * full page never looks full. The row count is kept as a second signal for a
     * response that carries no links at all. */
    if (Cx.str(Cx.sub(searchJson, "_links"), "next", "").length() > 0 ||
            rows.size() >= Cx.SEARCH_LIMIT) {
        result.put("truncated", Boolean.TRUE)
    }
    Iterator<Map<String, Object>> exportRowCursor = rows.iterator()
    while (exportRowCursor.hasNext()) {
        Map<String, Object> row = exportRowCursor.next()
        String id = Cx.str(row, "id", "")
        String title = Cx.str(row, "title", "")
        if (id.isEmpty() || title.isEmpty()) {
            continue
        }
        Map<String, Object> page = new LinkedHashMap<String, Object>()
        page.put("id", id)
        page.put("title", title)
        pages.add(page)
    }
    pages.sort { Map<String, Object> a, Map<String, Object> b ->
        return Cx.str(a, "title", "").compareToIgnoreCase(Cx.str(b, "title", ""))
    }

    result.put("ok", Boolean.TRUE)
    return result
}

/* The parent page named by a title: adopted when it already exists, created when
 * it does not. There is no Create button - this runs as part of the generating
 * request, which is the only moment at which the answer is still current.
 *
 * The exact-title check sits here, immediately before the create, and not only in
 * the search the browser ran earlier. That covers the page somebody else created
 * in between and the administrator who saw a hit, did not click it and generated
 * anyway. Neither produces a second page carrying the same title.
 *
 * created=true is set on the create path only, so the caller can report finding
 * and creating apart. A failed lookup carries its reason and never degrades into
 * "no such page", which the caller would answer by creating a duplicate. The
 * 401 hint about a Jira user without a Confluence account arrives through
 * confluenceCall, the same path the export itself uses. */
Map<String, Object> confluenceParentByTitle(ApplicationLinkRequestFactory factory, String spaceKey, String title,
                                            String containerBody = Cx.PARENT_BODY) {
    Map<String, Object> result = new LinkedHashMap<String, Object>()
    result.put("ok", Boolean.FALSE)
    result.put("error", null)
    result.put("id", null)
    result.put("created", Boolean.FALSE)

    String lookupUrl = "/rest/api/content?type=page&spaceKey=" + URLEncoder.encode(spaceKey, "UTF-8") +
        "&title=" + URLEncoder.encode(title, "UTF-8") + "&limit=2"
    Map<String, Object> lookup = confluenceCall(factory, Request.MethodType.GET, lookupUrl, null)
    if (lookup.get("ok") != Boolean.TRUE) {
        result.put("error", "The parent page \"" + title + "\" could not be looked up in \"" + spaceKey + "\": " +
            String.valueOf(lookup.get("error")) + " That is a failed read, not a space without that page, so " +
            "nothing was created.")
        return result
    }

    List<Map<String, Object>> rows = Cx.rowsOf((Map<String, Object>) lookup.get("json"), "results")
    if (!rows.isEmpty()) {
        String existingId = Cx.str(rows.get(0), "id", "")
        if (existingId.isEmpty()) {
            result.put("error", "Confluence named a page \"" + title + "\" in \"" + spaceKey +
                "\" but gave no id for it, so it cannot be used as a parent.")
            return result
        }
        result.put("ok", Boolean.TRUE)
        result.put("id", existingId)
        return result
    }

    Map<String, Object> spacePayload = new LinkedHashMap<String, Object>()
    spacePayload.put("key", spaceKey)

    Map<String, Object> storageBody = new LinkedHashMap<String, Object>()
    storageBody.put("value", containerBody)
    storageBody.put("representation", "storage")

    Map<String, Object> bodyPayload = new LinkedHashMap<String, Object>()
    bodyPayload.put("storage", storageBody)

    Map<String, Object> payload = new LinkedHashMap<String, Object>()
    payload.put("type", "page")
    payload.put("title", title)
    payload.put("space", spacePayload)
    payload.put("body", bodyPayload)

    Map<String, Object> call = confluenceCall(factory, Request.MethodType.POST, "/rest/api/content",
        JsonOutput.toJson(payload))
    if (call.get("ok") != Boolean.TRUE) {
        result.put("error", "The parent page \"" + title + "\" could not be created in \"" + spaceKey + "\": " +
            String.valueOf(call.get("error")))
        return result
    }

    String createdId = Cx.str((Map<String, Object>) call.get("json"), "id", "")
    if (createdId.isEmpty()) {
        result.put("error", "Confluence accepted the parent page \"" + title + "\" but returned no page id, so the " +
            "report has no confirmed place to go.")
        return result
    }

    result.put("ok", Boolean.TRUE)
    result.put("id", createdId)
    result.put("created", Boolean.TRUE)
    return result
}

/* The existence check. found=false only when Confluence answered and the result
 * set was empty; every other outcome is ok=false with a reason. storageRead
 * stays false when the body did not arrive, which the caller treats as a failed
 * read - not as a page without remarks. */
Map<String, Object> confluenceFindPage(ApplicationLinkRequestFactory factory, String spaceKey, String title) {
    Map<String, Object> result = new LinkedHashMap<String, Object>()
    result.put("ok", Boolean.FALSE)
    result.put("error", null)
    result.put("found", Boolean.FALSE)
    result.put("id", null)
    result.put("version", Integer.valueOf(0))
    result.put("storage", null)
    result.put("storageRead", Boolean.FALSE)
    /* Where the page sits today, so the write below can tell a move it has to make
     * from one it does not. It rides along with the existence check and costs no
     * extra call. parentMeasured stays false when no ancestor array came back,
     * which is not a measurement and never means "the page has no parent". */
    result.put("parentId", null)
    result.put("parentMeasured", Boolean.FALSE)

    String url = "/rest/api/content?type=page&spaceKey=" + URLEncoder.encode(spaceKey, "UTF-8") +
        "&title=" + URLEncoder.encode(title, "UTF-8") + "&expand=body.storage,version,ancestors&limit=2"
    Map<String, Object> call = confluenceCall(factory, Request.MethodType.GET, url, null)
    if (call.get("ok") != Boolean.TRUE) {
        result.put("error", call.get("error"))
        return result
    }

    List<Map<String, Object>> rows = Cx.rowsOf((Map<String, Object>) call.get("json"), "results")
    result.put("ok", Boolean.TRUE)
    if (rows.isEmpty()) {
        return result
    }

    Map<String, Object> page = rows.get(0)
    result.put("found", Boolean.TRUE)
    result.put("id", Cx.str(page, "id", null))
    result.put("version", Integer.valueOf((int) Cx.lng(Cx.sub(page, "version"), "number")))

    Map<String, Object> chain = Cx.innermostAncestor(page)
    result.put("parentMeasured", chain.get("measured"))
    result.put("parentId", chain.get("parentId"))

    Map<String, Object> storage = Cx.sub(Cx.sub(page, "body"), "storage")
    Object value = storage.get("value")
    if (value != null) {
        result.put("storage", value.toString())
        result.put("storageRead", Boolean.TRUE)
    }
    return result
}

/* Create or update. The update path sends version number + 1 with a message, the
 * documented way to write a new version.
 *
 * Ancestors now travel with the write when this run named a parent, on update as
 * well as on create. Whether a PUT that carries ancestors actually moves a page in
 * Confluence Data Center 10 is NOT VERIFIED: the Atlassian REST reference renders
 * its content with JavaScript and hands back only navigation, and no REST resource
 * jar was available to read the annotations from. Community summaries claim it
 * works. That is hearsay and nothing here asserts it. It is sent, the position is
 * then measured by the read-back below, and the caller reports the measurement.
 *
 * Being unverified, it is also not allowed to cost the report. A PUT that carries
 * ancestors and is rejected is retried once without them, so the report is written
 * where it already was and the verdict says the parent was not applied.
 *
 * A run that names no parent sends no ancestors on update at all, so a page an
 * administrator moved by hand keeps its place. */
Map<String, Object> confluenceWritePage(ApplicationLinkRequestFactory factory, String spaceKey, String title,
                                        String storage, String parentId, String existingId, int existingVersion,
                                        String moveDecision) {
    Map<String, Object> result = new LinkedHashMap<String, Object>()
    result.put("ok", Boolean.FALSE)
    result.put("error", null)
    result.put("id", existingId)
    result.put("version", null)
    result.put("parentMeasured", Boolean.FALSE)
    result.put("actualParentId", null)
    result.put("parentSendError", null)

    Map<String, Object> storageBody = new LinkedHashMap<String, Object>()
    storageBody.put("value", storage)
    storageBody.put("representation", "storage")

    Map<String, Object> bodyPayload = new LinkedHashMap<String, Object>()
    bodyPayload.put("storage", storageBody)

    Map<String, Object> spacePayload = new LinkedHashMap<String, Object>()
    spacePayload.put("key", spaceKey)

    Map<String, Object> payload = new LinkedHashMap<String, Object>()
    payload.put("type", "page")
    payload.put("title", title)
    payload.put("space", spacePayload)
    payload.put("body", bodyPayload)

    List<Map<String, Object>> ancestors = null
    if (parentId != null && !parentId.trim().isEmpty()) {
        Map<String, Object> ancestor = new LinkedHashMap<String, Object>()
        ancestor.put("id", parentId.trim())
        ancestors = new ArrayList<Map<String, Object>>()
        ancestors.add(ancestor)
    }

    String writeUrl = "/rest/api/content/" + existingId
    Map<String, Object> call = null
    if (existingId == null || existingId.trim().isEmpty()) {
        if (ancestors != null) {
            payload.put("ancestors", ancestors)
        }
        call = confluenceCall(factory, Request.MethodType.POST, "/rest/api/content", JsonOutput.toJson(payload))
    } else {
        Map<String, Object> version = new LinkedHashMap<String, Object>()
        version.put("number", Integer.valueOf(existingVersion + 1))
        version.put("message", "Jira project configuration export")

        payload.put("id", existingId)
        payload.put("version", version)

        /* Only a move this run actually has to make. A page that already sits
         * directly under the named parent is written without ancestors, so an
         * unchanged repeat run does not send a reparent it does not need. */
        boolean sentAncestors = ancestors != null && Cx.MOVE_REQUESTED.equals(moveDecision)
        if (sentAncestors) {
            payload.put("ancestors", ancestors)
        }
        call = confluenceCall(factory, Request.MethodType.PUT, writeUrl, JsonOutput.toJson(payload))

        if (call.get("ok") != Boolean.TRUE && sentAncestors) {
            /* The report matters more than its position, and the ancestors on this
             * PUT are unverified. A rejected write is retried once without them
             * rather than losing the report to an experiment. The retry reuses the
             * same version number on purpose: if the first PUT did change the page
             * after all, the retry fails on the version conflict and the caller
             * reports a failed write instead of writing a second version. */
            result.put("parentSendError", String.valueOf(call.get("error")))
            payload.remove("ancestors")
            call = confluenceCall(factory, Request.MethodType.PUT, writeUrl, JsonOutput.toJson(payload))
        }
    }

    if (call.get("ok") != Boolean.TRUE) {
        result.put("error", call.get("error"))
        return result
    }

    Map<String, Object> json = (Map<String, Object>) call.get("json")
    String writtenId = Cx.str(json, "id", existingId)
    if (writtenId == null || writtenId.trim().isEmpty()) {
        result.put("error", "Confluence accepted the write but returned no page ID, so the result cannot be confirmed.")
        return result
    }

    result.put("ok", Boolean.TRUE)
    result.put("id", writtenId)

    /* The version and the position are both read back rather than assumed. An
     * accepted write is the server reporting on itself; it is not a measurement of
     * the page, and for the position it is not even a documented one. If the
     * read-back does not answer, the version stays null and parentMeasured stays
     * false, and the caller says so for each - the page is written either way, but
     * an unconfirmed number is never invented and an unmeasured position is
     * reported as unknown rather than as a move that worked. */
    Map<String, Object> verify = confluenceCall(factory, Request.MethodType.GET,
        "/rest/api/content/" + writtenId + "?expand=version,ancestors", null)
    if (verify.get("ok") == Boolean.TRUE) {
        Map<String, Object> verified = (Map<String, Object>) verify.get("json")
        Map<String, Object> chain = Cx.innermostAncestor(verified)
        result.put("parentMeasured", chain.get("measured"))
        result.put("actualParentId", chain.get("parentId"))
        long confirmed = Cx.lng(Cx.sub(verified, "version"), "number")
        if (confirmed > 0L) {
            result.put("version", Integer.valueOf((int) confirmed))
            return result
        }
    }

    long fromWrite = Cx.lng(Cx.sub(json, "version"), "number")
    if (fromWrite > 0L) {
        result.put("version", Integer.valueOf((int) fromWrite))
    }
    return result
}

/* =============================================================================
 * REST Endpoint - Confluence page export (POST)
 * ========================================================================== */

/* Same endpoint name as the report with a different httpMethod. The Adaptavist
 * documentation states that several closures with the same name and different
 * verbs may live in one file, so the report page can POST to its own URL without
 * knowing the REST base path.
 *
 * CSRF - MEASURED on Confluence 2026-09-01 (OP-1062), NOT on Jira. This
 * paragraph said UNVERIFIED until then, and half of it can now be answered.
 *
 * What was measured: a ScriptRunner Custom REST Endpoint on Confluence DOES sit
 * behind the XSRF filter. The sister endpoint
 * confluence/userMacroDeepScan.groovy posted its export from a plain
 * <form method="post"> and was refused with "XSRF check failed" -
 * XsrfCheckFailedException out of XsrfResourceFilter in atlassian-rest-common.
 * A token rendered into the form did not save it either. The filter checks only
 * requests whose media type is in XSRFABLE_TYPES, and that list holds
 * application/x-www-form-urlencoded, multipart/form-data and text/plain -
 * exactly the three enctypes an HTML form can produce.
 *
 * What was NOT measured: the same thing on a Jira instance. XsrfResourceFilter
 * comes from atlassian-rest-common, which both products ship, so the mechanism
 * is very probably identical here - but probable is not measured, and this file
 * does not get to claim it. Treat the Jira filter as UNVERIFIED until someone
 * posts a form-urlencoded body to this endpoint and reports what came back.
 *
 * Either way the transport below is unaffected and is the one to copy: the
 * report page posts application/json, which is not in XSRFABLE_TYPES, AND sends
 * X-Atlassian-Token: no-check. Either one alone would carry it.
 *
 * Unchanged and still open: reading that header back would need the
 * three-argument HttpServletRequest closure form, and the servlet package this
 * ScriptRunner version passes (javax or jakarta) is exactly what this file
 * avoids depending on, so no header check is attempted here. What IS enforced
 * on the server: the jira-administrators gate, the Confluence permissions of the
 * impersonated user on the far side of the application link, and the rule that
 * only a page carrying the export marker is ever updated - a forged request can
 * neither replace a foreign page nor drop a remark. */
projectConfig(
    httpMethod: "POST",
    groups: ["jira-administrators"]
) { queryParams, body ->

    long started = System.currentTimeMillis()

    /* ---- JAX-RS Response, resolved at runtime (javax / jakarta neutral) --- */

    Class responseClass = Http.resolveResponseClass()

    def refuse = { int status, String stage, String message ->
        return Http.failure(responseClass, status, stage, message, started)
    }

    /* ---- Request ----------------------------------------------------------- */

    Map<String, Object> received = Cx.readRequest(body)
    if (!received.containsKey("request")) {
        return refuse(((Integer) received.get("status")).intValue(), "request", (String) received.get("error"))
    }

    /* The payload is the report model the GET branch serialised for this run, so
     * the page shows exactly the figures the administrator saw. It travels through
     * the browser, which means an administrator could tamper with it - the same
     * administrator who may edit any page they can reach anyway. Everything is
     * escaped on the way into storage format, and the remark carry-over below is
     * unaffected by it: remarks come from the existing page and are read here. */
    Map<String, Object> request = (Map<String, Object>) received.get("request")

    /* ---- Staged lookups ---------------------------------------------------- */

    /* Rendering the report reads nothing. Everything the export form needs arrives
     * here on demand, one stage per request, discriminated by "action":
     * links -> spaces -> pages -> write. A body without an action is the write, so
     * the write path below keeps the shape and the order it always had. */
    String action = Cx.str(request, "action", "write").toLowerCase(Locale.ROOT)

    def answer = { Map<String, Object> data ->
        return Http.answer(responseClass, data, started)
    }

    if (action == "links" || action == "spaces" || action == "pages" || action == "rebuild-overview" ||
        action == "exported" || action == "minimal") {
        Map<String, Object> lookup = confluenceApplicationLinks()
        if (lookup.get("ok") != Boolean.TRUE) {
            return refuse(500, "link", String.valueOf(lookup.get("error")))
        }
        List<ApplicationLink> confluenceLinks = (List<ApplicationLink>) lookup.get("links")
        if (confluenceLinks.isEmpty()) {
            return refuse(500, "link", "No Confluence application link was found in this Jira instance, so there " +
                "is nowhere to write. Seen: " + String.valueOf(lookup.get("seen")) + " application link(s), type(s): " +
                String.valueOf(lookup.get("seenTypes")) + ". If a Confluence link does exist, report those two values. " +
                "Otherwise create the link under Administration > Applications > Application links, then press " +
                "Export to Confluence again.")
        }

        if (action == "links") {
            String primaryId = lookup.get("primaryId") == null ? null : lookup.get("primaryId").toString()
            List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>()
            Iterator<ApplicationLink> confluenceLinkCursor = confluenceLinks.iterator()
            while (confluenceLinkCursor.hasNext()) {
                ApplicationLink link = confluenceLinkCursor.next()
                String id = confluenceLinkId(link)
                if (id == null) {
                    continue
                }
                Map<String, Object> row = new LinkedHashMap<String, Object>()
                row.put("id", id)
                row.put("name", confluenceLinkName(link))
                row.put("displayUrl", confluenceLinkUrl(link))
                row.put("primary", Boolean.valueOf(primaryId != null && primaryId == id))
                rows.add(row)
            }
            if (rows.isEmpty()) {
                return refuse(500, "link", "The Confluence application links of this instance carry no readable id, " +
                    "so no target can be picked.")
            }
            /* Exactly one link is still offered as a list of one, preselected by the
             * browser, so the administrator always sees where the page will land. */
            Map<String, Object> linkPayload = new LinkedHashMap<String, Object>()
            linkPayload.put("ok", Boolean.TRUE)
            linkPayload.put("action", "links")
            linkPayload.put("typedLookup", lookup.get("typed"))
            linkPayload.put("links", rows)
            return answer(linkPayload)
        }

        Map<String, Object> target = confluenceTarget(confluenceLinks, Cx.str(request, "applicationLinkId", ""))
        if (target.get("ok") != Boolean.TRUE) {
            return refuse(500, "link", String.valueOf(target.get("error")))
        }
        ApplicationLink targetLink = (ApplicationLink) target.get("link")
        ApplicationLinkRequestFactory targetFactory = (ApplicationLinkRequestFactory) target.get("factory")

        if (action == "spaces") {
            Map<String, Object> spaceResult = confluenceSpaces(targetFactory)
            if (spaceResult.get("ok") != Boolean.TRUE) {
                return refuse(500, "spaces", "The space list could not be read over the application link \"" +
                    confluenceLinkName(targetLink) + "\": " + String.valueOf(spaceResult.get("error")))
            }
            List<Map<String, Object>> spaceRows = (List<Map<String, Object>>) spaceResult.get("spaces")
            if (spaceRows.isEmpty()) {
                return refuse(500, "spaces", "Confluence answered over the application link \"" +
                    confluenceLinkName(targetLink) + "\" but returned no space this user may see, so no space can be picked.")
            }
            spaceRows.sort { Map<String, Object> a, Map<String, Object> b ->
                int byName = Cx.str(a, "name", "").compareToIgnoreCase(Cx.str(b, "name", ""))
                if (byName != 0) {
                    return byName
                }
                return Cx.str(a, "key", "").compareToIgnoreCase(Cx.str(b, "key", ""))
            }
            /* GET /rest/api/space documents no substring parameter, so the whole
             * current-space list is read once per target and the search runs over
             * it. What reaches the page is the matches, never the full list. */
            Map<String, Object> spacePayload = new LinkedHashMap<String, Object>()
            spacePayload.put("ok", Boolean.TRUE)
            spacePayload.put("action", "spaces")
            spacePayload.put("target", confluenceLinkName(targetLink))
            spacePayload.put("spaces", spaceRows)
            spacePayload.put("truncated", spaceResult.get("truncated"))
            return answer(spacePayload)
        }

        /* Rebuild the overview rows that are missing, from the detail pages under
         * the overview page. Nothing is scanned again and no detail page is
         * written: each child body is read on its own, parsed and dropped, and the
         * overview gets ONE save for all rows that were missing. A child that could
         * not be read is "unread" and makes the result incomplete; its row is
         * UNKNOWN, never "not missing". */
        /* Which exports the picked overview already lists, so the project list can mark
         * them. One read of the overview page and nothing else: no detail page is
         * opened and nothing is written. An overview that cannot be read, or whose
         * table this exporter would refuse to update, is refused here as well. A
         * failed read must never come back as "nothing exported yet". */
        if (action == "minimal") {
            /* The minimal report: the rows of the selected projects in the managed table of the
             * overview page, read, merged and saved ONCE, then read back. No other page is written. */
            String minimalSpace = Cx.str(request, "spaceKey", "")
            String minimalParent = Cx.str(request, "parentPageId", "").trim()
            String minimalParentTitle = Cx.str(request, "parentTitle", "").trim()
            if (minimalSpace.isEmpty()) {
                return refuse(400, "minimal", "No space was selected.")
            }
            String minimalSpaceProblem = Cx.spaceKeyProblem(minimalSpace)
            if (!minimalSpaceProblem.isEmpty()) {
                return refuse(400, "minimal", "The space key \"" + minimalSpace + "\" cannot be used: " + minimalSpaceProblem + ".")
            }
            if (minimalParent.isEmpty() == minimalParentTitle.isEmpty()) {
                return refuse(400, "minimal", "Pick the overview page, or type the title of a new one, exactly one of the two. " +
                    "The minimal report writes only that page. Nothing is written.")
            }
            List<String> minimalKeys = MinimalReport.requestedKeys(request.get("keys"))
            String minimalKeysProblem = MinimalReport.keysProblem(minimalKeys)
            if (minimalKeysProblem != null) {
                return refuse(400, "minimal", minimalKeysProblem)
            }
            String minimalParentAction = "found"
            String minimalParentName = minimalParentTitle
            if (!minimalParent.isEmpty()) {
                if (!(minimalParent ==~ /[0-9]+/)) {
                    return refuse(400, "minimal", "The overview page ID \"" + minimalParent + "\" is not a number.")
                }
                Map<String, Object> picked = confluenceParentPage(targetFactory, minimalParent)
                if (picked.get("ok") != Boolean.TRUE) {
                    return refuse(400, "minimal", String.valueOf(picked.get("error")))
                }
                if (!minimalSpace.equalsIgnoreCase(String.valueOf(picked.get("spaceKey")))) {
                    return refuse(400, "minimal", "The overview page " + minimalParent + " sits in space \"" +
                        String.valueOf(picked.get("spaceKey")) + "\", not in \"" + minimalSpace + "\". Nothing is written.")
                }
                minimalParentName = picked.get("title") == null ? null : picked.get("title").toString()
            }
            ProjectManager minimalProjects = ComponentAccessor.getProjectManager()
            Map<String, Object> minimalCollect = minimalContext()
            List<Map<String, Object>> minimalItems = new ArrayList<Map<String, Object>>()
            List<String> minimalMissing = new ArrayList<String>()
            Iterator<String> minimalKeyCursor = minimalKeys.iterator()
            while (minimalKeyCursor.hasNext()) {
                String key = minimalKeyCursor.next()
                Project project = minimalProjects.getProjectObjByKeyIgnoreCase(key)
                if (project == null) {
                    minimalMissing.add(key)
                } else {
                    minimalItems.add(minimalRow(project, minimalCollect))
                }
            }
            if (minimalItems.isEmpty()) {
                return refuse(404, "minimal", "None of the selected projects was found: " + minimalMissing.join(", ") + ". Nothing is written.")
            }
            /* A typed title is resolved only now, so a request refused above leaves no page behind. */
            if (minimalParent.isEmpty()) {
                Map<String, Object> made = confluenceParentByTitle(targetFactory, minimalSpace, minimalParentTitle, MinimalReport.PARENT_BODY)
                if (made.get("ok") != Boolean.TRUE) {
                    return refuse(500, "parent", String.valueOf(made.get("error")) + " Nothing is written.")
                }
                minimalParent = String.valueOf(made.get("id"))
                minimalParentAction = made.get("created") == Boolean.TRUE ? "created" : "found"
            }
            Set<String> minimalExisting = minimalExistingKeys(minimalProjects)
            String minimalBase = null
            try {
                minimalBase = ComponentAccessor.getApplicationProperties().getJiraBaseUrl()
            } catch (Exception ignored) {
                minimalBase = null
            }
            final String minimalPage = minimalParent
            final String minimalBaseUrl = minimalBase
            Map<String, Object> minimalTable = MinimalReport.update(minimalPage, minimalSpace,
                { -> confluenceOverviewRead(targetFactory, minimalPage) },
                { Map page, String storage -> confluenceOverviewWrite(targetFactory, page, storage) },
                { String current -> MinimalReport.merge(current, "jira", minimalBaseUrl, minimalItems, minimalExisting) },
                { String current -> MinimalReport.unconfirmed(current, "jira", minimalBaseUrl, minimalItems) })
            List<String> minimalWarnings = new ArrayList<String>()
            if (minimalExisting == null) {
                minimalWarnings.add("The project list could not be read completely, so no row was marked as no longer existing.")
            }
            if (!minimalMissing.isEmpty()) {
                minimalWarnings.add("Not found, so not written: " + minimalMissing.join(", ") + ".")
            }
            Map<String, Object> minimalPayload = new LinkedHashMap<String, Object>()
            minimalPayload.put("ok", Boolean.valueOf(minimalTable.get("state") != "failed"))
            minimalPayload.put("written", Boolean.valueOf(minimalTable.get("state") == "updated"))
            minimalPayload.put("action", "minimal")
            minimalPayload.put("table", minimalTable)
            minimalPayload.put("error", minimalTable.get("state") == "failed" ? minimalTable.get("reason") : null)
            minimalPayload.put("rows", Integer.valueOf(minimalItems.size()))
            List<String> writtenKeys = new ArrayList<String>()
            Iterator<Map<String, Object>> minimalItemCursor = minimalItems.iterator()
            while (minimalItemCursor.hasNext()) {
                Map<String, Object> item = minimalItemCursor.next()
                writtenKeys.add(MinimalReport.shown(item.get("key")))
            }
            minimalPayload.put("keys", writtenKeys)
            minimalPayload.put("missing", minimalMissing)
            minimalPayload.put("target", confluenceLinkName(targetLink))
            minimalPayload.put("spaceKey", minimalSpace)
            minimalPayload.put("parentPageId", minimalPage)
            minimalPayload.put("parentTitle", minimalParentName)
            minimalPayload.put("parentAction", minimalParentAction)
            minimalPayload.put("parentPageUrl", confluencePageUrl(targetLink, minimalPage))
            minimalPayload.put("warnings", minimalWarnings)
            return answer(minimalPayload)
        }

        if (action == "exported") {
            String exportedSpace = Cx.str(request, "spaceKey", "")
            String exportedParent = Cx.str(request, "parentPageId", "").trim()
            if (exportedSpace.isEmpty()) {
                return refuse(400, "exported", "No space was selected.")
            }
            if (!(exportedParent ==~ /[0-9]+/)) {
                return refuse(400, "exported", "Pick the overview page first; \"" + exportedParent +
                    "\" is not a page ID.")
            }
            Map<String, Object> exportedPage = confluenceOverviewRead(targetFactory, exportedParent)
            if (exportedPage.get("ok") != Boolean.TRUE) {
                return refuse(500, "exported", "The overview page " + exportedParent + " could not be read: " +
                    String.valueOf(exportedPage.get("error")) + ". That is a failed read, not an overview without exports.")
            }
            String exportedPageSpace = Cx.str(exportedPage, "spaceKey", "")
            if (!exportedSpace.equalsIgnoreCase(exportedPageSpace)) {
                return refuse(400, "exported", "The overview page " + exportedParent + " sits in space \"" +
                    exportedPageSpace + "\", not in \"" + exportedSpace + "\".")
            }
            List<Map<String, String>> exportedRows
            List<String> minimalKeys = new ArrayList<String>()
            try {
                if (Cx.str(request, "mode", "full") == "minimal") {
                    /* The minimal report has no export pages: its table names the project keys it holds. */
                    minimalKeys = MinimalReport.keys(String.valueOf(exportedPage.get("storage")), "jira")
                    exportedRows = new ArrayList<Map<String, String>>()
                } else {
                    exportedRows = ConfigOverview.exported(String.valueOf(exportedPage.get("storage")), "jira", exportedPageSpace)
                }
            } catch (IllegalArgumentException refusal) {
                return refuse(409, "exported", "The overview table on page " + exportedParent +
                    " cannot be read: " + refusal.getMessage())
            }
            Map<String, Object> exportedPayload = new LinkedHashMap<String, Object>()
            exportedPayload.put("ok", Boolean.TRUE)
            exportedPayload.put("action", "exported")
            exportedPayload.put("target", confluenceLinkName(targetLink))
            exportedPayload.put("spaceKey", exportedPageSpace)
            exportedPayload.put("parentPageId", exportedParent)
            exportedPayload.put("parentTitle", exportedPage.get("title"))
            exportedPayload.put("exports", exportedRows)
            exportedPayload.put("minimalKeys", minimalKeys)
            return answer(exportedPayload)
        }

        if (action == "rebuild-overview") {
            String rebuildSpace = Cx.str(request, "spaceKey", "")
            String rebuildParent = Cx.str(request, "parentPageId", "").trim()
            if (rebuildSpace.isEmpty()) {
                return refuse(400, "validate", "No space was selected.")
            }
            if (!(rebuildParent ==~ /[0-9]+/)) {
                return refuse(400, "validate", "Pick the overview page first; \"" + rebuildParent +
                    "\" is not a page ID. A rebuild never creates a parent page.")
            }
            Map<String, Object> rebuildTarget = confluenceParentPage(targetFactory, rebuildParent)
            if (rebuildTarget.get("ok") != Boolean.TRUE) {
                return refuse(400, "validate", String.valueOf(rebuildTarget.get("error")))
            }
            String overviewSpace = String.valueOf(rebuildTarget.get("spaceKey"))
            if (!rebuildSpace.equalsIgnoreCase(overviewSpace)) {
                return refuse(400, "validate", "The overview page " + rebuildParent + " sits in space \"" + overviewSpace +
                    "\", not in \"" + rebuildSpace + "\". Nothing is written.")
            }
            Map<String, Object> childListing = confluenceChildPages(targetFactory, rebuildParent)
            if (childListing.get("ok") != Boolean.TRUE) {
                return refuse(500, "children", "The child pages of " + rebuildParent + " could not be listed: " +
                    String.valueOf(childListing.get("error")) + ". That is a failed read, not a page without children. " +
                    "Nothing is written.")
            }
            List<Map<String, Object>> childRows = (List<Map<String, Object>>) childListing.get("children")
            List<Map<String, Object>> rebuildPages = new ArrayList<Map<String, Object>>()
            List<Map<String, Object>> parsedPages = new ArrayList<Map<String, Object>>()
            List<Map<String, Object>> rebuildEntries = new ArrayList<Map<String, Object>>()
            Iterator<Map<String, Object>> childRowCursor = childRows.iterator()
            while (childRowCursor.hasNext()) {
                Map<String, Object> childRow = childRowCursor.next()
                String childId = Cx.str(childRow, "id", "")
                Map<String, Object> childOutcome = [pageId: childId, title: Cx.str(childRow, "title", ""),
                    result: "unread", reason: null] as Map<String, Object>
                rebuildPages.add(childOutcome)
                if (childId.isEmpty()) {
                    childOutcome.put("reason", "The child listing named no page ID for this entry.")
                    continue
                }
                Map<String, Object> childRead = confluenceOverviewRead(targetFactory, childId)
                if (childRead.get("ok") != Boolean.TRUE) {
                    childOutcome.put("reason", "The page could not be read: " + String.valueOf(childRead.get("error")))
                    continue
                }
                try {
                    Map<String, Object> parsedDetail = ConfigOverview.detail(String.valueOf(childRead.get("storage")), "jira")
                    rebuildEntries.add([id: childId, title: Cx.str(childRead, "title", ""),
                        label: parsedDetail.get("label"), sections: parsedDetail.get("sections")] as Map<String, Object>)
                    parsedPages.add(childOutcome)
                } catch (IllegalArgumentException refusal) {
                    childOutcome.put("result", "skipped")
                    childOutcome.put("reason", refusal.getMessage())
                }
            }
            Map rebuildOverview = OverviewExport.rebuild("jira", rebuildParent, overviewSpace, rebuildEntries,
                { -> confluenceOverviewRead(targetFactory, rebuildParent) },
                { Map page, String storage -> confluenceOverviewWrite(targetFactory, page, storage) })
            Map<String, Object> rebuildWhere = [target: confluenceLinkName(targetLink), spaceKey: overviewSpace,
                parentPageId: rebuildParent, parentTitle: rebuildTarget.get("title"),
                parentPageUrl: confluencePageUrl(targetLink, rebuildParent),
                children: Integer.valueOf(childRows.size()), truncated: childListing.get("truncated")] as Map<String, Object>
            return answer(OverviewExport.rebuildAnswer(rebuildWhere, rebuildOverview, parsedPages, rebuildPages))
        }

        String searchSpace = Cx.str(request, "spaceKey", "")
        String searchQuery = Cx.str(request, "query", "")
        if (searchSpace.isEmpty()) {
            return refuse(400, "pages", "No space was selected, so there is nothing to search in.")
        }
        if (searchQuery.trim().length() < Cx.MIN_SEARCH_CHARS) {
            return refuse(400, "pages", "Type at least " + String.valueOf(Cx.MIN_SEARCH_CHARS) +
                " characters of the page title.")
        }
        Map<String, Object> found = confluenceSearchPages(targetFactory, searchSpace, searchQuery)
        if (found.get("ok") != Boolean.TRUE) {
            return refuse(500, "pages", String.valueOf(found.get("error")))
        }
        return answer(Cx.pagesAnswer(searchSpace, found))
    }

    /* ---- Page export: validate --------------------------------------------- */

    String spaceKey = Cx.str(request, "spaceKey", "")
    String title = Cx.str(request, "title", "")
    String parentRaw = Cx.str(request, "parentPageId", "").trim()
    String parentTitleRaw = Cx.str(request, "parentTitle", "").trim()

    if (spaceKey.isEmpty()) {
        return refuse(400, "validate", "No space was selected.")
    }
    String spaceProblem = Cx.spaceKeyProblem(spaceKey)
    if (!spaceProblem.isEmpty()) {
        return refuse(400, "validate", "The space key \"" + spaceKey + "\" cannot be used: " + spaceProblem +
            ". Nothing is written.")
    }
    if (title.isEmpty()) {
        return refuse(400, "validate", "No page title was given.")
    }
    /* Exactly one parent instruction, never two. A picked page and a typed title
     * can disagree, and guessing which one the administrator meant is how a
     * report lands somewhere nobody looks. The request is refused instead. */
    String parentProblem = Cx.parentProblem(parentRaw, parentTitleRaw, title)
    if (!parentProblem.isEmpty()) {
        return refuse(400, "validate", parentProblem)
    }
    if (title.length() > Cx.MAX_TITLE_CHARS) {
        return refuse(400, "validate", "The page title exceeds " + String.valueOf(Cx.MAX_TITLE_CHARS) + " characters.")
    }
    /* The payload has to be a report of this endpoint, and the check has to name
     * this report's own shape. It asked for "apps" until now, which is the shape of
     * the sibling app-footprint endpoint this transport was taken from: every
     * export refused with a sentence about apps that this report has never had. */
    if (Cx.rowsOf(request, "sections").isEmpty()) {
        return refuse(400, "validate", "The export payload carries no configuration sections. " +
            "Nothing is written. Reload the report and press the button again.")
    }
    if (Pc.text(Cx.str(Cx.sub(request, "project"), "key", null)) == null) {
        return refuse(400, "validate", "The export payload names no project. Nothing is written.")
    }

    /* ---- Application link -------------------------------------------------- */

    /* The target is the one the administrator picked in the form, resolved by its
     * ApplicationId inside the Confluence links of this instance. The link is no
     * longer guessed as "the first Confluence link that matched", which on an
     * instance with two Confluence links could write to the wrong site silently. */
    Map<String, Object> writeLookup = confluenceApplicationLinks()
    if (writeLookup.get("ok") != Boolean.TRUE) {
        return refuse(500, "link", String.valueOf(writeLookup.get("error")) + " Nothing is written.")
    }
    List<ApplicationLink> writeLinks = (List<ApplicationLink>) writeLookup.get("links")
    if (writeLinks.isEmpty()) {
        return refuse(500, "link", "No Confluence application link was found in this Jira instance, so there is " +
            "nowhere to write. Seen: " + String.valueOf(writeLookup.get("seen")) + " application link(s), type(s): " +
            String.valueOf(writeLookup.get("seenTypes")) + ". Nothing is written.")
    }

    Map<String, Object> writeTarget = confluenceTarget(writeLinks, Cx.str(request, "applicationLinkId", ""))
    if (writeTarget.get("ok") != Boolean.TRUE) {
        return refuse(500, "link", String.valueOf(writeTarget.get("error")))
    }
    ApplicationLink link = (ApplicationLink) writeTarget.get("link")
    ApplicationLinkRequestFactory factory = (ApplicationLinkRequestFactory) writeTarget.get("factory")

    /* ---- Parent page ------------------------------------------------------- */

    /* Three outcomes, kept apart in the response: no parent, a parent that was
     * found, and a parent this run created. Creating is never reported as
     * finding - an administrator who reads "found" believes the page was already
     * there and stops looking for the one that was just made. */
    String parentId = null
    String parentTitle = null
    String parentAction = "none"

    if (!parentRaw.isEmpty()) {
        try {
            Long.parseLong(parentRaw)
        } catch (NumberFormatException ignored) {
            return refuse(400, "validate", "The parent page ID \"" + parentRaw + "\" is not a number.")
        }
        Map<String, Object> parent = confluenceParentPage(factory, parentRaw)
        if (parent.get("ok") != Boolean.TRUE) {
            return refuse(400, "validate", String.valueOf(parent.get("error")))
        }
        String parentSpace = String.valueOf(parent.get("spaceKey"))
        if (!spaceKey.equalsIgnoreCase(parentSpace)) {
            return refuse(400, "validate", "The parent page " + parentRaw + " sits in space \"" + parentSpace +
                "\", not in \"" + spaceKey + "\". Nothing is written.")
        }
        parentId = parentRaw
        parentTitle = parent.get("title") == null ? null : parent.get("title").toString()
        parentAction = "found"
    }

    /* ---- Remark read ------------------------------------------------------- */

    Map<String, Object> existing = confluenceFindPage(factory, spaceKey, title)
    if (existing.get("ok") != Boolean.TRUE) {
        return refuse(409, "read", "The existing page could not be looked up in Confluence (" +
            String.valueOf(existing.get("error")) + "). Nothing is written, so no remark can be lost.")
    }

    RemarkRead read = new RemarkRead()
    boolean pageExists = existing.get("found") == Boolean.TRUE

    if (pageExists) {
        if (existing.get("storageRead") != Boolean.TRUE) {
            return refuse(409, "read", "A page with this title already exists in \"" + spaceKey + "\" but its body did " +
                "not arrive over the application link. Nothing is written, so no remark can be lost.")
        }
        read = Cx.parseRemarks(String.valueOf(existing.get("storage")))
        read.pageId = existing.get("id") == null ? null : existing.get("id").toString()
        read.pageVersion = ((Number) existing.get("version")).intValue()
    }

    /* Fail closed. This is the only path to a write and a FAILED read never passes
     * it: no create, no update, reported to the caller as a failure. A page that
     * would lose administrator notes is never produced. */
    if (!read.isWriteAllowed()) {
        return Http.json(responseClass, 409, Cx.readRefusal(read, spaceKey, title, started))
    }

    /* ---- Parent page from a typed title ------------------------------------ */

    /* There is no Create button: a title that was typed and never picked is
     * resolved by the generating run. It sits AFTER the fail-closed remark read
     * on purpose - a run that is about to be refused with a 409 must not leave a
     * container page behind that nothing was ever filed under. */
    if (parentId == null && !parentTitleRaw.isEmpty()) {
        Map<String, Object> parent = confluenceParentByTitle(factory, spaceKey, parentTitleRaw)
        if (parent.get("ok") != Boolean.TRUE) {
            /* No fallback to the top level of the space. A report filed where
             * nobody expects it is worse than a run that stops and says why. */
            return refuse(500, "parent", String.valueOf(parent.get("error")) + " Nothing is written.")
        }
        parentId = String.valueOf(parent.get("id"))
        parentTitle = parentTitleRaw
        parentAction = parent.get("created") == Boolean.TRUE ? "created" : "found"
    }

    /* ---- Write ------------------------------------------------------------- */

    ExportOutcome outcome = Cx.render(request, read)

    /* What this run does about the position. A parent named in this run is carried
     * out even when the report page already exists - that is the defect this fixes,
     * a typed parent title that produced the parent page and then filed nothing
     * under it. A run that names no parent leaves the position alone.
     *
     * The current parent came back with the existence check above at no extra call.
     * When it was not readable the decision resolves to "move": carrying out the
     * instruction is the safe direction, and only a positive match skips. */
    String currentParentId = existing.get("parentMeasured") == Boolean.TRUE && existing.get("parentId") != null
        ? existing.get("parentId").toString()
        : null
    String moveDecision = Cx.moveDecision(parentId, currentParentId)

    Map<String, Object> written = confluenceWritePage(factory, spaceKey, title, outcome.storage,
        parentId, read.pageId, read.pageVersion, moveDecision)
    if (written.get("ok") != Boolean.TRUE) {
        return refuse(500, "write", "The Confluence page could not be written: " + String.valueOf(written.get("error")))
    }

    String pageId = written.get("id") == null ? null : written.get("id").toString()
    Object pageVersion = written.get("version")
    if (pageVersion == null) {
        outcome.warnings.add("The page was written, but its new version number could not be read back from Confluence.")
    }

    /* The verdict on the position, and it is the read-back that decides it, not the
     * accepted write. This matters more here than on the Confluence endpoint: the
     * move rides on an ancestors array in a PUT whose reparenting behaviour on
     * Confluence Data Center 10 no primary source could confirm. Measuring it is
     * the whole reason the field exists, and an unmeasured position is reported as
     * unknown rather than as a success. */
    Map<String, Object> parentVerdict = Cx.parentOutcome(parentId,
        written.get("parentMeasured") == Boolean.TRUE,
        written.get("actualParentId") == null ? null : written.get("actualParentId").toString(),
        written.get("parentSendError") == null ? null : written.get("parentSendError").toString())
    if (parentVerdict.get("reason") != null) {
        outcome.warnings.add(parentVerdict.get("reason").toString())
    }

    Map<String, Object> projectIdentity = Cx.sub(request, "project")
    String overviewLabel = Cx.str(projectIdentity, "name", Cx.str(projectIdentity, "key", title))
    Map overview = OverviewExport.maintain("jira", parentId, pageId, title, spaceKey, overviewLabel,
        outcome.sections,
        { -> confluenceOverviewRead(factory, parentId) },
        { Map page, String storage -> confluenceOverviewWrite(factory, page, storage) })

    /* The detail page is written, so the export goes into the log, whatever the
     * overview did. A log that cannot be written is reported with the export; it
     * never turns a written page into a failed export. */
    Map<String, Object> exportLog
    String loggedKey = Cx.str(projectIdentity, "key", "")
    if (loggedKey.isEmpty()) {
        exportLog = [state: "failed", reason: "The export named no project key, so it was not logged."] as Map<String, Object>
    } else {
        try {
            Map<String, Object> logStore = exportLogStore()
            if (logStore.get("ok") != Boolean.TRUE) {
                exportLog = [state: "failed", reason: String.valueOf(logStore.get("error"))] as Map<String, Object>
            } else {
                ApplicationUser exporter = ComponentAccessor.getJiraAuthenticationContext().getLoggedInUser()
                Map<String, Object> logEntry = ExportLog.entry("jira", loggedKey, ExportLog.stamp(),
                    exporter == null ? null : exporter.getName(),
                    [target: confluenceLinkName(link), spaceKey: spaceKey, pageId: pageId, title: title,
                     parentPageId: parentId, parentTitle: parentTitle] as Map<String, Object>)
                exportLog = ExportLog.write(logStore.get("settings"), "jira", loggedKey, logEntry)
            }
        } catch (Throwable error) {
            exportLog = [state: "failed", reason: "The export log could not be written: " +
                error.getClass().getSimpleName()] as Map<String, Object>
        }
    }

    Map<String, Object> response = new LinkedHashMap<String, Object>()
    response.put("ok", Boolean.TRUE)
    response.put("written", Boolean.TRUE)
    response.put("action", pageExists ? "updated" : "created")
    response.put("target", confluenceLinkName(link))
    response.put("spaceKey", spaceKey)
    response.put("title", title)
    response.put("pageId", pageId)
    response.put("pageVersion", pageVersion)
    response.put("pageUrl", confluencePageUrl(link, pageId))
    response.put("parentPageId", parentId)
    response.put("parentAction", parentAction)
    response.put("parentTitle", parentTitle)
    response.put("parentPageUrl", parentId == null ? null : confluencePageUrl(link, parentId))
    Cx.putWriteOutcome(response, moveDecision, parentVerdict, read, outcome)
    response.put("overview", overview)
    response.put("exportLog", exportLog)
    response.put("warnings", outcome.warnings)
    response.put("executionMs", Long.valueOf(System.currentTimeMillis() - started))

    return Http.ok(responseClass, JsonOutput.prettyPrint(JsonOutput.toJson(response)), Http.JSON)
}
