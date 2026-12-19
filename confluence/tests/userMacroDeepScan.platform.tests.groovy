import com.atlassian.confluence.impl.renderer.persistence.UserMacroStore
import com.atlassian.confluence.renderer.UserMacroConfig
import com.atlassian.confluence.renderer.UserMacroLibrary
import com.atlassian.sal.api.component.ComponentLocator
import com.onresolve.scriptrunner.runner.rest.common.CustomEndpointDelegate
import groovy.json.JsonSlurper
import groovy.transform.TypeChecked
import platform.fixture.http.RestFixture

@TypeChecked
final class UserMacroPlatformSuite {
    static final class Store implements UserMacroStore {
        final Map<String, UserMacroConfig> configs = new LinkedHashMap<String, UserMacroConfig>()
        final List<String> individualReads = new ArrayList<String>()
        boolean failFirstRead
        int bulkReads
        @Override UserMacroConfig get(String name) {
            individualReads.add(name)
            if (name == 'broken') throw new IllegalArgumentException('Synthetic definition could not be read')
            return configs.get(name)
        }
        @Override Map<String, UserMacroConfig> getAll() {
            bulkReads++
            if (bulkReads == 1 && failFirstRead) throw new IllegalStateException('Synthetic bulk read failed')
            return new LinkedHashMap<String, UserMacroConfig>(configs)
        }
        @Override Set<String> getNames() { throw new AssertionError('Unexpected storage name enumeration') }
        @Override void put(String name, UserMacroConfig value) { throw new AssertionError('Report attempted to write a macro') }
        @Override void remove(String name) { throw new AssertionError('Report attempted to remove a macro') }
    }

    static final class Components extends ComponentLocator {
        UserMacroLibrary library
        int reads
        @Override protected <T> T getComponentInternal(Class<T> type) {
            if (type != UserMacroLibrary) throw new AssertionError('Unexpected component: ' + type.name)
            reads++
            return type.cast(library)
        }
    }

    static void main(String[] args) {
        ClassLoader loader = UserMacroPlatformSuite.class.classLoader
        CustomEndpointDelegate script = CustomEndpointDelegate.cast(Class.forName('userMacroDeepScan', true, loader)
            .getDeclaredConstructor().newInstance())
        script.run()
        assert script.routeKeys() == (['userMacros GET', 'userMacros POST'] as Set<String>)
        CustomEndpointDelegate.Endpoint get = script.route('userMacros', 'GET')
        CustomEndpointDelegate.Endpoint post = script.route('userMacros', 'POST')
        for (CustomEndpointDelegate.Endpoint route : [get, post]) {
            assert route.config.get('groups') == ['confluence-administrators']
            assert route.handler.maximumNumberOfParameters == 2
        }
        RestFixture fixture = RestFixture.cast(Class.forName('platform.fixture.http.' + args[0] + '.Provider', true, loader)
            .getDeclaredConstructor().newInstance())
        Components components = new Components()
        Map<?, ?> refused = json(request(post, fixture, [:], '{malformed', components), 400)
        assert refused.get('ok') == false
        assert components.reads == 0
        Map<?, ?> unavailable = json(request(get, fixture, [format: 'json'], '', components), 503)
        assert unavailable.containsKey('count') && unavailable.get('count') == null
        assert unavailable.get('readComplete') == false && unavailable.get('macros') == []

        Store store = new Store(failFirstRead: true)
        store.configs.put('healthy', config('', 'Healthy', 'synthetic body'))
        store.configs.put('other', config('other', 'Other', 'different fixture body'))
        store.configs.put('broken', config('broken', 'Broken', 'not reachable'))
        components.library = new UserMacroLibrary(store, null, null)
        Map<?, ?> report = json(request(post, fixture, [format: 'html', name: 'other'],
            '{"format":"json","name":"healthy","template":false,"analyze":false}', components), 200)
        assert store.bulkReads == 2
        assert store.individualReads == ['broken', 'healthy', 'other']
        assert report.get('readComplete') == false
        assert report.get('count') == 1 && report.get('filteredByName') == 'healthy'
        assert report.get('writeOperationsPerformed') == false
        List<?> diagnostics = (List<?>) report.get('diagnostics')
        assert diagnostics.any { Object item -> item.toString().contains('Synthetic bulk read failed') }
        assert diagnostics.any { Object item -> item.toString().contains('getMacro(broken) failed') }
        Map<?, ?> macro = (Map<?, ?>) ((List<?>) report.get('macros')).first()
        assert macro.get('macroKey') == 'healthy' && macro.get('name') == 'healthy'
        assert macro.get('title') == 'Healthy' && macro.get('templateAvailable') == true
        assert !macro.containsKey('template') && !macro.containsKey('analysis')

        Store empty = new Store()
        components.library = new UserMacroLibrary(empty, null, null)
        Map<?, ?> emptyReport = json(request(get, fixture, [format: 'json'], '', components), 200)
        assert emptyReport.get('readComplete') == true && emptyReport.get('count') == 0
        assert emptyReport.get('diagnostics') == [] && empty.individualReads == []
        println "User macro HTTP behavior passed (${args[0]})"
    }

    private static UserMacroConfig config(String name, String title, String template) {
        UserMacroConfig config = new UserMacroConfig()
        config.setName(name)
        config.setTitle(title)
        config.setTemplate(template)
        return config
    }

    private static RestFixture.Reply request(CustomEndpointDelegate.Endpoint route, RestFixture fixture,
                                            Map<String, String> query, String body, Components components) {
        ComponentLocator.setComponentLocator(components)
        AutoCloseable installed = fixture.install()
        try {
            Object raw = route.dispatch(fixture.query(query), body, null)
            assert fixture.responseType().isInstance(raw)
            return fixture.snapshot(raw)
        } finally {
            installed.close()
            ComponentLocator.setComponentLocator(null)
        }
    }

    private static Map<?, ?> json(RestFixture.Reply reply, int status) {
        assert reply.status() == status
        assert reply.type() == 'application/json; charset=utf-8'
        return (Map<?, ?>) new JsonSlurper().parseText((String) reply.entity())
    }
}
