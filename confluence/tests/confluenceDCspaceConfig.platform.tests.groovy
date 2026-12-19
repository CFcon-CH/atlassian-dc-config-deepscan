import com.atlassian.confluence.content.service.SpaceService
import com.atlassian.confluence.content.service.space.SpaceLocator
import com.atlassian.confluence.spaces.Space
import com.atlassian.sal.api.component.ComponentLocator
import com.atlassian.sal.api.rdbms.ConnectionCallback
import com.atlassian.sal.api.rdbms.TransactionalExecutor
import com.atlassian.sal.api.rdbms.TransactionalExecutorFactory
import com.onresolve.scriptrunner.runner.rest.common.CustomEndpointDelegate
import groovy.json.JsonSlurper
import groovy.transform.TypeChecked
import platform.fixture.http.RestFixture

import java.sql.Connection
import java.sql.DriverManager
import java.sql.Statement

@TypeChecked
final class SpaceConfigPlatformSuite {
    static final class Components extends ComponentLocator {
        final Map<Class<?>, Object> values = new LinkedHashMap<Class<?>, Object>()
        final List<Class<?>> requested = new ArrayList<Class<?>>()
        @Override protected <T> T getComponentInternal(Class<T> type) {
            requested.add(type)
            return type.cast(values.get(type))
        }
    }

    static final class ReadOnly implements TransactionalExecutorFactory, TransactionalExecutor {
        final Connection connection
        int acquisitions
        int executions
        ReadOnly(Connection connection) { this.connection = connection }
        @Override TransactionalExecutor createReadOnly() { acquisitions++; return this }
        @Override <A> A execute(ConnectionCallback<A> callback) {
            executions++
            try {
                return callback.execute(connection)
            } finally {
                connection.close()
            }
        }
    }

    static void main(String[] args) {
        ClassLoader loader = SpaceConfigPlatformSuite.class.classLoader
        def endpoint = CustomEndpointDelegate.cast(Class.forName('confluenceDCspaceConfig', true, loader)
            .getDeclaredConstructor().newInstance())
        endpoint.run()
        assert endpoint.routeKeys() == (['spaceConfig GET', 'spaceConfig POST'] as Set<String>)
        for (String verb : ['GET', 'POST']) {
            assert endpoint.route('spaceConfig', verb).config.get('groups') == ['confluence-administrators']
            assert endpoint.route('spaceConfig', verb).handler.maximumNumberOfParameters == 2
        }
        String namespace = args[0]
        String absent = namespace == 'javax' ? 'jakarta' : 'javax'
        try {
            Class.forName(absent + '.ws.rs.core.Response', false, loader)
            assert false: 'both JAX-RS namespaces are on the isolated classpath'
        } catch (ClassNotFoundException expected) {
            assert expected.message.startsWith(absent)
        }
        def fixture = RestFixture.cast(Class.forName('platform.fixture.http.' + namespace + '.Provider', true, loader)
            .getDeclaredConstructor().newInstance())
        unavailableIsNotMissing(endpoint, fixture)
        readableCatalogDistinguishesMissingAndPresent(endpoint, fixture)
        estatePreservesReadableColumns(endpoint, fixture)
        postInventoryDoesNotEnterWritePath(endpoint, fixture)
        println "SpaceConfig GET and POST behavior passed (${namespace})"
    }

    private static void unavailableIsNotMissing(CustomEndpointDelegate endpoint, RestFixture fixture) {
        Components components = new Components()
        Map<?, ?> failed = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json'], '', components), 500)
        assert failed.get('ok') == false
        assert failed.get('error').toString().contains('exists is UNKNOWN')
        assert failed.get('diagnostics').toString().contains('no component was returned')
        assert components.requested.contains(TransactionalExecutorFactory)
    }

    private static void readableCatalogDistinguishesMissingAndPresent(CustomEndpointDelegate endpoint, RestFixture fixture) {
        ReadOnly missing = new ReadOnly(database(false))
        Components components = services(missing)
        Map<?, ?> absent = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json'], '', components), 404)
        assert absent.get('ok') == false
        assert absent.get('error').toString().contains('No space with key DOC exists')
        assertFinished(missing)

        ReadOnly present = new ReadOnly(database(true))
        RestFixture.Reply reply = sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json'], '', services(present))
        Map<?, ?> report = json(reply, 200)
        assert report.get('space') == [key: 'DOC', name: 'Documentation & Operations', id: '11', type: 'global']
        List<Map<?, ?>> sections = (List<Map<?, ?>>) report.get('sections')
        Map<?, ?> details = sections.find { Map<?, ?> section -> section.get('kind') == 'spaceDetails' }
        List<Map<?, ?>> fields = (List<Map<?, ?>>) details.get('children')
        assert fields.find { Map<?, ?> field -> field.get('label') == 'Created by' }.get('value') == 'fixture-editor (u1)'
        Map<?, ?> permissions = sections.find { Map<?, ?> section -> section.get('kind') == 'spacePermissions' }
        assert permissions.get('state') == 'unreadable'
        assert permissions.get('diagnostics').toString().contains('spacepermissions')
        assertFinished(present)
    }

    private static Components services(ReadOnly executor) {
        Components components = new Components()
        components.values.put(TransactionalExecutorFactory, executor)
        components.values.put(SpaceService, { String key ->
            assert key == 'DOC'
            return { -> null as Space } as SpaceLocator
        } as SpaceService)
        return components
    }

    private static void estatePreservesReadableColumns(CustomEndpointDelegate endpoint, RestFixture fixture) {
        RestFixture.Reply failure = sendRequest(endpoint, fixture, 'GET', [:], '', new Components())
        assert failure.status() == 200
        String failedHtml = (String) failure.entity()
        assert failedHtml.contains('The estate could not be read.')
        assert !failedHtml.contains('id="estateTable"')

        Connection connection = database(true)
        try (Statement setup = connection.createStatement()) {
            setup.execute("INSERT INTO spaces VALUES (22, 'ARCH', 'Archived', 'personal', 'ARCHIVED', " +
                "NULL, NULL, NULL, NULL, NULL, NULL)")
            setup.execute('CREATE TABLE spacepermissions (spaceid BIGINT, permtype VARCHAR, permgroupname VARCHAR, ' +
                'permusername VARCHAR, permalluserssubject VARCHAR)')
            setup.execute("INSERT INTO spacepermissions VALUES (11, 'VIEWSPACE', NULL, NULL, NULL), " +
                "(NULL, 'SETSPACEPERMISSIONS', 'global-admins', NULL, NULL)")
            setup.execute('CREATE TABLE custom_stylesheet (namespace VARCHAR, css_content VARCHAR)')
            setup.execute("INSERT INTO custom_stylesheet VALUES ('DOC', 'p {}'), ('_GLOBAL', 'body {}')")
        }
        ReadOnly executor = new ReadOnly(connection)
        RestFixture.Reply reply = sendRequest(endpoint, fixture, 'GET', [:], '', services(executor))
        assert reply.status() == 200
        assert reply.type() == 'text/html; charset=UTF-8'
        String html = (String) reply.entity()
        assert html.contains('id="estateTable"')
        assert html.contains('href="?space=DOC"')
        assert html.contains('Documentation &amp; Operations')
        assert html.contains('data-flags="anon noadmin orphan css" data-key="DOC"')
        assert html.contains('data-flags="nogrants noadmin archived personal" data-key="ARCH"')
        assert html.indexOf('data-key="ARCH"') < html.indexOf('data-key="DOC"')
        assert html.contains('column could not be read.')
        assert !html.contains('The estate could not be read.')
        assertFinished(executor)
    }

    private static void postInventoryDoesNotEnterWritePath(CustomEndpointDelegate endpoint, RestFixture fixture) {
        Components malformed = new Components()
        Map<?, ?> rejection = json(sendRequest(endpoint, fixture, 'POST', [:], 'not-json', malformed), 400)
        assert rejection.get('ok') == false
        assert rejection.get('stage') == 'request'
        assert rejection.get('error').toString().contains('not valid JSON')
        assert malformed.requested.isEmpty()

        String request = '{"action":"spaces"}'
        ReadOnly empty = new ReadOnly(database(false))
        Components emptyComponents = services(empty)
        Map<?, ?> nothing = json(sendRequest(endpoint, fixture, 'POST', [:], request, emptyComponents), 500)
        assert nothing.get('stage') == 'spaces'
        assert nothing.get('error').toString().contains('named no current space')
        assert emptyComponents.requested == [TransactionalExecutorFactory]
        assertFinished(empty)

        Connection connection = database(true)
        try (Statement setup = connection.createStatement()) {
            setup.execute("INSERT INTO spaces (spaceid, spacekey, spacename, spacestatus) VALUES " +
                "(22, 'ARC', 'Archived', 'ARCHIVED'), (33, 'API', 'API Team', 'CURRENT')")
        }
        ReadOnly executor = new ReadOnly(connection)
        Components components = services(executor)
        Map<?, ?> result = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), 200)
        assert result.get('ok') == true
        assert result.get('action') == 'spaces'
        assert result.get('spaces') == [[key: 'API', name: 'API Team'], [key: 'DOC', name: 'Documentation & Operations']]
        assert result.get('truncated') == false
        assert result.get('order') == 'space name, then space key'
        assert components.requested == [TransactionalExecutorFactory]
        assertFinished(executor)
    }

    private static Connection database(boolean seed) {
        Connection connection = DriverManager.getConnection('jdbc:h2:mem:spaceconfig;DATABASE_TO_LOWER=TRUE')
        try {
            Statement statement = connection.createStatement()
            try {
                statement.execute('CREATE TABLE spaces (spaceid BIGINT, spacekey VARCHAR, spacename VARCHAR, ' +
                    'spacetype VARCHAR, spacestatus VARCHAR, spacedescid BIGINT, homepage BIGINT, creator VARCHAR, ' +
                    'creationdate TIMESTAMP, lastmodifier VARCHAR, lastmoddate TIMESTAMP)')
                statement.execute('CREATE TABLE user_mapping (user_key VARCHAR, username VARCHAR)')
                if (seed) {
                    statement.execute("INSERT INTO user_mapping VALUES ('u1', 'fixture-editor')")
                    statement.execute("INSERT INTO spaces VALUES (11, 'DOC', 'Documentation & Operations', " +
                        "'global', 'CURRENT', NULL, NULL, 'u1', NULL, 'u1', NULL)")
                }
            } finally {
                statement.close()
            }
            return connection
        } catch (Exception error) {
            connection.close()
            throw error
        }
    }

    private static void assertFinished(ReadOnly executor) {
        assert executor.acquisitions == 1
        assert executor.executions == 1
        assert executor.connection.closed
    }

    private static RestFixture.Reply sendRequest(CustomEndpointDelegate endpoint, RestFixture fixture, String verb,
                                                Map<String, String> query, String body, Components components) {
        ComponentLocator.setComponentLocator(components)
        AutoCloseable installed = fixture.install()
        try {
            Object response = endpoint.route('spaceConfig', verb).dispatch(fixture.query(query), body, null)
            assert fixture.responseType().isInstance(response)
            return fixture.snapshot(response)
        } finally {
            installed.close()
            ComponentLocator.setComponentLocator(null)
        }
    }

    private static Map<?, ?> json(RestFixture.Reply reply, int status) {
        assert reply.status() == status: reply.entity()
        assert reply.type() == 'application/json; charset=UTF-8'
        assert reply.disposition() == null
        return (Map<?, ?>) new JsonSlurper().parseText((String) reply.entity())
    }
}
