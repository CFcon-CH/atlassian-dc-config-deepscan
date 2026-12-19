import com.atlassian.sal.api.component.ComponentLocator
import com.atlassian.sal.api.rdbms.ConnectionCallback
import com.atlassian.sal.api.rdbms.TransactionalExecutor
import com.atlassian.sal.api.rdbms.TransactionalExecutorFactory
import com.onresolve.scriptrunner.runner.rest.common.CustomEndpointDelegate
import groovy.json.JsonSlurper
import groovy.transform.TypeChecked
import platform.fixture.http.RestFixture

import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DatabaseMetaData
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.SQLException

@TypeChecked
final class ScriptedJdbc implements InvocationHandler {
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

    void expect(String method, List<?> arguments = Collections.emptyList(), Object result = null) {
        pending.addLast(new Step(method, arguments, result))
    }

    <T> T handle(Class<T> api) {
        return api.cast(Proxy.newProxyInstance(api.classLoader, [api] as Class[], this))
    }

    @Override
    Object invoke(Object ignored, Method method, Object[] args) throws SQLException {
        String name = method.declaringClass.simpleName + '.' + method.name
        List<?> supplied = args == null ? Collections.emptyList() : Arrays.asList(args)
        Step expected = pending.peekFirst()
        if (expected == null || expected.method != name || expected.arguments != supplied) {
            String detail = name + supplied + ' (expected ' + (expected == null ? 'nothing' : expected.method + expected.arguments) + ')'
            unexpected.add(detail)
            throw new AssertionError((Object) detail)
        }
        pending.removeFirst()
        if (expected.result instanceof SQLException) throw (SQLException) expected.result
        return expected.result
    }

    void assertSettled() {
        assert unexpected.isEmpty(): unexpected
        assert pending.isEmpty(): pending.peekFirst().method
    }

    private void catalog(String table, List<String> columns) {
        expect('DatabaseMetaData.getColumns', [null, null, table, null], handle(ResultSet))
        for (String column : columns) {
            expect('ResultSet.next', [], true)
            expect('ResultSet.getString', ['COLUMN_NAME'], column)
        }
        expect('ResultSet.next', [], false)
        expect('ResultSet.close')
    }

    Connection find(boolean broken) {
        expect('Connection.getMetaData', [], handle(DatabaseMetaData))
        catalog('content', ['contentid', 'contenttype', 'title', 'creator', 'creationdate', 'lastmodifier',
            'lastmoddate', 'prevver', 'content_status', 'spaceid', 'version'])
        expect('Connection.getMetaData', [], handle(DatabaseMetaData))
        catalog('spaces', ['spaceid', 'spacekey', 'spacename', 'spacetype', 'spacestatus', 'creator', 'creationdate', 'homepage'])
        expect('Connection.getMetaData', [], handle(DatabaseMetaData))
        catalog('user_mapping', ['user_key', 'username', 'lower_username'])
        expect('Connection.getMetaData', [], handle(DatabaseMetaData))
        catalog('cwd_user', ['id', 'user_name', 'lower_user_name', 'display_name', 'directory_id'])
        String sql = 'SELECT s.spacekey, s.spacename, s.spacestatus, ' +
            '(SELECT COUNT(*) FROM content c WHERE c.spaceid = s.spaceid ' +
            'AND c.contenttype = ? AND c.content_status = ? AND c.prevver IS NULL) AS pages ' +
            'FROM spaces s WHERE LOWER(s.spacekey) LIKE ? OR LOWER(s.spacename) LIKE ? ' +
            'ORDER BY CASE WHEN LOWER(s.spacekey) = ? THEN 0 WHEN LOWER(s.spacekey) LIKE ? THEN 1 ' +
            'WHEN LOWER(s.spacename) LIKE ? THEN 2 ELSE 3 END, LOWER(s.spacekey)'
        expect('Connection.prepareStatement', [sql], handle(PreparedStatement))
        List<String> bindings = ['PAGE', 'current', '%dev%', '%dev%', 'dev', 'dev%', 'dev%']
        bindings.eachWithIndex { String value, int index -> expect('PreparedStatement.setString', [index + 1, value]) }
        if (broken) {
            expect('PreparedStatement.executeQuery', [], new SQLException('catalogued read failed'))
        } else {
            expect('PreparedStatement.executeQuery', [], handle(ResultSet))
            expect('ResultSet.next', [], true)
            ['spacekey': 'DEV', 'spacename': 'Dev & Ops', 'spacestatus': 'CURRENT', 'pages': '8'].each {
                String column, String value -> expect('ResultSet.getString', [column], value)
            }
            expect('ResultSet.next', [], false)
            expect('ResultSet.close')
        }
        expect('Statement.close')
        expect('Connection.close')
        return handle(Connection)
    }
}

@TypeChecked
final class SchemeLocator extends ComponentLocator {
    Object factory
    final List<String> requests = new ArrayList<String>()

    @Override
    protected <T> T getComponentInternal(Class<T> type) {
        requests.add(type.name)
        return type.cast(factory)
    }
}

@TypeChecked
final class ReadOnlyExecutor implements TransactionalExecutor, TransactionalExecutorFactory {
    Connection connection
    int factories
    int callbacks

    @Override TransactionalExecutor createReadOnly() { factories++; return this }

    @Override <A> A execute(ConnectionCallback<A> callback) {
        callbacks++
        try {
            return callback.execute(connection)
        } finally {
            connection.close()
        }
    }
}

@TypeChecked
final class RouteProbe extends CustomEndpointDelegate {
    @Override Object run() { return null }

    void add(String verb, Closure<?> handler) {
        register('routeProbe', [httpMethod: verb], handler)
    }
}

@TypeChecked
static CustomEndpointDelegate loadScript(ClassLoader loader) {
    return CustomEndpointDelegate.cast(Class.forName('confluenceDCspaceInfo', true, loader).getDeclaredConstructor().newInstance())
}

@TypeChecked
static RestFixture loadProvider(String namespace, ClassLoader loader) {
    return RestFixture.cast(Class.forName('platform.fixture.http.' + namespace + '.Provider', true, loader).getDeclaredConstructor().newInstance())
}

@TypeChecked
static void requireMissing(String name, ClassLoader loader) {
    try {
        Class.forName(name, false, loader)
        throw new AssertionError((Object) ('Unexpected class on endpoint loader: ' + name))
    } catch (ClassNotFoundException expected) {
        assert expected.message.contains(name)
    }
}

@TypeChecked
static RestFixture.Reply sendRequest(CustomEndpointDelegate endpoint, RestFixture fixture,
                                     Map<String, String> parameters, SchemeLocator locator) {
    ComponentLocator.setComponentLocator(locator)
    AutoCloseable installed = fixture.install()
    try {
        Object reply = endpoint.route('spaceInfo', 'GET').dispatch(fixture.query(parameters), '', null)
        assert fixture.responseType().isInstance(reply)
        return fixture.snapshot(reply)
    } finally {
        installed.close()
        ComponentLocator.setComponentLocator(null)
    }
}

@TypeChecked
static Map<?, ?> json(RestFixture.Reply reply, int status) {
    assert reply.status() == status
    assert reply.type() == 'application/json; charset=UTF-8'
    assert reply.disposition() == null
    return (Map<?, ?>) new JsonSlurper().parseText((String) reply.entity())
}

@TypeChecked
static void checkRouteContracts() {
    RouteProbe router = new RouteProbe()
    router.add('GET') { Object params, String body -> body }
    router.add('POST') { Object params, String body, Object request -> request }
    assert router.route('routeProbe', 'GET').dispatch(null, 'body', 'request') == 'body'
    assert router.route('routeProbe', 'POST').dispatch(null, 'body', 'request') == 'request'
    try {
        router.add('GET') { Object a, String b -> b }
        assert false: 'accepted a duplicate route'
    } catch (IllegalArgumentException expected) {
        assert expected.message.contains('Duplicate route')
    }
    try {
        router.add('PUT') { String body -> body }
        assert false: 'accepted an invalid handler arity'
    } catch (IllegalArgumentException expected) {
        assert expected.message.contains('arity')
    }
    try {
        router.route('routeProbe', 'DELETE')
        assert false: 'resolved an unregistered route'
    } catch (IllegalArgumentException expected) {
        assert expected.message.contains('No route')
    }
}

@TypeChecked
void runProfile(String profile) {
    CustomEndpointDelegate endpoint = loadScript(getClass().classLoader)
    ClassLoader loader = endpoint.getClass().classLoader
    endpoint.run()
    checkRouteContracts()
    assert endpoint.routeKeys() == ['spaceInfo GET'] as Set<String>
    assert endpoint.route('spaceInfo', 'GET').config.get('groups') == ['confluence-administrators']
    assert endpoint.route('spaceInfo', 'GET').handler.maximumNumberOfParameters == 2

    String namespace = profile == 'javax' ? 'javax' : 'jakarta'
    RestFixture fixture = loadProvider(namespace, loader)
    if (profile == 'both') {
        assert loadProvider('javax', loader).responseType() != fixture.responseType()
    } else {
        String absent = namespace == 'javax' ? 'jakarta' : 'javax'
        requireMissing(absent + '.ws.rs.core.Response', loader)
    }
    SchemeLocator noRead = new SchemeLocator()
    Map<?, ?> shortQuery = json(sendRequest(endpoint, fixture, [find: ' d '], noRead), 200)
    assert shortQuery == [ok: true, tooShort: true, minimum: 2, hits: []]
    assert noRead.requests.isEmpty()

    String factoryName = 'com.atlassian.sal.api.rdbms.TransactionalExecutorFactory'
    SchemeLocator notAvailable = new SchemeLocator()
    Map<?, ?> unavailable = json(sendRequest(endpoint, fixture, [format: 'json'], notAvailable), 500)
    assert unavailable.get('ok') == false
    assert unavailable.get('stage') == 'The database executor'
    assert unavailable.get('error').toString().contains('No statement was attempted')
    if (profile == 'no-sal') {
        requireMissing(factoryName, loader)
        assert unavailable.get('error').toString().contains('ClassNotFoundException')
        assert notAvailable.requests.isEmpty()
        return
    }
    assert notAvailable.requests == [factoryName]
    for (boolean broken : [false, true]) {
        ScriptedJdbc jdbc = new ScriptedJdbc()
        ReadOnlyExecutor readOnly = new ReadOnlyExecutor(connection: jdbc.find(broken))
        SchemeLocator locator = new SchemeLocator(factory: readOnly)
        RestFixture.Reply reply = sendRequest(endpoint, fixture, [find: ' Dev ', format: 'json'], locator)
        assert locator.requests == [factoryName]
        assert readOnly.factories == 1 && readOnly.callbacks == 1
        jdbc.assertSettled()
        Map<?, ?> response = json(reply, broken ? 500 : 200)
        if (broken) {
            assert response.get('ok') == false && response.get('stage') == 'The space search'
            assert response.get('error').toString().contains('SQLException - catalogued read failed')
        } else {
            assert response.get('ok') == true && response.get('more') == false
            assert response.get('hits') == [[key: 'DEV', name: 'Dev & Ops', status: 'CURRENT', pages: '8']]
        }
    }
}

String profile = System.getProperty('fixture.profile')
assert profile in ['javax', 'jakarta', 'both', 'no-sal']
runProfile(profile)
println "SpaceInfo platform contracts passed: ${profile}"
