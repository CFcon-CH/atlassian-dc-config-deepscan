import com.atlassian.jira.component.ComponentAccessor
import com.atlassian.jira.config.properties.ApplicationProperties
import com.atlassian.jira.project.Project
import com.atlassian.jira.project.ProjectManager
import com.atlassian.jira.util.BuildUtilsInfo
import com.atlassian.sal.api.pluginsettings.PluginSettingsFactory
import com.onresolve.scriptrunner.runner.rest.common.CustomEndpointDelegate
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
