import com.atlassian.bandana.BandanaContext
import com.atlassian.bandana.BandanaManager
import com.atlassian.confluence.api.service.settings.ExtendedPluginSettings
import com.atlassian.confluence.api.service.settings.ExtendedPluginSettingsFactory
import com.atlassian.confluence.setup.bandana.ConfluenceBandanaContext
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
import java.sql.SQLException

@TypeChecked
final class SpaceConfigReachabilityPlatformSuite {
    static final class Components extends ComponentLocator {
        final Map<Class<?>, Object> values = new LinkedHashMap<Class<?>, Object>()
        final Map<Class<?>, RuntimeException> failures = new LinkedHashMap<Class<?>, RuntimeException>()
        boolean failBandanaControl
        boolean failFirstBandanaLookup
        int bandanaLookups
        @Override protected <T> T getComponentInternal(Class<T> type) {
            if (type == BandanaManager) {
                bandanaLookups++
                if (failFirstBandanaLookup && bandanaLookups == 1) throw new IllegalStateException('fixture locator internals')
                if (failBandanaControl && bandanaLookups > 1) throw new IllegalStateException('Bandana control lookup failed')
            }
            RuntimeException failure = failures.get(type)
            if (failure != null) throw failure
            return type.cast(values.get(type))
        }
    }

    static final class ReaderFactory implements TransactionalExecutorFactory, TransactionalExecutor {
        final Connection connection
        int readOnlyCount
        int callbackCount
        ReaderFactory(Connection connection) { this.connection = connection }
        @Override TransactionalExecutor createReadOnly() { readOnlyCount++; return this }
        @Override <A> A execute(ConnectionCallback<A> callback) {
            callbackCount++
            if (connection == null) throw new SQLException('Fixture pool unavailable')
            try {
                return callback.execute(connection)
            } finally {
                connection.close()
            }
        }
    }

    static final class UnreadableQuery {
        final List<String> names = new ArrayList<String>()
        String getFirst(String name) {
            names.add(name)
            throw new IllegalStateException('Fixture query parameter could not be read')
        }
    }

    static void main(String[] args) {
        String namespace = args[0]
        ClassLoader loader = SpaceConfigReachabilityPlatformSuite.class.classLoader
        def script = CustomEndpointDelegate.cast(Class.forName('spaceConfigReachabilityProbe', true, loader)
            .getDeclaredConstructor().newInstance())
        script.run()
        assert script.routeKeys() == (['spaceConfigProbe GET'] as Set<String>)
        def route = script.route('spaceConfigProbe', 'GET')
        assert route.config.get('groups') == ['confluence-administrators']
        assert route.handler.maximumNumberOfParameters == 2
        def fixture = RestFixture.cast(Class.forName('platform.fixture.http.' + namespace + '.Provider', true, loader)
            .getDeclaredConstructor().newInstance())
        missingAndFailedReadsAreDistinct(route, fixture)
        partialSqlDoesNotEraseApiOrHealthyTables(route, fixture)
        discoveryFailureAndCatalogueFailureRemainSeparate(route, fixture)
        failedBandanaControlDoesNotHideIndependentEvidence(route, fixture)
        failedFirstBandanaLookupReturnsDiagnosticJson(route, fixture)
        unreadableQueryUsesDocumentedDefaultSpaces(route, fixture)
        commaOnlySelectionDoesNotProbeDefaultSpaces(route, fixture)
        spaceSelectionKeepsTheFirstTenNonblankKeys(route, fixture)
        sqlRowCapKeepsOrderedResultsAndIndependentReads(route, fixture)
        bandanaFailureWithoutMessageKeepsIndependentSettings(route, fixture)
        println "SpaceConfig reachability behavior passed (${namespace})"
    }

    private static void missingAndFailedReadsAreDistinct(CustomEndpointDelegate.Endpoint route, RestFixture fixture) {
        Map<?, ?> missing = request(route, fixture, [:], new Components())
        assert missing.get('spacesProbed') == ['DEV', 'ENG', 'HR']
        assert missing.get('controlBandanaAcquired') == false
        assert missing.get('controlSettingsFactoryAcquired') == false
        assert missing.get('sqlFactory') == 'NULL'
        assert missing.get('viaSql') == null
        assert missing.get('viaSqlWhy').toString().contains('no statement was attempted')

        Components components = new Components()
        ReaderFactory failedFactory = new ReaderFactory(null)
        components.values.put(TransactionalExecutorFactory, failedFactory)
        Map<?, ?> failed = request(route, fixture, [spaces: 'DOC'], components)
        assert failed.get('sqlFactory').toString().startsWith('PRESENT: ')
        assert failed.get('viaSql') == null
        assert failed.get('viaSqlWhy').toString().contains('Fixture pool unavailable')
        assert failed.get('verdict').toString().startsWith('SQL FACTORY ACQUIRED BUT THE STATEMENT FAILED')
        assert failedFactory.readOnlyCount == 1
        assert failedFactory.callbackCount == 1
    }

    private static void partialSqlDoesNotEraseApiOrHealthyTables(CustomEndpointDelegate.Endpoint route, RestFixture fixture) {
        Components components = new Components()
        List<String> acquired = new ArrayList<String>()
        components.values.put(BandanaManager, [getKeys: { BandanaContext context ->
            String key = ((ConfluenceBandanaContext) context).contextKey
            acquired.add(key)
            return key == 'DOC' ? ['layout'] : []
        }] as BandanaManager)
        ExtendedPluginSettings settings = [getKeys: { -> ['layout'] as Set<String> }] as ExtendedPluginSettings
        components.values.put(ExtendedPluginSettingsFactory, [createSettingsForKey: { String key ->
            return key == 'DOC' ? settings : [getKeys: { -> Collections.emptySet() }] as ExtendedPluginSettings
        }] as ExtendedPluginSettingsFactory)
        Connection connection = DriverManager.getConnection('jdbc:h2:mem:reachability;DATABASE_TO_LOWER=TRUE')
        try {
            for (String name : ['schema.sql', 'space.sql', 'probe.sql']) {
                try (Reader script = Files.newBufferedReader(Path.of('confluence', 'tests', 'fixtures', 'spaceconfig', name))) {
                    RunScript.execute(connection, script)
                }
            }
            ReaderFactory factory = new ReaderFactory(connection)
            components.values.put(TransactionalExecutorFactory, factory)
            Map<?, ?> report = request(route, fixture, [spaces: ' DOC, ,OTHER '], components)
            assert report.get('spacesProbed') == ['DOC', 'OTHER']
            assert report.get('controlBandanaAcquired') == true
            assert report.get('controlSettingsFactoryAcquired') == true
            assert acquired == ['DOC', 'OTHER']
            assert report.get('viaApi') == [
                [space: 'DOC', pluginSettingsKeys: ['layout'], bandanaKeys: ['layout']],
                [space: 'OTHER', pluginSettingsKeys: [], bandanaKeys: []]]
            List<Map<?, ?>> rows = (List<Map<?, ?>>) ((Map<?, ?>) report.get('viaSql')).get('perSpace')
            assert rows.first().get('pluginSettingNamespaces') == [
                [namespace: 'DOC', setting_key: 'layout'], [namespace: 'example:DOC', setting_key: 'mode']]
            assert rows.first().get('spaceDescriptionPropertiesWhy').toString().toLowerCase(Locale.ROOT).contains('contentproperties')
            List<Map<?, ?>> grants = (List<Map<?, ?>>) rows.first().get('permissionGrants')
            assert grants.size() == 1
            assert grants.first().get('permgroupname') == 'readers'
            assert grants.first().get('creator') == 'u1'
            assert rows.last().get('permissionGrants') == []
            assert factory.readOnlyCount == 1
            assert factory.callbackCount == 1
            assert connection.closed
        } finally {
            connection.close()
        }
    }

    private static void discoveryFailureAndCatalogueFailureRemainSeparate(CustomEndpointDelegate.Endpoint route,
                                                                           RestFixture fixture) {
        Components unavailable = new Components()
        unavailable.failures.put(TransactionalExecutorFactory, new IllegalStateException('x' * 340))
        unavailable.failures.put(ExtendedPluginSettingsFactory, new IllegalStateException('Settings locator failed'))
        Map<?, ?> noFactory = request(route, fixture, [spaces: '   '], unavailable)
        assert noFactory.get('spacesProbed') == ['DEV', 'ENG', 'HR']
        assert noFactory.get('controlSettingsFactoryAcquired') == false && noFactory.get('controlBandanaAcquired') == false
        assert noFactory.get('sqlFactory') == 'UNREADABLE' && noFactory.get('viaSql') == null
        String reason = noFactory.get('sqlFactoryWhy').toString()
        assert reason.startsWith('IllegalStateException: ') && reason.endsWith(' [clamped]')
        assert reason.size() == 310

        Components partial = new Components()
        partial.values.put(ExtendedPluginSettingsFactory, [createSettingsForKey: { String key ->
            throw new IllegalStateException('Space settings could not be read')
        }] as ExtendedPluginSettingsFactory)
        Connection connection = DriverManager.getConnection('jdbc:h2:mem:reachability-other;DATABASE_TO_LOWER=TRUE')
        try {
            for (String name : ['schema.sql', 'space.sql', 'reachable-properties.sql']) {
                try (Reader script = Files.newBufferedReader(Path.of('confluence', 'tests', 'fixtures', 'spaceconfig', name))) {
                    RunScript.execute(connection, script)
                }
            }
            ReaderFactory sql = new ReaderFactory(connection)
            partial.values.put(TransactionalExecutorFactory, sql)
            Map<?, ?> report = request(route, fixture, [spaces: 'DOC'], partial)
            Map<?, ?> api = (Map<?, ?>) ((List<?>) report.get('viaApi')).first()
            assert api.get('pluginSettingsWhy').toString().contains('Space settings could not be read')
            assert !api.containsKey('pluginSettingsKeys')
            Map<?, ?> row = (Map<?, ?>) ((List<?>) ((Map<?, ?>) report.get('viaSql')).get('perSpace')).first()
            assert row.get('spaceDescriptionProperties') == [[propertyname: 'property-name']]
            assert row.get('pluginSettingNamespacesWhy').toString().contains('plugin_setting')
            assert row.get('permissionGrantsWhy').toString().contains('spacepermissions')
            assert sql.readOnlyCount == 1 && sql.callbackCount == 1 && connection.closed
        } finally {
            connection.close()
        }
    }

    private static void failedBandanaControlDoesNotHideIndependentEvidence(CustomEndpointDelegate.Endpoint route,
                                                                            RestFixture fixture) {
        Components components = new Components(failBandanaControl: true)
        List<String> contexts = new ArrayList<String>()
        components.values.put(BandanaManager, [getKeys: { BandanaContext context ->
            contexts.add(((ConfluenceBandanaContext) context).contextKey)
            return ['layout']
        }] as BandanaManager)
        Map<?, ?> report = request(route, fixture, [spaces: 'DOC'], components)
        assert components.bandanaLookups == 2 && contexts == ['DOC']
        assert report.get('controlBandanaAcquired') == false
        assert report.get('viaApi') == [[space: 'DOC', bandanaKeys: ['layout'],
            pluginSettingsWhy: 'ExtendedPluginSettingsFactory not acquired']]
        assert report.get('sqlFactory') == 'NULL' && report.get('viaSql') == null
        assert report.get('viaSqlWhy').toString().contains('no statement was attempted')
    }

    private static void failedFirstBandanaLookupReturnsDiagnosticJson(CustomEndpointDelegate.Endpoint route,
                                                                       RestFixture fixture) {
        Components components = new Components(failFirstBandanaLookup: true)
        components.values.put(BandanaManager, [getKeys: { BandanaContext ignored ->
            throw new AssertionError('The successful control must not replace the first lookup')
        }] as BandanaManager)
        ExtendedPluginSettings settings = [getKeys: { -> ['layout'] as Set<String> }] as ExtendedPluginSettings
        components.values.put(ExtendedPluginSettingsFactory, [createSettingsForKey: { String ignored -> settings }] as ExtendedPluginSettingsFactory)
        Map<?, ?> report = request(route, fixture, [spaces: 'DOC'], components)
        assert components.bandanaLookups == 2 && report.get('controlBandanaAcquired') == true
        assert report.get('viaApi') == [[space: 'DOC', pluginSettingsKeys: ['layout'],
            bandanaWhy: 'BandanaManager lookup failed (IllegalStateException)']]
        assert report.get('sqlFactory') == 'NULL' && report.get('viaSql') == null
    }

    private static void unreadableQueryUsesDocumentedDefaultSpaces(CustomEndpointDelegate.Endpoint route, RestFixture fixture) {
        UnreadableQuery query = new UnreadableQuery()
        Components components = new Components()
        List<String> observed = new ArrayList<String>()
        components.values.put(BandanaManager, [getKeys: { BandanaContext context ->
            observed.add(((ConfluenceBandanaContext) context).contextKey)
            return Collections.emptyList()
        }] as BandanaManager)
        Map<?, ?> report = requestWithQuery(route, fixture, query, components)
        assert query.names == ['spaces']
        assert report.get('spacesProbed') == ['DEV', 'ENG', 'HR']
        assert observed == ['DEV', 'ENG', 'HR']
        assert report.get('controlBandanaAcquired') == true && report.get('viaSql') == null
    }

    private static void commaOnlySelectionDoesNotProbeDefaultSpaces(CustomEndpointDelegate.Endpoint route, RestFixture fixture) {
        Components components = new Components()
        components.values.put(BandanaManager, [getKeys: { BandanaContext context ->
            throw new AssertionError('A comma-only selection must not read Bandana')
        }] as BandanaManager)
        Connection connection = DriverManager.getConnection('jdbc:h2:mem:reachability-no-spaces;DATABASE_TO_LOWER=TRUE')
        try {
            ReaderFactory sql = new ReaderFactory(connection)
            components.values.put(TransactionalExecutorFactory, sql)
            Map<?, ?> report = request(route, fixture, [spaces: ', , ,'], components)
            assert report.get('spacesProbed') == []
            assert report.get('viaApi') == []
            assert ((Map<?, ?>) report.get('viaSql')).get('perSpace') == []
            assert sql.readOnlyCount == 1 && sql.callbackCount == 1 && connection.closed
        } finally {
            connection.close()
        }
    }

    private static void spaceSelectionKeepsTheFirstTenNonblankKeys(CustomEndpointDelegate.Endpoint route, RestFixture fixture) {
        Components components = new Components()
        List<String> observed = new ArrayList<String>()
        components.values.put(BandanaManager, [getKeys: { BandanaContext context ->
            observed.add(((ConfluenceBandanaContext) context).contextKey)
            return Collections.emptyList()
        }] as BandanaManager)
        List<String> expected = ['DOC', 'DEV', 'ENG', 'HR', 'OPS', 'SUPPORT', 'HELP', 'QA', 'PM', 'SALES']
        Map<?, ?> report = request(route, fixture, [spaces: ' DOC,DEV, ,ENG,HR,OPS,SUPPORT,HELP,QA,PM,SALES,FINANCE '], components)
        assert report.get('spacesProbed') == expected
        assert observed == expected
    }

    private static void sqlRowCapKeepsOrderedResultsAndIndependentReads(CustomEndpointDelegate.Endpoint route, RestFixture fixture) {
        Components components = new Components()
        Connection connection = DriverManager.getConnection('jdbc:h2:mem:reachability-row-cap;DATABASE_TO_LOWER=TRUE')
        try {
            for (String name : ['schema.sql', 'space.sql', 'probe.sql', 'probe-row-cap.sql']) {
                try (Reader script = Files.newBufferedReader(Path.of('confluence', 'tests', 'fixtures', 'spaceconfig', name))) {
                    RunScript.execute(connection, script)
                }
            }
            ReaderFactory sql = new ReaderFactory(connection)
            components.values.put(TransactionalExecutorFactory, sql)
            Map<?, ?> report = request(route, fixture, [spaces: 'DOC'], components)
            Map<?, ?> result = (Map<?, ?>) ((List<?>) ((Map<?, ?>) report.get('viaSql')).get('perSpace')).first()
            List<?> expected = (0..<25).collect { int index ->
                [namespace: 'DOC', setting_key: 'key-' + Integer.toString(index).padLeft(2, '0')]
            }
            assert result.get('pluginSettingNamespaces') == expected
            assert ((Map<?, ?>) ((List<?>) result.get('permissionGrants')).first()).get('permgroupname') == 'readers'
            assert sql.readOnlyCount == 1 && sql.callbackCount == 1 && connection.closed
        } finally {
            connection.close()
        }
    }

    private static void bandanaFailureWithoutMessageKeepsIndependentSettings(CustomEndpointDelegate.Endpoint route, RestFixture fixture) {
        Components components = new Components()
        components.values.put(BandanaManager, [getKeys: { BandanaContext context ->
            throw new IllegalStateException()
        }] as BandanaManager)
        ExtendedPluginSettings settings = [getKeys: { -> ['layout'] as Set<String> }] as ExtendedPluginSettings
        components.values.put(ExtendedPluginSettingsFactory, [createSettingsForKey: { String key -> settings }] as ExtendedPluginSettingsFactory)
        Map<?, ?> report = request(route, fixture, [spaces: 'DOC'], components)
        assert report.get('controlBandanaAcquired') == true
        assert report.get('viaApi') == [[space: 'DOC', pluginSettingsKeys: ['layout'], bandanaWhy: 'IllegalStateException']]
    }

    private static Map<?, ?> request(CustomEndpointDelegate.Endpoint route, RestFixture fixture,
                                    Map<String, String> parameters, Components components) {
        return requestWithQuery(route, fixture, fixture.query(parameters), components)
    }

    private static Map<?, ?> requestWithQuery(CustomEndpointDelegate.Endpoint route, RestFixture fixture,
                                             Object query, Components components) {
        ComponentLocator.setComponentLocator(components)
        AutoCloseable installed = fixture.install()
        try {
            Object raw = route.dispatch(query, '', null)
            assert fixture.responseType().isInstance(raw)
            RestFixture.Reply reply = fixture.snapshot(raw)
            assert reply.status() == 200
            assert reply.type() == 'application/json; charset=UTF-8'
            return (Map<?, ?>) new JsonSlurper().parseText((String) reply.entity())
        } finally {
            installed.close()
            ComponentLocator.setComponentLocator(null)
        }
    }
}
