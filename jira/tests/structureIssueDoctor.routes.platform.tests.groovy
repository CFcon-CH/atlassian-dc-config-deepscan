import com.almworks.integers.IntArray
import com.almworks.integers.LongArray
import com.almworks.jira.structure.api.StructureComponents
import com.almworks.jira.structure.api.forest.ForestService
import com.almworks.jira.structure.api.forest.ForestSource
import com.almworks.jira.structure.api.forest.ForestSpec
import com.almworks.jira.structure.api.forest.VersionedForest
import com.almworks.jira.structure.api.forest.raw.ArrayForest
import com.almworks.jira.structure.api.item.CoreIdentities
import com.almworks.jira.structure.api.permissions.PermissionLevel
import com.almworks.jira.structure.api.row.RowManager
import com.almworks.jira.structure.api.row.StructureRow
import com.almworks.jira.structure.api.structure.Structure
import com.almworks.jira.structure.api.structure.StructureManager
import com.atlassian.jira.bc.issue.IssueService
import com.atlassian.jira.component.ComponentAccessor
import com.atlassian.jira.issue.CustomFieldManager
import com.atlassian.jira.issue.IssueManager
import com.atlassian.jira.issue.MutableIssue
import com.atlassian.jira.issue.issuetype.IssueType
import com.atlassian.jira.issue.status.Status
import com.atlassian.jira.permission.ProjectPermissions
import com.atlassian.jira.security.JiraAuthenticationContext
import com.atlassian.jira.security.PermissionManager
import com.atlassian.jira.security.groups.GroupManager
import com.atlassian.jira.user.ApplicationUser
import com.atlassian.jira.util.SimpleErrorCollection
import com.atlassian.plugin.PluginAccessor
import com.onresolve.scriptrunner.runner.rest.common.CustomEndpointDelegate
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import groovy.transform.TypeChecked
import platform.fixture.http.RestFixture

import java.lang.reflect.Field
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.regex.Matcher

/** Add Doctor's DSL names locally; declaration metadata and handlers come from the shipped run(). */
@TypeChecked
final class DoctorRouteScript extends structureIssueDoctor {
    void structureIssueDoctor(Map<String, ?> config, Closure<?> handler) {
        register('structureIssueDoctor', config, handler)
    }
    void structureIssueDoctorAnalyze(Map<String, ?> config, Closure<?> handler) {
        register('structureIssueDoctorAnalyze', config, handler)
    }
    void structureIssueDoctorPlan(Map<String, ?> config, Closure<?> handler) {
        register('structureIssueDoctorPlan', config, handler)
    }
    void structureIssueDoctorApply(Map<String, ?> config, Closure<?> handler) {
        register('structureIssueDoctorApply', config, handler)
    }
    void structureIssueDoctorStatus(Map<String, ?> config, Closure<?> handler) {
        register('structureIssueDoctorStatus', config, handler)
    }
    void structureIssueDoctorFix(Map<String, ?> config, Closure<?> handler) {
        register('structureIssueDoctorFix', config, handler)
    }
}

/** The only servlet surface accepted by these Object-typed handlers. */
@TypeChecked
final class DoctorRouteRequest {
    final String type
    int reads

    DoctorRouteRequest(String type) { this.type = type }

    String getContentType() {
        reads++
        return type
    }
}

@TypeChecked
final class DoctorRouteSuite {
    private final DoctorRouteScript script = new DoctorRouteScript()
    private final RestFixture rest
    private final List<String> unexpected = []
    private final List<String> effects = []
    private boolean authenticated
    private boolean catalogUnavailable
    private boolean duplicateForest
    private boolean forestUnavailable
    private boolean structureUnavailable

    DoctorRouteSuite(RestFixture rest) { this.rest = rest }

    static void main(String[] args) {
        assert args.length == 1: 'Pass the JAX-RS namespace (javax or jakarta)'
        verify(args[0])
    }

    static void verify(String profile) {
        assert profile in ['javax', 'jakarta']
        ClassLoader loader = DoctorRouteSuite.classLoader
        String alternate = profile == 'javax' ? 'jakarta' : 'javax'
        try {
            Class.forName(alternate + '.ws.rs.core.Response', false, loader)
            assert false: 'The alternate JAX-RS namespace leaked into this JVM'
        } catch (ClassNotFoundException expected) {
            // In the javax JVM, the production fallback must actually execute.
        }
        RestFixture rest = (RestFixture) loader.loadClass('platform.fixture.http.' + profile + '.Provider')
            .getDeclaredConstructor().newInstance()
        AutoCloseable installed = rest.install()
        try {
            new DoctorRouteSuite(rest).verifyRoutes()
        } finally {
            installed.close()
        }
        println "Doctor routes (${profile}): six declarations, request guards, report flow, and disabled repair verified"
    }

    private void verifyRoutes() {
        ApplicationUser actor = api(ApplicationUser) { Method method, Object[] args ->
            assert args.length == 0
            if (method.name == 'getKey') return 'doctor-admin'
            assert method.name == 'getDisplayName'
            return 'Doctor Admin'
        }
        MutableIssue issue = exampleIssue(17L, 'ABC-17')
        MutableIssue parent = exampleIssue(18L, 'ABC-18')
        Map<Class<?>, Object> jira = [:]
        jira.put(JiraAuthenticationContext, api(JiraAuthenticationContext) { Method method, Object[] args ->
            assert method.name == 'getLoggedInUser' && args.length == 0
            return authenticated ? actor : null
        })
        jira.put(IssueService, api(IssueService) { Method method, Object[] args ->
            if (method.name == 'isEditable') {
                assert args.length == 2 && args[0].is(issue) && args[1].is(actor)
                effects.add('editable')
                return true
            }
            assert method.name == 'getIssue' && args.length == 2 && args[0].is(actor)
            assert args[1] in ['ABC-404', 'ABC-17']
            effects.add('issue:' + args[1])
            if (args[1] == 'ABC-17') return new IssueService.IssueResult(issue, new SimpleErrorCollection())
            return new IssueService.IssueResult(null, new SimpleErrorCollection('Issue is not visible'))
        })
        jira.put(IssueManager, api(IssueManager) { Method method, Object[] args ->
            assert method.name == 'getIssueObject' && args.toList() == [18L]
            effects.add('parent:18')
            return parent
        })
        jira.put(PermissionManager, api(PermissionManager) { Method method, Object[] args ->
            assert method.name == 'hasPermission' && args.length == 3
            assert args[0] == ProjectPermissions.EDIT_ISSUES && args[1].is(issue) && args[2].is(actor)
            effects.add('permission:EDIT_ISSUES')
            return true
        })
        jira.put(CustomFieldManager, api(CustomFieldManager) { Method method, Object[] args ->
            if (method.name == 'getCustomFieldObjectsByName') {
                assert args.toList() == ['Strategische Ziele KPI']
                return Collections.emptyList()
            }
            assert method.name == 'getCustomFieldObjects' && args.length == 0
            return Collections.emptyList()
        })
        jira.put(GroupManager, api(GroupManager) { Method method, Object[] args ->
            assert method.name == 'isUserInGroup' && args.length == 2 && args[0].is(actor)
            assert args[1] == 'jira-administrators'
            return true
        })
        jira.put(PluginAccessor, api(PluginAccessor) { Method method, Object[] args ->
            assert method.name == 'getPlugin' && args.length == 1
            assert args[0] in ['com.atlassian.jpo', 'com.codebarrel.addons.automation']
            return null
        })
        ComponentAccessor.Worker worker = api(ComponentAccessor.Worker) { Method method, Object[] args ->
            assert method.name == 'getComponent' && args.length == 1 && jira.containsKey(args[0])
            return jira.get(args[0])
        }
        ComponentAccessor.Worker previous = ComponentAccessor.initialiseWorker(worker)
        try {
            script.run()
            verifyDeclarationsAndGuards()
            wirePluginModule()
            verifyCatalogAndReports()
            verifyRepairRoutes()
            verifyLegacyInspectionRefusesWrites()
        } finally {
            ComponentAccessor.initialiseWorker(previous)
            assert unexpected.isEmpty(): unexpected
        }
    }

    private MutableIssue exampleIssue(long id, String key) {
        IssueType type = api(IssueType) { Method method, Object[] args ->
            assert method.name == 'getName' && args.length == 0
            return 'Task'
        }
        Status status = api(Status) { Method method, Object[] args ->
            assert method.name == 'getName' && args.length == 0
            return 'Open'
        }
        Map<String, Object> values = [getId: id, getKey: key, getSummary: 'Task ' + key,
                                      getIssueType: type, getStatus: status]
        api(MutableIssue) { Method method, Object[] args ->
            assert args.length == 0 && values.containsKey(method.name)
            return values.get(method.name)
        }
    }

    private void verifyDeclarationsAndGuards() {
        Map<String, String> verbs = [
            structureIssueDoctor: 'GET', structureIssueDoctorAnalyze: 'POST',
            structureIssueDoctorPlan: 'POST', structureIssueDoctorApply: 'POST',
            structureIssueDoctorStatus: 'GET', structureIssueDoctorFix: 'POST'
        ]
        assert script.routeKeys() == verbs.collect { String name, String verb -> name + ' ' + verb }.toSet()
        DoctorRouteRequest unread = new DoctorRouteRequest('text/plain')
        for (Map.Entry<String, String> declaration : verbs.entrySet()) {
            String name = declaration.key
            String verb = declaration.value
            CustomEndpointDelegate.Endpoint route = script.route(name, verb)
            assert route.config == [httpMethod: verb, groups: ['jira-administrators']]
            assert route.handler.maximumNumberOfParameters == (verb == 'GET' ? 2 : 3)
            error(name, verb, 401, 'AUTHENTICATION_REQUIRED', [extra: '1'], 'not JSON', unread)
        }
        assert unread.reads == 0

        authenticated = true
        for (Map.Entry<String, String> declaration : verbs.entrySet()) {
            String name = declaration.key
            String verb = declaration.value
            error(name, verb, 400, 'UNSUPPORTED_QUERY_PARAMETER', [extra: '1'], 'not JSON', unread)
            if (verb == 'POST') {
                DoctorRouteRequest plain = new DoctorRouteRequest('text/plain')
                error(name, verb, 415, 'UNSUPPORTED_MEDIA_TYPE', [:], 'not JSON', plain)
                assert plain.reads == 1
                error(name, verb, 400, 'INVALID_JSON', [:], '[1]')
            }
        }
        assert unread.reads == 0
        assert effects.isEmpty()
        // 66,000 UTF-8 bytes but only 33,000 characters: Plan rejects it; Analyze reaches JSON parsing.
        String multiByteBody = '\u00E9' * 33000
        error('structureIssueDoctorPlan', 'POST', 413, 'REQUEST_TOO_LARGE', [:], multiByteBody)
        error('structureIssueDoctorAnalyze', 'POST', 400, 'INVALID_JSON', [:], multiByteBody)
    }

    private void wirePluginModule() {
        Structure choice = api(Structure) { Method method, Object[] args ->
            assert args.length == 0
            if (method.name == 'getId') return 7L
            assert method.name == 'getName'
            return 'Planning <North> & Docs'
        }
        StructureManager manager = api(StructureManager) { Method method, Object[] args ->
            if (method.name == 'getAllStructures') {
                assert args.toList() == [PermissionLevel.VIEW]
                effects.add('catalog:VIEW')
                if (catalogUnavailable) throw new IllegalStateException('catalog offline')
                return [choice]
            }
            assert method.name == 'getStructure' && args.toList() == [7L, PermissionLevel.VIEW]
            effects.add('structure:7:VIEW')
            if (structureUnavailable) throw new IllegalStateException('Structure unavailable')
            return choice
        }
        ArrayForest empty = new ArrayForest(new LongArray(), new IntArray()).makeImmutable()
        ArrayForest duplicate = new ArrayForest(new LongArray([21L, 22L, 23L] as long[]),
            new IntArray([0, 0, 1] as int[])).makeImmutable()
        ForestSource source = api(ForestSource) { Method method, Object[] args ->
            assert method.name == 'getLatest' && args.length == 0
            if (forestUnavailable) throw new IllegalStateException('Forest unavailable')
            return new VersionedForest(duplicateForest ? duplicate : empty, VersionedForest.EMPTY.getVersion())
        }
        ForestService forests = api(ForestService) { Method method, Object[] args ->
            assert method.name == 'getForestSource' && args.toList() == [ForestSpec.structure(7L)]
            effects.add('forest:7')
            return source
        }
        RowManager rows = api(RowManager) { Method method, Object[] args ->
            assert method.name == 'getRow' && args.length == 1 && args[0] in [21L, 22L, 23L]
            long issueId = args[0] == 22L ? 18L : 17L
            effects.add('row:' + args[0])
            return api(StructureRow) { Method member, Object[] rowArgs ->
                assert member.name == 'getItemId' && rowArgs.length == 0
                return CoreIdentities.issue(issueId)
            }
        }
        StructureComponents components = api(StructureComponents) { Method method, Object[] args ->
            assert args.length == 0
            if (method.name == 'getStructureManager') return manager
            if (method.name == 'getRowManager') return rows
            assert method.name == 'getForestService'
            return forests
        }
        // Offline @PluginModule is an inert annotation. Populate just the shared captured local;
        // run the original compiled script, gateway, readers, applications and renderer unchanged.
        Closure<?> route = script.route('structureIssueDoctor', 'GET').handler
        Object application = capture(route, 'doctorApplication').get()
        Object gateway = field(application, 'catalog')
        Closure<?> reader = (Closure<?>) field(gateway, 'catalogReader')
        Reference<Object> module = capture(reader, 'structureComponents')
        assert module.get() == null
        module.set(components)
    }

    private void verifyCatalogAndReports() {
        Map<String, Object> listing = json(send('structureIssueDoctor', 'GET', [format: 'JsOn']), 200)
        assert listing == [ok: true, state: 'COMPLETE', reason: null,
            structures: [[id: 7, name: 'Planning <North> & Docs']]]
        String index = html(send('structureIssueDoctor', 'GET'), 200)
        assert index.contains('<option value="7">Planning &lt;North&gt; &amp; Docs (#7)</option>')
        assert !index.contains('Planning <North>') && !index.contains('data-snapshot-id="')
        assert effects == ['catalog:VIEW', 'catalog:VIEW']
        effects.clear()

        catalogUnavailable = true
        Map<String, Object> unavailable = json(send('structureIssueDoctor', 'GET', [format: 'json']), 503)
        assert unavailable.get('ok') == false && unavailable.get('state') == 'FAILED'
        assert unavailable.get('structures') == [] && unavailable.get('reason')
        assert html(send('structureIssueDoctor', 'GET'), 503).contains('Structure-Liste unvollst\u00E4ndig')
        error('structureIssueDoctorAnalyze', 'POST', 503, 'STRUCTURE_CATALOG_UNAVAILABLE', [:], analyzeBody(7L))
        assert effects == ['catalog:VIEW', 'catalog:VIEW', 'catalog:VIEW']
        catalogUnavailable = false
        effects.clear()

        error('structureIssueDoctorAnalyze', 'POST', 400, 'INVALID_ANALYZE_REQUEST', [:], '{}')
        error('structureIssueDoctorAnalyze', 'POST', 404, 'STRUCTURE_NOT_VISIBLE', [:], analyzeBody(8L))
        error('structureIssueDoctorAnalyze', 'POST', 404, 'ISSUE_NOT_VISIBLE', [:], analyzeBody(7L, 'abc-404'))
        assert effects == ['catalog:VIEW', 'catalog:VIEW', 'issue:ABC-404']
        effects.clear()

        DoctorRouteRequest jsonWithCharset = new DoctorRouteRequest('Application/JSON; charset=utf-8')
        String analysis = html(send('structureIssueDoctorAnalyze', 'POST', [:], analyzeBody(7L), jsonWithCharset), 200)
        assert jsonWithCharset.reads == 1
        assert analysis.contains('<option value="7" selected>') && analysis.contains('Analyse der Structure #7')
        assert analysis.contains('Teilergebnis: Nicht alle Pr\u00FCfbereiche konnten ausgewertet werden.')
        assert analysis.contains('Angefragtes Auditfenster: 12 Tage.')
        assert analysis.contains('<td>Structure und Generatoren</td><td>Vollst\u00E4ndig gelesen</td>')
        assert analysis.contains('<td>Globale Jira-Hierarchie</td><td>Nicht verf\u00FCgbar</td>')
        Matcher snapshot = (analysis =~ /data-snapshot-id="(analysis-[a-f0-9]{24})"/)
        assert snapshot.find()
        assert effects == ['catalog:VIEW', 'structure:7:VIEW', 'forest:7', 'catalog:VIEW']
        effects.clear()

        error('structureIssueDoctorPlan', 'POST', 400, 'INVALID_PLAN_REQUEST', [:], '{}')
        String missing = html(send('structureIssueDoctorPlan', 'POST', [:], planBody('unknown')), 404)
        assert missing.contains('unknown-snapshot') && !missing.contains('data-snapshot-id="')
        String plan = html(send('structureIssueDoctorPlan', 'POST', [:], planBody(snapshot.group(1))), 200)
        assert plan.contains('data-snapshot-id="' + snapshot.group(1) + '"')
        assert plan.contains('<h2>Reparaturplan</h2>')
        assert plan.contains('Keine ausf\u00FChrbare Reparatur ausgew\u00E4hlt.')
        assert effects == ['catalog:VIEW', 'structure:7:VIEW', 'forest:7', 'catalog:VIEW']
        effects.clear()
    }

    private void verifyRepairRoutes() {
        error('structureIssueDoctorApply', 'POST', 400, 'INVALID_APPLY_REQUEST', [:], '{}')
        String apply = JsonOutput.toJson([snapshotId: 'analysis-example', repairPackageId: 'package-example',
            operationId: 'operation-example', confirmStructureChange: true, confirmJiraDataChange: true])
        Map<String, Object> refused = json(send('structureIssueDoctorApply', 'POST', [:], apply), 409)
        assert refused.keySet() == ['ok', 'code', 'operation', 'replayed', 'blockers'] as Set
        assert refused.get('ok') == false && refused.get('code') == 'APPLY_UNAVAILABLE'
        assert refused.get('operation') == null && refused.get('replayed') == false
        assert !((List<?>) refused.get('blockers')).isEmpty()
        error('structureIssueDoctorStatus', 'GET', 400, 'INVALID_STATUS_REQUEST')
        // Disabled infrastructure blocks status before the operation lookup.
        assert json(send('structureIssueDoctorStatus', 'GET', [operationId: 'operation-example']), 409) == refused

        error('structureIssueDoctorFix', 'POST', 400, 'INVALID_FIX_REQUEST', [:], '{}')
        error('structureIssueDoctorFix', 'POST', 400, 'CONFIRMATION_REQUIRED', [:], fixBody('7', 'no'))
        error('structureIssueDoctorFix', 'POST', 400, 'INVALID_STRUCTURE_ID', [:], fixBody('bad', 'SET_PARENT_LINK'))
        Map<String, Object> legacy = error('structureIssueDoctorFix', 'POST', 404, 'ISSUE_NOT_FOUND_OR_NOT_VISIBLE',
            [:], fixBody('7', 'SET_PARENT_LINK'))
        assert legacy.get('details') == [messages: ['Issue is not visible'], fields: [:]]
        assert effects == ['issue:ABC-404']
        effects.clear()
    }

    private void verifyLegacyInspectionRefusesWrites() {
        String request = JsonOutput.toJson([structureId: 7, issueKey: ' abc-17 ', confirm: 'SET_PARENT_LINK'])
        String route = 'structureIssueDoctorFix'
        structureUnavailable = true
        error(route, 'POST', 404, 'STRUCTURE_NOT_FOUND_OR_NOT_VISIBLE', [:], request)
        assert effects == ['issue:ABC-17', 'structure:7:VIEW']
        effects.clear()

        structureUnavailable = false
        forestUnavailable = true
        error(route, 'POST', 500, 'STRUCTURE_FOREST_READ_FAILED', [:], request)
        assert effects == ['issue:ABC-17', 'structure:7:VIEW', 'forest:7']
        effects.clear()

        forestUnavailable = false
        duplicateForest = true
        Map payload = error(route, 'POST', 409, 'FIX_NOT_AVAILABLE', [:], request)
        Map diagnosis = (Map) payload.get('diagnosis')
        assert diagnosis.get('primaryDiagnosis') == 'SOURCE_FIELD_NOT_UNIQUE_OR_NOT_IN_CONTEXT'
        Map duplicates = (Map) diagnosis.get('duplicates')
        assert duplicates.get('occurrenceCount') == 2 && duplicates.get('detected') == true
        assert ((List<Map>) duplicates.get('reasons'))*.get('code') == ['ROOT_AND_CHILD_PATHS',
            'MULTIPLE_HIERARCHY_PATHS', 'NO_DUPLICATES_FILTER']
        List<Map> occurrences = (List<Map>) duplicates.get('occurrences')
        assert occurrences*.get('rowId') == [21, 23]
        assert occurrences*.get('parentRowId') == [null, 22]
        assert occurrences*.get('parentIssueId') == [null, 18]
        assert ((Map) diagnosis.get('fix')).get('available') == false
        assert effects == ['issue:ABC-17', 'structure:7:VIEW', 'forest:7', 'row:21', 'row:22', 'row:23',
                           'row:22', 'parent:18',
                           'editable', 'permission:EDIT_ISSUES']
    }

    private RestFixture.Reply send(String name, String verb, Map<String, String> query = [:],
                                    String body = null, DoctorRouteRequest request = new DoctorRouteRequest('application/json')) {
        Object response = script.route(name, verb).dispatch(rest.query(query), body, request)
        Class<?> api = rest.responseType()
        assert api.isInstance(response)
        Method header = api.getMethod('getHeaderString', String)
        assert header.invoke(response, 'Cache-Control') == 'no-store, private'
        assert header.invoke(response, 'X-Content-Type-Options') == 'nosniff'
        return rest.snapshot(response)
    }

    private Map<String, Object> error(String name, String verb, int status, String code,
                                      Map<String, String> query = [:], String body = null,
                                      DoctorRouteRequest request = new DoctorRouteRequest('application/json')) {
        Map<String, Object> payload = json(send(name, verb, query, body, request), status)
        assert payload.get('ok') == false && payload.get('error') == code: payload
        return payload
    }

    private static Map<String, Object> json(RestFixture.Reply reply, int status) {
        assert reply.status() == status: reply
        assert reply.type() == 'application/json;charset=UTF-8'
        return (Map<String, Object>) new JsonSlurper().parseText((String) reply.entity())
    }

    private static String html(RestFixture.Reply reply, int status) {
        assert reply.status() == status: reply
        assert reply.type() == 'text/html;charset=UTF-8'
        return (String) reply.entity()
    }

    private static String analyzeBody(long id, String issue = null) {
        JsonOutput.toJson([structureId: id, issueKeyFilter: issue, requestedAuditDays: 12,
            ruleExportRef: null, auditExportRef: null, ruleExportJson: null, auditExportJson: null])
    }

    private static String planBody(String id) {
        JsonOutput.toJson([snapshotId: id, findingGroupIds: [], retainOccurrenceByGroup: [:], selectedPermanentRowIds: []])
    }

    private static String fixBody(String id, String confirm) {
        JsonOutput.toJson([structureId: id, issueKey: ' abc-404 ', confirm: confirm])
    }

    private static Reference<Object> capture(Closure<?> receiver, String name) {
        (Reference<Object>) field(receiver, name)
    }

    private static Object field(Object receiver, String name) {
        Field declared = receiver.class.getDeclaredField(name)
        declared.setAccessible(true)
        return declared.get(receiver)
    }

    private <T> T api(Class<T> type, Closure<?> behavior) {
        InvocationHandler handler = { Object receiver, Method method, Object[] args ->
            try {
                return behavior.call(method, args == null ? new Object[0] : args)
            } catch (AssertionError failure) {
                // Snapshot readers catch Throwable. Don't let them turn fixture errors into valid partial reports.
                unexpected.add(type.simpleName + '.' + method.name + ': ' + failure.message)
                throw failure
            }
        } as InvocationHandler
        return type.cast(Proxy.newProxyInstance(type.classLoader, [type] as Class[], handler))
    }
}
