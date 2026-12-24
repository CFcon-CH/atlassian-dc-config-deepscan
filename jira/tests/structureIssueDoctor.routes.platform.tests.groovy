import com.almworks.integers.IntArray
import com.almworks.integers.LongArray
import com.almworks.jira.structure.api.StructureComponents
import com.almworks.jira.structure.api.forest.ForestService
import com.almworks.jira.structure.api.forest.ForestSource
import com.almworks.jira.structure.api.forest.ForestSpec
import com.almworks.jira.structure.api.forest.VersionedForest
import com.almworks.jira.structure.api.forest.raw.ArrayForest
import com.almworks.jira.structure.api.generator.CoreGeneratorParameters
import com.almworks.jira.structure.api.generator.CoreStructureGenerators
import com.almworks.jira.structure.api.generator.GeneratorManager
import com.almworks.jira.structure.api.generator.GeneratorSpec
import com.almworks.jira.structure.api.item.CoreIdentities
import com.almworks.jira.structure.api.item.ItemIdentity
import com.almworks.jira.structure.api.permissions.PermissionLevel
import com.almworks.jira.structure.api.row.RowManager
import com.almworks.jira.structure.api.row.StructureRow
import com.almworks.jira.structure.api.row.TransientRow
import com.almworks.jira.structure.api.structure.Structure
import com.almworks.jira.structure.api.structure.StructureManager
import com.atlassian.jira.bc.issue.IssueService
import com.atlassian.jira.component.ComponentAccessor
import com.atlassian.jira.event.type.EventDispatchOption
import com.atlassian.jira.issue.CustomFieldManager
import com.atlassian.jira.issue.Issue
import com.atlassian.jira.issue.IssueInputParameters
import com.atlassian.jira.issue.IssueManager
import com.atlassian.jira.issue.MutableIssue
import com.atlassian.jira.issue.customfields.CustomFieldType
import com.atlassian.jira.issue.fields.CustomField
import com.atlassian.jira.issue.fields.config.FieldConfigImpl
import com.atlassian.jira.issue.issuetype.IssueType
import com.atlassian.jira.issue.status.Status
import com.atlassian.jira.permission.ProjectPermissions
import com.atlassian.jira.security.JiraAuthenticationContext
import com.atlassian.jira.security.PermissionManager
import com.atlassian.jira.security.groups.GroupManager
import com.atlassian.jira.user.ApplicationUser
import com.atlassian.jira.util.ErrorCollection
import com.atlassian.jira.util.SimpleErrorCollection
import com.atlassian.plugin.Plugin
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
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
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
final class DoctorRouteHierarchy {
    long count() { 1L }
    List<DoctorRouteLevel> findAll(int page, int size) {
        assert page == 1 && size == 1
        [new DoctorRouteLevel()]
    }
}

@TypeChecked
final class DoctorRouteLevel {
    DoctorRouteValue<Integer> getId() { new DoctorRouteValue<Integer>(1) }
    DoctorRouteValue<String> getTitle() { new DoctorRouteValue<String>('Task') }
    DoctorRouteValue<List<Long>> getIssueTypeIds() { new DoctorRouteValue<List<Long>>([10001L]) }
}

@TypeChecked
final class DoctorRouteValue<T> {
    private final T value
    DoctorRouteValue(T value) { this.value = value }
    T or(T fallback) { value == null ? fallback : value }
}

@TypeChecked
final class DoctorRouteAuditTenant {
    public static final DoctorRouteAuditTenant GLOBAL_TENANT = new DoctorRouteAuditTenant()
    String getEnvironment() { 'jira' }
}

@TypeChecked
final class DoctorRouteAuditFilter {
    DoctorRouteAuditFilter(Set<?> issues, Long rule, Set<?> statuses, LocalDate first, LocalDate last,
                           Instant from, Instant to) {
        assert issues.isEmpty() && statuses.isEmpty() && rule == null && first == null && last == null
        assert Duration.between(from, to) == Duration.ofDays(3)
    }
}

@TypeChecked
final class DoctorRouteRuleService {
    List<Object> getRules(DoctorRouteAuditTenant tenant, String project) {
        assert tenant.is(DoctorRouteAuditTenant.GLOBAL_TENANT) && project == '101'
        []
    }
}

@TypeChecked
final class DoctorRouteAuditService {
    int reads
    long getAuditLogRetentionPeriodDays(String environment) {
        assert environment == 'jira'
        3L
    }
    Map<String, Object> getItems(DoctorRouteAuditTenant tenant, DoctorRouteAuditFilter filter,
                                 long offset, long limit) {
        assert tenant.is(DoctorRouteAuditTenant.GLOBAL_TENANT) && filter != null && offset == 0L && limit == 50L
        reads++
        [items: [], total: 0L]
    }
}

@TypeChecked
final class DoctorRouteSuite {
    private final DoctorRouteScript script = new DoctorRouteScript()
    private final RestFixture rest
    private final List<String> unexpected = []
    private final List<String> effects = []
    private final RouteWarningLog repairLog = new RouteWarningLog()
    private boolean authenticated
    private int authenticatedReadsRemaining = -1
    private boolean catalogUnavailable
    private boolean issueResultWithoutIssue
    private boolean fieldOnlyIssueError
    private boolean parentNotReadable
    private boolean duplicateForest
    private RuntimeException forestFailure
    private RuntimeException structureFailure
    private CustomField sourceField
    private CustomField parentLink
    private Object strategicGoals = []
    private Issue configuredParent
    private boolean editPermission = true
    private boolean sourceConfigUnreadable
    private boolean parentConfigUnreadable
    private boolean parentTypeUnreadable
    private boolean fieldsConfigured
    private boolean sourceInContext
    private boolean parentLinkInContext
    private boolean roadmapsExtender
    private boolean includeIssue
    private boolean includeGoal
    private boolean goalVisible = true
    private boolean editable = true
    private boolean automationReport
    private boolean exportedReportServices
    private final DoctorRouteAuditService audit = new DoctorRouteAuditService()
    private LegacyUpdateScenario updateScenario
    private ArrayForest generatedForest
    private Map<Long, Long> creatorByRow = [:]
    private Map<Long, GeneratorSpec> fixtureGenerators = [:]
    private final ItemIdentity groupingRow = CoreIdentities.folder(53L)
    private RuntimeException generatorFailure = new IllegalStateException('Generator definition unavailable')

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
        println "Doctor routes (${profile}): request guards, report flow, disabled bulk repair, and legacy repair verified"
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
        sourceField = customField(issue, 'customfield_10201', 'Strategische Ziele KPI', 'com.example:issue-picker',
            { ->
                if (sourceConfigUnreadable) throw new IllegalStateException('Source field configuration unavailable')
                return sourceInContext
            })
        parentLink = customField(issue, 'customfield_10202', 'Parent Link', 'com.atlassian.jpo:jpo-custom-field-parent',
            { ->
                if (parentConfigUnreadable) throw new IllegalStateException('Parent Link configuration unavailable')
                return parentLinkInContext
            })
        Map<Class<?>, Object> jira = [:]
        jira.put(JiraAuthenticationContext, api(JiraAuthenticationContext) { Method method, Object[] args ->
            assert method.name == 'getLoggedInUser' && args.length == 0
            if (authenticatedReadsRemaining == 0) return null
            if (authenticatedReadsRemaining > 0) authenticatedReadsRemaining--
            return authenticated ? actor : null
        })
        jira.put(IssueService, api(IssueService) { Method method, Object[] args ->
            if (updateScenario != null && method.name in ['newIssueInputParameters', 'validateUpdate', 'update']) {
                return updateScenario.exchange(method, args, actor, issue)
            }
            if (method.name == 'isEditable') {
                assert args.length == 2 && args[0].is(issue) && args[1].is(actor)
                effects.add('editable')
                return editable
            }
            assert method.name == 'getIssue' && args.length == 2 && args[0].is(actor)
            if (automationReport && args[1] == 17L) {
                effects.add('relation:17')
                return new IssueService.IssueResult(issue)
            }
            assert args[1] in ['ABC-404', 'ABC-17']
            effects.add('issue:' + args[1])
            if (updateScenario != null) {
                updateScenario.issueReads++
                if (updateScenario.issueReads == 2) {
                    if (updateScenario.issueDisappears) {
                        return new IssueService.IssueResult(null, updateScenario.emptyResultWithoutErrors ?
                            new SimpleErrorCollection() : new SimpleErrorCollection('Issue is not visible'))
                    }
                    if (updateScenario.contextChanges) parentLinkInContext = false
                    if (updateScenario.goalContextChanges) sourceInContext = false
                    if (updateScenario.goalRemoved) strategicGoals = []
                }
            }
            if (args[1] == 'ABC-17') {
                return new IssueService.IssueResult(issueResultWithoutIssue ? null : issue, new SimpleErrorCollection())
            }
            if (fieldOnlyIssueError) {
                SimpleErrorCollection fieldsOnly = new SimpleErrorCollection((List<String>) null,
                    Collections.<ErrorCollection.Reason>emptySet())
                fieldsOnly.addError('issueKey', 'Issue selection is unavailable')
                return new IssueService.IssueResult(null, fieldsOnly)
            }
            return new IssueService.IssueResult(null, new SimpleErrorCollection('Issue is not visible'))
        })
        jira.put(IssueManager, api(IssueManager) { Method method, Object[] args ->
            assert method.name == 'getIssueObject' && args.length == 1
            if (args[0] instanceof String) {
                assert args[0] in ['ABC-18', 'ABC-404']
                effects.add('parent-key:' + args[0])
                return args[0] == 'ABC-18' ? parent : null
            }
            if (updateScenario != null && args.toList() == [17L]) {
                assert method.name == 'getIssueObject' && updateScenario.writeCount == 1
                updateScenario.rereads++
                configuredParent = updateScenario.persistedParent
                return issue
            }
            assert method.name == 'getIssueObject' && args.toList() == [18L]
            effects.add('parent:18')
            return parentNotReadable ? null : parent
        })
        jira.put(PermissionManager, api(PermissionManager) { Method method, Object[] args ->
            assert method.name == 'hasPermission' && args.length == 3
            assert args[2].is(actor)
            if (args[0] == ProjectPermissions.BROWSE_PROJECTS) {
                assert args[1].is(parent) || args[1].is(issue)
                effects.add('permission:BROWSE_PROJECTS:' + ((Issue) args[1]).getId())
                return goalVisible
            }
            assert args[0] == ProjectPermissions.EDIT_ISSUES && args[1].is(issue)
            effects.add('permission:EDIT_ISSUES')
            return editPermission
        })
        jira.put(CustomFieldManager, api(CustomFieldManager) { Method method, Object[] args ->
            if (method.name == 'getCustomFieldObjectsByName') {
                assert args.toList() == ['Strategische Ziele KPI']
                return fieldsConfigured ? [sourceField] : Collections.emptyList()
            }
            assert method.name == 'getCustomFieldObjects' && args.length == 0
            return fieldsConfigured ? [sourceField, parentLink] : Collections.emptyList()
        })
        jira.put(GroupManager, api(GroupManager) { Method method, Object[] args ->
            assert method.name == 'isUserInGroup' && args.length == 2 && args[0].is(actor)
            assert args[1] == 'jira-administrators'
            return true
        })
        jira.put(PluginAccessor, api(PluginAccessor) { Method method, Object[] args ->
            assert method.name == 'getPlugin' && args.length == 1
            assert args[0] in ['com.atlassian.jpo', 'com.codebarrel.addons.automation']
            if (automationReport) effects.add('plugin:' + args[0])
            return exportedReportServices ? reportPlugin((String) args[0]) : null
        })
        ComponentAccessor.Worker worker = api(ComponentAccessor.Worker) { Method method, Object[] args ->
            if (exportedReportServices && method.name == 'getOSGiComponentInstanceOfType') {
                assert args.length == 1
                if (args[0] == DoctorRouteHierarchy) return new DoctorRouteHierarchy()
                if (args[0] == DoctorRouteAuditService) return audit
                assert args[0] == DoctorRouteRuleService
                return new DoctorRouteRuleService()
            }
            assert method.name == 'getComponent' && args.length == 1 && jira.containsKey(args[0])
            return jira.get(args[0])
        }
        ComponentAccessor.Worker previous = ComponentAccessor.initialiseWorker(worker)
        try {
            script.binding.setVariable('Issues', new RouteHapiIssues(issue, effects))
            script.binding.setVariable('log', repairLog)
            script.run()
            verifyDeclarationsAndGuards()
            wirePluginModule()
            verifyCatalogAndReports()
            verifyAutomationFallback()
            verifyAuditAndProposalRoutes()
            verifyRepairRoutes()
            verifyLegacyInspectionRefusesWrites()
            verifyLegacyParentDiagnosis(parent)
            verifyLegacyFieldEvidence(issue, parent)
            verifyLegacyUpdates(parent, exampleIssue(19L, 'ABC-19'))
            verifyLegacyGeneratorEvidence()
        } finally {
            ComponentAccessor.initialiseWorker(previous)
            assert unexpected.isEmpty(): unexpected
        }
    }

    private Plugin reportPlugin(String pluginKey) {
        Map<String, Class<?>> exported = [
            'com.atlassian.rm.portfolio.publicapi.hierarchy.ExportedHierarchyLevelApi': DoctorRouteHierarchy,
            'com.codebarrel.automation.api.service.AutomationConfigService': DoctorRouteRuleService,
            'com.codebarrel.automation.api.service.AuditService': DoctorRouteAuditService,
            'com.codebarrel.automation.api.audit.AuditItemFilter': DoctorRouteAuditFilter,
            'com.codebarrel.jira.NativeTenant': DoctorRouteAuditTenant
        ]
        ClassLoader loader = new ClassLoader() {
            @Override Class<?> loadClass(String name) {
                assert exported.containsKey(name) && (pluginKey == 'com.atlassian.jpo') == name.startsWith('com.atlassian.rm.')
                return exported.get(name)
            }
        }
        api(Plugin) { Method method, Object[] args ->
            assert method.name == 'getClassLoader' && args.length == 0
            return loader
        }
    }

    private MutableIssue exampleIssue(long id, String key) {
        IssueType type = api(IssueType) { Method method, Object[] args ->
            if (automationReport && method.name == 'getId' && args.length == 0) return '10001'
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
            if (automationReport && args.length == 0) {
                if (method.name == 'getProjectId') return 101L
                if (method.name in ['getParentObject', 'getUpdated']) return null
            }
            if (method.name == 'getCustomFieldValue') {
                assert id == 17L && args.length == 1
                if (args[0].is(sourceField)) return strategicGoals
                assert args[0].is(parentLink)
                return configuredParent
            }
            assert args.length == 0 && values.containsKey(method.name)
            return values.get(method.name)
        }
    }

    private CustomField customField(Issue issue, String id, String name, String typeKey, Closure<Boolean> inContext) {
        CustomFieldType type = api(CustomFieldType) { Method method, Object[] args ->
            assert method.name == 'getKey' && args.length == 0
            if (id == LegacyUpdateScenario.PARENT_FIELD && parentTypeUnreadable) {
                throw new IllegalStateException('Parent Link field type unavailable')
            }
            return typeKey
        }
        long configId = (id - 'customfield_').toLong()
        FieldConfigImpl config = new FieldConfigImpl(configId, name, '', Collections.emptyList(), id)
        api(CustomField) { Method method, Object[] args ->
            if (method.name == 'getRelevantConfig') {
                assert args.length == 1 && args[0].is(issue)
                return inContext.call() ? config : null
            }
            assert args.length == 0
            if (method.name == 'getCustomFieldType') return type
            if (method.name == 'getId') return id
            assert method.name == 'getName'
            return name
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
            if (structureFailure != null) throw structureFailure
            return choice
        }
        ArrayForest empty = new ArrayForest(new LongArray(), new IntArray()).makeImmutable()
        ArrayForest duplicate = new ArrayForest(new LongArray([21L, 22L, 23L] as long[]),
            new IntArray([0, 0, 1] as int[])).makeImmutable()
        ForestSource source = api(ForestSource) { Method method, Object[] args ->
            assert method.name == 'getLatest' && args.length == 0
            if (forestFailure != null) throw forestFailure
            ArrayForest forest = duplicateForest ? duplicate : empty
            if (roadmapsExtender || includeGoal || includeIssue) {
                LongArray ids = new LongArray()
                IntArray depths = new IntArray()
                if (roadmapsExtender) { ids.add(24L); depths.add(0) }
                if (includeGoal) { ids.add(22L); depths.add(0) }
                if (includeIssue) { ids.add(21L); depths.add(0) }
                forest = new ArrayForest(ids, depths).makeImmutable()
            }
            return new VersionedForest(generatedForest == null ? forest : generatedForest, VersionedForest.EMPTY.getVersion())
        }
        ForestService forests = api(ForestService) { Method method, Object[] args ->
            assert method.name == 'getForestSource' && args.toList() == [ForestSpec.structure(7L)]
            effects.add('forest:7')
            return source
        }
        RowManager rows = api(RowManager) { Method method, Object[] args ->
            assert method.name == 'getRow' && args.length == 1
            long rowId = (long) args[0]
            assert rowId in [21L, 22L, 23L, 24L, 53L] || fixtureGenerators.containsKey(rowId)
            long issueId = rowId == 22L ? 18L : 17L
            Long generatorId = rowId == 24L ? 31L : fixtureGenerators.containsKey(rowId) ? rowId : (Long) null
            effects.add('row:' + rowId)
            StructureRow row = api(StructureRow) { Method member, Object[] rowArgs ->
                assert member.name == 'getItemId' && rowArgs.length == 0
                if (rowId == 53L) return groupingRow
                return generatorId == null ? CoreIdentities.issue(issueId) : CoreIdentities.generator(generatorId)
            }
            Long creator = creatorByRow.get(rowId)
            return creator == null ? row : new TransientRow(row, creator, rowId + 100L)
        }
        GeneratorManager generators = api(GeneratorManager) { Method method, Object[] args ->
            assert method.name == 'getGenerator' && args.length == 1
            long id = (long) args[0]
            assert id == 31L || fixtureGenerators.containsKey(id)
            effects.add('generator:' + id)
            if (id != 31L) {
                GeneratorSpec spec = fixtureGenerators.get(id)
                if (spec == null) throw generatorFailure
                return spec
            }
            return new GeneratorSpec(CoreStructureGenerators.EXTENDER_PORTFOLIO_CHILDREN, [:], 7L)
        }
        StructureComponents components = api(StructureComponents) { Method method, Object[] args ->
            assert args.length == 0
            if (method.name == 'getStructureManager') return manager
            if (method.name == 'getRowManager') return rows
            if (method.name == 'getGeneratorManager') return generators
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

        String withIssue = analyzeBody(7L, 'abc-17')
        authenticatedReadsRemaining = 1
        error('structureIssueDoctorAnalyze', 'POST', 404, 'ISSUE_NOT_VISIBLE', [:], withIssue)
        assert authenticatedReadsRemaining == 0 && effects == ['catalog:VIEW']
        authenticatedReadsRemaining = -1
        effects.clear()
        issueResultWithoutIssue = true
        error('structureIssueDoctorAnalyze', 'POST', 404, 'ISSUE_NOT_VISIBLE', [:], withIssue)
        assert effects == ['catalog:VIEW', 'issue:ABC-17']
        issueResultWithoutIssue = false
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

        String filtered = html(send('structureIssueDoctorAnalyze', 'POST', [:], analyzeBody(7L, 'abc-17')), 200)
        assert filtered.contains('<p>Anzeigefilter: abc-17</p>')
        assert effects == ['catalog:VIEW', 'issue:ABC-17', 'structure:7:VIEW', 'forest:7', 'catalog:VIEW']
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

    private void verifyAutomationFallback() {
        automationReport = true
        includeIssue = true
        try {
            String rule = JsonOutput.toJson([exportVersion: '1', rules: [[
                id: 9001, enabled: true, projects: [101], issueTypes: [10001], reads: [], writes: [], clears: [],
                sourcesByTarget: [:], trigger: 'issue-updated', orderedComponents: ['TRIGGER'], conditions: [],
                asynchronous: false, allowOtherRuleTrigger: false, actor: 'UNSPECIFIED_ACTOR', revision: 'r1', complete: true
            ]]])
            String audit = JsonOutput.toJson([exportVersion: '1', requestedDays: 12, actualDays: 12, capped: false,
                fromInclusive: '2026-09-08', toInclusive: '2026-09-20', entries: [[ruleId: 9001, issueId: 17,
                    occurredAt: '2026-09-19T12:00:00Z', action: 'RULE_EXECUTION', target: 'UNPROVEN_FIELD_EFFECT',
                    successful: false, revision: 'audit-r1']]])
            String request = JsonOutput.toJson([structureId: 7, issueKeyFilter: 'ABC-17', requestedAuditDays: 12,
                ruleExportRef: null, auditExportRef: null, ruleExportJson: rule, auditExportJson: audit])
            String page = html(send('structureIssueDoctorAnalyze', 'POST', [:], request), 200)
            assert page.contains('<td>9001</td><td>issue-updated</td><td>101</td>')
            assert page.contains('1 protokollierte Regel-/Vorgangszuordnungen in dieser Anzeige.')
            assert page.contains('Kein erfolgreicher Abschluss belegt') && !page.contains('Erfolg protokolliert')
            assert page.contains('browse/ABC-17')
            assert effects == ['catalog:VIEW', 'issue:ABC-17', 'plugin:com.atlassian.jpo', 'structure:7:VIEW',
                'forest:7', 'row:21', 'relation:17', 'plugin:com.codebarrel.addons.automation',
                'plugin:com.codebarrel.addons.automation', 'catalog:VIEW']
        } finally {
            automationReport = false
            includeIssue = false
            effects.clear()
        }
    }

    private void verifyAuditAndProposalRoutes() {
        automationReport = true
        exportedReportServices = true
        // A Structure folder is traversed but is not a Jira work item or a generator.
        generatedForest = new ArrayForest(new LongArray([53L, 21L, 23L] as long[]),
            new IntArray([0, 1, 0] as int[])).makeImmutable()
        try {
            String live = html(send('structureIssueDoctorAnalyze', 'POST', [:], analyzeBody(7L)), 200)
            assert audit.reads == 1 && live.contains('Aufbewahrung nur 3 Tage')
            assert live.contains('Ausf\u00FChrungen nicht vollst\u00E4ndig gepr\u00FCft')
            assert live.contains('2 Vorkommen desselben Jira-Vorgangs')
            assert live.contains('Gelesene Structure-Vorkommen: 2.')
            assert effects.findAll { String effect -> effect.startsWith('row:') } == ['row:53', 'row:21', 'row:23']
            assert effects.findAll { String effect -> effect.startsWith('relation:') } == ['relation:17']

            String export = JsonOutput.toJson([exportVersion: '1', requestedDays: 12, actualDays: 12, capped: false,
                fromInclusive: '2026-09-08', toInclusive: '2026-09-20', entries: []])
            String body = JsonOutput.toJson([structureId: 7, issueKeyFilter: '', requestedAuditDays: 12,
                ruleExportRef: null, auditExportRef: null, ruleExportJson: null, auditExportJson: export])
            String page = html(send('structureIssueDoctorAnalyze', 'POST', [:], body), 200)
            assert audit.reads == 2 && !page.contains('Aufbewahrung nur 3 Tage')
            Matcher snapshot = (page =~ /data-snapshot-id="(analysis-[a-f0-9]{24})"/)
            Matcher group = (page =~ /class="finding" type="checkbox" value="(duplicate-group:[a-f0-9]{64})">/)
            assert snapshot.find() && group.find(): page
            Matcher retain = (page =~ /name="retain-[^"]+" value="([^"]+)"/)
            assert retain.find()
            String planBody = JsonOutput.toJson([snapshotId: snapshot.group(1), findingGroupIds: [group.group(1)],
                retainOccurrenceByGroup: [(group.group(1)): retain.group(1)], selectedPermanentRowIds: ['23']])
            String plan = html(send('structureIssueDoctorPlan', 'POST', [:], planBody), 200)
            assert plan.contains('Reparaturplan') && plan.contains('proposal-source')
            assert plan.contains('Keine ausf\u00FChrbare Reparatur ausgew\u00E4hlt.')
            assert !plan.contains('stale-snapshot') && !plan.contains('blocked-finding-group')
            assert audit.reads == 2: 'Planning must reuse the bounded JSON audit evidence'
        } finally {
            automationReport = false
            exportedReportServices = false
            generatedForest = null
            effects.clear()
        }
    }

    private void verifyRepairRoutes() {
        error('structureIssueDoctorApply', 'POST', 400, 'INVALID_APPLY_REQUEST', [:], '{}')
        for (String body : [(String) null, '   ']) {
            error('structureIssueDoctorApply', 'POST', 400, 'INVALID_JSON', [:], body)
        }
        assert effects.isEmpty()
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
        for (String key : ['', 'not-a-key']) {
            String invalid = JsonOutput.toJson([structureId: 7, issueKey: key, confirm: 'SET_PARENT_LINK'])
            Map<String, Object> refusedKey = error('structureIssueDoctorFix', 'POST', 400, 'INVALID_ISSUE_KEY', [:], invalid)
            assert refusedKey.get('message') == 'Please enter a valid issue key.'
            assert effects.isEmpty()
        }
        Map<String, Object> legacy = error('structureIssueDoctorFix', 'POST', 404, 'ISSUE_NOT_FOUND_OR_NOT_VISIBLE',
            [:], fixBody('7', 'SET_PARENT_LINK'))
        assert legacy.get('details') == [messages: ['Issue is not visible'], fields: [:]]
        assert effects == ['issue:ABC-404']
        effects.clear()
        fieldOnlyIssueError = true
        Map fieldOnly = error('structureIssueDoctorFix', 'POST', 404, 'ISSUE_NOT_FOUND_OR_NOT_VISIBLE',
            [:], fixBody('7', 'SET_PARENT_LINK'))
        assert fieldOnly.get('details') == [messages: [], fields: [issueKey: 'Issue selection is unavailable']]
        assert effects == ['issue:ABC-404']
        fieldOnlyIssueError = false
        effects.clear()
    }

    private void verifyLegacyInspectionRefusesWrites() {
        String request = JsonOutput.toJson([structureId: 7, issueKey: ' abc-17 ', confirm: 'SET_PARENT_LINK'])
        String route = 'structureIssueDoctorFix'
        // The actor may disappear after the route guard or before the inspection.
        for (int successfulReads : [1, 2]) {
            authenticatedReadsRemaining = successfulReads
            error(route, 'POST', 401, 'AUTHENTICATION_REQUIRED', [:], request)
            assert authenticatedReadsRemaining == 0 && effects.isEmpty()
        }
        authenticatedReadsRemaining = -1

        issueResultWithoutIssue = true
        Map missing = error(route, 'POST', 404, 'ISSUE_NOT_FOUND_OR_NOT_VISIBLE', [:], request)
        assert missing.get('details') == [messages: [], fields: [:]]
        assert effects == ['issue:ABC-17']
        effects.clear()
        issueResultWithoutIssue = false

        for (String message : ['Structure unavailable', (String) null]) {
            structureFailure = message == null ? new IllegalStateException() : new IllegalStateException(message)
            Map refused = error(route, 'POST', 404, 'STRUCTURE_NOT_FOUND_OR_NOT_VISIBLE', [:], request)
            assert refused.get('message') == (message ?: 'IllegalStateException')
            assert effects == ['issue:ABC-17', 'structure:7:VIEW']
            effects.clear()
        }
        structureFailure = null

        for (String message : ['Forest unavailable', (String) null]) {
            forestFailure = message == null ? new IllegalStateException() : new IllegalStateException(message)
            Map refused = error(route, 'POST', 500, 'STRUCTURE_FOREST_READ_FAILED', [:], request)
            assert refused.get('message') == (message ?: 'IllegalStateException')
            assert effects == ['issue:ABC-17', 'structure:7:VIEW', 'forest:7']
            effects.clear()
        }
        forestFailure = null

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
        parentNotReadable = true
        effects.clear()
        Map unreadable = (Map) error(route, 'POST', 409, 'FIX_NOT_AVAILABLE', [:], request).get('diagnosis')
        List<Map> occurrencesWithMissingParent = (List<Map>) ((Map) unreadable.get('duplicates')).get('occurrences')
        assert occurrencesWithMissingParent*.get('parentIssueId') == [null, 18]
        assert occurrencesWithMissingParent*.get('parentLabel') == ['ROOT', 'Issue ID 18']
        parentNotReadable = false
        duplicateForest = false
        effects.clear()
    }

    private void verifyLegacyParentDiagnosis(Issue goal) {
        fieldsConfigured = true
        parentLinkInContext = true
        List<String> noGoal = ['No Advanced Roadmaps children extender was detected.',
            'Strategische Ziele KPI does not provide an unambiguous parent.',
            'The target parent is not visible to the current user.']
        Map outsideSourceContext = legacyDiagnosis('SOURCE_FIELD_NOT_UNIQUE_OR_NOT_IN_CONTEXT', noGoal)
        Map source = (Map) ((Map) outsideSourceContext.get('fields')).get('source')
        assert source.get('id') == null
        assert source.get('lookup') == [namedCount: 1, relevantCount: 0, candidates: []]

        sourceInContext = true
        Map empty = legacyDiagnosis('SOURCE_FIELD_EMPTY', noGoal)
        assert ((Map) ((Map) empty.get('fields')).get('source')).get('value') == []

        Issue secondGoal = exampleIssue(19L, 'ABC-19')
        strategicGoals = [goal, secondGoal]
        Map ambiguous = legacyDiagnosis('SOURCE_FIELD_AMBIGUOUS', noGoal)
        assert ((Map) ((Map) ambiguous.get('fields')).get('source')).get('value') == ['ABC-18', 'ABC-19']

        strategicGoals = [goal]
        includeGoal = true
        Map noExtender = legacyDiagnosis('NO_ADVANCED_ROADMAPS_EXTENDER', ['No Advanced Roadmaps children extender was detected.'])
        assert ((Map) noExtender.get('structureEvidence')).get('strategicParentInStructure') == true
        assert noExtender.get('generators') == []

        roadmapsExtender = true
        includeGoal = false
        Map absentGoal = legacyDiagnosis('STRATEGIC_PARENT_NOT_IN_STRUCTURE', ['The strategic parent is not present in the structure.'])
        assert ((Map) absentGoal.get('structureEvidence')).get('strategicParentInStructure') == false
        assert ((List<Map>) absentGoal.get('generators'))*.get('kind') == ['advanced-roadmaps-children']

        includeGoal = true
        parentLinkInContext = false
        Map outsideContext = legacyDiagnosis('PARENT_LINK_FIELD_NOT_UNIQUE_OR_NOT_IN_CONTEXT',
            ['The Parent Link field is ambiguous or outside the field context.'])
        assert ((Map) ((Map) outsideContext.get('fields')).get('parentLink')).get('id') == null

        parentLinkInContext = true
        goalVisible = false
        Map absent = legacyDiagnosis('PARENT_LINK_MISMATCH', ['The target parent is not visible to the current user.'])
        assert ((Map) absent.get('issue')).get('present') == false
        assert ((List<Map>) absent.get('diagnosis'))*.get('message').first().toString().contains('ABC-17 is missing because Parent Link is empty')

        goalVisible = true
        includeIssue = true
        editable = false
        configuredParent = secondGoal
        Map present = legacyDiagnosis('PARENT_LINK_MISMATCH', ['The issue is not editable by the current user.'])
        assert ((Map) present.get('issue')).get('present') == true
        assert ((Map) present.get('fix')).get('from') == 'ABC-19'
        assert !effects.contains('permission:EDIT_ISSUES')

        editable = true
        configuredParent = goal
        assert ((Map) legacyDiagnosis('ISSUE_PRESENT', ['Parent Link is already correct.']).get('issue')).get('occurrences') == 1
        includeIssue = false
        assert ((Map) legacyDiagnosis('RELATION_CORRECT_BUT_ISSUE_ABSENT', ['Parent Link is already correct.'])
            .get('issue')).get('occurrences') == 0
    }

    private Map legacyDiagnosis(String code, List<String> blockers) {
        effects.clear()
        String body = JsonOutput.toJson([structureId: 7, issueKey: 'ABC-17', confirm: 'SET_PARENT_LINK'])
        Map diagnosis = (Map) error('structureIssueDoctorFix', 'POST', 409, 'FIX_NOT_AVAILABLE', [:], body).get('diagnosis')
        assert diagnosis.get('primaryDiagnosis') == code
        assert ((List<Map>) diagnosis.get('diagnosis'))*.get('code') == [code]
        Map fix = (Map) diagnosis.get('fix')
        assert fix.get('available') == false && fix.get('blockers') == blockers
        assert effects.count('issue:ABC-17') == 1
        return diagnosis
    }

    private void verifyLegacyFieldEvidence(Issue issue, Issue parent) {
        includeGoal = true
        strategicGoals = ['ABC-18', null, 'ABC-404', parent]
        Map keyed = legacyDiagnosis('RELATION_CORRECT_BUT_ISSUE_ABSENT', ['Parent Link is already correct.'])
        assert ((Map) ((Map) keyed.get('fields')).get('source')).get('value') == ['ABC-18']
        assert effects.findAll { String effect -> effect.startsWith('parent-key:') } ==
            ['parent-key:ABC-18', 'parent-key:ABC-404']

        strategicGoals = null
        Map empty = legacyDiagnosis('SOURCE_FIELD_EMPTY', ['Strategische Ziele KPI does not provide an unambiguous parent.',
            'The target parent is not visible to the current user.'])
        assert ((Map) ((Map) empty.get('fields')).get('source')).get('value') == []

        strategicGoals = parent
        sourceConfigUnreadable = true
        Map unknownSource = legacyDiagnosis('SOURCE_FIELD_NOT_UNIQUE_OR_NOT_IN_CONTEXT',
            ['Strategische Ziele KPI does not provide an unambiguous parent.', 'The target parent is not visible to the current user.'])
        assert ((Map) ((Map) unknownSource.get('fields')).get('source')).get('lookup') ==
            [namedCount: 1, relevantCount: 0, candidates: []]
        sourceConfigUnreadable = false

        parentConfigUnreadable = true
        Map unknownLink = legacyDiagnosis('PARENT_LINK_FIELD_NOT_UNIQUE_OR_NOT_IN_CONTEXT',
            ['The Parent Link field is ambiguous or outside the field context.'])
        assert ((Map) ((Map) unknownLink.get('fields')).get('parentLink')).get('lookup') ==
            [typedCount: 1, relevantCount: 0, candidates: []]
        parentConfigUnreadable = false

        parentTypeUnreadable = true
        Map unreadableType = legacyDiagnosis('PARENT_LINK_FIELD_NOT_UNIQUE_OR_NOT_IN_CONTEXT',
            ['The Parent Link field is ambiguous or outside the field context.'])
        assert ((Map) ((Map) unreadableType.get('fields')).get('parentLink')).get('lookup') ==
            [typedCount: 0, relevantCount: 0, candidates: []]
        parentTypeUnreadable = false

        configuredParent = null
        editPermission = false
        legacyDiagnosis('PARENT_LINK_MISMATCH', ['The issue is not editable by the current user.'])
        assert effects.count('permission:EDIT_ISSUES') == 1
        editPermission = true

        includeIssue = true
        strategicGoals = issue
        Map self = legacyDiagnosis('PARENT_LINK_MISMATCH', ['An issue cannot be its own parent.'])
        assert ((Map) self.get('fix')).get('to') == 'ABC-17'
        assert effects.count('permission:BROWSE_PROJECTS:17') == 1
        strategicGoals = parent
        includeIssue = false
    }

    private void verifyLegacyUpdates(Issue goal, Issue previous) {
        String route = 'structureIssueDoctorFix'
        String body = JsonOutput.toJson([structureId: 7, issueKey: 'ABC-17', confirm: 'SET_PARENT_LINK'])
        Map<String, Object> invalidField = [messages: ['Jira rejected the hierarchy change'],
            fields: [(LegacyUpdateScenario.PARENT_FIELD): 'Parent must be at the next hierarchy level']]

        configuredParent = previous
        updateScenario = new LegacyUpdateScenario(['ABC-18', '18'], [])
        Map refused = error(route, 'POST', 409, 'FIX_NOT_AVAILABLE', [:], body)
        Map fix = (Map) ((Map) refused.get('diagnosis')).get('fix')
        assert fix.get('blockers') == ['Jira validation rejected the update.']
        assert fix.get('validationErrors') == invalidField
        updateScenario.verify(1, 0, 0)

        for (boolean withoutErrors : [false, true]) {
            updateScenario = new LegacyUpdateScenario(['ABC-18'], [1])
            updateScenario.issueDisappears = true
            updateScenario.emptyResultWithoutErrors = withoutErrors
            error(route, 'POST', 409, 'FIX_PRECONDITION_CHANGED', [:], body)
            updateScenario.verify(2, 0, 0)
        }

        updateScenario = new LegacyUpdateScenario(['ABC-18'], [1])
        updateScenario.contextChanges = true
        error(route, 'POST', 409, 'FIX_PRECONDITION_CHANGED', [:], body)
        updateScenario.verify(2, 0, 0)
        parentLinkInContext = true

        // The goal configuration or field value can change between inspection and update.
        for (boolean contextRemoved : [true, false]) {
            updateScenario = new LegacyUpdateScenario(['ABC-18'], [1])
            updateScenario.goalContextChanges = contextRemoved
            updateScenario.goalRemoved = !contextRemoved
            error(route, 'POST', 409, 'FIX_PRECONDITION_CHANGED', [:], body)
            updateScenario.verify(2, 0, 0)
            sourceInContext = true
            strategicGoals = goal
        }

        // The initial inspection accepted the issue key; the just-in-time validation rejects both values.
        updateScenario = new LegacyUpdateScenario(['ABC-18', 'ABC-18', '18'], [1])
        assert error(route, 'POST', 409, 'UPDATE_VALIDATION_FAILED', [:], body).get('details') == invalidField
        updateScenario.verify(2, 0, 0)

        updateScenario = new LegacyUpdateScenario(['ABC-18', 'ABC-18'], [1, 2])
        updateScenario.rejectWrite = true
        assert error(route, 'POST', 500, 'UPDATE_FAILED', [:], body).get('details') ==
            [messages: ['The issue could not be saved'], fields: [:]]
        updateScenario.verify(2, 1, 0)

        for (Issue stored : [previous, (Issue) null]) {
            updateScenario = new LegacyUpdateScenario(['ABC-18', 'ABC-18'], [1, 2])
            updateScenario.persistedParent = stored
            Map unverified = error(route, 'POST', 500, 'UPDATE_COULD_NOT_BE_VERIFIED', [:], body)
            assert unverified.get('expected') == 'ABC-18'
            assert unverified.get('actual') == (stored == null ? [] : ['ABC-19'])
            updateScenario.verify(2, 1, 1)
        }

        configuredParent = previous
        updateScenario = new LegacyUpdateScenario(['ABC-18', '18', 'ABC-18', '18'], [2, 4])
        updateScenario.persistedParent = goal
        assert repairLog.warnings.isEmpty()
        Map<String, Object> updated = json(send(route, 'POST', [:], body), 200)
        Map after = (Map) updated.remove('analysisAfter')
        assert after.get('primaryDiagnosis') == 'RELATION_CORRECT_BUT_ISSUE_ABSENT'
        assert ((Map) after.get('fix')).get('blockers') == ['Parent Link is already correct.']
        assert updated == [ok: true, action: 'SET_PARENT_LINK', issueKey: 'ABC-17',
            fieldId: LegacyUpdateScenario.PARENT_FIELD, oldParent: 'ABC-19', newParent: 'ABC-18',
            verified: true, mailSent: false, eventDispatched: 'ISSUE_UPDATED', structureRefreshMayBeAsynchronous: true]
        updateScenario.verify(3, 1, 1)
        assert repairLog.warnings == ['Structure Issue Doctor fix by doctor-admin: structure=7, issue=ABC-17, ' +
            'field=customfield_10202, oldParent=ABC-19, newParent=ABC-18']

        configuredParent = null
        updateScenario = new LegacyUpdateScenario(['ABC-18', 'ABC-18'], [1, 2])
        updateScenario.persistedParent = goal
        Map<String, Object> firstParent = json(send(route, 'POST', [:], body), 200)
        assert !firstParent.get('oldParent') && firstParent.get('newParent') == 'ABC-18' && firstParent.get('verified') == true
        updateScenario.verify(3, 1, 1)
        assert repairLog.warnings.last().endsWith('field=customfield_10202, oldParent=(empty), newParent=ABC-18')
        updateScenario = null
    }

    private void verifyLegacyGeneratorEvidence() {
        String included = RouteHapiIssues.JQL_INCLUDED
        String excluded = RouteHapiIssues.JQL_EXCLUDED
        String invalid = RouteHapiIssues.JQL_INVALID
        fixtureGenerators = [
            (41L): new GeneratorSpec(CoreStructureGenerators.INSERTER_JQL, [(CoreGeneratorParameters.JQL): included], 7L),
            (42L): new GeneratorSpec(CoreStructureGenerators.EXTENDER_LINKS, [linkType: 'Blocks'], 7L),
            (43L): new GeneratorSpec(CoreStructureGenerators.FILTER_JQL, [JQL: excluded], 7L),
            (44L): new GeneratorSpec(CoreStructureGenerators.FILTER_JQL, [(CoreGeneratorParameters.JQL): invalid], 7L)
        ]
        fixtureGenerators.put(45L, null)
        generatedForest = new ArrayForest(new LongArray([24L, 41L, 21L, 22L, 42L, 23L, 43L, 44L, 45L] as long[]),
            new IntArray([0, 0, 0, 0, 1, 1, 0, 0, 0] as int[])).makeImmutable()
        creatorByRow = [(21L): 41L, (23L): 42L]
        Map overlap = generatedDiagnosis()
        List<Map> generators = (List<Map>) overlap.get('generators')
        assert generators*.get('kind') == ['advanced-roadmaps-children', 'jql-inserter', 'extender',
            'jql-filter', 'jql-filter', 'unreadable']
        assert generators[1].get('issueMatch') == [valid: true, matches: true, errors: [messages: [], fields: [:]]]
        assert generators[3].get('issueMatch') == [valid: true, matches: false, errors: [messages: [], fields: [:]]]
        assert generators[4].get('issueMatch') == [valid: false, matches: null,
            errors: [messages: ['IllegalArgumentException: Invalid JQL'], fields: [:]]]
        assert generators[5].get('error') == 'IllegalStateException: Generator definition unavailable'
        List<Map> diagnosis = (List<Map>) overlap.get('diagnosis')
        assert diagnosis*.get('code') == ['ISSUE_PRESENT', 'JQL_FILTER_DOES_NOT_MATCH', 'DUPLICATE_OCCURRENCES']
        assert diagnosis[1].get('generatorId') == 43
        assert effects.findAll { String effect -> effect.startsWith('jql:') } ==
            ['jql:' + included, 'jql:' + excluded, 'jql:' + invalid]

        Map duplicates = (Map) overlap.get('duplicates')
        assert duplicateCodes(duplicates) == ['INSERT_EXTEND_OVERLAP', 'MULTIPLE_HIERARCHY_PATHS',
            'MULTIPLE_GENERATORS', 'NO_DUPLICATES_FILTER']
        // Cross-parent paths take precedence over the missing-filter finding:
        // a filter can legitimately keep both relationships.
        assert duplicates.get('recommendedAction') ==
            'Review whether every hierarchy path is intentional. A duplicates filter can retain occurrences under different parents because they represent different relationships.'
        List<Map> occurrences = (List<Map>) duplicates.get('occurrences')
        assert occurrences*.get('creatorKind') == ['jql-inserter', 'extender']
        assert occurrences*.get('originalRowId') == [121, 123]
        assert occurrences*.get('parentIssueId') == [null, 18]

        creatorByRow.put(23L, 46L) // The old generated row remains, but its creator isn't in the visible forest.
        Map mixed = (Map) generatedDiagnosis().get('duplicates')
        assert duplicateCodes(mixed) == ['ROOT_AND_CHILD_PATHS', 'MULTIPLE_HIERARCHY_PATHS',
            'MIXED_ROW_PROVENANCE', 'NO_DUPLICATES_FILTER']
        assert ((List<Map>) mixed.get('occurrences'))*.get('sourceLabel') ==
            ['jql-inserter #41', 'Unresolved generator or transform #46']

        // A group is not a Jira or generator parent. Creator evidence still comes
        // from the generators, not from the type of the visible parent row.
        generatedForest = new ArrayForest(new LongArray([24L, 41L, 21L, 22L, 53L, 23L, 45L] as long[]),
            new IntArray([0, 0, 0, 0, 0, 1, 0] as int[])).makeImmutable()
        creatorByRow = [(21L): 41L, (23L): 31L]
        generatorFailure = new IllegalStateException()
        Map grouped = generatedDiagnosis()
        Map groupedDuplicates = (Map) grouped.get('duplicates')
        assert duplicateCodes(groupedDuplicates) == ['INSERT_EXTEND_OVERLAP', 'MULTIPLE_HIERARCHY_PATHS',
            'MULTIPLE_GENERATORS', 'NO_DUPLICATES_FILTER']
        List<Map> groupedRows = (List<Map>) groupedDuplicates.get('occurrences')
        assert groupedRows*.get('parentType') == ['root', 'other']
        assert groupedRows*.get('parentRowId') == [null, 53]
        assert groupedRows*.get('parentLabel') == ['ROOT', groupingRow.toString()]
        assert groupedRows*.get('creatorKind') == ['jql-inserter', 'advanced-roadmaps-children']
        assert ((List<Map>) grouped.get('generators')).last().get('error') ==
            'IllegalStateException: Generator could not be read'

        // The active duplicate filter does not prove why sibling rows remain.
        fixtureGenerators = [
            (47L): new GeneratorSpec('synthetic:duplicates-filter', [:], 7L),
            (48L): new GeneratorSpec(CoreStructureGenerators.FILTER_JQL, [(CoreGeneratorParameters.JQL): included], 7L)
        ]
        generatedForest = new ArrayForest(new LongArray([22L, 24L, 21L, 23L, 47L, 48L] as long[]),
            new IntArray([0, 0, 1, 1, 0, 0] as int[])).makeImmutable()
        creatorByRow = [(21L): 24L, (23L): 24L]
        Map siblings = generatedDiagnosis()
        assert ((List<Map>) siblings.get('diagnosis'))*.get('code') == ['ISSUE_PRESENT', 'DUPLICATE_OCCURRENCES']
        Map filteredDuplicates = (Map) siblings.get('duplicates')
        assert filteredDuplicates.get('duplicateFilterDetected') == true
        assert duplicateCodes(filteredDuplicates) == ['MULTIPLE_STRUCTURE_ROWS']
        assert ((List<Map>) filteredDuplicates.get('reasons')).first().get('evidence') == [rowIds: [21, 23]]
        List<Map> siblingsByGenerator = (List<Map>) filteredDuplicates.get('occurrences')
        assert siblingsByGenerator*.get('parentGeneratorId') == [31, 31]
        assert siblingsByGenerator*.get('parentLabel') == ['Generator 31', 'Generator 31']
        // The generator ID (31) is not the transient creator row ID (24).
        assert siblingsByGenerator*.get('creatorId') == [24, 24]
        assert filteredDuplicates.get('recommendedAction').toString().contains('verify the existing duplicates filter configuration')

        // An installed Filter without a query is distinct from a failed or excluding query.
        fixtureGenerators = [
            (49L): new GeneratorSpec('synthetic:filter-jql-legacy', [:], 7L),
            (50L): new GeneratorSpec('synthetic:inserter-jql-legacy', [(CoreGeneratorParameters.JQL): included], 7L),
            (51L): new GeneratorSpec('synthetic:attribute-filter', [:], 7L),
            (52L): new GeneratorSpec('synthetic:sort-by-field', [:], 7L)
        ]
        generatedForest = new ArrayForest(new LongArray([22L, 24L, 21L, 49L, 50L, 51L, 52L] as long[]),
            new IntArray([0, 0, 1, 0, 0, 0, 0] as int[])).makeImmutable()
        creatorByRow = [(21L): 24L]
        Map unconfigured = generatedDiagnosis()
        List<Map> discovered = (List<Map>) unconfigured.get('generators')
        assert discovered*.get('kind') == ['advanced-roadmaps-children', 'jql-filter', 'jql-inserter', 'other', 'other']
        assert discovered[1].get('jql') == null && discovered[1].get('issueMatch') == null
        assert ((List<Map>) unconfigured.get('diagnosis'))*.get('code') == ['ISSUE_PRESENT']
        assert effects.findAll { String effect -> effect.startsWith('jql:') } == ['jql:' + included]

        fixtureGenerators.put(49L, new GeneratorSpec(CoreStructureGenerators.FILTER_JQL,
            [(CoreGeneratorParameters.JQL): RouteHapiIssues.JQL_WITHOUT_ERROR_DETAIL], 7L))
        Map unreadableQuery = ((List<Map>) generatedDiagnosis().get('generators'))[1]
        assert unreadableQuery.get('issueMatch') == [valid: false, matches: null,
            errors: [messages: ['IllegalStateException: JQL execution failed'], fields: [:]]]

        // Duplicated root rows are not an insert/extend overlap.
        fixtureGenerators = [:]
        creatorByRow = [:]
        generatedForest = new ArrayForest(new LongArray([24L, 22L, 21L, 23L] as long[]),
            new IntArray([0, 0, 0, 0] as int[])).makeImmutable()
        Map rootDuplicates = (Map) generatedDiagnosis().get('duplicates')
        assert rootDuplicates.get('detected') == true && rootDuplicates.get('occurrenceCount') == 2
        assert duplicateCodes(rootDuplicates) == ['NO_DUPLICATES_FILTER']
        assert ((List<Map>) rootDuplicates.get('occurrences'))*.get('parentLabel') == ['ROOT', 'ROOT']
        assert rootDuplicates.get('recommendedAction').toString().startsWith('Review the listed generator sources')
    }

    private Map generatedDiagnosis() {
        effects.clear()
        String body = JsonOutput.toJson([structureId: 7, issueKey: 'ABC-17', confirm: 'SET_PARENT_LINK'])
        Map diagnosis = (Map) error('structureIssueDoctorFix', 'POST', 409, 'FIX_NOT_AVAILABLE', [:], body).get('diagnosis')
        assert ((Map) diagnosis.get('fix')).get('blockers') == ['Parent Link is already correct.']
        return diagnosis
    }

    private static List<Object> duplicateCodes(Map duplicates) {
        return ((List<Map>) duplicates.get('reasons'))*.get('code')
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

/** ScriptRunner contributes the Issues facade at runtime. Supply only its issue-scoped match boundary. */
@TypeChecked
final class RouteHapiIssues {
    static final String JQL_INCLUDED = 'project = ABC'
    static final String JQL_EXCLUDED = 'project = OTHER'
    static final String JQL_INVALID = 'project ='
    static final String JQL_WITHOUT_ERROR_DETAIL = 'status = Unknown'
    private final Issue issue
    private final List<String> effects

    RouteHapiIssues(Issue issue, List<String> effects) {
        this.issue = issue
        this.effects = effects
    }

    RouteHapiIssues getByKey(String key) {
        assert key == issue.getKey()
        return this
    }

    boolean matches(String jql) {
        effects.add('jql:' + jql)
        switch (jql) {
        case JQL_INCLUDED: return true
        case JQL_EXCLUDED: return false
        case JQL_INVALID: throw new IllegalArgumentException('Invalid JQL')
        case JQL_WITHOUT_ERROR_DETAIL: throw new IllegalStateException()
        default: throw new AssertionError((Object) jql)
        }
    }
}

@TypeChecked
final class RouteWarningLog {
    final List<String> warnings = []

    void warn(Object message) { warnings.add(message.toString()) }
}

/** Observe IssueService at the Jira boundary. An update result is not proof of persistence. */
@TypeChecked
final class LegacyUpdateScenario {
    static final String PARENT_FIELD = 'customfield_10202'
    private final List<String> expectedInputs
    private final List<Integer> acceptAt
    private int validations
    private IssueInputParameters pending
    private boolean skipScreenCheck
    private String candidate
    private IssueService.UpdateValidationResult lastValidation
    boolean rejectWrite
    boolean issueDisappears
    boolean emptyResultWithoutErrors
    boolean contextChanges
    boolean goalContextChanges
    boolean goalRemoved
    Issue persistedParent
    int issueReads
    int writeCount
    int rereads

    LegacyUpdateScenario(List<String> expectedInputs, List<Integer> acceptAt) {
        this.expectedInputs = expectedInputs
        this.acceptAt = acceptAt
    }

    Object exchange(Method method, Object[] args, ApplicationUser actor, MutableIssue issue) {
        if (method.name == 'newIssueInputParameters') {
            assert args.length == 0 && pending == null && validations < expectedInputs.size()
            skipScreenCheck = false
            candidate = null
            InvocationHandler capture = { Object receiver, Method inputMethod, Object[] inputArgs ->
                if (inputMethod.name == 'setSkipScreenCheck') {
                    assert inputArgs.toList() == [true] && !skipScreenCheck
                    skipScreenCheck = true
                    return null
                }
                assert inputMethod.name == 'addCustomFieldValue' && inputArgs.length == 2
                assert inputArgs[0] == PARENT_FIELD && candidate == null
                String[] values = (String[]) inputArgs[1]
                assert values.length == 1
                candidate = values[0]
                return receiver
            } as InvocationHandler
            pending = IssueInputParameters.cast(Proxy.newProxyInstance(IssueInputParameters.classLoader,
                [IssueInputParameters] as Class[], capture))
            return pending
        }
        assert args[0].is(actor)
        if (method.name == 'validateUpdate') {
            assert args.length == 3 && args[1] == 17L && pending != null && args[2].is(pending)
            assert skipScreenCheck && candidate == expectedInputs[validations++]
            pending = null
            if (acceptAt.contains(validations)) {
                lastValidation = new IssueService.UpdateValidationResult(issue, new SimpleErrorCollection(), [:])
            } else {
                String message = candidate == '18' ? 'Parent must be at the next hierarchy level' : 'Not an accepted Parent Link value'
                SimpleErrorCollection errors = new SimpleErrorCollection('Jira rejected the hierarchy change')
                errors.addError(PARENT_FIELD, message)
                lastValidation = new IssueService.UpdateValidationResult(null, errors, [:])
            }
            return lastValidation
        }
        assert method.name == 'update' && args.length == 4 && writeCount == 0
        assert lastValidation.isValid() && args[1].is(lastValidation) && validations == expectedInputs.size()
        assert args[2].is(EventDispatchOption.ISSUE_UPDATED) && args[3] == false
        writeCount++
        return rejectWrite ? new IssueService.IssueResult(null, new SimpleErrorCollection('The issue could not be saved')) :
            new IssueService.IssueResult(issue)
    }

    void verify(int reads, int writes, int refreshes) {
        assert issueReads == reads && writeCount == writes && rereads == refreshes
        assert pending == null && validations == expectedInputs.size()
    }
}
