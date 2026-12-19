import com.atlassian.confluence.api.service.settings.ExtendedPluginSettings
import com.atlassian.confluence.api.service.settings.ExtendedPluginSettingsFactory
import com.atlassian.confluence.content.service.PageService
import com.atlassian.confluence.content.service.SpaceService
import com.atlassian.confluence.content.service.page.PageLocator
import com.atlassian.confluence.content.service.space.SpaceLocator
import com.atlassian.confluence.pages.Page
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
import com.atlassian.sal.api.component.ComponentLocator
import com.atlassian.sal.api.rdbms.ConnectionCallback
import com.atlassian.sal.api.rdbms.TransactionalExecutor
import com.atlassian.sal.api.rdbms.TransactionalExecutorFactory
import com.onresolve.scriptrunner.runner.rest.common.CustomEndpointDelegate
import groovy.json.JsonSlurper
import groovy.transform.TypeChecked
import org.h2.tools.RunScript
import platform.fixture.http.RestFixture

import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.util.function.Consumer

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
        minimalReportDistinguishesAbsentAndUnmeasured(endpoint, fixture)
        parentPickerUsesCurrentPages(endpoint, fixture)
        propertyValuesRespectAttributionAndRedaction(endpoint, fixture)
        csvKeepsPartialReadsExplicit(endpoint, fixture)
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

        ReadOnly executor = new ReadOnly(database(true, 'estate.sql'))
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

        ReadOnly executor = new ReadOnly(database(true, 'picker.sql'))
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

    private static void minimalReportDistinguishesAbsentAndUnmeasured(CustomEndpointDelegate endpoint, RestFixture fixture) {
        Map<String, String> query = [space: 'DOC', report: 'minimal', format: 'json']
        ReadOnly empty = new ReadOnly(database(false))
        Map<?, ?> missing = json(sendRequest(endpoint, fixture, 'GET', query, '', services(empty)), 404)
        assert missing.get('error') == 'No space with key DOC was found.'
        assertFinished(empty)

        ReadOnly executor = new ReadOnly(database(true, 'minimal.sql'))
        Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', query, '', services(executor)), 200)
        assert report.get('ok') == true
        assert report.get('report') == 'minimal'
        assert report.get('space') == [key: 'DOC', name: 'Documentation & Operations']
        Map<?, ?> values = (Map<?, ?>) report.get('minimal')
        assert values.get('description') == [value: 'Reference material']
        assert values.get('category') == [value: ['docs', 'ops']]
        assert values.get('pages') == [value: '1']
        assert ((Map<?, ?>) values.get('admins')).get('state') == 'failed'
        assert ((Map<?, ?>) values.get('appMacros')).get('state') == 'notMeasured'
        assert ((Map<?, ?>) report.get('macroScan')).get('state') == 'failed'
        assertFinished(executor)
    }

    private static Page page(long id, String key, String title) {
        Page page = new Page()
        page.setId(id)
        page.setSpace(new Space(key))
        page.setTitle(title)
        return page
    }

    private static void parentPickerUsesCurrentPages(CustomEndpointDelegate endpoint, RestFixture fixture) {
        Components components = new Components()
        Map<Long, Page> current = [
            (10L): page(10L, 'DOC', 'Design Guide'),
            (11L): page(11L, 'DOC', 'Zeta'),
            (12L): page(12L, 'OTHER', 'Moved'),
            (13L): page(13L, 'DOC', 'Alpha')]
        List<Long> readIds = new ArrayList<Long>()
        List<String> exactTitles = new ArrayList<String>()
        PageService pages = [
            getTitleAndSpaceKeyPageLocator: { String key, String title ->
                assert key == 'DOC'
                exactTitles.add(title)
                return { -> current.get(10L) } as PageLocator
            },
            getIdPageLocator: { long id ->
                readIds.add(id)
                return { -> current.get(id) } as PageLocator
            }] as PageService
        String idField = SearchFieldMappings.CONTENT_ID.name
        String titleField = SearchFieldMappings.TITLE.name
        List<String> indexedIds = ['  ', '11', '12', 'gone', '10', '13', '14', '13']
        SearchManager search = [scan: { List<Index> indexes, SearchQuery query, Set<String> fields,
                                        Consumer<Map<String, String[]>> hits ->
            assert indexes == [Index.CONTENT]
            assert fields == ([idField] as Set<String>)
            assert ((BooleanQuery) query).mustQueries == ([
                new ContentTypeQuery(ContentTypeEnum.PAGE), new InSpaceQuery('DOC'),
                new TextFieldQuery(titleField, 'Design', BooleanOperator.AND),
                new WildcardTextFieldQuery(titleField, 'Guide*', BooleanOperator.AND)] as Set<SearchQuery>)
            for (String id : indexedIds) {
                hits.accept([(idField): [id] as String[]])
            }
            return (long) indexedIds.size()
        }] as SearchManager
        components.values.put(PageService, pages)
        components.values.put(SearchManager, search)
        String request = '{"action":"pages","spaceKey":"DOC","query":" Design Guide "}'
        Map<?, ?> result = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), 200)
        assert result.get('pages') == [[id: '10', title: 'Design Guide'], [id: '13', title: 'Alpha'], [id: '11', title: 'Zeta']]
        assert result.get('truncated') == false
        assert exactTitles == ['Design Guide']
        assert readIds == [11L, 12L, 10L, 13L, 14L, 13L]
        assert components.requested == [PageService, SearchManager]
    }

    private static void propertyValuesRespectAttributionAndRedaction(CustomEndpointDelegate endpoint, RestFixture fixture) {
        for (boolean values : [false, true]) {
            ReadOnly executor = new ReadOnly(database(true, 'properties.sql'))
            Components components = services(executor)
            List<String> valueReads = new ArrayList<String>()
            ExtendedPluginSettings store = [
                getKeys: { -> ['view.mode', 'layout.name', 'api.token', 'api.only'] as Set<String> },
                get: { String key ->
                    valueReads.add(key)
                    return ['view.mode': 'discard-overlap', 'layout.name': 'compact', 'api.only': 'new'][key]
                }] as ExtendedPluginSettings
            components.values.put(ExtendedPluginSettingsFactory, [createSettingsForKey: { String key ->
                assert key == 'DOC'
                return store
            }] as ExtendedPluginSettingsFactory)
            Map<String, String> query = [space: 'DOC', format: 'json', values: String.valueOf(values)]
            RestFixture.Reply reply = sendRequest(endpoint, fixture, 'GET', query, '', components)
            Map<?, ?> report = json(reply, 200)
            List<Map<?, ?>> sections = (List<Map<?, ?>>) report.get('sections')
            Map<?, ?> properties = sections.find { Map<?, ?> section -> section.get('kind') == 'spaceProperties' }
            List<Map<?, ?>> entries = (List<Map<?, ?>>) properties.get('children')
            assert entries.count { Map<?, ?> entry -> entry.get('label') == 'view.mode' } == 1
            assert entries.every { Map<?, ?> entry -> entry.get('label') != 'ignored.key' }
            assert propertyField(entries, 'view.mode', 'Stored in').get('value') == 'plugin settings, Bandana'
            assert propertyField(entries, 'api.only', 'Stored in').get('value').toString().contains('not located in a table')
            assert !((String) reply.entity()).contains('synthetic-hidden-value')
            assert !((String) reply.entity()).contains('discard-overlap')
            assert propertyField(entries, 'api.token', 'Value').get('state') == 'redacted'
            if (values) {
                assert valueReads == ['view.mode', 'layout.name', 'api.only']
                assert propertyField(entries, 'view.mode', 'Value').get('value') == 'grid'
                assert propertyField(entries, 'layout.name', 'Value').get('value') == 'java.lang.String = compact'
                assert propertyField(entries, 'item.count', 'Value').get('value') == 'longval = 3'
            } else {
                assert valueReads.isEmpty()
                assert propertyField(entries, 'view.mode', 'Value').get('state') == 'redacted'
            }
            assertFinished(executor)
        }
    }

    private static Map<?, ?> propertyField(List<Map<?, ?>> entries, String key, String label) {
        Map<?, ?> property = entries.find { Map<?, ?> node -> node.get('label') == key }
        List<Map<?, ?>> children = (List<Map<?, ?>>) property.get('children')
        return children.find { Map<?, ?> node -> node.get('label') == label }
    }

    private static void csvKeepsPartialReadsExplicit(CustomEndpointDelegate endpoint, RestFixture fixture) {
        ReadOnly executor = new ReadOnly(database(true))
        Map<String, String> parameters = [space: 'DOC', format: 'csv']
        RestFixture.Reply report = sendRequest(endpoint, fixture, 'GET', parameters, '', services(executor))
        assert report.status() == 200
        assert report.type() == 'text/csv; charset=UTF-8'
        assert report.disposition() == 'attachment; filename="space-config-DOC.csv"'
        List<String> lines = ((String) report.entity()).readLines()
        assert lines.first() == 'path;kind;label;value;id;state;deepLink;linkNote;diagnostics'
        assert lines.any { String line -> line.contains('spaceField') && line.contains('Documentation & Operations') }
        assert lines.any { String line -> line.contains('spacePermissions') && line.contains('unreadable') }
        assertFinished(executor)

        ReadOnly empty = new ReadOnly(database(false))
        RestFixture.Reply missing = sendRequest(endpoint, fixture, 'GET', parameters, '', services(empty))
        assert json(missing, 404).get('error').toString().contains('No space with key DOC exists')
        assertFinished(empty)
    }

    private static Connection database(boolean seed, String... additional) {
        Connection connection = DriverManager.getConnection('jdbc:h2:mem:spaceconfig;DATABASE_TO_LOWER=TRUE')
        try {
            loadFixture(connection, 'schema.sql')
            if (seed) loadFixture(connection, 'space.sql')
            for (String fixture : additional) {
                loadFixture(connection, fixture)
            }
            return connection
        } catch (Exception error) {
            connection.close()
            throw error
        }
    }

    private static void loadFixture(Connection connection, String file) {
        Path fixture = Path.of('confluence', 'tests', 'fixtures', 'spaceconfig', file)
        try (Reader reader = Files.newBufferedReader(fixture)) {
            RunScript.execute(connection, reader)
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
