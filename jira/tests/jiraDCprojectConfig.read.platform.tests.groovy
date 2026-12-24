import com.atlassian.applinks.api.ApplicationId
import com.atlassian.applinks.api.ApplicationLink
import com.atlassian.applinks.api.ApplicationLinkRequest
import com.atlassian.applinks.api.ApplicationLinkRequestFactory
import com.atlassian.applinks.api.ApplicationLinkService
import com.atlassian.applinks.api.ApplicationType
import com.atlassian.applinks.api.CredentialsRequiredException
import com.atlassian.applinks.api.application.confluence.ConfluenceApplicationType
import com.atlassian.applinks.api.application.jira.JiraApplicationType
import com.atlassian.jira.application.ApplicationRole
import com.atlassian.jira.application.ApplicationRoleManager
import com.atlassian.jira.avatar.Avatar
import com.atlassian.jira.bc.project.component.ProjectComponent
import com.atlassian.jira.bc.project.component.ProjectComponentManager
import com.atlassian.jira.bc.issue.search.SearchService
import com.atlassian.jira.component.ComponentAccessor
import com.atlassian.jira.config.properties.ApplicationProperties
import com.atlassian.jira.entity.property.EntityPropertyType
import com.atlassian.jira.entity.property.JsonEntityPropertyManager
import com.atlassian.jira.event.type.EventType
import com.atlassian.jira.event.type.EventTypeManager
import com.atlassian.jira.issue.CustomFieldManager
import com.atlassian.jira.issue.RendererManager
import com.atlassian.jira.issue.Issue
import com.atlassian.jira.issue.IssueManager
import com.atlassian.jira.issue.search.SearchResults
import com.atlassian.jira.util.MessageSetImpl
import com.atlassian.jira.web.bean.PagerFilter
import com.atlassian.query.Query
import com.atlassian.query.QueryImpl
import java.sql.Timestamp
import org.codehaus.groovy.runtime.InvokerHelper
import com.atlassian.jira.issue.customfields.CustomFieldSearcher
import com.atlassian.jira.issue.customfields.CustomFieldType
import com.atlassian.jira.issue.customfields.manager.OptionsManager
import com.atlassian.jira.issue.customfields.option.Option
import com.atlassian.jira.issue.customfields.option.OptionsImpl
import com.atlassian.jira.issue.fields.CustomField
import com.atlassian.jira.plugin.customfield.CustomFieldSearcherModuleDescriptor
import com.atlassian.jira.issue.fields.OrderableField
import com.atlassian.jira.issue.fields.renderer.JiraRendererPlugin
import com.atlassian.jira.issue.fields.config.FieldConfig
import com.atlassian.jira.issue.fields.config.FieldConfigScheme
import com.atlassian.jira.issue.fields.config.manager.IssueTypeSchemeManager
import com.atlassian.jira.issue.fields.config.manager.PrioritySchemeManager
import com.atlassian.jira.issue.fields.layout.field.FieldConfigurationScheme
import com.atlassian.jira.issue.fields.layout.field.FieldLayout
import com.atlassian.jira.issue.fields.layout.field.FieldLayoutItem
import com.atlassian.jira.issue.fields.layout.field.FieldLayoutManager
import com.atlassian.jira.issue.fields.screen.FieldScreen
import com.atlassian.jira.issue.fields.screen.FieldScreenLayoutItem
import com.atlassian.jira.issue.fields.screen.FieldScreenScheme
import com.atlassian.jira.issue.fields.screen.FieldScreenSchemeItem
import com.atlassian.jira.issue.fields.screen.FieldScreenTab
import com.atlassian.jira.issue.fields.screen.issuetype.IssueTypeScreenScheme
import com.atlassian.jira.issue.fields.screen.issuetype.IssueTypeScreenSchemeEntity
import com.atlassian.jira.issue.fields.screen.issuetype.IssueTypeScreenSchemeManager
import com.atlassian.jira.issue.issuetype.IssueType
import com.atlassian.jira.issue.operation.IssueOperations
import com.atlassian.jira.issue.operation.ScreenableIssueOperation
import com.atlassian.jira.issue.priority.Priority
import com.atlassian.jira.issue.security.IssueSecurityLevel
import com.atlassian.jira.issue.security.IssueSecurityLevelManager
import com.atlassian.jira.issue.security.IssueSecuritySchemeManager
import com.atlassian.jira.issue.security.IssueSecurityTypeManager
import com.atlassian.jira.issue.status.Status
import com.atlassian.jira.issue.status.category.StatusCategory
import com.atlassian.jira.notification.NotificationSchemeManager
import com.atlassian.jira.notification.NotificationType
import com.atlassian.jira.notification.NotificationTypeManager
import com.atlassian.jira.permission.PermissionSchemeManager
import com.atlassian.jira.permission.PermissionTypeManager
import com.atlassian.jira.permission.ProjectPermission
import com.atlassian.jira.plugin.workflow.WorkflowNoInputPluginFactory
import com.atlassian.jira.project.AssigneeTypes
import com.atlassian.jira.plugin.renderer.JiraRendererModuleDescriptor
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
import com.atlassian.jira.security.plugin.ProjectPermissionTypesManager
import com.atlassian.jira.security.plugin.ProjectPermissionKey
import com.atlassian.jira.security.roles.ProjectRole
import com.atlassian.jira.security.roles.ProjectRoleActors
import com.atlassian.jira.security.roles.ProjectRoleManager
import com.atlassian.jira.security.roles.RoleActor
import com.atlassian.jira.user.ApplicationUser
import com.atlassian.jira.util.BuildUtilsInfo
import com.atlassian.jira.util.I18nHelper
import com.atlassian.jira.util.Page
import com.atlassian.jira.util.PageRequest
import com.atlassian.jira.workflow.AssignableWorkflowScheme
import com.atlassian.jira.workflow.DraftWorkflowScheme
import com.atlassian.jira.workflow.JiraWorkflow
import com.atlassian.jira.workflow.WorkflowManager
import com.atlassian.jira.workflow.WorkflowSchemeManager
import com.atlassian.plugin.ModuleDescriptor
import com.atlassian.plugin.Plugin
import com.atlassian.plugin.PluginAccessor
import com.atlassian.plugin.metadata.PluginMetadataManager
import com.atlassian.sal.api.component.ComponentLocator
import com.atlassian.sal.api.pluginsettings.PluginSettings
import com.atlassian.sal.api.pluginsettings.PluginSettingsFactory
import com.adaptavist.hapi.jira.users.Users
import com.onresolve.scriptrunner.runner.rest.common.CustomEndpointDelegate
import com.opensymphony.workflow.loader.ActionDescriptor
import com.opensymphony.workflow.loader.ConditionDescriptor
import com.opensymphony.workflow.loader.ConditionalResultDescriptor
import com.opensymphony.workflow.loader.ConditionsDescriptor
import com.opensymphony.workflow.loader.DescriptorFactory
import com.opensymphony.workflow.loader.FunctionDescriptor
import com.opensymphony.workflow.loader.RestrictionDescriptor
import com.opensymphony.workflow.loader.ResultDescriptor
import com.opensymphony.workflow.loader.StepDescriptor
import com.opensymphony.workflow.loader.ValidatorDescriptor
import com.opensymphony.workflow.loader.WorkflowDescriptor
import com.atlassian.sal.api.net.Request.MethodType
import com.atlassian.sal.api.net.ResponseException
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import groovy.transform.TypeChecked
import io.atlassian.fugue.Option as RegistryOption
import platform.fixture.http.RestFixture

import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.function.BiFunction

/*
 * Confluence application link transport
 * AppLinks and SAL are real Jira ABI classes. Only the remote exchange is scripted.
 */
@TypeChecked
final class ExportWire extends ComponentLocator {
    static final String TARGET = '11000000-0000-4000-8000-000000000001'
    static final String OTHER = '11000000-0000-4000-8000-000000000002'
    static final URI DISPLAY = URI.create('https://docs.example.invalid/wiki/')
    private final JiraProjectRead calls = new JiraProjectRead()
    private final JiraProjectRead requests = new JiraProjectRead()
    final JiraProjectRead jira = new JiraProjectRead()
    final ApplicationLinkRequestFactory factory = requests.proxy(ApplicationLinkRequestFactory)
    private final ApplicationLinkService service = calls.proxy(ApplicationLinkService)
    private final RestFixture rest
    private final CustomEndpointDelegate endpoint
    Object serviceResult = service

    ExportWire(RestFixture rest, CustomEndpointDelegate endpoint) {
        this.rest = rest
        this.endpoint = endpoint
    }

    @Override
    protected <T> T getComponentInternal(Class<T> api) {
        assert api == ApplicationLinkService: api
        if (serviceResult instanceof RuntimeException) throw (RuntimeException) serviceResult
        return api.cast(serviceResult)
    }

    @Override
    protected <T> T getComponentInternal(Class<T> api, String key) {
        throw new AssertionError((Object) "Unexpected keyed component lookup: ${api.name}/${key}")
    }

    @Override
    protected <T> Collection<T> getComponentsInternal(Class<T> api) {
        throw new AssertionError((Object) "Unexpected component collection: ${api.name}")
    }

    void untyped(List<ApplicationLink> links, Object primary = null) {
        // An empty typed registry (e.g. an OSGi classloader mismatch) must fall back to the full list.
        calls.expectMatching('ApplicationLinkService.getApplicationLinks', ExportWire.&typeArgument, Collections.emptyList())
        calls.expectMatching('ApplicationLinkService.getPrimaryApplicationLink', ExportWire.&typeArgument, primary)
        calls.expect('ApplicationLinkService.getApplicationLinks', [], links)
    }

    private static boolean typeArgument(List<?> args) {
        return args.size() == 1 && args.first() instanceof Class
    }

    void brokenListing() {
        calls.expectMatching('ApplicationLinkService.getApplicationLinks', ExportWire.&typeArgument, Collections.emptyList())
        calls.expectMatching('ApplicationLinkService.getPrimaryApplicationLink', ExportWire.&typeArgument, null)
        calls.expect('ApplicationLinkService.getApplicationLinks', [], new IllegalStateException('registry offline'))
    }

    void target() {
        untyped([link(TARGET, 'Documentation', factory, true)])
    }

    static ApplicationLink link(Object id, Object name, Object factory, Object primary = false,
                                Object display = DISPLAY, Object rpc = DISPLAY,
                                ApplicationType type = new FixtureConfluenceType()) {
        Map<String, Object> answers = [getId: id instanceof String ? new ApplicationId((String) id) : id, getName: name,
            createAuthenticatedRequestFactory: factory, getDisplayUrl: display, getRpcUrl: rpc,
            isPrimary: primary, getType: type] as Map<String, Object>
        InvocationHandler handler = { Object proxy, Method method, Object[] args ->
            assert !args && answers.containsKey(method.name): method
            Object value = answers.get(method.name)
            if (value instanceof Throwable) throw (Throwable) value
            return value
        } as InvocationHandler
        return ApplicationLink.cast(Proxy.newProxyInstance(ApplicationLink.classLoader, [ApplicationLink] as Class[], handler))
    }

    void get(String path, Object response) {
        exchange(MethodType.GET, path, null, response)
    }

    void readBack(String path, Closure<String> response) {
        exchange(MethodType.GET, path, null, response)
    }

    void post(String path, Closure<?> verify, Object response) {
        exchange(MethodType.POST, path, verify, response)
    }

    void put(String path, Closure<?> verify, Object response) {
        exchange(MethodType.PUT, path, verify, response)
    }

    void requireCredentials(String path) {
        requests.expect('ApplicationLinkRequestFactory.createRequest', [MethodType.GET, path],
            new CredentialsRequiredException(factory, 'authorisation needed'))
    }

    private void exchange(MethodType verb, String path, Closure<?> verify, Object response) {
        ApplicationLinkRequest request = requests.proxy(ApplicationLinkRequest)
        requests.expect('ApplicationLinkRequestFactory.createRequest', [verb, path], request)
        requests.expect('Request.addHeader', ['Accept', 'application/json'], request)
        requests.expect('Request.setConnectionTimeout', [10000], request)
        requests.expect('Request.setSoTimeout', [120000], request)
        if (verify != null) {
            requests.expect('Request.addHeader', ['Content-Type', 'application/json'], request)
            requests.expectMatching('Request.setRequestBody', { List<?> args ->
                verify.call(new JsonSlurper().parseText((String) args.first()))
                return true
            }, request)
        }
        Object result = response instanceof Map || response instanceof List ? JsonOutput.toJson(response) : response
        requests.expect('Request.execute', [], result)
    }

    Map listChildren(String parent) {
        Map result = (Map) endpoint.invokeMethod('confluenceChildPages', [factory, parent] as Object[])
        requests.assertSettled()
        return result
    }

    Map send(Map payload, int status = 200) {
        assert !ComponentLocator.isInitialized()
        ComponentLocator.setComponentLocator(this)
        ComponentAccessor.Worker previous = ComponentAccessor.initialiseWorker(jira.proxy(ComponentAccessor.Worker))
        try (AutoCloseable fixture = rest.install()) {
            Object response = endpoint.route('projectConfig', 'POST')
                .dispatch(rest.query(Collections.emptyMap()), JsonOutput.toJson(payload), null)
            assert rest.responseType().isInstance(response)
            RestFixture.Reply reply = rest.snapshot(response)
            assert reply.type().startsWith('application/json')
            Map result = (Map) new JsonSlurper().parseText(reply.entity().toString())
            assert reply.status() == status: result
            return result
        } finally {
            ComponentAccessor.initialiseWorker(previous)
            ComponentLocator.setComponentLocator(null)
            calls.assertSettled()
            requests.assertSettled()
            jira.assertSettled()
        }
    }
}

@TypeChecked
final class FixtureConfluenceType implements ConfluenceApplicationType {
    String getI18nKey() { 'applinks.confluence' }
    URI getIconUrl() { URI.create('/images/confluence.png') }
}

// The fallback inventory recognizes the host implementation by simple name.
final class ConfluenceApplicationTypeImpl implements ConfluenceApplicationType {
    String getI18nKey() { 'applinks.confluence' }
    URI getIconUrl() { URI.create('/images/confluence.png') }
}

@TypeChecked
final class FixtureJiraType implements JiraApplicationType {
    String getI18nKey() { 'applinks.jira' }
    URI getIconUrl() { URI.create('/images/jira.png') }
}

/** Jira supplies the interfaces and ComponentAccessor; only the worker's answers are scripted. */
@TypeChecked
final class JiraProjectRead implements InvocationHandler {
    private final Deque<Step> pending = new ArrayDeque<Step>()
    private final List<String> unexpected = new ArrayList<String>()

    private static final class Step {
        final String method
        final Closure<Boolean> matches
        final Object result

        Step(String method, Closure<Boolean> matches, Object result) {
            this.method = method
            this.matches = matches
            this.result = result
        }
    }

    <T> T proxy(Class<T> api) {
        return api.cast(Proxy.newProxyInstance(api.classLoader, [api] as Class[], this))
    }

    void expect(String method, List<?> arguments, Object result) {
        expectMatching(method, { List<?> actual -> arguments == actual }, result)
    }

    void expectMatching(String method, Closure<Boolean> matches, Object result) {
        pending.addLast(new Step(method, matches, result))
    }

    @Override
    Object invoke(Object ignored, Method method, Object[] args) {
        String operation = method.declaringClass.simpleName + '.' + method.name
        List<?> actual = args == null ? Collections.emptyList() : Arrays.asList(args)
        Step next = pending.peekFirst()
        if (next == null || next.method != operation || !next.matches.call(actual)) {
            String observed = operation + actual.collect { Object arg -> arg instanceof Class ? ((Class) arg).getName() : arg?.getClass()?.getSimpleName() }
            String mismatch = "Unexpected Jira call: ${observed}; expected ${next?.method}".toString()
            unexpected.add(mismatch)
            throw new AssertionError((Object) mismatch)
        }
        pending.removeFirst()
        if (next.result instanceof Throwable) throw (Throwable) next.result
        if ((operation == 'Request.execute' || operation == 'PluginSettings.get') && next.result instanceof Closure) {
            return ((Closure) next.result).call()
        }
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
final class JiraProjectExport {
    private static final String TARGET = ExportWire.TARGET
    private static final String SPACE = 'DOC'
    private static final String CONTENT = '/rest/api/content'
    private static final String SPACES = '/rest/api/space?status=current&limit=200&start='
    private static final String CHILDREN = CONTENT + '/20/child/page?limit=25&start='
    private static final String LOOKUP = CONTENT + '?type=page&spaceKey=DOC&title='
    private static final String DETAIL_LOOKUP = LOOKUP + 'Project+export&expand=body.storage,version,ancestors&limit=2'
    private static final String PARENT_LOOKUP = LOOKUP + 'Team+overview&limit=2'
    private static final String PARENT = CONTENT + '/20?expand=space'
    private static final String DETAIL_VERIFY = CONTENT + '/21?expand=version,ancestors'
    private static final String ORIGINAL = '<p>Keep the introduction &amp; notes.</p>'

    static void run(RestFixture rest, CustomEndpointDelegate script) {
        linkWhenMetadataIsMissing(script)
        assertSearchRequiresMeasuredSpace(rest, script)
        assertChildListingIsBounded(rest, script)
        links(rest, script)
        assertPrimaryPrecedesAlphabeticOrder(rest, script)
        assertUnreadableLinkDoesNotPreventVerifiedTarget(rest, script)
        spaces(rest, script)
        pages(rest, script)
        String storage = detailWrites(rest, script)
        writeRefusals(rest, script)
        assertDetailParentAndVersionBoundaries(rest, script, storage)
        rebuild(rest, script, storage)
        minimal(rest, script)
        minimalParentSearch(rest, script)
        minimalParentRefusals(rest, script)
        minimalTypedParent(rest, script)
    }

    private static void assertSearchRequiresMeasuredSpace(RestFixture rest, CustomEndpointDelegate script) {
        // Direct helper calls can receive an omitted space. The remote factory must be untouched.
        ExportWire wire = new ExportWire(rest, script)
        Map result = (Map) script.invokeMethod('confluenceSearchPages', [wire.factory, null, 'Team'] as Object[])
        assert result.get('ok') == false && result.get('pages') == [] && result.get('truncated') == false
        assert result.get('error') == 'The space key "null" cannot be searched in: it is empty.'
    }

    private static void linkWhenMetadataIsMissing(CustomEndpointDelegate script) {
        // Optional links are omitted when a page ID or target URL was not measured.
        ApplicationLink connected = ExportWire.link(TARGET, 'Documentation', null)
        for (List<Object> args : [[null, '21'], [connected, null], [connected, ' ']]) {
            assert script.invokeMethod('confluencePageUrl', args.toArray()) == null
        }
        ApplicationLink unavailable = ExportWire.link(TARGET, 'Disconnected', null, false, null,
            new IllegalStateException('RPC URL unavailable'))
        assert script.invokeMethod('confluencePageUrl', [unavailable, '21'] as Object[]) == null
        ApplicationLink missing = ExportWire.link(TARGET, 'Incomplete', null, false, null, null)
        assert script.invokeMethod('confluencePageUrl', [missing, '21'] as Object[]) == null
        ApplicationLink rpcOnly = ExportWire.link(TARGET, 'Display URL unavailable', null, false,
            new IllegalStateException('Display URL unavailable'), URI.create('https://rpc.example.invalid/confluence/'))
        assert script.invokeMethod('confluencePageUrl', [rpcOnly, '21'] as Object[]) ==
            'https://rpc.example.invalid/confluence/pages/viewpage.action?pageId=21'
        assert script.invokeMethod('confluencePageUrl', [connected, '21'] as Object[]) ==
            'https://docs.example.invalid/wiki/pages/viewpage.action?pageId=21'
    }

    private static void assertChildListingIsBounded(RestFixture rest, CustomEndpointDelegate script) {
        ExportWire wire = new ExportWire(rest, script)
        for (int offset = 0; offset < 20; offset++) {
            wire.get(CHILDREN + offset, [results: [[id: '21', title: 'Stable child']], _links: [next: '/next']])
        }
        Map result = wire.listChildren('20')
        assert result.get('ok') == true && result.get('truncated') == true
        assert result.get('children') == [[id: '21', title: 'Stable child']]
        wire = new ExportWire(rest, script)
        wire.get(CHILDREN + '0', [results: [], _links: [next: '/stale-next']])
        result = wire.listChildren('20')
        assert result.get('ok') == true && result.get('truncated') == false && result.get('children') == []
        Map refused = (Map) script.invokeMethod('confluenceCall', [null, MethodType.GET, CHILDREN + '0', null] as Object[])
        assert refused.get('ok') == false && refused.get('json') == null
        assert refused.get('error').toString().contains('did not hand out an authenticated request factory')
    }

    private static void minimalParentSearch(RestFixture rest, CustomEndpointDelegate script) {
        Map input = stage('pages', [spaceKey: SPACE, query: 'Team'])
        String path = CONTENT + '/search?limit=25&cql=' +
            URLEncoder.encode('type=page and space="DOC" and title~"Team*"', 'UTF-8')
        ExportWire wire = new ExportWire(rest, script)
        wire.target()
        wire.get(path, [results: [[title: 'No page ID'], [id: '22'], [id: '20', title: 'Team overview']]])
        Map reply = wire.send(input)
        assert reply.get('pages') == [[id: '20', title: 'Team overview']] && reply.get('truncated') == false

        wire = new ExportWire(rest, script)
        wire.target()
        List<Map> full = (1..25).collect { int id -> (Map) [id: id.toString(), title: String.format(Locale.ROOT, 'Team %02d', id)] }
        wire.get(path, [results: full.reverse()])
        reply = wire.send(input)
        assert reply.get('pages') == full && reply.get('truncated') == true
    }

    private static void minimalParentRefusals(RestFixture rest, CustomEndpointDelegate script) {
        List<Map> pages = [[statusCode: 404, message: 'Deleted'], [type: 'page', title: 'No identity'],
            [id: '20', title: 'No space expansion'], page('20', 'Other overview', 1, ORIGINAL, 'OTHER')]
        List<String> messages = ['could not be read', 'There is no Confluence page', 'location cannot be confirmed', 'not in "DOC"']
        for (int index = 0; index < pages.size(); index++) {
            ExportWire wire = new ExportWire(rest, script)
            wire.target()
            wire.get(PARENT, pages[index])
            refused(wire.send(stage('minimal', [spaceKey: SPACE, parentPageId: '20', keys: ['DEV']]), 400), 'minimal', messages[index])
        }
    }

    private static void minimalTypedParent(RestFixture rest, CustomEndpointDelegate script) {
        Map input = stage('minimal', [spaceKey: SPACE, parentTitle: 'Team overview', keys: ['DEV']])
        List<Map> lookupReplies = [[statusCode: 503, message: 'Title index offline'],
            [results: [[type: 'page', title: 'Team overview']]], [results: []], [results: []]]
        List<String> errors = ['nothing was created', 'gave no id', 'cannot create here', 'returned no page id']
        for (int index = 0; index < lookupReplies.size(); index++) {
            ExportWire wire = new ExportWire(rest, script)
            wire.target()
            minimalDeliveryProject(wire.jira)
            wire.get(PARENT_LOOKUP, lookupReplies[index])
            if (index >= 2) {
                expectMinimalParentCreate(wire, index == 2 ? [statusCode: 403, message: 'cannot create here'] : [type: 'page'])
            }
            refused(wire.send(input, 500), 'parent', errors[index])
        }

        for (boolean created : [false, true]) {
            ExportWire wire = new ExportWire(rest, script)
            wire.target()
            Project project = minimalDeliveryProject(wire.jira)
            wire.get(PARENT_LOOKUP, [results: created ? [] : [[id: '20', title: 'Team overview']]])
            if (created) expectMinimalParentCreate(wire, [id: '20', type: 'page'])
            wire.jira.expect('ProjectManager.getProjectObjects', [], [project])
            // The active list is valid; an outage on the archived list cannot prove that an old project is gone.
            wire.jira.expect('ProjectManager.getArchivedProjects', [], created ? [] : new IllegalStateException('Archive index offline'))
            if (created) {
                wire.jira.expect('Project.getKey', [], 'DEV')
                wire.jira.expect('Project.getKey', [], 'DEV')
            }
            wire.jira.expect('Worker.getComponent', [ApplicationProperties], wire.jira.proxy(ApplicationProperties))
            wire.jira.expect('ApplicationProperties.getJiraBaseUrl', [], 'https://jira.example.invalid/jira')
            if (created) {
                wire.get(overview('20'), page('20', 'Team overview'))
                Map<String, String> saved = [:]
                expectOverviewSave(wire, saved, 'Development &amp; Delivery')
                Map reply = wire.send(input)
                assert reply.get('parentAction') == 'created' && reply.get('written') == true
                assert reply.get('parentPageId') == '20' && reply.get('keys') == ['DEV']
                assert reply.get('warnings') == []
                minimalArchiveIncompleteInventory(rest, script, saved.get('overview'))
                minimalArchiveReadback(rest, script, saved.get('overview'))
            } else {
                wire.get(overview('20'), [statusCode: 503, message: 'Storage offline'])
                Map reply = wire.send(input)
                assert reply.get('parentAction') == 'found' && reply.get('written') == false
                assert reply.get('ok') == false && reply.get('error').toString().contains('Storage offline')
                assert reply.get('warnings') == ['The project list could not be read completely, so no row was marked as no longer existing.']
            }
        }
    }

    private static void minimalArchiveReadback(RestFixture rest, CustomEndpointDelegate script, String previous) {
        Map input = stage('minimal', [spaceKey: SPACE, parentPageId: '20', keys: ['NEXT']])
        for (String inventory : ['archived', 'removed', 'unavailable']) {
            boolean archived = inventory == 'archived'
            boolean unavailable = inventory == 'unavailable'
            ExportWire wire = new ExportWire(rest, script)
            wire.target()
            wire.get(PARENT, page('20', 'Team overview'))
            Project active = minimalDeliveryProject(wire.jira, 'NEXT', 'Next release')
            Project retired = wire.jira.proxy(Project)
            wire.jira.expect('ProjectManager.getProjectObjects', [], [active])
            wire.jira.expect('ProjectManager.getArchivedProjects', [], unavailable ?
                new IllegalStateException('Archive catalogue unavailable') : archived ? [retired] : [])
            if (!unavailable) {
                wire.jira.expect('Project.getKey', [], 'NEXT')
                wire.jira.expect('Project.getKey', [], 'NEXT')
            }
            if (archived) {
                wire.jira.expect('Project.getKey', [], 'DEV')
                wire.jira.expect('Project.getKey', [], 'DEV')
            }
            wire.jira.expect('Worker.getComponent', [ApplicationProperties], wire.jira.proxy(ApplicationProperties))
            wire.jira.expect('ApplicationProperties.getJiraBaseUrl', [], unavailable ?
                new IllegalStateException('Base URL unavailable') : 'https://jira.example.invalid/jira')
            wire.get(overview('20'), page('20', 'Team overview', 2, previous))
            Map<String, String> saved = [:]
            wire.put(CONTENT + '/20', { Map body ->
                assert body.get('version') == [number: 3, minorEdit: true]
                String storage = storageOf(body)
                assert storage.contains('Development &amp; Delivery') && storage.contains('Next release')
                assert storage.contains('NO LONGER EXISTS') == (inventory == 'removed')
                assert storage.contains(unavailable ? 'NEXT</td>' : '/projects/NEXT/issues">NEXT</a>')
                assert storage.contains('/projects/NEXT/issues') == !unavailable
                saved.put('overview', storage)
            }, [id: '20'])
            wire.readBack(overview('20'), { -> JsonOutput.toJson(page('20', 'Team overview', 3, saved.get('overview'))) })
            Map reply = wire.send(input)
            assert reply.get('written') == true && reply.get('keys') == ['NEXT']
            assert reply.get('warnings') == (unavailable ?
                ['The project list could not be read completely, so no row was marked as no longer existing.'] : [])
        }
    }

    private static void minimalArchiveIncompleteInventory(RestFixture rest, CustomEndpointDelegate script, String previous) {
        ExportWire wire = new ExportWire(rest, script)
        wire.target()
        wire.get(PARENT, page('20', 'Team overview'))
        Project active = minimalDeliveryProject(wire.jira, 'NEXT', 'Next release')
        Project missingKey = wire.jira.proxy(Project)
        Project archived = wire.jira.proxy(Project)
        wire.jira.expect('ProjectManager.getProjectObjects', [], [missingKey, active])
        wire.jira.expect('ProjectManager.getArchivedProjects', [], [missingKey, archived])
        // An incomplete persisted record does not hide the healthy active and archived records.
        wire.jira.expect('Project.getKey', [], null)
        wire.jira.expect('Project.getKey', [], 'NEXT')
        wire.jira.expect('Project.getKey', [], 'NEXT')
        wire.jira.expect('Project.getKey', [], null)
        wire.jira.expect('Project.getKey', [], 'DEV')
        wire.jira.expect('Project.getKey', [], 'DEV')
        wire.jira.expect('Worker.getComponent', [ApplicationProperties], wire.jira.proxy(ApplicationProperties))
        wire.jira.expect('ApplicationProperties.getJiraBaseUrl', [], 'https://jira.example.invalid/jira')
        wire.get(overview('20'), page('20', 'Team overview', 2, previous))
        Map<String, String> saved = [:]
        wire.put(CONTENT + '/20', { Map body ->
            assert body.get('version') == [number: 3, minorEdit: true]
            String storage = storageOf(body)
            assert storage.contains('Development &amp; Delivery') && storage.contains('Next release')
            assert !storage.contains('NO LONGER EXISTS')
            saved.put('overview', storage)
        }, [id: '20'])
        wire.readBack(overview('20'), { -> JsonOutput.toJson(page('20', 'Team overview', 3, saved.get('overview'))) })
        Map reply = wire.send(stage('minimal', [spaceKey: SPACE, parentPageId: '20', keys: ['NEXT']]))
        assert reply.get('written') == true && reply.get('keys') == ['NEXT'] && reply.get('warnings') == []
    }

    private static Project minimalDeliveryProject(JiraProjectRead jira, String key = 'DEV', String name = 'Development & Delivery') {
        minimalJira(jira)
        Project project = jira.proxy(Project)
        jira.expect('ProjectManager.getProjectObjByKeyIgnoreCase', [key], project)
        jira.expect('Project.getKey', [], key)
        jira.expect('Project.getName', [], name)
        jira.expect('Project.getProjectLead', [], null)
        jira.expect('Project.getProjectCategoryObject', [], null)
        jira.expect('Project.getKey', [], key)
        return project
    }

    private static void expectMinimalParentCreate(ExportWire wire, Map response) {
        wire.post(CONTENT, { Map body ->
            assert body.get('type') == 'page' && body.get('title') == 'Team overview'
            assert body.get('space') == [key: SPACE] && !body.containsKey('ancestors')
            assert !storageOf(body).isEmpty()
        }, response)
    }

    private static Map stage(String action, Map fields = [:]) {
        return [action: action, applicationLinkId: TARGET] + fields
    }

    private static void refused(Map reply, String stage, String error) {
        assert reply.get('ok') == false && reply.get('written') == false
        assert reply.get('stage') == stage
        assert reply.get('error').toString().contains(error): reply
    }

    private static void links(RestFixture rest, CustomEndpointDelegate script) {
        ExportWire wire = new ExportWire(rest, script)
        ApplicationLink primary = ExportWire.link(TARGET, 'Zulu', wire.factory, true)
        ApplicationLink alpha = ExportWire.link(ExportWire.OTHER, 'Alpha', null,
            false, ExportWire.DISPLAY, ExportWire.DISPLAY, new ConfluenceApplicationTypeImpl())
        ApplicationLink fallback = ExportWire.link('11000000-0000-4000-8000-000000000003',
            new IllegalStateException('name unreadable'), null, false, new IllegalStateException('URL unreadable'))
        ApplicationLink unrelated = ExportWire.link('11000000-0000-4000-8000-000000000004', 'Other product', null,
            false, ExportWire.DISPLAY, ExportWire.DISPLAY, new FixtureJiraType())
        wire.untyped([fallback, unrelated, alpha, primary], new IllegalStateException('primary not indexed'))
        Map reply = wire.send(stage('links'))
        assert reply.get('ok') == true && reply.get('typedLookup') == false
        List<Map> rows = (List<Map>) reply.get('links')
        assert rows.collect { Map row -> row.get('name') } == ['Zulu', 'Alpha', 'Confluence']
        assert rows[1].get('id') == ExportWire.OTHER
        assert rows.collect { Map row -> row.get('primary') } == [true, false, false]
        assert rows.first().get('displayUrl') == ExportWire.DISPLAY.toString()
        assert rows.last().get('displayUrl') == null

        wire = new ExportWire(rest, script)
        primary = ExportWire.link(TARGET, 'Zulu', wire.factory, true)
        ApplicationLink unknownPrimary = ExportWire.link(ExportWire.OTHER, 'Alpha', null,
            new IllegalStateException('primary state unavailable'))
        wire.untyped([unknownPrimary, primary])
        rows = (List<Map>) wire.send(stage('links')).get('links')
        assert rows.collect { Map row -> row.get('name') } == ['Zulu', 'Alpha']
        assert rows.collect { Map row -> row.get('primary') } == [true, false]

        wire = new ExportWire(rest, script)
        wire.untyped(Collections.emptyList())
        refused(wire.send(stage('links'), 500), 'link', 'Seen: 0 application link(s), type(s): none')
        wire = new ExportWire(rest, script)
        wire.untyped([ExportWire.link(new IllegalStateException('identity is not available'), 'Disconnected', null)])
        refused(wire.send(stage('links'), 500), 'link', 'no readable id')
        wire = new ExportWire(rest, script)
        wire.untyped([ExportWire.link(TARGET, ' ', wire.factory, false, null),
            ExportWire.link(ExportWire.OTHER, 'Archive', null)])
        reply = wire.send(stage('links'))
        rows = (List<Map>) reply.get('links')
        assert rows.collect { Map row -> row.get('name') } == ['Archive', 'Confluence']
        assert rows.every { Map row -> row.get('primary') == false }
        assert rows.last().get('displayUrl') == null
        // An older application link can have a valid id with no stored name.
        wire = new ExportWire(rest, script)
        wire.untyped([ExportWire.link(TARGET, null, wire.factory)])
        rows = (List<Map>) wire.send(stage('links')).get('links')
        assert rows.collect { Map row -> row.get('id') } == [TARGET]
        assert rows.collect { Map row -> row.get('name') } == ['Confluence']
        wire = new ExportWire(rest, script)
        wire.brokenListing()
        refused(wire.send(stage('links'), 500), 'link', 'could not be listed')
        for (Object failure : [null, new IllegalStateException('locator unavailable')]) {
            wire = new ExportWire(rest, script)
            wire.serviceResult = failure
            refused(wire.send(stage('links'), 500), 'link', failure == null ? 'not available' : 'could not be read')
        }
        for (String id : ['', ExportWire.OTHER]) {
            wire = new ExportWire(rest, script)
            wire.target()
            refused(wire.send(stage('spaces', [applicationLinkId: id]), 500), 'link',
                id.isEmpty() ? 'No target Confluence' : 'not among this instance')
        }
        for (Object failure : [null, new IllegalStateException('factory offline')]) {
            wire = new ExportWire(rest, script)
            ApplicationLink unavailable = ExportWire.link(TARGET, 'Documentation', failure)
            wire.untyped([unavailable])
            refused(wire.send(stage('spaces'), 500), 'link', 'did not hand out an authenticated request factory')
        }
    }

    private static void assertPrimaryPrecedesAlphabeticOrder(RestFixture rest, CustomEndpointDelegate script) {
        ExportWire wire = new ExportWire(rest, script)
        ApplicationLink primary = ExportWire.link(TARGET, 'Zulu', wire.factory, true)
        ApplicationLink archive = ExportWire.link(ExportWire.OTHER, 'Alpha archive', null)
        wire.untyped([primary, archive])
        Map reply = wire.send(stage('links'))
        List<Map> rows = (List<Map>) reply.get('links')
        assert rows.collect { Map row -> row.get('id') } == [TARGET, ExportWire.OTHER]
        assert rows.collect { Map row -> row.get('primary') } == [true, false]
    }

    private static void spaces(RestFixture rest, CustomEndpointDelegate script) {
        ExportWire wire = new ExportWire(rest, script)
        wire.target()
        wire.get(SPACES + '0', [results: [[key: 'ZZ', name: 'Zulu'], [key: 'AB', name: 'Same']], _links: [next: '/next']])
        wire.get(SPACES + '2', [results: [[key: 'AB', name: 'duplicate'], [key: 'AA', name: 'same'], [key: 'BA']]])
        Map result = wire.send(stage('spaces'))
        assert result.get('spaces') == [[key: 'BA', name: 'BA'], [key: 'AA', name: 'same'],
            [key: 'AB', name: 'Same'], [key: 'ZZ', name: 'Zulu']]
        assert result.get('truncated') == false

        wire = new ExportWire(rest, script)
        wire.target()
        for (int i = 0; i < 20; i++) {
            wire.get(SPACES + i, [results: [[key: 'DOC' + i]], _links: [next: '/next']])
        }
        result = wire.send(stage('spaces'))
        assert result.get('truncated') == true && ((List) result.get('spaces')).size() == 20

        wire = new ExportWire(rest, script)
        wire.target()
        wire.get(SPACES + '0', [results: []])
        refused(wire.send(stage('spaces'), 500), 'spaces', 'returned no space this user may see')

        wire = new ExportWire(rest, script)
        wire.target()
        wire.get(SPACES + '0', [results: [[name: 'Missing key'], [key: SPACE, name: 'Documentation']], _links: [next: '/next']])
        wire.get(SPACES + '2', [results: [], _links: [next: '/stale-next']])
        result = wire.send(stage('spaces'))
        assert result.get('spaces') == [[key: SPACE, name: 'Documentation']] && result.get('truncated') == false

        List<Object> responses = [null, ' ', '<html>not JSON</html>', [], [statusCode: 403, message: 'Denied'],
            new ResponseException('HTTP 401'), new ResponseException('offline')]
        List<String> errors = ['empty response', 'empty response', 'not JSON', 'not an object', 'HTTP 403: Denied',
            'check that this user exists', 'offline']
        for (int i = 0; i < responses.size(); i++) {
            wire = new ExportWire(rest, script)
            wire.target()
            wire.get(SPACES + '0', responses.get(i))
            refused(wire.send(stage('spaces'), 500), 'spaces', errors.get(i))
        }
        wire = new ExportWire(rest, script)
        wire.target()
        wire.requireCredentials(SPACES + '0')
        refused(wire.send(stage('spaces'), 500), 'spaces', 'has not authorised')
    }

    private static void assertUnreadableLinkDoesNotPreventVerifiedTarget(RestFixture rest, CustomEndpointDelegate script) {
        ExportWire wire = new ExportWire(rest, script)
        ApplicationLink unindexed = ExportWire.link(new IllegalStateException('link id unavailable'), 'Archive', null)
        ApplicationLink verified = ExportWire.link(TARGET, 'Documentation', wire.factory)
        wire.untyped([unindexed, verified])
        wire.get(SPACES + '0', [results: [[key: SPACE, name: 'Documentation']]])
        Map reply = wire.send(stage('spaces'))
        assert reply.get('ok') == true
        assert reply.get('spaces') == [[key: SPACE, name: 'Documentation']]
    }

    private static void pages(RestFixture rest, CustomEndpointDelegate script) {
        for (Map input : [[query: 'road', message: 'No space'], [spaceKey: SPACE, query: 'r', message: 'Type at least'],
                         [spaceKey: 'BAD KEY', query: 'road', message: 'cannot be searched'],
                         [spaceKey: SPACE, query: '*?~', message: 'nothing that can be searched']]) {
            ExportWire wire = new ExportWire(rest, script)
            wire.target()
            int status = !input.containsKey('spaceKey') || input.get('query') == 'r' ? 400 : 500
            refused(wire.send(stage('pages', input), status), 'pages', (String) input.get('message'))
        }
        String search = CONTENT + '/search?limit=25&cql=' +
            URLEncoder.encode('type=page and space="~team" and title~"road*"', 'UTF-8')
        ExportWire wire = new ExportWire(rest, script)
        wire.target()
        wire.get(search, [results: [[id: '31', title: 'Roadmap Z'], [id: '21', title: 'Roadmap A']], _links: [next: '/next']])
        Map reply = wire.send(stage('pages', [spaceKey: '~team', query: 'road']))
        assert reply.get('pages') == [[id: '21', title: 'Roadmap A'], [id: '31', title: 'Roadmap Z']]
        assert reply.get('truncated') == true && reply.get('spaceKey') == '~team'
        wire = new ExportWire(rest, script)
        wire.target()
        wire.get(search, [statusCode: 503, message: 'index unavailable'])
        refused(wire.send(stage('pages', [spaceKey: '~team', query: 'road']), 500), 'pages', 'index unavailable')
    }

    private static Map detail(Map options = [:]) {
        return [applicationLinkId: TARGET, spaceKey: SPACE, title: 'Project export', project: [key: 'DEV', name: 'Delivery'],
            sections: [[kind: 'projectDetails', label: 'Details', children: [[kind: 'projectField', label: 'Status', value: 'Current']]]]] + options
    }

    private static Map page(String id, String title, int version = 1, String storage = ORIGINAL, String space = SPACE) {
        return [id: id, type: 'page', title: title, space: [key: space], version: [number: version],
            body: [storage: [value: storage, representation: 'storage']]]
    }

    private static String overview(String id) {
        return CONTENT + '/' + id + '?expand=body.storage,version,space'
    }

    private static void assertDetailBody(Map body) {
        assert body.get('type') == 'page' && body.get('title') == 'Project export' && body.get('space') == [key: SPACE]
        Map storage = (Map) ((Map) body.get('body')).get('storage')
        assert storage.get('representation') == 'storage'
        assert storage.get('value').toString().contains('Current')
    }

    private static String detailWrites(RestFixture rest, CustomEndpointDelegate script) {
        ExportWire wire = new ExportWire(rest, script)
        wire.target()
        wire.get(DETAIL_LOOKUP, [results: []])
        wire.get(PARENT_LOOKUP, [results: []])
        wire.post(CONTENT, { Map body ->
            assert body.get('type') == 'page' && body.get('title') == 'Team overview'
            assert body.get('space') == [key: SPACE] && !body.containsKey('ancestors')
            assert ((Map) body.get('body')).containsKey('storage')
        }, [id: '20'])
        Map<String, String> saved = [:]
        wire.post(CONTENT, { Map body ->
            assertDetailBody(body)
            assert body.get('ancestors') == [[id: '20']] && !body.containsKey('version')
            saved.put('detail', storageOf(body))
        }, [id: '21'])
        wire.get(DETAIL_VERIFY, [id: '21', ancestors: [[id: '20']], version: [number: 1]])
        wire.get(overview('20'), page('20', 'Team overview'))
        expectOverviewSave(wire, saved, 'Project export')
        expectMissingLog(wire)
        Map result = wire.send(detail([parentTitle: 'Team overview']))
        assert result.get('ok') == true && result.get('written') == true && result.get('action') == 'created'
        assert result.get('pageId') == '21' && result.get('pageVersion') == 1 && result.get('parentAction') == 'created'
        assert result.get('parentApplied') == 'true'
        assert result.get('parentPageUrl') == 'https://docs.example.invalid/wiki/pages/viewpage.action?pageId=20'
        assert ((Map) result.get('overview')).get('state') == 'updated'
        assert ((Map) result.get('exportLog')).get('state') == 'failed'

        wire = new ExportWire(rest, script)
        wire.untyped([ExportWire.link(TARGET, 'Documentation', wire.factory, true, null)])
        wire.get(PARENT, page('20', 'Team overview'))
        wire.get(DETAIL_LOOKUP, [results: [page('21', 'Project export', 6, saved.get('detail')) + [ancestors: [[id: '99']]]]])
        wire.put(CONTENT + '/21', { Map body ->
            assertDetailBody(body)
            assert body.get('id') == '21' && ((Map) body.get('version')).get('number') == 7
            assert body.get('ancestors') == [[id: '20']]
        }, [statusCode: 400, message: 'Cannot move'])
        wire.put(CONTENT + '/21', { Map body ->
            assertDetailBody(body)
            assert body.get('id') == '21' && ((Map) body.get('version')).get('number') == 7
            assert !body.containsKey('ancestors')
        }, [id: '21'])
        wire.get(DETAIL_VERIFY, [statusCode: 503, message: 'readback unavailable'])
        wire.get(overview('20'), [statusCode: 403, message: 'cannot read overview'])
        expectMissingLog(wire)
        result = wire.send(detail([parentPageId: '20']))
        assert result.get('written') == true && result.get('action') == 'updated' && result.get('parentAction') == 'found'
        assert result.get('pageVersion') == null
        assert result.get('parentApplied') == 'unknown' && result.get('parentAppliedReason').toString().contains('Cannot move')
        assert result.get('pageUrl') == 'https://docs.example.invalid/wiki/pages/viewpage.action?pageId=21'
        assert ((List) result.get('warnings')).any { Object warning -> warning.toString().contains('version number') }
        assert ((Map) result.get('overview')).get('state') == 'failed'
        assertExportLogWrites(rest, script)
        assertRepeatDetailWrite(rest, script, saved.get('detail'))
        return saved.get('detail')
    }

    private static void assertRepeatDetailWrite(RestFixture rest, CustomEndpointDelegate script, String existingStorage) {
        for (boolean alreadyFiled : [true, false]) {
            ExportWire wire = new ExportWire(rest, script)
            wire.target()
            String priorParent = alreadyFiled ? '20' : '19'
            wire.get(DETAIL_LOOKUP, [results: [page('21', 'Project export', 6, existingStorage) + [ancestors: [[id: priorParent]]]]])
            wire.get(PARENT_LOOKUP, [results: [[id: '20', title: 'Team overview']]])
            wire.put(CONTENT + '/21', { Map body ->
                assertDetailBody(body)
                assert ((Map) body.get('version')).get('number') == 7
                if (alreadyFiled) assert !body.containsKey('ancestors')
                else assert body.get('ancestors') == [[id: '20']]
            }, [id: '21'])
            wire.get(DETAIL_VERIFY, [id: '21', ancestors: [[id: '20']], version: [number: 7]])
            wire.get(overview('20'), [statusCode: 503, message: 'cannot read overview'])
            expectMissingLog(wire)
            Map reply = wire.send(detail([parentTitle: 'Team overview']))
            assert reply.get('written') == true && reply.get('action') == 'updated' && reply.get('parentAction') == 'found'
            assert reply.get('pageVersion') == 7 && reply.get('parentApplied') == 'true'
            assert ((Map) reply.get('overview')).get('state') == 'failed'
        }
    }

    private static void assertExportLogWrites(RestFixture rest, CustomEndpointDelegate script) {
        for (String scenario : ['actor', 'no actor', 'identity unavailable']) {
            ExportWire wire = new ExportWire(rest, script)
            wire.target()
            wire.get(DETAIL_LOOKUP, [results: []])
            wire.post(CONTENT, { Map body -> assertDetailBody(body) }, [id: '21', version: [number: 3]])
            wire.get(DETAIL_VERIFY, [statusCode: 503, message: 'readback unavailable'])
            wire.jira.expect('Worker.getOSGiComponentInstanceOfType', [PluginSettingsFactory], wire.jira.proxy(PluginSettingsFactory))
            wire.jira.expect('PluginSettingsFactory.createGlobalSettings', [], wire.jira.proxy(PluginSettings))
            wire.jira.expect('Worker.getComponent', [JiraAuthenticationContext], wire.jira.proxy(JiraAuthenticationContext))
            Object user = scenario == 'actor' ? wire.jira.proxy(ApplicationUser) :
                scenario == 'no actor' ? null : new IllegalStateException('identity unavailable')
            wire.jira.expect('JiraAuthenticationContext.getLoggedInUser', [], user)
            if (scenario == 'actor') wire.jira.expect('ApplicationUser.getName', [], 'publisher')
            if (scenario != 'identity unavailable') {
                List<String> persisted = []
                wire.jira.expectMatching('PluginSettings.put', { List<?> args ->
                    assert args.size() == 2 && args.first() == 'cfcon.cfgexport.jira.DEV'
                    Map entry = (Map) new JsonSlurper().parseText(args.last().toString())
                    assert entry.get('key') == 'DEV' && entry.get('pageId') == '21' && entry.get('spaceKey') == SPACE
                    assert entry.get('title') == 'Project export' && entry.get('target') == 'Documentation'
                    assert entry.get('by') == (scenario == 'actor' ? 'publisher' : null)
                    persisted.add(args.last().toString())
                    return true
                }, null)
                wire.jira.expect('PluginSettings.get', ['cfcon.cfgexport.jira.DEV'], { -> persisted.first() })
            }
            Map reply = wire.send(detail())
            assert reply.get('written') == true && reply.get('pageId') == '21' && reply.get('pageVersion') == 3
            assert reply.get('parentPageUrl') == null
            Map log = (Map) reply.get('exportLog')
            if (scenario == 'identity unavailable') {
                assert log == [state: 'failed', reason: 'The export log could not be written: IllegalStateException']
            } else {
                assert log.get('state') == 'recorded': log
            }
        }
    }

    private static void expectMissingLog(ExportWire wire) {
        wire.jira.expect('Worker.getOSGiComponentInstanceOfType', [PluginSettingsFactory], null)
        wire.jira.expect('Worker.getComponent', [PluginSettingsFactory], null)
    }

    private static String storageOf(Map body) {
        return ((Map) ((Map) body.get('body')).get('storage')).get('value').toString()
    }

    private static void expectOverviewSave(ExportWire wire, Map<String, String> saved, String writtenTitle) {
        wire.put(CONTENT + '/20', { Map body ->
            assert body.get('id') == '20' && body.get('title') == 'Team overview'
            assert body.get('version') == [number: 2, minorEdit: true] && !body.containsKey('ancestors')
            String storage = storageOf(body)
            assert storage.startsWith(ORIGINAL) && storage.contains(writtenTitle)
            saved.put('overview', storage)
        }, [id: '20'])
        // Snapshot at execute time: the expected readback is the actual saved storage.
        wire.readBack(overview('20'), { -> JsonOutput.toJson(page('20', 'Team overview', 2, saved.get('overview'))) })
    }

    private static void writeRefusals(RestFixture rest, CustomEndpointDelegate script) {
        for (Map input : [[spaceKey: '', message: 'No space'], [spaceKey: 'BAD KEY', message: 'cannot be used'],
                         [title: '', message: 'No page title'], [parentPageId: '20', parentTitle: 'Both', message: 'Exactly one'],
                         [title: 'x'.repeat(256), message: 'exceeds'], [sections: [], message: 'no configuration sections'],
                         [project: [:], message: 'names no project']]) {
            refused(new ExportWire(rest, script).send(detail(input), 400), 'validate', (String) input.get('message'))
        }
        List<Map> blocked = [[statusCode: 503, message: 'lookup offline'], [results: [[id: '21', version: [number: 1]]]],
            [results: [page('21', 'Project export', 1, '<p>Not an export.</p>')]]]
        for (Map remote : blocked) {
            ExportWire wire = new ExportWire(rest, script)
            wire.target()
            wire.get(DETAIL_LOOKUP, remote)
            Map result = wire.send(detail([parentTitle: 'Team overview']), 409)
            assert result.get('written') == false && result.get('stage') == 'read': result
        }
        ExportWire wire = new ExportWire(rest, script)
        wire.target()
        wire.get(PARENT, page('20', 'Team overview', 1, ORIGINAL, 'OTHER'))
        refused(wire.send(detail([parentPageId: '20']), 400), 'validate', 'not in "DOC"')
        wire = new ExportWire(rest, script)
        wire.target()
        wire.get(DETAIL_LOOKUP, [results: []])
        wire.post(CONTENT, { Map body -> assertDetailBody(body) }, [statusCode: 403, message: 'Denied write'])
        refused(wire.send(detail(), 500), 'write', 'Denied write')

        for (String unavailable : ['registry', 'no link', 'wrong target', 'missing parent', 'unconfirmed write']) {
            wire = new ExportWire(rest, script)
            Map input = detail()
            String stage = 'link'
            String error
            int status = 500
            switch (unavailable) {
                case 'registry':
                    wire.brokenListing()
                    error = 'could not be listed'
                    break
                case 'no link':
                    wire.untyped(Collections.emptyList())
                    error = 'Seen: 0 application link(s)'
                    break
                case 'wrong target':
                    wire.target()
                    input.put('applicationLinkId', ExportWire.OTHER)
                    error = 'not among this instance'
                    break
                case 'missing parent':
                    wire.target()
                    input.put('parentPageId', '20')
                    wire.get(PARENT, [statusCode: 404, message: 'No such page'])
                    stage = 'validate'
                    error = 'No such page'
                    status = 400
                    break
                default:
                    wire.target()
                    wire.get(DETAIL_LOOKUP, [results: []])
                    wire.post(CONTENT, { Map body -> assertDetailBody(body) }, [type: 'page', title: 'Project export'])
                    stage = 'write'
                    error = 'returned no page ID'
            }
            Map reply = wire.send(input, status)
            refused(reply, stage, error)
            assert reply.get('written') == false
        }
    }

    private static void assertDetailParentAndVersionBoundaries(RestFixture rest, CustomEndpointDelegate script, String storage) {
        ExportWire wire = new ExportWire(rest, script)
        wire.target()
        refused(wire.send(detail([parentPageId: 'not-a-number']), 400), 'validate', 'not a number')

        wire = new ExportWire(rest, script)
        wire.target()
        wire.get(DETAIL_LOOKUP, [results: []])
        wire.get(PARENT_LOOKUP, [statusCode: 403, message: 'Cannot locate overview'])
        refused(wire.send(detail([parentTitle: 'Team overview']), 500), 'parent', 'Cannot locate overview')

        wire = new ExportWire(rest, script)
        wire.target()
        wire.get(DETAIL_LOOKUP, [results: [page('21', 'Project export', 6, storage) + [ancestors: []]]])
        wire.get(PARENT_LOOKUP, [results: [[id: '20', title: 'Team overview']]])
        wire.put(CONTENT + '/21', { Map body ->
            assertDetailBody(body)
            assert body.get('ancestors') == [[id: '20']]
            assert ((Map) body.get('version')).get('number') == 7
        }, [id: '21', version: [number: 7]])
        wire.get(DETAIL_VERIFY, [id: '21', ancestors: [[id: '20']]])
        wire.get(overview('20'), [statusCode: 503, message: 'Overview readback offline'])
        expectMissingLog(wire)
        Map reply = wire.send(detail([parentTitle: 'Team overview']))
        assert reply.get('written') == true && reply.get('action') == 'updated'
        assert reply.get('parentApplied') == 'true' && reply.get('pageVersion') == 7
        assert ((Map) reply.get('overview')).get('state') == 'failed'

        wire = new ExportWire(rest, script)
        wire.target()
        wire.get(DETAIL_LOOKUP, [results: [page('21', 'Project export', 6, storage)]])
        wire.put(CONTENT + '/21', { Map body ->
            assertDetailBody(body)
            assert !body.containsKey('ancestors')
        }, [statusCode: 409, message: 'Version changed'])
        refused(wire.send(detail(), 500), 'write', 'Version changed')
    }

    private static void rebuild(RestFixture rest, CustomEndpointDelegate script, String detailStorage) {
        ExportWire wire = new ExportWire(rest, script)
        wire.target()
        wire.get(PARENT, page('20', 'Team overview'))
        wire.get(CHILDREN + '0', [results: [[id: '21', title: 'Offline child'], [id: '22', title: 'Foreign page']], _links: [next: '/next']])
        wire.get(CHILDREN + '2', [results: [[id: '21', title: 'duplicate'], [id: '23', title: 'Project export'],
            [id: 'broken', title: 'Missing identity']]])
        wire.get(overview('21'), [statusCode: 503, message: 'read failed'])
        wire.get(overview('22'), page('22', 'Foreign page'))
        wire.get(overview('23'), page('23', 'Project export', 1, detailStorage))
        wire.get(overview('20'), page('20', 'Team overview'))
        Map<String, String> saved = [:]
        expectOverviewSave(wire, saved, 'Project export')
        Map reply = wire.send(stage('rebuild-overview', [spaceKey: SPACE, parentPageId: '20']))
        List<Map> rows = (List<Map>) reply.get('pages')
        assert rows.collect { Map row -> row.get('pageId') } == ['21', '22', '23', '']
        assert rows.collect { Map row -> row.get('result') } == ['unread', 'skipped', 'added', 'unread']
        assert reply.get('children') == 4 && reply.get('complete') == false

        wire = new ExportWire(rest, script)
        wire.target()
        wire.get(overview('20'), page('20', 'Team overview', 2, saved.get('overview')))
        reply = wire.send(stage('exported', [spaceKey: SPACE, parentPageId: '20']))
        assert reply.get('exports') == [[id: '23', title: 'Project export', space: SPACE]]
        assert reply.get('minimalKeys') == []

        for (Map response : [[statusCode: 403, message: 'denied'], [size: 0], [results: ['not a page']]]) {
            wire = new ExportWire(rest, script)
            wire.target()
            wire.get(PARENT, page('20', 'Team overview'))
            wire.get(CHILDREN + '0', response)
            refused(wire.send(stage('rebuild-overview', [spaceKey: SPACE, parentPageId: '20']), 500), 'children', 'not be listed')
        }

        for (Map input : [[spaceKey: '', parentPageId: '20', message: 'No space'],
                         [spaceKey: SPACE, parentPageId: 'abc', message: 'not a page ID']]) {
            for (String action : ['exported', 'rebuild-overview']) {
                wire = new ExportWire(rest, script)
                wire.target()
                refused(wire.send(stage(action, input), 400), action == 'exported' ? 'exported' : 'validate', (String) input.get('message'))
            }
        }
        wire = new ExportWire(rest, script)
        wire.target()
        wire.get(overview('20'), page('20', 'Team overview', 1, ORIGINAL, 'OTHER'))
        refused(wire.send(stage('exported', [spaceKey: SPACE, parentPageId: '20']), 400), 'exported', 'not in "DOC"')
        wire = new ExportWire(rest, script)
        wire.target()
        wire.get(overview('20'), [id: '20', type: 'page'])
        refused(wire.send(stage('exported', [spaceKey: SPACE, parentPageId: '20']), 500), 'exported', 'failed read')
        for (Map remote : [page('20', 'Overview') + [type: 'blogpost'], page('20', 'Overview', 1, null)]) {
            wire = new ExportWire(rest, script)
            wire.target()
            wire.get(overview('20'), remote)
            refused(wire.send(stage('exported', [spaceKey: SPACE, parentPageId: '20']), 500), 'exported', 'failed read')
        }

        wire = new ExportWire(rest, script)
        wire.target()
        wire.get(PARENT, [statusCode: 404, message: 'Overview deleted'])
        refused(wire.send(stage('rebuild-overview', [spaceKey: SPACE, parentPageId: '20']), 400), 'validate', 'Overview deleted')
        wire = new ExportWire(rest, script)
        wire.target()
        wire.get(PARENT, page('20', 'Team overview', 1, ORIGINAL, 'OTHER'))
        refused(wire.send(stage('rebuild-overview', [spaceKey: SPACE, parentPageId: '20']), 400), 'validate', 'not in "DOC"')

        wire = new ExportWire(rest, script)
        wire.target()
        wire.get(overview('20'), page('20', 'Team overview', 1, '<p>Intro only.</p>'))
        reply = wire.send(stage('exported', [spaceKey: SPACE, parentPageId: '20']))
        assert reply.get('exports') == [] && reply.get('minimalKeys') == []
        wire = new ExportWire(rest, script)
        wire.target()
        wire.get(overview('20'), page('20', 'Misidentified overview', 1, detailStorage))
        refused(wire.send(stage('exported', [spaceKey: SPACE, parentPageId: '20']), 409), 'exported', 'cannot be used as its own overview')
    }

    private static void minimal(RestFixture rest, CustomEndpointDelegate script) {
        for (Map input : [[spaceKey: '', message: 'No space'], [spaceKey: 'BAD KEY', message: 'cannot be used'],
                         [parentPageId: '', message: 'exactly one'], [keys: [], message: 'project'],
                         [parentPageId: 'abc', message: 'not a number']]) {
            ExportWire wire = new ExportWire(rest, script)
            wire.target()
            refused(wire.send(stage('minimal', [spaceKey: SPACE, parentPageId: '20', keys: ['DEV']] + input), 400),
                'minimal', (String) input.get('message'))
        }

        Map input = stage('minimal', [spaceKey: SPACE, parentPageId: '20', keys: ['DEV', 'GONE']])
        ExportWire wire = new ExportWire(rest, script)
        wire.target()
        wire.get(PARENT, page('20', 'Team overview'))
        minimalJira(wire.jira)
        Project project = wire.jira.proxy(Project)
        wire.jira.expect('ProjectManager.getProjectObjByKeyIgnoreCase', ['DEV'], project)
        wire.jira.expect('Project.getKey', [], 'DEV')
        wire.jira.expect('Project.getName', [], 'Delivery & Operations')
        wire.jira.expect('Project.getProjectLead', [], null)
        wire.jira.expect('Project.getProjectCategoryObject', [], null)
        wire.jira.expect('Project.getKey', [], 'DEV')
        wire.jira.expect('ProjectManager.getProjectObjByKeyIgnoreCase', ['GONE'], null)
        wire.jira.expect('ProjectManager.getProjectObjects', [], [project])
        wire.jira.expect('ProjectManager.getArchivedProjects', [], [])
        wire.jira.expect('Project.getKey', [], 'DEV')
        wire.jira.expect('Project.getKey', [], 'DEV')
        wire.jira.expect('Worker.getComponent', [ApplicationProperties], wire.jira.proxy(ApplicationProperties))
        wire.jira.expect('ApplicationProperties.getJiraBaseUrl', [], 'https://jira.example.invalid/jira')
        wire.get(overview('20'), page('20', 'Team overview'))
        Map<String, String> saved = [:]
        expectOverviewSave(wire, saved, 'Delivery &amp; Operations')
        Map reply = wire.send(input)
        assert reply.get('keys') == ['DEV'] && reply.get('missing') == ['GONE'] && reply.get('rows') == 1
        assert reply.get('parentAction') == 'found' && reply.get('written') == true
        assert ((Map) reply.get('table')).get('state') == 'updated'
        assert ((List) reply.get('warnings')).any { Object warning -> warning.toString().contains('Not found, so not written: GONE') }

        wire = new ExportWire(rest, script)
        wire.target()
        wire.get(overview('20'), page('20', 'Team overview', 2, saved.get('overview')))
        reply = wire.send(stage('exported', [spaceKey: SPACE, parentPageId: '20', mode: 'minimal']))
        assert reply.get('minimalKeys') == ['DEV'] && reply.get('exports') == []

        wire = new ExportWire(rest, script)
        wire.target()
        minimalJira(wire.jira)
        wire.jira.expect('ProjectManager.getProjectObjByKeyIgnoreCase', ['GONE'], null)
        refused(wire.send(stage('minimal', [spaceKey: SPACE, parentTitle: 'Team overview', keys: ['GONE']]), 404),
            'minimal', 'None of the selected projects was found: GONE')
    }

    private static void minimalJira(JiraProjectRead jira) {
        jira.expect('Worker.getComponent', [ProjectManager], jira.proxy(ProjectManager))
        jira.expect('Worker.getComponent', [ProjectRoleManager], null)
        jira.expect('Worker.getComponent', [IssueManager], null)
        jira.expect('Worker.getComponent', [SearchService], null)
        jira.expect('Worker.getComponent', [JiraAuthenticationContext], jira.proxy(JiraAuthenticationContext))
        jira.expect('JiraAuthenticationContext.getLoggedInUser', [], null)
        jira.expect('Worker.getComponent', [PluginMetadataManager], null)
        jira.expect('Worker.getComponent', [PluginAccessor], null)
    }
}

@TypeChecked
final class ProjectConfigPlatformSuite {
    private enum CustomerFormState { POPULATED, MISSING_SERVICE, MISSING_METADATA, EMPTY, OPTIONAL_FIELD }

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
        assertPostRequestBoundaries(rest, script)
        JiraProjectExport.run(rest, script)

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
        assertMinimalProject(rest, script)
        assertMinimalRepresentations(rest, script)
        assertMinimalSharedInventory(rest, script)
        assertAppOwnershipUsesLongestKey(script)
        assertMinimalLatestUpdate(rest, script)
        assertMinimalLatestUpdateUsesLegacyResults(script)
        assertMinimalAppDiagnostics(rest, script)
        assertMinimalMissingDependencies(rest, script)
        assertMinimalInventoryEdges(rest, script)
        assertMinimalAppMeasurementNotRun(script)
        assertPickerOptionalProjectMetadata(rest, script)
        assertMinimalProjectLookup(rest, script)
        assertVersionFiltering(rest, script)
        assertInventoryBoundaries(rest, script)
        assertPickerExportHistory(rest, script)
        assertMigratedReferenceResolution(rest, script)
        assertCompleteScreenMappings(script)
        assertCustomFieldInventoryBoundaries(rest, script)
        assertNamelessCustomFieldIsReported(rest, script)
        assertCustomFieldRenderingDuringMigration(script)
        assertDraftWorkflowWithoutStatuses(rest, script)
        assertWorkflowDescriptorBoundaries(rest, script)
        assertProjectMetadataReadFailures(rest, script)
        assertNotificationCatalogueFailure(script)
        assertPermissionWithoutTranslations(script)
        assertMissingFormConfiguration(script)
        assertNoAppProperties(rest, script)
        assertFullReportRepresentations(rest, script)
        assertPreviousExport(rest, script, false)
        assertPreviousExport(rest, script, true)
        assertIssueSecurity(rest, script)
        assertIssueSecurityUserGrants(rest, script)
        assertServiceDeskUnavailable(rest, script)
        String jsmApi = System.getenv('JSM_API_JAR')
        if (jsmApi) {
            // Build a file URI from the local fixture, never from a remote URL.
            URL jsmJar = URL.of(new File(jsmApi).toURI(), null)
            try (URLClassLoader jsm = new URLClassLoader([jsmJar] as URL[], loader)) {
                assertServiceDeskFailureStates(rest, script, jsm)
                assertServiceDeskOptionalReadBoundaries(rest, script, jsm)
                assertServiceDeskMissingOptionalServices(rest, script, jsm)
                assertServiceDeskPortal(rest, script, jsm, false, false, CustomerFormState.MISSING_SERVICE)
                assertServiceDeskPortal(rest, script, jsm, true)
                assertServiceDeskPortal(rest, script, jsm, true, true)
                assertServiceDeskPortal(rest, script, jsm, true, false, CustomerFormState.MISSING_METADATA)
                assertServiceDeskPortal(rest, script, jsm, true, false, CustomerFormState.EMPTY)
                assertServiceDeskPortal(rest, script, jsm, true, false, CustomerFormState.OPTIONAL_FIELD)
            }
        }
        println "ProjectConfig GET and POST platform contracts passed: ${profile}"
    }

    private static void assertPostRequestBoundaries(RestFixture rest, CustomEndpointDelegate script) {
        assert !ComponentLocator.isInitialized()
        assertPostRefused(rest, script, null, 400, 'request', 'The request body is empty.')
        assertPostRefused(rest, script, '{invalid', 400, 'request', 'The request body is not valid JSON:')
        assertPostRefused(rest, script, '[]', 400, 'request', 'The request body must be a JSON object.')
        assertPostRefused(rest, script, 'x'.repeat(4_000_001), 413, 'request', 'The export payload exceeds 4000000 characters.')
    }

    private static void assertPostRefused(RestFixture rest, CustomEndpointDelegate script, String body, int status, String stage, String message) {
        RestFixture.Reply reply = sendPost(rest, script, body)
        assert reply.status() == status
        Map payload = (Map) new JsonSlurper().parseText(reply.entity().toString())
        assert payload.get('ok') == false && payload.get('written') == false && payload.get('stage') == stage
        assert payload.get('error').toString().startsWith(message)
    }

    private static RestFixture.Reply sendPost(RestFixture rest, CustomEndpointDelegate script, String body) {
        try (AutoCloseable fixture = rest.install()) {
            Object response = script.route('projectConfig', 'POST').dispatch(rest.query(Collections.emptyMap()), body, null)
            assert rest.responseType().isInstance(response)
            RestFixture.Reply reply = rest.snapshot(response)
            assert reply.type().startsWith('application/json')
            return reply
        }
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

    private static JiraProjectRead minimalProjectFixture() {
        JiraProjectRead jira = new JiraProjectRead()
        jira.readHeader(false)
        ProjectRoleManager roles = jira.proxy(ProjectRoleManager)
        ProjectRole administrators = getters(ProjectRole, [getId: 18L, getName: 'Administrators'])
        RoleActor alpha = getters(RoleActor, [getDescriptor: 'release-leads'])
        RoleActor zulu = getters(RoleActor, [getDescriptor: 'Zulu maintainers'])
        RoleActor duplicate = getters(RoleActor, [getDescriptor: 'release-leads'])
        Set<RoleActor> actors = new LinkedHashSet<RoleActor>([zulu, alpha, duplicate])
        ApplicationUser lead = getters(ApplicationUser, [getDisplayName: 'Delivery lead'])
        Project project = getters(Project, [getId: 54L, getKey: 'DEV', getName: 'Development & Delivery',
            getProjectLead: lead, getProjectCategoryObject: null])
        jira.expect('Worker.getComponent', [ProjectRoleManager], roles)
        jira.expect('ProjectRoleManager.getProjectRole', ['Administrators'], administrators)
        jira.expect('Worker.getComponent', [IssueManager], jira.proxy(IssueManager))
        jira.expect('Worker.getComponent', [SearchService], null)
        jira.expect('Worker.getComponent', [JiraAuthenticationContext], jira.proxy(JiraAuthenticationContext))
        jira.expect('JiraAuthenticationContext.getLoggedInUser', [], lead)
        jira.expect('Worker.getComponent', [PluginMetadataManager], null)
        jira.expect('Worker.getComponent', [PluginAccessor], null)
        jira.expect('ProjectManager.getProjectObjByKeyIgnoreCase', ['dev'], project)
        jira.expect('ProjectRoleManager.getProjectRoleActors', [administrators, project], getters(ProjectRoleActors, [getRoleActors: actors]))
        jira.expect('IssueManager.getIssueCountForProject', [54L], 27L)
        return jira
    }

    private static void assertMinimalProject(RestFixture rest, CustomEndpointDelegate script) {
        RestFixture.Reply reply = send(rest, script, minimalProjectFixture(), [project: 'dev', report: 'minimal', format: 'json'])
        assert reply.status() == 200 && reply.type().startsWith('application/json')
        Map payload = (Map) new JsonSlurper().parseText(reply.entity().toString())
        assert payload.get('ok') == true && payload.get('report') == 'minimal' && payload.get('product') == 'jira'
        assert payload.get('project') == [key: 'DEV', name: 'Development & Delivery']
        assert !payload.containsKey('sections')
        Map row = (Map) payload.get('minimal')
        assert row.get('lead') == [value: 'Delivery lead']
        assert row.get('admins') == [value: ['release-leads', 'Zulu maintainers']]
        assert row.get('issues') == [value: '27']
        assert row.get('category') == [state: 'absent']
        assert row.get('lastUpdate') == [state: 'failed', note: 'SearchService is not available in this instance.']
        for (String column : ['apps', 'appFields', 'workflowExtensions']) {
            assert row.get(column) == [state: 'notMeasured', note: 'the installed apps could not be listed']
        }
    }

    private static void assertMinimalRepresentations(RestFixture rest, CustomEndpointDelegate script) {
        RestFixture.Reply csv = send(rest, script, minimalProjectFixture(), [project: 'dev', report: 'minimal', format: 'csv'])
        assert csv.status() == 200 && csv.type().startsWith('text/csv')
        List<String> lines = csv.entity().toString().readLines()
        assert lines.size() == 2
        assert lines[1].contains('Development & Delivery') && lines[1].contains('release-leads')
        assert !lines[1].contains('Development &amp; Delivery')

        RestFixture.Reply html = send(rest, script, minimalProjectFixture(), [project: 'dev', report: 'minimal'])
        assert html.status() == 200 && html.type().startsWith('text/html')
        String page = html.entity().toString()
        assert page.contains('<h1>Jira projects, minimal report</h1>')
        assert page.contains('Development &amp; Delivery') && !page.contains('Development & Delivery')
        assert page.contains('release-leads') && !page.contains('id="bulkRun"')
    }

    private static void assertMinimalSharedInventory(RestFixture rest, CustomEndpointDelegate script) {
        JiraProjectRead jira = new JiraProjectRead()
        jira.readHeader(false)
        jira.expect('Worker.getComponent', [ProjectRoleManager], null)
        jira.expect('Worker.getComponent', [IssueManager], null)
        jira.expect('Worker.getComponent', [SearchService], null)
        jira.expect('Worker.getComponent', [JiraAuthenticationContext], jira.proxy(JiraAuthenticationContext))
        jira.expect('JiraAuthenticationContext.getLoggedInUser', [], null)
        ModuleDescriptor audit = getters(ModuleDescriptor, [getModuleClass: WorkflowNoInputPluginFactory])
        expectMinimalInstalledApps(jira, minimalPlugin('com.example.audit', 'Audit Tools', [audit]))

        Project first = getters(Project, [getKey: 'ALPHA', getName: 'Alpha', getProjectLead: null, getProjectCategoryObject: null])
        Project last = getters(Project, [getKey: 'ZULU', getName: 'Zulu', getProjectLead: null, getProjectCategoryObject: null])
        jira.expect('ProjectManager.getProjectObjects', [], [last, first])
        FieldScreenLayoutItem custom = getters(FieldScreenLayoutItem, [getFieldId: 'customfield_401'])
        FieldScreenLayoutItem system = getters(FieldScreenLayoutItem, [getFieldId: 'customfield_402'])
        FieldScreenLayoutItem stale = getters(FieldScreenLayoutItem, [getFieldId: 'customfield_499'])
        FieldScreenLayoutItem summary = getters(FieldScreenLayoutItem, [getFieldId: 'summary'])
        FieldScreenTab tab = getters(FieldScreenTab, [getFieldScreenLayoutItems: [custom, system, custom, stale, summary]])
        FieldScreen screen = getters(FieldScreen, [getTabs: [tab]])
        FieldScreenScheme screens = getters(FieldScreenScheme, [getFieldScreenSchemeItems: [getters(FieldScreenSchemeItem, [getFieldScreen: screen])]])
        IssueTypeScreenScheme screenScheme = getters(IssueTypeScreenScheme, [getId: 77L,
            getEntities: [getters(IssueTypeScreenSchemeEntity, [getFieldScreenScheme: screens])]])
        IssueTypeScreenSchemeManager screenManager = jira.proxy(IssueTypeScreenSchemeManager)
        WorkflowSchemeManager workflowSchemes = jira.proxy(WorkflowSchemeManager)
        WorkflowManager workflows = jira.proxy(WorkflowManager)
        AssignableWorkflowScheme scheme = getters(AssignableWorkflowScheme,
            [getMappings: [task: 'Publish', story: 'Publish', legacy: 'Retired'], getActualDefaultWorkflow: 'Publish'])
        for (Project project : [first, last]) {
            jira.expect('Worker.getComponent', [IssueTypeScreenSchemeManager], screenManager)
            jira.expect('IssueTypeScreenSchemeManager.getIssueTypeScreenScheme', [project], screenScheme)
            if (project.is(first)) {
                jira.expect('Worker.getComponent', [CustomFieldManager], jira.proxy(CustomFieldManager))
                jira.expect('CustomFieldManager.getCustomFieldObject', ['customfield_401'], minimalField('org.example.delivery:selector'))
                jira.expect('CustomFieldManager.getCustomFieldObject', ['customfield_402'], minimalField('com.example.system:selector'))
                jira.expect('CustomFieldManager.getCustomFieldObject', ['customfield_499'], null)
            }
            jira.expect('Worker.getComponent', [WorkflowSchemeManager], workflowSchemes)
            jira.expect('WorkflowSchemeManager.getWorkflowSchemeObj', [project], scheme)
            jira.expect('Worker.getComponent', [WorkflowManager], workflows)
            if (project.is(first)) {
                jira.expect('WorkflowManager.getWorkflow', ['Publish'], minimalWorkflowInventory())
                jira.expect('WorkflowManager.getWorkflow', ['Retired'], null)
            }
        }

        RestFixture.Reply reply = send(rest, script, jira, [report: 'minimal', format: 'json'])
        assert reply.status() == 200
        Map payload = (Map) new JsonSlurper().parseText(reply.entity().toString())
        List<Map> rows = (List<Map>) payload.get('rows')
        assert rows.collect { Map row -> ((Map) row.get('project')).get('key') } == ['ALPHA', 'ZULU']
        for (Map row : rows) {
            Map minimal = (Map) row.get('minimal')
            assert minimal.get('appFields') == [value: '1']
            assert minimal.get('workflowExtensions') == [value: '4']
            assert minimal.get('apps') == [value: ['Audit Tools', 'Delivery Tools'], state: 'read', note: null]
        }
    }

    private static void assertAppOwnershipUsesLongestKey(CustomEndpointDelegate script) {
        Set<String> installed = new LinkedHashSet<String>(['org.example.delivery', 'org.example', 'other.vendor'])
        assert script.invokeMethod('minimalOwner', ['org.example.delivery:selector', installed, ':'] as Object[]) == 'org.example.delivery'
        assert script.invokeMethod('minimalOwner', ['org.example.deliveryPublish', installed, ''] as Object[]) == 'org.example.delivery'
        assert script.invokeMethod('minimalOwner', ['org.example.delivery2:selector', installed, ':'] as Object[]) == null
    }

    private static JiraWorkflow minimalWorkflowInventory() {
        DescriptorFactory factory = DescriptorFactory.getFactory()
        ActionDescriptor action = factory.createActionDescriptor()
        FunctionDescriptor publish = function(factory, 'Publisher')
        publish.getArgs().put('full.module.key', 'org.example.deliveryPublish')
        action.getPostFunctions().add(publish)
        ConditionDescriptor rule = factory.createConditionDescriptor()
        rule.setType('class')
        rule.getArgs().put('full.module.key', 'org.example.deliveryReview')
        ConditionsDescriptor nested = factory.createConditionsDescriptor()
        nested.setType('AND')
        nested.setConditions([rule])
        ConditionsDescriptor root = factory.createConditionsDescriptor()
        root.setType('OR')
        ConditionDescriptor builtIn = factory.createConditionDescriptor()
        builtIn.setType('class')
        builtIn.getArgs().put('class.name', 'com.atlassian.jira.workflow.condition.AllowOnlyAssignee')
        root.setConditions([nested, builtIn])
        RestrictionDescriptor restriction = new RestrictionDescriptor()
        restriction.setConditionsDescriptor(root)
        action.setRestriction(restriction)
        action.setUnconditionalResult(factory.createResultDescriptor())
        ConditionalResultDescriptor branch = factory.createConditionalResultDescriptor()
        branch.setStep(42)
        branch.getPostFunctions().add(function(factory, WorkflowNoInputPluginFactory.name))
        action.getConditionalResults().add(branch)
        StepDescriptor step = factory.createStepDescriptor()
        step.setId(42)
        step.setName('Published')
        FunctionDescriptor onEntry = function(factory, 'AfterPublish')
        onEntry.getArgs().put('full.module.key', 'org.example.deliveryAfterPublish')
        step.getPreFunctions().add(onEntry)
        WorkflowDescriptor descriptor = factory.createWorkflowDescriptor()
        descriptor.addStep(step)
        return getters(JiraWorkflow, [getAllActions: [action], getDescriptor: descriptor])
    }

    private static void assertMinimalLatestUpdate(RestFixture rest, CustomEndpointDelegate script) {
        String jql = 'project = "DEV" ORDER BY updated DESC'
        for (String scenario : ['updated', 'empty', 'invalid', 'unavailable']) {
            JiraProjectRead jira = new JiraProjectRead()
            jira.readHeader(false)
            SearchService search = jira.proxy(SearchService)
            ApplicationUser user = getters(ApplicationUser, [getDisplayName: 'Export administrator'])
            jira.expect('Worker.getComponent', [ProjectRoleManager], null)
            jira.expect('Worker.getComponent', [IssueManager], null)
            jira.expect('Worker.getComponent', [SearchService], search)
            jira.expect('Worker.getComponent', [JiraAuthenticationContext], jira.proxy(JiraAuthenticationContext))
            jira.expect('JiraAuthenticationContext.getLoggedInUser', [], user)
            jira.expect('Worker.getComponent', [PluginMetadataManager], null)
            jira.expect('Worker.getComponent', [PluginAccessor], null)
            ProjectCategory category = getters(ProjectCategory, [getName: 'Delivery'])
            Project project = getters(Project, [getKey: 'DEV', getName: 'Development', getProjectLead: null,
                getProjectCategoryObject: category])
            jira.expect('ProjectManager.getProjectObjByKeyIgnoreCase', ['DEV'], project)
            MessageSetImpl messages = new MessageSetImpl()
            Query query = scenario == 'invalid' ? null : new QueryImpl(null, jql)
            if (query == null) messages.addErrorMessage('Project is not visible to this user')
            jira.expect('SearchService.parseQuery', [user, jql], new SearchService.ParseResult(query, messages))
            if (query != null) {
                List<Issue> issues = scenario == 'updated' ? [getters(Issue, [getUpdated: Timestamp.valueOf('2025-02-17 12:00:00')])] : []
                jira.expectMatching('SearchService.searchOverrideSecurity', { List<?> actual ->
                    actual.size() == 3 && actual[0].is(user) && actual[1].is(query) &&
                        actual[2] instanceof PagerFilter && ((PagerFilter) actual[2]).getMax() == 1
                }, scenario == 'unavailable' ? new IllegalStateException('Index reader closed') :
                    new SearchResults<Issue>(issues, 0, 1, issues.size()))
            }
            Map row = minimalJson(rest, script, jira)
            assert row.get('category') == [value: 'Delivery']
            Map expected = scenario == 'updated' ? [value: '17.02.2025'] : scenario == 'empty' ? [state: 'absent'] :
                [state: 'failed', note: scenario == 'invalid' ? 'The search for the latest update could not be parsed.' :
                    'IllegalStateException: Index reader closed']
            assert row.get('lastUpdate') == expected
        }
    }

    private static void assertMinimalLatestUpdateUsesLegacyResults(CustomEndpointDelegate script) {
        // Jira 7.13 SearchService already provides searchOverrideSecurity, but
        // its SearchResults exposes getIssues(), not getResults().
        ApplicationUser user = getters(ApplicationUser, [getDisplayName: 'Export administrator'])
        Query query = new QueryImpl(null, 'project = "DEV" ORDER BY updated DESC')
        Issue issue = getters(Issue, [getUpdated: Timestamp.valueOf('2025-02-17 12:00:00')])
        Object search = new LegacyIssueSearch(user, query, issue)
        Map result = (Map) script.invokeMethod('minimalLastUpdate',
            ['DEV', [searchService: search, user: user]] as Object[])
        assert result == [value: '17.02.2025']
    }

    private static final class LegacyIssueSearch {
        private final ApplicationUser user
        private final Query query
        private final Issue issue

        LegacyIssueSearch(ApplicationUser user, Query query, Issue issue) {
            this.user = user
            this.query = query
            this.issue = issue
        }

        SearchService.ParseResult parseQuery(ApplicationUser actor, String jql) {
            assert actor.is(user) && jql == 'project = "DEV" ORDER BY updated DESC'
            return new SearchService.ParseResult(query, new MessageSetImpl())
        }

        LegacyIssueSearchResults searchOverrideSecurity(ApplicationUser actor, Query parsed, PagerFilter pager) {
            assert actor.is(user) && parsed.is(query) && pager.getMax() == 1
            return new LegacyIssueSearchResults([issue])
        }
    }

    private static final class LegacyIssueSearchResults {
        private final List<Issue> issues

        LegacyIssueSearchResults(List<Issue> issues) {
            this.issues = issues
        }

        List<Issue> getIssues() { return issues }
    }

    private static void assertMinimalAppDiagnostics(RestFixture rest, CustomEndpointDelegate script) {
        for (String variant : ['empty', 'configured', 'screen offline']) {
            boolean screenOffline = variant == 'screen offline'
            JiraProjectRead jira = new JiraProjectRead()
            jira.readHeader(false)
            ProjectRoleManager roles = jira.proxy(ProjectRoleManager)
            ProjectRole administrators = getters(ProjectRole, [getId: 18L, getName: 'Administrators'])
            jira.expect('Worker.getComponent', [ProjectRoleManager], roles)
            jira.expect('ProjectRoleManager.getProjectRole', ['Administrators'], screenOffline ? null : administrators)
            jira.expect('Worker.getComponent', [IssueManager], null)
            jira.expect('Worker.getComponent', [SearchService], null)
            jira.expect('Worker.getComponent', [JiraAuthenticationContext], jira.proxy(JiraAuthenticationContext))
            jira.expect('JiraAuthenticationContext.getLoggedInUser', [], null)
            expectMinimalInstalledApps(jira)
            Project project = getters(Project, [getKey: 'DEV', getName: 'Development', getProjectLead: null, getProjectCategoryObject: null])
            jira.expect('ProjectManager.getProjectObjByKeyIgnoreCase', ['DEV'], project)
            if (!screenOffline) {
                Set<RoleActor> actors = new LinkedHashSet<RoleActor>()
                if (variant == 'configured') {
                    for (String name : ['Release leads', 'build-admin', 'Release leads']) {
                        actors.add(getters(RoleActor, [getDescriptor: name]))
                    }
                }
                jira.expect('ProjectRoleManager.getProjectRoleActors', [administrators, project],
                    getters(ProjectRoleActors, [getRoleActors: actors]))
            }
            jira.expect('Worker.getComponent', [IssueTypeScreenSchemeManager], jira.proxy(IssueTypeScreenSchemeManager))
            jira.expect('IssueTypeScreenSchemeManager.getIssueTypeScreenScheme', [project],
                screenOffline ? new IllegalStateException('Screen store unavailable') : null)
            jira.expect('Worker.getComponent', [WorkflowSchemeManager], jira.proxy(WorkflowSchemeManager))
            jira.expect('WorkflowSchemeManager.getWorkflowSchemeObj', [project], null)
            jira.expect('Worker.getComponent', [WorkflowManager], jira.proxy(WorkflowManager))
            Map row = minimalJson(rest, script, jira)
            assert row.get('workflowExtensions') == [value: '0']
            if (screenOffline) {
                assert row.get('apps') == [value: [], state: 'partial', note: 'a part of the app scan failed']
                assert row.get('appFields') == [state: 'failed', note: 'IllegalStateException: Screen store unavailable']
                assert row.get('admins') == [state: 'failed', note: 'This instance has no project role named Administrators.']
            } else {
                assert row.get('apps') == [state: 'absent']
                assert row.get('appFields') == [value: '0']
                assert row.get('admins') == (variant == 'configured' ? [value: ['build-admin', 'Release leads']] : [state: 'absent'])
            }
        }
    }

    private static void assertMinimalMissingDependencies(RestFixture rest, CustomEndpointDelegate script) {
        for (boolean catalogOffline : [true, false]) {
            JiraProjectRead jira = new JiraProjectRead()
            jira.readHeader(false)
            ProjectRoleManager roles = jira.proxy(ProjectRoleManager)
            jira.expect('Worker.getComponent', [ProjectRoleManager], catalogOffline ? roles :
                new IllegalStateException('Role service unavailable'))
            if (catalogOffline) {
                jira.expect('ProjectRoleManager.getProjectRole', ['Administrators'], new IllegalStateException('Role directory offline'))
            }
            jira.expect('Worker.getComponent', [IssueManager], new IllegalStateException('Issue manager offline'))
            jira.expect('Worker.getComponent', [SearchService], new IllegalStateException('Search offline'))
            jira.expect('Worker.getComponent', [JiraAuthenticationContext], jira.proxy(JiraAuthenticationContext))
            jira.expect('JiraAuthenticationContext.getLoggedInUser', [], null)
            jira.expect('Worker.getComponent', [PluginMetadataManager], new IllegalStateException('Metadata unavailable'))
            jira.expect('Worker.getComponent', [PluginAccessor], catalogOffline ? new IllegalStateException('Catalog offline') : jira.proxy(PluginAccessor))
            if (!catalogOffline) jira.expect('PluginAccessor.getPlugins', [], Collections.emptyList())
            Project project = getters(Project, [getKey: 'DEV', getName: 'Development', getProjectLead: null, getProjectCategoryObject: null])
            jira.expect('ProjectManager.getProjectObjByKeyIgnoreCase', ['DEV'], project)
            if (!catalogOffline) {
                jira.expect('Worker.getComponent', [IssueTypeScreenSchemeManager], jira.proxy(IssueTypeScreenSchemeManager))
                jira.expect('IssueTypeScreenSchemeManager.getIssueTypeScreenScheme', [project], null)
                jira.expect('Worker.getComponent', [WorkflowSchemeManager], jira.proxy(WorkflowSchemeManager))
                jira.expect('WorkflowSchemeManager.getWorkflowSchemeObj', [project], new IllegalStateException('Workflow store offline'))
            }
            Map row = minimalJson(rest, script, jira)
            assert row.get('lastUpdate') == [state: 'failed', note: 'SearchService is not available in this instance.']
            assert row.get('admins') == [state: 'failed', note: catalogOffline ?
                'The project role Administrators could not be read: IllegalStateException: Role directory offline' :
                'ProjectRoleManager is not available in this instance.']
            if (catalogOffline) {
                Map marker = [state: 'notMeasured', note: 'the installed apps could not be read (IllegalStateException: Catalog offline)']
                assert row.get('apps') == marker && row.get('appFields') == marker && row.get('workflowExtensions') == marker
            } else {
                assert row.get('appFields') == [value: '0']
                assert row.get('workflowExtensions') == [state: 'failed', note: 'IllegalStateException: Workflow store offline']
                assert row.get('apps') == [value: [], state: 'partial', note: 'a part of the app scan failed']
            }
        }
    }

    // A plugin may expose its implementation class in addition to the public ModuleDescriptor contract.
    // This fixture uses the Class-returning getter of Jira's workflow descriptors without loading its unpinned plugin-core superclass.
    static interface MinimalImplementationModule extends ModuleDescriptor {
        Class getImplementationClass()
    }

    static final class MinimalInventoryFunction implements com.opensymphony.workflow.FunctionProvider {
        @Override
        void execute(Map transientVars, Map args, com.opensymphony.module.propertyset.PropertySet properties) {
            throw new AssertionError((Object) 'A read must not execute a workflow function')
        }
    }

    private static void assertMinimalInventoryEdges(RestFixture rest, CustomEndpointDelegate script) {
        JiraProjectRead jira = new JiraProjectRead()
        jira.readHeader(false)
        ProjectRole role = getters(ProjectRole, [getId: 18L, getName: 'Administrators'])
        jira.expect('Worker.getComponent', [ProjectRoleManager], jira.proxy(ProjectRoleManager))
        jira.expect('ProjectRoleManager.getProjectRole', ['Administrators'], role)
        jira.expect('Worker.getComponent', [IssueManager], null)
        jira.expect('Worker.getComponent', [SearchService], jira.proxy(SearchService))
        ApplicationUser user = getters(ApplicationUser, [getDisplayName: 'Report administrator'])
        jira.expect('Worker.getComponent', [JiraAuthenticationContext], jira.proxy(JiraAuthenticationContext))
        jira.expect('JiraAuthenticationContext.getLoggedInUser', [], user)

        Plugin unnamed = minimalPlugin('org.example.controls', null)
        Plugin brokenKey = getters(Plugin, [getKey: new IllegalStateException('Plugin metadata unavailable')])
        Plugin brokenModules = getters(Plugin, [getKey: 'org.example.broken', getName: 'Unresolved modules',
            getModuleDescriptors: new IllegalStateException('Module registry unavailable')])
        Plugin services = minimalPlugin('org.example.services', 'Shared interfaces', [
            getters(MinimalImplementationModule, [getImplementationClass: Runnable, getModuleClass: Runnable]),
            getters(MinimalImplementationModule, [getImplementationClass: groovy.lang.GroovyObject,
                getModuleClass: groovy.lang.GroovyObject]),
            getters(ModuleDescriptor, [getModuleClass: null])])
        Plugin workflowApp = minimalPlugin('org.example.workflow', 'Workflow audit', [
            getters(MinimalImplementationModule, [getImplementationClass: MinimalInventoryFunction,
                getModuleClass: WorkflowNoInputPluginFactory])])
        Plugin system = minimalPlugin('org.example.system', 'Bundled workflow', [
            getters(ModuleDescriptor, [getModuleClass: WorkflowNoInputPluginFactory])])
        jira.expect('Worker.getComponent', [PluginMetadataManager], jira.proxy(PluginMetadataManager))
        jira.expect('Worker.getComponent', [PluginAccessor], jira.proxy(PluginAccessor))
        jira.expect('PluginAccessor.getPlugins', [], [brokenKey, brokenModules, services, system, unnamed, workflowApp])
        jira.expect('PluginMetadataManager.isSystemProvided', [brokenModules], false)
        jira.expect('PluginMetadataManager.isSystemProvided', [services], false)
        jira.expect('PluginMetadataManager.isSystemProvided', [system], true)
        jira.expect('PluginMetadataManager.isSystemProvided', [unnamed], false)
        jira.expect('PluginMetadataManager.isSystemProvided', [workflowApp], false)

        Project first = getters(Project, [getKey: 'ALPHA', getName: 'Alpha', getProjectLead: user, getProjectCategoryObject: null])
        Project second = getters(Project, [getKey: 'BETA', getName: 'Beta', getProjectLead: null, getProjectCategoryObject: null])
        jira.expect('ProjectManager.getProjectObjects', [], [second, first])
        for (Project project : [first, second]) {
            boolean configured = project.is(first)
            Set<RoleActor> actors = new LinkedHashSet<RoleActor>([
                getters(RoleActor, [getDescriptor: '   ']), getters(RoleActor, [getDescriptor: 'release-admins'])])
            jira.expect('ProjectRoleManager.getProjectRoleActors', [role, project],
                configured ? getters(ProjectRoleActors, [getRoleActors: actors]) : null)
            String jql = 'project = "' + project.getKey() + '" ORDER BY updated DESC'
            Query query = new QueryImpl(null, jql)
            jira.expect('SearchService.parseQuery', [user, jql], new SearchService.ParseResult(query, new MessageSetImpl()))
            Issue issue = getters(Issue, [getUpdated: configured ? null : Timestamp.valueOf('2025-02-17 12:00:00')])
            jira.expectMatching('SearchService.searchOverrideSecurity', { List<?> args ->
                args.size() == 3 && args[0].is(user) && args[1].is(query) &&
                    args[2] instanceof PagerFilter && ((PagerFilter) args[2]).getMax() == 1
            }, new SearchResults<Issue>([issue], 0, 1, 1))

            jira.expect('Worker.getComponent', [IssueTypeScreenSchemeManager], jira.proxy(IssueTypeScreenSchemeManager))
            jira.expect('IssueTypeScreenSchemeManager.getIssueTypeScreenScheme', [project], configured ? minimalStaleScreens() : null)
            if (configured) {
                jira.expect('Worker.getComponent', [CustomFieldManager], jira.proxy(CustomFieldManager))
                jira.expect('CustomFieldManager.getCustomFieldObject', ['customfield_711'], minimalField('org.example.controls:select'))
            }
            jira.expect('Worker.getComponent', [WorkflowSchemeManager], jira.proxy(WorkflowSchemeManager))
            Map<String, String> mappings = new LinkedHashMap<String, String>()
            mappings.put('task', 'Depth bound')
            mappings.put('obsolete', null)
            mappings.put('legacy', 'No descriptor')
            jira.expect('WorkflowSchemeManager.getWorkflowSchemeObj', [project], getters(AssignableWorkflowScheme,
                [getMappings: configured ? mappings : null, getActualDefaultWorkflow: null]))
            jira.expect('Worker.getComponent', [WorkflowManager], jira.proxy(WorkflowManager))
            if (configured) {
                jira.expect('WorkflowManager.getWorkflow', ['Depth bound'], minimalDeepWorkflow())
                jira.expect('WorkflowManager.getWorkflow', ['No descriptor'], getters(JiraWorkflow,
                    [getAllActions: Collections.emptyList(), getDescriptor: null]))
            }
        }

        RestFixture.Reply reply = send(rest, script, jira, [report: 'minimal', format: 'json'])
        assert reply.status() == 200 && reply.type().startsWith('application/json')
        Map payload = (Map) new JsonSlurper().parseText(reply.entity().toString())
        List<Map> rows = (List<Map>) payload.get('rows')
        assert rows.collect { Map row -> ((Map) row.get('project')).get('key') } == ['ALPHA', 'BETA']
        Map included = (Map) rows[0].get('minimal')
        assert included.get('admins') == [value: ['release-admins']]
        assert included.get('lastUpdate') == [state: 'absent']
        assert included.get('appFields') == [value: '1']
        assert included.get('workflowExtensions') == [value: '2']
        assert included.get('apps') == [value: ['org.example.controls', 'Workflow audit'], state: 'read', note: null]
        Map control = (Map) rows[1].get('minimal')
        assert control.get('admins') == [state: 'absent']
        assert control.get('lastUpdate') == [value: '17.02.2025']
        assert control.get('appFields') == [value: '0']
        assert control.get('workflowExtensions') == [value: '0']
        assert control.get('apps') == [state: 'absent']
    }

    private static IssueTypeScreenScheme minimalStaleScreens() {
        FieldScreenTab tab = getters(FieldScreenTab, [getFieldScreenLayoutItems: [
            getters(FieldScreenLayoutItem, [getFieldId: null]),
            getters(FieldScreenLayoutItem, [getFieldId: 'customfield_711'])]])
        FieldScreen screen = getters(FieldScreen, [getTabs: [tab]])
        FieldScreenScheme scheme = getters(FieldScreenScheme, [getFieldScreenSchemeItems: [
            getters(FieldScreenSchemeItem, [getFieldScreen: null]), getters(FieldScreenSchemeItem, [getFieldScreen: screen])]])
        // A removed screen or screen scheme must not suppress the surviving custom field.
        return getters(IssueTypeScreenScheme, [getId: 78L, getEntities: [
            getters(IssueTypeScreenSchemeEntity, [getFieldScreenScheme: null]),
            getters(IssueTypeScreenSchemeEntity, [getFieldScreenScheme: scheme])]])
    }

    private static JiraWorkflow minimalDeepWorkflow() {
        DescriptorFactory factory = DescriptorFactory.getFactory()
        ActionDescriptor action = factory.createActionDescriptor()
        action.getPostFunctions().add(function(factory, Runnable.name))
        action.getPostFunctions().add(function(factory, groovy.lang.GroovyObject.name))
        action.getPostFunctions().add(function(factory, WorkflowNoInputPluginFactory.name))
        action.getPostFunctions().add(function(factory, MinimalInventoryFunction.name))
        action.getPostFunctions().add(factory.createFunctionDescriptor())
        ConditionDescriptor within = factory.createConditionDescriptor()
        within.setType('class')
        within.getArgs().put('full.module.key', 'org.example.controlsWithin')
        ConditionDescriptor beyond = factory.createConditionDescriptor()
        beyond.setType('class')
        beyond.getArgs().put('full.module.key', 'org.example.controlsBeyond')
        ConditionsDescriptor deep = factory.createConditionsDescriptor()
        deep.setType('AND')
        deep.setConditions([beyond])
        // Restrictions start at depth 1. Keep a control at depth 12 and a match just beyond it.
        for (int depth = 12; depth >= 1; depth--) {
            ConditionsDescriptor parent = factory.createConditionsDescriptor()
            parent.setType('AND')
            parent.setConditions(depth == 12 ? [within, deep] : [deep])
            deep = parent
        }
        RestrictionDescriptor restriction = new RestrictionDescriptor()
        restriction.setConditionsDescriptor(deep)
        action.setRestriction(restriction)
        return getters(JiraWorkflow, [getAllActions: [action], getDescriptor: factory.createWorkflowDescriptor()])
    }

    private static void assertMinimalAppMeasurementNotRun(CustomEndpointDelegate script) {
        Project project = getters(Project, [getKey: 'DEV'])
        Map<String, Object> missing = [:]
        Map<String, Object> expired = [:]
        // A coordinator can deliver either no index or an index whose budget another project used up.
        // A fixed past deadline proves the refusal without wall-clock sleeps.
        script.invokeMethod('minimalApps', [project, [:], missing] as Object[])
        script.invokeMethod('minimalApps', [project, [appIndex: [problem: null, deadline: 0L]], expired] as Object[])
        assert missing.keySet() == ['apps', 'appFields', 'workflowExtensions'].toSet()
        assert expired.keySet() == missing.keySet()
        assert missing.values().every { Object value -> value == [state: 'notMeasured', note: 'the app index was not built'] }
        assert expired.values().every { Object value -> value ==
            [state: 'notMeasured', note: 'the 120 s budget of the app scan was used up before this project'] }
    }

    private static void assertPickerOptionalProjectMetadata(RestFixture rest, CustomEndpointDelegate script) {
        JiraProjectRead jira = new JiraProjectRead()
        jira.expect('Worker.getComponent', [ApplicationProperties], jira.proxy(ApplicationProperties))
        jira.expect('ApplicationProperties.getJiraBaseUrl', [], 'https://jira.example.invalid/jira')
        jira.expect('ApplicationProperties.getString', ['jira.title'], 'Example & Jira')
        jira.expect('Worker.getComponent', [BuildUtilsInfo], new IllegalStateException('Build metadata unavailable'))
        jira.expect('Worker.getComponent', [ProjectManager], jira.proxy(ProjectManager))
        Project named = getters(Project, [getKey: 'NAMED', getName: 'Named Project'])
        Project unnamed = getters(Project, [getKey: 'UNNAMED', getName: null])
        Project following = getters(Project, [getKey: 'FOLLOWING', getName: 'Release Project'])
        jira.expect('ProjectManager.getProjectObjects', [], [named, unnamed, following])
        jira.expect('Worker.getOSGiComponentInstanceOfType', [PluginSettingsFactory], new IllegalStateException('SAL OSGi unavailable'))
        jira.expect('Worker.getComponent', [PluginSettingsFactory], jira.proxy(PluginSettingsFactory))
        jira.expect('PluginSettingsFactory.createGlobalSettings', [], jira.proxy(PluginSettings))
        jira.expect('PluginSettings.get', ['cfcon.cfgexport.jira.UNNAMED'], null)
        jira.expect('PluginSettings.get', ['cfcon.cfgexport.jira.NAMED'], null)
        jira.expect('PluginSettings.get', ['cfcon.cfgexport.jira.FOLLOWING'], null)
        RestFixture.Reply reply = send(rest, script, jira, Collections.emptyMap())
        assert reply.status() == 200 && reply.type().startsWith('text/html')
        String body = reply.entity().toString()
        assert body.contains('Jira version could not be read: IllegalStateException')
        assert body.contains('Example &amp; Jira') && body.contains('Named Project')
        assert body.indexOf('?project=UNNAMED') >= 0 && body.indexOf('?project=UNNAMED') < body.indexOf('?project=NAMED')
        assert body.indexOf('?project=FOLLOWING') > body.indexOf('?project=NAMED')
        assert !body.contains('The export log is not available')
    }

    private static void assertMinimalProjectLookup(RestFixture rest, CustomEndpointDelegate script) {
        for (boolean single : [true, false]) {
            JiraProjectRead jira = new JiraProjectRead()
            jira.readHeader(false)
            jira.expect('Worker.getComponent', [ProjectRoleManager], null)
            jira.expect('Worker.getComponent', [IssueManager], null)
            jira.expect('Worker.getComponent', [SearchService], null)
            jira.expect('Worker.getComponent', [JiraAuthenticationContext], jira.proxy(JiraAuthenticationContext))
            jira.expect('JiraAuthenticationContext.getLoggedInUser', [], null)
            jira.expect('Worker.getComponent', [PluginMetadataManager], null)
            jira.expect('Worker.getComponent', [PluginAccessor], null)
            Map query = [report: 'minimal', format: 'json']
            if (single) {
                query.put('project', 'GONE')
                jira.expect('ProjectManager.getProjectObjByKeyIgnoreCase', ['GONE'], null)
            } else {
                jira.expect('ProjectManager.getProjectObjects', [], new IllegalStateException('Project index unavailable'))
            }
            RestFixture.Reply reply = send(rest, script, jira, query)
            assert reply.status() == (single ? 404 : 500)
            Map body = (Map) new JsonSlurper().parseText(reply.entity().toString())
            assert body.get('ok') == false && !body.containsKey('rows')
            assert body.get('error') == (single ? 'No project with key GONE was found, or it could not be read.' :
                'The project list could not be read: IllegalStateException: Project index unavailable. This is a failed read, not an empty instance.')
        }
    }

    private static Map minimalJson(RestFixture rest, CustomEndpointDelegate script, JiraProjectRead jira) {
        RestFixture.Reply reply = send(rest, script, jira, [project: 'DEV', report: 'minimal', format: 'json'])
        assert reply.status() == 200
        return (Map) ((Map) new JsonSlurper().parseText(reply.entity().toString())).get('minimal')
    }

    private static void expectMinimalInstalledApps(JiraProjectRead jira, Plugin extra = null) {
        PluginMetadataManager metadata = jira.proxy(PluginMetadataManager)
        Plugin base = minimalPlugin('org.example', 'Base Tools')
        Plugin delivery = minimalPlugin('org.example.delivery', 'Delivery Tools')
        Plugin system = minimalPlugin('com.example.system', 'System tools')
        List<Plugin> installed = [base, delivery, system]
        if (extra != null) installed.add(extra)
        jira.expect('Worker.getComponent', [PluginMetadataManager], metadata)
        jira.expect('Worker.getComponent', [PluginAccessor], jira.proxy(PluginAccessor))
        jira.expect('PluginAccessor.getPlugins', [], installed)
        jira.expect('PluginMetadataManager.isSystemProvided', [base], false)
        jira.expect('PluginMetadataManager.isSystemProvided', [delivery], false)
        jira.expect('PluginMetadataManager.isSystemProvided', [system], true)
        if (extra != null) jira.expect('PluginMetadataManager.isSystemProvided', [extra], false)
    }

    private static Plugin minimalPlugin(String key, String name, List<ModuleDescriptor> descriptors = []) {
        return getters(Plugin, [getKey: key, getName: name, getModuleDescriptors: descriptors])
    }

    private static CustomField minimalField(String typeKey) {
        return getters(CustomField, [getCustomFieldType: getters(CustomFieldType, [getKey: typeKey])])
    }

    private static void assertVersionFiltering(RestFixture rest, CustomEndpointDelegate script) {
        Map<String, Map> all = sections(rest, script, true, 'software', null, null, true)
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
        assertIssueTypes(all.get('issueTypeScheme'))
        assert active.get('issueTypeScheme').get('state') == 'absent'
        assertScreenScheme(all.get('issueTypeScreenScheme'))
        assertFieldLayout(all.get('fieldConfigurationScheme'))
        assertCustomFields(all.get('customFields'))
        assertPriorityOrder(all.get('priorityScheme'))
        assertNotificationEvents(all.get('notificationScheme'))
        assertPermissionGroups(all.get('permissionScheme'))
        assertComponentRecords(all.get('components'))
        assertRoleAssignments(all.get('projectRoles'))
        assertProjectDetails(all.get('projectDetails'))
        assertProjectPropertyKeys(all.get('projectProperties'))
        assert active.get('projectProperties').get('state') == 'unreadable'
        assert active.get('issueTypeScreenScheme').get('state') == 'unreadable'
        Map components = active.get('components')
        assert components.get('state') == 'unreadable'
        assert components.get('diagnostics') == ['Read failed: IllegalStateException - component catalogue unavailable']
        assert !components.containsKey('children')
        for (Map<String, Map> report : [all, active]) {
            assert !report.containsKey('serviceDesk')
            assertWorkflow(report.get('workflowScheme'), report.is(all))
        }
    }

    private static void assertServiceDeskOptionalReadBoundaries(RestFixture rest, CustomEndpointDelegate script,
                                                                URLClassLoader jsm) {
        Map withoutMessage = serviceDeskWith(rest, script, jsm, true, new LinkageError())
        assert withoutMessage.get('state') == 'unreadable'
        assert withoutMessage.get('diagnostics') == ['Read failed: LinkageError']

        Map desk = serviceDeskWithOptionalFailures(rest, script, jsm, false)
        assert desk.get('state') == 'read' && desk.get('id') == '17'
        Map requestTypes = nodesOfKind(desk, 'serviceDeskRequestTypes').first()
        assert requestTypes.get('state') == 'read' && requestTypes.get('value') == '2 request types'
        List<Map> requests = nodesOfKind(requestTypes, 'serviceDeskRequestType')
        assert requests.collect { Map request -> request.get('id') } == ['23', '24']
        Map empty = requests.first()
        Map partial = requests.last()
        assert ((List<Map>) empty.get('children')).every { Map child -> child.get('label') != 'Visibility' }
        assert jsmChildWithLabel(empty, 'Raises issue type').get('value') == 'Service request'
        assert jsmChildWithLabel(empty, 'Portal groups').get('state') == 'absent'
        assertChild(empty, 'serviceDeskRequestTypeFields', 'absent', 'The customer form asks for no field')
        Map form = nodesOfKind(partial, 'serviceDeskRequestTypeFields').first()
        assert form.get('state') == 'read' && form.get('value') == '2 fields, raise on behalf of: yes, add participants: no'
        List<Map> fields = nodesOfKind(form, 'serviceDeskRequestTypeFieldEntry')
        assert fields.collect { Map field -> field.get('label') } == ['Imported environment', 'Summary']
        assert !fields.first().containsKey('id') && fields.first().get('value') == '\u2014'
        assert fields.last().get('id') == 'FieldId{value=summary}' && fields.last().get('value') == 'required'
        assert jsmChildWithLabel(partial, 'Visibility').get('value') == 'OPEN'
        Map staleQueue = nodesOfKind(nodesOfKind(desk, 'serviceDeskQueues').first(), 'serviceDeskQueue').first()
        assert staleQueue.get('id') == '22' && staleQueue.get('label') == 'Imported queue'
        Map definition = jsmChildWithLabel(staleQueue, 'Definition')
        assert definition.get('state') == 'unreadable' && definition.get('diagnostics') == ['The queue names no filter.']
        assert jsmChildWithLabel(staleQueue, 'Columns').get('state') == 'absent'
        Map sla = nodesOfKind(desk, 'serviceDeskSla').first()
        assert sla.get('state') == 'read' && sla.get('value') == '1 time metric'
        Map metric = nodesOfKind(sla, 'serviceDeskSlaMetric').first()
        assert metric.get('id') == '81' && metric.get('label') == 'Response time'
        assert metric.get('value') == '\u2014'

        Map degraded = serviceDeskWithOptionalFailures(rest, script, jsm, true)
        assert degraded.get('state') == 'read' && degraded.get('id') == '17'
        Map stillListed = nodesOfKind(degraded, 'serviceDeskRequestTypes').first()
        assert stillListed.get('state') == 'read' && stillListed.get('value') == '2 request types'
        assert stillListed.get('diagnostics') == [
            'The request type fields could not be read: LinkageError. The request types themselves are complete.']
        for (Map request : nodesOfKind(stillListed, 'serviceDeskRequestType')) {
            Map issueType = jsmChildWithLabel(request, 'Raises issue type')
            assert issueType.get('id') == '301' && issueType.get('state') == 'unreadable'
            assert issueType.get('diagnostics') == ['The issue type could not be named: Read failed: IllegalStateException - issue type index offline']
            assertChild(request, 'serviceDeskRequestTypeFields', 'unreadable',
                'RequestTypeFieldService could not be obtained from the plugin system, so the fields of this request type were not read.')
        }
    }

    private static Map jsmChildWithLabel(Map parent, String label) {
        List<Map> matches = ((List<Map>) parent.get('children')).findAll { Map node -> node.get('label') == label }
        assert matches.size() == 1: label
        return matches.first()
    }

    private static Map serviceDeskWithOptionalFailures(RestFixture rest, CustomEndpointDelegate script,
                                                       URLClassLoader jsm, boolean dependenciesOffline) {
        String api = 'com.atlassian.servicedesk.api.'
        Plugin plugin = getters(Plugin, [getClassLoader: jsm])
        ApplicationUser user = getters(ApplicationUser, [getKey: 'agent'])
        Object desk = getters(jsm.loadClass(api + 'ServiceDesk'), [getId: 17])
        JiraProjectRead jira = fullProjectFixture('service_desk', { JiraProjectRead fixture, Project project ->
            expectDeskRead(fixture, jsm.loadClass(api + 'ServiceDeskService'), plugin, user, project, desk)
            Class portalService = jsm.loadClass(api + 'portal.PortalService')
            expectJsmPlugin(fixture, plugin)
            fixture.expect('Worker.getOSGiComponentInstanceOfType', [portalService], fixture.proxy(portalService))
            fixture.expect('PortalService.getPortalForProject', [user, project], getters(jsm.loadClass(api + 'portal.Portal'),
                [getId: 18, getName: 'Help', getDescription: 'Customer assistance']))
            expectJsmOptionalRequests(fixture, jsm, plugin, user, project, dependenciesOffline)
            expectJsmOptionalQueue(fixture, jsm, plugin, user)
            Class metricService = jsm.loadClass(api + 'sla.metrics.TimeMetricService')
            expectJsmPlugin(fixture, plugin)
            fixture.expect('Worker.getOSGiComponentInstanceOfType', [metricService], fixture.proxy(metricService))
            fixture.expect('TimeMetricService.getTimeMetrics', [user, desk], [getters(jsm.loadClass(api + 'sla.metrics.TimeMetric'),
                [getId: 81, getName: 'Response time', isCustomerVisible: new IllegalStateException('visibility lookup failed'),
                    getCustomFieldId: null])])
        }, null, false, null, false, null, { JiraProjectRead fixture, Project ignored ->
            // Keep the type index uncached until the service desk resolves its first request type.
            fixture.expect('Worker.getComponent', [WorkflowSchemeManager], null)
            fixture.expect('Worker.getComponent', [WorkflowManager], null)
        })
        Map<String, Map> report = detailSections(rest, script, jira, false)
        assert report.get('serviceDesk') != null
        return report.get('serviceDesk')
    }

    private static void expectJsmOptionalRequests(JiraProjectRead fixture, URLClassLoader jsm, Plugin plugin, ApplicationUser user,
                                                  Project project, boolean dependenciesOffline) {
        String pkg = 'com.atlassian.servicedesk.api.requesttype.'
        Class service = jsm.loadClass(pkg + 'RequestTypeService')
        Class request = jsm.loadClass(pkg + 'RequestType')
        Object open = jsm.loadClass(pkg + 'RequestTypeRestrictionStatus').getField('OPEN').get(null)
        Object builder = fixture.proxy(jsm.loadClass(pkg + 'RequestTypeQuery$Builder'))
        Object query = getters(jsm.loadClass(pkg + 'RequestTypeQuery'), [serviceDesk: Optional.of(17)])
        // Model read failures as exceptions from real ABI methods, never as null primitive or wrong-type returns.
        Object first = getters(request, [getId: 23, getName: 'Imported request', getIssueTypeId: 301L,
            getDescription: '', getHelpText: '', getGroups: new IllegalStateException('portal groups unavailable'),
            getRestrictionStatus: new IllegalStateException('request type restriction metadata unavailable')])
        Object second = getters(request, [getId: 24, getName: 'General help', getIssueTypeId: 301L,
            getDescription: 'Ask for help', getHelpText: '', getGroups: Collections.emptyList(), getRestrictionStatus: open])
        Class paged = jsm.loadClass('com.atlassian.servicedesk.api.util.paging.PagedResponse')
        Object response = getters(paged, [getResults: [first, second], hasNextPage: new IllegalStateException('paging metadata unavailable')])
        expectJsmPlugin(fixture, plugin)
        fixture.expect('Worker.getOSGiComponentInstanceOfType', [service], fixture.proxy(service))
        fixture.expect('RequestTypeService.newQueryBuilder', [], builder)
        fixture.expect('Builder.serviceDesk', [17], builder)
        expectJsmPage(fixture, jsm, plugin, builder)
        fixture.expect('Builder.build', [], query)
        fixture.expect('RequestTypeService.getRequestTypes', [user, query], response)
        fixture.expect('Worker.getComponent', [IssueTypeSchemeManager], fixture.proxy(IssueTypeSchemeManager))
        fixture.expect('IssueTypeSchemeManager.getIssueTypesForProject', [project], dependenciesOffline ?
            new IllegalStateException('issue type index offline') : [issueType('301', 'Service request', false, null)])
        Class fields = jsm.loadClass('com.atlassian.servicedesk.api.field.RequestTypeFieldService')
        expectJsmPlugin(fixture, plugin)
        fixture.expect('Worker.getOSGiComponentInstanceOfType', [fields], dependenciesOffline ?
            new LinkageError('form component ABI unavailable') : fixture.proxy(fields))
        if (!dependenciesOffline) expectJsmOptionalForms(fixture, jsm, user)
    }

    private static void expectJsmOptionalForms(JiraProjectRead fixture, URLClassLoader jsm, ApplicationUser user) {
        String pkg = 'com.atlassian.servicedesk.api.field.'
        Class meta = jsm.loadClass(pkg + 'CustomerRequestCreateMeta')
        Class field = jsm.loadClass(pkg + 'RequestTypeField')
        Object summaryId = jsm.loadClass(pkg + 'FieldId').getMethod('withId', String).invoke(null, 'summary')
        Object imported = getters(field, [name: 'Imported environment', fieldId: new IllegalStateException('field mapping unavailable'),
            required: new IllegalStateException('requiredness unavailable'), description: '',
            validValues: new IllegalStateException('option source unavailable')])
        Object summary = getters(field, [name: 'Summary', fieldId: summaryId, required: true,
            description: '', validValues: Collections.emptyList()])
        for (int requestId : [23, 24]) {
            boolean empty = requestId == 23
            Object builder = fixture.proxy(jsm.loadClass(pkg + 'RequestTypeFieldQuery$Builder'))
            Object query = getters(jsm.loadClass(pkg + 'RequestTypeFieldQuery'), [serviceDesk: 17, requestType: requestId])
            Object form = getters(meta, [canRaiseOnBehalfOf: empty ? new IllegalStateException('delegation policy unavailable') : true,
                canAddRequestParticipants: empty ? new IllegalStateException('participant policy unavailable') : false,
                requestTypeFields: empty ? Collections.emptyList() : [imported, summary]])
            fixture.expect('RequestTypeFieldService.newQueryBuilder', [], builder)
            fixture.expect('Builder.serviceDesk', [17], builder)
            fixture.expect('Builder.requestType', [requestId], builder)
            fixture.expect('Builder.build', [], query)
            fixture.expect('RequestTypeFieldService.getCustomerRequestCreateMeta', [user, query], form)
        }
    }

    private static void expectJsmOptionalQueue(JiraProjectRead fixture, URLClassLoader jsm, Plugin plugin, ApplicationUser user) {
        String api = 'com.atlassian.servicedesk.api.'
        Class service = jsm.loadClass(api + 'queue.QueueService')
        Object builder = fixture.proxy(jsm.loadClass(api + 'queue.QueueQuery$Builder'))
        Object query = getters(jsm.loadClass(api + 'queue.QueueQuery'), [serviceDeskId: 17])
        Object queue = getters(jsm.loadClass(api + 'queue.Queue'), [getId: 22, getName: 'Imported queue', getJql: '',
            getFields: new IllegalStateException('column configuration unavailable')])
        Object response = getters(jsm.loadClass(api + 'util.paging.PagedResponse'), [getResults: [queue], hasNextPage: false])
        expectJsmPlugin(fixture, plugin)
        fixture.expect('Worker.getOSGiComponentInstanceOfType', [service], fixture.proxy(service))
        fixture.expect('QueueService.newQueueQueryBuilder', [], builder)
        fixture.expect('Builder.serviceDeskId', [17], builder)
        fixture.expect('Builder.includeIssueCount', [false], builder)
        expectJsmPage(fixture, jsm, plugin, builder)
        fixture.expect('Builder.build', [], query)
        fixture.expect('QueueService.getQueues', [user, query], response)
    }

    private static void assertServiceDeskUnavailable(RestFixture rest, CustomEndpointDelegate script) {
        Map desk = sections(rest, script, false, null, { JiraProjectRead fixture, Project project ->
            expectJsmPlugin(fixture, null)
        }).get('serviceDesk')
        assert desk.get('state') == 'absent'
        assert ((List<String>) desk.get('notes')).any { String note -> note.contains('The project type could not be read') }
        assert !desk.containsKey('children')
    }

    private static void assertServiceDeskFailureStates(RestFixture rest, CustomEndpointDelegate script, URLClassLoader jsm) {
        String api = 'com.atlassian.servicedesk.api.'
        Class messageType = jsm.loadClass(api + 'ExceptionMessage')
        Object message = messageType.getConstructor(String, String).newInstance('desk.missing', 'No desk for this project')
        Throwable missing = (Throwable) jsm.loadClass(api + 'NoSuchEntityException').getConstructor(messageType).newInstance(message)
        for (Object result : [missing, null]) {
            Map absent = serviceDeskWith(rest, script, jsm, true, result)
            assert absent.get('state') == 'absent'
            assert absent.get('value') == 'This project carries no service desk.'
            assert !absent.containsKey('children')
        }
        Map missingService = serviceDeskWith(rest, script, jsm, false, null)
        assert missingService.get('state') == 'unreadable'
        assert ((List<String>) missingService.get('diagnostics')).first().contains('could not be obtained from the plugin system')
        Map broken = serviceDeskWith(rest, script, jsm, true, new LinkageError('JSM ABI unavailable'))
        assert broken.get('state') == 'unreadable'
        assert broken.get('diagnostics') == ['Read failed: LinkageError - JSM ABI unavailable']
    }

    private static Map serviceDeskWith(RestFixture rest, CustomEndpointDelegate script, URLClassLoader jsm,
                                       boolean registered, Object result) {
        Class service = jsm.loadClass('com.atlassian.servicedesk.api.ServiceDeskService')
        Plugin plugin = getters(Plugin, [getClassLoader: jsm])
        ApplicationUser user = getters(ApplicationUser, [getKey: 'agent'])
        return sections(rest, script, false, 'service_desk', { JiraProjectRead fixture, Project project ->
            expectJsmPlugin(fixture, plugin)
            expectJsmPlugin(fixture, plugin)
            fixture.expect('Worker.getOSGiComponentInstanceOfType', [service], registered ? fixture.proxy(service) : null)
            if (registered) {
                fixture.expect('Worker.getComponent', [JiraAuthenticationContext], fixture.proxy(JiraAuthenticationContext))
                fixture.expect('JiraAuthenticationContext.getLoggedInUser', [], user)
                fixture.expect('ServiceDeskService.getServiceDeskForProject', [user, project], result)
            }
        }).get('serviceDesk')
    }

    private static void assertServiceDeskMissingOptionalServices(RestFixture rest, CustomEndpointDelegate script, URLClassLoader jsm) {
        String api = 'com.atlassian.servicedesk.api.'
        Class deskService = jsm.loadClass(api + 'ServiceDeskService')
        Plugin plugin = getters(Plugin, [getClassLoader: jsm])
        ApplicationUser user = getters(ApplicationUser, [getKey: 'agent'])
        Object jsmDesk = getters(jsm.loadClass(api + 'ServiceDesk'), [getId: 17])
        Map desk = sections(rest, script, false, 'service_desk', { JiraProjectRead fixture, Project project ->
            expectDeskRead(fixture, deskService, plugin, user, project, jsmDesk)
            for (String service : ['portal.PortalService', 'requesttype.RequestTypeService', 'queue.QueueService', 'sla.metrics.TimeMetricService']) {
                expectJsmPlugin(fixture, plugin)
                fixture.expect('Worker.getOSGiComponentInstanceOfType', [jsm.loadClass(api + service)], null)
            }
        }).get('serviceDesk')
        assert desk.get('id') == '17' && desk.get('state') == 'read'
        List<Map> subsections = (List<Map>) desk.get('children')
        assert subsections.collect { Map node -> node.get('kind') } == ['serviceDeskPortal', 'serviceDeskRequestTypes', 'serviceDeskQueues', 'serviceDeskSla']
        assert subsections.every { Map node -> node.get('state') == 'unreadable' && !node.containsKey('children') }
        for (Map node : subsections) {
            assert ((List<String>) node.get('diagnostics')).first().contains('could not be obtained from the plugin system')
        }
    }

    private static void expectDeskRead(JiraProjectRead fixture, Class deskService, Plugin plugin, ApplicationUser user,
                                       Project project, Object desk) {
        expectJsmPlugin(fixture, plugin)
        expectJsmPlugin(fixture, plugin)
        fixture.expect('Worker.getOSGiComponentInstanceOfType', [deskService], fixture.proxy(deskService))
        fixture.expect('Worker.getComponent', [JiraAuthenticationContext], fixture.proxy(JiraAuthenticationContext))
        fixture.expect('JiraAuthenticationContext.getLoggedInUser', [], user)
        fixture.expect('ServiceDeskService.getServiceDeskForProject', [user, project], desk)
    }

    private static void assertServiceDeskPortal(RestFixture rest, CustomEndpointDelegate script, URLClassLoader jsm,
                                                 boolean hasMetrics, boolean empty = false,
                                                 CustomerFormState form = CustomerFormState.POPULATED) {
        String api = 'com.atlassian.servicedesk.api.'
        Class deskService = jsm.loadClass(api + 'ServiceDeskService')
        Class portalService = jsm.loadClass(api + 'portal.PortalService')
        boolean optionalField = form == CustomerFormState.OPTIONAL_FIELD
        assert deskService.classLoader.is(jsm)
        Plugin plugin = getters(Plugin, [getClassLoader: jsm])
        ApplicationUser user = getters(ApplicationUser, [getKey: 'agent'])
        Object jsmDesk = getters(jsm.loadClass(api + 'ServiceDesk'), [getId: 17])
        Map desk = sections(rest, script, false, 'service_desk', { JiraProjectRead fixture, Project project ->
            expectDeskRead(fixture, deskService, plugin, user, project, jsmDesk)
            expectJsmPlugin(fixture, plugin)
            fixture.expect('Worker.getOSGiComponentInstanceOfType', [portalService], fixture.proxy(portalService))
            fixture.expect('PortalService.getPortalForProject', [user, project],
                empty ? null : getters(jsm.loadClass(api + 'portal.Portal'),
                    [getId: 18, getName: 'Help & Support', getDescription: optionalField ? '' : 'For our customers']))
            expectJsmRequestTypes(fixture, jsm, plugin, user, empty, form)
            expectJsmQueues(fixture, jsm, plugin, user, empty, optionalField)
            expectSla(fixture, jsm, plugin, user, jsmDesk, hasMetrics, empty)
        }).get('serviceDesk')
        assert desk.get('id') == '17'
        List<Map> sections = (List<Map>) desk.get('children')
        assert sections.collect { Map node -> node.get('kind') } == ['serviceDeskPortal', 'serviceDeskRequestTypes',
            'serviceDeskQueues', 'serviceDeskSla']
        if (empty) {
            assert sections.every { Map node -> node.get('state') == 'absent' && !node.containsKey('children') }
            assert sections.collect { Map node -> node.get('value') } == [
                'This project carries no customer portal.', 'This service desk offers no request type.',
                'This service desk defines no queue.', 'This service desk measures no SLA.']
            return
        }
        Map portal = sections.first()
        assert portal.get('id') == '18' && portal.get('value') == 'Help & Support'
        Map description = ((List<Map>) portal.get('children')).first()
        assert description.get('value') == (optionalField ? 'No description' : 'For our customers')
        assertRequestTypes(sections[1], form)
        if (hasMetrics) assertSlaMetrics(sections[3])
        else assert sections[3].get('state') == 'unreadable'
        Map queues = sections[2]
        if (optionalField) {
            assert queues.get('state') == 'read'
            Map queue = ((List<Map>) queues.get('children')).first()
            assert ((List<Map>) queue.get('children')).collect { Map node -> node.get('value') } ==
                ['project = DEV', 'No column is configured']
            return
        }
        assert queues.get('state') == 'truncated'
        assert ((List<String>) queues.get('notes')).any { String note -> note.contains('More than 100 queues') }
        Map queue = ((List<Map>) queues.get('children')).first()
        assert queue.get('id') == '22' && queue.get('label') == 'Waiting for support'
        assert ((List<Map>) queue.get('children')).collect { Map node -> node.get('value') } ==
            ['project = DEV', 'key, summary']
    }

    private static void expectSla(JiraProjectRead fixture, URLClassLoader jsm, Plugin plugin, ApplicationUser user, Object desk,
                                  boolean hasMetrics, boolean empty) {
        String pkg = 'com.atlassian.servicedesk.api.sla.metrics.'
        Class service = jsm.loadClass(pkg + 'TimeMetricService')
        expectJsmPlugin(fixture, plugin)
        fixture.expect('Worker.getOSGiComponentInstanceOfType', [service], hasMetrics ? fixture.proxy(service) : null)
        if (!hasMetrics) return
        Class metric = jsm.loadClass(pkg + 'TimeMetric')
        fixture.expect('TimeMetricService.getTimeMetrics', [user, desk], empty ? Collections.emptyList() : [
            getters(metric, [getId: 81, getName: 'First response', isCustomerVisible: true, getCustomFieldId: 862L]),
            getters(metric, [getId: 82, getName: 'Resolution', isCustomerVisible: false, getCustomFieldId: null])])
    }

    private static void assertSlaMetrics(Map sla) {
        assert sla.get('state') == 'read' && sla.get('value') == '2 time metrics'
        assert ((List<String>) sla.get('notes')).first().contains('not exposed by the Service Management API')
        List<Map> metrics = (List<Map>) sla.get('children')
        assert metrics.collect { Map node -> node.get('id') } == ['81', '82']
        assert metrics.collect { Map node -> node.get('label') } == ['First response', 'Resolution']
        assert metrics.collect { Map node -> node.get('value') } == ['visible to customers: yes, custom field 862',
            'visible to customers: no']
    }

    private static void expectJsmQueues(JiraProjectRead fixture, URLClassLoader jsm, Plugin plugin, ApplicationUser user,
                                        boolean empty, boolean noColumns) {
        String api = 'com.atlassian.servicedesk.api.'
        Class service = jsm.loadClass(api + 'queue.QueueService')
        Object builder = fixture.proxy(jsm.loadClass(api + 'queue.QueueQuery$Builder'))
        Object query = getters(jsm.loadClass(api + 'queue.QueueQuery'), [serviceDeskId: 17])
        Object queue = getters(jsm.loadClass(api + 'queue.Queue'), [getId: 22, getName: 'Waiting for support',
            getJql: 'project = DEV', getFields: noColumns ? Collections.emptyList() : ['key', 'summary']])
        Object response = getters(jsm.loadClass(api + 'util.paging.PagedResponse'),
            [getResults: empty ? Collections.emptyList() : [queue], hasNextPage: !empty && !noColumns])
        expectJsmPlugin(fixture, plugin)
        fixture.expect('Worker.getOSGiComponentInstanceOfType', [service], fixture.proxy(service))
        fixture.expect('QueueService.newQueueQueryBuilder', [], builder)
        fixture.expect('Builder.serviceDeskId', [17], builder)
        fixture.expect('Builder.includeIssueCount', [false], builder)
        expectJsmPage(fixture, jsm, plugin, builder)
        fixture.expect('Builder.build', [], query)
        fixture.expect('QueueService.getQueues', [user, query], response)
    }

    private static void expectJsmRequestTypes(JiraProjectRead fixture, URLClassLoader jsm, Plugin plugin,
                                              ApplicationUser user, boolean empty, CustomerFormState form) {
        String pkg = 'com.atlassian.servicedesk.api.requesttype.'
        Class service = jsm.loadClass(pkg + 'RequestTypeService')
        Object builder = fixture.proxy(jsm.loadClass(pkg + 'RequestTypeQuery$Builder'))
        Object query = getters(jsm.loadClass(pkg + 'RequestTypeQuery'), [serviceDesk: Optional.of(17)])
        Object group = getters(jsm.loadClass(pkg + 'RequestTypeGroup'), [getName: 'Access'])
        Object restricted = jsm.loadClass(pkg + 'RequestTypeRestrictionStatus').getField('RESTRICTED').get(null)
        boolean optionalField = form == CustomerFormState.OPTIONAL_FIELD
        Object type = getters(jsm.loadClass(pkg + 'RequestType'), [getId: 23, getName: 'New access',
            getDescription: optionalField ? '' : 'Join a team', getHelpText: optionalField ? 'Ask your team lead first' : null,
            getIssueTypeId: 301L, getGroups: optionalField ? Collections.emptyList() : [group], getRestrictionStatus: restricted])
        Class paged = jsm.loadClass('com.atlassian.servicedesk.api.util.paging.PagedResponse')
        Object response = getters(paged, [getResults: empty ? Collections.emptyList() : [type], hasNextPage: false])
        expectJsmPlugin(fixture, plugin)
        fixture.expect('Worker.getOSGiComponentInstanceOfType', [service], fixture.proxy(service))
        fixture.expect('RequestTypeService.newQueryBuilder', [], builder)
        fixture.expect('Builder.serviceDesk', [17], builder)
        expectJsmPage(fixture, jsm, plugin, builder)
        fixture.expect('Builder.build', [], query)
        fixture.expect('RequestTypeService.getRequestTypes', [user, query], response)
        if (!empty) expectJsmRequestFields(fixture, jsm, plugin, user, form)
    }

    private static void expectJsmRequestFields(JiraProjectRead fixture, URLClassLoader jsm, Plugin plugin,
                                               ApplicationUser user, CustomerFormState form) {
        String pkg = 'com.atlassian.servicedesk.api.field.'
        Class service = jsm.loadClass(pkg + 'RequestTypeFieldService')
        expectJsmPlugin(fixture, plugin)
        fixture.expect('Worker.getOSGiComponentInstanceOfType', [service],
            form == CustomerFormState.MISSING_SERVICE ? null : fixture.proxy(service))
        if (form == CustomerFormState.MISSING_SERVICE) return
        Object builder = fixture.proxy(jsm.loadClass(pkg + 'RequestTypeFieldQuery$Builder'))
        Object query = getters(jsm.loadClass(pkg + 'RequestTypeFieldQuery'), [serviceDesk: 17, requestType: 23])
        Object fieldId = jsm.loadClass(pkg + 'FieldId').getMethod('withId', String).invoke(null, 'customfield_25000')
        Object option = getters(jsm.loadClass(pkg + 'RequestTypeFieldValue'), [label: 'Production'])
        boolean optionalField = form == CustomerFormState.OPTIONAL_FIELD
        Object field = getters(jsm.loadClass(pkg + 'RequestTypeField'), [fieldId: fieldId, name: optionalField ? 'Notes' : 'Environment',
            required: !optionalField, description: optionalField ? '' : 'Target system',
            validValues: optionalField ? Collections.emptyList() : [option]])
        Object meta = form == CustomerFormState.MISSING_METADATA ? null :
            getters(jsm.loadClass(pkg + 'CustomerRequestCreateMeta'), [canRaiseOnBehalfOf: false,
                canAddRequestParticipants: true, requestTypeFields: form == CustomerFormState.EMPTY ? [] : [field]])
        fixture.expect('RequestTypeFieldService.newQueryBuilder', [], builder)
        fixture.expect('Builder.serviceDesk', [17], builder)
        fixture.expect('Builder.requestType', [23], builder)
        fixture.expect('Builder.build', [], query)
        fixture.expect('RequestTypeFieldService.getCustomerRequestCreateMeta', [user, query], meta)
    }

    private static void expectJsmPage(JiraProjectRead fixture, URLClassLoader jsm, Plugin plugin, Object builder) {
        Class page = jsm.loadClass('com.atlassian.servicedesk.api.util.paging.SimplePagedRequest')
        expectJsmPlugin(fixture, plugin)
        fixture.expectMatching('Builder.pagedRequest', { List<?> args ->
            args.size() == 1 && page.isInstance(args.first()) &&
                page.getMethod('getStart').invoke(args.first()) == 0 && page.getMethod('getLimit').invoke(args.first()) == 100
        }, builder)
    }

    private static void assertRequestTypes(Map section, CustomerFormState form) {
        assert section.get('state') == 'read' && section.get('value') == '1 request type'
        Map type = ((List<Map>) section.get('children')).first()
        assert type.get('id') == '23' && type.get('label') == 'New access'
        List<Map> children = (List<Map>) type.get('children')
        assert children.collect { Map node -> node.get('label') } == ['Description', 'Help text', 'Raises issue type',
            'Portal groups', 'Visibility', 'Fields on the customer form']
        assert children[2].get('id') == '301' && children[2].get('value') == 'Issue type 301'
        assert children[4].get('value') == 'RESTRICTED'
        Map customerForm = children[5]
        if (form == CustomerFormState.OPTIONAL_FIELD) {
            assert children[0].get('state') == 'absent' && children[0].get('value') == 'No description'
            assert children[1].get('value') == 'Ask your team lead first'
            assert children[3].get('state') == 'absent' && children[3].get('value') == 'In no portal group'
            Map optional = ((List<Map>) customerForm.get('children')).first()
            assert optional.get('label') == 'Notes' && optional.get('value') == 'optional'
            return
        }
        assert children[0].get('value') == 'Join a team' && children[1].get('state') == 'absent'
        assert children[3].get('value') == 'Access'
        if (form == CustomerFormState.MISSING_SERVICE || form == CustomerFormState.MISSING_METADATA) {
            assert customerForm.get('state') == 'unreadable' && !customerForm.containsKey('children')
            String reason = ((List<String>) customerForm.get('diagnostics')).first()
            assert reason.startsWith(form == CustomerFormState.MISSING_SERVICE ? 'RequestTypeFieldService could not be obtained' :
                'The customer form of this request type could not be read.')
            return
        }
        if (form == CustomerFormState.EMPTY) {
            assert customerForm.get('state') == 'absent' && !customerForm.containsKey('children')
            assert customerForm.get('value') == 'The customer form asks for no field (raise on behalf of: no, add participants: yes)'
            return
        }
        assert customerForm.get('value') == '1 field, raise on behalf of: no, add participants: yes'
        Map field = ((List<Map>) customerForm.get('children')).first()
        assert field.get('label') == 'Environment' && field.get('value') == 'required - Target system - values: Production'
    }

    private static void expectJsmPlugin(JiraProjectRead fixture, Plugin plugin) {
        fixture.expect('Worker.getComponent', [PluginAccessor], fixture.proxy(PluginAccessor))
        fixture.expect('PluginAccessor.getPlugin', ['com.atlassian.servicedesk'], plugin)
    }

    private static void assertIssueSecurity(RestFixture rest, CustomEndpointDelegate script) {
        Map configured = issueSecurity(rest, script, 31L, false, true)
        assert configured.get('id') == '71' && configured.get('label') == 'Issue security: Confidentiality'
        assert configured.get('value') == 'Internal visibility'
        List<Map> children = (List<Map>) configured.get('children')
        assert children.collect { Map node -> node.get('kind') } == ['issueSecurityDefault', 'issueSecurityLevel', 'issueSecurityLevel']
        assert children[0].get('id') == '31' && children[0].get('value') == 'Internal'
        assert children[1].get('id') == '31' && children[1].get('value') == 'default for new issues - Restricted to delivery'
        List<Map> grants = (List<Map>) children[1].get('children')
        assert grants.collect { Map node -> node.get('label') } == ['reporter', 'custom-holder', 'group', 'group', 'group', 'group']
        assert !grants[0].containsKey('value')
        assert grants[1].get('value') == 'External approvers'
        assert ((List<String>) grants[1].get('notes')).first().contains('raw type and parameter are shown')
        assertGroupGrants(grants.drop(2))
        assert children[2].get('id') == '32'
        assert ((List<Map>) children[2].get('children')).first().get('state') == 'absent'

        assert defaultSecurityNode(issueSecurity(rest, script, null, false)).get('state') == 'absent'
        Map stale = defaultSecurityNode(issueSecurity(rest, script, 99L, false))
        assert stale.get('id') == '99' && stale.get('value') == 'level 99, which this scheme does not define'
        Map failed = issueSecurity(rest, script, new IllegalStateException('default inaccessible'), false)
        assert defaultSecurityNode(failed).get('state') == 'unreadable'
        assert ((List<String>) failed.get('diagnostics')).first().contains('default inaccessible')
        Map missingLevels = issueSecurity(rest, script, null, true)
        assert defaultSecurityNode(missingLevels).get('kind') == 'issueSecurityLevel'
        assert ((List<String>) missingLevels.get('diagnostics')).first().contains('levels inaccessible')
    }

    private static void assertIssueSecurityUserGrants(RestFixture rest, CustomEndpointDelegate script) {
        Deque<String> expected = new ArrayDeque<String>(['key:current-id', 'key:legacy-name', 'name:legacy-name',
            'key:retired', 'name:retired', 'key:directory-only'])
        ApplicationUser current = getters(ApplicationUser, [getDisplayName: 'Current reviewer', getName: 'current-reviewer'])
        ApplicationUser legacy = getters(ApplicationUser, [getDisplayName: 'Legacy reviewer', getName: 'legacy-name'])
        ApplicationUser directoryOnly = getters(ApplicationUser, [getDisplayName: ' ', getName: 'directory-reviewer'])
        BiFunction<String, String, ApplicationUser> resolver = { String kind, String token ->
            String operation = kind + ':' + token
            assert expected.pollFirst() == operation: operation
            if (operation == 'key:current-id') return current
            if (operation == 'name:legacy-name') return legacy
            if (operation == 'key:directory-only') return directoryOnly
            return null
        } as BiFunction<String, String, ApplicationUser>
        List<SchemeEntity> extra = ['current-id', 'legacy-name', 'retired', 'directory-only'].collect { String token ->
            new SchemeEntity('user', token, 31L)
        }
        try (AutoCloseable scope = Users.install(resolver)) {
            Map scheme = issueSecurity(rest, script, 31L, false, false, extra)
            Map level = nodesOfKind(scheme, 'issueSecurityLevel').first()
            List<Map> userGrants = nodesOfKind(level, 'grant').findAll { Map node -> node.get('label') == 'user' }
            assert userGrants.collect { Map node -> node.get('value') } ==
                ['Current reviewer (current-reviewer)', 'Legacy reviewer (legacy-name)', 'retired', 'directory-reviewer']
            assert expected.isEmpty(): expected
        }
    }

    private static Map defaultSecurityNode(Map scheme) {
        return ((List<Map>) scheme.get('children')).first()
    }

    private static Map issueSecurity(RestFixture rest, CustomEndpointDelegate script, Object defaultResult, boolean levelsFail,
                                     boolean includeGroups = false, List<SchemeEntity> extra = Collections.emptyList()) {
        List<SchemeEntity> grants = [new SchemeEntity('reporter', null, 31L), new SchemeEntity('custom-holder', 'External approvers', 31L)]
        grants.addAll(extra)
        if (includeGroups) {
            grants.addAll(['operators', 'empty-group', 'listing-failed', 'release-captains'].collect { String group -> new SchemeEntity('group', group, 31L) })
        }
        Scheme scheme = new Scheme(71L, 'IssueSecurityScheme', 'Confidentiality', 'Internal visibility', grants)
        List<IssueSecurityLevel> levels = [
            getters(IssueSecurityLevel, [getId: 31L, getName: 'Internal', getDescription: 'Restricted to delivery']),
            getters(IssueSecurityLevel, [getId: 32L, getName: 'Executive', getDescription: null])]
        return sections(rest, script, false, 'software', null, { JiraProjectRead fixture, Project project ->
            fixture.expect('Worker.getComponent', [IssueSecuritySchemeManager], fixture.proxy(IssueSecuritySchemeManager))
            fixture.expect('SchemeManager.getSchemeFor', [project], scheme)
            fixture.expect('Worker.getComponent', [IssueSecurityTypeManager], null)
            fixture.expect('Worker.getComponent', [IssueSecurityLevelManager], fixture.proxy(IssueSecurityLevelManager))
            fixture.expect('IssueSecurityLevelManager.getIssueSecurityLevels', [71L],
                levelsFail ? new IllegalStateException('levels inaccessible') : levels)
            if (!levelsFail) fixture.expect('IssueSecurityLevelManager.getDefaultSecurityLevel', [project], defaultResult)
            if (includeGroups) expectGroupReads(fixture)
        }).get('issueSecurityScheme')
    }

    private static void expectGroupReads(JiraProjectRead fixture) {
        GroupManager manager = fixture.proxy(GroupManager)
        List<ApplicationUser> members = (1..25).collect { int n ->
            getters(ApplicationUser, [getDisplayName: "Operator ${n}".toString(), getName: "operator${n}".toString(), isActive: n != 2])
        }
        Page page = getters(Page, [getValues: members])
        Page small = getters(Page, [getValues: [members.first()]])
        for (String group : ['operators', 'empty-group', 'listing-failed', 'release-captains']) {
            fixture.expect('Worker.getComponent', [GroupManager], manager)
            int count = group == 'empty-group' ? 0 : group == 'release-captains' ? 1 : 80
            fixture.expect('GroupManager.getUsersInGroupCount', [group], count)
            if (group == 'empty-group') continue
            String expectedGroup = group
            fixture.expectMatching('GroupManager.getUsersInGroup', { List<?> args ->
                args.size() == 3 && args[0] == expectedGroup && args[1] == true && args[2] instanceof PageRequest &&
                    ((PageRequest) args[2]).getStart() == 0L && ((PageRequest) args[2]).getLimit() == 25
            }, group == 'operators' ? page : group == 'release-captains' ? small : null)
        }
    }

    private static void assertGroupGrants(List<Map> grants) {
        assert grants.collect { Map row -> row.get('value') } == ['operators', 'empty-group', 'listing-failed', 'release-captains']
        List<Map> groups = grants.collect { Map row -> ((List<Map>) row.get('children')).first() }
        assert groups.collect { Map row -> row.get('state') } == ['truncated', 'absent', 'unreadable', 'read']
        assert groups[0].get('value') == '80 members'
        assert ((List<String>) groups[0].get('notes')).first().contains('Only the first 25 of 80 members are listed')
        List<Map> people = (List<Map>) groups[0].get('children')
        assert people.size() == 25
        assert people[0].get('label') == 'Operator 1 (operator1)' && people[0].get('value') == 'active'
        assert people[1].get('label') == 'Operator 2 (operator2)' && people[1].get('value') == 'inactive'
        Map complete = groups.last()
        assert complete.get('value') == '1 member' && !complete.containsKey('notes')
        assert nodesOfKind(complete, 'grantGroupMember').collect { Map row -> row.get('label') } == ['Operator 1 (operator1)']
    }

    private static JiraProjectRead fullProjectFixture(String projectType, Closure serviceDesk, Closure issueSecurity,
                                                       boolean hasFormConfiguration, List<String> propertyKeys = null,
                                                       boolean importedReferences = false, Closure fieldInventory = null,
                                                       Closure workflowInventory = null, String metadataFailure = null) {
        JiraProjectRead fixture = new JiraProjectRead()
        fixture.readHeader(false)
        ProjectTypeKey type = projectType == null ? null : new ProjectTypeKey(projectType)
        ApplicationUser formerLead = hasFormConfiguration || metadataFailure == 'access' ? getters(ApplicationUser,
            [getDisplayName: 'Former lead', getName: 'former-lead', isActive: false]) : null
        IllegalStateException unreadable = new IllegalStateException('Project metadata cannot be read')
        ProjectCategory category = hasFormConfiguration ? getters(ProjectCategory, [getId: 12L, getName: 'Engineering']) : null
        Avatar avatar = hasFormConfiguration ? getters(Avatar, [getId: 13L, isSystemAvatar: false, getFileName: 'delivery.png']) : null
        Project project = getters(Project, [getId: 54L, getKey: 'DEV', getName: 'Development',
            getOriginalKey: hasFormConfiguration ? 'FORMER' : 'DEV', getDescription: 'Development project', getUrl: null, getEmail: null,
            getProjectLead: metadataFailure == 'lead' ? unreadable : formerLead, getAssigneeType: 0L,
            getProjectTypeKey: metadataFailure == 'lead' ? unreadable : type,
            getProjectCategoryObject: category, getAvatar: avatar, getCreatedAt: hasFormConfiguration ? new java.sql.Timestamp(0L) : null,
            getLastUpdatedAt: hasFormConfiguration ? new java.sql.Timestamp(1000L) : null,
            getLastUpdatedBy: formerLead, isArchived: hasFormConfiguration, getArchivedBy: formerLead, getArchivedDate: new Date(2000L)])
        // Qualify successful sections alongside a failed read. Unrelated services are
        // explicitly absent; an unexpected lookup or write fails the fixture.
        fixture.expect('ProjectManager.getProjectObjByKeyIgnoreCase', ['dev'], project)
        if (hasFormConfiguration || metadataFailure == 'access') {
            fixture.expect('Worker.getComponent', [ApplicationRoleManager], fixture.proxy(ApplicationRoleManager))
            fixture.expect('ApplicationRoleManager.getRolesForUser', [formerLead],
                metadataFailure == 'access' ? unreadable : Collections.emptySet())
        }
        if (type != null && metadataFailure != 'lead') {
            fixture.expect('Worker.getComponent', [ProjectTypeManager], hasFormConfiguration ? fixture.proxy(ProjectTypeManager) : null)
            if (hasFormConfiguration) {
                fixture.expect('ProjectTypeManager.getByKey', [type], RegistryOption.some(new ProjectType(type, 'Software', 'description', '', 1)))
            }
        }
        fixture.expect('Worker.getComponent', [JiraAuthenticationContext],
            hasFormConfiguration ? fixture.proxy(JiraAuthenticationContext) : null)
        if (hasFormConfiguration) fixture.expect('JiraAuthenticationContext.getI18nHelper', [], fixture.proxy(I18nHelper))
        IssueTypeSchemeManager typeManager = fixture.proxy(IssueTypeSchemeManager)
        IssueType task = issueType('task', 'Task', false, 'Work to be delivered')
        List<IssueType> issueTypes = [task, issueType('story', 'Story', false, null),
            issueType('orphan', 'Unmapped', true, 'Child of another issue'), issueType('failed', 'Unavailable', false, null)]
        expectIssueTypes(fixture, project, typeManager, issueTypes, hasFormConfiguration)
        if (importedReferences) {
            expectImportedScreens(fixture, project, task)
            expectImportedLayouts(fixture, project, typeManager, issueTypes)
        } else {
            expectScreens(fixture, project, hasFormConfiguration)
            expectFieldLayouts(fixture, project, typeManager, issueTypes, hasFormConfiguration)
        }
        if (fieldInventory == null) expectCustomFields(fixture, project, task, hasFormConfiguration)
        else fieldInventory.call(fixture, project)
        expectPriorities(fixture, project, hasFormConfiguration, importedReferences)
        if (workflowInventory == null) expectWorkflow(fixture, project, typeManager, task, hasFormConfiguration)
        else workflowInventory.call(fixture, project)
        if (importedReferences) expectImportedGrants(fixture, project)
        else {
            expectPermissions(fixture, project, hasFormConfiguration)
            expectNotifications(fixture, project, hasFormConfiguration)
        }
        if (issueSecurity == null) fixture.expect('Worker.getComponent', [IssueSecuritySchemeManager], null)
        else issueSecurity.call(fixture, project)
        expectRoles(fixture, project, hasFormConfiguration)
        fixture.expect('Worker.getComponent', [VersionManager], fixture.proxy(VersionManager))
        List<Version> releases = importedReferences ? [getters(Version, [getId: 104L, getName: 'Migration cutover',
            isReleased: false, isArchived: false, getSequence: null, getDescription: null,
            getStartDate: Date.parse('yyyy-MM-dd', '2025-04-02'), getReleaseDate: Date.parse('yyyy-MM-dd', '2025-04-05')])] :
            [version(101L, 'Next', false, false, 4L, 'Current release train'),
             version(102L, 'Last', true, false, null, null), version(103L, 'Parked', false, true, null, null)]
        fixture.expect('VersionManager.getVersions', [54L], releases)
        expectComponents(fixture, hasFormConfiguration)
        if (hasFormConfiguration && propertyKeys == null) propertyKeys = ['delivery.context', 'release.channel']
        fixture.expect('Worker.getComponent', [JsonEntityPropertyManager], propertyKeys != null ? fixture.proxy(JsonEntityPropertyManager) : null)
        if (propertyKeys != null) {
            fixture.expect('JsonEntityPropertyManager.findKeys', [EntityPropertyType.PROJECT_PROPERTY.getDbEntityName(), 54L],
                propertyKeys)
        }
        if (serviceDesk != null) serviceDesk.call(fixture, project)
        else if (metadataFailure == 'lead') {
            fixture.expect('Worker.getComponent', [PluginAccessor], fixture.proxy(PluginAccessor))
            fixture.expect('PluginAccessor.getPlugin', ['com.atlassian.servicedesk'], null)
        }
        return fixture
    }

    private static void assertProjectMetadataReadFailures(RestFixture rest, CustomEndpointDelegate script) {
        JiraProjectRead access = fullProjectFixture('software', null, null, false, null, false, null, null, 'access')
        Map details = detailSections(rest, script, access, false).get('projectDetails')
        Map lead = nodesOfKind(details, 'projectField').find { Map node -> node.get('label') == 'Lead' }
        assert lead.get('value') == 'Former lead (former-lead)'
        Map license = nodesOfKind(lead, 'projectField').first()
        assert license.get('label') == 'Lead application access' && license.get('state') == 'unreadable'
        assert license.get('diagnostics') == ['Read failed: IllegalStateException']

        JiraProjectRead unavailable = fullProjectFixture(null, null, null, false, null, false, null, null, 'lead')
        Map<String, Map> partial = detailSections(rest, script, unavailable, false)
        details = partial.get('projectDetails')
        List<Map> failures = nodesOfKind(details, 'projectField').findAll { Map row -> row.get('state') == 'unreadable' }
        assert failures.collect { Map row -> row.get('label') } == ['Lead', 'Project type']
        assert failures.every { Map row -> row.get('diagnostics') == ['Read failed: IllegalStateException'] }
        assert nodesOfKind(details, 'projectField').any { Map row -> row.get('label') == 'Name' && row.get('value') == 'Development' }
        assert partial.serviceDesk.get('state') == 'absent'
        assert partial.serviceDesk.get('notes').toString().contains('The project type could not be read')
    }

    private static Map<String, Map> sections(RestFixture rest, CustomEndpointDelegate script, boolean includeInactive,
                                             String projectType = 'software', Closure serviceDesk = null, Closure issueSecurity = null,
                                             boolean hasFormConfiguration = false) {
        JiraProjectRead fixture = fullProjectFixture(projectType, serviceDesk, issueSecurity, hasFormConfiguration)
        return detailSections(rest, script, fixture, includeInactive)
    }

    private static Map<String, Map> detailSections(RestFixture rest, CustomEndpointDelegate script,
                                                   JiraProjectRead fixture, boolean includeInactive) {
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

    private static void assertInventoryBoundaries(RestFixture rest, CustomEndpointDelegate script) {
        Map<String, Map> detached = migratedInventory(rest, script, false)
        Map<String, Map> vacant = migratedInventory(rest, script, true)
        Map<String, Map> incomplete = migratedInventory(rest, script, true, true)
        assert incomplete.workflowScheme.get('state') == 'unreadable'
        assert incomplete.workflowScheme.get('diagnostics') == ['The workflow managers are not available in this instance.']
        assertChild(incomplete.priorityScheme, 'priority', 'unreadable', 'The scheme carries no configuration, so its priorities were not read.')
        assertChild(incomplete.issueSecurityScheme, 'issueSecurityLevel', 'absent', 'The scheme defines no level, or the levels could not be read.')
        for (String kind : ['issueTypeScreenScheme', 'priorityScheme', 'permissionScheme', 'notificationScheme', 'issueSecurityScheme']) {
            assert detached[kind].get('state') == 'absent': kind
            assert !detached[kind].containsKey('children'): kind
            assert vacant[kind].get('state') == 'read': kind
        }
        assert detached.workflowScheme.get('state') == 'absent'
        assert vacant.workflowScheme.get('diagnostics') == [
            'The explicit workflow layers could not be read: Read failed: IllegalStateException - mapping index unavailable',
            'The default workflow could not be read: Read failed: IllegalStateException - default mapping unavailable']
        assertChild(vacant.workflowScheme, 'workflowSchemeDraft', 'unreadable', 'The scheme reports a draft that could not be read.')
        assertChild(vacant.workflowScheme, 'workflowLayer', 'absent', 'No default workflow, or it could not be read')
        assertChild(vacant.issueTypeScheme, 'issueTypeDefault', 'absent', 'No default issue type, or it could not be read')
        assertChild(vacant.issueTypeScheme, 'issueType', 'absent', 'The scheme contains no issue type.')
        assertChild(vacant.issueTypeScreenScheme, 'issueTypeScreenSchemeEntry', 'absent', 'The scheme has no entry, not even a default.')
        assertChild(vacant.priorityScheme, 'priority', 'absent', 'The scheme offers no priority.')
        assertChild(vacant.permissionScheme, 'permission', 'absent', 'The scheme grants nothing to anybody.')
        assertChild(vacant.notificationScheme, 'event', 'absent', 'The scheme notifies nobody about anything.')
        assertChild(vacant.issueSecurityScheme, 'issueSecurityLevel', 'absent', 'The scheme defines no level, or the levels could not be read.')
        assert detached.fieldConfigurationScheme.get('value') == 'No scheme is associated, so every issue type uses the system default.'
        assert nodesOfKind(detached.fieldConfigurationScheme, 'fieldConfiguration').first().get('state') == 'unreadable'
        assert detached.customFields.get('state') == 'unreadable'
        assert vacant.customFields.get('value') == 'No custom field is in scope for this project.'
        assert vacant.projectRoles.get('state') == 'absent'
        assert vacant.versions.get('value') == 'This project has no version.'
        assert vacant.components.get('value') == 'This project has no component.'
        assert detached.versions.get('state') == 'unreadable' && detached.components.get('state') == 'unreadable'
        assertMigrationMetadata(detached.projectDetails, vacant.projectDetails)
    }

    private static void assertChild(Map parent, String kind, String state, String message) {
        List<Map> matches = nodesOfKind(parent, kind)
        assert matches.size() == 1: kind
        assert matches.first().get('state') == state: matches
        if (state == 'unreadable') assert matches.first().get('diagnostics') == [message]
        else assert matches.first().get('value') == message
        assert !matches.first().containsKey('children')
    }

    private static Map<String, Map> migratedInventory(RestFixture rest, CustomEndpointDelegate script, boolean vacant,
                                                      boolean incomplete = false) {
        JiraProjectRead fixture = new JiraProjectRead()
        fixture.readHeader(false)
        Project project = migrationProject(fixture, vacant)
        IssueTypeSchemeManager types = fixture.proxy(IssueTypeSchemeManager)
        fixture.expect('Worker.getComponent', [IssueTypeSchemeManager], vacant ? types : null)
        if (vacant) {
            fixture.expect('IssueTypeSchemeManager.getConfigScheme', [project], getters(FieldConfigScheme,
                [getId: 56L, getName: 'Imported types', getDescription: null]))
            fixture.expect('IssueTypeSchemeManager.getDefaultIssueType', [project], null)
            fixture.expect('IssueTypeSchemeManager.getIssueTypesForProject', [project], Collections.emptyList())
        }
        fixture.expect('Worker.getComponent', [IssueTypeScreenSchemeManager], fixture.proxy(IssueTypeScreenSchemeManager))
        fixture.expect('IssueTypeScreenSchemeManager.getIssueTypeScreenScheme', [project], vacant ? getters(IssueTypeScreenScheme,
            [getId: 57L, getName: 'Imported screens', getDescription: null, getEntities: Collections.emptyList()]) : null)
        fixture.expect('Worker.getComponent', [FieldLayoutManager], fixture.proxy(FieldLayoutManager))
        fixture.expect('FieldLayoutManager.getFieldConfigurationScheme', [project], vacant ? getters(FieldConfigurationScheme,
            [getId: 58L, getName: 'Imported fields', getDescription: null]) : null)
        fixture.expect('Worker.getComponent', [IssueTypeSchemeManager], vacant ? types : null)
        if (vacant) fixture.expect('IssueTypeSchemeManager.getIssueTypesForProject', [project], Collections.emptyList())
        fixture.expect('Worker.getComponent', [CustomFieldManager], fixture.proxy(CustomFieldManager))
        fixture.expect('Worker.getComponent', [OptionsManager], fixture.proxy(OptionsManager))
        if (vacant) fixture.expect('CustomFieldManager.getCustomFieldObjects', [54L, []], Collections.emptyList())
        expectMigratedSchemes(fixture, project, vacant, incomplete)
        fixture.expect('Worker.getComponent', [ProjectRoleManager], fixture.proxy(ProjectRoleManager))
        fixture.expect('ProjectRoleManager.getProjectRoles', [], Collections.emptyList())
        fixture.expect('Worker.getComponent', [VersionManager], vacant ? fixture.proxy(VersionManager) : null)
        if (vacant) fixture.expect('VersionManager.getVersions', [54L], Collections.emptyList())
        fixture.expect('Worker.getComponent', [ProjectComponentManager], vacant ? fixture.proxy(ProjectComponentManager) : null)
        if (vacant) fixture.expect('ProjectComponentManager.findAllForProject', [54L], Collections.emptyList())
        fixture.expect('Worker.getComponent', [JsonEntityPropertyManager], null)
        return detailSections(rest, script, fixture, true)
    }

    private static void expectMigratedSchemes(JiraProjectRead fixture, Project project, boolean vacant, boolean incomplete) {
        fixture.expect('Worker.getComponent', [PrioritySchemeManager], fixture.proxy(PrioritySchemeManager))
        FieldConfigScheme priority = getters(FieldConfigScheme, [getId: 60L, getName: 'Imported priorities', getDescription: null])
        fixture.expect('PrioritySchemeManager.getScheme', [project], vacant ? priority : null)
        if (vacant) {
            FieldConfig config = getters(FieldConfig, [getId: 61L])
            fixture.expect('PrioritySchemeManager.isDefaultScheme', [priority], false)
            fixture.expect('PrioritySchemeManager.getFieldConfigForDefaultMapping', [priority], incomplete ? null : config)
            if (!incomplete) fixture.expect('PrioritySchemeManager.getOptions', [config], Collections.emptyList())
        }
        fixture.expect('Worker.getComponent', [WorkflowSchemeManager], fixture.proxy(WorkflowSchemeManager))
        fixture.expect('Worker.getComponent', [WorkflowManager], incomplete ? null : fixture.proxy(WorkflowManager))
        AssignableWorkflowScheme workflow = getters(AssignableWorkflowScheme, [getId: 62L, getName: 'Imported workflows',
            getDescription: null, getMappings: new IllegalStateException('mapping index unavailable'),
            getActualDefaultWorkflow: new IllegalStateException('default mapping unavailable')])
        if (!incomplete) fixture.expect('WorkflowSchemeManager.getWorkflowSchemeObj', [project], vacant ? workflow : null)
        if (vacant && !incomplete) {
            fixture.expect('WorkflowSchemeManager.hasDraft', [workflow], true)
            fixture.expect('WorkflowSchemeManager.getDraftForParent', [workflow], null)
        }
        fixture.expect('Worker.getComponent', [PermissionSchemeManager], fixture.proxy(PermissionSchemeManager))
        fixture.expect('SchemeManager.getSchemeFor', [project], vacant ? new Scheme(63L, 'PermissionScheme', 'No grants', null, []) : null)
        if (vacant) fixture.expect('Worker.getComponent', [PermissionTypeManager], null)
        fixture.expect('Worker.getComponent', [NotificationSchemeManager], fixture.proxy(NotificationSchemeManager))
        fixture.expect('SchemeManager.getSchemeFor', [project], vacant ? new Scheme(64L, 'NotificationScheme', 'No recipients', null, []) : null)
        if (vacant) {
            fixture.expect('Worker.getComponent', [NotificationTypeManager], null)
            fixture.expect('Worker.getComponent', [EventTypeManager], null)
        }
        fixture.expect('Worker.getComponent', [IssueSecuritySchemeManager], fixture.proxy(IssueSecuritySchemeManager))
        fixture.expect('SchemeManager.getSchemeFor', [project], vacant ? new Scheme(65L, 'IssueSecurityScheme', 'No levels', null, []) : null)
        if (vacant) {
            fixture.expect('Worker.getComponent', [IssueSecurityTypeManager], null)
            fixture.expect('Worker.getComponent', [IssueSecurityLevelManager], incomplete ? null : fixture.proxy(IssueSecurityLevelManager))
            if (!incomplete) fixture.expect('IssueSecurityLevelManager.getIssueSecurityLevels', [65L], Collections.emptyList())
        }
    }

    private static Project migrationProject(JiraProjectRead fixture, boolean vacant) {
        ProjectTypeKey type = new ProjectTypeKey('software')
        ApplicationUser lead = getters(ApplicationUser, [getDisplayName: 'Delivery lead', getName: 'delivery-lead', isActive: true])
        IllegalStateException unavailable = new IllegalStateException('migration record unavailable')
        Project project = getters(Project, [getId: 54L, getKey: 'DEV', getName: 'Development', getUrl: null,
            getDescription: 'Migrated project', getOriginalKey: vacant ? null : unavailable,
            getEmail: vacant ? 'delivery@localhost' : unavailable, getProjectLead: lead,
            getAssigneeType: vacant ? 0L : unavailable, getProjectTypeKey: type,
            getProjectCategoryObject: vacant ? null : unavailable,
            getAvatar: vacant ? getters(Avatar, [getId: 13L, isSystemAvatar: true]) : unavailable,
            getCreatedAt: vacant ? null : unavailable, getLastUpdatedAt: vacant ? null : unavailable,
            getLastUpdatedBy: null, isArchived: vacant ? true : unavailable, getArchivedBy: null, getArchivedDate: null])
        fixture.expect('ProjectManager.getProjectObjByKeyIgnoreCase', ['dev'], project)
        fixture.expect('Worker.getComponent', [ApplicationRoleManager], vacant ? fixture.proxy(ApplicationRoleManager) : null)
        if (vacant) fixture.expect('ApplicationRoleManager.getRolesForUser', [lead],
            [getters(ApplicationRole, [getName: 'Jira Software'])] as Set)
        fixture.expect('Worker.getComponent', [ProjectTypeManager], fixture.proxy(ProjectTypeManager))
        fixture.expect('ProjectTypeManager.getByKey', [type], vacant ? RegistryOption.none() : unavailable)
        fixture.expect('Worker.getComponent', [JiraAuthenticationContext], vacant ? null : unavailable)
        return project
    }

    private static void assertMigrationMetadata(Map detached, Map vacant) {
        List<Map> missing = nodesOfKind(detached, 'projectField').findAll { Map field -> field.get('state') == 'unreadable' }
        assert missing.collect { Map field -> field.get('label') } ==
            ['Original key', 'Project email', 'Default assignee', 'Category', 'Avatar', 'Created', 'Last updated', 'Archived']
        assert missing.every { Map field -> field.get('diagnostics') == ['Read failed: IllegalStateException'] }
        Map before = nodesOfKind(detached, 'projectField').find { Map field -> field.get('label') == 'Lead' }
        assertChild(before, 'projectField', 'unreadable', 'ApplicationRoleManager is not available in this instance.')
        Map type = nodesOfKind(detached, 'projectField').find { Map field -> field.get('label') == 'Project type' }
        assert type.get('value') == 'software'
        assert type.get('diagnostics') == ['The readable project type name could not be resolved: IllegalStateException. The raw key is shown.']
        Map<String, Map> restored = new LinkedHashMap<String, Map>()
        for (Map field : nodesOfKind(vacant, 'projectField')) restored.put((String) field.get('label'), field)
        assert !restored.containsKey('Original key')
        assert restored.get('Project email').get('value') == 'delivery@localhost'
        assert restored.get('Avatar').get('value') == 'a system avatar'
        assert restored.get('Project type').get('value') == 'software'
        assertChild(restored.get('Lead'), 'projectField', 'read', 'Jira Software')
        assert nodesOfKind(restored.get('Archived'), 'projectField').collect { Map row -> row.get('label') } == ['Archived by', 'Archived on']
        assert nodesOfKind(restored.get('Archived'), 'projectField').collect { Map row -> row.get('value') } == ['\u2014', '\u2014']
    }

    private static void assertPickerExportHistory(RestFixture rest, CustomEndpointDelegate script) {
        String partial = pickerWithHistory(rest, script, true)
        assert partial.contains('The export log could not be read for 1 project(s)')
        assert partial.contains('OPS: IllegalStateException')
        String healthy = pickerWithHistory(rest, script, false)
        assert !healthy.contains('The export log could not be read')
    }

    private static String pickerWithHistory(RestFixture rest, CustomEndpointDelegate script, boolean storageFailure) {
        JiraProjectRead fixture = new JiraProjectRead()
        fixture.readHeader(false)
        fixture.expect('ProjectManager.getProjectObjects', [], [getters(Project, [getKey: 'DEV', getName: 'Delivery']),
            getters(Project, [getKey: 'OPS', getName: 'Operations']), getters(Project, [getKey: 'LAB', getName: 'Laboratory'])])
        fixture.expect('Worker.getOSGiComponentInstanceOfType', [PluginSettingsFactory], fixture.proxy(PluginSettingsFactory))
        fixture.expect('PluginSettingsFactory.createGlobalSettings', [], fixture.proxy(PluginSettings))
        fixture.expect('PluginSettings.get', ['cfcon.cfgexport.jira.DEV'], groovy.json.JsonOutput.toJson(
            [v: 1, product: 'jira', key: 'DEV', exportedAt: '2026-01-17 12:15 UTC', by: 'exporter',
             target: 'Delivery Docs', spaceKey: 'ENG', title: 'Prior & version', parentTitle: 'Projects']))
        fixture.expect('PluginSettings.get', ['cfcon.cfgexport.jira.LAB'], null)
        fixture.expect('PluginSettings.get', ['cfcon.cfgexport.jira.OPS'], storageFailure ? new IllegalStateException('log unavailable') : null)
        RestFixture.Reply reply = send(rest, script, fixture, Collections.emptyMap())
        assert reply.status() == 200 && reply.type().startsWith('text/html')
        String page = reply.entity().toString()
        assert page.count('Prior &amp; version') == 1
        assert page.contains('2026-01-17 12:15 UTC') && page.contains('exporter')
        assert page.contains('?project=LAB') && page.contains('?project=OPS')
        return page
    }

    private static void assertMigratedReferenceResolution(RestFixture rest, CustomEndpointDelegate script) {
        Map<String, Map> report = detailSections(rest, script,
            fullProjectFixture('software', null, null, true, null, true), false)
        Map screens = report.issueTypeScreenScheme
        assert screens.get('value') == '1 screen scheme, 0 screens, 3 issue type entries'
        assert screens.get('diagnostics') == ['The screen scheme for issue type deleted could not be read: Read failed: IllegalStateException - screen unavailable']
        Map screen = nodesOfKind(screens, 'screenScheme').first()
        assert nodesOfKind(screen, 'appliesTo').first().get('value') == 'Task'
        assertChild(screen, 'screenSchemeItem', 'absent', 'The screen scheme maps no operation.')
        assert nodesOfKind(screens, 'issueTypeScreenSchemeEntry').first().get('value') == 'Default (every other issue type)'
        List<Map> layouts = nodesOfKind(report.fieldConfigurationScheme, 'fieldConfiguration')
        assert layouts.collect { Map row -> row.get('label') } == ['Field configuration: System Default Field Configuration', 'Field configuration: Unfinished', 'Field configuration']
        assert !layouts[0].containsKey('deepLink')
        assert layouts[0].get('linkNote').toString().contains('The system default has no id to link to.')
        List<Map> fields = nodesOfKind(layouts[0], 'fieldBehaviour')
        assert fields.collect { Map row -> row.get('label') } == ['description', 'Summary', 'unknown field']
        assert fields.collect { Map row -> row.get('value') } == [
            'optional, visible, renderer Wiki style (wiki-renderer)', 'required, visible, renderer retired-renderer',
            'optional, visible, renderer app-renderer']
        assertChild(layouts[1], 'fieldBehaviour', 'absent', 'The configuration lists no field.')
        assertChild(report.priorityScheme, 'priorityDefault', 'absent', 'The scheme names no default priority.')
        List<Map> permissions = nodesOfKind(report.permissionScheme, 'permission')
        assert permissions.collect { Map row -> row.get('label') } ==
            ['unknown permission', 'APP_APPROVE', 'APP_AUDIT', 'APP_EXPORT', 'APP_REVIEW', 'BROWSE_PROJECTS', 'EDIT_ISSUES']
        Map browse = permissions.find { Map permission -> permission.get('label') == 'BROWSE_PROJECTS' }
        Map grant = nodesOfKind(browse, 'grant').first()
        assert grant.get('value') == 'retired-reviewers'
        assertChild(grant, 'grantGroupMembers', 'unreadable', 'GroupManager is not available, so the members were not read.')
        List<Map> events = nodesOfKind(report.notificationScheme, 'event')
        assert events.collect { Map row -> row.get('label') } == ['event 961', 'event 987']
        assert nodesOfKind(events[0], 'grant').first().get('value') == '27'
        assert nodesOfKind(events[1], 'grant').first().get('value') == 'Migration mailbox'
        List<Map> versions = nodesOfKind(report.versions, 'version')
        assert versions.size() == 1 && versions.first().get('id') == '104'
        assert versions.first().get('value') == 'unreleased, starts 2025-04-02, due 2025-04-05'
        assert nodesOfKind(report.versions, 'filtered').isEmpty()
    }

    private static void assertCompleteScreenMappings(CustomEndpointDelegate script) {
        JiraProjectRead jira = new JiraProjectRead()
        Project project = getters(Project, [getKey: 'DEV'])
        IssueType incident = getters(IssueType, [getName: 'Incident'])
        FieldScreenScheme screens = getters(FieldScreenScheme, [getId: 811L, getName: 'Service screens',
            getDescription: null, getFieldScreenSchemeItems: Collections.emptyList()])
        List<IssueTypeScreenSchemeEntity> entries = [
            getters(IssueTypeScreenSchemeEntity, [getIssueTypeId: '17', getIssueTypeObject: incident, getFieldScreenScheme: screens]),
            getters(IssueTypeScreenSchemeEntity, [getIssueTypeId: null, getIssueTypeObject: null, getFieldScreenScheme: screens])]
        IssueTypeScreenScheme mapping = getters(IssueTypeScreenScheme,
            [getId: 810L, getName: 'Service mappings', getDescription: null, getEntities: entries])
        jira.expect('Worker.getComponent', [IssueTypeScreenSchemeManager], jira.proxy(IssueTypeScreenSchemeManager))
        jira.expect('IssueTypeScreenSchemeManager.getIssueTypeScreenScheme', [project], mapping)

        Map section = scanSection(script, 'issueTypeScreenScheme', project, jira)
        assert section.get('id') == '810' && section.get('value') == '1 screen scheme, 0 screens, 2 issue type entries'
        assert nodesOfKind(section, 'issueTypeScreenSchemeEntry').isEmpty()
        List<Map> schemes = nodesOfKind(section, 'screenScheme')
        assert schemes.collect { Map node -> node.get('id') } == ['811']
        assert nodesOfKind(schemes.first(), 'appliesTo').first().get('value') == 'Default (every other issue type), Incident'
    }

    private static void expectImportedScreens(JiraProjectRead fixture, Project project, IssueType task) {
        FieldScreenScheme pending = getters(FieldScreenScheme, [getId: 811L, getName: 'Pending mapping',
            getDescription: null, getFieldScreenSchemeItems: Collections.emptyList()])
        IllegalStateException failure = new IllegalStateException('screen unavailable')
        List<IssueTypeScreenSchemeEntity> entries = [
            getters(IssueTypeScreenSchemeEntity, [getIssueTypeId: null, getIssueTypeObject: null, getFieldScreenScheme: null]),
            getters(IssueTypeScreenSchemeEntity, [getIssueTypeId: 'task', getIssueTypeObject: task, getFieldScreenScheme: pending]),
            getters(IssueTypeScreenSchemeEntity, [getIssueTypeId: 'deleted', getIssueTypeObject: failure, getFieldScreenScheme: failure])]
        fixture.expect('Worker.getComponent', [IssueTypeScreenSchemeManager], fixture.proxy(IssueTypeScreenSchemeManager))
        fixture.expect('IssueTypeScreenSchemeManager.getIssueTypeScreenScheme', [project], getters(IssueTypeScreenScheme,
            [getId: 810L, getName: 'Imported mappings', getDescription: null, getEntities: entries]))
    }

    private static void expectImportedLayouts(JiraProjectRead fixture, Project project, IssueTypeSchemeManager typeManager,
                                               List<IssueType> issueTypes) {
        FieldLayoutItem description = getters(FieldLayoutItem, [getOrderableField: getters(OrderableField, [getName: null, getId: 'description']),
            isRequired: false, isHidden: false, getRendererType: 'wiki-renderer', getRawFieldDescription: null])
        FieldLayoutItem summary = getters(FieldLayoutItem, [getOrderableField: getters(OrderableField, [getName: 'Summary']),
            isRequired: true, isHidden: false, getRendererType: 'retired-renderer', getRawFieldDescription: null])
        FieldLayoutItem unresolved = getters(FieldLayoutItem, [getOrderableField: new IllegalStateException('field unavailable'),
            isRequired: false, isHidden: false, getRendererType: 'app-renderer', getRawFieldDescription: null])
        FieldLayout inherited = getters(FieldLayout, [getId: null, getName: null, getDescription: null,
            getFieldLayoutItems: [unresolved, summary, description]])
        FieldLayout empty = getters(FieldLayout, [getId: 814L, getName: 'Unfinished', getDescription: null,
            getFieldLayoutItems: Collections.emptyList()])
        fixture.expect('Worker.getComponent', [FieldLayoutManager], fixture.proxy(FieldLayoutManager))
        fixture.expect('FieldLayoutManager.getFieldConfigurationScheme', [project], null)
        fixture.expect('Worker.getComponent', [IssueTypeSchemeManager], typeManager)
        fixture.expect('IssueTypeSchemeManager.getIssueTypesForProject', [project], issueTypes)
        fixture.expect('FieldLayoutManager.getFieldLayout', [project, 'task'], inherited)
        fixture.expect('FieldLayoutManager.getFieldLayout', [project, 'story'], inherited)
        fixture.expect('FieldLayoutManager.getFieldLayout', [project, 'orphan'], empty)
        fixture.expect('FieldLayoutManager.getFieldLayout', [project, 'failed'], null)
        RendererManager manager = fixture.proxy(RendererManager)
        fixture.expect('Worker.getComponent', [RendererManager], manager)
        JiraRendererModuleDescriptor descriptor = getters(JiraRendererModuleDescriptor, [getName: 'Wiki style'])
        fixture.expect('RendererManager.getRendererForType', ['wiki-renderer'], getters(JiraRendererPlugin, [getDescriptor: descriptor]))
        fixture.expect('Worker.getComponent', [RendererManager], manager)
        fixture.expect('RendererManager.getRendererForType', ['retired-renderer'], null)
        fixture.expect('Worker.getComponent', [RendererManager], manager)
        fixture.expect('RendererManager.getRendererForType', ['app-renderer'], new IllegalStateException('renderer unavailable'))
    }

    private static void expectImportedGrants(JiraProjectRead fixture, Project project) {
        List<SchemeEntity> grants = [
            new SchemeEntity(835L, 'lead', null, ' ', null, 830L),
            new SchemeEntity(831L, 'reporter', null, 'APP_APPROVE', null, 830L),
            new SchemeEntity(836L, 'lead', null, 'APP_AUDIT', null, 830L),
            new SchemeEntity(837L, 'lead', null, 'APP_EXPORT', null, 830L),
            new SchemeEntity(832L, 'lead', null, 'APP_REVIEW', null, 830L),
            new SchemeEntity(833L, 'group', 'retired-reviewers', 'BROWSE_PROJECTS', null, 830L),
            new SchemeEntity(834L, 'assignee', null, 'EDIT_ISSUES', null, 830L)]
        fixture.expect('Worker.getComponent', [PermissionSchemeManager], fixture.proxy(PermissionSchemeManager))
        fixture.expect('SchemeManager.getSchemeFor', [project], new Scheme(830L, 'PermissionScheme', 'Imported grants', null, grants))
        fixture.expect('Worker.getComponent', [PermissionTypeManager], null)
        ProjectPermissionTypesManager types = fixture.proxy(ProjectPermissionTypesManager)
        fixture.expect('Worker.getComponent', [ProjectPermissionTypesManager], types)
        fixture.expect('ProjectPermissionTypesManager.withKey', [new ProjectPermissionKey('APP_APPROVE')], RegistryOption.none())
        fixture.expect('Worker.getComponent', [ProjectPermissionTypesManager], types)
        fixture.expect('ProjectPermissionTypesManager.withKey', [new ProjectPermissionKey('APP_AUDIT')],
            new IllegalStateException('App permission visibility condition failed'))
        fixture.expect('Worker.getComponent', [ProjectPermissionTypesManager], types)
        fixture.expect('ProjectPermissionTypesManager.withKey', [new ProjectPermissionKey('APP_EXPORT')],
            RegistryOption.some(getters(ProjectPermission, [getNameI18nKey: 'app.export.permission'])))
        fixture.expect('I18nHelper.getText', ['app.export.permission'], '')
        fixture.expect('Worker.getComponent', [ProjectPermissionTypesManager], types)
        fixture.expect('ProjectPermissionTypesManager.withKey', [new ProjectPermissionKey('APP_REVIEW')],
            RegistryOption.some(getters(ProjectPermission, [getNameI18nKey: null])))
        fixture.expect('Worker.getComponent', [ProjectPermissionTypesManager], types)
        fixture.expect('ProjectPermissionTypesManager.withKey', [new ProjectPermissionKey('BROWSE_PROJECTS')],
            RegistryOption.some(getters(ProjectPermission, [getNameI18nKey: 'permission.browse'])))
        fixture.expect('I18nHelper.getText', ['permission.browse'], new IllegalStateException('translations unavailable'))
        fixture.expect('Worker.getComponent', [GroupManager], null)
        fixture.expect('Worker.getComponent', [ProjectPermissionTypesManager], null)
        List<SchemeEntity> notifications = [new SchemeEntity(841L, 'Project_Role', '27', 961L, null, 840L),
            new SchemeEntity(842L, 'Mail_Target', 'delivery@localhost', 987L, null, 840L)]
        fixture.expect('Worker.getComponent', [NotificationSchemeManager], fixture.proxy(NotificationSchemeManager))
        fixture.expect('SchemeManager.getSchemeFor', [project], new Scheme(840L, 'NotificationScheme', 'Imported recipients', null, notifications))
        NotificationTypeManager registry = new NotificationTypeManager()
        NotificationType mailbox = fixture.proxy(NotificationType)
        registry.setSchemeTypes(['Mail_Target': mailbox])
        fixture.expect('Worker.getComponent', [NotificationTypeManager], registry)
        fixture.expect('Worker.getComponent', [EventTypeManager], fixture.proxy(EventTypeManager))
        fixture.expect('EventTypeManager.getEventType', [961L], new IllegalStateException('event store unavailable'))
        fixture.expect('EventTypeManager.getEventType', [987L], null)
        fixture.expect('Worker.getComponent', [ProjectRoleManager], fixture.proxy(ProjectRoleManager))
        fixture.expect('ProjectRoleManager.getProjectRole', [27L], null)
        fixture.expect('NotificationType.getDisplayName', [], 'Configured address')
        fixture.expect('NotificationType.getArgumentDisplay', ['delivery@localhost'], 'Migration mailbox')
    }

    private static void assertProjectDetails(Map section) {
        Map<String, Map> fields = new LinkedHashMap<String, Map>()
        for (Map field : nodesOfKind(section, 'projectField')) fields.put((String) field.get('label'), field)
        assert fields.get('Original key').get('value') == 'FORMER'
        assert fields.get('Project type').get('value') == 'Software (software)'
        assert fields.get('Category').get('id') == '12' && fields.get('Category').get('value') == 'Engineering'
        assert fields.get('Avatar').get('id') == '13' && fields.get('Avatar').get('value') == 'uploaded: delivery.png'
        Map lead = fields.get('Lead')
        assert lead.get('value') == 'Former lead (former-lead)'
        assert ((List<String>) lead.get('notes')).first().contains('This user is inactive')
        assert nodesOfKind(lead, 'projectField').first().get('state') == 'absent'
        assert fields.get('Last updated').get('value').toString().endsWith('by Former lead (former-lead)')
        Map archive = fields.get('Archived')
        assert archive.get('value') == 'yes'
        assert nodesOfKind(archive, 'projectField').collect { Map node -> node.get('value') } == ['Former lead', new Date(2000L).toString()]
    }

    private static void assertProjectPropertyKeys(Map section) {
        assert section.get('value') == '2 property keys'
        List<Map> keys = nodesOfKind(section, 'projectProperty')
        assert keys.collect { Map node -> node.get('label') } == ['delivery.context', 'release.channel']
        assert keys.every { Map node -> !node.containsKey('value') && !node.containsKey('children') }
    }

    private static void assertNoAppProperties(RestFixture rest, CustomEndpointDelegate script) {
        List<String> noKeys = Collections.emptyList()
        JiraProjectRead fixture = fullProjectFixture('software', null, null, false, noKeys)
        RestFixture.Reply reply = send(rest, script, fixture, [project: 'dev', format: 'json'])
        assert reply.status() == 200 && reply.type().startsWith('application/json')
        Map payload = (Map) new JsonSlurper().parseText(reply.entity().toString())
        List<Map> propertySections = ((List<Map>) payload.get('sections')).findAll { Map section ->
            section.get('kind') == 'projectProperties'
        }
        assert propertySections.size() == 1
        Map properties = propertySections.first()
        assert properties.get('state') == 'absent'
        assert properties.get('value') == 'No app has stored a property on this project.'
        assert !properties.containsKey('children')
    }

    private static void assertFullReportRepresentations(RestFixture rest, CustomEndpointDelegate script) {
        JiraProjectRead csvFixture = fullProjectFixture('software', null, null, false)
        RestFixture.Reply csv = send(rest, script, csvFixture, [project: 'dev', format: 'CSV', includeInactive: 'false'])
        assert csv.status() == 200 && csv.type().startsWith('text/csv')
        assert csv.disposition() == 'attachment; filename="project-config-DEV.csv"'
        String rows = csv.entity().toString()
        assert rows.startsWith('path;kind;label;value;id;state;deepLink;linkNote;diagnostics\n')
        assert rows.contains('Current release train') && rows.contains('component catalogue unavailable')
        assert !rows.contains('Parked')

        JiraProjectRead htmlFixture = fullProjectFixture('software', null, null, false)
        htmlFixture.expect('Worker.getOSGiComponentInstanceOfType', [PluginSettingsFactory], null)
        htmlFixture.expect('Worker.getComponent', [PluginSettingsFactory], null)
        RestFixture.Reply html = send(rest, script, htmlFixture, [project: 'dev', depth: 'full'])
        assert html.status() == 200 && html.type().startsWith('text/html')
        assert !html.disposition()
        String page = html.entity().toString()
        assert page.contains('class="section-head" role="button" tabindex="0" aria-expanded="true"')
        assert page.contains('The export log could not be read, so an earlier export is not shown')
        assert page.contains('Current release train') && page.contains('component catalogue unavailable')
    }

    private static void assertPreviousExport(RestFixture rest, CustomEndpointDelegate script, boolean mismatchedKey) {
        JiraProjectRead fixture = fullProjectFixture('software', null, null, false)
        fixture.expect('Worker.getOSGiComponentInstanceOfType', [PluginSettingsFactory], fixture.proxy(PluginSettingsFactory))
        fixture.expect('PluginSettingsFactory.createGlobalSettings', [], fixture.proxy(PluginSettings))
        String itemKey = mismatchedKey ? 'OTHER' : 'DEV'
        fixture.expect('PluginSettings.get', ['cfcon.cfgexport.jira.DEV'],
            groovy.json.JsonOutput.toJson([v: 1, product: 'jira', key: itemKey, exportedAt: '2026-01-17 12:15 UTC',
                by: 'exporter', target: 'Docs', spaceKey: 'ENG', title: 'Prior & version', parentTitle: 'Projects']))
        RestFixture.Reply reply = send(rest, script, fixture, [project: 'dev'])
        assert reply.status() == 200 && reply.type().startsWith('text/html')
        String page = reply.entity().toString()
        if (mismatchedKey) {
            assert page.contains('the stored entry names another item')
            assert !page.contains('Prior &amp; version')
        } else {
            assert page.contains('Prior &amp; version')
            assert page.contains('2026-01-17 12:15 UTC') && page.contains('exporter')
            assert !page.contains('The export log could not be read')
        }
    }

    private static void expectRoles(JiraProjectRead fixture, Project project, boolean configured) {
        ProjectRoleManager manager = configured ? fixture.proxy(ProjectRoleManager) : null
        fixture.expect('Worker.getComponent', [ProjectRoleManager], manager)
        if (!configured) return
        ProjectRole delivery = getters(ProjectRole, [getId: 17L, getName: 'Delivery leads', getDescription: 'Owns delivery'])
        ProjectRole vacant = getters(ProjectRole, [getId: 18L, getName: 'Reviewers', getDescription: null])
        RoleActor operator = getters(RoleActor, [getId: 171L, getDescriptor: 'delivery-leads',
            getType: 'atlassian-group-role-actor', isActive: true])
        RoleActor former = getters(RoleActor, [getId: 172L, getDescriptor: 'former-lead',
            getType: 'atlassian-user-role-actor', isActive: false])
        Set<RoleActor> actors = new LinkedHashSet<RoleActor>([operator, former])
        fixture.expect('ProjectRoleManager.getProjectRoles', [], [delivery, vacant])
        fixture.expect('ProjectRoleManager.getProjectRoleActors', [delivery, project], getters(ProjectRoleActors, [getRoleActors: actors]))
        fixture.expect('ProjectRoleManager.getProjectRoleActors', [vacant, project], getters(ProjectRoleActors, [getRoleActors: Collections.emptySet()]))
    }

    private static void assertRoleAssignments(Map section) {
        List<Map> roles = nodesOfKind(section, 'projectRole')
        assert roles.collect { Map role -> role.get('id') } == ['17', '18']
        assert roles.first().get('label') == 'Delivery leads' && roles.first().get('value') == 'Owns delivery'
        List<Map> actors = nodesOfKind(roles.first(), 'roleActor')
        assert actors.collect { Map actor -> actor.get('label') } == ['delivery-leads', 'former-lead']
        assert actors.collect { Map actor -> actor.get('value') } == ['atlassian-group-role-actor', 'atlassian-user-role-actor']
        assert !actors.first().containsKey('notes')
        assert actors.last().get('notes') == ['This actor is marked inactive.']
        assert roles.last().get('state') == 'absent' && roles.last().get('value') == 'Nobody holds this role in this project.'
    }

    private static void expectComponents(JiraProjectRead fixture, boolean configured) {
        fixture.expect('Worker.getComponent', [ProjectComponentManager], fixture.proxy(ProjectComponentManager))
        if (!configured) {
            fixture.expect('ProjectComponentManager.findAllForProject', [54L], new IllegalStateException('component catalogue unavailable'))
            return
        }
        ApplicationUser lead = getters(ApplicationUser, [getDisplayName: 'Delivery lead', getName: 'delivery-lead'])
        ProjectComponent active = getters(ProjectComponent, [getId: 120L, getName: 'Dispatch',
            getAssigneeType: AssigneeTypes.COMPONENT_LEAD, getComponentLead: lead,
            isArchived: false, isDeleted: false, getDescription: 'Delivery dispatch'])
        ProjectComponent historical = getters(ProjectComponent, [getId: 121L, getName: 'Legacy queue',
            getAssigneeType: AssigneeTypes.UNASSIGNED, getComponentLead: null,
            isArchived: true, isDeleted: true, getDescription: null])
        fixture.expect('ProjectComponentManager.findAllForProject', [54L], [active, historical])
    }

    private static void assertComponentRecords(Map section) {
        assert section.get('state') == 'read'
        List<Map> records = nodesOfKind(section, 'component')
        assert records.collect { Map node -> node.get('id') } == ['120', '121']
        assert records.first().get('value') == 'default assignee Component lead, lead Delivery lead (delivery-lead)'
        assert nodesOfKind(records.first(), 'componentDescription').first().get('value') == 'Delivery dispatch'
        assert records.last().get('value') == 'default assignee Unassigned, no lead, archived, deleted, but still on existing issues'
    }

    private static IssueType issueType(String id, String name, boolean child, String description) {
        return getters(IssueType, [getId: id, getName: name, isSubTask: child, getDescription: description])
    }

    private static void expectIssueTypes(JiraProjectRead fixture, Project project, IssueTypeSchemeManager manager,
                                         List<IssueType> issueTypes, boolean available) {
        fixture.expect('Worker.getComponent', [IssueTypeSchemeManager], manager)
        FieldConfigScheme scheme = available ? getters(FieldConfigScheme,
            [getId: 56L, getName: 'Delivery types', getDescription: 'Types for delivery work']) : null
        fixture.expect('IssueTypeSchemeManager.getConfigScheme', [project], scheme)
        if (available) {
            fixture.expect('IssueTypeSchemeManager.getDefaultIssueType', [project], issueTypes[1])
            fixture.expect('IssueTypeSchemeManager.getIssueTypesForProject', [project], issueTypes)
        }
    }

    private static void assertIssueTypes(Map section) {
        assert section.get('id') == '56'
        assert section.get('label') == 'Issue types: Delivery types'
        assert section.get('value') == 'Types for delivery work'
        Map defaultType = nodesOfKind(section, 'issueTypeDefault').first()
        assert defaultType.get('id') == 'story' && defaultType.get('value') == 'Story'
        List<Map> types = nodesOfKind(section, 'issueType')
        assert types.collect { Map node -> node.get('id') } == ['task', 'story', 'orphan', 'failed']
        assert types.collect { Map node -> node.get('value') } == ['standard', 'standard', 'sub-task', 'standard']
        assert nodesOfKind(types[2], 'issueTypeDescription').first().get('value') == 'Child of another issue'
        assert !types[1].containsKey('children')
    }

    private static void expectCustomFields(JiraProjectRead fixture, Project project, IssueType task, boolean available) {
        CustomFieldManager fields = available ? fixture.proxy(CustomFieldManager) : null
        OptionsManager options = available ? fixture.proxy(OptionsManager) : null
        fixture.expect('Worker.getComponent', [CustomFieldManager], fields)
        fixture.expect('Worker.getComponent', [OptionsManager], options)
        if (!available) return

        FieldConfig regional = getters(FieldConfig, [getId: 201L, getName: 'Regional', getDescription: 'Inherited choice'])
        FieldConfig general = getters(FieldConfig, [getId: 202L, getName: 'General', getDescription: null])
        FieldConfig restricted = getters(FieldConfig, [getId: 203L, getName: 'Restricted', getDescription: null])
        CustomFieldType type = fixture.proxy(CustomFieldType)
        FieldConfigScheme local = getters(FieldConfigScheme, [getId: 301L, getName: 'Delivery', getDescription: 'Shared delivery context',
            isGlobal: false, isAllProjects: false, getAssociatedProjectIds: [54L, 55L],
            getAssociatedProjectObjects: [project, getters(Project, [getId: 55L, getKey: 'OPS', getName: 'Operations'])],
            isAllIssueTypes: false, getAssociatedIssueTypes: [task, null], getConfigs: [task: regional, story: regional, unused: null]])
        FieldConfigScheme elsewhere = getters(FieldConfigScheme, [isGlobal: false, isAllProjects: false, getAssociatedProjectIds: [73L]])
        FieldConfigScheme global = getters(FieldConfigScheme, [getId: 302L, getName: 'Fallback', getDescription: null,
            isGlobal: true, isAllIssueTypes: true, getConfigs: [defaultType: general, restrictedType: restricted]])
        FieldConfig taskDefault = getters(FieldConfig, [getId: 204L, getName: 'Task fallback', getDescription: null])
        FieldConfigScheme acrossProjects = getters(FieldConfigScheme, [getId: 303L, getName: 'Task-only fallback',
            getDescription: null, isGlobal: false, isAllProjects: true, isAllIssueTypes: false,
            getAssociatedIssueTypes: [task], getConfigs: [task: taskDefault]])
        CustomFieldSearcherModuleDescriptor descriptor = getters(CustomFieldSearcherModuleDescriptor, [getName: 'Delivery exact search'])
        CustomFieldSearcher searcher = getters(CustomFieldSearcher, [getDescriptor: descriptor])
        CustomField delivery = getters(CustomField, [getId: 'customfield_876', getIdAsLong: 876L, getName: 'Delivery channel',
            getDescription: 'Choose a channel', getCustomFieldType: type, getCustomFieldSearcher: searcher,
            getConfigurationSchemes: [elsewhere, local, global, acrossProjects]])
        CustomField onlyGlobal = getters(CustomField, [getName: 'Global field', getConfigurationSchemes: [global]])
        fixture.expect('CustomFieldManager.getCustomFieldObjects', [54L, ['task', 'story', 'orphan', 'failed']], [onlyGlobal, delivery])

        Option disabled = getters(Option, [getValue: 'Legacy lane', getOptionId: 902L, getDisabled: true, getChildOptions: null])
        Option preferred = getters(Option, [getValue: 'Priority lane', getOptionId: 901L, getDisabled: false, getChildOptions: [disabled], getParentOption: null])
        fixture.expect('CustomFieldType.getName', [], 'Delivery selector')
        fixture.expect('CustomFieldType.getDefaultValue', [regional], [preferred, null, 'Manual'])
        fixture.expect('OptionsManager.getOptions', [regional], new OptionsImpl([preferred], regional, options))
        fixture.expect('CustomFieldType.getDefaultValue', [general], null)
        fixture.expect('OptionsManager.getOptions', [general], new OptionsImpl(Collections.emptyList(), general, options))
        fixture.expect('CustomFieldType.getDefaultValue', [restricted], preferred)
        fixture.expect('OptionsManager.getOptions', [restricted], new IllegalStateException('options unavailable'))
        fixture.expect('CustomFieldType.getDefaultValue', [taskDefault], preferred)
        fixture.expect('OptionsManager.getOptions', [taskDefault], new OptionsImpl([preferred], taskDefault, options))
    }

    private static void assertCustomFieldInventoryBoundaries(RestFixture rest, CustomEndpointDelegate script) {
        JiraProjectRead fixture = fullProjectFixture('software', null, null, true, null, false,
            { JiraProjectRead jira, Project project ->
                expectFieldInventory(jira, [getters(CustomField, [getName: 'Shared label',
                    getConfigurationSchemes: [getters(FieldConfigScheme, [isGlobal: false, isAllProjects: true])]])])
            })
        List<Map> groups = nodesOfKind(detailSections(rest, script, fixture, false).customFields, 'customFieldGroup')
        assert groups.first().get('state') == 'absent'
        assert groups.last().get('value').toString().startsWith('1 custom field, not listed here')

        fixture = fullProjectFixture('software', null, null, true, null, false, ProjectConfigPlatformSuite.&expectDegradedContexts)
        Map fields = detailSections(rest, script, fixture, false).customFields
        groups = nodesOfKind(fields, 'customFieldGroup')
        assert groups.last().get('state') == 'absent'
        List<Map> owned = nodesOfKind(groups.first(), 'customField')
        assert owned.collect { Map node -> node.get('id') } == ['customfield_901', 'customfield_902']
        List<Map> contexts = nodesOfKind(owned.last(), 'customFieldContext')
        assert contexts.collect { Map node -> node.get('id') } == ['501', '502']
        Map scope = nodesOfKind(contexts.first(), 'contextScope').first()
        assert scope.get('state') == 'truncated' && scope.get('value') == '51 projects'
        List<Map> projects = nodesOfKind(scope, 'contextProject')
        assert projects.size() == 50 && projects.first().get('value') == 'Development - this project'
        assert projects.last().get('id') == '149'
        assertChild(contexts.first(), 'contextConfig', 'absent', 'The context carries no configuration.')
        assert nodesOfKind(contexts.last(), 'contextIssueTypes').first().get('value') == 'no issue type'
        assert nodesOfKind(contexts.last(), 'contextScope').first().get('state') == 'absent'
        assertChild(nodesOfKind(contexts.last(), 'contextConfig').first(), 'contextOptions', 'unreadable',
            'OptionsManager is not available, so options could not be read.')
        assert owned.first().get('value') == 'customfield_901'
        Map imported = nodesOfKind(owned.first(), 'customFieldContext').first()
        assert nodesOfKind(imported, 'contextScope').first().get('state') == 'absent'
        assertChild(imported, 'contextConfig', 'absent', 'The context carries no configuration.')
    }

    private static void assertNamelessCustomFieldIsReported(RestFixture rest, CustomEndpointDelegate script) {
        for (boolean namelessFirst : [true, false]) {
            JiraProjectRead fixture = fullProjectFixture('software', null, null, true, null, false,
                { JiraProjectRead jira, Project project ->
                    FieldConfigScheme local = getters(FieldConfigScheme, [getId: 505L, getName: 'Local context',
                        getDescription: null, isGlobal: false, isAllProjects: false, isAllIssueTypes: true,
                        getAssociatedProjectIds: [54L], getAssociatedProjectObjects: [project],
                        getConfigs: Collections.emptyMap()])
                    // ImmutableCustomField can expose a null stored name if it has no translation.
                    CustomField nameless = getters(CustomField, [getId: 'customfield_906', getIdAsLong: 906L,
                        getName: null, getDescription: null, getCustomFieldType: null, getCustomFieldSearcher: null,
                        getConfigurationSchemes: [local]])
                    CustomField named = getters(CustomField, [getId: 'customfield_907', getIdAsLong: 907L,
                        getName: 'Release channel', getDescription: null, getCustomFieldType: null, getCustomFieldSearcher: null,
                        getConfigurationSchemes: [local]])
                    List<CustomField> available = namelessFirst ? [nameless, named] : [named, nameless]
                    expectFieldInventory(jira, available)
                })
            Map section = detailSections(rest, script, fixture, false).customFields
            assert section.get('state') == 'read'
            List<Map> rows = nodesOfKind(nodesOfKind(section, 'customFieldGroup').first(), 'customField')
            assert rows.collect { Map row -> row.get('id') } == ['customfield_906', 'customfield_907']
            assert rows.collect { Map row -> row.get('label') } == ['\u2014', 'Release channel']
        }
    }

    private static void assertCustomFieldRenderingDuringMigration(CustomEndpointDelegate script) {
        ClassLoader classes = script.getClass().getClassLoader()
        Project project = getters(Project, [getId: 54L, getKey: 'DEV'])
        Object links = InvokerHelper.invokeConstructorOf(classes.loadClass('Dl'), ['https://jira.example.invalid'] as Object[])
        Object scan = InvokerHelper.invokeConstructorOf(classes.loadClass('Scan'), [project, links, null] as Object[])
        CustomFieldType type = getters(CustomFieldType, [getName: 'Approvers'])
        FieldConfigScheme elsewhere = getters(FieldConfigScheme, [isGlobal: false, isAllProjects: false,
            getAssociatedProjectIds: [55L]])
        for (boolean detached : [true, false]) {
            CustomField field = getters(CustomField, [getName: 'Approvers', getId: 'customfield_910', getIdAsLong: 910L,
                getDescription: null, getCustomFieldType: type, getCustomFieldSearcher: null,
                getConfigurationSchemes: detached ? Collections.emptyList() : [elsewhere]])
            Object result = InvokerHelper.invokeMethod(scan, 'customFieldNode', [field, null] as Object[])
            Map node = (Map) InvokerHelper.invokeMethod(result, 'toMap', null)
            assert node.get('value') == 'Approvers'
            assertChild(node, 'customFieldContext', 'absent', detached ? 'The field has no context, so it applies nowhere.' :
                'No context of this field names this project, although the field is reported as in scope. Check the context configuration.')
        }

        FieldConfig defaults = getters(FieldConfig, [getId: 51L, getName: 'Default approver', getDescription: null])
        JiraProjectRead jira = new JiraProjectRead()
        CustomField approver = getters(CustomField, [getCustomFieldType: jira.proxy(CustomFieldType)])
        ApplicationUser owner = getters(ApplicationUser, [getDisplayName: 'Release owner'])
        jira.expect('CustomFieldType.getDefaultValue', [defaults], owner)
        Object result = InvokerHelper.invokeMethod(scan, 'fieldConfigNode', [approver, defaults, null] as Object[])
        Map config = (Map) InvokerHelper.invokeMethod(result, 'toMap', null)
        assert nodesOfKind(config, 'contextDefault').first().get('value') == 'Release owner'

        jira.expect('CustomFieldType.getDefaultValue', [defaults], Collections.emptyList())
        result = InvokerHelper.invokeMethod(scan, 'fieldConfigNode', [approver, defaults, null] as Object[])
        config = (Map) InvokerHelper.invokeMethod(result, 'toMap', null)
        assert nodesOfKind(config, 'contextDefault').first().get('value') == 'No default. The field starts empty.'

        // A cached configuration can outlive its backing row; the options
        // manager then has no option list, but the already measured default survives.
        jira.expect('CustomFieldType.getDefaultValue', [defaults], owner)
        OptionsManager options = jira.proxy(OptionsManager)
        jira.expect('OptionsManager.getOptions', [defaults], null)
        result = InvokerHelper.invokeMethod(scan, 'fieldConfigNode', [approver, defaults, options] as Object[])
        config = (Map) InvokerHelper.invokeMethod(result, 'toMap', null)
        assert nodesOfKind(config, 'contextDefault').first().get('value') == 'Release owner'
        assertChild(config, 'contextOptions', 'absent', 'This field type carries no option list.')

        CustomField detachedType = getters(CustomField, [getCustomFieldType: null])
        result = InvokerHelper.invokeMethod(scan, 'fieldConfigNode', [detachedType, defaults, null] as Object[])
        config = (Map) InvokerHelper.invokeMethod(result, 'toMap', null)
        assertChild(config, 'contextDefault', 'unreadable',
            'The field type of this context could not be resolved, so its default value was not read.')
        jira.assertSettled()
    }

    private static void expectFieldInventory(JiraProjectRead jira, List<CustomField> fields) {
        jira.expect('Worker.getComponent', [CustomFieldManager], jira.proxy(CustomFieldManager))
        jira.expect('Worker.getComponent', [OptionsManager], null)
        jira.expect('CustomFieldManager.getCustomFieldObjects', [54L, ['task', 'story', 'orphan', 'failed']], fields)
    }

    private static void expectDegradedContexts(JiraProjectRead jira, Project project) {
        List<Project> projects = [project]
        for (long id = 101L; id <= 150L; id++) {
            projects.add(getters(Project, [getId: id, getKey: 'OPS' + id, getName: 'Operations ' + id]))
        }
        FieldConfigScheme large = getters(FieldConfigScheme, [getId: 501L, getName: 'Regional rollout', getDescription: null,
            isGlobal: false, isAllProjects: false, isAllIssueTypes: true, getAssociatedProjectIds: [54L],
            getAssociatedProjectObjects: projects, getConfigs: Collections.emptyMap()])
        FieldConfig config = getters(FieldConfig, [getId: 201L, getName: 'Recovered', getDescription: null])
        FieldConfigScheme stale = getters(FieldConfigScheme, [getId: 502L, getName: 'Migrated association', getDescription: null,
            isGlobal: false, isAllProjects: false, isAllIssueTypes: false, getAssociatedIssueTypes: Collections.emptyList(),
            getAssociatedProjectIds: new IllegalStateException('association unavailable'),
            getAssociatedProjectObjects: Collections.emptyList(), getConfigs: [task: config]])
        CustomFieldType type = jira.proxy(CustomFieldType)
        CustomField regional = getters(CustomField, [getName: 'Regional delivery', getId: 'customfield_902', getIdAsLong: 902L,
            getDescription: null, getCustomFieldType: type, getCustomFieldSearcher: null, getConfigurationSchemes: [large, stale]])
        CustomField imported = getters(CustomField, [getName: 'Imported field', getId: 'customfield_901', getIdAsLong: 901L,
            getDescription: null, getCustomFieldType: null, getCustomFieldSearcher: null,
            getConfigurationSchemes: [getters(FieldConfigScheme, [getId: 503L, getName: 'Legacy association', getDescription: null,
                isGlobal: false, isAllProjects: false, isAllIssueTypes: true,
                getAssociatedProjectIds: new IllegalStateException('association unavailable'),
                getAssociatedProjectObjects: Collections.emptyList(), getConfigs: Collections.emptyMap()])]])
        expectFieldInventory(jira, [regional, imported])
        jira.expect('CustomFieldType.getName', [], 'Delivery selector')
        jira.expect('CustomFieldType.getDefaultValue', [config], null)
    }

    private static void assertCustomFields(Map section) {
        List<Map> groups = (List<Map>) section.get('children')
        assert groups.size() == 2
        assert groups.last().get('value').toString().startsWith('1 custom field, not listed here')
        assert !groups.last().containsKey('children')
        Map field = ((List<Map>) groups.first().get('children')).first()
        assert field.get('id') == 'customfield_876'
        assert field.get('value') == 'Delivery selector'
        assert nodesOfKind(field, 'customFieldSearcher').first().get('value') == 'Delivery exact search'
        List<Map> contexts = nodesOfKind(field, 'customFieldContext')
        assert contexts.collect { Map node -> node.get('id') } == ['301', '302', '303']
        Map local = contexts.first()
        Map scope = nodesOfKind(local, 'contextScope').first()
        assert nodesOfKind(scope, 'contextProject').collect { Map node -> node.get('value') } == ['Development - this project', 'Operations']
        assert nodesOfKind(local, 'contextIssueTypes').first().get('value') == 'Task'
        List<Map> configs = nodesOfKind(local, 'contextConfig')
        assert configs.collect { Map node -> node.get('id') } == ['201']
        assert nodesOfKind(configs.first(), 'contextDefault').first().get('value') == 'Priority lane, \u2014, Manual'
        Map option = nodesOfKind(nodesOfKind(configs.first(), 'contextOptions').first(), 'contextOption').first()
        assert option.get('id') == '901'
        assert nodesOfKind(option, 'contextOption').first().get('value') == 'disabled'
        List<Map> fallback = nodesOfKind(contexts[1], 'contextConfig')
        assert nodesOfKind(fallback.first(), 'contextDefault').first().get('state') == 'absent'
        assert nodesOfKind(fallback.first(), 'contextOptions').first().get('state') == 'absent'
        assert nodesOfKind(fallback.last(), 'contextDefault').first().get('value') == 'Priority lane'
        Map failedOptions = nodesOfKind(fallback.last(), 'contextOptions').first()
        assert failedOptions.get('state') == 'unreadable'
        assert failedOptions.get('diagnostics') == ['Read failed: IllegalStateException - options unavailable']
        Map taskOnly = contexts.last()
        assert nodesOfKind(taskOnly, 'contextScope').first().get('value') == 'every project on this instance, not only this one'
        assert nodesOfKind(taskOnly, 'contextIssueTypes').first().get('value') == 'Task'
        Map taskConfiguration = nodesOfKind(taskOnly, 'contextConfig').first()
        assert taskConfiguration.get('id') == '204'
        assert nodesOfKind(taskConfiguration, 'contextDefault').first().get('value') == 'Priority lane'
    }

    private static List<Map> nodesOfKind(Map parent, String kind) {
        return ((List<Map>) parent.get('children')).findAll { Map node -> node.get('kind') == kind }
    }

    private static void expectPriorities(JiraProjectRead fixture, Project project, boolean available, boolean importedReferences) {
        PrioritySchemeManager manager = available ? fixture.proxy(PrioritySchemeManager) : null
        fixture.expect('Worker.getComponent', [PrioritySchemeManager], manager)
        if (!available) return
        FieldConfigScheme scheme = getters(FieldConfigScheme, [getId: 550L, getName: 'Shared priorities',
            getDescription: 'Delivery priorities'])
        FieldConfig config = getters(FieldConfig, [getId: 551L])
        Priority major = getters(Priority, [getId: '3', getName: 'Major', getDescription: 'Standard work'])
        Priority minor = getters(Priority, [getId: '4', getName: 'Minor', getDescription: null])
        Priority blocker = getters(Priority, [getId: '1', getName: 'Blocker', getDescription: null])
        List<String> pickerOrder = ['4', '99', '3', '1']
        fixture.expect('PrioritySchemeManager.getScheme', [project], scheme)
        fixture.expect('PrioritySchemeManager.isDefaultScheme', [scheme], true)
        fixture.expect('PrioritySchemeManager.getFieldConfigForDefaultMapping', [scheme], config)
        fixture.expect('PrioritySchemeManager.getOptions', [config], pickerOrder)
        fixture.expect('PrioritySchemeManager.getDefaultOption', [config], importedReferences ? null : '3')
        fixture.expect('PrioritySchemeManager.getPrioritiesFromIds', [pickerOrder], [blocker, major, minor])
    }

    private static void assertPriorityOrder(Map scheme) {
        assert scheme.get('id') == '550'
        assert scheme.get('value') == 'Delivery priorities'
        assert ((List<String>) scheme.get('notes')).first().contains('shared by every project')
        List<Map> priorities = nodesOfKind(scheme, 'priority')
        assert priorities.collect { Map row -> row.get('id') } == ['4', '99', '3', '1']
        assert priorities.collect { Map row -> row.get('label') } == ['Minor', 'priority 99', 'Major', 'Blocker']
        assert priorities.collect { Map row -> row.get('state') } == ['read', 'unreadable', 'read', 'read']
        assert priorities[2].get('value') == 'default for new issues - Standard work'
    }

    private static void expectPermissions(JiraProjectRead fixture, Project project, boolean available) {
        PermissionSchemeManager manager = available ? fixture.proxy(PermissionSchemeManager) : null
        fixture.expect('Worker.getComponent', [PermissionSchemeManager], manager)
        if (!available) return
        List<SchemeEntity> grants = [
            new SchemeEntity(951L, 'assignee', null, 'EDIT_ISSUES', null, 950L),
            new SchemeEntity(952L, 'lead', null, 'BROWSE_PROJECTS', null, 950L),
            new SchemeEntity(953L, 'reporter', null, 'BROWSE_PROJECTS', null, 950L)]
        Scheme scheme = new Scheme(950L, 'PermissionScheme', 'Delivery access', 'Project permissions', grants)
        fixture.expect('SchemeManager.getSchemeFor', [project], scheme)
        fixture.expect('Worker.getComponent', [PermissionTypeManager], null)
        ProjectPermissionTypesManager types = fixture.proxy(ProjectPermissionTypesManager)
        fixture.expect('Worker.getComponent', [ProjectPermissionTypesManager], types)
        fixture.expect('ProjectPermissionTypesManager.withKey', [new ProjectPermissionKey('BROWSE_PROJECTS')],
            RegistryOption.some(getters(ProjectPermission, [getNameI18nKey: 'permission.browse'])))
        fixture.expect('I18nHelper.getText', ['permission.browse'], 'Browse projects')
        fixture.expect('Worker.getComponent', [ProjectPermissionTypesManager], types)
        fixture.expect('ProjectPermissionTypesManager.withKey', [new ProjectPermissionKey('EDIT_ISSUES')],
            RegistryOption.some(getters(ProjectPermission, [getNameI18nKey: 'permission.edit'])))
        fixture.expect('I18nHelper.getText', ['permission.edit'], 'permission.edit')
    }

    private static void assertPermissionGroups(Map section) {
        assert section.get('label') == 'Permissions: Delivery access' && section.get('id') == '950'
        assert section.get('value') == 'Project permissions'
        List<Map> permissions = nodesOfKind(section, 'permission')
        assert permissions.collect { Map permission -> permission.get('id') } == ['BROWSE_PROJECTS', 'EDIT_ISSUES']
        assert permissions.collect { Map permission -> permission.get('label') } == ['Browse projects (BROWSE_PROJECTS)', 'EDIT_ISSUES']
        assert permissions.collect { Map permission -> permission.get('value') } == ['2 grants', '1 grant']
        assert nodesOfKind(permissions[0], 'grant').collect { Map grant -> grant.get('label') } == ['lead', 'reporter']
        assert nodesOfKind(permissions[1], 'grant').first().get('label') == 'assignee'
    }

    private static void assertPermissionWithoutTranslations(CustomEndpointDelegate script) {
        JiraProjectRead jira = new JiraProjectRead()
        Project project = getters(Project, [getId: 54L, getKey: 'DEV'])
        SchemeEntity retained = new SchemeEntity(951L, 'lead', null, 'BROWSE_PROJECTS', null, 950L)
        Scheme scheme = new Scheme(950L, 'PermissionScheme', 'Imported grants', null, [retained])
        jira.expect('Worker.getComponent', [PermissionSchemeManager], jira.proxy(PermissionSchemeManager))
        jira.expect('SchemeManager.getSchemeFor', [project], scheme)
        jira.expect('Worker.getComponent', [PermissionTypeManager], null)
        jira.expect('Worker.getComponent', [ProjectPermissionTypesManager], jira.proxy(ProjectPermissionTypesManager))

        Map report = scanSection(script, 'permissionScheme', project, jira)
        List<Map> permissions = nodesOfKind(report, 'permission')
        assert permissions.size() == 1
        assert permissions.first().get('label') == 'BROWSE_PROJECTS'
        assert permissions.first().get('id') == 'BROWSE_PROJECTS'
        assert nodesOfKind(permissions.first(), 'grant').collect { Map grant -> grant.get('label') } == ['lead']
    }

    private static Map scanSection(CustomEndpointDelegate script, String section, Project project, JiraProjectRead jira,
                                   I18nHelper i18n = null, Object[] args = [] as Object[]) {
        ClassLoader classes = script.getClass().getClassLoader()
        Object links = InvokerHelper.invokeConstructorOf(classes.loadClass('Dl'), ['https://jira.example.invalid'] as Object[])
        Object scan = InvokerHelper.invokeConstructorOf(classes.loadClass('Scan'), [project, links, i18n] as Object[])
        ComponentAccessor.Worker previous = ComponentAccessor.initialiseWorker(jira.proxy(ComponentAccessor.Worker))
        try {
            Object result = InvokerHelper.invokeMethod(scan, section, args)
            return (Map) InvokerHelper.invokeMethod(result, 'toMap', null)
        } finally {
            ComponentAccessor.initialiseWorker(previous)
            jira.assertSettled()
        }
    }

    private static void assertMissingFormConfiguration(CustomEndpointDelegate script) {
        JiraProjectRead jira = new JiraProjectRead()
        Project project = getters(Project, [getId: 54L, getKey: 'DEV'])
        FieldLayoutItem item = getters(FieldLayoutItem, [getOrderableField: null,
            isRequired: false, isHidden: false, getRendererType: 'retired-renderer', getRawFieldDescription: null])
        FieldLayout layout = getters(FieldLayout, [getId: null, getName: null, getDescription: null,
            getFieldLayoutItems: [item]])
        jira.expect('Worker.getComponent', [RendererManager], null)
        Map fields = scanSection(script, 'fieldConfigurationNode', project, jira, null, [layout] as Object[])
        List<Map> fieldRows = nodesOfKind(fields, 'fieldBehaviour')
        assert fieldRows.size() == 1 && fieldRows.first().get('label') == 'unknown field'
        assert fieldRows.first().get('value') == 'optional, visible, renderer retired-renderer'
    }

    private static void expectNotifications(JiraProjectRead fixture, Project project, boolean available) {
        NotificationSchemeManager manager = available ? fixture.proxy(NotificationSchemeManager) : null
        fixture.expect('Worker.getComponent', [NotificationSchemeManager], manager)
        if (!available) return

        Long customId = 961L
        Long missingId = 987L
        SchemeEntity assignee = new SchemeEntity(941L, 'Current_Assignee', null, EventType.ISSUE_CREATED_ID, null, 940L)
        SchemeEntity reporter = new SchemeEntity(942L, 'Reporter', null, EventType.ISSUE_CREATED_ID, null, 940L)
        SchemeEntity role = new SchemeEntity(943L, 'Project_Role', '17', customId, null, 940L)
        SchemeEntity raw = new SchemeEntity(944L, 'Project_Role', 'obsolete', missingId, null, 940L)
        Scheme scheme = new Scheme(940L, 'NotificationScheme', 'Delivery events', 'Notification routing', [assignee, reporter, role, raw])
        NotificationTypeManager registry = new NotificationTypeManager()
        registry.setSchemeTypes(['Current_Assignee': getters(NotificationType, [getDisplayName: 'Current assignee'])])
        fixture.expect('SchemeManager.getSchemeFor', [project], scheme)
        fixture.expect('Worker.getComponent', [NotificationTypeManager], registry)
        fixture.expect('Worker.getComponent', [EventTypeManager], fixture.proxy(EventTypeManager))
        EventType created = new EventType(EventType.ISSUE_CREATED_ID, 'Issue created', null, null) {
            @Override boolean isSystemEventType() { true }
        }
        fixture.expect('EventTypeManager.getEventType', [EventType.ISSUE_CREATED_ID], created)
        fixture.expect('EventTypeManager.getEventType', [EventType.ISSUE_CREATED_ID], created)
        fixture.expect('EventTypeManager.getEventType', [customId], new EventType(customId, 'Deployment finished', null, null))
        fixture.expect('EventTypeManager.getEventType', [missingId], null)
        ProjectRoleManager roleManager = fixture.proxy(ProjectRoleManager)
        fixture.expect('Worker.getComponent', [ProjectRoleManager], roleManager)
        fixture.expect('ProjectRoleManager.getProjectRole', [17L], getters(ProjectRole, [getName: 'Delivery leads']))
        fixture.expect('Worker.getComponent', [ProjectRoleManager], roleManager)
    }

    private static void assertNotificationCatalogueFailure(CustomEndpointDelegate script) {
        ClassLoader classes = script.getClass().getClassLoader()
        Project project = getters(Project, [getId: 54L, getKey: 'DEV'])
        Object links = InvokerHelper.invokeConstructorOf(classes.loadClass('Dl'), ['https://jira.example.invalid'] as Object[])
        Object scan = InvokerHelper.invokeConstructorOf(classes.loadClass('Scan'), [project, links, null] as Object[])
        for (boolean catalogueUnavailable : [true, false]) {
            JiraProjectRead jira = new JiraProjectRead()
            jira.expect('Worker.getComponent', [NotificationSchemeManager], jira.proxy(NotificationSchemeManager))
            if (catalogueUnavailable) {
                Long eventId = EventType.ISSUE_CREATED_ID
                SchemeEntity reporter = new SchemeEntity(942L, 'Reporter', null, eventId, null, 940L)
                SchemeEntity role = new SchemeEntity(943L, 'Project_Role', '17', eventId, null, 940L)
                jira.expect('SchemeManager.getSchemeFor', [project],
                    new Scheme(940L, 'NotificationScheme', 'Delivery events', 'Notification routing', [reporter, role]))
                jira.expect('Worker.getComponent', [NotificationTypeManager], null)
                jira.expect('Worker.getComponent', [EventTypeManager], null)
                jira.expect('Worker.getComponent', [ProjectRoleManager], null)
            } else {
                jira.expect('SchemeManager.getSchemeFor', [project], new IllegalStateException())
            }
            ComponentAccessor.Worker previous = ComponentAccessor.initialiseWorker(jira.proxy(ComponentAccessor.Worker))
            try {
                Object result = InvokerHelper.invokeMethod(scan, 'notificationScheme', [] as Object[])
                Map scheme = (Map) InvokerHelper.invokeMethod(result, 'toMap', null)
                if (catalogueUnavailable) {
                    Map event = nodesOfKind(scheme, 'event').first()
                    assert event.get('label') == 'event ' + EventType.ISSUE_CREATED_ID
                    assert event.get('value') == '2 recipients'
                    List<Map> grants = nodesOfKind(event, 'grant')
                    assert grants.collect { Map grant -> grant.get('label') } == ['Reporter', 'Project_Role']
                    assert grants.last().get('value') == '17'
                } else {
                    assert scheme.get('state') == 'unreadable'
                    assert scheme.get('diagnostics') == ['Read failed: IllegalStateException']
                    assert !scheme.containsKey('children')
                }
            } finally {
                ComponentAccessor.initialiseWorker(previous)
                jira.assertSettled()
            }
        }
    }

    private static void assertNotificationEvents(Map scheme) {
        assert scheme.get('id') == '940'
        assert scheme.get('value') == 'Notification routing'
        List<Map> events = nodesOfKind(scheme, 'event')
        assert events.collect { Map event -> event.get('label') } == ['Issue created', 'Deployment finished (custom event)', 'event 987']
        assert events.collect { Map event -> event.get('value') } == ['2 recipients', '1 recipient', '1 recipient']
        assert nodesOfKind(events[0], 'grant').collect { Map grant -> grant.get('label') } == ['Current assignee', 'Reporter']
        assert nodesOfKind(events[1], 'grant').first().get('value') == 'project role Delivery leads'
        assert nodesOfKind(events[2], 'grant').first().get('value') == 'obsolete'
    }

    private static void expectScreens(JiraProjectRead fixture, Project project, boolean available) {
        IssueTypeScreenSchemeManager manager = available ? fixture.proxy(IssueTypeScreenSchemeManager) : null
        fixture.expect('Worker.getComponent', [IssueTypeScreenSchemeManager], manager)
        if (!available) return
        FieldScreenLayoutItem summary = getters(FieldScreenLayoutItem, [getFieldId: 'summary', getPosition: 2,
            getOrderableField: getters(OrderableField, [getName: 'Summary'])])
        FieldScreenLayoutItem retired = getters(FieldScreenLayoutItem, [getFieldId: 'customfield_10420', getPosition: 3,
            getOrderableField: null])
        FieldScreenTab details = getters(FieldScreenTab, [getName: 'Details', getId: 45L, getPosition: 1,
            getFieldScreenLayoutItems: [summary, retired]])
        FieldScreenTab cleared = getters(FieldScreenTab, [getName: 'Previous release', getId: 47L, getPosition: 2,
            getFieldScreenLayoutItems: Collections.emptyList()])
        FieldScreen screen = getters(FieldScreen, [getId: 44L, getName: 'Delivery form', getDescription: 'Common form',
            getTabs: [details, cleared]])
        FieldScreen emptyView = getters(FieldScreen, [getId: 48L, getName: 'Unconfigured view', getDescription: null,
            getTabs: Collections.emptyList()])
        FieldScreenSchemeItem fallback = getters(FieldScreenSchemeItem, [getIssueOperation: null, getFieldScreen: screen])
        FieldScreenSchemeItem edit = getters(FieldScreenSchemeItem, [getIssueOperation: IssueOperations.EDIT_ISSUE_OPERATION,
            getFieldScreen: screen])
        FieldScreenSchemeItem create = getters(FieldScreenSchemeItem, [getIssueOperation: IssueOperations.CREATE_ISSUE_OPERATION,
            getFieldScreen: null])
        FieldScreenSchemeItem view = getters(FieldScreenSchemeItem, [getIssueOperation: IssueOperations.VIEW_ISSUE_OPERATION,
            getFieldScreen: emptyView])
        ScreenableIssueOperation appOperation = getters(ScreenableIssueOperation, [getId: 820L])
        FieldScreenSchemeItem app = getters(FieldScreenSchemeItem, [getIssueOperation: appOperation,
            getIssueOperationName: 'Review from app', getFieldScreen: screen])
        ScreenableIssueOperation unknownOperation = getters(ScreenableIssueOperation, [getId: null])
        FieldScreenSchemeItem unknown = getters(FieldScreenSchemeItem, [getIssueOperation: unknownOperation,
            getIssueOperationName: null, getFieldScreen: null])
        FieldScreenScheme screens = getters(FieldScreenScheme, [getId: 43L, getName: 'Delivery screens',
            getDescription: 'Screens shared by delivery issue types',
            getFieldScreenSchemeItems: [unknown, app, edit, view, create, fallback]])
        IssueType incident = getters(IssueType, [getName: 'Incident'])
        IssueType legacy = getters(IssueType, [getName: 'Legacy'])
        IssueType draft = getters(IssueType, [getName: 'Draft'])
        FieldScreenScheme unmapped = getters(FieldScreenScheme, [getId: 46L, getName: 'Draft screens',
            getDescription: null, getFieldScreenSchemeItems: Collections.emptyList()])
        List<IssueTypeScreenSchemeEntity> entries = [
            getters(IssueTypeScreenSchemeEntity, [getIssueTypeId: '17', getIssueTypeObject: incident, getFieldScreenScheme: screens]),
            getters(IssueTypeScreenSchemeEntity, [getIssueTypeId: '32', getIssueTypeObject: legacy, getFieldScreenScheme: null]),
            getters(IssueTypeScreenSchemeEntity, [getIssueTypeId: '55', getIssueTypeObject: draft, getFieldScreenScheme: unmapped]),
            getters(IssueTypeScreenSchemeEntity, [getIssueTypeId: null, getIssueTypeObject: null, getFieldScreenScheme: screens])]
        fixture.expect('IssueTypeScreenSchemeManager.getIssueTypeScreenScheme', [project],
            getters(IssueTypeScreenScheme, [getId: 42L, getName: 'Shared form mapping', getDescription: 'Multiple issue types',
                getEntities: entries]))
    }

    private static void assertScreenScheme(Map section) {
        assert section.get('id') == '42' && section.get('label') == 'Screens: Shared form mapping'
        assert section.get('value') == '2 screen schemes, 2 screens, 4 issue type entries. Multiple issue types'
        List<Map> entries = (List<Map>) section.get('children')
        assert entries.collect { Map row -> row.get('kind') } == ['screenScheme', 'screenScheme', 'issueTypeScreenSchemeEntry']
        assert entries.first().get('value') == 'Screens shared by delivery issue types'
        assert entries.last().get('value') == 'Legacy'
        Map draft = entries[1]
        assert draft.get('id') == '46'
        List<Map> draftChildren = (List<Map>) draft.get('children')
        assert draftChildren.first().get('value') == 'Draft'
        assert draftChildren.last().get('label') == 'Operations'
        assert draftChildren.last().get('state') == 'absent'
        assert draftChildren.last().get('value') == 'The screen scheme maps no operation.'
        List<Map> operations = (List<Map>) entries.first().get('children')
        assert operations.collect { Map row -> row.get('label') } == ['Used by issue types', 'Operation: Default (every other operation)',
            'Operation: Create', 'Operation: Edit', 'Operation: View', 'Operation: Review from app', 'Operation: operation null']
        assert operations[0].get('value') == 'Default (every other issue type), Incident'
        assert operations[2].get('state') == 'absent'
        assert ((List<Map>) operations[5].get('children')).first().get('id') == '44'
        assert operations.last().get('state') == 'absent'
        Map screen = ((List<Map>) operations[1].get('children')).first()
        assert screen.get('id') == '44' && screen.get('value') == 'Common form'
        List<Map> tabs = (List<Map>) screen.get('children')
        assert tabs.collect { Map row -> row.get('label') } == ['Tab: Details', 'Tab: Previous release']
        Map tab = tabs.first()
        assert tab.get('label') == 'Tab: Details' && tab.get('value') == 'position 1'
        List<Map> fields = (List<Map>) tab.get('children')
        assert fields.collect { Map row -> row.get('label') } == ['Summary', 'customfield_10420']
        assert fields.collect { Map row -> row.get('value') } == ['summary (position 2)', 'customfield_10420 (position 3)']
        assert tabs.last().get('state') == 'absent' && tabs.last().get('value') == 'The tab carries no field.'
        assert !tabs.last().containsKey('children')
        Map view = ((List<Map>) operations[4].get('children')).first()
        assert view.get('id') == '48' && view.get('state') == 'read'
        List<Map> viewTabs = (List<Map>) view.get('children')
        assert viewTabs.size() == 1 && viewTabs.first().get('label') == 'Tabs'
        assert viewTabs.first().get('state') == 'absent' && viewTabs.first().get('value') == 'The screen has no tab.'
    }

    private static void expectFieldLayouts(JiraProjectRead fixture, Project project, IssueTypeSchemeManager typeManager,
                                           List<IssueType> issueTypes, boolean available) {
        fixture.expect('Worker.getComponent', [FieldLayoutManager], available ? fixture.proxy(FieldLayoutManager) : null)
        if (!available) return
        FieldConfigurationScheme scheme = getters(FieldConfigurationScheme, [getId: 58L, getName: 'Editorial fields',
            getDescription: 'Used for authored work'])
        FieldLayoutItem summary = layoutItem('Summary', true, false, 'What changed?')
        FieldLayoutItem privateNote = layoutItem('Private note', false, true, null)
        FieldLayout layout = getters(FieldLayout, [getId: 59L, getName: 'Authoring', getDescription: 'Common field layout',
            getFieldLayoutItems: [summary, privateNote]])
        fixture.expect('FieldLayoutManager.getFieldConfigurationScheme', [project], scheme)
        fixture.expect('Worker.getComponent', [IssueTypeSchemeManager], typeManager)
        fixture.expect('IssueTypeSchemeManager.getIssueTypesForProject', [project], issueTypes)
        fixture.expect('FieldLayoutManager.getFieldLayout', [project, 'task'], layout)
        fixture.expect('FieldLayoutManager.getFieldLayout', [project, 'story'], layout)
        fixture.expect('FieldLayoutManager.getFieldLayout', [project, 'orphan'], null)
        fixture.expect('FieldLayoutManager.getFieldLayout', [project, 'failed'], new IllegalStateException('layout inaccessible'))
    }

    private static FieldLayoutItem layoutItem(String name, boolean required, boolean hidden, String description) {
        return getters(FieldLayoutItem, [getOrderableField: getters(OrderableField, [getName: name]),
            isRequired: required, isHidden: hidden, getRendererType: null, getRawFieldDescription: description])
    }

    private static void assertFieldLayout(Map section) {
        assert section.get('id') == '58' && section.get('value') == 'Used for authored work'
        assert ((List<String>) section.get('diagnostics')).first().contains('layout inaccessible')
        List<Map> layouts = (List<Map>) section.get('children')
        assert layouts.size() == 2 && layouts[0].get('id') == '59'
        assert layouts[1].get('state') == 'absent'
        assert ((List<Map>) layouts[1].get('children')).last().get('value') == 'Unmapped'
        List<Map> fields = (List<Map>) layouts[0].get('children')
        assert fields.collect { Map row -> row.get('label') } == ['Private note', 'Summary', 'Applies to issue types']
        assert fields.collect { Map row -> row.get('value') } == ['optional, hidden', 'required, visible', 'Task, Story']
        assert ((List<Map>) fields[1].get('children')).first().get('value') == 'What changed?'
    }

    private static void expectWorkflow(JiraProjectRead fixture, Project project, IssueTypeSchemeManager typeManager,
                                       IssueType task, boolean configured) {
        Map<String, String> mappings = new LinkedHashMap<String, String>()
        mappings.put(null, 'Delivery flow')
        mappings.put('retired-type', 'Old flow')
        AssignableWorkflowScheme scheme = getters(AssignableWorkflowScheme, [getName: 'Delivery', getId: 61L,
            getDescription: 'Default delivery workflow', getMappings: mappings, getActualDefaultWorkflow: 'Delivery flow'])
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
        descriptor.addStep(step)
        descriptor.addInitialAction(initialTransition(factory))

        fixture.expect('Worker.getComponent', [WorkflowSchemeManager], fixture.proxy(WorkflowSchemeManager))
        fixture.expect('Worker.getComponent', [WorkflowManager], fixture.proxy(WorkflowManager))
        fixture.expect('WorkflowSchemeManager.getWorkflowSchemeObj', [project], scheme)
        if (!configured) {
            fixture.expect('Worker.getComponent', [IssueTypeSchemeManager], typeManager)
            fixture.expect('IssueTypeSchemeManager.getIssueTypesForProject', [project], [task])
        }
        fixture.expect('WorkflowSchemeManager.hasDraft', [scheme], configured)
        if (configured) {
            ApplicationUser editor = getters(ApplicationUser, [getDisplayName: 'Workflow editor', getName: 'workflow-editor'])
            DraftWorkflowScheme draft = getters(DraftWorkflowScheme, [getId: 62L, getLastModifiedUser: editor,
                getLastModifiedDate: new Date(0L)])
            fixture.expect('WorkflowSchemeManager.getDraftForParent', [scheme], draft)
        }
        fixture.expect('WorkflowManager.getWorkflow', ['Delivery flow'], fixture.proxy(JiraWorkflow))
        fixture.expect('JiraWorkflow.isActive', [], configured ? new IllegalStateException('state unavailable') : true)
        fixture.expect('JiraWorkflow.isSystemWorkflow', [], false)
        fixture.expect('JiraWorkflow.hasDraftWorkflow', [], configured)
        String description = configured ? 'The published workflow' : null
        fixture.expect('JiraWorkflow.getDescription', [], description)
        if (configured) fixture.expect('JiraWorkflow.getDescription', [], description)
        Status disconnected = getters(Status, [getId: 'parked', getName: 'Parked', getStatusCategory: null])
        fixture.expect('JiraWorkflow.getLinkedStatusObjects', [], configured ? [status, disconnected] : [status])
        fixture.expect('JiraWorkflow.getLinkedStep', [status], step)
        fixture.expect('JiraWorkflow.getDescriptor', [], descriptor)
        if (configured) fixture.expect('JiraWorkflow.getLinkedStep', [disconnected], null)
        fixture.expect('JiraWorkflow.getDescriptor', [], descriptor)
        fixture.expect('JiraWorkflow.getDescriptor', [], descriptor)
        fixture.expect('JiraWorkflow.getLinkedStatus', [step], status)
        if (configured) expectRetainedWorkflow(fixture, factory)
        else fixture.expect('WorkflowManager.getWorkflow', ['Old flow'], null)
    }

    private static void assertDraftWorkflowWithoutStatuses(RestFixture rest, CustomEndpointDelegate script) {
        JiraProjectRead fixture = fullProjectFixture('software', null, null, true, null, false, null,
            { JiraProjectRead jira, Project project ->
                AssignableWorkflowScheme scheme = getters(AssignableWorkflowScheme, [getName: 'Migration', getId: 63L,
                    getDescription: null, getMappings: [task: 'Unlinked workflow'], getActualDefaultWorkflow: 'Jira Workflow'])
                jira.expect('Worker.getComponent', [WorkflowSchemeManager], jira.proxy(WorkflowSchemeManager))
                jira.expect('Worker.getComponent', [WorkflowManager], jira.proxy(WorkflowManager))
                jira.expect('WorkflowSchemeManager.getWorkflowSchemeObj', [project], scheme)
                jira.expect('WorkflowSchemeManager.hasDraft', [scheme], true)
                jira.expect('WorkflowSchemeManager.getDraftForParent', [scheme], getters(DraftWorkflowScheme,
                    [getId: 64L, getLastModifiedUser: null, getLastModifiedDate: null]))
                jira.expect('WorkflowManager.getWorkflow', ['Jira Workflow'], jira.proxy(JiraWorkflow))
                expectUnlinkedWorkflow(jira, true)
                jira.expect('WorkflowManager.getWorkflow', ['Unlinked workflow'], jira.proxy(JiraWorkflow))
                expectUnlinkedWorkflow(jira, new IllegalStateException('workflow flags unavailable'))
            })
        Map scheme = detailSections(rest, script, fixture, false).workflowScheme
        Map draft = nodesOfKind(scheme, 'workflowSchemeDraft').first()
        assert draft.get('id') == '64' && draft.get('value') == 'last changed by an unknown user'
        List<Map> layers = nodesOfKind(scheme, 'workflowLayer')
        assert layers.collect { Map layer -> layer.get('label') } == ['Layer: default (every other issue type)', 'Layer: issue type Task']
        assert !layers.last().containsKey('notes')
        List<Map> workflows = layers.collect { Map layer -> nodesOfKind(layer, 'workflow').first() }
        assert workflows.collect { Map node -> node.get('value') } == ['active, system', 'active, system state not readable']
        for (Map workflow : workflows) assertChild(workflow, 'workflowStatus', 'absent', 'The workflow has no linked status.')
    }

    private static void assertWorkflowDescriptorBoundaries(RestFixture rest, CustomEndpointDelegate script) {
        JiraProjectRead missing = fullProjectFixture('software', null, null, false, null, false, null,
            { JiraProjectRead jira, Project project ->
                jira.expect('Worker.getComponent', [WorkflowSchemeManager], null)
                jira.expect('Worker.getComponent', [WorkflowManager], jira.proxy(WorkflowManager))
            })
        Map<String, Map> unavailable = detailSections(rest, script, missing, false)
        assert unavailable.workflowScheme.get('state') == 'unreadable'
        assert unavailable.workflowScheme.get('diagnostics') == ['The workflow managers are not available in this instance.']
        assert nodesOfKind(unavailable.versions, 'version').any { Map row -> row.get('id') == '101' }

        DescriptorFactory factory = DescriptorFactory.getFactory()
        Status ready = getters(Status, [getId: 'ready', getName: 'Ready', getStatusCategory: null])
        Status queued = getters(Status, [getId: 'queued', getName: 'Queued', getStatusCategory: null])
        StepDescriptor readyStep = factory.createStepDescriptor()
        readyStep.setId(97)
        readyStep.setMetaAttributes(null)
        StepDescriptor queuedStep = factory.createStepDescriptor()
        queuedStep.setId(98)
        queuedStep.getMetaAttributes().put('jira.status.id', 'queued')

        ActionDescriptor route = workflowBoundaryAction(factory, 910, 'Route', new RestrictionDescriptor())
        route.getMetaAttributes().put(JiraWorkflow.ACTION_SCREEN_ATTRIBUTE, '49')
        // Neither a blank property name nor the separately reported screen is a property row.
        route.getMetaAttributes().put(' ', 'omit this')
        FunctionDescriptor named = factory.createFunctionDescriptor()
        named.setName('Named function')
        FunctionDescriptor typed = factory.createFunctionDescriptor()
        typed.setType('class')
        FunctionDescriptor unnamed = factory.createFunctionDescriptor()
        route.getPreFunctions().add(named)
        route.getPreFunctions().add(typed)
        route.getPreFunctions().add(unnamed)
        readyStep.getActions().add(route)

        ConditionsDescriptor noList = factory.createConditionsDescriptor()
        noList.setConditions(null)
        RestrictionDescriptor incompleteGroup = new RestrictionDescriptor()
        incompleteGroup.setConditionsDescriptor(noList)
        ActionDescriptor inspect = workflowBoundaryAction(factory, 911, 'Inspect', incompleteGroup)
        inspect.setMetaAttributes(null)
        readyStep.getActions().add(inspect)

        ConditionsDescriptor failingGroup = factory.createConditionsDescriptor()
        failingGroup.setConditions(new WorkflowConditionsReadFailure())
        RestrictionDescriptor failingRestriction = new RestrictionDescriptor()
        failingRestriction.setConditionsDescriptor(failingGroup)
        ActionDescriptor confirm = workflowBoundaryAction(factory, 912, 'Confirm', failingRestriction)
        confirm.getMetaAttributes().put('jira.description', 'Usable despite unreadable conditions')
        readyStep.getActions().add(confirm)

        for (boolean failGlobals : [true, false]) {
            WorkflowDescriptor descriptor = new WorkflowActionReadFailure(failGlobals)
            descriptor.addStep(readyStep)
            descriptor.addStep(queuedStep)
            ActionDescriptor loose = workflowBoundaryAction(factory, 913, failGlobals ? 'Create' : 'Requeue', null)
            if (failGlobals) descriptor.addInitialAction(loose)
            else descriptor.addGlobalAction(loose)

            JiraProjectRead fixture = fullProjectFixture('software', null, null, false, null, false, null,
                { JiraProjectRead jira, Project project ->
                    AssignableWorkflowScheme scheme = getters(AssignableWorkflowScheme, [getName: 'Workflow boundaries',
                        getId: 96L, getDescription: null, getMappings: [review: 'Unreachable descriptor'],
                        getActualDefaultWorkflow: 'Boundary workflow'])
                    jira.expect('Worker.getComponent', [WorkflowSchemeManager], jira.proxy(WorkflowSchemeManager))
                    jira.expect('Worker.getComponent', [WorkflowManager], jira.proxy(WorkflowManager))
                    jira.expect('WorkflowSchemeManager.getWorkflowSchemeObj', [project], scheme)
                    jira.expect('Worker.getComponent', [IssueTypeSchemeManager], jira.proxy(IssueTypeSchemeManager))
                    jira.expect('IssueTypeSchemeManager.getIssueTypesForProject', [project], new IllegalStateException('types offline'))
                    jira.expect('WorkflowSchemeManager.hasDraft', [scheme], false)
                    expectWorkflowBoundaryStatus(jira, 'Boundary workflow', [ready, queued])
                    jira.expect('JiraWorkflow.getLinkedStep', [ready], readyStep)
                    jira.expect('JiraWorkflow.getLinkedStep', [queued], queuedStep)
                    jira.expect('JiraWorkflow.getDescriptor', [], descriptor)
                    jira.expect('JiraWorkflow.getDescriptor', [], descriptor)
                    expectWorkflowBoundaryStatus(jira, 'Unreachable descriptor', [queued])
                    jira.expect('JiraWorkflow.getLinkedStep', [queued], queuedStep)
                    jira.expect('JiraWorkflow.getDescriptor', [], new IllegalStateException('descriptor offline'))
                    jira.expect('JiraWorkflow.getDescriptor', [], new IllegalStateException('descriptor offline'))
                })
            Map scheme = detailSections(rest, script, fixture, false).workflowScheme
            assert scheme.get('diagnostics') == [
                'The issue types of this project could not be read (Read failed: IllegalStateException - types offline), so a layer cannot be checked against them.']
            List<Map> layers = nodesOfKind(scheme, 'workflowLayer')
            assert layers.collect { Map layer -> layer.get('label') } == [
                'Layer: default (every other issue type)', 'Layer: issue type review']
            assert !layers.last().containsKey('notes')
            Map workflow = nodesOfKind(layers.first(), 'workflow').first()
            List<Map> statuses = nodesOfKind(workflow, 'workflowStatus')
            assert statuses.collect { Map status -> status.get('id') } == ['ready', 'queued']
            assertChild(statuses.first(), 'workflowStatusProperties', 'absent', 'No property is set.')
            Map queuedTransitions = nodesOfKind(statuses.last(), 'workflowTransition').first()
            assert queuedTransitions.get('state') == 'read'
            assert queuedTransitions.get('value').toString().contains('1 global or initial transition')
            Map looseGroup = nodesOfKind(workflow, 'workflowTransitionGroup').first()
            assert nodesOfKind(looseGroup, 'workflowTransition').collect { Map row -> row.get('label') } == [
                failGlobals ? 'Transition: Create' : 'Transition: Requeue']

            List<Map> actions = nodesOfKind(statuses.first(), 'workflowTransition')
            assert actions.collect { Map action -> action.get('id') } == ['910', '911', '912']
            assertChild(actions[0], 'workflowCondition', 'unreadable', 'The list could not be read, so this is not an empty list.')
            assertChild(actions[0], 'workflowScreen', 'read', 'screen 49')
            assertChild(actions[0], 'workflowTransitionProperties', 'absent', 'No property is set.')
            List<Map> functionGroups = nodesOfKind(actions[0], 'workflowFunction')
            assert descriptorNames(functionGroups.first()) == ['Named function', 'class', 'unnamed entry']
            assert nodesOfKind(functionGroups.first(), 'workflowFunctionItem').collect { Map row -> row.get('value') } == [null, 'class', null]
            assert functionGroups.last().get('state') == 'absent' && functionGroups.last().get('value') == 'none'
            assertChild(actions[1], 'workflowCondition', 'absent', 'none')
            assertChild(actions[1], 'workflowScreen', 'absent', 'No screen, the transition happens without a form')
            assertChild(actions[1], 'workflowTransitionProperties', 'absent', 'No property is set.')
            assertChild(actions[2], 'workflowCondition', 'unreadable', 'The list could not be read, so this is not an empty list.')
            assertChild(actions[2], 'workflowTransitionProperties', 'read', 'jira.description = Usable despite unreadable conditions')

            Map broken = nodesOfKind(layers.last(), 'workflow').first()
            Map deadEnd = nodesOfKind(nodesOfKind(broken, 'workflowStatus').first(), 'workflowTransition').first()
            assert deadEnd.get('state') == 'absent' && deadEnd.get('value').toString().contains('this status cannot leave it')
            assertChild(broken, 'workflowTransitionGroup', 'unreadable', 'Read failed: IllegalStateException - descriptor offline')
        }
    }

    private static ActionDescriptor workflowBoundaryAction(DescriptorFactory factory, int id, String name,
                                                           RestrictionDescriptor restriction) {
        ActionDescriptor action = factory.createActionDescriptor()
        action.setId(id)
        action.setName(name)
        action.setRestriction(restriction)
        action.setUnconditionalResult(factory.createResultDescriptor())
        return action
    }

    private static void expectWorkflowBoundaryStatus(JiraProjectRead jira, String name, List<Status> statuses) {
        jira.expect('WorkflowManager.getWorkflow', [name], jira.proxy(JiraWorkflow))
        jira.expect('JiraWorkflow.isActive', [], true)
        jira.expect('JiraWorkflow.isSystemWorkflow', [], false)
        jira.expect('JiraWorkflow.hasDraftWorkflow', [], false)
        jira.expect('JiraWorkflow.getDescription', [], null)
        jira.expect('JiraWorkflow.getLinkedStatusObjects', [], statuses)
    }

    private static final class WorkflowActionReadFailure extends WorkflowDescriptor {
        private final boolean globalsUnavailable

        WorkflowActionReadFailure(boolean globalsUnavailable) {
            this.globalsUnavailable = globalsUnavailable
        }

        @Override
        List getGlobalActions() {
            if (globalsUnavailable) throw new IllegalStateException('global actions offline')
            return super.getGlobalActions()
        }

        @Override
        List getInitialActions() {
            if (!globalsUnavailable) throw new IllegalStateException('initial actions offline')
            return super.getInitialActions()
        }
    }

    private static final class WorkflowConditionsReadFailure extends AbstractList<ConditionDescriptor> {
        @Override
        int size() { return 1 }

        @Override
        ConditionDescriptor get(int index) { throw new IllegalStateException('condition offline') }
    }

    private static void expectUnlinkedWorkflow(JiraProjectRead jira, Object system) {
        jira.expect('JiraWorkflow.isActive', [], true)
        jira.expect('JiraWorkflow.isSystemWorkflow', [], system)
        jira.expect('JiraWorkflow.hasDraftWorkflow', [], false)
        jira.expect('JiraWorkflow.getDescription', [], null)
        jira.expect('JiraWorkflow.getLinkedStatusObjects', [], Collections.emptyList())
    }

    private static void expectRetainedWorkflow(JiraProjectRead fixture, DescriptorFactory factory) {
        Status archived = getters(Status, [getId: 'archived', getName: 'Archived', getStatusCategory: null])
        Status detached = getters(Status, [getId: 'detached', getName: 'Detached', getStatusCategory: null])
        StepDescriptor archivedStep = factory.createStepDescriptor()
        archivedStep.setId(81)
        StepDescriptor detachedStep = factory.createStepDescriptor()
        detachedStep.setId(82)
        ActionDescriptor resume = factory.createActionDescriptor()
        resume.setId(83)
        resume.setName('Resume old work')
        ResultDescriptor missingTarget = factory.createResultDescriptor()
        missingTarget.setStep(999)
        resume.setUnconditionalResult(missingTarget)
        detachedStep.getActions().add(resume)
        ActionDescriptor relocate = factory.createActionDescriptor()
        relocate.setId(84)
        relocate.setName('Move to an unlinked step')
        ResultDescriptor unlinkedTarget = factory.createResultDescriptor()
        unlinkedTarget.setStep(85)
        relocate.setUnconditionalResult(unlinkedTarget)
        detachedStep.getActions().add(relocate)
        StepDescriptor unlinkedStep = factory.createStepDescriptor()
        unlinkedStep.setId(85)
        ActionDescriptor refresh = factory.createActionDescriptor()
        refresh.setId(86)
        refresh.setName('Refresh detached work')
        ResultDescriptor stay = factory.createResultDescriptor()
        stay.setStep(-1)
        refresh.setUnconditionalResult(stay)
        detachedStep.getActions().add(refresh)
        ActionDescriptor unspecified = factory.createActionDescriptor()
        unspecified.setId(87)
        unspecified.setName('Transition with no result')
        detachedStep.getActions().add(unspecified)
        ActionDescriptor approve = factory.createActionDescriptor()
        approve.setId(88)
        approve.setName('Return to archived')
        ResultDescriptor archivedTarget = factory.createResultDescriptor()
        archivedTarget.setStep(81)
        approve.setUnconditionalResult(archivedTarget)
        detachedStep.getActions().add(approve)
        WorkflowDescriptor descriptor = factory.createWorkflowDescriptor()
        descriptor.addStep(archivedStep)
        descriptor.addStep(detachedStep)
        descriptor.addStep(unlinkedStep)
        fixture.expect('WorkflowManager.getWorkflow', ['Old flow'], fixture.proxy(JiraWorkflow))
        fixture.expect('JiraWorkflow.isActive', [], false)
        fixture.expect('JiraWorkflow.isSystemWorkflow', [], false)
        fixture.expect('JiraWorkflow.hasDraftWorkflow', [], false)
        fixture.expect('JiraWorkflow.getDescription', [], null)
        fixture.expect('JiraWorkflow.getLinkedStatusObjects', [], [archived, detached])
        fixture.expect('JiraWorkflow.getLinkedStep', [archived], archivedStep)
        fixture.expect('JiraWorkflow.getDescriptor', [], descriptor)
        fixture.expect('JiraWorkflow.getLinkedStep', [detached], detachedStep)
        fixture.expect('JiraWorkflow.getDescriptor', [], descriptor)
        fixture.expect('JiraWorkflow.getDescriptor', [], descriptor)
        fixture.expect('JiraWorkflow.getLinkedStatus', [unlinkedStep], null)
        fixture.expect('JiraWorkflow.getDescriptor', [], descriptor)
        fixture.expect('JiraWorkflow.getLinkedStatus', [archivedStep], new IllegalStateException('status unavailable'))
        fixture.expect('JiraWorkflow.getDescriptor', [], descriptor)
    }

    private static ActionDescriptor initialTransition(DescriptorFactory factory) {
        ActionDescriptor action = factory.createActionDescriptor()
        action.setId(28)
        action.setName('Submit')
        action.getMetaAttributes().put(JiraWorkflow.ACTION_SCREEN_ATTRIBUTE, '42')
        action.getMetaAttributes().put('jira.description', 'Intake transition')
        action.getMetaAttributes().put('fixture.property', 'tracked')
        ConditionsDescriptor root = factory.createConditionsDescriptor()
        ConditionDescriptor named = factory.createConditionDescriptor()
        named.setType('class')
        named.getArgs().put('class.name', 'fixtures.CheckRole')
        ConditionsDescriptor nested = factory.createConditionsDescriptor()
        ConditionDescriptor module = factory.createConditionDescriptor()
        module.setType('class')
        module.getArgs().put('full.module.key', 'fixture.workflow:checkAccess')
        nested.setConditions([module])
        root.setConditions([named, nested])
        RestrictionDescriptor restriction = new RestrictionDescriptor()
        restriction.setConditionsDescriptor(root)
        action.setRestriction(restriction)
        ValidatorDescriptor validator = factory.createValidatorDescriptor()
        validator.setType('class')
        validator.getArgs().put('class.name', 'EnsureSummary')
        action.getValidators().add(validator)
        action.getPreFunctions().add(function(factory, 'fixtures.PrepareIntake'))
        action.getPostFunctions().add(function(factory, 'fixtures.CaptureRoute'))
        ResultDescriptor result = factory.createResultDescriptor()
        result.setStep(14)
        result.getPreFunctions().add(function(factory, 'fixtures.BeforeStep'))
        result.getPostFunctions().add(function(factory, 'fixtures.AfterStep'))
        action.setUnconditionalResult(result)
        return action
    }

    private static FunctionDescriptor function(DescriptorFactory factory, String name) {
        FunctionDescriptor value = factory.createFunctionDescriptor()
        value.setType('class')
        value.getArgs().put('class.name', name)
        return value
    }

    private static void assertWorkflow(Map scheme, boolean configured) {
        assert scheme.get('label') == 'Workflows: Delivery'
        List<Map> layers = (List<Map>) scheme.get('children')
        assert layers.collect { Map node -> node.get('label') } == ['Unpublished draft',
            'Layer: default (every other issue type)', 'Layer: issue type retired-type']
        Map draft = layers.first()
        if (configured) {
            assert draft.get('id') == '62'
            assert draft.get('value').toString().startsWith('last changed by Workflow editor (workflow-editor), on ')
            assert ((List<String>) draft.get('notes')).first().contains('The draft is not in effect')
        } else {
            assert draft.get('state') == 'absent'
        }
        Map workflow = ((List<Map>) layers[1].get('children')).first()
        assert workflow.get('value') == (configured ? 'active state not readable, custom, has an unpublished draft' : 'active, custom')
        List<Map> nodes = (List<Map>) workflow.get('children')
        List<Map> statuses = nodesOfKind(workflow, 'workflowStatus')
        Map status = statuses.first()
        if (configured) {
            assert nodesOfKind(workflow, 'workflowDescription').first().get('value') == 'The published workflow'
            assert statuses.last().get('id') == 'parked'
            assert statuses.last().get('state') == 'unreadable'
            assert statuses.last().get('diagnostics') == ['The status is linked to no workflow step.']
        }
        assert status.get('value') == 'category In Progress'
        List<Map> statusChildren = (List<Map>) status.get('children')
        assert statusChildren.first().get('value') == 'jira.status.id = work'
        assert statusChildren.last().get('state') == 'read'
        assert statusChildren.last().get('value').toString().contains('2 global or initial transitions')
        List<Map> transitions = (List<Map>) nodes.last().get('children')
        Map action = transitions.first()
        assert action.get('label') == 'Transition: Refresh'
        assert action.get('value') == 'stays in the status it started from'
        assertInitialTransition(transitions.last())
        assert ((List<String>) layers.last().get('notes')).first().contains('not in the issue type scheme')
        Map retained = nodesOfKind(layers.last(), 'workflow').first()
        if (configured) {
            assert retained.get('value') == 'inactive, custom'
            List<Map> results = nodesOfKind(retained, 'workflowStatus')
            assert results.collect { Map node -> node.get('id') } == ['archived', 'detached']
            Map deadEnd = nodesOfKind(results.first(), 'workflowTransition').first()
            assert deadEnd.get('state') == 'absent' && deadEnd.get('value').toString().contains('this status cannot leave it')
            List<Map> transitionsOut = nodesOfKind(results.last(), 'workflowTransition')
            assert transitionsOut.collect { Map transition -> transition.get('id') } == ['83', '84', '86', '87', '88']
            assert transitionsOut.collect { Map transition -> transition.get('value') } == [
                'target step 999 is not in this workflow', 'target step 85 is linked to no status',
                'stays in Detached', 'the transition names no result, so its target is unknown',
                'target not readable: IllegalStateException']
            assert nodesOfKind(retained, 'workflowTransitionGroup').first().get('state') == 'absent'
        } else {
            assert retained.get('state') == 'unreadable'
        }
    }

    private static void assertInitialTransition(Map action) {
        assert action.get('id') == '28' && action.get('value') == 'to In progress'
        List<Map> details = (List<Map>) action.get('children')
        assert details.collect { Map node -> node.get('label') } == ['Conditions', 'Validators', 'Pre functions',
            'Post functions', 'Transition screen', 'Transition properties']
        assert descriptorNames(details[0]) == ['CheckRole', 'fixture.workflow:checkAccess']
        assert descriptorNames(details[1]) == ['EnsureSummary']
        assert descriptorNames(details[2]) == ['PrepareIntake', 'BeforeStep']
        assert descriptorNames(details[3]) == ['CaptureRoute', 'AfterStep']
        assert details[4].get('id') == '42'
        assert descriptorNames(details[5]).toSet() == ['jira.description', 'fixture.property'] as Set
    }

    private static List<String> descriptorNames(Map group) {
        return ((List<Map>) group.get('children')).collect { Map node -> (String) node.get('label') }
    }

    private static Version version(Long id, String name, boolean released, boolean archived, Long sequence, String description) {
        return getters(Version, [getId: id, getName: name, isReleased: released, isArchived: archived,
            getSequence: sequence, getStartDate: null, getReleaseDate: null, getDescription: description])
    }

    private static <T> T getters(Class<T> api, Map<String, Object> values) {
        InvocationHandler handler = { Object proxy, Method method, Object[] args ->
            if (method.declaringClass == Object && method.name == 'hashCode') return System.identityHashCode(proxy)
            if (method.declaringClass == Object && method.name == 'equals') return proxy.is(args[0])
            if (method.parameterCount != 0 || !values.containsKey(method.name)) {
                throw new AssertionError((Object) (api.simpleName + '.' + method.name))
            }
            Object value = values.get(method.name)
            if (value instanceof Throwable) throw (Throwable) value
            return value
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
