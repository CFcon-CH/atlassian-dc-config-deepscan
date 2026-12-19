import com.atlassian.jira.bc.project.component.ProjectComponentManager
import com.atlassian.jira.component.ComponentAccessor
import com.atlassian.jira.config.properties.ApplicationProperties
import com.atlassian.jira.entity.property.JsonEntityPropertyManager
import com.atlassian.jira.issue.CustomFieldManager
import com.atlassian.jira.issue.customfields.manager.OptionsManager
import com.atlassian.jira.issue.fields.config.manager.IssueTypeSchemeManager
import com.atlassian.jira.issue.fields.config.manager.PrioritySchemeManager
import com.atlassian.jira.issue.fields.layout.field.FieldLayoutManager
import com.atlassian.jira.issue.fields.screen.issuetype.IssueTypeScreenSchemeManager
import com.atlassian.jira.issue.issuetype.IssueType
import com.atlassian.jira.issue.security.IssueSecuritySchemeManager
import com.atlassian.jira.issue.status.Status
import com.atlassian.jira.issue.status.category.StatusCategory
import com.atlassian.jira.notification.NotificationSchemeManager
import com.atlassian.jira.permission.PermissionSchemeManager
import com.atlassian.jira.project.Project
import com.atlassian.jira.project.ProjectManager
import com.atlassian.jira.project.type.ProjectTypeKey
import com.atlassian.jira.project.type.ProjectTypeManager
import com.atlassian.jira.project.version.Version
import com.atlassian.jira.project.version.VersionManager
import com.atlassian.jira.security.JiraAuthenticationContext
import com.atlassian.jira.security.roles.ProjectRoleManager
import com.atlassian.jira.util.BuildUtilsInfo
import com.atlassian.jira.workflow.AssignableWorkflowScheme
import com.atlassian.jira.workflow.JiraWorkflow
import com.atlassian.jira.workflow.WorkflowManager
import com.atlassian.jira.workflow.WorkflowSchemeManager
import com.atlassian.sal.api.pluginsettings.PluginSettingsFactory
import com.onresolve.scriptrunner.runner.rest.common.CustomEndpointDelegate
import com.opensymphony.workflow.loader.ActionDescriptor
import com.opensymphony.workflow.loader.DescriptorFactory
import com.opensymphony.workflow.loader.StepDescriptor
import com.opensymphony.workflow.loader.WorkflowDescriptor
import groovy.json.JsonSlurper
import groovy.transform.TypeChecked
import platform.fixture.http.RestFixture

import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/** Jira supplies the interfaces and ComponentAccessor; only the worker's answers are scripted. */
@TypeChecked
final class JiraProjectRead implements InvocationHandler {
    private final Deque<Step> pending = new ArrayDeque<Step>()
    private final List<String> unexpected = new ArrayList<String>()

    private static final class Step {
        final String method
        final List<?> arguments
        final Object result

        Step(String method, List<?> arguments, Object result) {
            this.method = method
            this.arguments = arguments
            this.result = result
        }
    }

    <T> T proxy(Class<T> api) {
        return api.cast(Proxy.newProxyInstance(api.classLoader, [api] as Class[], this))
    }

    void expect(String method, List<?> arguments, Object result) {
        pending.addLast(new Step(method, arguments, result))
    }

    @Override
    Object invoke(Object ignored, Method method, Object[] args) {
        String operation = method.declaringClass.simpleName + '.' + method.name
        List<?> actual = args == null ? Collections.emptyList() : Arrays.asList(args)
        Step next = pending.peekFirst()
        if (next == null || next.method != operation || next.arguments != actual) {
            unexpected.add(operation)
            throw new AssertionError((Object) ("Unexpected Jira call: ${operation}; expected ${next?.method}".toString()))
        }
        pending.removeFirst()
        if (next.result instanceof RuntimeException) throw (RuntimeException) next.result
        return next.result
    }

    void assertSettled() {
        assert unexpected.isEmpty(): unexpected
        assert pending.isEmpty(): pending.peekFirst().method
    }

    void readHeader(boolean failed) {
        expect('Worker.getComponent', [ApplicationProperties], proxy(ApplicationProperties))
        expect('ApplicationProperties.getJiraBaseUrl', [], failed ? new IllegalStateException('unreadable') : 'https://jira.example.invalid/jira')
        if (!failed) expect('ApplicationProperties.getString', ['jira.title'], 'Example & Jira')
        expect('Worker.getComponent', [BuildUtilsInfo], failed ? null : proxy(BuildUtilsInfo))
        if (!failed) {
            expect('BuildUtilsInfo.getVersion', [], '11.3.1')
            expect('BuildUtilsInfo.getCurrentBuildNumber', [], 'fixture-build')
        }
        expect('Worker.getComponent', [ProjectManager], proxy(ProjectManager))
    }
}

@TypeChecked
final class ProjectConfigPlatformSuite {
    static void main(String[] args) {
        String profile = args[0]
        assert profile == 'javax' || profile == 'jakarta'
        ClassLoader loader = ProjectConfigPlatformSuite.classLoader
        String alternate = profile == 'javax' ? 'jakarta' : 'javax'
        try {
            Class.forName(alternate + '.ws.rs.core.Response', false, loader)
            assert false: 'The alternate namespace leaked into this JVM'
        } catch (ClassNotFoundException expected) {
            // Namespace isolation is part of the fixture contract.
        }
        RestFixture rest = (RestFixture) loader.loadClass('platform.fixture.http.' + profile + '.Provider')
            .getDeclaredConstructor().newInstance()
        CustomEndpointDelegate script = (CustomEndpointDelegate) loader.loadClass('jiraDCprojectConfig')
            .getDeclaredConstructor().newInstance()
        script.run()
        assert script.routeKeys() == ['projectConfig GET', 'projectConfig POST'] as Set
        assert script.route('projectConfig', 'GET').config.get('groups') == ['jira-administrators']
        assert script.route('projectConfig', 'POST').config.get('groups') == ['jira-administrators']
        assert script.route('projectConfig', 'GET').handler.maximumNumberOfParameters == 1
        assert script.route('projectConfig', 'POST').handler.maximumNumberOfParameters == 2

        JiraProjectRead empty = new JiraProjectRead()
        empty.readHeader(false)
        empty.expect('ProjectManager.getProjectObjects', [], Collections.emptyList())
        RestFixture.Reply reply = send(rest, script, empty, Collections.emptyMap())
        assert reply.status() == 200
        assert reply.type().startsWith('text/html')
        assert reply.entity().toString().contains('Example &amp; Jira')
        assert !reply.entity().toString().contains('id="bulkRun"')
        assert !reply.entity().toString().contains('The project list could not be read')

        JiraProjectRead unavailable = new JiraProjectRead()
        unavailable.readHeader(true)
        unavailable.expect('ProjectManager.getProjectObjects', [], new IllegalArgumentException('unavailable'))
        reply = send(rest, script, unavailable, Collections.emptyMap())
        assert reply.status() == 200
        assert reply.entity().toString().contains('This is a failed read, not an empty instance.')
        assert reply.entity().toString().contains('Instance identity could not be read: IllegalStateException')
        assert !reply.entity().toString().contains('id="bulkRun"')

        JiraProjectRead picker = new JiraProjectRead()
        picker.readHeader(false)
        JiraProjectRead zulu = project('ZZ', 'Zulu')
        JiraProjectRead alpha = project('AA', 'alpha & team')
        picker.expect('ProjectManager.getProjectObjects', [], [zulu.proxy(Project), alpha.proxy(Project)])
        picker.expect('Worker.getOSGiComponentInstanceOfType', [PluginSettingsFactory], null)
        picker.expect('Worker.getComponent', [PluginSettingsFactory], null)
        reply = send(rest, script, picker, Collections.emptyMap())
        alpha.assertSettled()
        zulu.assertSettled()
        assert reply.status() == 200
        String html = reply.entity().toString()
        assert html.contains('id="bulkRun"')
        assert html.contains('alpha &amp; team')
        assert html.indexOf('?project=AA') >= 0 && html.indexOf('?project=AA') < html.indexOf('?project=ZZ')
        assert html.contains('The export log is not available, so no project is marked from it')
        assertMissing(rest, script, false)
        assertMissing(rest, script, true)
        assertVersionFiltering(rest, script)
        println "ProjectConfig GET platform contracts passed: ${profile}"
    }

    private static JiraProjectRead project(String key, String name) {
        JiraProjectRead row = new JiraProjectRead()
        row.expect('Project.getName', [], name)
        row.expect('Project.getName', [], name)
        row.expect('Project.getKey', [], key)
        row.expect('Project.getName', [], name)
        return row
    }

    private static void assertMissing(RestFixture rest, CustomEndpointDelegate script, boolean failure) {
        JiraProjectRead jira = new JiraProjectRead()
        jira.readHeader(false)
        jira.expect('ProjectManager.getProjectObjByKeyIgnoreCase', ['not-found'], failure ? new IllegalStateException('lookup failed') : null)
        RestFixture.Reply reply = send(rest, script, jira, [project: 'not-found', format: 'json'])
        assert reply.status() == 404
        assert reply.type().startsWith('application/json')
        Map payload = (Map) new JsonSlurper().parseText(reply.entity().toString())
        assert payload.get('ok') == false
        assert payload.get('error') == 'No project with key not-found was found, or it could not be read.'
        assert payload.get('diagnostics') == (failure ? ['Project lookup failed: IllegalStateException'] : [])
    }

    private static void assertVersionFiltering(RestFixture rest, CustomEndpointDelegate script) {
        Map<String, Map> all = sections(rest, script, true)
        Map<String, Map> active = sections(rest, script, false)
        assert all.get('versions').get('state') == 'read'
        assert active.get('versions').get('state') == 'read'
        List<Map> original = (List<Map>) all.get('versions').get('children')
        List<Map> filtered = (List<Map>) active.get('versions').get('children')
        assert original.collect { Map row -> row.get('id') } == ['101', '102', '103']
        assert original.collect { Map row -> row.get('value') } == ['unreleased, position 4', 'released', 'unreleased, archived']
        assert ((List<Map>) original.first().get('children')).first().get('value') == 'Current release train'
        assert filtered.first() == original.first()
        assert filtered.size() == 2
        assert filtered.last().get('kind') == 'filtered'
        assert filtered.last().get('value') == '2 released or archived versions are not shown'
        for (Map<String, Map> report : [all, active]) {
            Map components = report.get('components')
            assert components.get('state') == 'unreadable'
            assert components.get('diagnostics') == ['Read failed: IllegalStateException - component catalogue unavailable']
            assert !components.containsKey('children')
            assert !report.containsKey('serviceDesk')
            assertWorkflow(report.get('workflowScheme'))
        }
    }

    private static Map<String, Map> sections(RestFixture rest, CustomEndpointDelegate script, boolean includeInactive) {
        JiraProjectRead fixture = new JiraProjectRead()
        fixture.readHeader(false)
        Project project = getters(Project, [getId: 54L, getKey: 'DEV', getName: 'Development',
            getOriginalKey: 'DEV', getDescription: 'Development project', getUrl: null, getEmail: null,
            getProjectLead: null, getAssigneeType: 0L, getProjectTypeKey: new ProjectTypeKey('software'),
            getProjectCategoryObject: null, getAvatar: null, getCreatedAt: null, getLastUpdatedAt: null,
            getLastUpdatedBy: null, isArchived: false])
        // Qualify successful sections alongside a failed read. Unrelated services are
        // explicitly absent; an unexpected lookup or write fails the fixture.
        fixture.expect('ProjectManager.getProjectObjByKeyIgnoreCase', ['dev'], project)
        for (Class manager : [ProjectTypeManager, JiraAuthenticationContext]) {
            fixture.expect('Worker.getComponent', [manager], null)
        }
        IssueTypeSchemeManager typeManager = fixture.proxy(IssueTypeSchemeManager)
        fixture.expect('Worker.getComponent', [IssueTypeSchemeManager], typeManager)
        fixture.expect('IssueTypeSchemeManager.getConfigScheme', [project], null)
        for (Class manager : [IssueTypeScreenSchemeManager, FieldLayoutManager, CustomFieldManager,
            OptionsManager, PrioritySchemeManager]) {
            fixture.expect('Worker.getComponent', [manager], null)
        }
        expectWorkflow(fixture, project, typeManager)
        for (Class manager : [PermissionSchemeManager, NotificationSchemeManager, IssueSecuritySchemeManager,
            ProjectRoleManager]) {
            fixture.expect('Worker.getComponent', [manager], null)
        }
        fixture.expect('Worker.getComponent', [VersionManager], fixture.proxy(VersionManager))
        fixture.expect('VersionManager.getVersions', [54L], [version(101L, 'Next', false, false, 4L, 'Current release train'),
            version(102L, 'Last', true, false, null, null), version(103L, 'Parked', false, true, null, null)])
        fixture.expect('Worker.getComponent', [ProjectComponentManager], fixture.proxy(ProjectComponentManager))
        fixture.expect('ProjectComponentManager.findAllForProject', [54L], new IllegalStateException('component catalogue unavailable'))
        fixture.expect('Worker.getComponent', [JsonEntityPropertyManager], null)

        RestFixture.Reply reply = send(rest, script, fixture, [project: 'dev', format: 'json', includeInactive: Boolean.toString(includeInactive)])
        assert reply.status() == 200
        assert reply.type().startsWith('application/json')
        Map payload = (Map) new JsonSlurper().parseText(reply.entity().toString())
        assert ((Map) payload.get('project')).get('key') == 'DEV'
        Map<String, Map> byKind = new LinkedHashMap<String, Map>()
        for (Map section : (List<Map>) payload.get('sections')) {
            assert byKind.put((String) section.get('kind'), section) == null
        }
        return byKind
    }

    private static void expectWorkflow(JiraProjectRead fixture, Project project, IssueTypeSchemeManager typeManager) {
        Map<String, String> mappings = new LinkedHashMap<String, String>()
        mappings.put(null, 'Delivery flow')
        mappings.put('retired-type', 'Old flow')
        AssignableWorkflowScheme scheme = getters(AssignableWorkflowScheme, [getName: 'Delivery', getId: 61L,
            getDescription: 'Default delivery workflow', getMappings: mappings, getActualDefaultWorkflow: 'Delivery flow'])
        IssueType task = getters(IssueType, [getId: 'task', getName: 'Task'])
        StatusCategory category = getters(StatusCategory, [getName: 'In Progress'])
        Status status = getters(Status, [getId: 'work', getName: 'In progress', getStatusCategory: category])
        DescriptorFactory factory = DescriptorFactory.getFactory()
        StepDescriptor step = factory.createStepDescriptor()
        step.setId(14)
        step.getMetaAttributes().put('jira.status.id', 'work')
        ActionDescriptor action = factory.createActionDescriptor()
        action.setId(27)
        action.setName('Refresh')
        action.setUnconditionalResult(factory.createResultDescriptor())
        WorkflowDescriptor descriptor = factory.createWorkflowDescriptor()
        descriptor.getGlobalActions().add(action)

        fixture.expect('Worker.getComponent', [WorkflowSchemeManager], fixture.proxy(WorkflowSchemeManager))
        fixture.expect('Worker.getComponent', [WorkflowManager], fixture.proxy(WorkflowManager))
        fixture.expect('WorkflowSchemeManager.getWorkflowSchemeObj', [project], scheme)
        fixture.expect('Worker.getComponent', [IssueTypeSchemeManager], typeManager)
        fixture.expect('IssueTypeSchemeManager.getIssueTypesForProject', [project], [task])
        fixture.expect('WorkflowSchemeManager.hasDraft', [scheme], false)
        fixture.expect('WorkflowManager.getWorkflow', ['Delivery flow'], fixture.proxy(JiraWorkflow))
        fixture.expect('JiraWorkflow.isActive', [], true)
        fixture.expect('JiraWorkflow.isSystemWorkflow', [], false)
        fixture.expect('JiraWorkflow.hasDraftWorkflow', [], false)
        fixture.expect('JiraWorkflow.getDescription', [], null)
        fixture.expect('JiraWorkflow.getLinkedStatusObjects', [], [status])
        fixture.expect('JiraWorkflow.getLinkedStep', [status], step)
        fixture.expect('JiraWorkflow.getDescriptor', [], descriptor)
        fixture.expect('JiraWorkflow.getDescriptor', [], descriptor)
        fixture.expect('WorkflowManager.getWorkflow', ['Old flow'], null)
    }

    private static void assertWorkflow(Map scheme) {
        assert scheme.get('label') == 'Workflows: Delivery'
        List<Map> layers = (List<Map>) scheme.get('children')
        assert layers.collect { Map node -> node.get('label') } == ['Unpublished draft',
            'Layer: default (every other issue type)', 'Layer: issue type retired-type']
        assert layers.first().get('state') == 'absent'
        Map workflow = ((List<Map>) layers[1].get('children')).first()
        assert workflow.get('value') == 'active, custom'
        List<Map> nodes = (List<Map>) workflow.get('children')
        Map status = nodes.first()
        assert status.get('value') == 'category In Progress'
        List<Map> statusChildren = (List<Map>) status.get('children')
        assert statusChildren.first().get('value') == 'jira.status.id = work'
        assert statusChildren.last().get('state') == 'read'
        assert statusChildren.last().get('value').toString().contains('1 global or initial transition')
        Map action = ((List<Map>) nodes.last().get('children')).first()
        assert action.get('label') == 'Transition: Refresh'
        assert action.get('value') == 'stays in the status it started from'
        assert ((List<String>) layers.last().get('notes')).first().contains('not in the issue type scheme')
        assert ((List<Map>) layers.last().get('children')).first().get('state') == 'unreadable'
    }

    private static Version version(Long id, String name, boolean released, boolean archived, Long sequence, String description) {
        return getters(Version, [getId: id, getName: name, isReleased: released, isArchived: archived,
            getSequence: sequence, getStartDate: null, getReleaseDate: null, getDescription: description])
    }

    private static <T> T getters(Class<T> api, Map<String, Object> values) {
        InvocationHandler handler = { Object ignored, Method method, Object[] args ->
            if (method.parameterCount != 0 || !values.containsKey(method.name)) {
                throw new AssertionError((Object) (api.simpleName + '.' + method.name))
            }
            return values.get(method.name)
        } as InvocationHandler
        return api.cast(Proxy.newProxyInstance(api.classLoader, [api] as Class[], handler))
    }

    private static RestFixture.Reply send(RestFixture rest, CustomEndpointDelegate script, JiraProjectRead jira,
                                          Map<String, String> query) {
        ComponentAccessor.Worker previous = ComponentAccessor.initialiseWorker(jira.proxy(ComponentAccessor.Worker))
        try (AutoCloseable fixture = rest.install()) {
            Object result = script.route('projectConfig', 'GET').dispatch(rest.query(query), null, null)
            assert rest.responseType().isInstance(result)
            return rest.snapshot(result)
        } finally {
            ComponentAccessor.initialiseWorker(previous)
            jira.assertSettled()
        }
    }
}
