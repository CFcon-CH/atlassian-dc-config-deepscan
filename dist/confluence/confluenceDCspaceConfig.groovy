/*
 * GENERATED FILE - DO NOT EDIT.
 * Source: tools/build-config-endpoints.mjs
 * TEMPLATE confluence/confluenceDCspaceConfig.groovy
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
 * INPUT shared/configscan/SalReadOnly.groovy
 * Deploy THIS file. The template above is not complete on its own.
 */
/* =============================================================================
 * Confluence Data Center - Space Configuration Deep Scan
 * ScriptRunner Custom REST Endpoint. Admin-gated. Strictly read-only: every
 * statement this file issues is a SELECT and every component call is a getter.
 *
 * Version
 *   Declared once as Pc.VERSION below and printed by every output channel: the
 *   HTML report, the JSON and the CSV. The number lives in exactly one place, so
 *   this header cannot drift away from the code.
 *
 * Purpose
 *   One space in, its configuration out. Not the list of screens an
 *   administrator could visit - the values behind them, expanded, each one
 *   linked to the exact administration screen where it is maintained.
 *
 *   Space details. Permissions with their provenance, which is who granted a
 *   permission and when: that appears on no administration screen and is the
 *   reason that section exists. The space property stores apps write into, which
 *   no administration screen shows at all. Look and feel. Templates. Space
 *   categories.
 *
 * What this endpoint deliberately does NOT do
 *   No content counting, no CQL, no content search. This report answers "how is
 *   this space configured", never "how much content is in it". That keeps the run
 *   cheap enough to be harmless on a production instance.
 *
 *   The one exception is opt-in and separate: report=minimal (see "Minimal
 *   report" below) counts current pages and scans the content index for macro
 *   usage, once per request over the whole instance. The full report never does.
 *
 * The landing page: an estate sweep, not a picker
 *   Called without a space, this endpoint returns ONE ROW PER SPACE for EVERY
 *   space, carrying the stored facts an administrator triages on: key, name,
 *   type, status, explicit grant count, anonymous access, space administrator
 *   present, app configuration present, space categories and custom stylesheet.
 *   Each key links into the per-space report, so it is still a picker - it just
 *   answers a question before asking for a click.
 *
 *   It used to be a list of space names capped at 2000. On the instance this was
 *   built against that was 2000 of 5038, which is not a tool: an administrator
 *   who cannot see the whole estate cannot triage the whole estate.
 *
 *   The sweep is FIVE statements in one read-only connection and not one of them
 *   is per space. Measured over 5038 spaces: 46 ms for the core statement and
 *   0.7 ms for the four side statements. The per-space report is 103 ms, so the
 *   same answer by iteration would be roughly 8.6 minutes.
 *
 *   Every column is a STORED fact. Anything Confluence COMPUTES - an effective
 *   permission with its group expansion, a theme resolved through inheritance -
 *   stays in the per-space report. A sweep row says "worth looking at here"; it
 *   never says "here is the verdict". Filtering and sorting run in the browser
 *   over the rows already delivered, so the page makes no request after it is
 *   loaded and keeps working once it has been saved or mailed on.
 *
 * Read paths, and the rule that decides between them
 *   SQL for what Confluence stores. API for what Confluence computes.
 *
 *   Sections 1, 2 and part of 3 read the database directly and are labelled
 *   schema-coupled in the report itself, because the Confluence schema is not a
 *   public API. That is not a shortcut. SpacePermissionManager has no method that
 *   returns all permissions of a space - its reads are per subject - and grant
 *   provenance is not on the object at all. Per-space application configuration
 *   in PLUGIN_SETTING is stored under <plugin namespace>:<SPACEKEY> as well as
 *   under the bare key, the PluginSettings API can reach only the bare form, and
 *   it cannot enumerate namespaces at any rate.
 *
 *   Sections 4, 5 and 6 are computed values - a resolved theme, a template list,
 *   the labels on a space - and go through the API.
 *
 *   Every statement is a SELECT with bound parameters. No value is ever
 *   interpolated into SQL. Every statement is preceded by a SHAPE CHECK against
 *   the database catalogue: if a column an upgrade removed is missing, the
 *   section renders UNREADABLE and names the column, because a schema change must
 *   never surface as an empty result.
 *
 * Platform
 *   javax / jakarta neutral. The JAX-RS Response class is resolved at runtime and
 *   the closure parameter is untyped, so no jakarta.* or javax.* import is
 *   present. The namespace a ScriptRunner script needs follows the SCRIPTRUNNER
 *   version, not the Confluence version: ScriptRunner 10.x and above use
 *   jakarta.ws.rs.*, 8.x to 9.x use javax.ws.rs.*. This file runs on either line
 *   without being edited.
 *
 *   Measured on Confluence DC 10.2.14 with groovyrunner 10.16.0: the ScriptRunner
 *   Import-Package header does NOT predict what a script can reach. The boundary
 *   that exists is that Confluence PRODUCT classes resolve directly from a
 *   script, internal and dmz included, while bundled PLUGIN classes do not. Only
 *   types measured ACQUIRABLE on the instance are imported statically here.
 *   Everything else - the SAL rdbms types, ColourSchemeManager,
 *   ApplicationProperties, every value object - is loaded by name and called
 *   reflectively, so a type that moved cannot stop this file from compiling. A
 *   file that cannot compile answers nothing.
 *
 * Parameters
 *   space=<KEY>               none      the space to report on. Without it the
 *                                       endpoint sweeps the whole estate: see
 *                                       below.
 *   format=html|json|csv      default html
 *   depth=full|collapsed      default collapsed   collapsed opens the sections
 *                                                  and leaves every card inside
 *                                                  them closed; full opens all
 *   values=true|false         default false  property VALUES are not read at all
 *                                            unless this is set. See below.
 *   report=full|minimal       default full   minimal is the reduced inventory:
 *                                            key, name, description, category,
 *                                            administrators, page count, used apps,
 *                                            app and user macros. Without space= it
 *                                            lists every space; format html|json|csv.
 *
 * Reporting discipline
 *   A failed read is never rendered as an empty child list. A node with no
 *   children and a node whose children could not be read look different in the
 *   report, and the reason travels inside the node rather than only in the log.
 *
 *   Any capped list announces its cap inside the node that carries it. The
 *   reachability probe that preceded this file got that wrong: it returned
 *   exactly 25 permission rows, which was its cap, and said nothing.
 *
 *   A deep link that is not backed by primary evidence is never guessed. Such a
 *   node carries no link and states the navigation path in plain words instead.
 *   The provenance of every link shape used here is recorded in Dl below.
 *
 *   No state-changing URL is ever emitted, in any format. The watch and unwatch
 *   web-items carry an XSRF token and removespace is the Delete Space screen;
 *   none of them appears here, and the offline suite asserts it.
 *
 *   Property VALUES are not read unless values=true is passed, and even then a
 *   key whose name matches secret, token, password, apikey or credential renders
 *   as REDACTED - a state of its own, neither absent nor unreadable. The values
 *   are XStream-serialised objects that apps put secrets into, and this report is
 *   meant to be exported.
 *
 * Confluence page export (POST on the same endpoint URL)
 *   The report writes itself into a page of THIS instance. This endpoint runs
 *   inside Confluence, so it writes through the local page APIs and makes NO
 *   outbound call at all, in any format. There is no cross-instance export here
 *   and there must not be one.
 *
 *   Three stages, one POST each, and none of them runs before the export button
 *   is pressed: pick a space, pick or name a parent page, write. Rendering the
 *   report itself performs no lookup.
 *
 *   The Remark column belongs to the administrator. It is read back from the
 *   existing page and carried over verbatim. If that read fails for ANY reason
 *   nothing is written at all and the answer is 409, because a remark that
 *   cannot be read is a remark that must not be overwritten.
 *
 *   A page that does not carry this export's marker is never overwritten,
 *   whatever its title. The marker and the title prefix differ from the Jira
 *   sibling's on purpose: both tools can write into the same space, and the
 *   remark parser scans every table on the page it is about to replace.
 *
 *   The write is read back. What the answer reports - page id, version, position
 *   - is what the stored page carries afterwards, never what the save claimed.
 *   Where the read-back itself fails the verdict is "unknown", never a claimed
 *   or a denied write.
 *
 *   Property VALUES reach the page only when the run that produced the payload
 *   was given values=true, and a key on the deny-list is withheld a second time
 *   on the way in. The page is readable by everyone who can read the space, so
 *   this gate is enforced in the export itself and not only in the report.
 * ========================================================================== */

/* Every import below is a type MEASURED on the instance, either acquirable as a
 * component or proven by the reachability probe that preceded this file. Nothing
 * else is named statically anywhere in this file.
 *
 * Three deprecated members were dropped from this list and each replacement is
 * one this instance already runs. The Bandana manager, deprecated since 9.3 and
 * MARKED FOR REMOVAL IN 11.0, gave way to the plugin settings factory below: the
 * reachability probe acquired it and got ConfluencePluginSettingsFactory back,
 * and its settings for a space key answer a key that physically lives in the
 * BANDANA table, so the view is a superset of the old one rather than a
 * substitute. The space manager's single-space getter, deprecated since 7.3.0,
 * gave way to the persistence SpaceService, whose locator the export path at the
 * foot of this file has been calling on this instance since it shipped.
 *
 * The API service package is otherwise unusable from here - it is a Spring proxy
 * the ScriptRunner chaining classloader cannot follow, which is why the content
 * property store below has no API route at all. The plugin settings factory is
 * the measured exception to that, not a reason to doubt it. */
import com.atlassian.confluence.api.service.settings.ExtendedPluginSettings
import com.atlassian.confluence.api.service.settings.ExtendedPluginSettingsFactory
import com.atlassian.confluence.content.service.SpaceService
import com.atlassian.confluence.labels.SpaceLabelManager
import com.atlassian.confluence.pages.templates.PageTemplateManager
import com.atlassian.confluence.themes.ThemeManager

/* The export write path. Every type below is named statically because it is
 * measured acquirable from a ScriptRunner endpoint on THIS instance line.
 *
 * Seven types out of api.model and api.service.content stood here and were
 * removed on OP-1005. The space picker they served resolved
 * com.atlassian.confluence.api.service.content.SpaceService, and that type is a
 * Spring AOP proxy: the resolution throws on two independent Confluence 10.2.14
 * instances, saying that org.springframework.aop.SpringProxy is not visible from
 * the ScriptRunner chaining classloader. This file already records the same failure
 * for SpacePropertyService and for EffectiveSpacePermissionsCalculator. The picker
 * reads the SPACES table instead.
 *
 * The set was carried over from the App Footprint sibling on the assumption that it
 * ran THERE. That assumption is now disproven and this note is corrected on OP-1063:
 * the sibling's space picker threw the identical SpringProxy IllegalArgumentException
 * on a customer instance, so the type was never working anywhere. The sibling reads
 * the SPACES table now as well. Read no more into this than it says: it is a finding
 * about ONE proxied type. api.service.settings is untouched by it, and this same file
 * imports and runs ExtendedPluginSettings and ExtendedPluginSettingsFactory out of
 * that package on the same instance line.
 *
 * com.atlassian.confluence.content.service is the OLD content service layer and a
 * different thing altogether: it is not proxied, it is measured working here, and
 * PageService below is one of its types. Nothing about the proxied type above says
 * anything about it. */
import com.atlassian.confluence.content.service.PageService
import com.atlassian.confluence.core.BodyContent
import com.atlassian.confluence.core.BodyType
import com.atlassian.confluence.core.DefaultSaveContext
import com.atlassian.confluence.pages.Page
import com.atlassian.confluence.pages.PageManager
import com.atlassian.confluence.search.service.ContentTypeEnum
import com.atlassian.confluence.search.v2.BooleanOperator
import com.atlassian.confluence.search.v2.Index
import com.atlassian.confluence.search.v2.SearchFieldMappings
import com.atlassian.confluence.search.v2.SearchManager
import com.atlassian.confluence.search.v2.SearchQuery
import com.atlassian.confluence.search.v2.query.BooleanQuery
import com.atlassian.confluence.search.v2.query.ContentTypeQuery
import com.atlassian.confluence.search.v2.query.InSpaceQuery
import com.atlassian.confluence.search.v2.query.TextFieldQuery
import com.atlassian.confluence.search.v2.query.WildcardTextFieldQuery
import com.atlassian.confluence.spaces.Space
import com.atlassian.confluence.user.AuthenticatedUserThreadLocal

import com.atlassian.sal.api.component.ComponentLocator
import com.atlassian.sal.api.pluginsettings.PluginSettingsFactory
import com.onresolve.scriptrunner.runner.rest.common.CustomEndpointDelegate

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import groovy.transform.BaseScript

import org.codehaus.groovy.runtime.InvokerHelper

import java.lang.reflect.UndeclaredThrowableException
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

@BaseScript CustomEndpointDelegate delegate

/* =============================================================================
 * Utility - deliberately free of any Confluence type so it stays unit-testable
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
    static final String PRODUCT = "Confluence"
    static final String SUBJECT = "space"
    static final String SUBJECT_TITLE = "Space"

    /* ---- escaping and formatting --------------------------------------- */

    /* ---- query parameters ---------------------------------------------- */

    /* ---- Confluence-shaped values, without a Confluence type ------------- */

    /* SPACES.SPACETYPE. The two stored values are read verbatim out of the named
     * queries in Space.hbm.xml on 10.2.14, which compare space.spaceType against
     * the literals 'global' and 'personal'. An unknown value is reported as
     * itself rather than folded into one of the two. */
    static String spaceType(String raw) {
        String value = text(raw)
        if (value == null) {
            return NA
        }
        if ("global".equalsIgnoreCase(value)) {
            return "Global space"
        }
        if ("personal".equalsIgnoreCase(value)) {
            return "Personal space"
        }
        return "Unknown (" + value + ")"
    }

    /* SPACES.SPACESTATUS. Measured on the instance: the column holds CURRENT or
     * ARCHIVED and nothing else. */
    static String spaceStatus(String raw) {
        String value = text(raw)
        if (value == null) {
            return NA
        }
        if ("CURRENT".equalsIgnoreCase(value)) {
            return "Current"
        }
        if ("ARCHIVED".equalsIgnoreCase(value)) {
            return "Archived"
        }
        return "Unknown (" + value + ")"
    }

    /* The value SPACEPERMISSIONS.PERMALLUSERSSUBJECT carries for a grant to every
     * logged-in user. Read out of the bytecode of SpacePermission$AccessSubject on
     * 10.2.14, where ALL_AUTHENTICATED_USERS is constructed with the literal
     * "authenticated-users" and ANONYMOUS_USERS is constructed with null. That is
     * also why three null subject columns are the anonymous grant and not a broken
     * row: SpacePermission.isAnonymousPermission() is exactly "not a user, not a
     * group, and the subject column equals null". */
    static final String AUTHENTICATED_SUBJECT = "authenticated-users"

    /* The four subjects a grant row can carry, in the order the columns decide
     * them. All three columns null is the anonymous subject and a real grant; it
     * was never a broken row and is never rendered as one. */
    static String subject(String group, String userKey, String userName, String allUsers) {
        if (text(group) != null) {
            return "Group: " + text(group)
        }
        if (text(userKey) != null) {
            return "User: " + userLabel(userName, userKey)
        }
        if (text(allUsers) == null) {
            return "Anonymous access"
        }
        if (AUTHENTICATED_SUBJECT.equalsIgnoreCase(text(allUsers))) {
            return "All logged-in users"
        }
        return "Subject: " + text(allUsers)
    }

    /* A resolved name where there is one, the raw key where there is not, never a
     * blank. A blank cell cannot be told apart from a value nobody managed to
     * read, and an unresolvable key is a real answer: the user was deleted from
     * the directory and the grant outlived them. */
    static String userLabel(String resolved, String key) {
        String name = text(resolved)
        String raw = text(key)
        if (name != null && raw != null) {
            return name + " (" + raw + ")"
        }
        if (name != null) {
            return name
        }
        if (raw != null) {
            return raw + " - this user key resolves to no entry in user_mapping"
        }
        return NA
    }

    /* The deny-list that decides whether a property value may be printed at all.
     * It matches on the KEY name, because the key is the only thing this report
     * reads before it decides, and reading a value in order to find out whether
     * it may be read would defeat the purpose. */
    static final List<String> SECRET_MARKERS = ["secret", "token", "password", "apikey", "credential"]

    static boolean sensitive(String key) {
        String value = key == null ? "" : key.toLowerCase(Locale.ROOT)
        Iterator<String> markerCursor = SECRET_MARKERS.iterator()
        while (markerCursor.hasNext()) {
            String marker = markerCursor.next()
            if (value.contains(marker)) {
                return true
            }
        }
        return false
    }

    /* "1 grants" is the kind of detail that makes a reader distrust the numbers
     * next to it. */
    /* The space key a property-store namespace refers to, or null when it names
     * no space. The per-space form is the plugin namespace, a colon and the SPACE
     * KEY; the bare form is the space key itself. Both were measured on the
     * instance.
     *
     * This lives here, in the Confluence-free block, because it is a string rule
     * with a trap in it and a string rule with a trap in it has to be tested
     * rather than reviewed. The trap: the obvious implementation is in SQL, as
     * namespace LIKE '%:' || spacekey, and a space key holding an underscore or a
     * percent sign - both legal, and a personal space key is derived from a user
     * key - becomes a LIKE WILDCARD there and starts matching namespaces that
     * belong to other spaces. Taking the text after the last colon has no
     * wildcard in it at all. */
    static String storeSpaceKey(String namespace) {
        String value = text(namespace)
        if (value == null) {
            return null
        }
        int colon = value.lastIndexOf(":")
        if (colon < 0) {
            return value
        }
        return colon + 1 < value.length() ? value.substring(colon + 1) : null
    }

    /* A timestamp read out of a JDBC row arrives as a string already. It is
     * printed as it came rather than reformatted: a parse that fails silently and
     * yields a plausible wrong date is worse than a machine-shaped one that is
     * right. Only the fractional seconds are dropped, because they are noise in a
     * configuration report and their presence differs by database. */
    static String stamp(Object value) {
        String raw = text(value)
        if (raw == null) {
            return NA
        }
        int dot = raw.indexOf('.')
        return dot > 0 ? raw.substring(0, dot) : raw
    }

    /* The first of several getters that answers. A value object read reflectively
     * has no contract, so the caller names the candidates in the order it prefers
     * them and takes the first non-empty answer. */
    static String firstText(Object target, List<String> methods) {
        Iterator<String> methodCursor = methods.iterator()
        while (methodCursor.hasNext()) {
            String method = methodCursor.next()
            String value = text(duck(target, method, null))
            if (value != null) {
                return value
            }
        }
        return null
    }

}

/* =============================================================================
 * The HTTP response, built without naming a JAX-RS namespace
 *
 * The namespace a ScriptRunner script needs follows the ScriptRunner version, not
 * the Confluence version: 10.x and above use jakarta.ws.rs.*, 8.x to 9.x use
 * javax.ws.rs.*. Importing either one would tie this file to one of the two lines.
 * The class is therefore resolved at runtime and the builder chain is driven
 * through the invoker.
 *
 * Keeping that in one class rather than at each of the call sites has a second
 * effect that matters more than the tidiness: the whole thing becomes testable
 * off-instance, because a fake response class is enough to prove the chain is
 * built in the right order with the right arguments.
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
 * Every shape below is templated from the literal <link> body of a shipped
 * web-item, read out of the 827 jars of a running Confluence DC 10.2.14 on
 * 2026-08-27. The descriptor jar, the web-section and the web-item id are named
 * per entry, so each shape can be checked against its own evidence rather than
 * against a memory of what Confluence URLs look like.
 *
 * THERE IS NO PREFIX RULE. Among the 54 space-admin, space-tools and space-export
 * web-items on this instance, the key travels as ?key=, as a path segment
 * (/plugins/servlet/space-tool-backup/<KEY>), and not at all - the audit log is
 * addressed by space ID. Anything derived from "the pattern" rather than from a
 * link body would be a guess, and a guess is what this class exists to avoid.
 *
 * NOT HERE, ON PURPOSE. removespace is the Delete Space screen. The watch and
 * unwatch items carry an XSRF token. No state-changing address is built by this
 * class in any form, and the offline suite asserts that over every builder.
 *
 * A shape that could not be evidenced is not invented. The builder returns null
 * and the caller states the navigation path in words instead.
 * ========================================================================== */

class Dl {

    /* Kept out of the constructor arguments of every builder so the whole class
     * stays a pure function of its inputs and the test suite can drive it without
     * a Confluence instance. */
    String base

    Dl(String baseUrl) {
        this.base = Pc.trimBase(baseUrl)
    }

    /* The shared shape: an action under the context path with the space key in a
     * key parameter. Every web-item that uses it writes exactly
     * ...?key=$htmlUtil.urlEncode($helper.spaceKey), so the encoding is part of
     * the evidenced shape and not an embellishment. */
    private String keyed(String path, String spaceKey) {
        String key = Pc.text(spaceKey)
        if (key == null || base.isEmpty()) {
            return null
        }
        return base + path + "?key=" + Pc.urlQuery(key)
    }

    /* Evidence: CORE com.atlassian.confluence.confluence-10.2.14.jar,
     * section system.space.tools/overview, web-item id "spacedetails",
     * <link>/spaces/viewspacesummary.action?key=$htmlUtil.urlEncode($helper.spaceKey)</link>
     * The same body appears again under id "spacedetails-personal", so the shape
     * covers a personal space without a second builder. */
    String spaceSummary(String spaceKey) {
        return keyed("/spaces/viewspacesummary.action", spaceKey)
    }

    /* Evidence: CORE jar, section system.space.admin/spaceops, web-item id
     * "editspace",
     * <link>/spaces/editspace.action?key=$htmlUtil.urlEncode($helper.spaceKey)</link>
     * This is the edit form for the details above. It changes nothing until the
     * administrator submits it, which is why it is a legitimate destination and
     * removespace, sitting in the same section, is not. */
    String editSpaceDetails(String spaceKey) {
        return keyed("/spaces/editspace.action", spaceKey)
    }

    /* Evidence: CORE jar, section system.space.tools/permissions, web-item id
     * "spacepermissions",
     * <link>/spaces/spacepermissions.action?key=$htmlUtil.urlEncode($helper.spaceKey)</link>
     * The same body is shipped a second time under system.space.admin/security. */
    String spacePermissions(String spaceKey) {
        return keyed("/spaces/spacepermissions.action", spaceKey)
    }

    /* Evidence: com.atlassian.confluence.plugins.confluence-templates jar,
     * section system.space.admin/spaceops, web-item id "space-templates",
     * <link>/pages/templates2/listpagetemplates.action?key=$htmlUtil.urlEncode($helper.spaceKey)</link>
     * Note the templates2 segment: templates1 was a different screen and the 2 is
     * part of the shipped literal, not a version number to be tidied away. */
    String spaceTemplates(String spaceKey) {
        return keyed("/pages/templates2/listpagetemplates.action", spaceKey)
    }

    /* Evidence: CORE jar, section system.space.tools/lookandfeel, web-item id
     * "choosetheme",
     * <link>/spaces/choosetheme.action?key=$htmlUtil.urlEncode($helper.spaceKey)</link> */
    String spaceTheme(String spaceKey) {
        return keyed("/spaces/choosetheme.action", spaceKey)
    }

    /* Evidence: CORE jar, section system.space.tools/lookandfeel, web-item id
     * "colorscheme",
     * <link>/spaces/lookandfeel.action?key=$htmlUtil.urlEncode($helper.spaceKey)</link>
     * The action is called lookandfeel and the item is called colorscheme. The
     * address follows the shipped link body, not the label above it. */
    String spaceColourScheme(String spaceKey) {
        return keyed("/spaces/lookandfeel.action", spaceKey)
    }

    /* Evidence: CORE jar, section system.space.admin/spaceops, web-item id
     * "editspacelabels",
     * <link>/spaces/editspacelabels.action?key=$htmlUtil.urlEncode($helper.spaceKey)</link>
     * Space categories are labels on the space, which is why the screen that
     * maintains them is called editspacelabels. */
    String spaceCategories(String spaceKey) {
        return keyed("/spaces/editspacelabels.action", spaceKey)
    }

    /* Evidence: com.atlassian.audit.atlassian-audit-plugin-3.1 jar, section
     * system.space.tools/audit-log, web-item id
     * "audit-log.menu-item.space.admin.confluence",
     * <link>/plugins/servlet/audit/resource/Space,$space.id</link>
     *
     * The one shape on this instance that is keyed by the space ID rather than by
     * the space key, and the reason this class templates each shape from its own
     * link body. The comma is part of the resource address; it is not a
     * separator this file invented, and it is not URL-encoded in the shipped
     * literal either. */
    String spaceAuditLog(Object spaceId) {
        String id = Pc.text(spaceId)
        if (id == null || base.isEmpty()) {
            return null
        }
        return base + "/plugins/servlet/audit/resource/Space," + Pc.urlPath(id)
    }

    /* ---- the notes that stand in for a link that does not exist ---------- */

    /* Measured, not assumed: there is no archive action and no archive web-item
     * in the core struts configuration or in any bundled descriptor of 10.2.14.
     * Archiving is reached from the space itself, so this node ships without a
     * link and says where to go instead. */
    static String archiveUnavailableNote() {
        return "Space tools > Overview. Archiving a space has no addressable screen on " +
            "Confluence 10.2.14: no archive action and no archive web-item ships in the " +
            "core configuration or in any bundled descriptor, so no link is offered here."
    }

    /* The three property stores have no administration screen at all. That is the
     * point of the section, and it is also why nothing in it can carry a link. */
    static String propertyStoreUnavailableNote() {
        return "No administration screen shows this. The values are written by apps into " +
            "the plugin settings, Bandana and content property stores, and are readable " +
            "only through this report or the database."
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

    /* A value withheld on purpose. Neither absent nor unreadable: the read
     * succeeded and the report is choosing not to print what it found. */
    Nd redacted(String reason) {
        this.state = Pc.REDACTED
        if (Pc.text(reason) != null) {
            this.value = reason
        }
        return this
    }

    /* A cap that was reached says so IN the node, with the number. The probe that
     * preceded this file returned exactly 25 permission rows - its own cap - and
     * said nothing, so the output was indistinguishable from a space with 25
     * grants. A cap nobody can see is a silent lie about the population.
     *
     * Saying "the first N" is only half an announcement. The first N BY WHAT? A
     * reader who does not know the ordering cannot tell whether what was cut is
     * the tail of an alphabet or an arbitrary slice, and cannot go and find it.
     * The landing page announced "the first 2000" of 5038 spaces for exactly that
     * reason - the ordering was by space name and the banner never said so - so
     * both the ordering and the route to what was cut are arguments here rather
     * than something each call site may forget. */
    Nd cappedAt(int cap, String what, String ordering, String reach) {
        this.state = Pc.TRUNCATED
        return note("Only the first " + String.valueOf(cap) + " " + what + " are listed, ordered by " +
            ordering + ". This is this report's own cap, not the number that exists: the rest was " +
            "not read. " + reach)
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

    String confluenceVersion

    String spaceKey
    String spaceName
    String spaceId
    String spaceType

    String subjectKey() {
        return spaceKey
    }

    String subjectName() {
        return spaceName
    }

    private void putProductVersion(Map<String, Object> instance) {
        instance.put("confluenceVersion", confluenceVersion)
    }

    private Map<String, Object> subjectMap() {
        Map<String, Object> space = new LinkedHashMap<String, Object>()
        space.put("key", spaceKey)
        space.put("name", spaceName)
        space.put("id", spaceId)
        space.put("type", spaceType)
        return space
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
            if (Pc.text(path) != null) {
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

    /* The values flag is the one report parameter the export has to know: a run
     * that was not allowed to read a property value and a space whose properties
     * are empty produce the same tree. It is read back out of the active
     * parameters rather than passed separately, so it can never disagree with
     * what the toolbar above shows. */
    private static String exportCardFor(Report report, Map<String, Object> activeParams) {
        return exportCard(report, activeParams != null && activeParams.get("values") != null)
    }

    private static String productVersion(Report report) {
        return "<div><strong>Confluence</strong> " + Pc.html(Pc.orNa(report.confluenceVersion)) + "</div>"
    }

    /* There is no button that turns values ON either: the same click that pins
     * "everything expanded" would pin app configuration that may contain a
     * secret into a link somebody forwards. A URL typed on purpose still works,
     * and when it is active the way back out of it is here. */
    private static String modeButtons(Map<String, Object> activeParams) {
        if (activeParams.get("values") == null) {
            return ""
        }
        return button(Pc.link(activeParams, [values: null]), "Stop showing property values", true)
    }

    /* A section-level observation sits under the heading rather than in the
     * tree: the schema-coupled label and the measured behaviour of a manager
     * belong to the whole section, and a reader who collapses the tree must
     * still see them. */
    private static String sectionNotes(Nd node) {
        StringBuilder out = new StringBuilder()
        Iterator<String> entryCursor = node.notes.iterator()
        while (entryCursor.hasNext()) {
            String entry = entryCursor.next()
            out.append("<div class=\"section-note\">").append(Pc.html(entry)).append("</div>")
        }
        Iterator<String> diagnosticsEntryCursor = node.diagnostics.iterator()
        while (diagnosticsEntryCursor.hasNext()) {
            String entry = diagnosticsEntryCursor.next()
            out.append("<div class=\"node-diag\">").append(Pc.html(entry)).append("</div>")
        }
        return out.toString()
    }

    /* ---- HTML ----------------------------------------------------------- */

    /* ---- The landing page: an estate sweep, not a picker --------------------
     *
     * Rendered by the same endpoint when no space was named. It used to be a
     * picker that listed the first 2000 of 5038 space names, and a list of names
     * at that scale answers nothing: there is no question an administrator asks
     * that a truncated alphabet of space names is the answer to.
     *
     * So the landing page answers a question first. One row per space, ALL of
     * them, carrying the facts an administrator triages on, and every key still
     * links into the per-space report - it is still a picker, it just earns the
     * click by saying which spaces are worth the click.
     *
     * Filtering and sorting happen in the BROWSER over the rows already
     * delivered. No control on this page issues a request. That keeps the page a
     * self-contained artifact: it can be saved, mailed and opened later and it
     * still filters and sorts, which a server-side filter would not survive.
     *
     * What that costs, measured rather than assumed: 5038 rows render in 244 ms
     * into 3.1 MiB of HTML. That is a heavy page and it is the deliberate trade.
     * A lighter page would have to leave rows out, and leaving rows out is the
     * exact complaint that produced this one. The number is recorded here so the
     * next person weighing it up is weighing a measurement. */

    /* The columns, declared once. The header, the body and the sort all read this
     * list, so a column cannot exist in one of the three and be missing from the
     * other two. Each entry is id, heading, whether it sorts as a number, and the
     * one-line explanation shown under the table.
     *
     * Every column is a STORED fact. Nothing Confluence computes is here: no
     * effective permission with its group expansion, no resolved theme. A row
     * says "worth looking at here", never "here is the verdict". */
    static final List<List<String>> SWEEP_COLUMNS = [
        ["key", "Key", "text", "The space key. Links into the full configuration report for that space."],
        ["name", "Name", "text", "The space name as stored in SPACES."],
        ["type", "Type", "text", "Global or personal. A personal space is created per user and its key is derived from the user key."],
        ["status", "Status", "text", "Current or archived, as stored. Archived spaces stay fully configured and are easy to overlook."],
        ["grants", "Grants", "number", "How many explicit permission rows this space carries. Zero means the space permission defaults apply, which is a global setting and not part of this space."],
        ["anon", "Anonymous", "number", "Grants whose subject is neither a group, nor a user, nor the all-users subject. That is the anonymous subject, and it is a real grant rather than an unreadable one."],
        ["admins", "Administrators", "number", "SETSPACEPERMISSIONS grants. A space with none can have its permissions changed only by a Confluence administrator."],
        ["appconfig", "App configuration", "number", "Which of the two enumerable key-value stores hold an entry keyed to this space. Not a judgement about which app: this report does not interpret the keys."],
        ["categories", "Categories", "number", "Labels in the team namespace on the space description, which is what a space category is."],
        ["stylesheet", "Stylesheet", "number", "Whether a custom stylesheet is stored for this space. The instance-wide sheet is not counted here."],
    ]

    static String estate(Report shell, Map<String, Object> sweep, String selfPath) {
        List<Map<String, String>> rows = (List<Map<String, String>>) sweep.get("rows")
        Map<String, String> columnFailures = (Map<String, String>) sweep.get("columnFailures")
        String failure = Pc.text(sweep.get("failure"))
        StringBuilder out = new StringBuilder()
        out.append("<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n<meta charset=\"UTF-8\">\n")
        out.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n")
        out.append("<title>Space configuration</title>\n").append(style())
        out.append("</head>\n<body>\n<div class=\"page\">\n")
        out.append("<div class=\"page-header\"><div>")
        out.append("<h1 class=\"page-title\">Space configuration</h1>")
        out.append("<div class=\"page-subtitle\">Every space on this instance, with the stored facts ")
        out.append("an administrator triages on. Filter and sort here, then open a space for the full ")
        out.append("report: what this table shows is what is STORED, and the expanded configuration ")
        out.append("of one space is a click away on its key.</div>")
        out.append("</div></div>\n")
        out.append(instanceCard(shell))

        if (failure != null) {
            /* The whole sweep failed. An empty table here would read as an
             * instance without spaces, which is the one thing it must never be
             * mistaken for. */
            out.append("<div class=\"diag diag-warn\"><strong>The estate could not be read.</strong> ")
            out.append(Pc.html(failure))
            out.append(" No row below is missing: none was read at all.</div>\n")
        } else {
            out.append(estateSummary(rows, columnFailures))
        }
        if (Boolean.TRUE.equals(sweep.get("truncated"))) {
            /* A cut announces the ORDER it cut by and the route to what it cut.
             * The banner this replaced said "the first 2000" and left the reader
             * to guess; it was by space name, and nothing on the page said so. */
            out.append("<div class=\"diag diag-warn\"><strong>This sweep is not complete.</strong> ")
            out.append("It carries the first ").append(String.valueOf(rows.size()))
            out.append(" spaces ordered by ").append(Pc.html(Pc.orNa(sweep.get("order"))))
            out.append(", which is this report's own cap and not the number that exists. ")
            out.append("A space past the cut is reached by putting its key in the space parameter ")
            out.append("of this URL, which reads that space directly and does not depend on this ")
            out.append("list at all.</div>\n")
        }
        Iterator<Map.Entry<String, String>> entryCursor = columnFailures.entrySet().iterator()
        while (entryCursor.hasNext()) {
            Map.Entry<String, String> entry = entryCursor.next()
            out.append("<div class=\"diag diag-warn\"><strong>The ")
            out.append(Pc.html(columnHeading(entry.getKey())))
            out.append(" column could not be read.</strong> ").append(Pc.html(entry.getValue()))
            out.append(" Every cell in that column is marked unreadable rather than shown as zero.")
            out.append("</div>\n")
        }
        if (!shell.globalDiagnostics.isEmpty()) {
            out.append("<div class=\"diag diag-warn\"><strong>Some reads were suppressed.</strong><ul>")
            Iterator<String> globalDiagnosticsEntryCursor = shell.globalDiagnostics.iterator()
            while (globalDiagnosticsEntryCursor.hasNext()) {
                String entry = globalDiagnosticsEntryCursor.next()
                out.append("<li>").append(Pc.html(entry)).append("</li>")
            }
            out.append("</ul></div>\n")
        }
        /* A sweep that failed renders NO table. An empty one under the banner
         * would still carry its count line, and "no match out of 0 spaces" is a
         * statement about a population that was never read. */
        if (failure == null) {
            out.append(estateTable(rows, columnFailures, selfPath))
            if (!rows.isEmpty()) {
                out.append(bulkExportCard())
            }
        }
        out.append(footer(shell))
        out.append("</div>\n").append(estateScript()).append("</body>\n</html>\n")
        return out.toString()
    }

    /* The bulk export: the same space and parent stages as the single export on the
     * report page, then one write per selected space, one after the other. Each
     * write is the single export's own request with the single export's default
     * title, so nothing here can write a page the single export would not. */
    static String bulkExportCard() {
        String actions = """            <div class="export-note">
                Each selected space is written as its own page, titled the way the single export
                suggests it: <strong>${Pc.html(Cx.DEFAULT_TITLE_PREFIX)}KEY</strong>. A page with that title
                is updated and its remarks are kept; otherwise it is created. The spaces are exported one
                after the other, never in parallel, because every export updates the same overview table.
                Keep this tab open until the run has finished.
            </div>
            <label class="export-note"><input id="bulkMinimal" type="checkbox" onchange="exportTargetChanged()">
                <strong>Minimal report</strong>: write no page per space, only one row per selected space into the minimal
                table on the overview page, in one save. The generated columns are rewritten; every other column of
                that table (topics, Themengebiete) is kept.
            </label>
            <div class="export-grid">
                <button id="bulkRun" class="button" type="button" disabled onclick="startBulk()">Export selected (0)</button>
                <button id="bulkStop" class="button hidden" type="button" onclick="stopBulk()">Stop after the current space</button>
                <button id="bulkRetry" class="button hidden" type="button" onclick="retryBulk()">Retry failed</button>
                <button id="exportRebuild" class="button" type="button" disabled onclick="rebuildOverview()">Rebuild overview rows</button>
            </div>
"""
        return """<div class="export-card">
    <div class="export-title">Export selected spaces to Confluence pages</div>
    <div class="export-note">
        Writes one page of this instance per selected space, exactly as the export on a space's report
        does. The <strong>Remark</strong> column of an existing page is read back and carried over; if
        that read fails, that space is not written. A page that does not carry this export's marker is
        never overwritten. The selected parent keeps the overview table, one row per space. Nothing is
        read until the button below is pressed, and nothing is sent anywhere outside this instance.
    </div>
    <div class="export-grid">
        <button id="exportOpen" class="button" type="button" onclick="openExport()">Choose the target space</button>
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

    static String columnHeading(String id) {
        Iterator<List<String>> columnCursor = SWEEP_COLUMNS.iterator()
        while (columnCursor.hasNext()) {
            List<String> column = columnCursor.next()
            if (column.get(0).equals(id)) {
                return column.get(1)
            }
        }
        return id
    }

    /* The counts above the table. Each one is the number of ROWS DELIVERED that
     * match, never an estimate: this page holds every row it counted.
     *
     * A count whose column could not be read is not printed as zero. It is
     * printed as unreadable, because "no space has this" and "this was not
     * measured" are different sentences and only one of them is true. */
    static String estateSummary(List<Map<String, String>> rows, Map<String, String> columnFailures) {
        int personal = 0
        int archived = 0
        int noGrants = 0
        int anonymous = 0
        int noAdmin = 0
        int noAdminWithGrants = 0
        int appConfig = 0
        int categories = 0
        int stylesheets = 0
        Iterator<Map<String, String>> rowCursor = rows.iterator()
        while (rowCursor.hasNext()) {
            Map<String, String> row = rowCursor.next()
            if ("personal".equalsIgnoreCase(Pc.text(row.get("type")))) {
                personal++
            }
            if ("ARCHIVED".equalsIgnoreCase(Pc.text(row.get("status")))) {
                archived++
            }
            if (asCount(row.get("grants")) == 0) {
                noGrants++
            }
            if (asCount(row.get("anon")) > 0) {
                anonymous++
            }
            if (asCount(row.get("admins")) == 0) {
                noAdmin++
                if (asCount(row.get("grants")) > 0) {
                    noAdminWithGrants++
                }
            }
            if (asCount(row.get("appconfigCount")) > 0) {
                appConfig++
            }
            if (asCount(row.get("categories")) > 0) {
                categories++
            }
            if (asCount(row.get("stylesheet")) > 0) {
                stylesheets++
            }
        }
        StringBuilder out = new StringBuilder()
        out.append("<div class=\"summary-grid\">")
        out.append(summaryTile(String.valueOf(rows.size()), "spaces, every one of them below", null))
        out.append(summaryTile(String.valueOf(personal), "personal", null))
        out.append(summaryTile(String.valueOf(archived), "archived", null))
        out.append(summaryTile(String.valueOf(noGrants), "with no explicit grants", null))
        out.append(summaryTile(String.valueOf(anonymous), "granting anonymous access", null))
        /* Two numbers rather than one, because they answer different questions. A
         * space with no grants AT ALL has no administrator either, but it is a
         * space running on the defaults; a space that has grants and still no
         * SETSPACEPERMISSIONS row is a space somebody configured and left without
         * an owner. Reporting only the total would hide the second inside the
         * first, and the second is the one worth looking at. */
        out.append(summaryTile(String.valueOf(noAdmin), "with no space administrator", null))
        out.append(summaryTile(String.valueOf(noAdminWithGrants),
            "of those have grants but no administrator", null))
        out.append(summaryTile(String.valueOf(appConfig), "carrying app configuration",
            columnFailures.get("appconfig")))
        out.append(summaryTile(String.valueOf(categories), "with space categories",
            columnFailures.get("categories")))
        out.append(summaryTile(String.valueOf(stylesheets), "with a custom stylesheet",
            columnFailures.get("stylesheet")))
        out.append("</div>\n")
        return out.toString()
    }

    private static String summaryTile(String value, String label, String failure) {
        StringBuilder out = new StringBuilder()
        out.append("<div class=\"summary-card\"><div class=\"summary-value\">")
        if (failure == null) {
            out.append(Pc.html(value))
        } else {
            out.append("<span class=\"state state-unreadable\">").append(Pc.html(Pc.UNREADABLE))
            out.append("</span>")
        }
        out.append("</div><div class=\"summary-label\">").append(Pc.html(label))
        out.append("</div></div>")
        return out.toString()
    }

    /* A stored count as a number. A value that is not a number is not silently
     * turned into a zero: it comes back as -1 so a caller can tell it apart from a
     * measured none. */
    static int asCount(Object value) {
        String text = Pc.text(value)
        if (text == null) {
            return -1
        }
        try {
            return Integer.parseInt(text.trim())
        } catch (NumberFormatException ignored) {
            return -1
        }
    }

    /* The named views. Each one is a question an administrator actually arrives
     * with, and each is a filter over the rows already on the page rather than a
     * different query. The token is what the row carries in data-flags. */
    static final List<List<String>> SWEEP_VIEWS = [
        ["", "Every space"],
        ["anon", "Granting anonymous access"],
        ["nogrants", "With no explicit grants"],
        ["noadmin", "With no space administrator"],
        ["orphan", "With grants but no administrator"],
        ["app", "Carrying app configuration"],
        ["categories", "With space categories"],
        ["css", "With a custom stylesheet"],
        ["archived", "Archived"],
        ["personal", "Personal"],
    ]

    static String estateTable(List<Map<String, String>> rows, Map<String, String> columnFailures,
                              String selfPath) {
        StringBuilder out = new StringBuilder()
        out.append("<div class=\"export-card\">")
        out.append("<div class=\"export-title\">The estate</div>")
        out.append("<div class=\"export-grid\">")
        out.append("<label class=\"export-field\">Search by key or name")
        out.append("<input id=\"estateQuery\" class=\"wide\" type=\"search\" autocomplete=\"off\" ")
        out.append("placeholder=\"Type a space key or part of a name...\" ")
        out.append("oninput=\"filterEstate()\" onkeydown=\"openFirstSpace(event)\"></label>")
        out.append("<label class=\"export-field\">Show")
        out.append("<select id=\"estateView\" onchange=\"filterEstate()\">")
        Iterator<List<String>> viewCursor = SWEEP_VIEWS.iterator()
        while (viewCursor.hasNext()) {
            List<String> view = viewCursor.next()
            out.append("<option value=\"").append(Pc.html(view.get(0))).append("\">")
            out.append(Pc.html(view.get(1))).append("</option>")
        }
        out.append("</select></label>")
        out.append("<div class=\"export-chosen\" id=\"estateCount\">")
        out.append(Pc.html(estateCountLine(rows.size(), rows.size())))
        out.append("</div></div>")

        /* The selection feeds the bulk export below the table. Selecting is all the
         * checkboxes do: nothing is read or written until that export is started. */
        out.append("<div class=\"bulk-select\">")
        out.append("<button class=\"button\" type=\"button\" onclick=\"selectShown('all')\">Select all shown</button>")
        out.append("<button class=\"button\" type=\"button\" onclick=\"selectShown('new')\">")
        out.append("Select shown, not yet exported</button>")
        out.append("<button class=\"button\" type=\"button\" onclick=\"selectShown('none')\">Clear selection</button>")
        out.append("<span class=\"bulk-count\" id=\"bulkCount\">0 selected</span>")
        int logged = 0
        int selectable = 0
        Iterator<Map<String, String>> rowCursor = rows.iterator()
        while (rowCursor.hasNext()) {
            Map<String, String> row = rowCursor.next()
            if (Pc.text(row.get("key")) != null) {
                selectable++
            }
            if (Pc.text(row.get("logLabel")) != null) {
                logged++
            }
        }
        out.append("<span class=\"bulk-count\" id=\"logNote\">")
        out.append(Pc.html(String.valueOf(logged) + " of " + String.valueOf(selectable) +
            " spaces are in the export log."))
        out.append("</span>")
        out.append("<span class=\"bulk-count\" id=\"exportedNote\">")
        out.append("Pick an overview page in the export below to check the spaces against its table.</span>")
        out.append("</div>")

        out.append("<div class=\"view-table estate-scroll\"><table class=\"flat estate\" id=\"estateTable\">")
        out.append("<thead><tr>")
        for (int index = 0; index < SWEEP_COLUMNS.size(); index++) {
            List<String> column = SWEEP_COLUMNS.get(index)
            out.append("<th class=\"col-").append(Pc.html(column.get(0)))
            out.append(" sortable\" onclick=\"sortEstate(").append(String.valueOf(index))
            out.append(")\" title=\"Sort by ").append(Pc.html(column.get(1)))
            out.append("\">").append(Pc.html(column.get(1))).append("</th>")
        }
        out.append("</tr></thead>\n<tbody id=\"estateBody\">")
        Iterator<Map<String, String>> remainingRowCursor = rows.iterator()
        while (remainingRowCursor.hasNext()) {
            Map<String, String> row = remainingRowCursor.next()
            out.append(estateRow(row, columnFailures, selfPath))
        }
        out.append("</tbody></table></div>")
        out.append("<div id=\"estateEmpty\" class=\"export-empty hidden\">No space matches that filter.</div>")

        out.append("<div class=\"export-note\"><strong>What the columns are.</strong><ul>")
        Iterator<List<String>> columnCursor = SWEEP_COLUMNS.iterator()
        while (columnCursor.hasNext()) {
            List<String> column = columnCursor.next()
            out.append("<li><strong>").append(Pc.html(column.get(1))).append("</strong> ")
            out.append(Pc.html(column.get(3))).append("</li>")
        }
        out.append("</ul>")
        out.append("Every value here is READ FROM STORAGE. Nothing Confluence computes is on this ")
        out.append("page: an effective permission with its groups expanded, or a theme resolved ")
        out.append("through its inheritance, is answered by the per-space report and not guessed at ")
        out.append("here. No content is counted, no search is run and no query leaves this page: ")
        out.append("filtering and sorting work on the rows already delivered. The bulk export below ")
        out.append("reads and writes only once its own button is pressed.</div>")
        out.append("</div>\n")
        return out.toString()
    }

    private static String estateRow(Map<String, String> row, Map<String, String> columnFailures,
                                    String selfPath) {
        String key = Pc.text(row.get("key"))
        String name = Pc.text(row.get("name"))
        boolean personal = "personal".equalsIgnoreCase(Pc.text(row.get("type")))
        boolean archived = "ARCHIVED".equalsIgnoreCase(Pc.text(row.get("status")))
        int grants = asCount(row.get("grants"))
        int anon = asCount(row.get("anon"))
        int admins = asCount(row.get("admins"))

        /* The flags a filter matches on. They are computed once here rather than
         * re-derived in the browser, so the page and the script can never disagree
         * about what counts as a space with no administrator. */
        List<String> flags = new ArrayList<String>()
        if (anon > 0) {
            flags.add("anon")
        }
        if (grants == 0) {
            flags.add("nogrants")
        }
        if (admins == 0) {
            flags.add("noadmin")
            if (grants > 0) {
                flags.add("orphan")
            }
        }
        if (asCount(row.get("appconfigCount")) > 0) {
            flags.add("app")
        }
        if (asCount(row.get("categories")) > 0) {
            flags.add("categories")
        }
        if (asCount(row.get("stylesheet")) > 0) {
            flags.add("css")
        }
        if (archived) {
            flags.add("archived")
        }
        if (personal) {
            flags.add("personal")
        }

        String logLabel = Pc.text(row.get("logLabel"))
        StringBuilder out = new StringBuilder()
        out.append("<tr").append(logLabel == null ? "" : " class=\"is-logged\"").append(" data-find=\"")
        out.append(Pc.html((Pc.orNa(key) + " " + Pc.orNa(name)).toLowerCase(Locale.ROOT)))
        out.append("\" data-flags=\"").append(Pc.html(flags.join(" "))).append("\"")
        /* A space whose key could not be read cannot be exported: the export names
         * the space by its key. Its row has no checkbox and no title. The title is the
         * one the single export suggests, computed here by the same Cx.title, so a bulk
         * export writes to exactly the page a single export of the space would update. */
        if (key != null) {
            out.append(" data-key=\"").append(Pc.html(key))
            out.append("\" data-title=\"").append(Pc.html(Cx.title(key))).append("\"")
        }
        out.append(">")

        out.append("<td class=\"col-key mono\">")
        if (key == null) {
            out.append("<span class=\"state state-unreadable\">").append(Pc.html(Pc.UNREADABLE))
            out.append("</span>")
        } else {
            out.append("<input type=\"checkbox\" class=\"bulk-pick\" onchange=\"selectionChanged()\" aria-label=\"Select ")
            out.append(Pc.html(key)).append("\">")
            out.append("<a class=\"node-link\" href=\"").append(Pc.html(selfPath))
            out.append("?space=").append(Pc.html(Pc.urlQuery(key))).append("\">")
            out.append(Pc.html(key)).append("</a>")
            out.append("<span class=\"key-marks\">")
            out.append(logMark(logLabel, Pc.text(row.get("logDetail"))))
            out.append("<span class=\"bulk-mark hidden\" title=\"The picked overview table holds a row for this space.\">in overview</span>")
            out.append("</span>")
        }
        out.append("</td>")

        out.append("<td class=\"col-name\">").append(Pc.html(Pc.orNa(name))).append("</td>")
        out.append("<td class=\"col-type nowrap\">").append(Pc.html(Pc.spaceType(row.get("type")))).append("</td>")
        out.append("<td class=\"col-status nowrap\">").append(Pc.html(Pc.spaceStatus(row.get("status")))).append("</td>")

        /* Zero explicit grants is a configuration state, not a gap in the read,
         * and it is written out in words for exactly that reason. A bare 0 in a
         * column of numbers reads as "nothing found" to anyone scanning quickly,
         * which is the mistake this whole report exists to prevent. */
        out.append(numberCell("grants", grants, columnFailures,
            grants == 0 ? "none, defaults apply" : null))
        out.append(numberCell("anon", anon, columnFailures, null))
        out.append(numberCell("admins", admins, columnFailures,
            admins == 0 ? "none" : null))

        out.append("<td class=\"col-appconfig\" data-sort=\"")
        out.append(Pc.html(Pc.orNa(row.get("appconfigCount")))).append("\">")
        if (columnFailures.containsKey("appconfig")) {
            out.append("<span class=\"state state-unreadable\">").append(Pc.html(Pc.UNREADABLE)).append("</span>")
        } else {
            String stores = Pc.text(row.get("appconfig"))
            out.append(stores == null
                ? "<span class=\"muted\">none</span>" : Pc.html(stores))
        }
        out.append("</td>")

        out.append(numberCell("categories", asCount(row.get("categories")), columnFailures, null))
        out.append(numberCell("stylesheet", asCount(row.get("stylesheet")), columnFailures,
            asCount(row.get("stylesheet")) > 0 ? "yes" : "no"))
        out.append("</tr>\n")
        return out.toString()
    }

    /* One numeric cell. The data-sort attribute carries the number so the browser
     * sorts on the value rather than on whatever words the cell shows, and a
     * column whose source statement failed shows UNREADABLE rather than the zero
     * it would otherwise be indistinguishable from. */
    private static String numberCell(String id, int value, Map<String, String> columnFailures,
                                     String words) {
        StringBuilder out = new StringBuilder()
        out.append("<td class=\"col-").append(Pc.html(id)).append(" num\" data-sort=\"")
        /* Two ways to be unreadable, and they render the same: the statement that
         * feeds this column failed, or it succeeded and this one value did not
         * parse as a number. Neither of them is a zero. */
        boolean unreadable = columnFailures.containsKey(id) || value < 0
        out.append(String.valueOf(unreadable ? -1 : value)).append("\">")
        if (unreadable) {
            out.append("<span class=\"state state-unreadable\">").append(Pc.html(Pc.UNREADABLE)).append("</span>")
        } else if (words != null) {
            out.append("<span class=\"muted\">").append(Pc.html(words)).append("</span>")
        } else {
            out.append(String.valueOf(value))
        }
        out.append("</td>")
        return out.toString()
    }

    /* Rendered on the server for the first paint and recomputed in the browser on
     * every keystroke. The two must agree, so the wording lives here and the
     * script below mirrors it; the offline suite checks this one, which is the one
     * a reader without JavaScript ever sees.
     *
     * There is no "showing the first N" tail any more. Every delivered row is on
     * the page and visible, which is the whole point of the sweep: an
     * administrator who cannot see all of them cannot analyse all of them. */
    static String estateCountLine(int matching, int total) {
        if (matching == 0) {
            return "no match out of " + String.valueOf(total) + " spaces"
        }
        if (matching == total) {
            return String.valueOf(total) + " spaces"
        }
        return String.valueOf(matching) + " of " + String.valueOf(total) + " spaces match"
    }

    /* The landing page carries its own script rather than the report's: it has no
     * tree to fold and the report has no table to sort, so shipping either whole
     * would mean two pages sharing code only one of them can use.
     *
     * Everything below runs on the rows already in the page. Nothing here issues
     * a request, which is what lets this page keep working after it has been
     * saved to disk or mailed on. */
    private static String estateScript() {
        return """<script>
var estateSortColumn = -1;
var estateSortAscending = true;

function estateCountLine(matching, total) {
    if (matching === 0) { return 'no match out of ' + total + ' spaces'; }
    if (matching === total) { return total + ' spaces'; }
    return matching + ' of ' + total + ' spaces match';
}

function filterEstate() {
    var query = (document.getElementById('estateQuery').value || '').trim().toLowerCase();
    var view = document.getElementById('estateView').value;
    var rows = document.getElementById('estateBody').rows;
    var matching = 0;
    for (var i = 0; i < rows.length; i++) {
        var hit = query === '' || rows[i].getAttribute('data-find').indexOf(query) >= 0;
        if (hit && view !== '') {
            hit = (' ' + rows[i].getAttribute('data-flags') + ' ').indexOf(' ' + view + ' ') >= 0;
        }
        if (hit) { matching++; }
        rows[i].classList.toggle('hidden', !hit);
    }
    document.getElementById('estateCount').textContent = estateCountLine(matching, rows.length);
    document.getElementById('estateEmpty').classList.toggle('hidden', matching !== 0);
}

/* Sorting reorders the rows already delivered. A column that carries data-sort is
   sorted on that number; every other column is sorted on the text the reader can
   see, so the order on screen is always explainable by what is on screen. */
function sortEstate(column) {
    var body = document.getElementById('estateBody');
    var rows = [];
    for (var i = 0; i < body.rows.length; i++) { rows.push(body.rows[i]); }
    estateSortAscending = estateSortColumn === column ? !estateSortAscending : true;
    estateSortColumn = column;
    var direction = estateSortAscending ? 1 : -1;
    rows.sort(function (left, right) {
        var a = left.cells[column];
        var b = right.cells[column];
        var an = a.getAttribute('data-sort');
        var bn = b.getAttribute('data-sort');
        if (an !== null && bn !== null) {
            return direction * (parseFloat(an) - parseFloat(bn));
        }
        return direction * a.textContent.trim().localeCompare(b.textContent.trim());
    });
    for (var j = 0; j < rows.length; j++) { body.appendChild(rows[j]); }
    var headers = document.getElementById('estateTable').tHead.rows[0].cells;
    for (var k = 0; k < headers.length; k++) {
        headers[k].classList.remove('sort-asc', 'sort-desc');
    }
    headers[column].classList.add(estateSortAscending ? 'sort-asc' : 'sort-desc');
}

/* Enter opens the first space still visible. Typing a key you already know should
   not need the mouse for the last step. */
function openFirstSpace(event) {
    if (event.key !== 'Enter') { return; }
    event.preventDefault();
    var rows = document.getElementById('estateBody').rows;
    for (var i = 0; i < rows.length; i++) {
        if (!rows[i].classList.contains('hidden')) {
            var link = rows[i].querySelector('a');
            if (link) { window.location.href = link.getAttribute('href'); }
            return;
        }
    }
}

""" + exportStageScript() + """
/* ---- Bulk export ---------------------------------------------------------
   One write per selected space, strictly one after the other: every write also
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
/* A landing page opened with values=true exports what the single export of such a
   report would: the property values, not only their keys. */
var bulkValues = new URLSearchParams(window.location.search).get('values') === 'true';

function bulkRows() { return document.querySelectorAll('#estateBody tr[data-key]'); }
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
   else: a space is marked when that table holds a row for its default title.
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
        el('exportedNote').textContent = 'Pick an overview page in the export below to check the spaces against its table.';
    }
    selectionChanged();
}
function loadExported(parentId, spaceKey) {
    var seq = exportedSeq;
    el('exportedNote').textContent = 'Reading the overview on page ' + parentId + '...';
    exportPost({ action: 'exported', mode: minimalOn() ? 'minimal' : 'full', spaceKey: spaceKey, parentPageId: parentId }).then(function (result) {
        if (seq !== exportedSeq) { return; }
        var body = result.body || {};
        if (!result.ok || body.ok !== true) {
            el('exportedNote').textContent = 'Already exported spaces are NOT marked: ' +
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
        el('exportedNote').textContent = marked + ' of ' + bulkRows().length + ' spaces already have a row in the overview "' +
            (body.parentTitle || parentId) + '".';
    }).catch(function (error) {
        if (seq === exportedSeq) { el('exportedNote').textContent = 'Already exported spaces are NOT marked: ' + error; }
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
    el('logNote').textContent = logged + ' of ' + rows.length + ' spaces are in the export log.';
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
/* The minimal report: one request, one save of the overview page, for every selected space. */
function runMinimal(items) {
    var parentId = el('exportParent').value.trim();
    var parentTitle = parentId ? '' : el('exportParentQuery').value.trim();
    if (!parentId && !parentTitle) { say('bad', 'Pick the overview page, or type the title of a new one: the minimal report writes only that page.'); return; }
    if (!window.confirm('Write ' + items.length + ' space(s) into the minimal table on "' + el('exportParentQuery').value.trim() +
            '" in space ' + el('exportSpace').value + '? The overview page is saved once; no other page is written.')) { return; }
    var keys = [];
    for (var i = 0; i < items.length; i++) { keys.push(items[i].key); }
    bulkItems = items;
    lockTarget(true);
    selectionChanged();
    say('muted', 'Writing ' + keys.length + ' row(s) into the minimal table...');
    exportPost({ action: 'minimal', spaceKey: el('exportSpace').value, parentPageId: parentId, parentTitle: parentTitle, keys: keys }).then(function (result) {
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
    if (items.length === 0) { say('bad', 'Select at least one space first.'); return; }
    if (!spaceKey) { say('bad', 'Select a space first.'); return; }
    if (minimalOn()) { runMinimal(items); return; }
    var parentId = el('exportParent').value.trim();
    var parentTitle = el('exportParentQuery').value.trim();
    var where = parentId ? 'under the page "' + parentTitle + '" (id ' + parentId + ')'
        : (parentTitle ? 'under the page "' + parentTitle + '", created if it does not exist yet'
            : 'at the top level of the space, without an overview');
    if (!window.confirm('Export ' + items.length + ' space(s) to space ' + spaceKey + ', ' + where +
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
    say('muted', 'Exporting ' + items.length + ' space(s). Keep this tab open.');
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
    var reportUrl = window.location.pathname + '?space=' + encodeURIComponent(item.key) + '&format=json' + (bulkValues ? '&values=true' : '');
    return fetch(reportUrl, { credentials: 'same-origin', headers: { 'Accept': 'application/json' } }).then(function (response) {
        if (!response.ok) { throw new Error('HTTP ' + response.status); }
        return response.json();
    }).then(function (payload) {
        payload.options = { values: bulkValues };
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
    var text = (stopped ? 'Stopped after ' + reached + ' of ' + items.length + ' space(s); the rest was not touched. '
        : 'Finished ' + items.length + ' space(s). ') + tallyText(tally);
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
    say('muted', 'Stopping after the current space...');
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
    var ids = ['exportSpaceQuery', 'exportParentQuery'];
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
     * reads nothing: the click lists the spaces of this instance, choosing a space
     * opens the parent search, and only then can a page be written. Each stage is
     * one POST to this same endpoint, and none of them leaves this instance -
     * there is no cross-instance path in this file.
     *
     * withValues is passed in rather than read out of the payload. A run that was
     * not allowed to read a property value and a space whose properties are empty
     * produce the same tree, and the export gate has to tell those two apart. */
    /* What the export log says about this space, above the export form. */
    static String lastExportLine(Report report) {
        if (report.lastExport != null) {
            return "Last export: " + ExportLog.detail(report.lastExport)
        }
        if (report.lastExportProblem != null) {
            return "The export log could not be read, so an earlier export is not shown: " + report.lastExportProblem
        }
        return "This space is not in the export log of this instance yet."
    }

    static String exportCard(Report report, boolean withValues) {
        String lastLine = Pc.html(lastExportLine(report))
        Map<String, Object> model = report.toMap()
        Map<String, Object> options = new LinkedHashMap<String, Object>()
        options.put("values", Boolean.valueOf(withValues))
        model.put("options", options)
        String payload = Pc.html(JsonOutput.toJson(model))
        String defaultTitle = Pc.html(Cx.title(report.spaceKey))
        String actions = """            <label class="export-note"><input id="exportMinimal" type="checkbox" onchange="exportModeChanged()">
                <strong>Minimal report</strong>: write no page, only this space's row into the minimal table on the
                selected overview page. The generated columns are rewritten; every other column of that table
                (topics, Themengebiete) is kept.
            </label>
            <div class="export-grid">
                <label class="export-field">Page title
                    <input id="exportTitle" class="wide" type="text" value="${defaultTitle}">
                </label>
                <button id="exportRun" class="button" type="button" onclick="exportToPage()">Generate the page</button>
                <button id="exportRebuild" class="button" type="button" disabled onclick="rebuildOverview()">Rebuild overview rows</button>
            </div>
"""
        return """<div class="export-card">
    <div class="export-title">Export to a Confluence page</div>
    <div class="export-note">
        Writes this configuration report into a page of this instance and updates that same page on
        every later run. The <strong>Remark</strong> column stays untouched: it is read back from the
        existing page and carried over verbatim. If that read fails, nothing is written at all. A remark
        whose configuration item has disappeared is kept in a second table rather than dropped. A page
        that does not carry this export's marker is never overwritten. Nothing is read until the button
        below is pressed, and nothing is sent anywhere outside this instance.
        The selected parent keeps an overview table: an existing export name updates its row,
        and a new export adds a row with section links. Without a parent, only the detail page is written.
    </div>
    <div class="export-note" id="exportLastLine">${lastLine}</div>
    <div class="export-grid">
        <button id="exportOpen" class="button" type="button" onclick="openExport()">Export to a page</button>
    </div>
${exportSettings(actions)}    <div id="exportStatus" class="export-status muted">Not written yet.</div>
    <input id="exportPayload" type="hidden" value="${payload}">
    <input id="exportSpace" type="hidden" value="">
    <input id="exportParent" type="hidden" value="">
</div>
"""
    }

    /* The space and parent stages of the export form. The report page and the
     * space list show the same stages; only the row of buttons at the end differs,
     * so it is passed in. */
    static String exportSettings(String actions) {
        return """    <div id="exportSettings" class="export-settings hidden">
        <div id="exportSpaceStage">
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
.section { background: var(--surface); border: 1px solid var(--border); border-radius: 6px;
    padding: 14px 18px 16px; margin-bottom: 16px; box-shadow: var(--shadow); }
.section-head { display: flex; align-items: baseline; gap: 12px; }
.section-title { margin: 0; font-size: 16px; font-weight: 600; }
.section-value { color: var(--text-subtle); font-size: 13px; margin-top: 2px; }
/* A section-level observation sits under the heading rather than in the tree.
   The schema-coupled label and the measured behaviour of a manager belong to the
   whole section, and a reader who collapses the tree must still see them. */
.section-note { color: var(--text-subtle); font-size: 12px; margin-top: 6px;
    background: var(--surface-subtle); border: 1px solid var(--border-subtle);
    border-radius: 4px; padding: 4px 8px; }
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
/* Withheld is its own colour because it is its own state. Sharing the grey of
   "not configured" would tell the reader the app stores nothing there, which is
   the opposite of what a redaction means. */
.state-redacted { color: var(--blue); }
.tag { font-size: 11px; font-weight: 600; text-transform: uppercase; letter-spacing: .03em;
    color: var(--text-subtle); border: 1px solid var(--border); border-radius: 3px;
    padding: 0 4px; margin-left: 6px; }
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
/* The estate table. It carries one row per space and every one of them is in the
   page, so the height is bounded here and the body scrolls inside it rather than
   pushing the column legend below five thousand rows. The header stays put on the
   way down: table.flat th is already sticky, and it only works inside a scroll
   container, which is what this rule provides. */
.estate-scroll { max-height: 70vh; overflow-y: auto; margin-top: 10px; }
.bulk-select { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; margin-top: 10px; }
.bulk-count { color: var(--text-subtle); font-size: 12px; }
table.estate td.col-key .bulk-pick { width: 15px; height: 15px; margin: 0 6px 0 0; vertical-align: middle; cursor: pointer; }
.key-marks { display: flex; flex-wrap: wrap; gap: 4px; margin: 3px 0 0 21px; }
.key-marks:empty { display: none; }
.bulk-mark, .log-mark { padding: 1px 6px; border-radius: 3px; font-family: -apple-system, BlinkMacSystemFont, "Segoe UI",
    Roboto, sans-serif; font-size: 11px; white-space: nowrap; }
.bulk-mark { border: 1px solid var(--green); color: var(--green); }
.log-mark { border: 1px solid var(--blue); background: var(--blue-soft); color: var(--blue); cursor: help; }
.bulk-progress { margin-top: 10px; max-width: 680px; }
.bulk-track { height: 8px; overflow: hidden; border-radius: 4px; background: var(--border-subtle); }
.bulk-fill { width: 0; height: 100%; background: var(--blue); transition: width .2s; }
.bulk-text { margin-top: 6px; color: var(--text-subtle); font-size: 12px; }
.bulk-results { margin: 8px 0 0; padding-left: 18px; font-size: 12px; }
.bulk-results li.bad { color: var(--red); }
.bulk-results li.warn { color: var(--yellow); }
table.estate td.num { text-align: right; font-variant-numeric: tabular-nums; }
table.estate td.nowrap, table.estate th { white-space: nowrap; }
table.estate td.col-key a { font-family: ui-monospace, SFMono-Regular, "SF Mono", Menlo,
    Consolas, monospace; font-weight: 600; }
table.estate th.sortable { cursor: pointer; user-select: none; }
table.estate th.sortable:hover { color: var(--blue); }
/* The sort direction is shown next to the heading rather than by colour alone,
   so a reader who cannot distinguish the colours can still tell which way the
   column is ordered.
   The two glyphs are GROOVY escapes, never CSS escapes. Groovy reads this string
   first and turns \\u2191 into the character itself, so exactly one glyph reaches
   the stylesheet. A CSS escape would be read by Groovy first, where a backslash
   followed by digits is an OCTAL escape: that mistake put a raw control byte and
   the literal text "B8" on the page once already, and a control byte in this file
   makes every text tool treat it as binary. The rule is still one escaping layer,
   never two - the escape is on the Groovy side because ScriptRunner compiles this
   file with the default charset of the server JVM, and a raw byte above ASCII then
   decodes to whatever that charset happens to be. */
table.estate th.sort-asc::after { content: " \u2191"; }
table.estate th.sort-desc::after { content: " \u2193"; }
.export-note ul { margin: 6px 0 10px; padding-left: 20px; }
.export-note li { margin: 2px 0; }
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
.export-field input.wide { min-width: 320px; }
.export-chosen { align-self: flex-end; padding-bottom: 8px; color: var(--text-subtle); font-size: 12px; }
.export-results { margin-top: 8px; max-width: 680px; }
.export-hit {
    display: block; width: 100%; margin-bottom: 4px; padding: 6px 10px; text-align: left;
    border: 1px solid var(--border); border-radius: 4px; background: var(--surface-subtle);
    color: var(--text); font-size: 13px; cursor: pointer; text-decoration: none;
}
.export-hit:hover { border-color: var(--blue); background: var(--blue-soft); }
.export-empty { color: var(--text-subtle); font-size: 12px; font-style: italic; }
.export-settings { margin-top: 14px; padding-top: 12px; border-top: 1px solid var(--border-subtle); }
.export-stage { margin-top: 10px; padding-top: 10px; border-top: 1px dashed var(--border-subtle); }
.export-status { margin-top: 10px; font-size: 12px; }
.export-status.good { color: var(--green); }
.export-status.warn { color: var(--yellow); }
.export-status.bad { color: var(--red); }
.export-card button.button { height: 34px; }
.export-card button.button[disabled] { opacity: .55; cursor: not-allowed; }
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
       to be excluded by hand: clicking "open in Confluence" must open Confluence,
       not fold the section away underneath the click. */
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

/* The export is staged: nothing above ran a lookup, so every stage below asks the
   POST branch of this same endpoint for exactly what it needs, and no further.
   Three stages, not four: this endpoint writes into its own instance, so there is
   no target to pick and no request ever leaves this Confluence. */
""" + exportStageScript() + """/* Stage 4 of the interaction, stage 3 of the endpoint: the write. */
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
    exportPost({ action: 'minimal', spaceKey: payload.spaceKey, parentPageId: payload.parentPageId,
            parentTitle: payload.parentTitle, keys: [payload.space.key] }).then(function (result) {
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
function exportToPage() {
    var button = el('exportRun');
    function fail(text) { say('bad', text); }
    var payload;
    try { payload = JSON.parse(el('exportPayload').value); }
    catch (error) { fail('Export payload could not be read: ' + error); return; }
    payload.spaceKey = el('exportSpace').value;
    /* Either the id of a page that was picked, or the title that was typed and
       never picked - never both. The server refuses a request that carries two
       parent instructions, so the choice is made here and only here. */
    payload.parentPageId = el('exportParent').value.trim();
    payload.parentTitle = payload.parentPageId ? '' : el('exportParentQuery').value.trim();
    payload.title = el('exportTitle').value.trim();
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
        /* Found and created are reported apart. An administrator who reads "found"
           believes the parent was already there and stops looking for the page this
           run has just made. */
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
            ' (version ' + body.pageVersion + '). Remark read: ' + body.remarkRead +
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

    /* The staged lookups of the export: space and parent. The report page and the
     * space list both use them, so a fix to one stage reaches both pages. The space
     * list reacts when the target moves, through exportTargetChanged; the report
     * page defines no such function. */
    static String exportStageScript() {
        return """var exportSpaceList = [];
var exportPageSeq = 0;
var exportPageTimer = null;

function el(id) { return document.getElementById(id); }
/* Called whenever the space or the overview page changes. Only a page that lists
   several spaces defines exportTargetChanged; on the report page this does nothing. */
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

/* Stage 1. The first lookup of the whole report: the spaces of this instance. */
function openExport() {
    el('exportOpen').disabled = true;
    el('exportSettings').classList.remove('hidden');
    say('muted', 'Reading the spaces of this instance...');
    exportPost({ action: 'spaces' }).then(function (result) {
        var body = result.body || {};
        if (!result.ok || body.ok !== true) {
            el('exportSettings').classList.add('hidden');
            el('exportOpen').disabled = false;
            say('bad', body.error || 'The space list could not be read.');
            return;
        }
        exportSpaceList = body.spaces || [];
        var spaceNote = String(exportSpaceList.length) + ' current space(s). Type at least ' +
            '${Cx.MIN_SEARCH_CHARS} characters to search by name or key.';
        /* A cut announces the ordering it cut by and the route past it. The picker
           this replaced cut 5038 spaces down to 2000 and said nothing at all. */
        if (body.truncated === true) {
            spaceNote = spaceNote + ' This list is NOT complete: it carries the first ' +
                String(body.cap) + ' spaces ordered by ' + String(body.order) +
                ', which is the cap of this tool and not the number that exists. A space past ' +
                'the cut is still reached by putting its key in the space parameter of the report URL.';
        }
        say('muted', spaceNote);
    }).catch(function (error) {
        el('exportSettings').classList.add('hidden');
        el('exportOpen').disabled = false;
        say('bad', 'The space list could not be read: ' + error);
    });
}

/* Stage 2. Search, not a dropdown: only matches are ever put into the page. */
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
    if (shown === 0) { box.appendChild(emptyNote('No current space matches "' + query + '".')); }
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

/* Stage 3. The parent field has no button: typing is what starts the search,
   after a short idle pause rather than on every keystroke. The list that comes
   back STAYS until an entry is picked or the field falls below the minimum - a
   list that disappears while it is being read cannot confirm anything. Out-of-order
   answers are dropped, so a slow answer to an older term never replaces the list
   of the current one. */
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
    exportPost({ action: 'pages', spaceKey: el('exportSpace').value, query: query }).then(function (result) {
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
    exportPost({ action: 'rebuild-overview', spaceKey: el('exportSpace').value, parentPageId: parentId }).then(function (result) {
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
 * The report can be written into a page of this instance and that same page is
 * updated on every later run. Two rules make that safe enough to point at a
 * production space:
 *
 *   A page is only ever updated when it carries the marker below. A page this
 *   export did not create is never rewritten, whatever its title. The marker and
 *   the title prefix differ from the Jira sibling's on purpose: both tools can
 *   write into the same space, and the parser below scans every table on the
 *   page it is about to replace.
 *
 *   The Remark column belongs to the administrator, not to this export. It is
 *   read back from the existing page and carried over verbatim, and if that read
 *   fails for any reason NOTHING is written. A remark that cannot be read is a
 *   remark that must not be overwritten.
 *
 * Each MEMBER of the report - a section - gets a heading of its own and its own
 * table underneath it, which is what the table view of the report does. The
 * member's name is on that heading and nowhere else: a first column reading
 * "Details" on all eleven rows of the Details table is a column that carries no
 * information and takes width on a page people read. Below the heading the tree
 * spreads over one column per level, a container is a column on the rows beneath
 * it rather than a row of its own, and the breadcrumb that used to sit in one Path
 * cell on every row is gone: a repeated ancestor down a COLUMN is what a sort, a
 * filter and a pivot consume, the same repetition inside one text cell was the
 * defect. An empty level cell means the level does not apply to that record, not
 * that something could not be read - the State column says that.
 *
 * THREE LAYOUTS ARE READ, ONE IS WRITTEN, and the identity is the same string in
 * all three. The oldest pages carry a Path column holding the whole breadcrumb.
 * The ones written this morning carry the member as the leading level COLUMN. This
 * build carries it on the heading, so the reader takes that leading segment off
 * the heading and prepends it. Every remark an administrator ever typed is keyed
 * on that identity; one that came out differently would orphan the lot, which is
 * the one outcome this export must never produce.
 *
 * Everything here is a pure function of its input, so the whole export is
 * exercised by the offline suite without a page ever being written.
 * ========================================================================== */

class Cx {

    /* Bumping this string orphans every existing page, which is the point: a page
     * written by an older, differently shaped export is not silently adopted. */
    static final String MARKER = "cfcon-space-config-export/1"

    /* WHICH of the two level layouts the page in front of the reader is in. The
     * two are structurally identical - one column per level, then Value, State,
     * In Confluence, Remark - and differ only in whether the leading level sits in
     * a cell of the row or on the heading above the table. Nothing else in the
     * markup tells them apart, and a guess that came out wrong would orphan every
     * remark on the page, so the writer states it and the reader reads it.
     *
     * It CONTAINS the marker rather than replacing it. Adoption still turns on the
     * marker, so a page written by either older build is still updated and its
     * remarks are still carried over - which is the exact opposite of bumping the
     * marker, and deliberate: a bump would strand every page written so far. */
    static final String LAYOUT_MARKER = MARKER + "/headings"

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
        return "<td>" + (html == null ? "" : html) + "</td>"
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

    private static String pageIntro(boolean valuesRequested) {
        StringBuilder out = new StringBuilder()
        /* What the page carries of the property store is said on the page, not
         * only in the run that produced it. A reader who finds no values has to be
         * able to tell "switched off" from "this space has none". */
        out.append("<p>")
        out.append(valuesRequested
            ? "This run was given values=true, so this page carries space property VALUES. A key whose " +
              "name matches secret, token, password, apikey or credential is withheld even so. Everyone " +
              "who can read this space can read this page."
            : "This run was not given values=true, so no space property value is on this page. The keys " +
              "and their stores are listed, the values are not read.")
        out.append("</p>")

        /* The shape of the table is stated on the page, because a reader who
         * finds a level cell empty has to be able to tell that apart from a read
         * that failed - and because the first thing anyone does with this page is
         * paste it into a spreadsheet. */
        out.append("<p>Each section has a heading of its own and its own table. ")
        out.append("The name on the heading is not repeated in the table below it. ")
        out.append("Every level under it is a column of its own, and a container is not a row: ")
        out.append("its name is the column on the rows below it, so the table sorts, filters ")
        out.append("and pivots. An empty level cell means that level does not apply to the row, ")
        out.append("not that something could not be read - ")
        out.append("the <strong>").append(esc(COL_STATE)).append("</strong> column says that.</p>")
        return out.toString()
    }

    private static List<Map<String, Object>> flattenSection(Map<String, Object> section) {
        List<Map<String, Object>> sectionRows = new ArrayList<Map<String, Object>>()
        flatten(section, new ArrayList<Map<String, Object>>(), "", sectionRows)
        return sectionRows
    }

    /* The heading comes from the section NODE and no longer from the first row
     * of the section: a container contributes no row of its own now.
     *
     * It is also the ONLY place that name appears. The member is no longer a
     * column, so the reader takes the leading segment of every identity in the
     * table below off this string - which is why it is built by memberHeading and
     * taken apart by memberLabelOf rather than by two pieces of string handling
     * that can drift apart.
     *
     * The count is the ROWS this table carries. The table view counts the member
     * and everything under it instead, so the same section can read one higher
     * there; the cut notice under this heading counts rows, and two numbers that
     * disagree on one heading are worse than one number that is only nearly the
     * other view's.
     *
     * NO fallback label here, deliberately. The heading IS the leading segment
     * of every identity in the table under it, and `flatten` builds that same
     * segment with an empty-string fallback. A different fallback on the two
     * sides means a member with no label is written under one key and read back
     * under another, and every remark in it detaches on the next run. An empty
     * label instead yields a heading `memberLabelOf` refuses, so the read fails
     * closed with 409 rather than mis-keying. */
    private static String sectionHeading(Map<String, Object> member) {
        return str(member, "label", "")
    }

    private static String headingText(String heading, String countText) {
        return memberHeading(heading, countText)
    }

    /* The link belongs on the heading, the way the table view puts it there: it
     * is a property of the member, not of any one row. */
    private static String sectionLead(Map<String, Object> member) {
        String memberLink = str(member, "deepLink", null)
        if (memberLink == null) {
            return ""
        }
        return "<p><a href=\"" + esc(memberLink) + "\">open in Confluence</a></p>"
    }

    /* A section that reads the database directly says so on the page, not only
     * in the HTML report. Whoever opens this page months later has to see that
     * the section is coupled to a schema which is not a public API, because that
     * is what explains an UNREADABLE section after an upgrade. */
    private static String sectionNotes(Map<String, Object> member) {
        StringBuilder out = new StringBuilder()
        Iterator<String> noteCursor = textsOf(member, "notes").iterator()
        while (noteCursor.hasNext()) {
            String note = noteCursor.next()
            out.append("<p><em>").append(esc(note)).append("</em></p>")
        }
        return out.toString()
    }

    private static String rowTableFor(List<Map<String, Object>> rows, RemarkRead read, Set<String> used,
                                      ExportOutcome outcome, boolean valuesRequested) {
        return rowTable(rows, read, used, outcome, valuesRequested)
    }

    private static String orphanExplanation() {
        return "but no row above carries the configuration item they belong to. Either that " +
            "item is no longer in the space, or it was a container: a container's name is " +
            "a column now rather than a row of its own, and a section's name is a heading, " +
            "so a remark written on one before this page changed shape has no row left to " +
            "sit on. "
    }

    /* One line, both facts. LAYOUT_MARKER contains MARKER, so a build that looks
     * only for the marker still adopts this page. */
    private static String pageMarker() {
        return LAYOUT_MARKER
    }

    /* The ordinal travels on the LAST level label as well. The reader joins the
     * level cells back into the key, so an ordinal that lived only in the path
     * would produce a page whose rows no longer carry the key their remarks were
     * written under - the same self-inflicted orphaning, one layer down.
     *
     * One row cannot carry it: the one whose only level is the member itself, which
     * a member that could not be read or that holds nothing produces. That label is
     * on the heading, and the heading is shared by every row of the table, so an
     * ordinal put there would move the key of all of them. Reaching that case needs
     * two members with the same label; the sections of this report are a fixed set
     * of distinct names, so it is unreachable today. The consequence if it ever WERE
     * reached is worse than an orphan: both tables would derive the same identity,
     * and a remark on each makes the read find one key twice, which is refused as
     * ambiguous. Every later run then answers 409 and writes nothing - the export
     * bricking itself, which is the exact failure makePathsUnique exists to
     * prevent, reintroduced one layer up. */
    private static void suffixLevels(Map<String, Object> row, String suffix) {
        List<String> levels = textsOf(row, "levels")
        if (!levels.isEmpty()) {
            levels.set(levels.size() - 1, levels.get(levels.size() - 1) + suffix)
            row.put("levels", levels)
        }
    }

    static final String COL_LINK = "In Confluence"

    /* The header a level whose kind says nothing usable gets, and the header a
     * level gets when its nodes do not agree on a kind. Same word the table view
     * uses for the same case. */
    static final String COL_ASPECT = "Aspect"

    /* Between two levels of the identity. It is the separator the old Path column
     * was built with, so joining the level cells of a row reproduces the key a
     * remark was written under. */
    static final String PATH_SEPARATOR = " > "

    /* A level header may not collide with one of this table's own column names:
     * the reader finds the level block by locating Value and Remark, and it tells
     * the two layouts apart by whether a Path column is present. A colliding
     * header would make the row unreadable, so it becomes COL_ASPECT instead.
     * COL_ITEM is not reserved - it is humanKind's own fallback and names no
     * column of this table. */
    static final List<String> RESERVED_HEADERS =
        [COL_PATH, COL_VALUE, COL_STATE, COL_LINK, COL_REMARK]

    static final String DEFAULT_TITLE_PREFIX = "Confluence space configuration - "

    /* How many leading levels of a row the member heading accounts for, and are
     * therefore not columns. It is one because the table view drops exactly one at
     * this point: sectionTable hands subTable the member's CHILDREN, and the
     * member's own name is on the heading it just printed. Mirroring that rule is
     * the whole of this layout; inventing a different number would be a variant of
     * it, not the thing itself.
     *
     * It is also NOT a knob. The reader half is hard-coded to one: `identityOfRow`
     * prepends exactly one lead and `memberLabelOf` recovers exactly one label.
     * Raising this constant would silently shorten every identity by a segment
     * without either of them noticing. Change all three or none. */
    static final int LEAD_LEVELS = 1

    /* Upper bound on the words a title search is built from. Every token becomes
     * one clause of an AND query, and an unbounded clause count is an unbounded
     * query. Beyond this the extra words add nothing: the first few already cut
     * the result set down to what fits on the screen. */
    static final int MAX_TITLE_TOKENS = 8

    static String title(String spaceKey) {
        String key = spaceKey == null ? "" : spaceKey.trim()
        String candidate = DEFAULT_TITLE_PREFIX + (key.isEmpty() ? "unknown space" : key)
        return candidate.length() > MAX_TITLE_CHARS ? candidate.substring(0, MAX_TITLE_CHARS) : candidate
    }

    /* Whole words of a title search, in the order they were typed. Everything
     * that is neither a letter nor a digit separates, which is what a tokenised
     * title field does anyway, and which also means no character with a meaning
     * in the query language can survive into a term. Umlauts and every other
     * non-ASCII letter are letters and are kept. The caller appends the one
     * trailing star it wants; a term can therefore never start with one. */
    static List<String> titleTokens(String query) {
        List<String> tokens = new ArrayList<String>()
        if (query == null) {
            return tokens
        }
        StringBuilder current = new StringBuilder()
        for (int i = 0; i < query.length() && tokens.size() < MAX_TITLE_TOKENS; i++) {
            char character = query.charAt(i)
            if (Character.isLetterOrDigit(character)) {
                current.append(character)
                continue
            }
            if (current.length() > 0) {
                tokens.add(current.toString())
                current.setLength(0)
            }
        }
        // Reaching the token cap clears current before the loop exits.
        if (current.length() > 0) {
            tokens.add(current.toString())
        }
        return tokens
    }

    /* ---- Parent position ---------------------------------------------------- */

    /* The direct parent out of an ancestor chain, kept apart from the case where
     * no chain arrived at all. Ancestors run from the root of the space downwards,
     * so the direct parent is the last entry that names an id.
     *
     * measured=true with a null parentId means the read answered and the page sits
     * at the top level of the space - a real measurement. measured=false means no
     * chain was readable, which measures nothing and must never be read as "the
     * page has no parent".
     *
     * It takes the ids rather than the pages, so the rule stays free of Confluence
     * types and the offline suite can check it. */
    static Map<String, Object> innermostAncestor(List<String> ancestorIds) {
        Map<String, Object> out = new LinkedHashMap<String, Object>()
        out.put("measured", Boolean.FALSE)
        out.put("parentId", null)
        if (ancestorIds == null) {
            return out
        }
        out.put("measured", Boolean.TRUE)
        for (int i = ancestorIds.size() - 1; i >= 0; i--) {
            String id = ancestorIds.get(i)
            if (id != null && !id.trim().isEmpty()) {
                out.put("parentId", id.trim())
                return out
            }
        }
        return out
    }

    /* Initial body of a parent created by this export. The detail remains on
     * its child page; the overview updater owns its separate managed table. */
    static final String PARENT_BODY = "<p>Container page for the Confluence space configuration export. " +
        "It was created by that export because the chosen parent page did not exist yet. " +
        "The report itself is the child page below; this page maintains the configuration overview table.</p>"

    /* ---- Remark read -------------------------------------------------------- */

    /* ---- The identity a remark is keyed on ---------------------------------- */

    /* One label, in the form it has after a round trip through the page. The
     * writer keys a remark on this and the reader recovers it with plainText, so
     * the two have to normalise whitespace the same way or a label carrying a
     * double space is orphaned on every single run - which is what the old build
     * did, silently. Entities are NOT touched here: the writer holds raw text and
     * esc() plus plainText() already round-trips them. */
    static String normLabel(String value) {
        if (value == null) {
            return ""
        }
        return value.replace("\u00A0", " ").replaceAll("\\s+", " ").trim()
    }

    /* The identity of one record, out of the labels down its chain. The writer
     * builds it from the tree, the reader rebuilds it from the level cells of a
     * row, and both land on the string the old Path column carried for the same
     * item. That is what lets a page written by the old build keep every remark.
     *
     * Trailing empty levels are levels that do not apply to this record and add
     * nothing. A level that is empty with a named level BELOW it is not something
     * this export writes; it is joined as an empty segment rather than dropped,
     * so such a row keys on something that matches no other row instead of
     * quietly colliding with one. */
    static String pathOf(List<String> labels) {
        int last = -1
        for (int i = 0; labels != null && i < labels.size(); i++) {
            if (!normLabel(labels.get(i)).isEmpty()) {
                last = i
            }
        }
        StringBuilder out = new StringBuilder()
        for (int i = 0; i <= last; i++) {
            if (i > 0) {
                out.append(PATH_SEPARATOR)
            }
            out.append(normLabel(labels.get(i)))
        }
        return out.toString()
    }

    /* How many leading columns of a table are level columns, or -1 when the table
     * is not in the level layout at all.
     *
     * The tail is what identifies it: Value, then anything, then Remark, with at
     * least one column in front of Value. Value is taken as the LAST one before
     * Remark, so a level header that happens to read "Value" cannot displace the
     * real column - and RESERVED_HEADERS keeps this export from writing one. */
    static int levelColumnCount(List<String> header) {
        int remarkIndex = headerIndex(header, COL_REMARK)
        if (remarkIndex < 1) {
            return -1
        }
        int valueIndex = -1
        for (int i = 0; i < remarkIndex; i++) {
            if (plainText(header.get(i)).equalsIgnoreCase(COL_VALUE)) {
                valueIndex = i
            }
        }
        return valueIndex < 1 ? -1 : valueIndex
    }

    /* The identity of one row of a level layout, joined back out of its cells.
     *
     * The lead is the leading segment the table's HEADING carries and the row does
     * not. It is null for a page whose rows still hold every level in a cell of
     * their own, which is what the build before this one wrote. Either way the same
     * item comes out as the same string, and that is the whole of the carry-over. */
    static String identityOfRow(List<String> cells, int levelCount, String lead) {
        List<String> labels = new ArrayList<String>()
        if (lead != null) {
            labels.add(lead)
        }
        for (int i = 0; i < levelCount && i < cells.size(); i++) {
            labels.add(plainText(cells.get(i)))
        }
        return pathOf(labels)
    }

    /* The heading of one member, and the label read back out of it. They are one
     * pair on purpose: the writer puts the member's name here INSTEAD of into a
     * column, and the reader takes the leading segment of every identity in the
     * table below from this string. Any drift between the two orphans every remark
     * in that table, so neither is written without the other in view.
     *
     * The detail is always parenthesised and always last, so the label is whatever
     * stands in front of the LAST " (" of a string that ends in ")". Cutting at the
     * first one instead would halve a label carrying a parenthesis of its own. */
    static String memberHeading(String label, String detail) {
        return label + " (" + detail + ")"
    }

    static String memberLabelOf(String heading) {
        if (heading == null) {
            return null
        }
        String value = normLabel(plainText(heading))
        if (!value.endsWith(")")) {
            return null
        }
        int cut = value.lastIndexOf(" (")
        return cut < 1 ? null : value.substring(0, cut)
    }

    /* Every heading this export writes, with the offset it starts at, in document
     * order.
     *
     * The macro NAME is part of the pattern and has to be. The remark seed is a
     * status macro carrying an ac:parameter called "title" of its own, inside a
     * table cell, so a search for the parameter alone would take the last seed of
     * one table for the heading of the next one. Counted on the exported page of
     * ~cfaysal: 113 title parameters, of which 7 are headings and 106 are seeds. */
    static final java.util.regex.Pattern EXPAND_TITLE = java.util.regex.Pattern.compile(
        "(?s)<ac:structured-macro[^>]*ac:name=\"expand\"[^>]*>\\s*" +
        "<ac:parameter[^>]*ac:name=\"title\"[^>]*>(.*?)</ac:parameter>")

    static Map<Integer, String> expandHeadings(String storage) {
        Map<Integer, String> found = new LinkedHashMap<Integer, String>()
        java.util.regex.Matcher matcher = EXPAND_TITLE.matcher(storage)
        while (matcher.find()) {
            found.put(Integer.valueOf(matcher.start()), matcher.group(1))
        }
        return found
    }

    /* The heading a table sits under: the last one that starts after the END of the
     * previous table body and before this one. Collected once and walked, rather
     * than scanned again per table - this page can reach four million characters.
     *
     * The lower bound is what keeps an administrator's own macro out of the job.
     * The seed is defended by matching on the macro NAME, but an expand macro
     * pasted into a Remark cell is an expand with a title like any other: its
     * offset sits inside a table, so without a bound it is a candidate for the
     * heading of every table after it. Every genuine member heading lies between
     * the end of the previous table and the start of its own, so the bound is
     * exact and costs nothing. What it turns into a null was a wrong lead, and a
     * wrong lead orphans every remark in that table without saying so. */
    static String headingAbove(Map<Integer, String> headings, int after, int at) {
        String found = null
        Iterator<Map.Entry<Integer, String>> entryCursor = headings.entrySet().iterator()
        while (entryCursor.hasNext()) {
            Map.Entry<Integer, String> entry = entryCursor.next()
            int offset = entry.getKey().intValue()
            if (offset >= at) {
                break
            }
            if (offset >= after) {
                found = entry.getValue()
            }
        }
        return found
    }

    /* The one write failure that is not a fault of this export or of the page it
     * writes. Confluence refuses to save a page that Synchrony holds a revision for
     * which the database does not have - the same principle as this export's own
     * remark rule, applied one layer down - and the state clears itself the moment
     * somebody opens the page in the editor. It is temporary and recoverable, so it
     * earns the 409 every other fail-closed path here gets rather than a 500 with a
     * class name in it, which tells an administrator nothing they can act on.
     *
     * Measured on the instance: "Unable to save changes to unreconciled page
     * ContentId{id=74973191}", reported as a 500.
     *
     * The type is Confluence-internal and is NOT imported: it is recognised by
     * class NAME down the cause chain, the way this file resolves every such type.
     * The chain is walked because the throw may arrive wrapped, and it is bounded
     * because a self-referencing cause is a hang, not a diagnosis. */
    static final String UNRECONCILED_TYPE = "ExternalChangesException"

    static boolean unreconciled(Throwable error) {
        Throwable at = error
        for (int depth = 0; at != null && depth < 20; depth++) {
            if (UNRECONCILED_TYPE.equals(at.getClass().getSimpleName())) {
                return true
            }
            Throwable next = at.getCause()
            at = next == at ? null : next
        }
        return false
    }

    /* The status and the wording one failed write earns. Both branches live here
     * rather than at the call site, so the mapping can be measured off the instance:
     * the write path itself needs a running Confluence and is therefore the one
     * place an offline suite can never reach. */
    static Map<String, Object> writeRefusal(Throwable error) {
        Map<String, Object> refusal = new LinkedHashMap<String, Object>()
        boolean stale = unreconciled(error)
        refusal.put("status", Integer.valueOf(stale ? 409 : 500))
        refusal.put("message", stale
            ? "The page carries unreconciled collaborative-editing changes: Confluence is holding a " +
              "revision of it that the database does not have, and it refuses to save over that. " +
              "Nothing was written and no remark can be lost. Open the page once in the editor and " +
              "let Confluence reconcile it, then run this export again and it will take the page."
            : "The page could not be written: " + errorDetail(error))
        return refusal
    }

    /* Reads every remark table on the page, not just the first one: the
     * orphaned-remark table is a second table and its notes have to survive as
     * well. Anything unexpected is FAILED, never an empty success. */
    static RemarkRead parseRemarks(String storage) {
        RemarkRead read = new RemarkRead()

        try {
            String refusal = unreadablePage(storage)
            if (refusal != null) {
                return read.fail(refusal)
            }

            /* THREE LAYOUTS, and two questions tell them apart. The Path column
             * below says whether the identity is one cell or a row of level cells.
             * This token says whether the leading level of that row sits in a cell
             * of its own or on the heading above the table - the two layouts are
             * otherwise the same shape.
             *
             * A token is a guess dressed as a fact: lose that one footer paragraph
             * off a heading-layout page and this read does not become uncertain, it
             * becomes confidently wrong - every identity short by its leading
             * segment, every remark off its row, nothing said. So the token is
             * cross-checked against the tables themselves, which carry the answer
             * structurally: the layout before this one repeats the member's own
             * label down the first level column of every table, and this one never
             * does. The check does not overrule the token, it only refuses to let
             * the two disagree in silence - see below the loop. */
            boolean headingLayout = storage.contains(LAYOUT_MARKER)
            Map<Integer, String> headings = expandHeadings(storage)
            int levelTables = 0
            int repeatingTables = 0

            int tablesMatched = 0
            int previousBodyEnd = 0
            java.util.regex.Matcher bodyMatcher = TBODY.matcher(storage)

            while (bodyMatcher.find()) {
                /* Taken before anything can skip the rest of this iteration: the
                 * floor for the heading lookup is where the PREVIOUS table body
                 * ended, whether or not that table turned out to be readable. */
                int bodyStart = bodyMatcher.start()
                int headingFloor = previousBodyEnd
                previousBodyEnd = bodyMatcher.end()

                List<String> rows = tableRows(bodyMatcher.group(1))
                if (rows.isEmpty()) {
                    continue
                }

                List<String> header = cellsOf(rows.get(0))
                int remarkIndex = headerIndex(header, COL_REMARK)
                if (remarkIndex < 0) {
                    continue
                }
                /* TWO LAYOUTS, and the Path column is what decides between them.
                 * A page written by the older build carries the whole breadcrumb
                 * in one Path cell; this build spreads it over one column per
                 * level. Path is tested FIRST and wins, because the old table also
                 * ends in Value, State, In Confluence, Remark and would otherwise
                 * be read as the new one - with its Path and Item cells taken for
                 * levels, which would key every remark on a string no row of the
                 * new page carries. */
                int keyIndex = headerIndex(header, COL_PATH)
                int levelCount = keyIndex < 0 ? levelColumnCount(header) : -1
                if (keyIndex < 0 && levelCount < 0) {
                    continue
                }
                tablesMatched++

                /* The member this table sits under. In the heading layout it is the
                 * leading segment of every identity below; in the layout before it
                 * the same name is the first level COLUMN, and comparing the two is
                 * what cross-checks the token. So it is read either way, and only
                 * when there IS a row: the table a report with no section at all
                 * writes has a header and nothing else, and it must stay readable
                 * or the export bricks itself on an empty report. */
                String member = keyIndex < 0 && rows.size() > 1
                    ? memberLabelOf(headingAbove(headings, headingFloor, bodyStart))
                    : null
                boolean repeatsMember = member != null

                /* A table that carries rows and sits under no heading this read can
                 * name has identities that cannot be rebuilt, and an identity that
                 * comes out different is an orphaned remark - so it fails rather
                 * than guesses. */
                String lead = null
                if (keyIndex < 0 && headingLayout && rows.size() > 1) {
                    if (member == null) {
                        return read.fail("A table on the existing page carries rows but sits under no " +
                            "section heading this read can name. The identity of a row is that heading " +
                            "followed by its level cells, so it cannot be rebuilt; nothing is written.")
                    }
                    lead = member
                }

                int required = Math.max(keyIndex < 0 ? levelCount - 1 : keyIndex, remarkIndex) + 1
                for (int i = 1; i < rows.size(); i++) {
                    List<String> cells = cellsOf(rows.get(i))
                    if (cells.isEmpty()) {
                        continue
                    }
                    String tooShort = shortRow(i, cells, required)
                    if (tooShort != null) {
                        return read.fail(tooShort)
                    }

                    /* The structural half of the layout question, off the cells this
                     * loop reads anyway. One row whose first level cell is not the
                     * member's own label is enough to say this table does not repeat
                     * its heading - which includes the member-only row whose single
                     * level cell is empty, and that is correct: the older layout
                     * wrote the member's name into that cell. */
                    if (repeatsMember && !member.equals(plainText(cells.get(0)))) {
                        repeatsMember = false
                    }

                    /* Whichever of the three layouts this row is in, the identity
                     * comes out the same string. That is what carries a remark
                     * across a change of layout, and it is the only reason an
                     * administrator's text survives one. */
                    String key = keyIndex < 0
                        ? identityOfRow(cells, levelCount, lead)
                        : plainText(cells.get(keyIndex))
                    String remarkHtml = cells.get(remarkIndex).trim()
                    if (key.isEmpty() || isEmptyCell(remarkHtml) || isRemarkSeed(remarkHtml)) {
                        continue
                    }
                    if (read.remarks.containsKey(key)) {
                        return read.fail("The item \"" + key + "\" carries more than one remark on the existing page. That is ambiguous; nothing is written.")
                    }
                    read.remarks.put(key, remarkHtml)
                }

                /* A table with no row, and one under no heading this read can name,
                 * say nothing about the layout and are not counted. Neither is a
                 * disagreement. */
                if (member != null) {
                    levelTables++
                    if (repeatsMember) {
                        repeatingTables++
                    }
                }
            }

            /* The token against the tables. Every table of the older layout repeats
             * its member's label down the first level column, so one table that does
             * not is proof the page is not in that layout, and a page where they all
             * do is not in this one. Where that verdict and the token disagree, the
             * layout of the page is not known - and reading it under the wrong one is
             * the silent failure the token exists to prevent, so no winner is picked
             * here. Nothing is written, and the reason names the two things that
             * contradicted each other. */
            boolean tablesSayHeading = repeatingTables < levelTables
            if (levelTables > 0 && tablesSayHeading != headingLayout) {
                return read.fail("The layout of the existing page could not be determined, so nothing " +
                    "is written. The page " + (headingLayout ? "carries" : "does not carry") +
                    " the marker \"" + LAYOUT_MARKER + "\", which says the leading level of every row " +
                    "sits " + (headingLayout ? "on the heading above its table" : "in a column of its own") +
                    ", but its tables say the opposite: " + String.valueOf(repeatingTables) + " of " +
                    String.valueOf(levelTables) + " of them repeat the heading's own label down the " +
                    "first column. Reading the page under the wrong layout keys every remark on the " +
                    "wrong item and takes it off its row without reporting anything, so it is refused " +
                    "rather than guessed. Restore the marker paragraph at the foot of the page, or let " +
                    "this export write a fresh page under a title it has not used.")
            }

            if (tablesMatched == 0) {
                return read.fail("No remark table was found on the existing page: neither one with a \"" +
                    COL_PATH + "\" and a \"" + COL_REMARK + "\" column, which is what the oldest build wrote, " +
                    "nor one that ends in \"" + COL_VALUE + "\" and \"" + COL_REMARK +
                    "\" with a level column in front of it. The read is inconclusive; nothing is written.")
            }

            read.outcome = RemarkRead.PARSED
            return read
        } catch (Throwable error) {
            return read.fail("The remark read failed (" + errorDetail(error) + "); nothing is written.")
        }
    }

    /* ---- Payload accessors (the POST body is JSON, so nothing is assumed) --- */

    /* ---- The property value gate -------------------------------------------- */

    /* The sharpest edge in this tool. A space property value is an app's own
     * serialised object and can hold a secret; the exported page is readable by
     * everyone who can read the space. The report itself already withholds values
     * unless values=true was passed and redacts a key on the deny-list, and this
     * gate applies both rules a SECOND time, here, on the way into the page.
     *
     * The reason for the second application is the trust boundary: the payload
     * travels through the browser, so the export cannot treat what comes back as
     * the report's own output. What the gate can enforce is that no value reaches
     * a page unless the request declares values=true, and that a deny-listed key
     * is withheld even if the payload claims otherwise. What it cannot do is
     * invent a secret the administrator does not already hold - the same
     * administrator who may edit any page they can reach. That boundary is stated
     * rather than pretended away. */
    static final String VALUES_NOT_REQUESTED =
        "Not read. The report was run without values=true, so no property value is on this page."
    static final String VALUES_DENIED =
        "Withheld. The key name matches this report's deny-list, so the value was not printed."

    static final String PROPERTY_VALUE_KIND = "spacePropertyDetail"
    static final String PROPERTY_VALUE_LABEL = "Value"

    static boolean isPropertyValue(String kind, String label) {
        return PROPERTY_VALUE_KIND.equals(kind) && PROPERTY_VALUE_LABEL.equals(label)
    }

    /* owner is the label of the node above, which for a property value is the
     * property key - the only thing the deny-list needs. */
    static String valueText(String kind, String label, String owner, String value, boolean valuesRequested) {
        if (!isPropertyValue(kind, label)) {
            return value == null ? "" : value
        }
        if (!valuesRequested) {
            return VALUES_NOT_REQUESTED
        }
        if (Pc.sensitive(owner)) {
            return VALUES_DENIED
        }
        return value == null ? "" : value
    }

    /* ---- Rendering ---------------------------------------------------------- */

    /* One row per configuration value, carrying the labels and the kinds of every
     * level above it. The labels become the level columns; the kinds decide what
     * each column is called. Their join is the carry-over key, so it has to be
     * stable across runs: it is built from labels rather than from ids because an
     * administrator who renames a template or a permission subject expects the
     * remark to follow the name they see, and because the same report has to work
     * on an instance where ids differ. The owner - the label of the node above -
     * travels with the row as well, because the property value gate needs the
     * property key.
     *
     * A CONTAINER CONTRIBUTES NO ROW OF ITS OWN. Its label becomes a column on the
     * rows beneath it, and a summary value such as "12 grants" is an aggregate a
     * table computes rather than stores. The exception is not negotiable: a node
     * that could not be read stays a row even when it has children, because a
     * failure that vanishes because it happened to sit on a branch is precisely
     * the absence-that-was-never-measured this report exists to prevent. This is
     * collectRows of the table view, applied to the payload instead of the tree. */
    static void flatten(Map<String, Object> node, List<Map<String, Object>> trail,
                        String owner, List<Map<String, Object>> rows) {
        if (node == null) {
            return
        }
        String label = str(node, "label", "")
        List<Map<String, Object>> here = new ArrayList<Map<String, Object>>(trail)
        here.add(node)
        String state = str(node, "state", Pc.READ)
        List<Map<String, Object>> children = rowsOf(node, "children")
        if (children.isEmpty() || !Pc.READ.equals(state)) {
            List<String> levels = new ArrayList<String>()
            List<String> kinds = new ArrayList<String>()
            Iterator<Map<String, Object>> stepCursor = here.iterator()
            while (stepCursor.hasNext()) {
                Map<String, Object> step = stepCursor.next()
                levels.add(str(step, "label", ""))
                kinds.add(str(step, "kind", ""))
            }
            Map<String, Object> row = new LinkedHashMap<String, Object>()
            row.put("levels", levels)
            row.put("levelKinds", kinds)
            row.put("path", pathOf(levels))
            row.put("label", label)
            row.put("kind", str(node, "kind", ""))
            row.put("owner", owner)
            row.put("value", str(node, "value", ""))
            row.put("state", state)
            row.put("deepLink", str(node, "deepLink", null))
            row.put("linkNote", str(node, "linkNote", null))
            rows.add(row)
        }
        Iterator<Map<String, Object>> childCursor = children.iterator()
        while (childCursor.hasNext()) {
            Map<String, Object> child = childCursor.next()
            flatten(child, here, label, rows)
        }
    }

    static String stateText(String state) {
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
        return ""
    }

    /* The header of one level, the same rule the table view applies to the same
     * data. Level zero is the section node itself and has no ancestor among these
     * rows, so it has nothing to strip against and its own kind is the honest
     * header for it. A level whose nodes do not agree on a kind is a mixed level:
     * COL_ASPECT is what such a level IS, and inventing a more specific word for
     * it would be a guess. */
    static String exportLevelHeader(List<Map<String, Object>> rows, int level) {
        String kind = null
        String parent = null
        boolean mixed = false
        boolean parentMixed = false
        Iterator<Map<String, Object>> rowCursor = rows.iterator()
        while (rowCursor.hasNext()) {
            Map<String, Object> row = rowCursor.next()
            List<String> kinds = textsOf(row, "levelKinds")
            if (kinds.size() <= level) {
                continue
            }
            String here = kinds.get(level)
            if (kind == null) {
                kind = here
            } else if (!kind.equals(here)) {
                mixed = true
            }
            if (level > 0) {
                String above = kinds.get(level - 1)
                if (parent == null) {
                    parent = above
                } else if (!parent.equals(above)) {
                    parentMixed = true
                }
            }
        }
        if (kind == null || mixed) {
            return COL_ASPECT
        }
        String header = Pc.humanKind(kind, parentMixed ? null : parent)
        Iterator<String> reservedCursor = RESERVED_HEADERS.iterator()
        while (reservedCursor.hasNext()) {
            String reserved = reservedCursor.next()
            if (reserved.equalsIgnoreCase(header)) {
                return COL_ASPECT
            }
        }
        return header
    }

    /* One table per member, each inside its own collapsed macro under its own
     * heading. The remark carry-over is unaffected by the split: the read scans
     * every table on the page and keys on the identity, which is unique page-wide.
     *
     * The member is NOT among the columns. Its name is on the heading this table
     * sits under, and writing it again into the first cell of every row is the dead
     * width this change removes. LEAD_LEVELS is how many leading levels that
     * heading accounts for.
     *
     * Then one column per remaining level, then Value, State, In Confluence and
     * Remark. THE REMARK COLUMN IS WHERE THE TWO VIEWS GENUINELY PART: the table
     * view of the report is rendered from a payload and thrown away with the page,
     * so it has nothing to carry over and no such column. This table is read back
     * on the next run, so it has one, and the header block is deliberately one
     * column wider than the view it otherwise mirrors.
     *
     * The level block is what the reader counts off to rebuild the identity, so it
     * is never empty: a member with nothing under it still gets one level column,
     * empty on every row, or its own parser would refuse the table and the export
     * would brick itself on a section that holds a single value. */
    static String rowTable(List<Map<String, Object>> rows, RemarkRead read,
                           Set<String> used, ExportOutcome outcome, boolean valuesRequested) {
        int depth = 1
        Iterator<Map<String, Object>> rowCursor = rows.iterator()
        while (rowCursor.hasNext()) {
            Map<String, Object> row = rowCursor.next()
            int size = textsOf(row, "levels").size() - LEAD_LEVELS
            if (size > depth) {
                depth = size
            }
        }
        List<String> header = new ArrayList<String>()
        for (int level = 0; level < depth; level++) {
            header.add(exportLevelHeader(rows, level + LEAD_LEVELS))
        }
        header.add(COL_VALUE)
        header.add(COL_STATE)
        header.add(COL_LINK)
        header.add(COL_REMARK)

        StringBuilder out = new StringBuilder("<table><tbody>")
        out.append(headerRow(header))
        Iterator<Map<String, Object>> remainingRowCursor = rows.iterator()
        while (remainingRowCursor.hasNext()) {
            Map<String, Object> row = remainingRowCursor.next()
            String path = str(row, "path", "")
            String remark = read == null ? null : read.remarks.get(path)
            if (remark != null) {
                used.add(path)
                outcome.remarksCarried++
            }
            List<String> levels = textsOf(row, "levels")
            out.append("<tr>")
            for (int level = 0; level < depth; level++) {
                /* Written out on every row on purpose. A repeated ancestor down a
                 * column is what a sort, a filter and a pivot consume; the same
                 * repetition inside one text cell was the defect. An empty cell here
                 * means the level does not apply to this record, not that something
                 * was not read - the State column says that.
                 *
                 * The leading levels are skipped, not dropped: they are still in the
                 * row's levels and still in its identity, they are simply written on
                 * the heading instead of into a cell on every row. */
                int at = level + LEAD_LEVELS
                out.append(cell(at < levels.size() ? esc(levels.get(at)) : ""))
            }
            out.append(cell(esc(valueText(str(row, "kind", ""), str(row, "label", ""),
                str(row, "owner", ""), str(row, "value", ""), valuesRequested))))
            out.append(cell(esc(stateText(str(row, "state", Pc.READ)))))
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
        String base = Pc.text(baseUrl)
        String target = Pc.text(key)
        if (base == null || target == null) { return null }
        while (base.endsWith('/')) { base = base.substring(0, base.length() - 1) }
        String path = URLEncoder.encode(target, 'UTF-8').replace('+', '%20')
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

/* SAL's read-only database access, reached without naming a SAL or a product
 * type. Everything here takes what it works on as an argument, so it runs
 * offline against a fake connection and a fake callback interface. */
class SalReadOnly {

    static final String EXECUTOR_FACTORY = "com.atlassian.sal.api.rdbms.TransactionalExecutorFactory"
    static final String CONNECTION_CALLBACK = "com.atlassian.sal.api.rdbms.ConnectionCallback"

    /* The executor factory, or null with the reason in the returned map.
     * Acquisition and resolution are different questions: a type that resolves
     * and yields no component is a failed acquisition, not an empty database,
     * and noComponent is the endpoint's wording for it. locate is the
     * platform's component lookup, passed in so this compiles offline. */
    static Map<String, Object> factory(Closure locate, String noComponent) {
        Map<String, Object> out = new LinkedHashMap<String, Object>()
        out.put("factory", null)
        out.put("failure", null)
        try {
            Object component = locate.call(Class.forName(EXECUTOR_FACTORY))
            out.put(component == null ? "failure" : "factory", component == null ? noComponent : component)
        } catch (Throwable error) {
            out.put("failure", "The SAL read-only executor factory could not be obtained: " + why(error) +
                ". No statement was attempted.")
        }
        return out
    }

    /* An error as one line a report can carry: its type and its message, cut
     * at 300 characters. */
    static String why(Throwable error) {
        if (error == null) {
            return null
        }
        String message = error.getMessage() == null ? "" : error.getMessage().trim()
        String detail = error.getClass().getSimpleName() + (message.isEmpty() ? "" : " - " + message)
        return detail.length() > 300 ? detail.substring(0, 300) + " [clamped]" : detail
    }

    /* A ConnectionCallback whose execute runs body on the connection SAL hands
     * it. The interface is loaded by name and implemented by a JDK proxy, so no
     * endpoint names a SAL rdbms type statically and each still compiles where
     * the package is absent. label is what the callback answers to toString. */
    static Object callback(Class callbackType, String label, Closure body) {
        return java.lang.reflect.Proxy.newProxyInstance(
            callbackType.getClassLoader(), [callbackType] as Class[],
            new java.lang.reflect.InvocationHandler() {
                Object invoke(Object proxy, java.lang.reflect.Method method, Object[] arguments) {
                    String name = method.getName()
                    if (name == "execute") {
                        return body.call(arguments[0])
                    }
                    if (name == "toString") {
                        return label
                    }
                    if (name == "hashCode") {
                        return Integer.valueOf(System.identityHashCode(proxy))
                    }
                    if (name == "equals") {
                        return Boolean.valueOf(proxy.is(arguments[0]))
                    }
                    return null
                }
            })
    }

    /* The columns the database catalogue lists for a table, lower case. The
     * Confluence schema is not a public API, so a column can vanish in an
     * upgrade; asking the catalogue rather than running the statement is what
     * lets a missing column be named instead of turning into an empty result.
     *
     * Identifier case is a property of the database, not of this file. Postgres
     * folds unquoted names down, other engines fold up, so both spellings are
     * asked for and the first that answers wins. A failed catalogue read throws:
     * the caller tells it apart from a table that lacks a column. */
    static Set<String> columns(java.sql.Connection connection, String table) {
        Set<String> present = new LinkedHashSet<String>()
        java.sql.DatabaseMetaData meta = connection.getMetaData()
        Iterator<String> candidateCursor = ([table.toLowerCase(Locale.ROOT), table.toUpperCase(Locale.ROOT)]).iterator()
        while (candidateCursor.hasNext()) {
            String candidate = candidateCursor.next()
            java.sql.ResultSet listed = meta.getColumns(null, null, candidate, null)
            try {
                while (listed.next()) {
                    String name = listed.getString("COLUMN_NAME")
                    if (name != null) {
                        present.add(name.toLowerCase(Locale.ROOT))
                    }
                }
            } finally {
                listed.close()
            }
            if (!present.isEmpty()) {
                break
            }
        }
        return present
    }

    /* The required columns the catalogue does not list, in the order asked. */
    static List<String> missing(Set<String> present, List<String> required) {
        List<String> out = new ArrayList<String>()
        Iterator<String> requiredCursor = required.iterator()
        while (requiredCursor.hasNext()) {
            String column = requiredCursor.next()
            if (!present.contains(column.toLowerCase(Locale.ROOT))) {
                out.add(column)
            }
        }
        return out
    }
}

/* =============================================================================
 * END OF THE CONFLUENCE-FREE BLOCK
 *
 * Everything above this line is free of Confluence types on purpose: the offline
 * suite compiles exactly that block together with its tests, so the suite always
 * exercises the shipped source instead of a copy that can drift. Everything below
 * touches Confluence and can only be verified on an instance.
 * ========================================================================== */

/* =============================================================================
 * The database read path
 *
 * SQL is the route of last resort and it is taken only where the Java API
 * demonstrably cannot answer. Three things on this report have no API:
 *
 *   the provenance of a permission grant - who granted it and when - which is on
 *   no screen and on no object;
 *   the full grant list of one space, because SpacePermissionManager reads per
 *   subject and has no method returning all permissions of a space;
 *   the namespaces of the plugin settings store, which the PluginSettings API
 *   cannot enumerate at all and which on this instance carry per-space app
 *   configuration under <plugin namespace>:<SPACEKEY>.
 *
 * The access shape is the one the reachability probe measured:
 * TransactionalExecutorFactory, then createReadOnly(), then execute(callback).
 * NO SAL rdbms type is ever named statically. The callback interface is loaded by
 * name and implemented with a JDK proxy, so this file compiles where the package
 * is absent instead of failing to start.
 *
 * Every statement is a SELECT and every value travels as a bound parameter.
 * Nothing is concatenated into SQL.
 * ========================================================================== */

class Db {

    static final String EXECUTOR_FACTORY = SalReadOnly.EXECUTOR_FACTORY
    static final String CONNECTION_CALLBACK = SalReadOnly.CONNECTION_CALLBACK

    static String why(Throwable error) {
        return SalReadOnly.why(error)
    }

    /* The factory, or null with the reason in the returned map. Acquisition and
     * resolution are different questions and this instance has already shown a
     * type that resolves and yields no component, so the two are kept apart. */
    static Map<String, Object> factory() {
        return SalReadOnly.factory({ Class type -> ComponentLocator.getComponent(type) },
            "The SAL read-only executor factory resolved but no component was " +
            "returned, so no statement was attempted. This is a failed acquisition, not an " +
            "empty database.")
    }

    /* createReadOnly is not decoration. It is the only thing in this file that
     * makes the read-only claim enforceable rather than a matter of reviewing
     * every statement by eye. */
    static Object withConnection(Object executorFactory, Closure body) {
        Class callbackType = Class.forName(CONNECTION_CALLBACK)
        Object executor = InvokerHelper.invokeMethod(executorFactory, "createReadOnly", new Object[0])
        if (executor == null) {
            throw new IllegalStateException("createReadOnly() returned no executor")
        }
        Object callback = SalReadOnly.callback(callbackType, "spaceConfig-callback", body)
        try {
            return InvokerHelper.invokeMethod(executor, "execute", [callback] as Object[])
        } catch (UndeclaredThrowableException error) {
            // SAL's callback proxy wraps checked exceptions not declared by the interface.
            throw error.getUndeclaredThrowable()
        }
    }

    /* ---- the shape check ------------------------------------------------ */

    /* The Confluence schema is not a public API, so a column this file names can
     * disappear in an upgrade. Read through the database catalogue rather than by
     * running the statement and seeing what happens: a missing column has to
     * produce a section that says which column is missing, not a section that
     * says nothing is configured. A schema change surfacing as an empty result is
     * the exact failure this whole report exists to prevent.
     *
     * Returns the missing columns, or a failure when the catalogue itself could
     * not be read. Those two are different answers and are never merged. */
    static Map<String, Object> shape(Connection connection, String table, List<String> required) {
        Map<String, Object> out = new LinkedHashMap<String, Object>()
        out.put("table", table)
        out.put("missing", new ArrayList<String>())
        out.put("failure", null)
        try {
            out.put("missing", SalReadOnly.missing(SalReadOnly.columns(connection, table), required))
        } catch (Throwable error) {
            out.put("failure", "The database catalogue could not be read: " + why(error))
        }
        return out
    }

    /* The shape check turned into the one sentence a section needs, or null when
     * the table is as this file expects it. */
    static String shapeProblem(Map<String, Object> shape) {
        String failure = Pc.text(shape.get("failure"))
        if (failure != null) {
            return failure + " The columns this section reads could not be verified, so nothing was read."
        }
        List<String> missing = (List<String>) shape.get("missing")
        if (missing == null || missing.isEmpty()) {
            return null
        }
        return "The table " + Pc.orNa(shape.get("table")) + " does not carry " +
            (missing.size() == 1 ? "the column " : "the columns ") + missing.join(", ") +
            " on this instance. The Confluence schema is not a public API and an upgrade can " +
            "change it. Nothing was read rather than reporting an empty result."
    }

    /* ---- the statement -------------------------------------------------- */

    /* A read that fails and a read that found nothing return different objects.
     * A fail-soft accessor that answers the same way for both is how a failed
     * read becomes a proven absence, so failure travels WITH the result. */
    static Map<String, Object> query(Connection connection, String sql, List<String> arguments,
                                     List<String> columns, int cap) {
        Map<String, Object> out = new LinkedHashMap<String, Object>()
        List<Map<String, String>> rows = new ArrayList<Map<String, String>>()
        out.put("rows", rows)
        out.put("truncated", Boolean.FALSE)
        out.put("failure", null)
        out.put("cap", Integer.valueOf(cap))
        PreparedStatement statement = null
        try {
            statement = connection.prepareStatement(sql)
            for (int index = 0; index < arguments.size(); index++) {
                statement.setString(index + 1, arguments.get(index))
            }
            ResultSet results = statement.executeQuery()
            try {
                while (results.next()) {
                    if (rows.size() >= cap) {
                        /* The cap is detected by asking for one more row than fits,
                         * so "exactly at the cap" and "more than the cap" are told
                         * apart. A report that cannot tell those apart announces a
                         * truncation that did not happen, or worse, hides one that
                         * did. */
                        out.put("truncated", Boolean.TRUE)
                        break
                    }
                    Map<String, String> row = new LinkedHashMap<String, String>()
                    Iterator<String> columnCursor = columns.iterator()
                    while (columnCursor.hasNext()) {
                        String column = columnCursor.next()
                        row.put(column, results.getString(column))
                    }
                    rows.add(row)
                }
            } finally {
                results.close()
            }
        } catch (Throwable error) {
            out.put("failure", "The statement failed: " + why(error))
        } finally {
            if (statement != null) {
                try {
                    statement.close()
                } catch (Throwable ignored) {
                    /* A close that fails changes nothing about the rows already
                     * read and must not turn a successful read into a failed one. */
                }
            }
        }
        return out
    }
}

/* =============================================================================
 * The scan
 *
 * One method per section of the report. Every method returns a node, never
 * throws, and never turns a failed read into an empty result: the reason is
 * attached to the node it belongs to, which is what lets the reader tell
 * "nothing is configured here" from "this could not be read".
 * ========================================================================== */

class Scan {

    /* Caps. Every one of them is announced in the node it applies to, WITH the
     * ordering it cut by and the route to what it cut. PICKER_CAP used to sit
     * here at 2000 and cut the landing page down to the first 2000 of 5038 space
     * names; the estate sweep that replaced the picker carries its own limit,
     * SWEEP_CAP, set far above any instance this is meant for. */
    static final int PERMISSION_CAP = 2000
    static final int PROPERTY_CAP = 1000
    static final int TEMPLATE_CAP = 500
    static final int CATEGORY_CAP = 200
    static final int VALUE_CLAMP = 200

    static final String SCHEMA_COUPLED =
        "Schema-coupled. This section reads the Confluence database directly, because the " +
        "Java API cannot answer it. The schema is not a public API: an upgrade can change it, " +
        "and if it does this section reports that rather than an empty result."

    String spaceKey
    Dl links

    Scan(String spaceKey, Dl links) {
        this.spaceKey = spaceKey
        this.links = links
    }

    /* The single place a read is allowed to fail. A caller that writes its own
     * try/catch will eventually write one that swallows, and a swallowed read is
     * how a report starts claiming an absence it never measured. Widened to
     * Throwable because a half-present optional app raises linkage errors rather
     * than exceptions, and one of those would otherwise take the whole report
     * down instead of failing a single node. */
    static Nd guard(Nd node, Closure body) {
        try {
            body.call(node)
        } catch (Throwable error) {
            node.failed("Read failed: " + Db.why(error))
        }
        return node
    }

    /* ---- 1. Space details ------------------------------------------------ */

    static final List<String> SPACE_COLUMNS = [
        "spaceid", "spacekey", "spacename", "spacetype", "spacestatus",
        "spacedescid", "homepage", "creator", "creationdate", "lastmodifier", "lastmoddate"]

    /* The user key columns are resolved through user_mapping in the same
     * statement. SPACES.CREATOR is a foreign key to ConfluenceUserImpl and holds
     * a user key, not a name - measured on the instance, where it reads
     * 8aaa81a1...0000 - so printing it raw would be printing an opaque id where
     * the reader expects a person. */
    static final String SPACE_SQL =
        "SELECT s.spaceid, s.spacekey, s.spacename, s.spacetype, s.spacestatus, " +
        "s.spacedescid, s.homepage, s.creator, s.creationdate, s.lastmodifier, s.lastmoddate, " +
        "uc.username AS creatorname, um.username AS modifiername " +
        "FROM spaces s " +
        "LEFT JOIN user_mapping uc ON uc.user_key = s.creator " +
        "LEFT JOIN user_mapping um ON um.user_key = s.lastmodifier " +
        "WHERE s.spacekey = ?"

    static final List<String> SPACE_READ = [
        "spaceid", "spacekey", "spacename", "spacetype", "spacestatus", "spacedescid",
        "homepage", "creator", "creationdate", "lastmodifier", "lastmoddate",
        "creatorname", "modifiername"]

    /* The row itself, so the endpoint can name the space in its title and the
     * later sections can use the ids without a second statement. */
    static Map<String, Object> spaceRow(Connection connection, String spaceKey) {
        Map<String, Object> shape = Db.shape(connection, "spaces", SPACE_COLUMNS)
        String problem = Db.shapeProblem(shape)
        if (problem == null) {
            Map<String, Object> mapping = Db.shape(connection, "user_mapping", ["user_key", "username"])
            problem = Db.shapeProblem(mapping)
        }
        if (problem != null) {
            Map<String, Object> out = new LinkedHashMap<String, Object>()
            out.put("row", null)
            out.put("failure", problem)
            return out
        }
        Map<String, Object> result = Db.query(connection, SPACE_SQL, [spaceKey], SPACE_READ, 2)
        Map<String, Object> out = new LinkedHashMap<String, Object>()
        List<Map<String, String>> rows = (List<Map<String, String>>) result.get("rows")
        out.put("row", rows.isEmpty() ? null : rows.get(0))
        out.put("failure", result.get("failure"))
        return out
    }

    Nd details(Map<String, String> row, String failure) {
        Nd node = Nd.of("spaceDetails", "Details")
        node.link(links.spaceSummary(spaceKey), "Space tools > Overview > Space details.")
        node.note(SCHEMA_COUPLED)
        if (failure != null) {
            return node.failed(failure)
        }
        if (row == null) {
            /* Not the same as a space with no details. The statement ran and
             * matched nothing, which means this key is not in SPACES. */
            return node.absent("No row in SPACES carries this space key.")
        }
        node.add(Nd.of("spaceField", "Key").val(row.get("spacekey")))
        node.add(Nd.of("spaceField", "Name").val(row.get("spacename")))
        node.add(Nd.of("spaceField", "Id").val(row.get("spaceid")))

        /* Personal spaces exist in numbers on a real instance and behave
         * differently from global ones - they are created per user and their key
         * is derived from the user key. A report that does not say which kind of
         * space it is describing invites the reader to apply the wrong rules. */
        node.add(Nd.of("spaceField", "Type").val(Pc.spaceType(row.get("spacetype"))))

        /* The archive screen is the one node here that cannot carry a link: no
         * archive action and no archive web-item ships on 10.2.14. */
        node.add(Nd.of("spaceField", "Status").val(Pc.spaceStatus(row.get("spacestatus")))
            .link(null, Dl.archiveUnavailableNote()))

        node.add(Nd.of("spaceField", "Created by").val(Pc.userLabel(row.get("creatorname"), row.get("creator"))))
        node.add(Nd.of("spaceField", "Created").val(Pc.stamp(row.get("creationdate"))))
        node.add(Nd.of("spaceField", "Last modified by").val(Pc.userLabel(row.get("modifiername"), row.get("lastmodifier"))))
        node.add(Nd.of("spaceField", "Last modified").val(Pc.stamp(row.get("lastmoddate"))))

        /* Both ids are printed because both are how an administrator finds the
         * space again in the database, and the space description id is the join
         * key the property section below needs. */
        Nd home = Nd.of("spaceField", "Home page id")
        String homepage = Pc.text(row.get("homepage"))
        node.add(homepage == null ? home.absent("No home page is set for this space.") : home.val(homepage))

        Nd description = Nd.of("spaceField", "Space description id")
        String descid = Pc.text(row.get("spacedescid"))
        node.add(descid == null
            ? description.absent("This space has no space description row, so it carries no content properties.")
            : description.val(descid))
        return node
    }

    /* ---- 2. Permissions -------------------------------------------------- */

    static final List<String> PERMISSION_COLUMNS = [
        "permid", "spaceid", "permtype", "permgroupname", "permusername",
        "permalluserssubject", "creator", "creationdate", "lastmodifier", "lastmoddate"]

    static final String PERMISSION_SQL =
        "SELECT p.permid, p.permtype, p.permgroupname, p.permusername, p.permalluserssubject, " +
        "p.creator, p.creationdate, p.lastmodifier, p.lastmoddate, " +
        "su.username AS subjectname, cu.username AS creatorname, mu.username AS modifiername " +
        "FROM spacepermissions p " +
        "JOIN spaces s ON s.spaceid = p.spaceid " +
        "LEFT JOIN user_mapping su ON su.user_key = p.permusername " +
        "LEFT JOIN user_mapping cu ON cu.user_key = p.creator " +
        "LEFT JOIN user_mapping mu ON mu.user_key = p.lastmodifier " +
        "WHERE s.spacekey = ? " +
        "ORDER BY p.permtype, p.permgroupname, p.permusername, p.permid"

    static final List<String> PERMISSION_READ = [
        "permid", "permtype", "permgroupname", "permusername", "permalluserssubject",
        "creator", "creationdate", "lastmodifier", "lastmoddate",
        "subjectname", "creatorname", "modifiername"]

    Nd permissions(Connection connection, Object spaceId) {
        Nd node = Nd.of("spacePermissions", "Permissions")
        node.link(links.spacePermissions(spaceKey), "Space tools > Permissions.")
        node.note(SCHEMA_COUPLED)
        node.note("Who granted a permission and when appears on no administration screen. " +
            "It is read here from the grant row itself and is the reason this section reads SQL.")

        if (connection == null) {
            return node.failed("No database connection was available, so no grant was read. " +
                "This is a failed read, not a space without grants.")
        }
        Map<String, Object> shape = Db.shape(connection, "spacepermissions", PERMISSION_COLUMNS)
        String problem = Db.shapeProblem(shape)
        if (problem != null) {
            return node.failed(problem)
        }
        Map<String, Object> result = Db.query(connection, PERMISSION_SQL, [spaceKey],
            PERMISSION_READ, PERMISSION_CAP)
        String failure = Pc.text(result.get("failure"))
        if (failure != null) {
            return node.failed(failure)
        }
        List<Map<String, String>> rows = (List<Map<String, String>>) result.get("rows")
        if (rows.isEmpty()) {
            /* Measured on the instance: 31 of 5038 spaces carry no grant row at
             * all, and ENG is one of them. That is a real configuration state -
             * the space falls back to the defaults - and it has to look different
             * from a read that failed, which is what the state on this node does. */
            return node.absent("No explicit grants are stored for this space. Confluence falls back " +
                "to the space permission defaults, which are a global setting and are not part of " +
                "this space's own configuration. The read succeeded and returned nothing.")
        }
        if (Boolean.TRUE.equals(result.get("truncated"))) {
            node.cappedAt(PERMISSION_CAP, "grants",
                "permission type, then group name, then user name, then grant id",
                "The Permissions screen this section links to lists every grant of this space.")
        }

        /* Grouped by permission type, which is how the permissions screen is laid
         * out and how an administrator asks the question: who may export this
         * space, not what may this group do. */
        Map<String, Nd> byType = new LinkedHashMap<String, Nd>()
        Iterator<Map<String, String>> rowCursor = rows.iterator()
        while (rowCursor.hasNext()) {
            Map<String, String> row = rowCursor.next()
            String type = Pc.orNa(row.get("permtype"))
            Nd group = byType.get(type)
            if (group == null) {
                group = Nd.of("spacePermissionType", type)
                byType.put(type, group)
                node.add(group)
            }
            group.add(grant(row))
        }
        Iterator<Map.Entry<String, Nd>> entryCursor = byType.entrySet().iterator()
        while (entryCursor.hasNext()) {
            Map.Entry<String, Nd> entry = entryCursor.next()
            entry.getValue().val(Pc.plural(entry.getValue().children.size(), "grant"))
        }

        /* Where the change history of these grants lives. The audit log is
         * addressed by space ID rather than by space key, which is the reason
         * every link shape in this file is templated from its own evidence. */
        Nd audit = Nd.of("spacePermissionAudit", "Change history")
        audit.val("Permission changes are recorded in the Confluence audit log.")
        audit.link(links.spaceAuditLog(spaceId),
            "Space tools > Audit log. The audit log web-item ships with the bundled audit app; " +
            "without the space id this report cannot address it.")
        audit.linkAs("open the audit log")
        node.add(audit)
        return node
    }

    private Nd grant(Map<String, String> row) {
        String group = Pc.text(row.get("permgroupname"))
        String userKey = Pc.text(row.get("permusername"))
        String allUsers = Pc.text(row.get("permalluserssubject"))

        Nd node = Nd.of("spacePermissionGrant",
            Pc.subject(group, userKey, row.get("subjectname"), allUsers))
        node.ident(row.get("permid"))
        if (group == null && userKey == null && allUsers != null
            && !Pc.AUTHENTICATED_SUBJECT.equalsIgnoreCase(allUsers)) {
            /* A subject encoding this file has not measured. It is named rather
             * than guessed at, and it is a note rather than a diagnostic because
             * nothing failed to read. */
            node.note("This grant carries the subject value " + allUsers + ", which is neither a " +
                "group, a user, nor either of the two values measured on Confluence 10.2.14. " +
                "It is printed as stored rather than interpreted.")
        }
        node.add(Nd.of("spacePermissionGrantDetail", "Granted by")
            .val(Pc.userLabel(row.get("creatorname"), row.get("creator"))))
        node.add(Nd.of("spacePermissionGrantDetail", "Granted")
            .val(Pc.stamp(row.get("creationdate"))))
        node.add(Nd.of("spacePermissionGrantDetail", "Last modified by")
            .val(Pc.userLabel(row.get("modifiername"), row.get("lastmodifier"))))
        node.add(Nd.of("spacePermissionGrantDetail", "Last modified")
            .val(Pc.stamp(row.get("lastmoddate"))))
        return node
    }

    /* ---- 3. Space properties --------------------------------------------- */

    /* KEYS ONLY unless the caller asked for values. The stores hold
     * XStream-serialised objects that apps write, apps put credentials in them,
     * and this report is meant to be read by more people than the one who ran it.
     * Which key names are withheld is decided by Pc.sensitive, which is above the
     * Confluence-free banner so the offline suite can drive it. */

    static final String PLUGIN_SETTING_KEYS_SQL =
        "SELECT ps.namespace, ps.setting_key FROM plugin_setting ps " +
        "WHERE ps.namespace = ? OR ps.namespace LIKE ? ORDER BY ps.namespace, ps.setting_key"

    static final String PLUGIN_SETTING_VALUES_SQL =
        "SELECT ps.namespace, ps.setting_key, ps.setting_value FROM plugin_setting ps " +
        "WHERE ps.namespace = ? OR ps.namespace LIKE ? ORDER BY ps.namespace, ps.setting_key"

    /* The Bandana table, in this space's context. Read for the LOCATION of a key
     * and nothing else: the stored value is an XStream document, and describe()
     * on the object the plugin settings API hands back is the readable form of
     * the same thing, arriving on the same namespace-plus-key entry. */
    static final String BANDANA_KEYS_SQL =
        "SELECT b.bandanakey FROM bandana b WHERE b.bandanacontext = ? ORDER BY b.bandanakey"

    /* A key the plugin settings API named that no table row matched. On a healthy
     * read this label is never used, because everything that API sees sits in one
     * of the two tables. It exists for the read where a table was missing,
     * unreadable or cut at the cap: an empty "Stored in" cell would then read as a
     * measured "nowhere", which is the one thing it must never say. */
    static final String STORE_UNLOCATED =
        "named by the plugin settings API, not located in a table"

    static final String CONTENT_PROPERTY_KEYS_SQL =
        "SELECT cp.propertyname FROM contentproperties cp " +
        "JOIN spaces s ON s.spacedescid = cp.contentid WHERE s.spacekey = ? ORDER BY cp.propertyname"

    static final String CONTENT_PROPERTY_VALUES_SQL =
        "SELECT cp.propertyname, cp.stringval, cp.longval, cp.dateval FROM contentproperties cp " +
        "JOIN spaces s ON s.spacedescid = cp.contentid WHERE s.spacekey = ? ORDER BY cp.propertyname"

    /* One entry per namespace and key, naming every store it was found in. The
     * stores are NOT independent: measured on this instance, the same key comes
     * back from Bandana and from the plugin settings for the same space, because
     * the plugin settings delegate to Bandana while the migration flag is false.
     * Concatenating the lists would report one setting twice and make a reader
     * believe an app had written two.
     *
     * The work is split. SQL reads the three tables and is the only thing that
     * says WHICH store holds a key, because a table read is the only answer to
     * that question. The plugin settings API supplies the names and the values,
     * because it sees across the delegation and renders a stored object rather
     * than the XStream document behind it - and for the same reason it cannot
     * name a store, and is not asked to. */
    Nd properties(Connection connection, ExtendedPluginSettingsFactory settingsFactory,
                  boolean withValues) {
        Nd node = Nd.of("spaceProperties", "Space properties")
        node.link(null, Dl.propertyStoreUnavailableNote())
        node.note(SCHEMA_COUPLED)
        node.note("Three stores are read and deduplicated on namespace plus key. They overlap: " +
            "the plugin settings delegate to Bandana until the migration flag is set, so one " +
            "setting can legitimately appear in both and is listed once, naming both stores. " +
            "Which store holds a key is read from the tables themselves. The names and the " +
            "values come from the plugin settings API, which sees across both stores and " +
            "therefore cannot tell them apart.")
        if (!withValues) {
            node.note("Keys only. Values are read only when the values parameter is set, because " +
                "they are serialised objects that apps put credentials into.")
        }

        Map<String, Map<String, Object>> found = new LinkedHashMap<String, Map<String, Object>>()
        List<String> failures = new ArrayList<String>()
        boolean capped = false

        /* Store 1 - the plugin settings table, read by SQL because the API cannot
         * enumerate namespaces and cannot see the suffixed form at all. Measured:
         * ENG and HR carry com.atlassian.confluence.blueprints.plugin-module-state:<KEY>
         * while createSettingsForKey returns empty for both. */
        if (connection == null) {
            failures.add("No database connection was available, so none of the three property " +
                "tables of this space were read: plugin settings, bandana, content properties.")
        } else {
            Map<String, Object> shape = Db.shape(connection, "plugin_setting",
                withValues ? ["namespace", "setting_key", "setting_value"] : ["namespace", "setting_key"])
            String problem = Db.shapeProblem(shape)
            if (problem != null) {
                failures.add(problem)
            } else {
                List<String> columns = withValues
                    ? ["namespace", "setting_key", "setting_value"] : ["namespace", "setting_key"]
                Map<String, Object> result = Db.query(connection,
                    withValues ? PLUGIN_SETTING_VALUES_SQL : PLUGIN_SETTING_KEYS_SQL,
                    [spaceKey, "%:" + spaceKey], columns, PROPERTY_CAP)
                String failure = Pc.text(result.get("failure"))
                if (failure != null) {
                    failures.add("Plugin settings: " + failure)
                } else {
                    if (Boolean.TRUE.equals(result.get("truncated"))) {
                        capped = true
                    }
                    Iterator<Map<String, String>> contentRowCursor = ((List<Map<String, String>>) result.get("rows")).iterator()
                    while (contentRowCursor.hasNext()) {
                        Map<String, String> row = contentRowCursor.next()
                        record(found, Pc.orNa(row.get("namespace")), Pc.orNa(row.get("setting_key")),
                            "plugin settings", withValues ? row.get("setting_value") : null, withValues)
                    }
                }
            }

            /* Store 2 - the Bandana table, in this space's context. The API route
             * into this store was BandanaManager, deprecated since 9.3 and marked
             * for removal in 11.0. The plugin settings API below sees these keys
             * anyway, because the plugin settings delegate to Bandana while the
             * migration flag is unset - but it answers one merged view and cannot
             * say which table a key came from. That attribution is a column of
             * this report, so it is read here, from the table that holds it.
             *
             * The context column takes the space key as it stands, the same key
             * the settings factory below is given. Global keys carry a different
             * context and do not come back. */
            Map<String, Object> bandanaShape = Db.shape(connection, "bandana",
                ["bandanacontext", "bandanakey"])
            String bandanaProblem = Db.shapeProblem(bandanaShape)
            if (bandanaProblem != null) {
                failures.add(bandanaProblem)
            } else {
                Map<String, Object> result = Db.query(connection, BANDANA_KEYS_SQL,
                    [spaceKey], ["bandanakey"], PROPERTY_CAP)
                String failure = Pc.text(result.get("failure"))
                if (failure != null) {
                    failures.add("Bandana: " + failure)
                } else {
                    if (Boolean.TRUE.equals(result.get("truncated"))) {
                        capped = true
                    }
                    Iterator<Map<String, String>> stringRowCursor = ((List<Map<String, String>>) result.get("rows")).iterator()
                    while (stringRowCursor.hasNext()) {
                        Map<String, String> row = stringRowCursor.next()
                        record(found, spaceKey, Pc.orNa(row.get("bandanakey")), "Bandana",
                            null, withValues)
                    }
                }
            }

            /* Store 3 - the content properties hanging off the space description.
             * The service that reads these, SpacePropertyService, resolves on this
             * instance and yields no component: the API service layer is a Spring
             * proxy the ScriptRunner chaining classloader cannot use. That is a
             * reproduced failure, not a transient one, so this store has no API
             * route at all. */
            Map<String, Object> propertyShape = Db.shape(connection, "contentproperties",
                withValues ? ["propertyname", "contentid", "stringval", "longval", "dateval"]
                           : ["propertyname", "contentid"])
            String propertyProblem = Db.shapeProblem(propertyShape)
            if (propertyProblem != null) {
                failures.add(propertyProblem)
            } else {
                List<String> columns = withValues
                    ? ["propertyname", "stringval", "longval", "dateval"] : ["propertyname"]
                Map<String, Object> result = Db.query(connection,
                    withValues ? CONTENT_PROPERTY_VALUES_SQL : CONTENT_PROPERTY_KEYS_SQL,
                    [spaceKey], columns, PROPERTY_CAP)
                String failure = Pc.text(result.get("failure"))
                if (failure != null) {
                    failures.add("Content properties: " + failure)
                } else {
                    if (Boolean.TRUE.equals(result.get("truncated"))) {
                        capped = true
                    }
                    Iterator<Map<String, String>> bandanaRowCursor = ((List<Map<String, String>>) result.get("rows")).iterator()
                    while (bandanaRowCursor.hasNext()) {
                        Map<String, String> row = bandanaRowCursor.next()
                        record(found, "space description (contentproperties)",
                            Pc.orNa(row.get("propertyname")), "content properties",
                            withValues ? firstPresent(row) : null, withValues)
                    }
                }
            }
        }

        /* The names and the values, through the plugin settings API. Measured on
         * this instance: the settings for the space key DEV answer
         * trash.date.migration.time, a key that physically lives in the BANDANA
         * table. The plugin settings delegate to Bandana while the migration flag
         * is unset, so this is a SUPERSET view of the two tables above and not an
         * alternative to them.
         *
         * It runs LAST on purpose. record keeps the first value it is given, so a
         * value a table already yielded stands and this pass fills in the rest -
         * which is every key the Bandana read located, since that read takes no
         * values at all.
         *
         * It locates nothing and therefore names no store; that argument is null
         * here, and the attribution above is what fills the column. */
        if (settingsFactory == null) {
            failures.add("The plugin settings factory was not available, so the names and values " +
                "this space carries were not read through the API. This is a failed read, not an " +
                "empty store.")
        } else {
            try {
                ExtendedPluginSettings settings = settingsFactory.createSettingsForKey(spaceKey)
                int read = 0
                Iterator<String> settingKeyCursor = settings.getKeys().iterator()
                while (settingKeyCursor.hasNext()) {
                    String key = settingKeyCursor.next()
                    if (read >= PROPERTY_CAP) {
                        capped = true
                        break
                    }
                    read++
                    String value = null
                    if (withValues && !Pc.sensitive(key)) {
                        value = describe(settings.get(key))
                    }
                    record(found, spaceKey, Pc.orNa(key), null, value, withValues)
                }
            } catch (Throwable error) {
                failures.add("Plugin settings API: " + Db.why(error))
            }
        }

        /* Anything the API named that no table row matched. This loop does nothing
         * on a healthy read. It fires when a table was missing, unreadable or cut
         * at the cap, and it is the difference between saying so and shipping an
         * empty cell that a reader takes for a measurement. */
        Iterator<Map<String, Object>> foundValueCursor = found.values().iterator()
        while (foundValueCursor.hasNext()) {
            Map<String, Object> entry = foundValueCursor.next()
            Set<String> stores = (Set<String>) entry.get("stores")
            if (stores.isEmpty()) {
                stores.add(STORE_UNLOCATED)
            }
        }

        Iterator<String> failureCursor = failures.iterator()
        while (failureCursor.hasNext()) {
            String failure = failureCursor.next()
            node.diagnostics.add(failure)
        }
        if (found.isEmpty()) {
            if (!failures.isEmpty()) {
                /* Some store failed AND nothing was found. The empty result is
                 * then not a measurement of anything and must not be printed as
                 * one. */
                return node.failed("No property was read and at least one store could not be read, " +
                    "so this space cannot be reported as having none.")
            }
            return node.absent("No application has written a property for this space in any of the " +
                "three stores. All three were read successfully.")
        }
        if (capped) {
            node.cappedAt(PROPERTY_CAP, "properties per store",
                "namespace and then key in the plugin settings table, key alone in the bandana " +
                "and content property tables; the plugin settings API returns its keys in an " +
                "order this report does not control and cannot state",
                "No administration screen lists these keys, which is why this section exists. " +
                "What was cut is reachable only from the stores themselves.")
        }
        if (!failures.isEmpty()) {
            /* Partly read. The keys below are real, and the section says plainly
             * that it is not the whole picture. */
            node.note("At least one store could not be read. What is listed below is what the " +
                "readable stores hold, not everything this space carries.")
        }
        Iterator<Map<String, Object>> visibleValueCursor = found.values().iterator()
        while (visibleValueCursor.hasNext()) {
            Map<String, Object> entry = visibleValueCursor.next()
            node.add(property(entry, withValues))
        }
        return node
    }

    /* The first value column that carries anything. A content property row holds
     * its value in one of three typed columns and the others are null. */
    private static String firstPresent(Map<String, String> row) {
        Iterator<String> propertyColumnCursor = ["stringval", "longval", "dateval"].iterator()
        while (propertyColumnCursor.hasNext()) {
            String column = propertyColumnCursor.next()
            String value = Pc.text(row.get(column))
            if (value != null) {
                return column + " = " + value
            }
        }
        return null
    }

    private static void record(Map<String, Map<String, Object>> found, String namespace, String key,
                               String store, String value, boolean withValues) {
        String id = namespace + "\u0000" + key
        Map<String, Object> entry = found.get(id)
        if (entry == null) {
            entry = new LinkedHashMap<String, Object>()
            entry.put("namespace", namespace)
            entry.put("key", key)
            entry.put("stores", new LinkedHashSet<String>())
            entry.put("value", null)
            found.put(id, entry)
        }
        /* Null when the caller located nothing. The plugin settings API names a
         * key and hands over its value without saying which table holds it, and
         * inventing a store for it there would be the one lie this column cannot
         * afford. */
        if (store != null) {
            ((Set<String>) entry.get("stores")).add(store)
        }
        if (withValues && entry.get("value") == null && value != null) {
            entry.put("value", value)
        }
    }

    private static Nd property(Map<String, Object> entry, boolean withValues) {
        String key = Pc.orNa(entry.get("key"))
        Set<String> stores = (Set<String>) entry.get("stores")
        Nd node = Nd.of("spaceProperty", key)
        node.add(Nd.of("spacePropertyDetail", "Namespace").val(Pc.orNa(entry.get("namespace"))))
        node.add(Nd.of("spacePropertyDetail", "Stored in").val(stores.join(", ")))
        if (stores.size() > 1) {
            node.note("The same key is held in more than one store. That is expected while the " +
                "plugin settings still delegate to Bandana and is listed once rather than twice.")
        }
        Nd value = Nd.of("spacePropertyDetail", "Value")
        if (!withValues) {
            /* REDACTED, not ABSENT, for the same reason the deny-list branch below
             * is: the value is there and the read would have worked. This report is
             * choosing not to make it. Calling that "absent" tells the reader the
             * app stores nothing under the key, which is a measurement this report
             * never took. Seen on ENG, where the only property rendered its value
             * as "not configured" while the text beside it said "not read". */
            value.redacted("Not read. Pass values=true to read property values.")
        } else if (Pc.sensitive(key)) {
            /* Neither absent nor unreadable. The value is there, the read would
             * have worked, and this report is choosing not to print it. */
            value.redacted("Withheld. The key name matches this report's deny-list, so the value " +
                "was not printed.")
        } else {
            String text = Pc.text(entry.get("value"))
            value.val(text == null ? "stored, but the value is empty or could not be rendered" : text)
        }
        node.add(value)
        return node
    }

    /* A type name and a bounded toString, never the object. A value that fails to
     * render says so rather than taking the section down with it. */
    static String describe(Object value) {
        if (value == null) {
            return null
        }
        String type
        try {
            type = value.getClass().getName()
        } catch (Throwable ignored) {
            type = "unknown type"
        }
        String text
        try {
            text = String.valueOf(value)
        } catch (Throwable error) {
            return type + " - the value could not be rendered: " + Db.why(error)
        }
        if (text != null && text.length() > VALUE_CLAMP) {
            text = text.substring(0, VALUE_CLAMP) + " [clamped from " +
                String.valueOf(text.length()) + " characters]"
        }
        return type + " = " + text
    }

    /* ---- 4. Look and feel ------------------------------------------------ */

    /* ColourSchemeManager is NOT on the list of components measured acquirable on
     * this instance, so it is obtained by name and every call goes through the
     * invoker. If the component does not come back, the two nodes that depend on
     * it say so instead of reporting a space that overrides nothing. */
    static final String COLOUR_SCHEME_MANAGER = "com.atlassian.confluence.themes.ColourSchemeManager"

    Nd lookAndFeel(ThemeManager themes, Object space) {
        Nd node = Nd.of("spaceLookAndFeel", "Look and feel")
        node.link(links.spaceTheme(spaceKey), "Space tools > Look and feel > Themes.")

        Nd spaceTheme = Nd.of("spaceLookAndFeelItem", "Space theme")
        Nd globalTheme = Nd.of("spaceLookAndFeelItem", "Global theme")
        node.add(spaceTheme).add(globalTheme)
        guard(spaceTheme) {
            if (themes == null) {
                spaceTheme.failed("ThemeManager was not available.")
                return
            }
            String key = Pc.text(themes.getSpaceThemeKey(spaceKey))
            if (key == null) {
                /* Reported as measured, not interpreted. That an absent space
                 * theme key means the space follows the global theme is the
                 * obvious reading and was NOT verified on the instance, so the
                 * two keys are printed and the reader compares them. */
                spaceTheme.absent("No space-level theme key is stored. Compare with the global " +
                    "theme below; that an absent key means the space follows the global theme is " +
                    "the documented behaviour and was not verified on this instance.")
            } else {
                spaceTheme.val(themeName(themes, key)).ident(key)
            }
        }
        guard(globalTheme) {
            if (themes == null) {
                globalTheme.failed("ThemeManager was not available.")
                return
            }
            String key = Pc.text(themes.getGlobalThemeKey())
            if (key == null) {
                globalTheme.absent("No global theme key is stored, so the instance uses the default theme.")
            } else {
                globalTheme.val(themeName(themes, key)).ident(key)
            }
        }

        Object colours = null
        String colourFailure = null
        try {
            colours = ComponentLocator.getComponent(Class.forName(COLOUR_SCHEME_MANAGER))
            if (colours == null) {
                colourFailure = "ColourSchemeManager resolved but no component was returned, so the " +
                    "colour scheme of this space was not read. This is a failed acquisition, not a " +
                    "space that overrides nothing."
            }
        } catch (Throwable error) {
            colourFailure = "ColourSchemeManager could not be obtained: " + Db.why(error)
        }
        /* Without the Space the mode lookup cannot distinguish absence from a failed read. */
        if (colourFailure == null && space == null) {
            colourFailure = "The Space object was not available, so the colour scheme of this " +
                "space was not read."
        }

        Nd setting = Nd.of("spaceLookAndFeelItem", "Colour scheme setting")
        setting.link(links.spaceColourScheme(spaceKey), "Space tools > Look and feel > Colour scheme.")
        node.add(setting)
        if (colourFailure != null) {
            setting.failed(colourFailure)
        } else {
            guard(setting) {
                /* getColourSchemeSetting(Space) is what says WHICH mode is
                 * selected, which is the question a configuration report asks.
                 * The colour values themselves are presentation, not
                 * configuration, and are deliberately not enumerated here. */
                String mode = Pc.text(Pc.duck(colours, "getColourSchemeSetting", space))
                if (mode == null) {
                    setting.absent("No colour scheme setting is stored for this space.")
                } else {
                    setting.val(mode)
                }
            }
        }

        Nd override = Nd.of("spaceLookAndFeelItem", "Space colour scheme override")
        override.link(links.spaceColourScheme(spaceKey), "Space tools > Look and feel > Colour scheme.")
        node.add(override)
        if (colourFailure != null) {
            override.failed(colourFailure)
        } else {
            guard(override) {
                /* Confluence 10.2.15 returns a default even from the isolated read.
                 * Check the same scoped setting the manager reads and writes, not
                 * the effective colours or the independently selected mode. */
                PluginSettingsFactory factory = ComponentLocator.getComponent(PluginSettingsFactory.class)
                Object stored = factory.createSettingsForKey(spaceKey).get("atlassian.confluence.colour.scheme")
                boolean absent = "null".equals(Objects.toString(stored, "null"))
                override.val(absent
                    ? "No. This space stores no colour values of its own."
                    : "Yes. This space stores colour values of its own.")
                if (absent) {
                    override.state = Pc.ABSENT
                }
            }
        }
        return node
    }

    /* The theme key turned into the name an administrator sees, using the
     * catalogue the ThemeManager itself exposes. A key that matches no descriptor
     * is printed as itself: a theme whose app was uninstalled leaves the key
     * behind, and that is worth seeing rather than hiding. */
    private static String themeName(ThemeManager themes, String key) {
        try {
            Object descriptors = themes.getAvailableThemeDescriptors()
            if (descriptors instanceof Iterable) {
                Iterator<Object> themeDescriptorCursor = ((Iterable) descriptors).iterator()
                while (themeDescriptorCursor.hasNext()) {
                    Object descriptor = themeDescriptorCursor.next()
                    String complete = Pc.firstText(descriptor, ["getCompleteKey"])
                    if (complete != null && complete.equals(key)) {
                        String name = Pc.firstText(descriptor, ["getName", "getKey"])
                        return name == null ? key : name + " (" + key + ")"
                    }
                }
            }
        } catch (Throwable ignored) {
            /* The catalogue is a convenience. Losing it costs the display name and
             * nothing else, and the key below is the real answer either way. */
        }
        return key
    }

    /* ---- 5. Templates ---------------------------------------------------- */

    /* MEASURED, and the reason this section does not call the obvious method:
     * javap -c of DefaultPageTemplateManager on 10.2.14 shows getPageTemplates(Space)
     * building a new list, adding space.getPageTemplates() and then adding
     * getGlobalPageTemplates() to the same list. It returns the space templates
     * PLUS EVERY GLOBAL TEMPLATE, with nothing on the returned objects to say
     * which is which except isGlobalPageTemplate(). On an instance with a large
     * global template set that produces a phantom list under every space.
     *
     * So the two lists are read from their own sources and reported apart:
     * Space.getPageTemplates() is the space's own bag, mapped one-to-many on
     * SPACEID in Space.hbm.xml, and getGlobalPageTemplates() is the global set. */
    Nd templates(PageTemplateManager templates, Object space) {
        Nd node = Nd.of("spaceTemplates", "Templates")
        node.link(links.spaceTemplates(spaceKey), "Space tools > Content tools > Templates.")
        node.note("Space templates and global templates are listed apart. On Confluence 10.2.14 " +
            "PageTemplateManager.getPageTemplates(Space) returns the space templates plus every " +
            "global template in one list - measured in the bytecode - so it is not used here.")

        Nd own = Nd.of("spaceTemplateGroup", "Templates of this space")
        node.add(own)
        guard(own) {
            if (space == null) {
                own.failed("The Space object was not available, so the templates of this space were " +
                    "not read.")
                return
            }
            Object list = Pc.duck(space, "getPageTemplates", null)
            if (!(list instanceof Collection)) {
                own.failed("Space.getPageTemplates() did not return a collection on this instance.")
                return
            }
            int count = fill(own, (Collection) list, "spaceTemplate")
            if (count == 0) {
                own.absent("This space has no templates of its own.")
            } else {
                own.val(Pc.plural(count, "template"))
            }
        }

        Nd global = Nd.of("spaceTemplateGroup", "Global templates available in this space")
        node.add(global)
        guard(global) {
            if (templates == null) {
                global.failed("PageTemplateManager was not available.")
                return
            }
            Collection list = templates.getGlobalPageTemplates()
            if (list == null) {
                global.failed("getGlobalPageTemplates() returned nothing at all, which is not the " +
                    "same as an instance without global templates.")
                return
            }
            int count = fill(global, list, "globalTemplate")
            if (count == 0) {
                global.absent("This instance has no global templates.")
            } else {
                global.val(Pc.plural(count, "template") + ", available in every space")
            }
        }
        return node
    }

    private static int fill(Nd parent, Collection list, String kind) {
        int count = 0
        Iterator<Object> templateCursor = list.iterator()
        while (templateCursor.hasNext()) {
            Object template = templateCursor.next()
            if (count >= TEMPLATE_CAP) {
                parent.cappedAt(TEMPLATE_CAP, "templates",
                    "the order PageTemplateManager returned them in, which this report does not " +
                    "control and must not describe as alphabetical",
                    "The Templates screen this section links to lists every template.")
                break
            }
            count++
            String name = Pc.firstText(template, ["getName", "getTitle"])
            Nd node = Nd.of(kind, name == null ? "Template without a name" : name)
            node.ident(Pc.firstText(template, ["getId"]))
            String description = Pc.firstText(template, ["getDescription"])
            if (description != null) {
                node.val(description)
            }
            /* A template an app contributed is not maintained on the templates
             * screen and editing it there does not survive a reinstall of the
             * app. Naming its plugin is the difference between a template an
             * administrator owns and one they only appear to. */
            String plugin = Pc.firstText(template, ["getPluginKey", "getReferencingPluginKey"])
            if (plugin != null) {
                node.add(Nd.of(kind + "Detail", "Provided by the app").val(plugin))
            }
            parent.add(node)
        }
        return count
    }

    /* ---- 6. Space categories --------------------------------------------- */

    Nd categories(SpaceLabelManager labels, Object space) {
        Nd node = Nd.of("spaceCategories", "Space categories")
        node.link(links.spaceCategories(spaceKey), "Space tools > Overview > Space categories.")
        node.note("Space categories are labels on the space itself, which is why the screen that " +
            "maintains them is called Edit space labels.")
        return guard(node) {
            if (labels == null) {
                node.failed("SpaceLabelManager was not available.")
                return
            }
            if (space == null) {
                node.failed("The Space object was not available, so the categories of this space " +
                    "were not read.")
                return
            }
            Object list = Pc.duck(labels, "getLabelsOnSpace", space)
            if (!(list instanceof Collection)) {
                node.failed("getLabelsOnSpace did not return a collection on this instance.")
                return
            }
            int count = 0
            Iterator<Object> labelCursor = ((Collection) list).iterator()
            while (labelCursor.hasNext()) {
                Object label = labelCursor.next()
                if (count >= CATEGORY_CAP) {
                    node.cappedAt(CATEGORY_CAP, "categories",
                        "the order SpaceLabelManager returned them in, which this report does not " +
                        "control and must not describe as alphabetical",
                        "The Edit space labels screen this section links to lists every category.")
                    break
                }
                count++
                String name = Pc.firstText(label, ["getName", "getDisplayTitle"])
                Nd entry = Nd.of("spaceCategory", name == null ? "Category without a name" : name)
                entry.ident(Pc.firstText(label, ["getId"]))
                String namespace = Pc.firstText(label, ["getNamespace"])
                if (namespace != null) {
                    entry.val(namespace)
                }
                node.add(entry)
            }
            if (count == 0) {
                node.absent("No category is set on this space.")
            }
        }
    }

    /* ---- The estate sweep -------------------------------------------------
     *
     * One row per space, ALL of them, in ONE query set. This is what the landing
     * page renders when no space was named. It replaced a picker that listed the
     * first 2000 of 5038 space names, which answers no question an administrator
     * has: a list of names at that scale is a scroll hunt, not a triage.
     *
     * Measured on the instance this was built against, 5038 spaces: the core
     * statement below runs in 46 ms and the four side statements in 0.7 ms
     * together. Running the per-space report instead, at 103 ms each, would be
     * about 8.6 minutes. That ratio is the whole argument for the sweep, and it
     * only holds because nothing here is per space: five statements, never 5038.
     *
     * Every column is a STORED fact. Nothing Confluence COMPUTES appears here -
     * no effective permission with its group expansion, no inherited theme - and
     * that is a rule rather than an omission. A sweep row says "worth looking at
     * here". The verdict is the per-space report's job, and every key in the
     * table links into it.
     *
     * No content is counted, no CQL is run and no search is issued, exactly as in
     * the rest of this file. */

    /* A safety limit, not a product decision. Completeness is the point of this
     * page, so the number is set far above any instance this is meant for; the
     * largest measured here is 5038. If it is ever reached the page says so, says
     * by which ORDER the rows were taken, and says how to reach what was cut. */
    static final int SWEEP_CAP = 20000

    /* The distinct namespaces of the two enumerable key-value stores. Bounded by
     * the number of apps rather than by the number of spaces, so this is a much
     * smaller population than the sweep itself. */
    static final int STORE_CAP = 5000

    static final List<String> SWEEP_SPACE_COLUMNS = [
        "spaceid", "spacekey", "spacename", "spacetype", "spacestatus", "spacedescid"]

    static final List<String> SWEEP_PERMISSION_COLUMNS = [
        "spaceid", "permtype", "permgroupname", "permusername", "permalluserssubject"]

    /* The join on p.spaceid is not decoration and dropping it is the trap this
     * comment exists to stop. SPACEPERMISSIONS also holds the GLOBAL permissions
     * of the instance, and those rows carry a NULL spaceid: measured here,
     * SYSTEMADMINISTRATOR, ADMINISTRATECONFLUENCE, USECONFLUENCE, CREATESPACE,
     * PERSONALSPACE and BROWSEALLGROUPMEMBERS, ten rows in total. A sweep that
     * counted rows per permtype without the spaceid join would present the
     * system-administrator right of the instance as a grant on some space.
     *
     * The three counts are one pass over the table rather than three, and they
     * use SUM(CASE ...) rather than COUNT(...) FILTER because FILTER is not
     * portable across the databases Confluence supports.
     *
     * The permission type is BOUND, not pasted: no value is interpolated into SQL
     * anywhere in this file and a constant is no exception to that. */
    static final String SWEEP_SQL =
        "SELECT s.spacekey, s.spacename, s.spacetype, s.spacestatus, s.spacedescid, " +
        "COALESCE(g.grants, 0) AS grantcount, " +
        "COALESCE(g.anongrants, 0) AS anongrants, " +
        "COALESCE(g.admingrants, 0) AS admingrants " +
        "FROM spaces s " +
        "LEFT JOIN (" +
        "SELECT p.spaceid AS sid, COUNT(*) AS grants, " +
        "SUM(CASE WHEN p.permgroupname IS NULL AND p.permusername IS NULL " +
        "AND p.permalluserssubject IS NULL THEN 1 ELSE 0 END) AS anongrants, " +
        "SUM(CASE WHEN p.permtype = ? THEN 1 ELSE 0 END) AS admingrants " +
        "FROM spacepermissions p WHERE p.spaceid IS NOT NULL GROUP BY p.spaceid" +
        ") g ON g.sid = s.spaceid " +
        "ORDER BY s.spacekey"

    static final List<String> SWEEP_READ = [
        "spacekey", "spacename", "spacetype", "spacestatus", "spacedescid",
        "grantcount", "anongrants", "admingrants"]

    /* The ordering the cap announcement has to name. It is the space key because
     * the key is what the table links on and what an administrator types; it is
     * also UNIQUE in SPACES, so the order is total and a second run cuts at the
     * same place rather than at an arbitrary one. */
    static final String SWEEP_ORDER = "space key"

    /* A space administrator is a SETSPACEPERMISSIONS grant. Verified against the
     * table on the instance rather than taken on trust: 5006 rows instance-wide,
     * every one of them carrying a spaceid, across 5005 distinct spaces. */
    static final String ADMIN_PERMISSION = "SETSPACEPERMISSIONS"

    /* A space CATEGORY is a label in the TEAM namespace on the space description,
     * and this predicate was read out of the running product rather than guessed.
     * SpaceLabelManagerImpl.getLabelsOnSpace, which the per-space report calls,
     * iterates the space description labels and keeps those passing
     * Namespace.isTeam; the Namespace enum carries the prefix strings "my" for
     * PERSONAL, "team" for TEAM, "global" for GLOBAL and "system" for SYSTEM, and
     * LABEL.NAMESPACE stores that prefix.
     *
     * Measured here: the only labels on any space description are my/favourite
     * rows, which are personal favourites and not categories. Counting those
     * would have reported categories on spaces that have none. */
    static final String CATEGORY_NAMESPACE = "team"

    static final String SWEEP_CATEGORY_SQL =
        "SELECT cl.contentid AS labelledcontent, COUNT(*) AS categorycount " +
        "FROM content_label cl JOIN label l ON l.labelid = cl.labelid " +
        "WHERE l.namespace = ? GROUP BY cl.contentid"

    /* CUSTOM_STYLESHEET is keyed by namespace, and for a space stylesheet that
     * namespace IS the space key. Read out of the product: CustomStylesheetEntity
     * carries the table annotation CUSTOM_STYLESHEET with the columns NAMESPACE
     * and CSS_CONTENT, and CustomStylesheetStore.getForSpace(String) passes the
     * space key straight through as the namespace with nothing prepended. The
     * reserved value _GLOBAL, a constant on that same entity, is the
     * instance-wide sheet and is skipped here.
     *
     * The table holds at most one row per space that has a sheet, so reading all
     * of it costs nothing. It is a SEPARATE statement rather than a join into the
     * sweep on purpose: this table arrived in an upgrade - the product still
     * ships CustomStylesheetBandanaToTableUpgradeTask - so on an older schema it
     * may be absent, and a join would take every other column down with it.
     * Separate, its absence costs this one column and says so. */
    static final String STYLESHEET_GLOBAL_NAMESPACE = "_GLOBAL"

    static final String SWEEP_STYLESHEET_SQL =
        "SELECT cs.namespace FROM custom_stylesheet cs"

    /* The two enumerable per-space property stores, read as their DISTINCT
     * namespaces. The per-space report reads three stores; the third, the content
     * properties on the space description, is deliberately NOT part of this
     * column, because on this instance it carries PERMISSIONS_LAST_MODIFIED_DATE
     * on 5007 of 5038 spaces. A column that says yes for almost every space sorts
     * nothing and triages nothing. The per-space report still reads it. */
    static final String SWEEP_PLUGIN_SETTING_SQL =
        "SELECT DISTINCT ps.namespace FROM plugin_setting ps ORDER BY ps.namespace"

    static final String SWEEP_BANDANA_SQL =
        "SELECT DISTINCT b.bandanacontext FROM bandana b ORDER BY b.bandanacontext"

    /* One side statement, reduced to the set of space keys it names. A failure
     * travels back rather than being swallowed, so the column it feeds can render
     * UNREADABLE instead of quietly reading as "no space uses this store". */
    private static Map<String, Object> storeKeys(Connection connection, String table,
                                                 List<String> columns, String sql, String label) {
        Map<String, Object> out = new LinkedHashMap<String, Object>()
        out.put("keys", new LinkedHashSet<String>())
        out.put("failure", null)
        Map<String, Object> shape = Db.shape(connection, table, columns)
        String problem = Db.shapeProblem(shape)
        if (problem != null) {
            out.put("failure", label + ": " + problem)
            return out
        }
        Map<String, Object> result = Db.query(connection, sql, [], [columns.get(0)], STORE_CAP)
        String failure = Pc.text(result.get("failure"))
        if (failure != null) {
            out.put("failure", label + ": " + failure)
            return out
        }
        if (Boolean.TRUE.equals(result.get("truncated"))) {
            out.put("failure", label + ": more than " + String.valueOf(STORE_CAP) + " namespaces are " +
                "stored, which is past this report's own cap, so this column would be incomplete " +
                "for some spaces and is not shown at all rather than shown wrong.")
            return out
        }
        Set<String> keys = (Set<String>) out.get("keys")
        Iterator<Map<String, String>> rowCursor = ((List<Map<String, String>>) result.get("rows")).iterator()
        while (rowCursor.hasNext()) {
            Map<String, String> row = rowCursor.next()
            String candidate = Pc.storeSpaceKey(row.get(columns.get(0)))
            if (candidate != null) {
                keys.add(candidate)
            }
        }
        return out
    }

    /* The sweep. Returns the rows, the per-column failures and the cap state.
     *
     * A failed side statement costs its own column and NOTHING else: the reason is
     * carried per column so the cell can render UNREADABLE and say why, rather
     * than reading as a measured zero. A column that could not be read and a
     * column that is genuinely zero are different answers and this report has one
     * job, which is never to merge them. */
    static Map<String, Object> sweep(Connection connection) {
        Map<String, Object> out = new LinkedHashMap<String, Object>()
        List<Map<String, String>> rows = new ArrayList<Map<String, String>>()
        Map<String, String> columnFailures = new LinkedHashMap<String, String>()
        out.put("rows", rows)
        out.put("columnFailures", columnFailures)
        out.put("failure", null)
        out.put("truncated", Boolean.FALSE)
        out.put("cap", Integer.valueOf(SWEEP_CAP))
        /* The ordering travels WITH the rows. A cap banner that names an ordering
         * the statement did not use is worse than one that names none, and the
         * only way to make that impossible is to stop the renderer from having to
         * know it. */
        out.put("order", SWEEP_ORDER)

        if (connection == null) {
            out.put("failure", "No database connection was available, so no space was read. This is " +
                "a failed read, not an instance without spaces.")
            return out
        }

        /* The two tables the sweep cannot do without. If either has moved, there
         * is no sweep at all and the page says which column is missing. */
        String problem = Db.shapeProblem(Db.shape(connection, "spaces", SWEEP_SPACE_COLUMNS))
        if (problem == null) {
            problem = Db.shapeProblem(Db.shape(connection, "spacepermissions", SWEEP_PERMISSION_COLUMNS))
        }
        if (problem != null) {
            out.put("failure", problem)
            return out
        }

        Map<String, Object> core = Db.query(connection, SWEEP_SQL, [ADMIN_PERMISSION], SWEEP_READ, SWEEP_CAP)
        String failure = Pc.text(core.get("failure"))
        if (failure != null) {
            out.put("failure", failure)
            return out
        }
        out.put("truncated", core.get("truncated"))

        /* Side statement 1 - the categories, keyed by the space description id. */
        Map<String, String> categories = new LinkedHashMap<String, String>()
        String categoryProblem = Db.shapeProblem(
            Db.shape(connection, "content_label", ["labelid", "contentid"]))
        if (categoryProblem == null) {
            categoryProblem = Db.shapeProblem(Db.shape(connection, "label", ["labelid", "namespace"]))
        }
        if (categoryProblem != null) {
            columnFailures.put("categories", categoryProblem)
        } else {
            Map<String, Object> found = Db.query(connection, SWEEP_CATEGORY_SQL, [CATEGORY_NAMESPACE],
                ["labelledcontent", "categorycount"], SWEEP_CAP)
            String categoryFailure = Pc.text(found.get("failure"))
            if (categoryFailure != null) {
                columnFailures.put("categories", categoryFailure)
            } else if (Boolean.TRUE.equals(found.get("truncated"))) {
                columnFailures.put("categories", "More than " + String.valueOf(SWEEP_CAP) + " spaces " +
                    "carry categories, which is past this report's own cap, so this column would be " +
                    "wrong for some spaces and is not shown at all.")
            } else {
                Iterator<Map<String, String>> descriptionRowCursor = ((List<Map<String, String>>) found.get("rows")).iterator()
                while (descriptionRowCursor.hasNext()) {
                    Map<String, String> row = descriptionRowCursor.next()
                    String content = Pc.text(row.get("labelledcontent"))
                    if (content != null) {
                        categories.put(content, Pc.orNa(row.get("categorycount")))
                    }
                }
            }
        }

        /* Side statement 2 - the custom stylesheets, keyed by space key. */
        Set<String> stylesheets = new LinkedHashSet<String>()
        String stylesheetProblem = Db.shapeProblem(
            Db.shape(connection, "custom_stylesheet", ["namespace", "css_content"]))
        if (stylesheetProblem != null) {
            columnFailures.put("stylesheet", stylesheetProblem)
        } else {
            Map<String, Object> found = Db.query(connection, SWEEP_STYLESHEET_SQL, [],
                ["namespace"], SWEEP_CAP)
            String stylesheetFailure = Pc.text(found.get("failure"))
            if (stylesheetFailure != null) {
                columnFailures.put("stylesheet", stylesheetFailure)
            } else if (Boolean.TRUE.equals(found.get("truncated"))) {
                columnFailures.put("stylesheet", "More than " + String.valueOf(SWEEP_CAP) + " custom " +
                    "stylesheets are stored, which is past this report's own cap, so this column " +
                    "would be wrong for some spaces and is not shown at all.")
            } else {
                Iterator<Map<String, String>> propertyRowCursor = ((List<Map<String, String>>) found.get("rows")).iterator()
                while (propertyRowCursor.hasNext()) {
                    Map<String, String> row = propertyRowCursor.next()
                    String namespace = Pc.text(row.get("namespace"))
                    if (namespace != null && !STYLESHEET_GLOBAL_NAMESPACE.equals(namespace)) {
                        stylesheets.add(namespace)
                    }
                }
            }
        }

        /* Side statements 3 and 4 - the two enumerable property stores. Either one
         * failing costs the whole column, because "one store said no and the other
         * was not read" is not an answer about a space. */
        Map<String, Object> pluginStore = storeKeys(connection, "plugin_setting",
            ["namespace", "setting_key"], SWEEP_PLUGIN_SETTING_SQL, "Plugin settings")
        Map<String, Object> bandanaStore = storeKeys(connection, "bandana",
            ["bandanacontext", "bandanakey"], SWEEP_BANDANA_SQL, "Bandana")
        String pluginFailure = Pc.text(pluginStore.get("failure"))
        String bandanaFailure = Pc.text(bandanaStore.get("failure"))
        if (pluginFailure != null || bandanaFailure != null) {
            columnFailures.put("appconfig",
                (pluginFailure == null ? "" : pluginFailure + " ") +
                (bandanaFailure == null ? "" : bandanaFailure))
        }
        Set<String> pluginKeys = (Set<String>) pluginStore.get("keys")
        Set<String> bandanaKeys = (Set<String>) bandanaStore.get("keys")

        Iterator<Map<String, String>> rowCursor = ((List<Map<String, String>>) core.get("rows")).iterator()
        while (rowCursor.hasNext()) {
            Map<String, String> row = rowCursor.next()
            String key = Pc.text(row.get("spacekey"))
            Map<String, String> entry = new LinkedHashMap<String, String>()
            entry.put("key", key)
            entry.put("name", row.get("spacename"))
            entry.put("type", row.get("spacetype"))
            entry.put("status", row.get("spacestatus"))
            entry.put("grants", Pc.orNa(row.get("grantcount")))
            entry.put("anon", Pc.orNa(row.get("anongrants")))
            entry.put("admins", Pc.orNa(row.get("admingrants")))
            String descid = Pc.text(row.get("spacedescid"))
            /* A space with no space description row cannot carry a category, and
             * that is a measured absence rather than an unread one: the join key
             * itself does not exist. */
            String categoryCount = descid == null ? null : Pc.text(categories.get(descid))
            entry.put("categories", categoryCount == null ? "0" : categoryCount)
            entry.put("stylesheet", key != null && stylesheets.contains(key) ? "1" : "0")
            List<String> stores = new ArrayList<String>()
            if (key != null && pluginKeys.contains(key)) {
                stores.add("plugin settings")
            }
            if (key != null && bandanaKeys.contains(key)) {
                stores.add("Bandana")
            }
            entry.put("appconfig", stores.join(", "))
            entry.put("appconfigCount", String.valueOf(stores.size()))
            rows.add(entry)
        }
        return out
    }
}

/* =============================================================================
 * Minimal report
 *
 * The reduced report: per space the columns of the requirement, for the minimal
 * table on the selected overview page (see MinimalReport). Everything but
 * the macro columns is a STORED fact and read by set-based statements over the
 * whole estate, like the sweep: one statement per column family, none per space.
 *
 * The three macro columns come from the macro usage scan of confluenceDCappFootprint,
 * copied here so this endpoint does not depend on that one being installed: the
 * macro names of every app that is not system-provided (module descriptors and the
 * instance-wide macro catalogue), the native user macros, and one MacroUsageQuery
 * over the content index per name, reading the space key of every hit. It runs once
 * per request over the whole instance, never once per space.
 *
 * The footprint measured that scan on Confluence 10. Every type it needs beyond the
 * ones this file already imports is resolved by name, so on a Confluence without
 * them this file still compiles and the three columns say "not measured".
 * ========================================================================== */

class MinimalScan {

    static final int CAP = 20000
    static final int DESCRIPTION_CLAMP = 1000
    static final long MACRO_BUDGET_MS = 120000L
    static final String PAGE_TYPE = "PAGE"
    static final String CURRENT = "current"

    static final String SPACE_SQL =
        "SELECT s.spacekey, s.spacename FROM spaces s ORDER BY s.spacekey"

    /* SPACES.SPACEDESCID is the content row of the space description; its body is the description. */
    static final String DESCRIPTION_SQL =
        "SELECT s.spacekey, b.body FROM spaces s JOIN bodycontent b ON b.contentid = s.spacedescid"

    /* A category is a label in the team namespace on the space description, as in the sweep. */
    static final String CATEGORY_SQL =
        "SELECT s.spacekey, l.name FROM spaces s JOIN content_label cl ON cl.contentid = s.spacedescid " +
        "JOIN label l ON l.labelid = cl.labelid WHERE l.namespace = ?"

    /* A space administrator is a SETSPACEPERMISSIONS grant, to a group or to a user. The display
     * name is a scalar aggregate for the reason given at CREATOR_DISPLAY in confluenceDCspaceInfo. */
    static final String ADMIN_SQL =
        "SELECT s.spacekey, p.permgroupname, p.permusername, su.username, " +
        "(SELECT MAX(dc.display_name) FROM cwd_user dc WHERE dc.lower_user_name = LOWER(su.username)) AS userdisplay " +
        "FROM spacepermissions p JOIN spaces s ON s.spaceid = p.spaceid " +
        "LEFT JOIN user_mapping su ON su.user_key = p.permusername WHERE p.permtype = ?"

    /* Current pages, counted as confluenceDCspaceInfo counts them. */
    static final String PAGE_SQL =
        "SELECT s.spacekey, COUNT(c.contentid) AS pages FROM spaces s JOIN content c ON c.spaceid = s.spaceid " +
        "WHERE c.contenttype = ? AND c.content_status = ? AND c.prevver IS NULL GROUP BY s.spacekey"

    /* One side statement into a map of space key to values. A failure costs its columns and says why. */
    static Map<String, Object> side(Connection connection, Map<String, List<String>> shapes, String sql,
                                    List<String> arguments, List<String> columns) {
        Map<String, Object> out = new LinkedHashMap<String, Object>()
        out.put("rows", new ArrayList<Map<String, String>>())
        out.put("failure", null)
        Iterator<Map.Entry<String, List<String>>> shapeCursor = shapes.entrySet().iterator()
        while (shapeCursor.hasNext()) {
            Map.Entry<String, List<String>> shape = shapeCursor.next()
            String problem = Db.shapeProblem(Db.shape(connection, shape.getKey(), shape.getValue()))
            if (problem != null) {
                out.put("failure", problem)
                return out
            }
        }
        Map<String, Object> found = Db.query(connection, sql, arguments, columns, CAP)
        if (Pc.text(found.get("failure")) != null) {
            out.put("failure", found.get("failure"))
        } else if (Boolean.TRUE.equals(found.get("truncated"))) {
            out.put("failure", "More than " + String.valueOf(CAP) + " rows, past this report's own cap.")
        } else {
            out.put("rows", found.get("rows"))
        }
        return out
    }

    static Map<String, Object> failedValue(Object failure) {
        return [state: "failed", note: String.valueOf(failure)] as Map<String, Object>
    }

    /* Every space, or the one named, with its stored values. keys is the complete key list,
     * or null when the space list could not be read. */
    static Map<String, Object> rows(Connection connection, String onlyKey) {
        Map<String, Object> out = new LinkedHashMap<String, Object>()
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>()
        out.put("rows", rows)
        out.put("keys", null)
        out.put("failure", null)
        if (connection == null) {
            out.put("failure", "No database connection was available, so no space was read.")
            return out
        }
        Map<String, Object> spaces = side(connection, [spaces: ["spacekey", "spacename"]], SPACE_SQL, [],
            ["spacekey", "spacename"])
        if (spaces.get("failure") != null) {
            out.put("failure", spaces.get("failure"))
            return out
        }
        Map<String, Object> descriptions = side(connection, [spaces: ["spacekey", "spacedescid"], bodycontent: ["contentid", "body"]],
            DESCRIPTION_SQL, [], ["spacekey", "body"])
        Map<String, Object> categories = side(connection,
            [spaces: ["spacekey", "spacedescid"], content_label: ["labelid", "contentid"], label: ["labelid", "name", "namespace"]],
            CATEGORY_SQL, [Scan.CATEGORY_NAMESPACE], ["spacekey", "name"])
        Map<String, Object> admins = side(connection,
            [spacepermissions: ["spaceid", "permtype", "permgroupname", "permusername"], user_mapping: ["user_key", "username"],
             cwd_user: ["lower_user_name", "display_name"]],
            ADMIN_SQL, [Scan.ADMIN_PERMISSION], ["spacekey", "permgroupname", "permusername", "username", "userdisplay"])
        Map<String, Object> pages = side(connection, [content: ["contentid", "spaceid", "contenttype", "content_status", "prevver"]],
            PAGE_SQL, [PAGE_TYPE, CURRENT], ["spacekey", "pages"])

        Map<String, String> descriptionOf = new HashMap<String, String>()
        Iterator<Map<String, String>> rowCursor = ((List<Map<String, String>>) descriptions.get("rows")).iterator()
        while (rowCursor.hasNext()) {
            Map<String, String> row = rowCursor.next()
            String text = Cx.plainText(row.get("body"))
            descriptionOf.put(row.get("spacekey"), text.length() > DESCRIPTION_CLAMP ? text.substring(0, DESCRIPTION_CLAMP) + " [...]" : text)
        }
        Map<String, List<String>> categoryOf = new HashMap<String, List<String>>()
        Iterator<Map<String, String>> categoriesRowCursor = ((List<Map<String, String>>) categories.get("rows")).iterator()
        while (categoriesRowCursor.hasNext()) {
            Map<String, String> row = categoriesRowCursor.next()
            addTo(categoryOf, row.get("spacekey"), Pc.text(row.get("name")))
        }
        Map<String, List<String>> adminOf = new HashMap<String, List<String>>()
        Iterator<Map<String, String>> adminsRowCursor = ((List<Map<String, String>>) admins.get("rows")).iterator()
        while (adminsRowCursor.hasNext()) {
            Map<String, String> row = adminsRowCursor.next()
            String group = Pc.text(row.get("permgroupname"))
            String user = Pc.text(row.get("userdisplay"))
            if (user == null) { user = Pc.text(row.get("username")) }
            if (user == null) { user = Pc.text(row.get("permusername")) }
            addTo(adminOf, row.get("spacekey"), group != null ? group : user)
        }
        Map<String, String> pagesOf = new HashMap<String, String>()
        Iterator<Map<String, String>> pagesRowCursor = ((List<Map<String, String>>) pages.get("rows")).iterator()
        while (pagesRowCursor.hasNext()) {
            Map<String, String> row = pagesRowCursor.next()
            pagesOf.put(row.get("spacekey"), Pc.text(row.get("pages")))
        }

        Set<String> keys = new LinkedHashSet<String>()
        Iterator<Map<String, String>> spacesRowCursor = ((List<Map<String, String>>) spaces.get("rows")).iterator()
        while (spacesRowCursor.hasNext()) {
            Map<String, String> row = spacesRowCursor.next()
            String key = Pc.text(row.get("spacekey"))
            if (key == null) {
                continue
            }
            keys.add(key)
            if (onlyKey != null && !onlyKey.equalsIgnoreCase(key)) {
                continue
            }
            Map<String, Object> values = new LinkedHashMap<String, Object>()
            values.put("key", [value: key])
            values.put("name", [value: row.get("spacename")])
            values.put("description", descriptions.get("failure") != null ? failedValue(descriptions.get("failure"))
                : textValue(descriptionOf.get(key)))
            values.put("category", categories.get("failure") != null ? failedValue(categories.get("failure"))
                : listValue(categoryOf.get(key)))
            values.put("admins", admins.get("failure") != null ? failedValue(admins.get("failure"))
                : listValue(adminOf.get(key)))
            values.put("pages", pages.get("failure") != null ? failedValue(pages.get("failure"))
                : [value: pagesOf.containsKey(key) ? pagesOf.get(key) : "0"])
            Map<String, Object> entry = new LinkedHashMap<String, Object>()
            entry.put("space", [key: key, name: row.get("spacename")])
            entry.put("minimal", values)
            rows.add(entry)
        }
        out.put("keys", keys)
        return out
    }

    static void addTo(Map<String, List<String>> target, String key, String value) {
        if (key == null || value == null) {
            return
        }
        List<String> list = target.get(key)
        if (list == null) {
            list = new ArrayList<String>()
            target.put(key, list)
        }
        if (!list.contains(value)) {
            list.add(value)
            list.sort(String.CASE_INSENSITIVE_ORDER)
        }
    }

    static Map<String, Object> textValue(String text) {
        return text == null || text.trim().isEmpty() ? [state: "absent"] as Map<String, Object> : [value: text] as Map<String, Object>
    }

    static Map<String, Object> listValue(List<String> values) {
        return values == null || values.isEmpty() ? [state: "absent"] as Map<String, Object> : [value: values] as Map<String, Object>
    }

    /* ---- the macro usage scan ------------------------------------------------ */

    static final String QUERY = "com.atlassian.confluence.search.v2.query.MacroUsageQuery"
    static final String METADATA_SOURCE = "com.atlassian.confluence.macro.browser.MacroMetadataSource"
    static final String CATALOG = "com.atlassian.confluence.macro.browser.MacroMetadataManager"
    static final String ACCESSOR = "com.atlassian.plugin.PluginAccessor"
    static final String PLUGIN_METADATA = "com.atlassian.plugin.metadata.PluginMetadataManager"
    static final String USER_MACROS = "com.atlassian.confluence.renderer.UserMacroLibrary"

    static Object invoke(Object target, String method, Object[] arguments) {
        return InvokerHelper.invokeMethod(target, method, arguments)
    }

    static String text(Object value) {
        return value == null ? null : Pc.text(value.toString())
    }

    /* Macro names per plugin key from the instance-wide catalogue, as MacroCatalog in the footprint. */
    static Map<String, Set<String>> catalog(List<String> gaps) {
        Map<String, Set<String>> byPlugin = new HashMap<String, Set<String>>()
        try {
            Object manager = ComponentLocator.getComponent(Class.forName(CATALOG))
            Object all = manager == null ? null : invoke(manager, "getAllMacroMetadata", new Object[0])
            if (!(all instanceof Collection)) {
                gaps.add("the macro catalogue gave no list")
                return byPlugin
            }
            Iterator<Object> catalogEntryCursor = ((Collection) all).iterator()
            while (catalogEntryCursor.hasNext()) {
                Object entry = catalogEntryCursor.next()
                String name = null
                String plugin = null
                try {
                    name = text(invoke(entry, "getMacroName", new Object[0]))
                    plugin = text(invoke(entry, "getPluginKey", new Object[0]))
                } catch (Throwable ignored) {
                    continue
                }
                if (name != null && plugin != null) {
                    if (!byPlugin.containsKey(plugin)) {
                        byPlugin.put(plugin, new LinkedHashSet<String>())
                    }
                    byPlugin.get(plugin).add(name)
                }
            }
        } catch (Throwable error) {
            gaps.add("the macro catalogue could not be read (" + Db.why(error) + ")")
        }
        return byPlugin
    }

    /* Per space key: the apps with a used macro, the distinct app macros and the distinct user
     * macros used there. state is measured, partial (a lower bound: budget or a failed name) or
     * failed (nothing measured, note says why). */
    static Map<String, Object> macros(long budgetMs) {
        Map<String, Object> out = new LinkedHashMap<String, Object>()
        Map<String, Set<String>> apps = new HashMap<String, Set<String>>()
        Map<String, Set<String>> appMacros = new HashMap<String, Set<String>>()
        Map<String, Set<String>> userMacros = new HashMap<String, Set<String>>()
        out.put("state", "failed")
        out.put("note", null)
        out.put("apps", apps)
        out.put("appMacros", appMacros)
        out.put("userMacros", userMacros)
        long deadline = budgetMs <= 0 ? Long.MAX_VALUE : System.currentTimeMillis() + budgetMs

        java.lang.reflect.Constructor queryConstructor
        SearchManager searchManager
        try {
            queryConstructor = Class.forName(QUERY).getConstructor(String)
            searchManager = ComponentLocator.getComponent(SearchManager)
        } catch (Throwable error) {
            out.put("note", "this Confluence offers no macro usage query (" + Db.why(error) + ")")
            return out
        }
        if (searchManager == null) {
            out.put("note", "the search manager is not available")
            return out
        }

        List<String> gaps = new ArrayList<String>()
        Map<String, Set<String>> owners = new LinkedHashMap<String, Set<String>>()
        try {
            Object accessor = ComponentLocator.getComponent(Class.forName(ACCESSOR))
            Object pluginMetadata = null
            try {
                pluginMetadata = ComponentLocator.getComponent(Class.forName(PLUGIN_METADATA))
            } catch (Throwable ignored) {
                pluginMetadata = null
            }
            Class sourceType = null
            try {
                sourceType = Class.forName(METADATA_SOURCE)
            } catch (Throwable ignored) {
                sourceType = null
            }
            Map<String, Set<String>> catalogNames = catalog(gaps)
            Object plugins = invoke(accessor, "getPlugins", new Object[0])
            Iterator<Object> installedPluginCursor = ((Collection) plugins).iterator()
            while (installedPluginCursor.hasNext()) {
                Object plugin = installedPluginCursor.next()
                String key = text(invoke(plugin, "getKey", new Object[0]))
                Object system = null
                try {
                    system = pluginMetadata == null ? null : invoke(pluginMetadata, "isSystemProvided", [plugin] as Object[])
                } catch (Throwable ignored) {
                    system = null
                }
                if (Boolean.TRUE.equals(system)) {
                    continue
                }
                String appName = text(invoke(plugin, "getName", new Object[0]))
                if (appName == null) {
                    appName = key
                }
                Set<String> names = new LinkedHashSet<String>()
                Object descriptors = null
                try {
                    descriptors = invoke(plugin, "getModuleDescriptors", new Object[0])
                } catch (Throwable ignored) {
                    descriptors = null
                }
                if (descriptors instanceof Collection && sourceType != null) {
                    Iterator<Object> pluginDescriptorCursor = ((Collection) descriptors).iterator()
                    while (pluginDescriptorCursor.hasNext()) {
                        Object descriptor = pluginDescriptorCursor.next()
                        if (!sourceType.isInstance(descriptor)) {
                            continue
                        }
                        String name = null
                        try {
                            Object metadata = invoke(descriptor, "getMacroMetadata", new Object[0])
                            name = metadata == null ? null : text(invoke(metadata, "getMacroName", new Object[0]))
                        } catch (Throwable ignored) {
                            name = null
                        }
                        if (name == null) {
                            name = text(invoke(descriptor, "getKey", new Object[0]))
                        }
                        if (name != null) {
                            names.add(name)
                        }
                    }
                }
                if (key != null && catalogNames.containsKey(key)) {
                    names.addAll(catalogNames.get(key))
                }
                Iterator<String> nameCursor = names.iterator()
                while (nameCursor.hasNext()) {
                    String name = nameCursor.next()
                    if (!owners.containsKey(name)) {
                        owners.put(name, new LinkedHashSet<String>())
                    }
                    owners.get(name).add(appName)
                }
            }
        } catch (Throwable error) {
            out.put("note", "the installed apps could not be read (" + Db.why(error) + ")")
            return out
        }

        Set<String> userNames = new LinkedHashSet<String>()
        try {
            Object library = ComponentLocator.getComponent(Class.forName(USER_MACROS))
            Object configured = library == null ? null : invoke(library, "getMacros", new Object[0])
            if (configured instanceof Map) {
                Iterator<?> entryCursor = ((Map) configured).entrySet().iterator()
                while (entryCursor.hasNext()) {
                    Object entry = entryCursor.next()
                    Map.Entry pair = (Map.Entry) entry
                    String name = null
                    try {
                        name = pair.getValue() == null ? null : text(invoke(pair.getValue(), "getName", new Object[0]))
                    } catch (Throwable ignored) {
                        name = null
                    }
                    if (name == null) {
                        name = text(pair.getKey())
                    }
                    if (name != null) {
                        userNames.add(name)
                    }
                }
            } else {
                gaps.add("the user macro library gave no list")
            }
        } catch (Throwable error) {
            gaps.add("the user macros could not be read (" + Db.why(error) + ")")
        }

        final String spaceKeyField = SearchFieldMappings.SPACE_KEY.getName()
        final Set<String> requestedFields = new LinkedHashSet<String>()
        requestedFields.add(spaceKeyField)
        Set<String> scanNames = new LinkedHashSet<String>(owners.keySet())
        scanNames.addAll(userNames)
        Map<String, Set<String>> spacesOf = new HashMap<String, Set<String>>()
        int failedNames = 0
        int skippedNames = 0
        Iterator<String> scanNameCursor = scanNames.iterator()
        while (scanNameCursor.hasNext()) {
            String name = scanNameCursor.next()
            if (System.currentTimeMillis() > deadline) {
                skippedNames++
                continue
            }
            final Set<String> spaces = new HashSet<String>()
            try {
                searchManager.scan(
                    Collections.singletonList(Index.CONTENT),
                    (SearchQuery) queryConstructor.newInstance(name),
                    requestedFields,
                    new java.util.function.Consumer<Map<String, String[]>>() {
                        @Override
                        void accept(Map<String, String[]> document) {
                            String spaceKey = Cw.firstIndexValue(document, spaceKeyField)
                            if (spaceKey != null && !spaceKey.trim().isEmpty()) {
                                spaces.add(spaceKey.trim())
                            }
                        }
                    }
                )
                spacesOf.put(name, spaces)
            } catch (Throwable ignored) {
                failedNames++
            }
        }

        Iterator<Map.Entry<String, Set<String>>> ownerCursor = owners.entrySet().iterator()
        while (ownerCursor.hasNext()) {
            Map.Entry<String, Set<String>> owner = ownerCursor.next()
            Iterator<String> spaceCursor = (spacesOf.get(owner.getKey()) ?: new HashSet<String>()).iterator()
            while (spaceCursor.hasNext()) {
                String space = spaceCursor.next()
                addSet(appMacros, space, owner.getKey())
                Iterator<String> appCursor = owner.getValue().iterator()
                while (appCursor.hasNext()) {
                    String app = appCursor.next()
                    addSet(apps, space, app)
                }
            }
        }
        Iterator<String> userNameCursor = userNames.iterator()
        while (userNameCursor.hasNext()) {
            String name = userNameCursor.next()
            Iterator<String> macroSpaceCursor = (spacesOf.get(name) ?: new HashSet<String>()).iterator()
            while (macroSpaceCursor.hasNext()) {
                String space = macroSpaceCursor.next()
                addSet(userMacros, space, name)
            }
        }

        if (skippedNames > 0) {
            gaps.add(String.valueOf(skippedNames) + " macro name(s) not scanned within the " +
                String.valueOf(budgetMs / 1000L) + " s budget")
        }
        if (failedNames > 0) {
            gaps.add(String.valueOf(failedNames) + " macro name(s) whose scan failed")
        }
        out.put("state", gaps.isEmpty() ? "measured" : "partial")
        out.put("note", gaps.isEmpty() ? null : gaps.join("; "))
        return out
    }

    static void addSet(Map<String, Set<String>> target, String key, String value) {
        if (!target.containsKey(key)) {
            target.put(key, new TreeSet<String>(String.CASE_INSENSITIVE_ORDER))
        }
        target.get(key).add(value)
    }

    /* The three macro columns of one space, from one scan. */
    static void addMacros(Map<String, Object> values, String key, Map<String, Object> scan) {
        String state = String.valueOf(scan.get("state"))
        if (state == "failed") {
            Map<String, Object> missing = [state: "notMeasured", note: scan.get("note")] as Map<String, Object>
            values.put("apps", missing)
            values.put("appMacros", missing)
            values.put("userMacros", missing)
            return
        }
        Set<String> apps = ((Map<String, Set<String>>) scan.get("apps")).get(key)
        Set<String> appMacros = ((Map<String, Set<String>>) scan.get("appMacros")).get(key)
        Set<String> userMacros = ((Map<String, Set<String>>) scan.get("userMacros")).get(key)
        String shownState = state == "partial" ? "partial" : "read"
        values.put("apps", apps == null || apps.isEmpty()
            ? [state: state == "partial" ? "partial" : "absent", value: ""] as Map<String, Object>
            : [state: shownState, value: new ArrayList<String>(apps), note: scan.get("note")] as Map<String, Object>)
        values.put("appMacros", [state: shownState, value: String.valueOf(appMacros == null ? 0 : appMacros.size()),
            note: scan.get("note")] as Map<String, Object>)
        values.put("userMacros", [state: shownState, value: String.valueOf(userMacros == null ? 0 : userMacros.size()),
            note: scan.get("note")] as Map<String, Object>)
    }

    /* GET ?report=minimal. With space= one space, without it every space. A read; it never
     * writes. The bulk export reads every space once and posts each row on its own. */
    static Object respond(Class responseClass, Report report, Object executorFactory, String executorFailure,
                          String spaceKey, String format, long started) {
        Map<String, Object> read
        if (executorFactory == null) {
            read = [failure: executorFailure, rows: [], keys: null] as Map<String, Object>
        } else {
            try {
                read = (Map<String, Object>) Db.withConnection(executorFactory, { Connection connection -> rows(connection, spaceKey) })
            } catch (Throwable error) {
                read = [failure: "The read-only connection failed: " + Db.why(error), rows: [], keys: null] as Map<String, Object>
            }
        }
        if (read.get("failure") != null) {
            Map<String, Object> failed = [ok: false, error: String.valueOf(read.get("failure")) +
                " This is a failed read, not an instance without spaces."] as Map<String, Object>
            return Http.build(responseClass, 500, JsonOutput.prettyPrint(JsonOutput.toJson(failed)), Http.JSON, null)
        }
        List<Map<String, Object>> rows = (List<Map<String, Object>>) read.get("rows")
        if (spaceKey != null && rows.isEmpty()) {
            Map<String, Object> missing = [ok: false, error: "No space with key " + spaceKey + " was found."] as Map<String, Object>
            return Http.build(responseClass, 404, JsonOutput.prettyPrint(JsonOutput.toJson(missing)), Http.JSON, null)
        }
        Map<String, Object> scan = macros(MACRO_BUDGET_MS)
        Iterator<Map<String, Object>> rowCursor = rows.iterator()
        while (rowCursor.hasNext()) {
            Map<String, Object> row = rowCursor.next()
            Map<String, Object> values = (Map<String, Object>) row.get("minimal")
            addMacros(values, Pc.text(((Map) row.get("space")).get("key")), scan)
        }
        String generatedAt = Pc.timestamp()
        if (format == "csv") {
            return Http.ok(responseClass, MinimalReport.csv("confluence", rows), Http.CSV)
        }
        if (format == "json") {
            Map<String, Object> payload = MinimalReport.payload("confluence", generatedAt,
                [title: report.instanceTitle, baseUrl: report.instanceBaseUrl, confluenceVersion: report.confluenceVersion],
                [macroScan: [state: scan.get("state"), note: scan.get("note")]] as Map<String, Object>,
                "space", spaceKey != null, rows, started)
            return Http.ok(responseClass, JsonOutput.prettyPrint(JsonOutput.toJson(payload)), Http.JSON)
        }
        return Http.ok(responseClass, MinimalReport.htmlPage("confluence", report.instanceBaseUrl,
            "Confluence spaces, minimal report", generatedAt, rows), Http.HTML)
    }

    /* Every space key of the instance, for marking overview rows of spaces that are gone.
     * Null when the list could not be read: an incomplete list marks nothing. */
    static Set<String> existingKeys(Connection connection) {
        Map<String, Object> spaces = side(connection, [spaces: ["spacekey"]], "SELECT s.spacekey FROM spaces s", [], ["spacekey"])
        if (spaces.get("failure") != null) {
            return null
        }
        Set<String> keys = new HashSet<String>()
        Iterator<Map<String, String>> existingSpaceRowCursor = ((List<Map<String, String>>) spaces.get("rows")).iterator()
        while (existingSpaceRowCursor.hasNext()) {
            Map<String, String> row = existingSpaceRowCursor.next()
            if (Pc.text(row.get("spacekey")) != null) {
                keys.add(row.get("spacekey"))
            }
        }
        return keys
    }
}

/* =============================================================================
 * REST Endpoint
 *
 * The two-argument closure form is the one MEASURED on this instance: the
 * reachability probe that preceded this file runs as a GET with (queryParams,
 * body) on groovyrunner 10.16.0 and Confluence 10.2.14. The body is unused and
 * unread here.
 * ========================================================================== */

spaceConfig(
    httpMethod: "GET",
    groups: ["confluence-administrators"]
) { queryParams, body ->

    long started = System.currentTimeMillis()

    /* ---- JAX-RS Response, resolved at runtime (javax / jakarta neutral) --- */

    Class responseClass = Http.resolveResponseClass()

    /* ---- Parameters ------------------------------------------------------ */

    String spaceKey = Pc.stringParam(queryParams, "space", null)
    String format = Pc.stringParam(queryParams, "format", "html").toLowerCase(Locale.ROOT)
    String depth = Pc.stringParam(queryParams, "depth", "collapsed").toLowerCase(Locale.ROOT)
    boolean withValues = Pc.booleanParam(queryParams, "values", false)
    boolean expandAll = depth == "full"

    Map<String, Object> activeParams = [
        space: spaceKey,
        format: format == "html" ? null : format,
        depth: expandAll ? "full" : null,
        values: withValues ? "true" : null
    ] as LinkedHashMap

    /* ---- Instance identity ----------------------------------------------- */

    Report report = new Report()

    /* SAL's ApplicationProperties answers the address, the version and the
     * display name in one component. It is not on the list of types measured
     * acquirable on this instance, so it is obtained by name and read through the
     * invoker, with the Confluence settings as the fallback for the two values it
     * shares with them. */
    try {
        Class propertiesType = Class.forName("com.atlassian.sal.api.ApplicationProperties")
        Object applicationProperties = ComponentLocator.getComponent(propertiesType)
        if (applicationProperties != null) {
            report.instanceBaseUrl = Pc.firstText(applicationProperties, ["getBaseUrl"])
            report.instanceTitle = Pc.firstText(applicationProperties, ["getDisplayName"])
            report.confluenceVersion = Pc.firstText(applicationProperties, ["getVersion"])
        }
    } catch (Throwable error) {
        report.globalDiagnostics.add("The application properties could not be read: " + Db.why(error))
    }

    if (report.instanceBaseUrl == null || report.instanceTitle == null) {
        try {
            Object settings = ComponentLocator.getComponent(
                Class.forName("com.atlassian.confluence.setup.settings.SettingsManager"))
            Object global = Pc.duck(settings, "getGlobalSettings", null)
            if (report.instanceBaseUrl == null) {
                report.instanceBaseUrl = Pc.firstText(global, ["getBaseUrl"])
            }
            if (report.instanceTitle == null) {
                report.instanceTitle = Pc.firstText(global, ["getSiteTitle"])
            }
        } catch (Throwable error) {
            report.globalDiagnostics.add("The global settings could not be read: " + Db.why(error))
        }
    }

    /* Without a base URL there is no deep link to build. Dl returns null for every
     * shape, every node falls back to its navigation note, and the report says
     * what happened rather than emitting relative addresses that work only from
     * one page. */
    if (Pc.text(report.instanceBaseUrl) == null) {
        report.globalDiagnostics.add("The base URL of this instance could not be read, so no deep " +
            "link could be built. Every item below states its navigation path in words instead.")
    }
    Dl links = new Dl(report.instanceBaseUrl)

    /* ---- The read-only database executor ---------------------------------- */

    Map<String, Object> executor = Db.factory()
    Object executorFactory = executor.get("factory")
    String executorFailure = Pc.text(executor.get("failure"))

    /* ---- Minimal report: its own representation, inventory and full report untouched */

    if (Pc.stringParam(queryParams, "report", "full").toLowerCase(Locale.ROOT) == "minimal") {
        return MinimalScan.respond(responseClass, report, executorFactory, executorFailure, spaceKey, format, started)
    }

    /* ---- No space named: sweep the whole estate ---------------------------
     *
     * Not a picker any more. One row per space, all of them, carrying the stored
     * facts an administrator triages on, with every key linking into the report
     * for that space. Five statements in one read-only connection - measured at
     * 47 ms for 5038 spaces - and not one of them per space. */

    if (spaceKey == null) {
        Map<String, Object> estate = null
        if (executorFactory == null) {
            /* An estate that could not be read and an instance without spaces
             * must not look alike, so the failure travels into the page as a
             * failure rather than as an empty table. */
            estate = Scan.sweep(null)
            estate.put("failure", executorFailure)
        } else {
            try {
                estate = (Map<String, Object>) Db.withConnection(executorFactory) { Connection connection ->
                    return Scan.sweep(connection)
                }
            } catch (Throwable error) {
                estate = Scan.sweep(null)
                estate.put("failure", "The estate could not be read: " + Db.why(error) +
                    ". This is a failed read, not an instance without spaces.")
            }
            if (estate == null) {
                /* The executor returned without handing back a result. That is
                 * not an empty estate either, and saying so is the difference
                 * between a report and a guess. */
                estate = Scan.sweep(null)
                estate.put("failure", "The read-only executor returned no result at all, so no " +
                    "space was read. This is a failed read, not an instance without spaces.")
            }
        }
        /* The export log marks what was exported before, for every administrator.
         * A log that cannot be read is said on the page; it never shows every space
         * as not exported. */
        List<Map<String, String>> logRows = (List<Map<String, String>>) estate.get("rows")
        if (estate.get("failure") == null && logRows != null && !logRows.isEmpty()) {
            Map<String, Object> logStore = exportLogStore()
            if (logStore.get("ok") != Boolean.TRUE) {
                report.globalDiagnostics.add("The export log is not available, so no space is marked from it: " +
                    String.valueOf(logStore.get("error")) + " The overview check of the bulk export still works.")
            } else {
                List<String> keys = new ArrayList<String>()
                Iterator<Map<String, String>> uncategorisedRowCursor = logRows.iterator()
                while (uncategorisedRowCursor.hasNext()) {
                    Map<String, String> row = uncategorisedRowCursor.next()
                    keys.add(row.get("key"))
                }
                Map<String, Object> logRead = ExportLog.read(logStore.get("settings"), "confluence", keys)
                Map<String, Map<String, Object>> logEntries = (Map<String, Map<String, Object>>) logRead.get("entries")
                Iterator<Map<String, String>> orderedRowCursor = logRows.iterator()
                while (orderedRowCursor.hasNext()) {
                    Map<String, String> row = orderedRowCursor.next()
                    Map<String, Object> logEntry = row.get("key") == null ? null : logEntries.get(row.get("key"))
                    if (logEntry != null) {
                        row.put("logLabel", ExportLog.label(logEntry))
                        row.put("logDetail", ExportLog.detail(logEntry))
                    }
                }
                String logFailures = ExportLog.failureLine((List<String>) logRead.get("failures"), "space")
                if (logFailures != null) {
                    report.globalDiagnostics.add(logFailures)
                }
            }
        }
        report.executionMs = System.currentTimeMillis() - started
        return Http.ok(responseClass, Render.estate(report, estate, ""), Http.HTML)
    }

    /* ---- Components ------------------------------------------------------- */

    /* Each one is acquired on its own. A component that is missing costs the
     * sections that need it and nothing else, and the report says which. */
    SpaceService spaceService = null
    ExtendedPluginSettingsFactory settingsFactory = null
    PageTemplateManager pageTemplateManager = null
    ThemeManager themeManager = null
    SpaceLabelManager spaceLabelManager = null

    try {
        spaceService = ComponentLocator.getComponent(SpaceService.class)
    } catch (Throwable error) {
        report.globalDiagnostics.add("SpaceService could not be obtained: " + Db.why(error))
    }
    try {
        settingsFactory = ComponentLocator.getComponent(ExtendedPluginSettingsFactory.class)
    } catch (Throwable error) {
        report.globalDiagnostics.add(
            "ExtendedPluginSettingsFactory could not be obtained: " + Db.why(error))
    }
    try {
        pageTemplateManager = ComponentLocator.getComponent(PageTemplateManager.class)
    } catch (Throwable error) {
        report.globalDiagnostics.add("PageTemplateManager could not be obtained: " + Db.why(error))
    }
    try {
        themeManager = ComponentLocator.getComponent(ThemeManager.class)
    } catch (Throwable error) {
        report.globalDiagnostics.add("ThemeManager could not be obtained: " + Db.why(error))
    }
    try {
        spaceLabelManager = ComponentLocator.getComponent(SpaceLabelManager.class)
    } catch (Throwable error) {
        report.globalDiagnostics.add("SpaceLabelManager could not be obtained: " + Db.why(error))
    }

    /* The space manager's single-space getter has been deprecated since 7.3.0.
     * The locator below is the same route the export path at the foot of this file
     * already runs on this instance, and it is the identity fallback only: the
     * database row above is what the report prefers, and either one missing while
     * the other answers is handled where the two are compared. */
    Object space = null
    try {
        space = spaceService == null ? null : spaceService.getKeySpaceLocator(spaceKey).getSpace()
    } catch (Throwable error) {
        report.globalDiagnostics.add("The space object could not be read: " + Db.why(error))
    }

    /* ---- The three database-backed sections, in one read-only connection --- */

    Scan scan = new Scan(spaceKey, links)
    Map<String, Object> fromSql = new LinkedHashMap<String, Object>()

    if (executorFactory == null) {
        report.globalDiagnostics.add(executorFailure)
    } else {
        try {
            Db.withConnection(executorFactory) { Connection connection ->
                Map<String, Object> found = Scan.spaceRow(connection, spaceKey)
                Map<String, String> row = (Map<String, String>) found.get("row")
                String failure = Pc.text(found.get("failure"))
                fromSql.put("row", row)
                fromSql.put("rowFailure", failure)
                fromSql.put("details", scan.details(row, failure))
                fromSql.put("permissions",
                    scan.permissions(connection, row == null ? null : row.get("spaceid")))
                fromSql.put("properties", scan.properties(connection, settingsFactory, withValues))
                return null
            }
        } catch (Throwable error) {
            /* The connection itself failed. The three sections are still built, in
             * the state that says so - not left out, which would read as three
             * sections nobody configured. */
            report.globalDiagnostics.add("The read-only database connection failed: " + Db.why(error))
        }
    }

    /* ---- Identity, from the database first and the object second ----------- */

    Map<String, String> spaceRow = (Map<String, String>) fromSql.get("row")
    if (spaceRow != null) {
        report.spaceKey = spaceRow.get("spacekey")
        report.spaceName = spaceRow.get("spacename")
        report.spaceId = spaceRow.get("spaceid")
        report.spaceType = spaceRow.get("spacetype")
    } else if (space != null) {
        report.spaceKey = Pc.firstText(space, ["getKey"])
        report.spaceName = Pc.firstText(space, ["getName"])
        report.spaceId = Pc.firstText(space, ["getId"])
    }
    if (Pc.text(report.spaceKey) == null) {
        report.spaceKey = spaceKey
    }

    /* Neither route found the space. Whether that means it does not exist or that
     * nothing could be read is a real difference and the answer says which. */
    if (spaceRow == null && space == null) {
        boolean readFailed = Pc.text(fromSql.get("rowFailure")) != null || executorFactory == null
        Map<String, Object> payload = new LinkedHashMap<String, Object>()
        payload.put("ok", Boolean.FALSE)
        payload.put("error", readFailed
            ? "The space " + spaceKey + " could not be read. This is a failed read: whether the " +
              "space exists is UNKNOWN, and it is not reported as missing."
            : "No space with key " + spaceKey + " exists on this instance. Both the database and " +
              "the space manager were read successfully and neither holds it.")
        payload.put("diagnostics", report.globalDiagnostics)
        payload.put("executionMs", Long.valueOf(System.currentTimeMillis() - started))
        return Http.build(responseClass, readFailed ? 500 : 404,
            JsonOutput.prettyPrint(JsonOutput.toJson(payload)), Http.JSON, null)
    }

    /* ---- The sections, in reading order ------------------------------------ */

    report.sections.add(fromSql.get("details") == null
        ? scan.details(null, executorFailure == null
            ? "The database connection failed before the space details were read."
            : executorFailure)
        : (Nd) fromSql.get("details"))

    report.sections.add(fromSql.get("permissions") == null
        ? scan.permissions(null, null)
        : (Nd) fromSql.get("permissions"))

    report.sections.add(fromSql.get("properties") == null
        ? scan.properties(null, settingsFactory, withValues)
        : (Nd) fromSql.get("properties"))

    report.sections.add(scan.lookAndFeel(themeManager, space))
    report.sections.add(scan.templates(pageTemplateManager, space))
    report.sections.add(scan.categories(spaceLabelManager, space))

    Report.dropRepeatedLinks(report)
    report.executionMs = System.currentTimeMillis() - started

    /* ---- Emit --------------------------------------------------------------- */

    if (format == "json") {
        return Http.ok(responseClass, Render.json(report), Http.JSON)
    }
    if (format == "csv") {
        Map<String, String> headers = new LinkedHashMap<String, String>()
        headers.put("Content-Disposition",
            "attachment; filename=\"space-config-" + Pc.urlPath(report.spaceKey) + ".csv\"")
        return Http.build(responseClass, 200, Render.csv(report), Http.CSV, headers)
    }
    /* Only the HTML page shows the export form, so only it reads the export log. */
    Map<String, Object> spaceLogStore = exportLogStore()
    if (spaceLogStore.get("ok") != Boolean.TRUE) {
        report.lastExportProblem = String.valueOf(spaceLogStore.get("error"))
    } else {
        Map<String, Object> spaceLogRead = ExportLog.read(spaceLogStore.get("settings"), "confluence", [report.spaceKey])
        report.lastExport = ((Map<String, Map<String, Object>>) spaceLogRead.get("entries")).get(report.spaceKey)
        report.lastExportProblem = ExportLog.failureLine((List<String>) spaceLogRead.get("failures"), "space")
    }
    return Http.ok(responseClass, Render.html(report, activeParams, expandAll), Http.HTML)
}

/* The export log store of this instance: SAL's PluginSettingsFactory, reached by
 * name through ComponentLocator the way SAL's ApplicationProperties is reached
 * above, and asked for its global settings. NOT YET MEASURED on this instance
 * line; ExportLog reports a store it cannot reach instead of failing. The export
 * write path opens the store inline, because that path is also compiled on its own
 * by the offline transaction test. */
Map<String, Object> exportLogStore() {
    return ExportLog.open([ComponentLocator.class.getClassLoader(), Thread.currentThread().getContextClassLoader(),
        ExportLog.class.getClassLoader()], { Class type -> ComponentLocator.getComponent(type) })
}


/* =============================================================================
 * The export write path
 *
 * Local page APIs only. This endpoint runs inside Confluence, so there is no
 * transport here and no outbound call of any kind: no URL is built, no request
 * factory is asked for, nothing leaves the JVM. The CI job that forbids an
 * undeclared outbound call is therefore absolute on this side - a hit anywhere in
 * this file is a defect, not a section to be declared.
 *
 * Everything below touches Confluence types and can only be verified on an
 * instance. The rules it carries out - the fail-closed remark read, the marker,
 * the row budget, the value gate - are all in Cx above the banner and are covered
 * by the offline suite.
 * ========================================================================== */

class Cw {

    /* Who this report describes, read from THIS instance and never taken from the
     * payload the browser sent back. An administrator can edit the payload; they
     * cannot edit what the settings report.
     *
     * The GET branch reads the same three values inline for the HTML report. They
     * are read again here rather than trusted from the payload, which is the whole
     * point: a page that outlives the run has to name the instance it describes.
     * Both reads go through the invoker because neither SettingsManager nor
     * ApplicationProperties is on the list of types measured acquirable here. */
    static Map<String, String> instanceIdentity() {
        Map<String, String> out = new LinkedHashMap<String, String>()
        out.put("baseUrl", null)
        out.put("title", null)
        out.put("confluenceVersion", null)
        try {
            Class propertiesType = Class.forName("com.atlassian.sal.api.ApplicationProperties")
            Object applicationProperties = ComponentLocator.getComponent(propertiesType)
            if (applicationProperties != null) {
                out.put("baseUrl", Pc.firstText(applicationProperties, ["getBaseUrl"]))
                out.put("title", Pc.firstText(applicationProperties, ["getDisplayName"]))
                out.put("confluenceVersion", Pc.firstText(applicationProperties, ["getVersion"]))
            }
        } catch (Throwable ignored) {
            /* One unreadable source costs the values it holds and nothing else. The
             * caller falls back to the settings below and, failing that, prints the
             * not-available marker rather than a guess. */
        }
        if (out.get("baseUrl") == null || out.get("title") == null) {
            try {
                Object settings = ComponentLocator.getComponent(
                    Class.forName("com.atlassian.confluence.setup.settings.SettingsManager"))
                Object global = Pc.duck(settings, "getGlobalSettings", null)
                if (out.get("baseUrl") == null) {
                    out.put("baseUrl", Pc.firstText(global, ["getBaseUrl"]))
                }
                if (out.get("title") == null) {
                    out.put("title", Pc.firstText(global, ["getSiteTitle"]))
                }
            } catch (Throwable ignored) {
                /* Same rule as above. */
            }
        }
        return out
    }

    /* The browse address of a written page, built from this instance's own base
     * URL. Nothing is fetched: this is string work over a value that was already
     * read. A base URL that could not be read costs the link and says so; it never
     * costs the write, which has already happened by then. */
    static String pageUrl(String baseUrl, String pageId) {
        String prefix = Pc.trimBase(baseUrl)
        if (prefix.isEmpty() || pageId == null || pageId.trim().isEmpty()) {
            return null
        }
        return prefix + "/pages/viewpage.action?pageId=" + Pc.urlQuery(pageId.trim())
    }

    /* ---- The space picker ------------------------------------------------
     *
     * Read by SQL, and the reason is measured rather than stylistic. The route
     * this replaced went through
     * com.atlassian.confluence.api.service.content.SpaceService, which is a Spring
     * AOP proxy. Resolving it inside a ScriptRunner endpoint throws
     * IllegalArgumentException on two independent Confluence 10.2.14 instances,
     * saying that org.springframework.aop.SpringProxy is not visible from the
     * chaining classloader, and the picker then reported a failed read every time
     * it was opened. It is the same failure this file already records for
     * SpacePropertyService and for EffectiveSpacePermissionsCalculator: each of
     * those concrete types is a Spring proxy the chaining classloader cannot use.
     * That is a statement about those types and not about api.service as a layer -
     * api.service.settings is imported and running in this same file.
     *
     * The columns the shape check has to verify. The status is on the list because
     * the statement RESTRICTS on it: a column that vanished in an upgrade must
     * surface as a failed read naming the column, never as a list of every space
     * including the archived ones, and never as no list at all. */
    static final List<String> PICKER_COLUMNS = ["spacekey", "spacename", "spacestatus"]

    /* The stored spelling of SpaceStatus.CURRENT. It is BOUND, not pasted: no
     * value is interpolated into SQL anywhere in this file and a constant is no
     * exception to that. Measured on the reference instance: 5037 of the 5038 rows
     * carry CURRENT and the remaining one carries ARCHIVED. */
    static final String PICKER_STATUS = "CURRENT"

    /* The ordering is done in SQL rather than in Groovy afterwards, so that the cap
     * below cuts by the same order the browser shows. A cap that announces an
     * ordering the statement did not use is worse than one that announces none.
     *
     * The name-to-key fallback is done in Groovy, NOT in SQL. An earlier spelling
     * ordered by COALESCE(NULLIF(s.spacename, ''), s.spacekey) and called that the
     * portable form. It is not: Confluence stores text as NVARCHAR2 on Oracle, the
     * literal '' is CHAR, and NULLIF and COALESCE require one character set across
     * their arguments. Measured on a customer instance 2026-08-28:
     * ORA-12704 character set mismatch. The statement ran on PostgreSQL, which is
     * why the claim survived review - it was written, not tested.
     *
     * NEVER put a string literal inside COALESCE, NULLIF, DECODE or || against a
     * text column. A nameless space therefore sorts under NULL, which both Oracle
     * and PostgreSQL place last on an ascending sort, and is still LABELLED with
     * its key by the row builder below. */
    static final String PICKER_SQL =
        "SELECT s.spacekey, s.spacename FROM spaces s WHERE s.spacestatus = ? " +
        "ORDER BY LOWER(s.spacename), LOWER(s.spacekey)"

    static final List<String> PICKER_READ = ["spacekey", "spacename"]

    /* The ordering the cap announcement has to name. */
    static final String PICKER_ORDER = "space name, then space key"

    /* A safety limit, not a product decision. The picker this replaces capped at
     * 2000 and cut a 5038-space instance down to the first 2000 names without
     * saying so anywhere. This number is set far above any instance this is meant
     * for - the statement returns 5037 rows in 29 ms there - and if it is ever
     * reached the browser says so, says which ordering the rows were taken by, and
     * says how to reach a space past the cut. */
    static final int PICKER_CAP = 20000

    /* Every current space of this instance, in one statement.
     *
     * A read that failed and an instance that owns no space are different answers
     * and are never merged: the failure travels back in "error" with ok false, and
     * the caller turns that into a refusal rather than into an empty list. */
    static Map<String, Object> spaceRows(Connection connection) {
        Map<String, Object> result = new LinkedHashMap<String, Object>()
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>()
        result.put("ok", Boolean.FALSE)
        result.put("error", null)
        result.put("spaces", rows)
        result.put("truncated", Boolean.FALSE)
        result.put("cap", Integer.valueOf(PICKER_CAP))
        result.put("order", PICKER_ORDER)

        if (connection == null) {
            result.put("error", "No database connection was available, so the space list could not " +
                "be read. That is a failed read, not an instance without spaces.")
            return result
        }

        /* The Confluence schema is not a public API and an upgrade can change it.
         * Verified through the catalogue before the statement runs, so a moved
         * column produces a sentence naming it instead of an empty picker. */
        String problem = Db.shapeProblem(Db.shape(connection, "spaces", PICKER_COLUMNS))
        if (problem != null) {
            result.put("error", "The space list could not be read. " + problem +
                " That is a failed read, not an instance without spaces.")
            return result
        }

        Map<String, Object> found = Db.query(connection, PICKER_SQL, [PICKER_STATUS],
            PICKER_READ, PICKER_CAP)
        String failure = Pc.text(found.get("failure"))
        if (failure != null) {
            result.put("error", "The space list could not be read (" + failure +
                "). That is a failed read, not an instance without spaces.")
            return result
        }
        result.put("truncated", found.get("truncated"))

        Iterator<Map<String, String>> rowCursor = ((List<Map<String, String>>) found.get("rows")).iterator()
        while (rowCursor.hasNext()) {
            Map<String, String> row = rowCursor.next()
            String key = Pc.text(row.get("spacekey"))
            if (key == null) {
                /* A row with no key names nothing that can be picked. It costs
                 * itself and never the list. */
                continue
            }
            String name = Pc.text(row.get("spacename"))
            Map<String, Object> space = new LinkedHashMap<String, Object>()
            space.put("key", key)
            space.put("name", name == null ? key : name)
            rows.add(space)
        }
        result.put("ok", Boolean.TRUE)
        return result
    }

    /* One value out of a search document, which hands its fields back as arrays. */
    static String firstIndexValue(Map<String, String[]> document, String fieldName) {
        String[] values = document == null ? null : document.get(fieldName)
        return values == null || values.length == 0 ? null : values[0]
    }

    /* The parent-page lookup, exact hit first and whole-word title matches after it.
     *
     * The index supplies content ids and nothing else. Title and space of every hit
     * are read back through PageService's id locator, so what the administrator sees
     * comes from the database - an index entry may name a page that was deleted or
     * moved since it was written, and a hit that no longer resolves, or resolves
     * into another space, is dropped rather than offered.
     *
     * A search that throws is reported as a failed search. "No such page" is said
     * only when the search answered and named nothing: the caller answers a miss by
     * creating a page, and a swallowed error would create a duplicate. */
    static Map<String, Object> searchPagesByTitle(SearchManager searchManager, PageService pageService,
                                                  String spaceKey, String query, int limit) {
        Map<String, Object> result = new LinkedHashMap<String, Object>()
        List<Map<String, Object>> pages = new ArrayList<Map<String, Object>>()
        result.put("ok", Boolean.FALSE)
        result.put("error", null)
        result.put("pages", pages)
        result.put("truncated", Boolean.FALSE)

        Set<String> takenIds = new LinkedHashSet<String>()

        /* The exact hit first. It is the one title lookup here with a documented
         * null contract, and it stays on top so a title that is already correct is
         * always the first thing offered. */
        try {
            Page exact = pageService.getTitleAndSpaceKeyPageLocator(spaceKey, query).getPage()
            if (exact != null && takenIds.add(exact.getIdAsString())) {
                pages.add(pageRow(exact))
            }
        } catch (Exception error) {
            result.put("error", "The page \"" + query + "\" could not be looked up in \"" + spaceKey + "\" (" +
                Cx.errorDetail(error) + "). That is a failed read, not a space without that page.")
            return result
        }

        List<String> tokens = Cx.titleTokens(query)
        if (tokens.isEmpty()) {
            /* Punctuation only - there is no word to search for. The exact hit
             * above, if there was one, still stands. */
            result.put("ok", Boolean.TRUE)
            return result
        }

        final String contentIdField = SearchFieldMappings.CONTENT_ID.getName()
        final Set<String> requestedFields = new LinkedHashSet<String>()
        requestedFields.add(contentIdField)

        /* Four times the visible cap, so hits that resolve to null or into another
         * space can be dropped without emptying the list. Collection stops there;
         * seen keeps counting, which is how truncation is told apart from a result
         * set that simply fits. */
        final int idCap = limit * 4
        final List<String> hitIds = new ArrayList<String>()
        final int[] seen = new int[1]

        try {
            List<SearchQuery> clauses = new ArrayList<SearchQuery>()
            clauses.add(new ContentTypeQuery(ContentTypeEnum.PAGE))
            clauses.add(new InSpaceQuery(spaceKey))
            String titleField = SearchFieldMappings.TITLE.getName()
            if (tokens.size() > 1) {
                clauses.add(new TextFieldQuery(titleField,
                    String.join(" ", tokens.subList(0, tokens.size() - 1)), BooleanOperator.AND))
            }
            clauses.add(new WildcardTextFieldQuery(titleField,
                tokens.get(tokens.size() - 1) + "*", BooleanOperator.AND))

            searchManager.scan(
                Collections.singletonList(Index.CONTENT),
                BooleanQuery.andQuery(clauses.toArray(new SearchQuery[0])),
                requestedFields,
                new java.util.function.Consumer<Map<String, String[]>>() {
                    @Override
                    void accept(Map<String, String[]> document) {
                        String contentId = Cw.firstIndexValue(document, contentIdField)
                        if (contentId == null || contentId.trim().isEmpty()) {
                            return
                        }
                        seen[0]++
                        if (hitIds.size() < idCap) {
                            hitIds.add(contentId.trim())
                        }
                    }
                }
            )
        } catch (Exception error) {
            result.put("error", "The page search in \"" + spaceKey + "\" failed (" + Cx.errorDetail(error) +
                "). That is a failed search, not a space without a matching page.")
            return result
        }

        List<Map<String, Object>> found = new ArrayList<Map<String, Object>>()
        Iterator<String> contentIdCursor = hitIds.iterator()
        while (contentIdCursor.hasNext()) {
            String contentId = contentIdCursor.next()
            Page page = null
            try {
                page = pageService.getIdPageLocator(Long.parseLong(contentId)).getPage()
            } catch (Exception ignored) {
                /* One unreadable id costs one candidate, never the whole list. The
                 * search itself answered, which is the distinction that matters to
                 * the caller. */
                continue
            }
            if (page == null || !spaceKey.equalsIgnoreCase(String.valueOf(page.getSpaceKey()))) {
                continue
            }
            if (takenIds.add(page.getIdAsString())) {
                found.add(pageRow(page))
            }
        }
        found.sort { Map<String, Object> a, Map<String, Object> b ->
            return Cx.str(a, "title", "").compareToIgnoreCase(Cx.str(b, "title", ""))
        }

        Iterator<Map<String, Object>> rowCursor = found.iterator()
        while (rowCursor.hasNext()) {
            Map<String, Object> row = rowCursor.next()
            if (pages.size() >= limit) {
                result.put("truncated", Boolean.TRUE)
                break
            }
            pages.add(row)
        }
        if (seen[0] > hitIds.size()) {
            result.put("truncated", Boolean.TRUE)
        }

        result.put("ok", Boolean.TRUE)
        return result
    }

    private static Map<String, Object> pageRow(Page page) {
        Map<String, Object> row = new LinkedHashMap<String, Object>()
        row.put("id", page.getIdAsString())
        row.put("title", page.getTitle())
        return row
    }
}


/* =============================================================================
 * REST Endpoint - Confluence page export (POST)
 *
 * Same endpoint name as the report with a different httpMethod. The Adaptavist
 * documentation states that several closures with the same name and different
 * verbs may live in one file, so the report page can POST to its own URL without
 * knowing the REST base path.
 *
 * The closure parameters stay untyped and the response class is resolved at
 * runtime, for the same reason the GET branch does it: naming a JAX-RS type
 * statically would tie this file to one ScriptRunner line.
 *
 * CSRF - MEASURED 2026-09-01 (OP-1062). This paragraph said UNVERIFIED until
 * then. The answer is yes: a ScriptRunner Custom REST Endpoint DOES sit behind
 * the Confluence XSRF filter. The measurement came from the sister endpoint
 * confluence/userMacroDeepScan.groovy on this same instance, which posted its
 * export from a plain <form method="post"> and was refused with "XSRF check
 * failed" - XsrfCheckFailedException out of XsrfResourceFilter in
 * atlassian-rest-common. Rendering the token into that form as a hidden field
 * did not save it either; that was version 4.0.1 and it was measured too.
 *
 * Why THIS endpoint has never been affected, which is the part worth keeping:
 * the filter checks only requests whose media type is in XSRFABLE_TYPES, and
 * that list holds application/x-www-form-urlencoded, multipart/form-data and
 * text/plain - exactly the three enctypes an HTML form can produce, and no
 * more. The report page here posts application/json, which is not in that list,
 * AND sends X-Atlassian-Token: no-check. Either one alone would carry it; both
 * is deliberate. An HTML form has neither route available, which is why the
 * sister endpoint had to adopt this transport rather than a better token.
 *
 * Unchanged and still open: reading that header back would need the
 * three-argument HttpServletRequest closure form, and the servlet package this
 * ScriptRunner version passes on Confluence 10 (javax or jakarta) is not
 * documented, so no header check is attempted here. What IS enforced on the
 * server: the confluence-administrators gate, and the rule that only a page
 * carrying the export marker is ever updated - a forged request can neither
 * replace a foreign page nor drop a remark.
 * ========================================================================== */

/* Related PageManager calls must share one unit of work. SAL uses REQUIRED:
 * https://developer.atlassian.com/server/confluence/hibernate-sessions-and-transaction-management-guidelines/
 * Resolve the SAL types at runtime, as with the read-only database adapter.
 * Exceptions must propagate: Pc.duckAll would swallow a failed commit. */
class PageExportRejected extends RuntimeException {
    final Object response
    PageExportRejected(Object response) { this.response = response }
}

class PageExportTransaction {
    static Object execute(Closure body) {
        Class templateType = Class.forName("com.atlassian.sal.api.transaction.TransactionTemplate")
        Object template = ComponentLocator.getComponent(templateType)
        if (template == null) {
            throw new IllegalStateException("The SAL transaction component could not be resolved. Nothing was written.")
        }
        Class callbackType = Class.forName("com.atlassian.sal.api.transaction.TransactionCallback")
        Object callback = { ->
            Object response = body.call()
            Object status = InvokerHelper.invokeMethod(response, "getStatus", new Object[0])
            if (!(status instanceof Number)) {
                throw new IllegalStateException("The export response status could not be read.")
            }
            if (((Number) status).intValue() >= 400) {
                throw new PageExportRejected(response)
            }
            return response
        }.asType(callbackType)
        return InvokerHelper.invokeMethod(template, "execute", [callback] as Object[])
    }
}
/* ---- End page export transaction ---- */

spaceConfig(
    httpMethod: "POST",
    groups: ["confluence-administrators"]
) { queryParams, body ->

    long started = System.currentTimeMillis()

    Class responseClass = Http.resolveResponseClass()

    def refuse = { int status, String stage, String message ->
        return Http.failure(responseClass, status, stage, message, started)
    }

    def answer = { Map<String, Object> data ->
        return Http.answer(responseClass, data, started)
    }

    Map<String, Object> received = Cx.readRequest(body)
    if (!received.containsKey("request")) {
        return refuse(((Integer) received.get("status")).intValue(), "request", (String) received.get("error"))
    }
    Map<String, Object> request = (Map<String, Object>) received.get("request")

    /* ---- Staged lookups ---------------------------------------------------- */

    /* Rendering the report reads nothing. Everything the export form needs arrives
     * here on demand, one stage per request, discriminated by "action": spaces
     * then pages then write. A body without an action is the write, so the write
     * path below keeps the shape and the order it always had. There is no target
     * stage: this endpoint writes into its own instance. */
    String requestedAction = Cx.str(request, "action", "write").toLowerCase(Locale.ROOT)

    if (requestedAction == "spaces") {
        /* The same read-only executor the report path takes, acquired the same
         * way. No Confluence service is resolved here at all: the one this used to
         * resolve is a Spring proxy the ScriptRunner classloader cannot see, which
         * is what made this stage fail on every instance it was opened on. */
        Map<String, Object> executor = Db.factory()
        Object executorFactory = executor.get("factory")
        if (executorFactory == null) {
            /* Db.factory never hands back nothing without naming a reason, which
             * is why the reason is printed rather than replaced by a marker. */
            return refuse(500, "spaces", String.valueOf(executor.get("failure")) +
                " That is a failed read, not an instance without spaces.")
        }

        Map<String, Object> listed = null
        try {
            listed = (Map<String, Object>) Db.withConnection(executorFactory) { Connection connection ->
                return Cw.spaceRows(connection)
            }
        } catch (Throwable error) {
            return refuse(500, "spaces", "The space list could not be read: " + Db.why(error) +
                ". That is a failed read, not an instance without spaces.")
        }
        if (listed == null) {
            /* The executor returned without handing back a result. That is not an
             * empty instance either, and saying so is the difference between an
             * answer and a guess. */
            return refuse(500, "spaces", "The read-only executor returned no result at all, so no " +
                "space was read. That is a failed read, not an instance without spaces.")
        }
        if (listed.get("ok") != Boolean.TRUE) {
            return refuse(500, "spaces", String.valueOf(listed.get("error")))
        }
        List<Map<String, Object>> spaceRows = (List<Map<String, Object>>) listed.get("spaces")
        if (spaceRows.isEmpty()) {
            return refuse(500, "spaces", "The space inventory answered but named no current space, " +
                "so no space can be picked.")
        }

        Map<String, Object> spacePayload = new LinkedHashMap<String, Object>()
        spacePayload.put("ok", Boolean.TRUE)
        spacePayload.put("action", "spaces")
        spacePayload.put("spaces", spaceRows)
        /* The cap travels WITH the rows, together with the ordering it would cut
         * by, so the browser can announce a cut without knowing either. */
        spacePayload.put("truncated", listed.get("truncated"))
        spacePayload.put("cap", listed.get("cap"))
        spacePayload.put("order", listed.get("order"))
        return answer(spacePayload)
    }

    if (requestedAction == "pages") {
        String searchSpace = Cx.str(request, "spaceKey", "")
        String searchTitle = Cx.str(request, "query", "").trim()
        if (searchSpace.isEmpty()) {
            return refuse(400, "pages", "No space was selected, so there is nothing to look in.")
        }
        if (searchTitle.length() < Cx.MIN_SEARCH_CHARS) {
            return refuse(400, "pages", "Type at least " + String.valueOf(Cx.MIN_SEARCH_CHARS) +
                " characters of the page title.")
        }

        PageService pageLookup = null
        SearchManager searchLookup = null
        try {
            pageLookup = ComponentLocator.getComponent(PageService.class)
            searchLookup = ComponentLocator.getComponent(SearchManager.class)
        } catch (Throwable error) {
            return refuse(500, "pages", "A component needed for the page search could not be obtained (" +
                Db.why(error) + "). That is a failed lookup, not a space without that page.")
        }
        if (pageLookup == null || searchLookup == null) {
            return refuse(500, "pages", "A component needed for the page search could not be resolved (" +
                (pageLookup == null ? "PageService" : "SearchManager") + "), so the parent page could " +
                "not be looked up. That is a failed lookup, not a space without that page.")
        }

        Map<String, Object> found = Cw.searchPagesByTitle(searchLookup, pageLookup, searchSpace,
            searchTitle, Cx.SEARCH_LIMIT)
        if (found.get("ok") != Boolean.TRUE) {
            return refuse(500, "pages", String.valueOf(found.get("error")))
        }

        return answer(Cx.pagesAnswer(searchSpace, found))
    }

    /* Which exports the picked overview already lists, so the space list can mark
     * them. One read of the overview page and nothing else: no detail page is
     * opened and nothing is written, which is why this sits before the export
     * transaction. An overview that cannot be read, or whose table this exporter
     * would refuse to update, is refused here as well. A failed read must never
     * come back as "nothing exported yet". */
    if (requestedAction == "exported") {
        String exportedSpace = Cx.str(request, "spaceKey", "")
        String exportedParent = Cx.str(request, "parentPageId", "").trim()
        if (exportedSpace.isEmpty()) {
            return refuse(400, "exported", "No space was selected.")
        }
        if (!(exportedParent ==~ /[0-9]+/)) {
            return refuse(400, "exported", "Pick the overview page first; \"" + exportedParent +
                "\" is not a page ID.")
        }
        PageService exportedLookup = null
        try {
            exportedLookup = ComponentLocator.getComponent(PageService.class)
        } catch (Throwable error) {
            return refuse(500, "exported", "PageService could not be obtained (" + Db.why(error) +
                "). That is a failed lookup, not an overview without exports.")
        }
        if (exportedLookup == null) {
            return refuse(500, "exported", "PageService could not be resolved. That is a failed lookup, " +
                "not an overview without exports.")
        }
        Page exportedPage = null
        try {
            exportedPage = exportedLookup.getIdPageLocator(Long.parseLong(exportedParent)).getPage()
        } catch (Exception error) {
            return refuse(500, "exported", "The overview page could not be read: " + Cx.errorDetail(error) +
                ". That is a failed read, not an overview without exports.")
        }
        if (exportedPage == null) {
            return refuse(400, "exported", "There is no page with the ID " + exportedParent + ".")
        }
        String exportedPageSpace = String.valueOf(exportedPage.getSpaceKey())
        if (!exportedSpace.equalsIgnoreCase(exportedPageSpace)) {
            return refuse(400, "exported", "The overview page " + exportedParent + " sits in space \"" +
                exportedPageSpace + "\", not in \"" + exportedSpace + "\".")
        }
        List<Map<String, String>> exportedRows
        List<String> minimalKeys = new ArrayList<String>()
        try {
            if (Cx.str(request, "mode", "full") == "minimal") {
                /* The minimal report has no export pages: its table names the space keys it holds. */
                minimalKeys = MinimalReport.keys(exportedPage.getBodyAsString(), "confluence")
                exportedRows = new ArrayList<Map<String, String>>()
            } else {
                exportedRows = ConfigOverview.exported(exportedPage.getBodyAsString(), "confluence", exportedPageSpace)
            }
        } catch (IllegalArgumentException refusal) {
            return refuse(409, "exported", "The overview table on page " + exportedParent +
                " cannot be read: " + refusal.getMessage())
        }
        Map<String, Object> exportedPayload = new LinkedHashMap<String, Object>()
        exportedPayload.put("ok", Boolean.TRUE)
        exportedPayload.put("action", "exported")
        exportedPayload.put("spaceKey", exportedPageSpace)
        exportedPayload.put("parentPageId", exportedParent)
        exportedPayload.put("parentTitle", exportedPage.getTitle())
        exportedPayload.put("exports", exportedRows)
        exportedPayload.put("minimalKeys", minimalKeys)
        return answer(exportedPayload)
    }

    /* ---- Page export: validate --------------------------------------------- */

    /* The overview page is read and saved the same way by the export and by the
     * rebuild below: the entity and its original travel together, so the save
     * keeps history and a version conflict is a refusal, never a silent retry. */
    def overviewRead = { PageService pages, String overviewId ->
        Page current = pages.getIdPageLocator(Long.parseLong(overviewId)).getPage()
        if (current == null) { return [ok: false, error: "The overview page could not be read."] }
        return [ok: true, id: current.getIdAsString(), title: current.getTitle(),
            spaceKey: current.getSpaceKey(), version: current.getVersion(), storage: current.getBodyAsString(),
            entity: current, original: (Page) current.clone()]
    }
    def overviewSave = { PageManager pages, Map page, String storage ->
        Page current = (Page) page.get("entity")
        current.setBodyAsString(storage)
        try {
            pages.saveContentEntity(current, (Page) page.get("original"), DefaultSaveContext.SUPPRESS_NOTIFICATIONS)
        } catch (Exception error) {
            if (Cx.unreconciled(error)) { return [ok: false, refused: true, error: Cx.errorDetail(error)] }
            throw error
        }
        return [ok: true]
    }

    /* ---- Overview rebuild ---------------------------------------------------- */

    /* Rebuild the overview rows that are missing, from the detail pages under the
     * overview page. Nothing is scanned again and no detail page is written: each
     * child body is read, parsed and dropped, and the overview gets ONE save for
     * all rows that were missing. It sits after the validate marker so the
     * transaction test reaches it; the action is read again because the variable
     * above that marker is outside the cut. */
    /* ---- Minimal report ------------------------------------------------------
     *
     * The rows of the selected spaces in the managed table of the overview page: the
     * values and the macro scan are read first and outside the transaction, read-only;
     * the parent lookup or creation and the ONE save of the overview share the export's
     * unit of work, so a refused or failed table write leaves no new parent behind. */
    if (Cx.str(request, "action", "write").toLowerCase(Locale.ROOT) == "minimal") {
        String minimalSpace = Cx.str(request, "spaceKey", "")
        String minimalParent = Cx.str(request, "parentPageId", "").trim()
        String minimalParentTitle = Cx.str(request, "parentTitle", "").trim()
        if (minimalSpace.isEmpty()) {
            return refuse(400, "minimal", "No space was selected.")
        }
        if (minimalParent.isEmpty() == minimalParentTitle.isEmpty()) {
            return refuse(400, "minimal", "Pick the overview page, or type the title of a new one, exactly one of the two. " +
                "The minimal report writes only that page. Nothing is written.")
        }
        if (!minimalParent.isEmpty() && !(minimalParent ==~ /[0-9]+/)) {
            return refuse(400, "minimal", "The overview page ID \"" + minimalParent + "\" is not a number.")
        }
        if (minimalParentTitle.length() > Cx.MAX_TITLE_CHARS) {
            return refuse(400, "minimal", "The overview page title exceeds " + Cx.MAX_TITLE_CHARS + " characters.")
        }
        List<String> minimalKeys = MinimalReport.requestedKeys(request.get("keys"))
        String minimalKeysProblem = MinimalReport.keysProblem(minimalKeys)
        if (minimalKeysProblem != null) {
            return refuse(400, "minimal", minimalKeysProblem)
        }
        PageManager minimalManager = null
        PageService minimalService = null
        SpaceService minimalSpaces = null
        try {
            minimalManager = ComponentLocator.getComponent(PageManager.class)
            minimalService = ComponentLocator.getComponent(PageService.class)
            minimalSpaces = ComponentLocator.getComponent(SpaceService.class)
        } catch (Throwable error) {
            return refuse(500, "minimal", "A required Confluence component could not be obtained: " + Db.why(error))
        }
        if (minimalManager == null || minimalService == null || minimalSpaces == null) {
            return refuse(500, "minimal", "A required Confluence component could not be resolved.")
        }
        Object minimalFactory = Db.factory().get("factory")
        if (minimalFactory == null) {
            return refuse(500, "minimal", "The read-only database executor is not available, so no space was read. Nothing is written.")
        }
        Map<String, Object> minimalEstate
        try {
            minimalEstate = (Map<String, Object>) Db.withConnection(minimalFactory, { java.sql.Connection connection ->
                MinimalScan.rows(connection, null) })
        } catch (Throwable error) {
            return refuse(500, "minimal", "The spaces could not be read: " + Db.why(error) + ". Nothing is written.")
        }
        if (minimalEstate.get("failure") != null) {
            return refuse(500, "minimal", String.valueOf(minimalEstate.get("failure")) + " Nothing is written.")
        }
        Map<String, Map<String, Object>> minimalByKey = new HashMap<String, Map<String, Object>>()
        Iterator<Map<String, Object>> rowCursor = ((List<Map<String, Object>>) minimalEstate.get("rows")).iterator()
        while (rowCursor.hasNext()) {
            Map<String, Object> row = rowCursor.next()
            minimalByKey.put(String.valueOf(((Map) row.get("space")).get("key")).toUpperCase(Locale.ROOT), row)
        }
        List<Map<String, Object>> minimalItems = new ArrayList<Map<String, Object>>()
        List<String> minimalMissing = new ArrayList<String>()
        Map<String, Object> minimalMacros = MinimalScan.macros(MinimalScan.MACRO_BUDGET_MS)
        Iterator<String> keyCursor = minimalKeys.iterator()
        while (keyCursor.hasNext()) {
            String key = keyCursor.next()
            Map<String, Object> row = minimalByKey.get(key.toUpperCase(Locale.ROOT))
            if (row == null) {
                minimalMissing.add(key)
                continue
            }
            Map<String, Object> values = (Map<String, Object>) row.get("minimal")
            MinimalScan.addMacros(values, String.valueOf(((Map) row.get("space")).get("key")), minimalMacros)
            minimalItems.add(values)
        }
        if (minimalItems.isEmpty()) {
            return refuse(404, "minimal", "None of the selected spaces was found: " + minimalMissing.join(", ") + ". Nothing is written.")
        }
        Set<String> minimalExisting = (Set<String>) minimalEstate.get("keys")
        String minimalBase = Cw.instanceIdentity().get("baseUrl")
        try {
            return PageExportTransaction.execute({ ->
                Page parentPage = null
                String parentAction = "found"
                try {
                    parentPage = minimalParent.isEmpty()
                        ? minimalService.getTitleAndSpaceKeyPageLocator(minimalSpace, minimalParentTitle).getPage()
                        : minimalService.getIdPageLocator(Long.parseLong(minimalParent)).getPage()
                } catch (Exception error) {
                    return refuse(500, "minimal", "The overview page could not be looked up (" + Cx.errorDetail(error) +
                        "). That is a failed read, not a space without that page. Nothing is written.")
                }
                if (parentPage == null && !minimalParent.isEmpty()) {
                    return refuse(400, "minimal", "There is no page with the ID " + minimalParent + ".")
                }
                if (parentPage == null) {
                    Space space = null
                    try {
                        space = minimalSpaces.getKeySpaceLocator(minimalSpace).getSpace()
                    } catch (Exception error) {
                        return refuse(500, "minimal", "The space \"" + minimalSpace + "\" could not be read: " + Cx.errorDetail(error))
                    }
                    if (space == null) {
                        return refuse(400, "minimal", "There is no space with the key \"" + minimalSpace + "\".")
                    }
                    try {
                        Page container = new Page()
                        container.setVersion(1)
                        container.setSpace(space)
                        container.setTitle(minimalParentTitle)
                        container.setBodyContent(new BodyContent(container, MinimalReport.PARENT_BODY, BodyType.XHTML))
                        container.setCreator(AuthenticatedUserThreadLocal.get())
                        minimalManager.saveContentEntity(container, DefaultSaveContext.SUPPRESS_NOTIFICATIONS)
                        parentPage = minimalService.getTitleAndSpaceKeyPageLocator(minimalSpace, minimalParentTitle).getPage()
                    } catch (Exception error) {
                        return refuse(500, "parent", "The overview page \"" + minimalParentTitle + "\" could not be created in \"" +
                            minimalSpace + "\" (" + Cx.errorDetail(error) + "). Nothing is written.")
                    }
                    if (parentPage == null) {
                        return refuse(500, "parent", "The overview page \"" + minimalParentTitle + "\" is not readable after the save. Nothing is written.")
                    }
                    parentAction = "created"
                }
                String overviewSpace = String.valueOf(parentPage.getSpaceKey())
                if (!minimalSpace.equalsIgnoreCase(overviewSpace)) {
                    return refuse(400, "minimal", "The overview page " + parentPage.getIdAsString() + " sits in space \"" +
                        overviewSpace + "\", not in \"" + minimalSpace + "\". Nothing is written.")
                }
                String overviewId = parentPage.getIdAsString()
                Map<String, Object> table = MinimalReport.update(overviewId, overviewSpace,
                    { -> overviewRead(minimalService, overviewId) },
                    { Map page, String storage -> overviewSave(minimalManager, page, storage) },
                    { String current -> MinimalReport.merge(current, "confluence", minimalBase, minimalItems, minimalExisting) },
                    { String current -> MinimalReport.unconfirmed(current, "confluence", minimalBase, minimalItems) })
                if (table.get("state") == "failed") {
                    /* A refusal rolls the unit of work back, a parent created above included. */
                    return refuse(409, "minimal", String.valueOf(table.get("reason")) + " Nothing is written.")
                }
                List<String> warnings = new ArrayList<String>()
                if (!minimalMissing.isEmpty()) {
                    warnings.add("Not found, so not written: " + minimalMissing.join(", ") + ".")
                }
                if (minimalMacros.get("state") != "measured") {
                    warnings.add("Macro usage " + (minimalMacros.get("state") == "partial" ? "is a lower bound (*): " : "was not measured: ") +
                        String.valueOf(minimalMacros.get("note")) + ".")
                }
                List<String> writtenKeys = new ArrayList<String>()
                Iterator<Map<String, Object>> itemCursor = minimalItems.iterator()
                while (itemCursor.hasNext()) {
                    Map<String, Object> item = itemCursor.next()
                    writtenKeys.add(MinimalReport.shown(item.get("key")))
                }
                Map<String, Object> payload = new LinkedHashMap<String, Object>()
                payload.put("ok", Boolean.TRUE)
                payload.put("written", Boolean.valueOf(table.get("state") == "updated"))
                payload.put("action", "minimal")
                payload.put("table", table)
                payload.put("rows", Integer.valueOf(minimalItems.size()))
                payload.put("keys", writtenKeys)
                payload.put("missing", minimalMissing)
                payload.put("spaceKey", overviewSpace)
                payload.put("parentPageId", overviewId)
                payload.put("parentTitle", parentPage.getTitle())
                payload.put("parentAction", parentAction)
                payload.put("parentPageUrl", Cw.pageUrl(minimalBase, overviewId))
                payload.put("warnings", warnings)
                return answer(payload)
            })
        } catch (PageExportRejected rejected) {
            return rejected.response
        } catch (Exception error) {
            return refuse(500, "transaction", "The minimal table transaction could not be confirmed (" +
                Cx.errorDetail(error) + "). Check the overview page before exporting again.")
        }
    }

    if (Cx.str(request, "action", "write").toLowerCase(Locale.ROOT) == "rebuild-overview") {
        String rebuildSpace = Cx.str(request, "spaceKey", "")
        String rebuildParent = Cx.str(request, "parentPageId", "").trim()
        if (rebuildSpace.isEmpty()) {
            return refuse(400, "validate", "No space was selected.")
        }
        if (!(rebuildParent ==~ /[0-9]+/)) {
            return refuse(400, "validate", "Pick the overview page first; \"" + rebuildParent +
                "\" is not a page ID. A rebuild never creates a parent page.")
        }
        PageManager rebuildManager = null
        PageService rebuildService = null
        try {
            rebuildManager = ComponentLocator.getComponent(PageManager.class)
            rebuildService = ComponentLocator.getComponent(PageService.class)
        } catch (Throwable error) {
            return refuse(500, "validate", "A required Confluence component could not be obtained: " + Db.why(error))
        }
        if (rebuildManager == null || rebuildService == null) {
            return refuse(500, "validate", "A required Confluence component could not be resolved (" +
                (rebuildManager == null ? "PageManager" : "PageService") + ").")
        }
        try {
            return PageExportTransaction.execute({ ->
                Page overviewPage = null
                try {
                    overviewPage = rebuildService.getIdPageLocator(Long.parseLong(rebuildParent)).getPage()
                } catch (Exception error) {
                    return refuse(500, "validate", "The overview page could not be read: " + Cx.errorDetail(error))
                }
                if (overviewPage == null) {
                    return refuse(400, "validate", "There is no page with the ID " + rebuildParent + ".")
                }
                String overviewSpace = String.valueOf(overviewPage.getSpaceKey())
                if (!rebuildSpace.equalsIgnoreCase(overviewSpace)) {
                    return refuse(400, "validate", "The overview page " + rebuildParent + " sits in space \"" +
                        overviewSpace + "\", not in \"" + rebuildSpace + "\". Nothing is written.")
                }
                /* Page.getChildren() is documented (Hierarchical<Page>) without a word
                 * on state, so a child that is not current - trashed or draft, per
                 * ContentEntityObject.isCurrent() - is skipped rather than linked. The
                 * list is copied and only read: the save below must not race it. */
                List<Page> childPages = null
                try {
                    List<Page> listed = overviewPage.getChildren()
                    childPages = listed == null ? null : new ArrayList<Page>(listed)
                } catch (Exception error) {
                    return refuse(500, "children", "The child pages of " + rebuildParent + " could not be read (" +
                        Cx.errorDetail(error) + "). That is a failed read, not a page without children. Nothing is written.")
                }
                if (childPages == null) {
                    return refuse(500, "children", "The child pages of " + rebuildParent + " came back as no list at all. " +
                        "That is a failed read, not a page without children. Nothing is written.")
                }
                List<Map<String, Object>> rebuildPages = new ArrayList<Map<String, Object>>()
                List<Map<String, Object>> parsedPages = new ArrayList<Map<String, Object>>()
                List<Map<String, Object>> rebuildEntries = new ArrayList<Map<String, Object>>()
                Iterator<Page> rebuildChildCursor = childPages.iterator()
                while (rebuildChildCursor.hasNext()) {
                    Page child = rebuildChildCursor.next()
                    Map<String, Object> childOutcome = [pageId: null, title: null, result: "unread", reason: null] as Map<String, Object>
                    rebuildPages.add(childOutcome)
                    try {
                        childOutcome.put("pageId", child.getIdAsString())
                        childOutcome.put("title", child.getTitle())
                        if (!child.isCurrent()) {
                            childOutcome.put("result", "skipped")
                            childOutcome.put("reason", "The page is not current (trashed or draft).")
                            continue
                        }
                        Map<String, Object> parsedDetail = ConfigOverview.detail(child.getBodyAsString(), "confluence")
                        rebuildEntries.add([id: child.getIdAsString(), title: child.getTitle(),
                            label: parsedDetail.get("label"), sections: parsedDetail.get("sections")] as Map<String, Object>)
                        parsedPages.add(childOutcome)
                    } catch (IllegalArgumentException refusal) {
                        childOutcome.put("result", "skipped")
                        childOutcome.put("reason", refusal.getMessage())
                    } catch (Exception error) {
                        childOutcome.put("reason", "The page could not be read: " + Cx.errorDetail(error))
                    }
                }
                Map rebuildOverview = OverviewExport.rebuild("confluence", rebuildParent, overviewSpace, rebuildEntries,
                    { -> overviewRead(rebuildService, rebuildParent) },
                    { Map page, String storage -> overviewSave(rebuildManager, page, storage) })
                Map<String, Object> rebuildWhere = [spaceKey: overviewSpace, parentPageId: rebuildParent,
                    parentTitle: overviewPage.getTitle(),
                    parentPageUrl: Cw.pageUrl(Cw.instanceIdentity().get("baseUrl"), rebuildParent),
                    children: Integer.valueOf(childPages.size()), truncated: Boolean.FALSE] as Map<String, Object>
                return answer(OverviewExport.rebuildAnswer(rebuildWhere, rebuildOverview, parsedPages, rebuildPages))
            })
        } catch (PageExportRejected rejected) {
            return rejected.response
        } catch (Exception error) {
            return refuse(500, "transaction", "The rebuild transaction could not be confirmed (" +
                Cx.errorDetail(error) + "). Check the overview page before rebuilding again.")
        }
    }

    /* ---- Page export: validate the export request ---------------------------- */

    String spaceKey = Cx.str(request, "spaceKey", "")
    String title = Cx.str(request, "title", "")
    String parentRaw = Cx.str(request, "parentPageId", "").trim()
    String parentTitleRaw = Cx.str(request, "parentTitle", "").trim()

    if (spaceKey.isEmpty()) {
        return refuse(400, "validate", "No space was selected.")
    }
    if (title.isEmpty()) {
        return refuse(400, "validate", "No page title was given.")
    }
    /* Exactly one parent instruction, never two. A picked page and a typed title
     * can disagree, and guessing which one the administrator meant is how a report
     * lands somewhere nobody looks. The request is refused instead. */
    String parentProblem = Cx.parentProblem(parentRaw, parentTitleRaw, title)
    if (!parentProblem.isEmpty()) {
        return refuse(400, "validate", parentProblem)
    }
    if (title.length() > Cx.MAX_TITLE_CHARS) {
        return refuse(400, "validate", "The page title exceeds " +
            String.valueOf(Cx.MAX_TITLE_CHARS) + " characters.")
    }
    if (Cx.rowsOf(request, "sections").isEmpty()) {
        return refuse(400, "validate", "The export payload carries no section. Nothing is written.")
    }

    PageManager pageManager = null
    PageService pageService = null
    SpaceService spaceService = null
    try {
        pageManager = ComponentLocator.getComponent(PageManager.class)
        pageService = ComponentLocator.getComponent(PageService.class)
        spaceService = ComponentLocator.getComponent(SpaceService.class)
    } catch (Throwable error) {
        return refuse(500, "validate", "A required Confluence component could not be obtained: " + Db.why(error))
    }
    if (pageManager == null || pageService == null || spaceService == null) {
        return refuse(500, "validate", "A required Confluence component could not be resolved (" +
            (pageManager == null ? "PageManager" : (pageService == null ? "PageService" : "SpaceService")) + ").")
    }

    /* Keep parent creation, child attachment and overview update in the same
     * transaction. Return the prepared response only after execute has completed;
     * an ORM failure or a refusal after a save must never claim a written export.
     *
     * The export log is written after that commit, never inside the transaction: a
     * settings store that fails inside it could mark the whole transaction for
     * rollback even when the failure is caught, and the log must never be the
     * reason an export is lost. The transaction hands its response map out through
     * committed; a refusal leaves it null and is returned as it is. */
    def recordExport = { String loggedKey, Map<String, Object> written ->
        if (loggedKey == null || loggedKey.isEmpty()) {
            return [state: "failed", reason: "The export named no space key, so it was not logged."] as Map<String, Object>
        }
        try {
            Map<String, Object> logStore = ExportLog.open([ComponentLocator.class.getClassLoader(),
                Thread.currentThread().getContextClassLoader(), ExportLog.class.getClassLoader()],
                { Class type -> ComponentLocator.getComponent(type) })
            if (logStore.get("ok") != Boolean.TRUE) {
                return [state: "failed", reason: String.valueOf(logStore.get("error"))] as Map<String, Object>
            }
            Object exporter = AuthenticatedUserThreadLocal.get()
            Map<String, Object> logEntry = ExportLog.entry("confluence", loggedKey, ExportLog.stamp(),
                exporter == null ? null : String.valueOf(Pc.duck(exporter, "getName", null)),
                [target: null, spaceKey: written.get("spaceKey"), pageId: written.get("pageId"),
                 title: written.get("title"), parentPageId: written.get("parentPageId"),
                 parentTitle: written.get("parentTitle")] as Map<String, Object>)
            return ExportLog.write(logStore.get("settings"), "confluence", loggedKey, logEntry)
        } catch (Throwable error) {
            return [state: "failed", reason: "The export log could not be written: " +
                error.getClass().getSimpleName()] as Map<String, Object>
        }
    }
    Map<String, Object> committed = null
    try {
        Object finished = PageExportTransaction.execute({ ->
            Space space = null
            try {
                space = spaceService.getKeySpaceLocator(spaceKey).getSpace()
            } catch (Exception error) {
                return refuse(500, "validate", "The space \"" + spaceKey + "\" could not be read: " +
                    Cx.errorDetail(error))
            }
            if (space == null) {
                return refuse(400, "validate", "There is no space with the key \"" + spaceKey + "\".")
            }

            /* Three outcomes, kept apart in the response: no parent, a parent that was
             * found, and a parent this run created. Creating is never reported as finding -
             * an administrator who reads "found" believes the page was already there and
             * stops looking for the one that was just made. */
            Page parentPage = null
            String parentAction = "none"

            if (!parentRaw.isEmpty()) {
                long parentId = 0L
                try {
                    parentId = Long.parseLong(parentRaw)
                } catch (NumberFormatException ignored) {
                    return refuse(400, "validate", "The parent page ID \"" + parentRaw + "\" is not a number.")
                }
                try {
                    parentPage = pageService.getIdPageLocator(parentId).getPage()
                } catch (Exception error) {
                    return refuse(500, "validate", "The parent page could not be read: " + Cx.errorDetail(error))
                }
                if (parentPage == null) {
                    return refuse(400, "validate", "There is no page with the ID " + parentRaw + ".")
                }
                if (!spaceKey.equalsIgnoreCase(String.valueOf(parentPage.getSpaceKey()))) {
                    return refuse(400, "validate", "The parent page " + parentRaw + " sits in space \"" +
                        String.valueOf(parentPage.getSpaceKey()) + "\", not in \"" + spaceKey + "\".")
                }
                parentAction = "found"
            }

            /* ---- Remark read ------------------------------------------------------- */

            /* The exact locator returns the persistence Page the remark parser and the
             * write path below both work on. */
            Page existingPage = null
            try {
                existingPage = pageService.getTitleAndSpaceKeyPageLocator(spaceKey, title).getPage()
            } catch (Exception error) {
                return refuse(409, "read", "The existing page could not be read (" + Cx.errorDetail(error) +
                    "). Nothing is written, so no remark can be lost.")
            }

            RemarkRead read = new RemarkRead()
            if (existingPage != null) {
                String existingStorage = null
                try {
                    existingStorage = existingPage.getBodyAsString()
                } catch (Exception error) {
                    return refuse(409, "read", "The body of the existing page could not be read (" +
                        Cx.errorDetail(error) + "). Nothing is written, so no remark can be lost.")
                }
                read = Cx.parseRemarks(existingStorage)
                read.pageId = existingPage.getIdAsString()
                read.pageVersion = existingPage.getVersion()
            }

            /* Fail closed. This is the only path to a write and a FAILED read never passes
             * it: no create, no update, reported to the caller as a failure. A page that
             * would lose an administrator's own text is never produced. */
            if (!read.isWriteAllowed()) {
                return Http.json(responseClass, 409, Cx.readRefusal(read, spaceKey, title, started))
            }

            /* ---- Parent page from a typed title ------------------------------------ */

            /* There is no Create button. A title that was typed and never picked is
             * resolved here, in the generating request, which is the only moment at which
             * the answer is still current. It sits AFTER the fail-closed remark read on
             * purpose: a run that is about to be refused with a 409 must not leave a
             * container page behind that nothing was ever filed under.
             *
             * The exact title is re-checked immediately before the create, not only in the
             * search the browser ran earlier. That covers the page somebody else created in
             * between and the administrator who saw a hit, did not click it and generated
             * anyway. Neither produces a second page with the same title. A failed read
             * stays a failed read and never degrades into "no such page", which would be
             * answered by creating a duplicate. */
            if (parentPage == null && !parentTitleRaw.isEmpty()) {
                try {
                    parentPage = pageService.getTitleAndSpaceKeyPageLocator(spaceKey, parentTitleRaw).getPage()
                } catch (Exception error) {
                    return refuse(500, "parent", "The parent page \"" + parentTitleRaw + "\" could not be looked " +
                        "up in \"" + spaceKey + "\" (" + Cx.errorDetail(error) + "). That is a failed read, not a " +
                        "space without that page, so nothing was created and nothing is written.")
                }

                if (parentPage != null) {
                    parentAction = "found"
                } else {
                    try {
                        Page container = new Page()
                        container.setVersion(1)
                        container.setSpace(space)
                        container.setTitle(parentTitleRaw)
                        container.setBodyContent(new BodyContent(container, Cx.PARENT_BODY, BodyType.XHTML))
                        container.setCreator(AuthenticatedUserThreadLocal.get())
                        pageManager.saveContentEntity(container, DefaultSaveContext.SUPPRESS_NOTIFICATIONS)
                        parentPage = pageService.getTitleAndSpaceKeyPageLocator(spaceKey, parentTitleRaw).getPage()
                    } catch (Exception error) {
                        return refuse(500, "parent", "The parent page \"" + parentTitleRaw + "\" could not be " +
                            "created in \"" + spaceKey + "\" (" + Cx.errorDetail(error) + "). Nothing is written: a " +
                            "report filed at the top level of the space instead would sit where nobody looks for it.")
                    }
                    if (parentPage == null) {
                        return refuse(500, "parent", "The parent page \"" + parentTitleRaw + "\" is not readable " +
                            "after the save, so the report has no confirmed place to go. Nothing is written.")
                    }
                    parentAction = "created"
                }
            }

            /* ---- Write ------------------------------------------------------------- */

            /* The instance block on the page is read from this instance, never taken from
             * the payload the browser sent back. */
            Map<String, String> identity = Cw.instanceIdentity()
            Object instanceNode = request.get("instance")
            Map<String, Object> instanceMap = instanceNode instanceof Map
                ? (Map<String, Object>) instanceNode : new LinkedHashMap<String, Object>()
            Iterator<String> fieldCursor = ["baseUrl", "title", "confluenceVersion"].iterator()
            while (fieldCursor.hasNext()) {
                String field = fieldCursor.next()
                if (identity.get(field) != null) {
                    instanceMap.put(field, identity.get(field))
                }
            }
            request.put("instance", instanceMap)

            ExportOutcome outcome = Cx.render(request, read)

            String action = existingPage == null ? "created" : "updated"
            int writtenVersion = existingPage == null ? 1 : read.pageVersion + 1
            String pageId = read.pageId

            /* The parent named in this run, and what this run does about the position of an
             * existing page. Both are decided before the write so the branches below only
             * carry it out. */
            String requestedParentId = parentPage == null ? null : parentPage.getIdAsString()
            String moveDecision = Cx.MOVE_NOT_REQUESTED
            String moveError = null
            boolean parentReadBackOk = false
            String actualParentId = null

            try {
                if (existingPage == null) {
                    Page fresh = new Page()
                    fresh.setVersion(1)
                    fresh.setSpace(space)
                    fresh.setTitle(title)
                    fresh.setBodyContent(new BodyContent(fresh, outcome.storage, BodyType.XHTML))
                    fresh.setCreator(AuthenticatedUserThreadLocal.get())
                    if (parentPage != null) {
                        /* Ancestors run from the root of the space downwards, so the parent
                         * is appended last. The create path carries the parent in the entity
                         * itself; the update path below moves an existing page instead. */
                        moveDecision = Cx.MOVE_REQUESTED
                        fresh.setParentPage(parentPage)
                        parentPage.addChild(fresh)
                        List<Page> ancestors = new ArrayList<Page>()
                        List<Page> parentAncestors = parentPage.getAncestors()
                        if (parentAncestors != null) {
                            ancestors.addAll(parentAncestors)
                        }
                        ancestors.add(parentPage)
                        fresh.setAncestors(ancestors)
                    }
                    pageManager.saveContentEntity(fresh, DefaultSaveContext.SUPPRESS_NOTIFICATIONS)
                } else {
                    /* saveContentEntity(obj, origObj, ctx) is the documented history path:
                     * the modified as well as the original version of the object are handed
                     * over. The fetched entity carries the modification, so its
                     * pre-modification state is taken first and passed as the original. The
                     * body is all this save carries: the position is a separate operation
                     * and is handled right after it. */
                    Page original = (Page) existingPage.clone()
                    existingPage.setBodyAsString(outcome.storage)
                    pageManager.saveContentEntity(existingPage, original, DefaultSaveContext.SUPPRESS_NOTIFICATIONS)

                    /* A parent named in this run is applied to a page that already exists,
                     * not only to one this run creates. A run that names no parent still
                     * does not touch the position, so a page an administrator moved by hand
                     * stays moved. movePageAsChild owns the ancestor list; it is not
                     * hand-rolled here. */
                    Page currentParent = null
                    try {
                        currentParent = existingPage.getParent()
                    } catch (Exception ignored) {
                        currentParent = null
                    }
                    moveDecision = Cx.moveDecision(requestedParentId,
                        currentParent == null ? null : currentParent.getIdAsString())
                    if (Cx.MOVE_REQUESTED.equals(moveDecision)) {
                        try {
                            pageManager.movePageAsChild(existingPage, parentPage)
                        } catch (Exception error) {
                            /* The report is written at this point. A failed move costs the
                             * position and is reported as such below; it never costs the
                             * report, and it is never swallowed either. */
                            moveError = Cx.errorDetail(error)
                        }
                    }
                }

                /* Read back rather than trusting the save. The id and the version that go
                 * into the response are the ones the page actually carries afterwards. */
                Page stored = pageService.getTitleAndSpaceKeyPageLocator(space.getKey(), title).getPage()
                if (stored == null) {
                    return refuse(500, "write", "The page could not be written: it is not readable after the save.")
                }
                pageId = stored.getIdAsString()
                writtenVersion = stored.getVersion()

                /* The position is read back too. A move that returned without throwing is a
                 * report about itself, not a measurement of the tree, and the create path
                 * setting an ancestor list on an entity is no different. What goes into the
                 * response is the chain the page actually carries afterwards.
                 *
                 * A chain that cannot be read leaves parentReadBackOk false, which the
                 * verdict below turns into "unknown" - never into a move that worked and
                 * never into one that failed. */
                try {
                    List<Page> storedAncestors = stored.getAncestors()
                    List<String> ancestorIds = null
                    if (storedAncestors != null) {
                        ancestorIds = new ArrayList<String>()
                        Iterator<Page> storedAncestorCursor = storedAncestors.iterator()
                        while (storedAncestorCursor.hasNext()) {
                            Page ancestor = storedAncestorCursor.next()
                            ancestorIds.add(ancestor == null ? null : ancestor.getIdAsString())
                        }
                    }
                    Map<String, Object> chain = Cx.innermostAncestor(ancestorIds)
                    parentReadBackOk = chain.get("measured") == Boolean.TRUE
                    actualParentId = chain.get("parentId") == null ? null : chain.get("parentId").toString()
                } catch (Exception ignored) {
                    parentReadBackOk = false
                    actualParentId = null
                }
            } catch (Exception error) {
                /* Nothing was written on this path, whichever failure it was: the save threw
                 * and the read-back below it never ran. What differs is what the caller is
                 * told, and one of them is not a fault at all. */
                Map<String, Object> refusal = Cx.writeRefusal(error)
                return refuse(((Integer) refusal.get("status")).intValue(), "write",
                    String.valueOf(refusal.get("message")))
            }

            String writtenUrl = Cw.pageUrl(identity.get("baseUrl"), pageId)
            if (writtenUrl == null) {
                outcome.warnings.add("The page was written, but the base URL of this instance could not be read, " +
                    "so the result carries no link to it.")
            }

            /* The measured verdict on the position. It is computed from the read-back, not
             * from the fact that a move was attempted, and a run that named no parent gets
             * a null rather than a claim it never made. */
            Map<String, Object> parentVerdict = Cx.parentOutcome(requestedParentId, parentReadBackOk,
                actualParentId, moveError)
            if (parentVerdict.get("reason") != null) {
                outcome.warnings.add(parentVerdict.get("reason").toString())
            }

            Map<String, Object> spaceIdentity = Cx.sub(request, "space")
            String overviewLabel = Cx.str(spaceIdentity, "name", Cx.str(spaceIdentity, "key", title))
            Map overview = OverviewExport.maintain("confluence", requestedParentId, pageId, title, spaceKey, overviewLabel,
                outcome.sections,
                { -> overviewRead(pageService, requestedParentId) },
                { Map page, String storage -> overviewSave(pageManager, page, storage) })

            Map<String, Object> response = new LinkedHashMap<String, Object>()
            response.put("ok", Boolean.TRUE)
            response.put("written", Boolean.TRUE)
            response.put("action", action)
            response.put("spaceKey", spaceKey)
            response.put("title", title)
            response.put("pageId", pageId)
            response.put("pageVersion", Integer.valueOf(writtenVersion))
            response.put("pageUrl", writtenUrl)
            response.put("parentPageId", parentPage == null ? null : parentPage.getIdAsString())
            response.put("parentAction", parentAction)
            response.put("parentTitle", parentPage == null ? null : parentPage.getTitle())
            response.put("parentPageUrl", parentPage == null
                ? null : Cw.pageUrl(identity.get("baseUrl"), parentPage.getIdAsString()))
            Cx.putWriteOutcome(response, moveDecision, parentVerdict, read, outcome)
            response.put("overview", overview)
            response.put("warnings", outcome.warnings)

            committed = response
            return answer(response)
        })
        if (committed == null) {
            return finished
        }
        committed.put("exportLog", recordExport(Cx.str(Cx.sub(request, "space"), "key", ""), committed))
        return answer(committed)
    } catch (PageExportRejected rejected) {
        return rejected.response
    } catch (Exception error) {
        return refuse(500, "transaction", "The export transaction could not be confirmed (" +
            Cx.errorDetail(error) + "). Check the destination pages before exporting again.")
    }

}
