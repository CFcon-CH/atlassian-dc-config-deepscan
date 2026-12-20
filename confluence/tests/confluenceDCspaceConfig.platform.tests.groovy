import com.atlassian.confluence.api.service.settings.ExtendedPluginSettings
import com.atlassian.confluence.api.service.settings.ExtendedPluginSettingsFactory
import com.atlassian.confluence.content.service.PageService
import com.atlassian.confluence.content.service.SpaceService
import com.atlassian.confluence.content.service.page.PageLocator
import com.atlassian.confluence.content.service.space.SpaceLocator
import com.atlassian.confluence.core.ContentEntityObject
import com.atlassian.confluence.core.DefaultSaveContext
import com.atlassian.confluence.core.SaveContext
import com.atlassian.confluence.labels.Label
import com.atlassian.confluence.labels.Namespace
import com.atlassian.confluence.labels.SpaceLabelManager
import com.atlassian.confluence.macro.browser.MacroMetadataManager
import com.atlassian.confluence.macro.browser.MacroMetadataSource
import com.atlassian.confluence.macro.browser.beans.MacroMetadata
import com.atlassian.confluence.pages.Page
import com.atlassian.confluence.pages.PageManager
import com.atlassian.confluence.pages.templates.PageTemplate
import com.atlassian.confluence.pages.templates.PageTemplateManager
import com.atlassian.confluence.search.service.ContentTypeEnum
import com.atlassian.confluence.search.v2.BooleanOperator
import com.atlassian.confluence.search.v2.Index
import com.atlassian.confluence.search.v2.SearchFieldMappings
import com.atlassian.confluence.search.v2.SearchManager
import com.atlassian.confluence.search.v2.SearchQuery
import com.atlassian.confluence.search.v2.query.BooleanQuery
import com.atlassian.confluence.search.v2.query.ContentTypeQuery
import com.atlassian.confluence.search.v2.query.InSpaceQuery
import com.atlassian.confluence.search.v2.query.MacroUsageQuery
import com.atlassian.confluence.search.v2.query.TextFieldQuery
import com.atlassian.confluence.search.v2.query.WildcardTextFieldQuery
import com.atlassian.confluence.spaces.Space
import com.atlassian.confluence.renderer.UserMacroConfig
import com.atlassian.confluence.renderer.UserMacroLibrary
import com.atlassian.confluence.themes.BaseColourScheme
import com.atlassian.confluence.themes.ColourSchemeManager
import com.atlassian.confluence.themes.ThemeManager
import com.atlassian.plugin.Plugin
import com.atlassian.plugin.PluginAccessor
import com.atlassian.plugin.ModuleDescriptor
import com.atlassian.plugin.metadata.PluginMetadataManager
import com.atlassian.sal.api.component.ComponentLocator
import com.atlassian.sal.api.pluginsettings.PluginSettings
import com.atlassian.sal.api.pluginsettings.PluginSettingsFactory
import com.atlassian.sal.api.rdbms.ConnectionCallback
import com.atlassian.sal.api.rdbms.TransactionalExecutor
import com.atlassian.sal.api.rdbms.TransactionalExecutorFactory
import com.atlassian.sal.api.transaction.TransactionCallback
import com.atlassian.sal.api.transaction.TransactionTemplate
import com.onresolve.scriptrunner.runner.rest.common.CustomEndpointDelegate
import groovy.json.JsonSlurper
import groovy.transform.TypeChecked
import org.h2.tools.RunScript
import platform.fixture.http.RestFixture

import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.util.function.Consumer

@TypeChecked
final class SpaceConfigPlatformSuite {
    static final class Components extends ComponentLocator {
        final Map<Class<?>, Object> values = new LinkedHashMap<Class<?>, Object>()
        final Map<Class<?>, RuntimeException> failures = new LinkedHashMap<Class<?>, RuntimeException>()
        final List<Class<?>> requested = new ArrayList<Class<?>>()
        @Override protected <T> T getComponentInternal(Class<T> type) {
            requested.add(type)
            RuntimeException failure = failures.get(type)
            if (failure != null) throw failure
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

    enum InventoryFault {
        NO_RESULT('returned no result at all'),
        NO_EXECUTOR('createReadOnly() returned no executor'),
        NO_CONNECTION('No database connection was available')

        final String diagnostic

        InventoryFault(String diagnostic) { this.diagnostic = diagnostic }
    }

    static final class InventoryExecutor implements TransactionalExecutorFactory, TransactionalExecutor {
        final InventoryFault fault
        int acquisitions
        int executions

        InventoryExecutor(InventoryFault fault) { this.fault = fault }

        @Override TransactionalExecutor createReadOnly() { acquisitions++; return fault == InventoryFault.NO_EXECUTOR ? null : this }
        @Override <A> A execute(ConnectionCallback<A> callback) {
            executions++
            if (fault == InventoryFault.NO_CONNECTION) return callback.execute(null)
            return null
        }
    }

    static final class RecordingTransaction implements TransactionTemplate {
        final ReadOnly read
        boolean active
        boolean failCommit
        int committed
        int rejected
        RecordingTransaction(ReadOnly read) { this.read = read }
        @Override <T> T execute(TransactionCallback<T> callback) {
            assert read == null || read.connection.closed: 'Catalogue read must finish before the export transaction'
            assert !active
            active = true
            try {
                T result = callback.doInTransaction()
                if (failCommit) throw new IllegalStateException('fixture rejected commit after callback')
                committed++
                return result
            } catch (RuntimeException failure) {
                rejected++
                throw failure
            } finally {
                active = false
            }
        }
    }

    static final class UnreadableChildrenPage extends Page {
        boolean throwOnRead
        int childReads

        @Override List<Page> getChildren() {
            childReads++
            if (throwOnRead) throw new IllegalStateException('child catalogue unavailable')
            return null
        }
    }

    static final class UnreadableDetailPage extends Page {
        @Override String getBodyAsString() { throw new IllegalStateException('fixture detail body unavailable') }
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
        spaceIdentitySurvivesMissingReadExecutor(endpoint, fixture)
        estatePreservesReadableColumns(endpoint, fixture)
        estateKeepsStoredColumnsAndJournalDiagnostics(endpoint, fixture)
        spaceHtmlDistinguishesJournalFromReportData(endpoint, fixture)
        estateOmitsCappedColumnsRatherThanShowingZero(endpoint, fixture)
        postInventoryDoesNotEnterWritePath(endpoint, fixture)
        postInventoryDistinguishesInfrastructureFailures(endpoint, fixture)
        minimalReportDistinguishesAbsentAndUnmeasured(endpoint, fixture)
        minimalReportFormatsCarryTheSelectedSpace(endpoint, fixture)
        parentPickerUsesCurrentPages(endpoint, fixture)
        parentPickerBoundsIndexReadsAndResults(endpoint, fixture)
        pickerValidationDoesNotResolveWriteServices(endpoint, fixture)
        parentPickerDistinguishesExactLookupAndIndexFailures(endpoint, fixture)
        exportedLookupDoesNotTurnInvalidOverviewIntoEmptyResult(endpoint, fixture)
        propertyValuesRespectAttributionAndRedaction(endpoint, fixture)
        propertyQueryFailureDoesNotEraseReadableStores(endpoint, fixture)
        cappedPropertyReadsKeepRealRows(endpoint, fixture)
        csvKeepsPartialReadsExplicit(endpoint, fixture)
        minimalExportDistinguishesUnreadCatalogueFromAbsentSelection(endpoint, fixture)
        minimalExportRejectsUnverifiedOverview(endpoint, fixture)
        minimalExportSavesOnlyItsOverview(endpoint, fixture, false)
        minimalExportSavesOnlyItsOverview(endpoint, fixture, true)
        minimalExportCreatesOrRejectsOverview(endpoint, fixture, true)
        minimalExportCreatesOrRejectsOverview(endpoint, fixture, false)
        for (FullExport result : FullExport.values()) fullExportRequiresReadbackAndCommit(endpoint, fixture, result)
        detailExportRefusesUnverifiedDestination(endpoint, fixture)
        detailExportReadsBackNewParentBeforeWritingChild(endpoint, fixture, true)
        detailExportReadsBackNewParentBeforeWritingChild(endpoint, fixture, false)
        rebuildRejectsWrongSpaceOrUnreadableChildren(endpoint, fixture)
        macroUsagePreservesPartialLowerBounds(endpoint, fixture)
        macroUsageSeparatesAppAndUserOwnership(endpoint, fixture)
        permissionGrantsStayScopedAndAttributed(endpoint, fixture)
        templatesStaySeparatedByOwnership(endpoint, fixture)
        lookAndFeelReportsStoredOverrides(endpoint, fixture, true)
        lookAndFeelReportsStoredOverrides(endpoint, fixture, false)
        sectionAcquisitionFailuresDoNotEraseStoredProperties(endpoint, fixture)
        rejectedExportsDoNotResolveWriteServices(endpoint, fixture)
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

    private static void spaceIdentitySurvivesMissingReadExecutor(CustomEndpointDelegate endpoint, RestFixture fixture) {
        Space available = new Space('DOC')
        available.setId(17L)
        available.setName('Directory name')
        Components components = new Components()
        components.values.put(SpaceService, { String key ->
            assert key == 'DOC'
            return { -> available } as SpaceLocator
        } as SpaceService)
        Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json'], '', components), 200)
        Map<?, ?> identity = (Map<?, ?>) report.get('space')
        assert identity.get('key') == 'DOC' && identity.get('id') == '17' && identity.get('name') == 'Directory name'
        List<Map<?, ?>> sections = (List<Map<?, ?>>) report.get('sections')
        for (String kind : ['spaceDetails', 'spacePermissions', 'spaceProperties']) {
            Map<?, ?> section = sections.find { Map<?, ?> item -> item.get('kind') == kind }
            assert section.get('state') == 'unreadable'
        }
        Map<?, ?> properties = sections.find { Map<?, ?> item -> item.get('kind') == 'spaceProperties' }
        assert properties.get('diagnostics').toString().contains('none of the three property tables')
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

    private static void estateKeepsStoredColumnsAndJournalDiagnostics(CustomEndpointDelegate endpoint, RestFixture fixture) {
        ReadOnly executor = new ReadOnly(database(true, 'estate.sql', 'minimal.sql', 'properties.sql'))
        Components components = services(executor)
        List<String> journalReads = new ArrayList<String>()
        PluginSettings journal = [get: { String key ->
            journalReads.add(key)
            if (key == 'cfcon.cfgexport.confluence.ARCH') return 'unreadable stored text'
            assert key == 'cfcon.cfgexport.confluence.DOC'
            return '{"product":"confluence","key":"DOC","exportedAt":"2026-12-20T00:00:00Z",' +
                '"spaceKey":"DOC","title":"Saved snapshot","parentTitle":"Reports & Notes"}'
        }, put: { String ignored, Object value -> throw new AssertionError('Estate read attempted to write the journal') }] as PluginSettings
        components.values.put(PluginSettingsFactory, [createGlobalSettings: { -> journal }] as PluginSettingsFactory)
        RestFixture.Reply reply = sendRequest(endpoint, fixture, 'GET', [:], '', components)
        assert reply.status() == 200
        String html = (String) reply.entity()
        assert html.contains('id="estateTable"')
        assert html.contains('ARCH: the stored value is not valid JSON.')
        assert journalReads == ['cfcon.cfgexport.confluence.ARCH', 'cfcon.cfgexport.confluence.DOC']
        String archived = estateRow(html, 'ARCH')
        String documented = estateRow(html, 'DOC')
        assert !archived.contains('is-logged')
        assert archived.contains('<td class="col-categories num" data-sort="0">0</td>')
        assert archived.contains('<td class="col-stylesheet num" data-sort="0"><span class="muted">no</span>')
        assert documented.contains('class="is-logged"')
        assert documented.contains('exported 2026-12-20 to DOC / Reports &amp; Notes')
        assert documented.contains('<td class="col-appconfig" data-sort="2">plugin settings, Bandana</td>')
        assert documented.contains('<td class="col-categories num" data-sort="2">2</td>')
        assert documented.contains('<td class="col-stylesheet num" data-sort="1"><span class="muted">yes</span>')
        assertFinished(executor)
    }

    private static void spaceHtmlDistinguishesJournalFromReportData(CustomEndpointDelegate endpoint, RestFixture fixture) {
        for (String state : ['stored', 'invalid', 'unavailable']) {
            ReadOnly executor = new ReadOnly(database(true))
            Components components = services(executor)
            List<String> reads = new ArrayList<String>()
            if (state != 'unavailable') {
                PluginSettings journal = [get: { String key ->
                    reads.add(key)
                    return state == 'invalid' ? 'unreadable stored text' :
                        '{"product":"confluence","key":"DOC","exportedAt":"2026-12-20T00:00:00Z",' +
                        '"spaceKey":"DOC","title":"Saved snapshot","parentTitle":"Reports & Notes"}'
                }, put: { String key, Object value -> throw new AssertionError('Journal is read-only here') }] as PluginSettings
                components.values.put(PluginSettingsFactory, [createGlobalSettings: { -> journal }] as PluginSettingsFactory)
            }
            RestFixture.Reply reply = sendRequest(endpoint, fixture, 'GET', [space: 'DOC'], '', components)
            assert reply.status() == 200 && reply.type().startsWith('text/html')
            String html = reply.entity().toString()
            assert html.contains('Documentation &amp; Operations')
            if (state == 'stored') {
                assert html.contains('Last export:') && html.contains('Reports &amp; Notes')
            } else {
                assert html.contains('The export log could not be read, so an earlier export is not shown')
                assert !html.contains('Reports &amp; Notes')
                if (state == 'invalid') assert html.contains('the stored value is not valid JSON')
            }
            assert reads == (state == 'unavailable' ? [] : ['cfcon.cfgexport.confluence.DOC'])
            assertFinished(executor)
        }
    }

    private static void estateOmitsCappedColumnsRatherThanShowingZero(CustomEndpointDelegate endpoint, RestFixture fixture) {
        ReadOnly executor = new ReadOnly(database(true, 'estate.sql', 'minimal.sql', 'properties.sql', 'estate-side-cap.sql'))
        RestFixture.Reply reply = sendRequest(endpoint, fixture, 'GET', [:], '', services(executor))
        assert reply.status() == 200
        String html = (String) reply.entity()
        assert html.contains('More than 20000 spaces carry categories')
        assert html.contains('More than 20000 custom stylesheets are stored')
        for (String key : ['ARCH', 'DOC']) {
            String row = estateRow(html, key)
            for (String column : ['categories', 'stylesheet']) {
                assert row.contains('class="col-' + column + ' num" data-sort="-1"><span class="state state-unreadable">')
            }
        }
        assert estateRow(html, 'DOC').contains('<td class="col-appconfig" data-sort="2">plugin settings, Bandana</td>')
        assertFinished(executor)
    }

    private static String estateRow(String html, String key) {
        int position = html.indexOf('data-key="' + key + '"')
        assert position >= 0
        int start = html.lastIndexOf('<tr', position)
        int end = html.indexOf('</tr>', position)
        assert start >= 0 && end > start
        return html.substring(start, end)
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
        assert result.get('spaces') == [[key: 'NO-NAME', name: 'NO-NAME'],
            [key: 'API', name: 'API Team'], [key: 'DOC', name: 'Documentation & Operations']]
        assert result.get('truncated') == false
        assert result.get('order') == 'space name, then space key'
        assert components.requested == [TransactionalExecutorFactory]
        assertFinished(executor)
    }

    private static void postInventoryDistinguishesInfrastructureFailures(CustomEndpointDelegate endpoint, RestFixture fixture) {
        String request = '{"action":"spaces"}'
        Components unavailable = new Components()
        assertPickerFailure(endpoint, fixture, request, unavailable, 'no component was returned')
        for (InventoryFault fault : InventoryFault.values()) {
            Components components = new Components()
            InventoryExecutor executor = new InventoryExecutor(fault)
            components.values.put(TransactionalExecutorFactory, executor)
            assertPickerFailure(endpoint, fixture, request, components, fault.diagnostic)
            assert executor.acquisitions == 1 && executor.executions == (fault == InventoryFault.NO_EXECUTOR ? 0 : 1)
        }
        ReadOnly incompatible = new ReadOnly(DriverManager.getConnection('jdbc:h2:mem:picker-catalogue;DATABASE_TO_LOWER=TRUE'))
        assertPickerFailure(endpoint, fixture, request, services(incompatible), 'The table spaces does not carry the columns')
        assertFinished(incompatible)

        ReadOnly failedQuery = new ReadOnly(DriverManager.getConnection('jdbc:h2:mem:picker-query;DATABASE_TO_LOWER=TRUE'))
        loadFixture(failedQuery.connection, 'picker-query-failure.sql')
        assertPickerFailure(endpoint, fixture, request, services(failedQuery), 'The statement failed:')
        assertFinished(failedQuery)
    }

    private static void assertPickerFailure(CustomEndpointDelegate endpoint, RestFixture fixture, String request,
                                            Components components, String reason) {
        Map<?, ?> result = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), 500)
        assert result.get('ok') == false && result.get('stage') == 'spaces' && result.get('written') == false
        assert result.get('error').toString().contains(reason)
        assert result.get('error').toString().contains('That is a failed read, not an instance without spaces.')
        assert !result.containsKey('spaces') && components.requested == [TransactionalExecutorFactory]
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

    private static void minimalReportFormatsCarryTheSelectedSpace(CustomEndpointDelegate endpoint, RestFixture fixture) {
        Map<String, String> query = [space: 'DOC', report: 'minimal', format: 'csv']
        ReadOnly csvDb = new ReadOnly(database(true, 'minimal.sql'))
        RestFixture.Reply csv = sendRequest(endpoint, fixture, 'GET', query, '', services(csvDb))
        assert csv.status() == 200 && csv.type().startsWith('text/csv')
        List<String> lines = csv.entity().toString().readLines()
        assert lines.size() == 2
        assert lines[1].contains('Documentation & Operations') && lines[1].contains('Reference material')
        assertFinished(csvDb)

        query.put('format', 'html')
        ReadOnly htmlDb = new ReadOnly(database(true, 'minimal.sql'))
        RestFixture.Reply html = sendRequest(endpoint, fixture, 'GET', query, '', services(htmlDb))
        assert html.status() == 200 && html.type().startsWith('text/html')
        assert html.entity().toString().contains('<h1>Confluence spaces, minimal report</h1>')
        assert html.entity().toString().contains('Documentation &amp; Operations')
        assert html.entity().toString().contains('Reference material')
        assertFinished(htmlDb)

        Components missing = new Components()
        Map<?, ?> failed = json(sendRequest(endpoint, fixture, 'GET', query, '', missing), 500)
        assert failed.get('ok') == false && !failed.containsKey('spaces')
        assert failed.get('error').toString().contains('failed read, not an instance without spaces')
    }

    private static void pickerValidationDoesNotResolveWriteServices(CustomEndpointDelegate endpoint, RestFixture fixture) {
        List<String> requests = [
            '{"action":"pages","query":"Guide"}',
            '{"action":"pages","spaceKey":"DOC","query":" x "}',
            '{"action":"exported","parentPageId":"42"}',
            '{"action":"exported","spaceKey":"DOC","parentPageId":"wrong"}',
        ]
        List<String> reasons = ['No space was selected', 'characters of the page title',
                                'No space was selected', 'is not a page ID']
        Components components = new Components()
        for (int index = 0; index < requests.size(); index++) {
            Map<?, ?> refusal = json(sendRequest(endpoint, fixture, 'POST', [:], requests[index], components), 400)
            assert refusal.get('stage') == (index < 2 ? 'pages' : 'exported') && refusal.get('written') == false
            assert refusal.get('error').toString().contains(reasons[index])
            assert components.requested.isEmpty()
        }

        components.failures.put(PageService, new IllegalStateException('fixture page service unavailable'))
        Map<?, ?> pages = json(sendRequest(endpoint, fixture, 'POST', [:],
            '{"action":"pages","spaceKey":"DOC","query":"Guide"}', components), 500)
        assert pages.get('stage') == 'pages' && pages.get('written') == false && !pages.containsKey('pages')
        assert pages.get('error').toString().contains('fixture page service unavailable')
        assert components.requested == [PageService]

        components.requested.clear()
        Map<?, ?> exported = json(sendRequest(endpoint, fixture, 'POST', [:],
            '{"action":"exported","spaceKey":"DOC","parentPageId":"42"}', components), 500)
        assert exported.get('stage') == 'exported' && exported.get('written') == false && !exported.containsKey('exports')
        assert exported.get('error').toString().contains('fixture page service unavailable')
        assert components.requested == [PageService]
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

    private static void parentPickerBoundsIndexReadsAndResults(CustomEndpointDelegate endpoint, RestFixture fixture) {
        List<Long> readIds = new ArrayList<Long>()
        PageService pages = [
            getTitleAndSpaceKeyPageLocator: { String key, String title ->
                assert key == 'DOC' && title == 'Guide'
                return { -> null } as PageLocator
            },
            getIdPageLocator: { long id ->
                readIds.add(id)
                String title = String.format(Locale.ROOT, 'Guide %03d', id)
                return { -> page(id, 'DOC', title) } as PageLocator
            }] as PageService
        String idField = SearchFieldMappings.CONTENT_ID.name
        SearchManager search = [scan: { List<Index> indexes, SearchQuery query, Set<String> fields,
                                        Consumer<Map<String, String[]>> hits ->
            assert indexes == [Index.CONTENT] && fields == ([idField] as Set<String>)
            for (int id = 102; id >= 1; id--) {
                hits.accept([(idField): [Integer.toString(id)] as String[]])
            }
            return 102L
        }] as SearchManager
        Components components = new Components()
        components.values.put(PageService, pages)
        components.values.put(SearchManager, search)
        Map<?, ?> result = json(sendRequest(endpoint, fixture, 'POST', [:],
            '{"action":"pages","spaceKey":"DOC","query":"Guide"}', components), 200)
        assert result.get('truncated') == true
        assert readIds == (102..3).collect { int id -> Long.valueOf(id) }
        List<Map<?, ?>> matches = (List<Map<?, ?>>) result.get('pages')
        assert matches.collect { Map<?, ?> row -> row.get('id') } == (3..27).collect { int id -> Integer.toString(id) }
        assert components.requested == [PageService, SearchManager]
    }

    enum PagePickerOutcome { EXACT_LOOKUP_FAILED, INDEX_FAILED, PUNCTUATION_TITLE }

    private static void parentPickerDistinguishesExactLookupAndIndexFailures(CustomEndpointDelegate endpoint,
                                                                              RestFixture fixture) {
        for (PagePickerOutcome outcome : PagePickerOutcome.values()) {
            Components components = new Components()
            String title = outcome == PagePickerOutcome.PUNCTUATION_TITLE ? '---' : 'Guide'
            Page exact = page(21L, 'DOC', title)
            List<String> lookups = new ArrayList<String>()
            PageService pages = [getTitleAndSpaceKeyPageLocator: { String key, String query ->
                assert key == 'DOC' && query == title
                lookups.add('title')
                if (outcome == PagePickerOutcome.EXACT_LOOKUP_FAILED) throw new IllegalStateException('fixture title store failed')
                return { -> exact } as PageLocator
            }, getIdPageLocator: { long id ->
                throw new AssertionError('No index hits should be resolved in any of these cases')
            }] as PageService
            SearchManager search = [scan: { List<Index> indexes, SearchQuery query, Set<String> fields,
                                             Consumer<Map<String, String[]>> hits ->
                assert indexes == [Index.CONTENT]
                lookups.add('index')
                throw new IllegalStateException('fixture index failed')
            }] as SearchManager
            components.values.put(PageService, pages)
            components.values.put(SearchManager, search)
            String request = '{"action":"pages","spaceKey":"DOC","query":"' + title + '"}'
            boolean literal = outcome == PagePickerOutcome.PUNCTUATION_TITLE
            Map<?, ?> response = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), literal ? 200 : 500)
            assert components.requested == [PageService, SearchManager]
            if (literal) {
                assert response.get('pages') == [[id: '21', title: '---']]
                assert lookups == ['title'] && response.get('truncated') == false
            } else {
                assert response.get('stage') == 'pages' && !response.containsKey('pages')
                String error = response.get('error').toString()
                if (outcome == PagePickerOutcome.EXACT_LOOKUP_FAILED) {
                    assert lookups == ['title'] && error.contains('fixture title store failed')
                    assert error.contains('That is a failed read, not a space without that page.')
                } else {
                    assert lookups == ['title', 'index'] && error.contains('fixture index failed')
                    assert error.contains('That is a failed search, not a space without a matching page.')
                }
            }
        }
    }

    private static void exportedLookupDoesNotTurnInvalidOverviewIntoEmptyResult(CustomEndpointDelegate endpoint, RestFixture fixture) {
        Components components = new Components()
        String request = '{"action":"exported","spaceKey":"DOC","parentPageId":"42"}'
        Map<?, ?> missingService = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), 500)
        assert missingService.get('stage') == 'exported' && !missingService.containsKey('exports')
        assert missingService.get('error').toString().contains('PageService could not be resolved')

        Page foreign = page(42L, 'OTHER', 'Unrelated overview')
        Page damaged = page(42L, 'DOC', 'Interrupted overview')
        String storage = '<p><ac:structured-macro ac:name="anchor"><ac:parameter ac:name="">' +
            'cfcon-overview-confluence-start</ac:parameter></ac:structured-macro></p>'
        damaged.setBodyAsString(storage)
        for (int outcome : 0..3) {
            components.requested.clear()
            components.values.put(PageService, [getIdPageLocator: { long id ->
                assert id == 42L
                if (outcome == 0) throw new IllegalStateException('fixture overview read failed')
                return { -> outcome == 1 ? null : (outcome == 2 ? foreign : damaged) } as PageLocator
            }] as PageService)
            List<Integer> statuses = [500, 400, 400, 409]
            List<String> diagnostics = ['fixture overview read failed', 'There is no page with the ID 42',
                'sits in space "OTHER", not in "DOC"', 'Overview table markers are missing']
            Map<?, ?> refusal = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), statuses[outcome])
            assert refusal.get('stage') == 'exported' && refusal.get('written') == false
            assert refusal.get('error').toString().contains(diagnostics[outcome])
            assert !refusal.containsKey('exports') && !refusal.containsKey('minimalKeys')
            assert components.requested == [PageService]
        }
        assert damaged.bodyAsString == storage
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

    private static void propertyQueryFailureDoesNotEraseReadableStores(CustomEndpointDelegate endpoint, RestFixture fixture) {
        ReadOnly executor = new ReadOnly(database(true, 'property-query-failure.sql'))
        Components components = services(executor)
        Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json'], '', components), 200)
        List<Map<?, ?>> sections = (List<Map<?, ?>>) report.get('sections')
        Map<?, ?> properties = sections.find { Map<?, ?> section -> section.get('kind') == 'spaceProperties' }
        List<Map<?, ?>> entries = (List<Map<?, ?>>) properties.get('children')
        assert entries.collect { Map<?, ?> item -> item.get('label') } == ['readable.key']
        assert propertyField(entries, 'readable.key', 'Stored in').get('value') == 'Bandana'
        assert propertyField(entries, 'readable.key', 'Value').get('state') == 'redacted'
        List<?> diagnostics = (List<?>) properties.get('diagnostics')
        assert diagnostics.any { Object diagnostic -> diagnostic.toString().startsWith('Plugin settings: The statement failed:') }
        assert properties.get('notes').toString().contains('not everything this space carries')
        assertFinished(executor)
    }

    private static void cappedPropertyReadsKeepRealRows(CustomEndpointDelegate endpoint, RestFixture fixture) {
        ReadOnly executor = new ReadOnly(database(true, 'properties.sql'))
        Components components = services(executor)
        List<String> reads = new ArrayList<String>()
        String longValue = 'x' * 3000
        Set<String> keys = new LinkedHashSet<String>((1..1001).collect { int n -> 'fixture.property.' + Integer.toString(n) })
        ExtendedPluginSettings store = [getKeys: { -> keys }, get: { String key ->
            reads.add(key)
            if (key == 'fixture.property.1') return longValue
            if (key == 'fixture.property.2') return new Object() {
                @Override String toString() { throw new IllegalStateException('fixture value cannot be rendered') }
            }
            return null
        }] as ExtendedPluginSettings
        components.values.put(ExtendedPluginSettingsFactory, [createSettingsForKey: { String key ->
            assert key == 'DOC'
            return store
        }] as ExtendedPluginSettingsFactory)
        Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json', values: 'true'],
            '', components), 200)
        List<Map<?, ?>> sections = (List<Map<?, ?>>) report.get('sections')
        Map<?, ?> properties = sections.find { Map<?, ?> section -> section.get('kind') == 'spaceProperties' }
        assert properties.get('state') == 'truncated'
        assert properties.get('notes').toString().contains('Only the first 1000 properties per store')
        assert reads == new ArrayList<String>(keys).subList(0, 1000)
        List<Map<?, ?>> entries = (List<Map<?, ?>>) properties.get('children')
        assert entries.count { Map<?, ?> item -> item.get('label').toString().startsWith('fixture.property.') } == 1000
        assert entries.every { Map<?, ?> item -> item.get('label') != 'fixture.property.1001' }
        assert propertyField(entries, 'view.mode', 'Value').get('value') == 'grid'
        String clamped = propertyField(entries, 'fixture.property.1', 'Value').get('value').toString()
        assert clamped.startsWith('java.lang.String = xxx') && clamped.endsWith('[clamped from 3000 characters]')
        assert !clamped.contains(longValue)
        assert propertyField(entries, 'fixture.property.2', 'Value').get('value').toString().contains('fixture value cannot be rendered')
        assert propertyField(entries, 'fixture.property.3', 'Value').get('value') == 'stored, but the value is empty or could not be rendered'
        assertFinished(executor)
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

    private static void minimalExportDistinguishesUnreadCatalogueFromAbsentSelection(CustomEndpointDelegate endpoint, RestFixture fixture) {
        String request = '{"action":"minimal","spaceKey":"DOC","parentPageId":"42","keys":["NOT-FOUND"]}'
        for (boolean readable : [false, true]) {
            Components components = new Components()
            ReadOnly read = readable ? new ReadOnly(database(true, 'minimal.sql')) : null
            InventoryExecutor failed = new InventoryExecutor(InventoryFault.NO_CONNECTION)
            components.values.put(TransactionalExecutorFactory, readable ? read : failed)
            components.values.put(PageManager, [:] as PageManager)
            components.values.put(PageService, [:] as PageService)
            components.values.put(SpaceService, [:] as SpaceService)
            RecordingTransaction transaction = new RecordingTransaction(read)
            components.values.put(TransactionTemplate, transaction)
            Map<?, ?> refusal = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), readable ? 404 : 500)
            assert refusal.get('stage') == 'minimal' && refusal.get('written') == false
            String message = refusal.get('error').toString()
            assert message.contains('Nothing is written.')
            if (readable) {
                assert message.contains('None of the selected spaces was found: NOT-FOUND')
                assertFinished(read)
            } else {
                assert message.contains('No database connection was available, so no space was read.')
                assert !message.contains('None of the selected spaces was found')
                assert failed.acquisitions == 1 && failed.executions == 1
            }
            assert !components.requested.contains(TransactionTemplate)
            assert transaction.committed == 0 && transaction.rejected == 0
        }
    }

    private static void minimalExportRejectsUnverifiedOverview(CustomEndpointDelegate endpoint, RestFixture fixture) {
        for (boolean lookupFails : [false, true]) {
            ReadOnly read = new ReadOnly(database(true, 'minimal.sql'))
            RecordingTransaction transaction = new RecordingTransaction(read)
            Page foreign = page(42L, 'OTHER', 'Unrelated overview')
            foreign.setBodyAsString('<p>Keep this unrelated overview.</p>')
            List<Long> lookups = new ArrayList<Long>()
            List<Page> writes = new ArrayList<Page>()
            Components components = services(read)
            components.values.put(TransactionTemplate, transaction)
            components.values.put(SpaceService, [:] as SpaceService)
            components.values.put(PageManager, [saveContentEntity: { Page updated, Object... args ->
                writes.add(updated)
                throw new AssertionError('An unverified overview must not be written')
            }] as PageManager)
            components.values.put(PageService, [getIdPageLocator: { long id ->
                assert transaction.active && id == 42L
                lookups.add(id)
                if (lookupFails) throw new IllegalStateException('fixture overview lookup failed')
                return { -> foreign } as PageLocator
            }] as PageService)
            String request = '{"action":"minimal","spaceKey":"DOC","parentPageId":"42","keys":["DOC"]}'
            Map<?, ?> reply = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), lookupFails ? 500 : 400)
            assert reply.get('stage') == 'minimal' && reply.get('written') == false
            assert reply.get('error').toString().contains(lookupFails ? 'fixture overview lookup failed' : 'sits in space "OTHER", not in "DOC"')
            assert lookups == [42L] && writes.isEmpty()
            assert foreign.bodyAsString == '<p>Keep this unrelated overview.</p>'
            assert transaction.committed == 0 && transaction.rejected == 1
            assertFinished(read)
        }
    }

    private static void minimalExportSavesOnlyItsOverview(CustomEndpointDelegate endpoint, RestFixture fixture,
                                                          boolean commitFails) {
        String initial = '<p>Keep this operator note.</p>'
        Page overview = page(42L, 'DOC', 'Overview')
        overview.setVersion(3)
        overview.setBodyAsString(initial)
        List<String> savedStorage = new ArrayList<String>()
        List<Long> readIds = new ArrayList<Long>()
        PageService pages = [getIdPageLocator: { long id ->
            readIds.add(id)
            return { -> id == 42L ? overview : null } as PageLocator
        }] as PageService
        SpaceService noSpaceCreation = [getKeySpaceLocator: { String key ->
            throw new AssertionError('An existing overview must not resolve a new space')
        }] as SpaceService
        ReadOnly read = new ReadOnly(database(true, 'minimal.sql'))
        RecordingTransaction transaction = new RecordingTransaction(read)
        transaction.failCommit = commitFails
        PageManager manager = [saveContentEntity: { ContentEntityObject updated, ContentEntityObject original, SaveContext context ->
            assert transaction.active
            assert updated.is(overview) && !original.is(overview)
            assert original.id == 42L && original.version == 3 && original.bodyAsString == initial
            assert context.is(DefaultSaveContext.SUPPRESS_NOTIFICATIONS)
            savedStorage.add(updated.bodyAsString)
            updated.setVersion(original.getVersion() + 1)
        }] as PageManager
        Components components = services(read)
        components.values.put(PageService, pages)
        components.values.put(PageManager, manager)
        components.values.put(SpaceService, noSpaceCreation)
        components.values.put(TransactionTemplate, transaction)
        String request = '{"action":"minimal","spaceKey":"DOC","parentPageId":"42","keys":["DOC","GONE"]}'
        Map<?, ?> answer = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), commitFails ? 500 : 200)
        if (commitFails) {
            assert answer.get('stage') == 'transaction' && answer.get('written') == false
            assert answer.get('error').toString().contains('fixture rejected commit after callback')
            assert answer.get('error').toString().contains('Check the overview page before exporting again')
            assert transaction.committed == 0 && transaction.rejected == 1 && savedStorage.size() == 1
            assert readIds == [42L, 42L, 42L]
            assertFinished(read)
            return
        }
        assert answer.get('written') == true && answer.get('action') == 'minimal'
        assert answer.get('parentPageId') == '42' && answer.get('parentAction') == 'found'
        assert answer.get('keys') == ['DOC'] && answer.get('missing') == ['GONE']
        assert ((Map<?, ?>) answer.get('table')).get('pageVersion') == 4
        assert ((List<?>) answer.get('warnings')).any { Object warning -> warning.toString().contains('GONE') }
        assert transaction.committed == 1 && transaction.rejected == 0
        assert readIds == [42L, 42L, 42L]
        assert savedStorage.size() == 1 && savedStorage.first().contains(initial)
        assert savedStorage.first().contains('Documentation &amp; Operations')
        assertFinished(read)

        ReadOnly missingRead = new ReadOnly(database(true, 'minimal.sql'))
        RecordingTransaction rejected = new RecordingTransaction(missingRead)
        Components missing = services(missingRead)
        missing.values.put(PageService, pages)
        missing.values.put(PageManager, manager)
        missing.values.put(SpaceService, noSpaceCreation)
        missing.values.put(TransactionTemplate, rejected)
        String missingPage = request.replace('"42"', '"99"')
        Map<?, ?> refusal = json(sendRequest(endpoint, fixture, 'POST', [:], missingPage, missing), 400)
        assert refusal.get('stage') == 'minimal' && refusal.get('error').toString().contains('99')
        assert rejected.committed == 0 && rejected.rejected == 1
        assert readIds.last() == 99L && savedStorage.size() == 1
        assertFinished(missingRead)

        Components inspection = new Components()
        inspection.values.put(PageService, pages)
        String inspected = '{"action":"exported","mode":"minimal","spaceKey":"DOC","parentPageId":"42"}'
        Map<?, ?> saved = json(sendRequest(endpoint, fixture, 'POST', [:], inspected, inspection), 200)
        assert saved.get('parentTitle') == 'Overview' && saved.get('minimalKeys') == ['DOC']
        assert saved.get('exports') == [] && inspection.requested == [PageService]
        assert savedStorage.size() == 1 && transaction.committed == 1 && readIds.last() == 42L
    }

    private static void minimalExportCreatesOrRejectsOverview(CustomEndpointDelegate endpoint, RestFixture fixture,
                                                               boolean readAfterCreate) {
        ReadOnly read = new ReadOnly(database(true, 'minimal.sql'))
        RecordingTransaction transaction = new RecordingTransaction(read)
        Space space = new Space('DOC')
        List<Page> created = new ArrayList<Page>()
        List<String> operations = new ArrayList<String>()
        PageManager manager = [saveContentEntity: { Object... arguments ->
            assert transaction.active && arguments.last().is(DefaultSaveContext.SUPPRESS_NOTIFICATIONS)
            Page page = (Page) arguments[0]
            assert page.space.is(space) && page.title == 'New overview'
            if (arguments.length == 2) {
                assert page.version == 1 && page.parent == null && page.bodyAsString
                page.setId(72L)
                created.add(page)
                operations.add('create')
            } else {
                assert arguments.length == 3 && page.is(created.first())
                Page original = (Page) arguments[1]
                assert !original.is(page) && original.id == 72L && original.version == 1
                assert page.bodyAsString.contains('Documentation &amp; Operations')
                page.setVersion(2)
                operations.add('update')
            }
        }] as PageManager
        PageService pages = [getTitleAndSpaceKeyPageLocator: { String key, String title ->
            assert transaction.active && key == 'DOC' && title == 'New overview'
            operations.add('title')
            return { -> readAfterCreate && !created.isEmpty() ? created.first() : null } as PageLocator
        }, getIdPageLocator: { long id ->
            assert transaction.active && id == 72L && !created.isEmpty()
            operations.add('id')
            return { -> created.first() } as PageLocator
        }] as PageService
        SpaceService spaces = [getKeySpaceLocator: { String key ->
            assert transaction.active && key == 'DOC'
            operations.add('space')
            return { -> space } as SpaceLocator
        }] as SpaceService
        Components components = services(read)
        components.values.put(PageService, pages)
        components.values.put(PageManager, manager)
        components.values.put(SpaceService, spaces)
        components.values.put(TransactionTemplate, transaction)
        String request = '{"action":"minimal","spaceKey":"DOC","parentTitle":"New overview","keys":["DOC"]}'
        Map<?, ?> answer = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), readAfterCreate ? 200 : 500)
        assert created.size() == 1
        if (readAfterCreate) {
            assert answer.get('written') == true && answer.get('parentAction') == 'created'
            assert answer.get('parentPageId') == '72' && answer.get('keys') == ['DOC']
            assert ((Map<?, ?>) answer.get('table')).get('pageVersion') == 2
            assert operations == ['title', 'space', 'create', 'title', 'id', 'update', 'id']
            assert transaction.committed == 1 && transaction.rejected == 0
        } else {
            assert answer.get('written') == false && answer.get('stage') == 'parent'
            assert answer.get('error').toString().contains('not readable after the save')
            assert operations == ['title', 'space', 'create', 'title']
            assert transaction.committed == 0 && transaction.rejected == 1
        }
        assertFinished(read)
    }

    enum FullExport { COMMITTED, NO_READBACK, COMMIT_FAILED, LOG_WRITE_FAILED }

    private static void fullExportRequiresReadbackAndCommit(CustomEndpointDelegate endpoint, RestFixture fixture,
                                                            FullExport outcome) {
        RecordingTransaction transaction = new RecordingTransaction(null)
        transaction.failCommit = outcome == FullExport.COMMIT_FAILED
        Space space = new Space('DOC')
        List<Page> saves = new ArrayList<Page>()
        List<String> titles = new ArrayList<String>()
        PageManager manager = [saveContentEntity: { ContentEntityObject updated, SaveContext context ->
            assert transaction.active && context.is(DefaultSaveContext.SUPPRESS_NOTIFICATIONS)
            Page submitted = (Page) updated
            assert submitted.space.is(space) && submitted.title == 'Snapshot'
            assert submitted.version == 1 && submitted.parent == null
            assert submitted.bodyAsString.contains('Selected status')
            submitted.setId(71L)
            saves.add(submitted)
        }] as PageManager
        PageService pages = [getTitleAndSpaceKeyPageLocator: { String key, String title ->
            assert key == 'DOC' && transaction.active
            titles.add(title)
            return { -> outcome != FullExport.NO_READBACK && !saves.isEmpty() ? saves.first() : null } as PageLocator
        }] as PageService
        SpaceService spaces = [getKeySpaceLocator: { String key ->
            assert key == 'DOC' && transaction.active
            return { -> space } as SpaceLocator
        }] as SpaceService
        Components components = new Components()
        components.values.put(PageManager, manager)
        components.values.put(PageService, pages)
        components.values.put(SpaceService, spaces)
        components.values.put(TransactionTemplate, transaction)
        List<String> journalCalls = new ArrayList<String>()
        Map<String, Object> journal = new LinkedHashMap<String, Object>()
        PluginSettings settings = [put: { String key, Object entry ->
            assert !transaction.active && transaction.committed == 1 && key == 'cfcon.cfgexport.confluence.DOC'
            journalCalls.add('put')
            if (outcome == FullExport.LOG_WRITE_FAILED) throw new IllegalStateException('fixture journal unavailable')
            return journal.put(key, entry)
        }, get: { String key ->
            assert !transaction.active && transaction.committed == 1 && key == 'cfcon.cfgexport.confluence.DOC'
            journalCalls.add('get')
            return journal.get(key)
        }] as PluginSettings
        components.values.put(PluginSettingsFactory, [createGlobalSettings: { ->
            assert !transaction.active && transaction.committed == 1
            journalCalls.add('open')
            return settings
        }] as PluginSettingsFactory)
        String request = '{"spaceKey":"DOC","title":"Snapshot","space":{"key":"DOC","name":"Docs"},' +
            '"sections":[{"kind":"details","label":"Details","children":[' +
            '{"kind":"field","label":"Status","value":"Selected status","children":[]}]}]}'
        boolean committed = outcome == FullExport.COMMITTED || outcome == FullExport.LOG_WRITE_FAILED
        Map<?, ?> response = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), committed ? 200 : 500)
        assert saves.size() == 1 && titles == ['Snapshot', 'Snapshot']
        if (committed) {
            assert response.get('written') == true && response.get('action') == 'created'
            assert response.get('pageId') == '71' && response.get('pageVersion') == 1
            assert response.get('parentAction') == 'none' && response.get('parentPageId') == null
            assert ((Map<?, ?>) response.get('overview')).get('state') == 'skipped'
            assert transaction.committed == 1 && transaction.rejected == 0
            Map<?, ?> exportLog = (Map<?, ?>) response.get('exportLog')
            if (outcome == FullExport.COMMITTED) {
                assert journalCalls == ['open', 'put', 'get'] && journal.size() == 1
                assert exportLog.get('state') == 'recorded'
                Map<?, ?> entry = (Map<?, ?>) exportLog.get('entry')
                assert entry.get('product') == 'confluence' && entry.get('key') == 'DOC'
                assert entry.get('pageId') == response.get('pageId') && entry.get('title') == 'Snapshot'
                existingFullExportCanMoveWithoutLosingItsHistory(endpoint, fixture, space, saves.first(), request)
            } else {
                assert journalCalls == ['open', 'put'] && journal.isEmpty()
                assert exportLog.get('state') == 'failed'
                assert exportLog.get('reason').toString().contains('fixture journal unavailable')
            }
        } else if (outcome == FullExport.NO_READBACK) {
            assert response.get('written') == false && response.get('stage') == 'write'
            assert response.get('error').toString().contains('not readable after the save')
            assert transaction.committed == 0 && transaction.rejected == 1
        } else {
            assert response.get('written') == false && response.get('stage') == 'transaction'
            assert response.get('error').toString().contains('fixture rejected commit after callback')
            assert response.get('error').toString().contains('Check the destination pages before exporting again')
            assert !response.containsKey('pageId') && !response.containsKey('exportLog')
            assert !components.requested.contains(PluginSettingsFactory) && journalCalls.isEmpty() && journal.isEmpty()
            assert transaction.committed == 0 && transaction.rejected == 1
        }
    }

    enum InvalidDestination { OTHER_SPACE_PARENT, MANUAL_PAGE, UNREADABLE_PAGE }

    private static void detailExportRefusesUnverifiedDestination(CustomEndpointDelegate endpoint, RestFixture fixture) {
        for (InvalidDestination failure : InvalidDestination.values()) {
            RecordingTransaction transaction = new RecordingTransaction(null)
            List<String> reads = new ArrayList<String>()
            Space space = new Space('DOC')
            Page manual = page(73L, 'DOC', 'Snapshot')
            manual.setBodyAsString('<p>Existing author text must survive.</p>')
            PageService pages = [getIdPageLocator: { long id ->
                assert transaction.active && failure == InvalidDestination.OTHER_SPACE_PARENT && id == 74L
                reads.add('parent')
                return { -> page(74L, 'OTHER', 'Unrelated overview') } as PageLocator
            }, getTitleAndSpaceKeyPageLocator: { String key, String title ->
                assert transaction.active && key == 'DOC' && title == 'Snapshot'
                reads.add('detail')
                return { -> failure == InvalidDestination.UNREADABLE_PAGE ? new UnreadableDetailPage() : manual } as PageLocator
            }] as PageService
            SpaceService spaces = [getKeySpaceLocator: { String key ->
                assert transaction.active && key == 'DOC'
                reads.add('space')
                return { -> space } as SpaceLocator
            }] as SpaceService
            PageManager noWrites = [saveContentEntity: { Object... ignored ->
                throw new AssertionError('An unverified destination must not be written')
            }] as PageManager
            Components components = new Components()
            components.values.put(PageService, pages)
            components.values.put(SpaceService, spaces)
            components.values.put(PageManager, noWrites)
            components.values.put(TransactionTemplate, transaction)
            boolean foreignParent = failure == InvalidDestination.OTHER_SPACE_PARENT
            String parent = foreignParent ? '"parentPageId":"74",' : '"parentTitle":"New overview",'
            String request = '{"spaceKey":"DOC","title":"Snapshot",' + parent +
                '"space":{"key":"DOC"},"sections":[{"kind":"details","label":"Details","children":[]}]}'
            Map<?, ?> refusal = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), foreignParent ? 400 : 409)
            assert refusal.get('ok') == false && refusal.get('written') == false
            assert !refusal.containsKey('exportLog') && !components.requested.contains(PluginSettingsFactory)
            assert transaction.committed == 0 && transaction.rejected == 1
            if (foreignParent) {
                assert reads == ['space', 'parent'] && refusal.get('stage') == 'validate'
                assert refusal.get('error').toString().contains('sits in space "OTHER", not in "DOC"')
            } else {
                // The operator's typed parent must not even be looked up after a failed remark read.
                assert reads == ['space', 'detail'] && refusal.get('stage') == 'read'
                if (failure == InvalidDestination.UNREADABLE_PAGE) {
                    assert refusal.get('error').toString().contains('fixture detail body unavailable')
                } else {
                    assert manual.bodyAsString == '<p>Existing author text must survive.</p>'
                }
            }
        }
    }

    private static void detailExportReadsBackNewParentBeforeWritingChild(CustomEndpointDelegate endpoint,
                                                                         RestFixture fixture, boolean parentReadable) {
        Space space = new Space('DOC')
        RecordingTransaction transaction = new RecordingTransaction(null)
        Map<String, Page> saved = new LinkedHashMap<String, Page>()
        List<String> calls = new ArrayList<String>()
        PageService pages = [getTitleAndSpaceKeyPageLocator: { String key, String title ->
            assert transaction.active && key == 'DOC'
            calls.add('lookup ' + title)
            return { -> title == 'New overview' && !parentReadable ? null : saved.get(title) } as PageLocator
        }, getIdPageLocator: { long id ->
            assert transaction.active && id == 81L
            calls.add('lookup overview by ID')
            return { -> saved.get('New overview') } as PageLocator
        }] as PageService
        PageManager manager = [saveContentEntity: { Object... arguments ->
            assert transaction.active && arguments.last().is(DefaultSaveContext.SUPPRESS_NOTIFICATIONS)
            Page written = (Page) arguments[0]
            assert written.space.is(space)
            if (arguments.length == 3) {
                Page original = (Page) arguments[1]
                assert written.is(saved.get('New overview')) && !original.is(written)
                assert original.id == 81L && original.version == 1
                assert written.bodyAsString.contains('Snapshot')
                written.setVersion(2)
                calls.add('update overview')
            } else {
                assert arguments.length == 2 && written.version == 1 && !saved.containsKey(written.title)
                if (written.title == 'New overview') {
                    assert written.parent == null
                    written.setId(81L)
                } else {
                    Page parent = saved.get('New overview')
                    assert parentReadable && written.title == 'Snapshot' && written.parent.is(parent)
                    assert written.ancestors == [parent] && parent.children == [written]
                    written.setId(82L)
                }
                saved.put(written.title, written)
                calls.add('create ' + written.title)
            }
        }] as PageManager
        Components components = new Components()
        components.values.put(PageService, pages)
        components.values.put(PageManager, manager)
        components.values.put(TransactionTemplate, transaction)
        components.values.put(SpaceService, [getKeySpaceLocator: { String key ->
            assert transaction.active && key == 'DOC'
            return { -> space } as SpaceLocator
        }] as SpaceService)
        String request = '{"spaceKey":"DOC","title":"Snapshot","parentTitle":"New overview",' +
            '"space":{"key":"DOC"},"sections":[{"kind":"details","label":"Details","children":[]}]}'
        Map<?, ?> reply = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), parentReadable ? 200 : 500)
        List<String> initial = ['lookup Snapshot', 'lookup New overview', 'create New overview', 'lookup New overview']
        if (parentReadable) {
            assert reply.get('written') == true && reply.get('parentAction') == 'created' && reply.get('parentApplied') == 'true'
            assert reply.get('parentPageId') == '81' && reply.get('pageId') == '82'
            assert ((Map<?, ?>) reply.get('overview')).get('state') == 'updated'
            assert transaction.committed == 1 && transaction.rejected == 0
            assert calls == initial + ['create Snapshot', 'lookup Snapshot', 'lookup overview by ID', 'update overview', 'lookup overview by ID']
        } else {
            assert reply.get('written') == false && reply.get('stage') == 'parent'
            assert reply.get('error').toString().contains('not readable after the save')
            assert saved.keySet() == (['New overview'] as Set<String>) && calls == initial
            assert transaction.committed == 0 && transaction.rejected == 1
        }
    }

    private static void existingFullExportCanMoveWithoutLosingItsHistory(CustomEndpointDelegate endpoint,
                                                                         RestFixture fixture, Space space,
                                                                         Page existing, String request) {
        Page parent = page(43L, 'DOC', 'Report index')
        parent.setVersion(2)
        parent.setBodyAsString('<p>Keep the overview introduction.</p>')
        String previousDetail = existing.bodyAsString
        RecordingTransaction transaction = new RecordingTransaction(null)
        List<String> operations = new ArrayList<String>()
        PageService pages = [getTitleAndSpaceKeyPageLocator: { String key, String title ->
            assert key == 'DOC' && title == 'Snapshot' && transaction.active
            return { -> existing } as PageLocator
        }, getIdPageLocator: { long id ->
            assert id == 43L && transaction.active
            return { -> parent } as PageLocator
        }] as PageService
        SpaceService spaces = [getKeySpaceLocator: { String key ->
            assert key == 'DOC' && transaction.active
            return { -> space } as SpaceLocator
        }] as SpaceService
        PageManager manager = [saveContentEntity: { ContentEntityObject updated, ContentEntityObject previous, SaveContext context ->
            assert transaction.active && context.is(DefaultSaveContext.SUPPRESS_NOTIFICATIONS)
            assert updated.id == previous.id && !updated.is(previous)
            if (updated.is(existing)) {
                assert previous.version == 1 && previous.bodyAsString == previousDetail
                operations.add('detail')
            } else {
                assert updated.is(parent) && previous.version == 2
                assert updated.bodyAsString.contains('Keep the overview introduction.')
                operations.add('overview')
            }
            updated.setVersion(previous.getVersion() + 1)
        }, movePageAsChild: { Page detail, Page target ->
            assert transaction.active && detail.is(existing) && target.is(parent)
            assert operations == ['detail']
            operations.add('move')
            detail.setParentPage(parent)
            detail.setAncestors(Collections.singletonList(parent))
        }] as PageManager
        Components components = new Components()
        components.values.put(PageService, pages)
        components.values.put(PageManager, manager)
        components.values.put(SpaceService, spaces)
        components.values.put(TransactionTemplate, transaction)
        Map<?, ?> response = json(sendRequest(endpoint, fixture, 'POST', [:],
            request.replace('"title":"Snapshot"', '"title":"Snapshot","parentPageId":"43"'), components), 200)
        assert response.get('action') == 'updated' && response.get('pageId') == '71' && response.get('pageVersion') == 2
        assert response.get('parentAction') == 'found' && response.get('parentApplied') == 'true'
        assert ((Map<?, ?>) response.get('overview')).get('state') == 'updated'
        assert operations == ['detail', 'move', 'overview'] && transaction.committed == 1
        rebuildOverviewFromCurrentExports(endpoint, fixture, existing, parent)
    }

    private static void rebuildOverviewFromCurrentExports(CustomEndpointDelegate endpoint, RestFixture fixture,
                                                           Page detail, Page parent) {
        String introduction = '<p>Operator-written index introduction.</p>'
        parent.setBodyAsString(introduction)
        Page notes = page(51L, 'DOC', 'Manual notes')
        notes.setBodyAsString('<p>Not an export.</p>')
        Page removed = page(52L, 'DOC', 'Old snapshot')
        removed.setContentStatus('deleted')
        removed.setBodyAsString(detail.bodyAsString)
        parent.setChildren([detail, notes, removed])
        RecordingTransaction transaction = new RecordingTransaction(null)
        PageService pages = [getIdPageLocator: { long id ->
            assert transaction.active && id == parent.id
            return { -> parent } as PageLocator
        }] as PageService
        List<String> writes = new ArrayList<String>()
        PageManager manager = [saveContentEntity: { ContentEntityObject updated, ContentEntityObject original, SaveContext context ->
            assert transaction.active && context.is(DefaultSaveContext.SUPPRESS_NOTIFICATIONS)
            assert updated.is(parent) && original.id == parent.id && original.bodyAsString == introduction
            writes.add(updated.bodyAsString)
            updated.setVersion(original.getVersion() + 1)
        }] as PageManager
        Components components = new Components()
        components.values.put(PageService, pages)
        components.values.put(PageManager, manager)
        components.values.put(TransactionTemplate, transaction)
        String request = '{"action":"rebuild-overview","spaceKey":"DOC","parentPageId":"43"}'
        Map<?, ?> rebuilt = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), 200)
        assert rebuilt.get('complete') == true && rebuilt.get('children') == 3
        assert ((Map<?, ?>) rebuilt.get('overview')).get('state') == 'updated'
        assert rebuilt.get('counts') == [added: 1, present: 0, skipped: 2, unread: 0, unconfirmed: 0]
        for (Map<?, ?> result : (List<Map<?, ?>>) rebuilt.get('pages')) {
            if (result.get('pageId') == '51') assert result.get('reason').toString().contains('export marker')
            if (result.get('pageId') == '52') assert result.get('reason').toString().contains('not current')
        }
        assert writes.size() == 1 && writes.first().contains(introduction) && writes.first().contains('Snapshot')
        assert !writes.first().contains('Manual notes') && !writes.first().contains('Old snapshot')
        Map<?, ?> unchanged = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), 200)
        assert ((Map<?, ?>) unchanged.get('overview')).get('state') == 'unchanged'
        assert unchanged.get('counts') == [added: 0, present: 1, skipped: 2, unread: 0, unconfirmed: 0]
        assert transaction.committed == 2 && transaction.rejected == 0 && writes.size() == 1

        transaction.failCommit = true
        Map<?, ?> unconfirmed = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), 500)
        assert unconfirmed.get('stage') == 'transaction' && unconfirmed.get('written') == false
        assert unconfirmed.get('error').toString().contains('fixture rejected commit after callback')
        assert unconfirmed.get('error').toString().contains('Check the overview page before rebuilding again')
        assert transaction.committed == 2 && transaction.rejected == 1 && writes.size() == 1
    }

    private static void rebuildRejectsWrongSpaceOrUnreadableChildren(CustomEndpointDelegate endpoint, RestFixture fixture) {
        UnreadableChildrenPage overview = new UnreadableChildrenPage()
        overview.setId(53L)
        overview.setSpace(new Space('DOC'))
        overview.setTitle('Overview')
        overview.setBodyAsString('<p>Preserve the existing overview.</p>')
        RecordingTransaction transaction = new RecordingTransaction(null)
        PageService pages = [getIdPageLocator: { long id ->
            assert transaction.active && id == 53L
            return { -> overview } as PageLocator
        }] as PageService
        PageManager manager = [saveContentEntity: { Object... ignored ->
            throw new AssertionError('A refused rebuild must not write to the overview')
        }] as PageManager
        Components components = new Components()
        components.values.put(PageService, pages)
        components.values.put(PageManager, manager)
        components.values.put(TransactionTemplate, transaction)
        String request = '{"action":"rebuild-overview","spaceKey":"DOC","parentPageId":"53"}'
        Map<?, ?> foreign = json(sendRequest(endpoint, fixture, 'POST', [:], request.replace('"DOC"', '"OTHER"'), components), 400)
        assert foreign.get('written') == false && foreign.get('stage') == 'validate'
        assert foreign.get('error').toString().contains('sits in space "DOC", not in "OTHER"')
        assert overview.childReads == 0
        for (boolean throwsFromPage : [false, true]) {
            overview.throwOnRead = throwsFromPage
            Map<?, ?> refusal = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), 500)
            assert refusal.get('written') == false && refusal.get('stage') == 'children'
            String error = refusal.get('error').toString()
            assert error.contains('That is a failed read, not a page without children.')
            assert error.contains(throwsFromPage ? 'child catalogue unavailable' : 'no list at all')
        }
        assert overview.childReads == 2 && overview.bodyAsString == '<p>Preserve the existing overview.</p>'
        assert transaction.committed == 0 && transaction.rejected == 3
    }

    private static void macroUsagePreservesPartialLowerBounds(CustomEndpointDelegate endpoint, RestFixture fixture) {
        ReadOnly executor = new ReadOnly(database(true, 'minimal.sql'))
        Components components = services(executor)
        Plugin linked = [getKey: { -> 'fixture.catalog' }, getName: { -> 'Catalogue App' },
            getModuleDescriptors: { -> Collections.emptyList() }] as Plugin
        Plugin system = [getKey: { -> 'fixture.system' }, getName: { -> 'Bundled App' }] as Plugin
        PluginAccessor plugins = [getPlugins: { -> [linked, system] }] as PluginAccessor
        PluginMetadataManager metadata = [isSystemProvided: { Plugin plugin -> plugin.is(system) }] as PluginMetadataManager
        Set<MacroMetadata> catalog = [
            MacroMetadata.builder().setMacroName('healthy').setPluginKey('fixture.catalog').build(),
            MacroMetadata.builder().setMacroName('missing').setPluginKey('fixture.catalog').build(),
            MacroMetadata.builder().setMacroName('bundled').setPluginKey('fixture.system').build(),
        ] as Set<MacroMetadata>
        MacroMetadataManager catalogue = [getAllMacroMetadata: { -> catalog }] as MacroMetadataManager
        components.values.put(PluginAccessor, plugins)
        components.values.put(PluginMetadataManager, metadata)
        components.values.put(MacroMetadataManager, catalogue)
        String field = SearchFieldMappings.SPACE_KEY.name
        List<String> scanned = new ArrayList<String>()
        SearchManager search = [scan: { List<Index> indexes, SearchQuery query, Set<String> fields,
                                        Consumer<Map<String, String[]>> hits ->
            assert indexes == [Index.CONTENT] && fields == ([field] as Set<String>)
            String name = ((MacroUsageQuery) query).macroName
            scanned.add(name)
            if (name == 'missing') throw new IllegalStateException('Index unavailable for this name')
            assert name == 'healthy'
            for (String key : ['DOC', ' DOC ', ' ', 'OTHER']) {
                hits.accept([(field): [key] as String[]])
            }
            return 4L
        }] as SearchManager
        components.values.put(SearchManager, search)
        Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', report: 'minimal', format: 'json'],
            '', components), 200)
        assert scanned == ['healthy', 'missing']
        Map<?, ?> scan = (Map<?, ?>) report.get('macroScan')
        assert scan.get('state') == 'partial' && scan.get('note').toString().contains('1 macro name(s) whose scan failed')
        assert report.get('space') == [key: 'DOC', name: 'Documentation & Operations']
        Map<?, ?> values = (Map<?, ?>) report.get('minimal')
        Map<?, ?> apps = (Map<?, ?>) values.get('apps')
        Map<?, ?> names = (Map<?, ?>) values.get('appMacros')
        assert apps.get('state') == 'partial' && apps.get('value') == ['Catalogue App']
        assert names.get('state') == 'partial' && names.get('value') == '1'
        assertFinished(executor)
    }

    private static void macroUsageSeparatesAppAndUserOwnership(CustomEndpointDelegate endpoint, RestFixture fixture) {
        ReadOnly executor = new ReadOnly(database(true, 'minimal.sql'))
        Components components = services(executor)
        ModuleDescriptor<?> namedModule = fixtureMacroDescriptor('descriptor-key', 'declared-macro')
        ModuleDescriptor<?> fallbackModule = fixtureMacroDescriptor('fallback-macro', null)
        ModuleDescriptor<?> unrelated = [getKey: { -> 'unrelated-module' }] as ModuleDescriptor
        Plugin unnamed = [getKey: { -> 'fixture.catalog' }, getName: { -> ' ' },
            getModuleDescriptors: { -> [namedModule, fallbackModule, unrelated] }] as Plugin
        components.values.put(PluginAccessor, [getPlugins: { -> [unnamed] }] as PluginAccessor)
        Set<MacroMetadata> catalog = [
            MacroMetadata.builder().setMacroName('shared-name').setPluginKey('fixture.catalog').build(),
            MacroMetadata.builder().setMacroName('foreign-only').setPluginKey('fixture.catalog').build(),
        ] as Set<MacroMetadata>
        components.values.put(MacroMetadataManager, [getAllMacroMetadata: { -> catalog }] as MacroMetadataManager)
        UserMacroConfig sharedName = new UserMacroConfig()
        sharedName.setName('shared-name')
        UserMacroConfig unnamedMacro = new UserMacroConfig()
        components.values.put(UserMacroLibrary, new UserMacroLibrary(null, null, null) {
            @Override Map<String, UserMacroConfig> getMacros() {
                return ['shared-entry': sharedName, 'stored-name': unnamedMacro] as Map<String, UserMacroConfig>
            }
        })

        String field = SearchFieldMappings.SPACE_KEY.name
        List<String> scanned = new ArrayList<String>()
        components.values.put(SearchManager, [scan: { List<Index> indexes, SearchQuery query, Set<String> fields,
                                                       Consumer<Map<String, String[]>> hits ->
            assert indexes == [Index.CONTENT] && fields == ([field] as Set<String>)
            String name = ((MacroUsageQuery) query).macroName
            scanned.add(name)
            String key = name == 'foreign-only' ? 'OTHER' : 'DOC'
            hits.accept([(field): [key] as String[]])
            hits.accept([(field): [key] as String[]])
            return 2L
        }] as SearchManager)
        Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', report: 'minimal', format: 'json'],
            '', components), 200)
        assert scanned.sort() == ['declared-macro', 'fallback-macro', 'foreign-only', 'shared-name', 'stored-name']
        assert ((Map<?, ?>) report.get('macroScan')).get('state') == 'measured'
        Map<?, ?> values = (Map<?, ?>) report.get('minimal')
        assert ((Map<?, ?>) values.get('apps')).get('value') == ['fixture.catalog']
        assert ((Map<?, ?>) values.get('appMacros')).get('value') == '3'
        assert ((Map<?, ?>) values.get('userMacros')).get('value') == '2'
        assertFinished(executor)
    }

    private static ModuleDescriptor<?> fixtureMacroDescriptor(String key, String declaredName) {
        return (ModuleDescriptor<?>) Proxy.newProxyInstance(SpaceConfigPlatformSuite.class.classLoader,
            [ModuleDescriptor, MacroMetadataSource] as Class<?>[], { Object proxy, Method method, Object[] args ->
                if (method.name == 'getKey') return key
                if (method.name == 'getMacroMetadata') {
                    if (declaredName == null) throw new IllegalStateException('fixture descriptor metadata unavailable')
                    return MacroMetadata.builder().setMacroName(declaredName).setPluginKey('fixture.catalog').build()
                }
                throw new AssertionError('Unexpected descriptor call: ' + method.name)
            } as InvocationHandler)
    }

    private static void permissionGrantsStayScopedAndAttributed(CustomEndpointDelegate endpoint, RestFixture fixture) {
        Map<String, String> query = [space: 'DOC', format: 'json']
        ReadOnly empty = new ReadOnly(database(true, 'permissions-schema.sql'))
        Map<?, ?> noGrants = json(sendRequest(endpoint, fixture, 'GET', query, '', services(empty)), 200)
        List<Map<?, ?>> sections = (List<Map<?, ?>>) noGrants.get('sections')
        Map<?, ?> absent = sections.find { Map<?, ?> section -> section.get('kind') == 'spacePermissions' }
        assert absent.get('state') == 'absent'
        assert absent.get('value').toString().contains('space permission defaults')
        assertFinished(empty)

        ReadOnly seeded = new ReadOnly(database(true, 'permissions-schema.sql', 'permissions.sql'))
        Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', query, '', services(seeded)), 200)
        sections = (List<Map<?, ?>>) report.get('sections')
        Map<?, ?> permissions = sections.find { Map<?, ?> section -> section.get('kind') == 'spacePermissions' }
        List<Map<?, ?>> groups = (List<Map<?, ?>>) permissions.get('children')
        assert groups.collect { Map<?, ?> group -> group.get('label') } == ['EXPORTSPACE', 'VIEWSPACE', 'Change history']
        List<Map<?, ?>> exportGrants = (List<Map<?, ?>>) groups[0].get('children')
        Map<?, ?> unknown = exportGrants.first()
        assert unknown.get('label') == 'Subject: unclassified'
        assert unknown.get('notes').toString().contains('printed as stored rather than interpreted')
        List<Map<?, ?>> viewGrants = (List<Map<?, ?>>) groups[1].get('children')
        assert viewGrants.collect { Map<?, ?> grant -> grant.get('label').toString() }.toSet() ==
            (['Group: readers', 'User: fixture-editor (u1)', 'Anonymous access', 'All logged-in users'] as Set<String>)
        Map<?, ?> named = viewGrants.find { Map<?, ?> grant -> grant.get('label') == 'Group: readers' }
        List<Map<?, ?>> details = (List<Map<?, ?>>) named.get('children')
        assert details.find { Map<?, ?> entry -> entry.get('label') == 'Granted by' }.get('value') == 'fixture-editor (u1)'
        assert details.find { Map<?, ?> entry -> entry.get('label') == 'Last modified by' }.get('value') ==
            'deleted-editor - this user key resolves to no entry in user_mapping'
        assertFinished(seeded)
    }

    private static void templatesStaySeparatedByOwnership(CustomEndpointDelegate endpoint, RestFixture fixture) {
        Space space = new Space('DOC')
        PageTemplate own = new PageTemplate()
        own.setName('Local runbook')
        own.setDescription('Owned by the space')
        space.addPageTemplate(own)
        PageTemplate global = new PageTemplate()
        global.setName('Global checklist')
        global.setReferencingPluginKey('fixture.checklists')
        SpaceService spaces = [getKeySpaceLocator: { String key ->
            assert key == 'DOC'
            return { -> space } as SpaceLocator
        }] as SpaceService
        PageTemplateManager manager = [
            getPageTemplates: { Space ignored -> throw new AssertionError('Mixed local/global collection was requested') },
            getGlobalPageTemplates: { -> Collections.singletonList(global) },
        ] as PageTemplateManager
        ReadOnly read = new ReadOnly(database(true))
        Components components = services(read)
        components.values.put(SpaceService, spaces)
        components.values.put(PageTemplateManager, manager)
        Label label = new Label('reference', Namespace.TEAM)
        label.setId(12L)
        SpaceLabelManager labels = [getLabelsOnSpace: { Space readSpace ->
            assert readSpace.is(space)
            return Collections.singletonList(label)
        }] as SpaceLabelManager
        ThemeManager themes = [getSpaceThemeKey: { String key -> assert key == 'DOC'; return 'fixture:removed-theme' },
            getGlobalThemeKey: { -> null }, getAvailableThemeDescriptors: { -> Collections.emptyList() }] as ThemeManager
        components.values.put(SpaceLabelManager, labels)
        components.values.put(ThemeManager, themes)
        Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json'], '', components), 200)
        List<Map<?, ?>> sections = (List<Map<?, ?>>) report.get('sections')
        Map<?, ?> templates = sections.find { Map<?, ?> section -> section.get('kind') == 'spaceTemplates' }
        List<Map<?, ?>> groups = (List<Map<?, ?>>) templates.get('children')
        List<Map<?, ?>> localRows = (List<Map<?, ?>>) groups[0].get('children')
        assert localRows.size() == 1 && localRows.first().get('label') == 'Local runbook'
        assert localRows.first().get('kind') == 'spaceTemplate' && localRows.first().get('value') == 'Owned by the space'
        List<Map<?, ?>> globalRows = (List<Map<?, ?>>) groups[1].get('children')
        assert globalRows.size() == 1 && globalRows.first().get('label') == 'Global checklist'
        assert globalRows.first().get('kind') == 'globalTemplate'
        List<Map<?, ?>> owner = (List<Map<?, ?>>) globalRows.first().get('children')
        assert owner.first().get('label') == 'Provided by the app' && owner.first().get('value') == 'fixture.checklists'
        Map<?, ?> category = sections.find { Map<?, ?> section -> section.get('kind') == 'spaceCategories' }
        List<Map<?, ?>> categories = (List<Map<?, ?>>) category.get('children')
        assert categories.size() == 1 && categories.first().get('label') == 'reference'
        assert categories.first().get('value') == Namespace.TEAM.toString()
        Map<?, ?> style = sections.find { Map<?, ?> section -> section.get('kind') == 'spaceLookAndFeel' }
        List<Map<?, ?>> styles = (List<Map<?, ?>>) style.get('children')
        assert styles.find { Map<?, ?> item -> item.get('label') == 'Space theme' }.get('value') == 'fixture:removed-theme'
        assert styles.find { Map<?, ?> item -> item.get('label') == 'Global theme' }.get('state') == 'absent'
        assertFinished(read)
    }

    private static void lookAndFeelReportsStoredOverrides(CustomEndpointDelegate endpoint, RestFixture fixture, boolean custom) {
        Space space = new Space('DOC')
        ReadOnly read = new ReadOnly(database(true))
        Components components = services(read)
        components.values.put(SpaceService, [getKeySpaceLocator: { String key ->
            assert key == 'DOC'
            return { -> space } as SpaceLocator
        }] as SpaceService)
        components.values.put(ThemeManager, [getSpaceThemeKey: { String key ->
            assert key == 'DOC'
            return null
        }, getGlobalThemeKey: { -> 'fixture:site-theme' }, getAvailableThemeDescriptors: { ->
            throw new IllegalStateException('fixture theme catalogue unavailable')
        }] as ThemeManager)
        components.values.put(ColourSchemeManager, [getColourSchemeSetting: { Space requested ->
            assert requested.is(space)
            return custom ? 'custom' : null
        }, getSpaceColourSchemeIsolated: { String key ->
            assert key == 'DOC'
            return custom ? new BaseColourScheme() : null
        }, getSpaceColourScheme: { Object ignored ->
            throw new AssertionError('Merged colour scheme cannot establish override ownership')
        }] as ColourSchemeManager)
        Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json'], '', components), 200)
        List<Map<?, ?>> sections = (List<Map<?, ?>>) report.get('sections')
        Map<?, ?> style = sections.find { Map<?, ?> section -> section.get('kind') == 'spaceLookAndFeel' }
        List<Map<?, ?>> entries = (List<Map<?, ?>>) style.get('children')
        assert entries.find { Map<?, ?> item -> item.get('label') == 'Space theme' }.get('state') == 'absent'
        assert entries.find { Map<?, ?> item -> item.get('label') == 'Global theme' }.get('value') == 'fixture:site-theme'
        Map<?, ?> setting = entries.find { Map<?, ?> item -> item.get('label') == 'Colour scheme setting' }
        Map<?, ?> override = entries.find { Map<?, ?> item -> item.get('label') == 'Space colour scheme override' }
        if (custom) {
            assert setting.get('value') == 'custom'
            assert override.get('value') == 'Yes. This space stores colour values of its own.'
        } else {
            assert setting.get('state') == 'absent'
            assert override.get('state') == 'absent'
            assert override.get('value') == 'No. This space inherits the global colour scheme.'
        }
        assertFinished(read)
    }

    private static void sectionAcquisitionFailuresDoNotEraseStoredProperties(CustomEndpointDelegate endpoint, RestFixture fixture) {
        ReadOnly read = new ReadOnly(database(true, 'properties.sql'))
        Components components = services(read)
        List<Class<?>> failed = [SpaceService, ExtendedPluginSettingsFactory, PageTemplateManager, ThemeManager,
            SpaceLabelManager, ColourSchemeManager]
        for (Class<?> type : failed) {
            components.failures.put(type, new IllegalStateException('fixture unavailable: ' + type.simpleName))
        }
        Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json', values: 'true'],
            '', components), 200)
        List<?> diagnostics = (List<?>) report.get('diagnostics')
        for (Class<?> type : failed) {
            assert diagnostics.any { Object message -> message.toString().contains('fixture unavailable: ' + type.simpleName) }
        }
        List<Map<?, ?>> sections = (List<Map<?, ?>>) report.get('sections')
        Map<?, ?> properties = sections.find { Map<?, ?> section -> section.get('kind') == 'spaceProperties' }
        List<Map<?, ?>> entries = (List<Map<?, ?>>) properties.get('children')
        assert properties.get('notes').toString().contains('At least one store could not be read')
        assert propertyField(entries, 'view.mode', 'Value').get('value') == 'grid'
        assert propertyField(entries, 'item.count', 'Value').get('value') == 'longval = 3'
        Map<?, ?> appearance = sections.find { Map<?, ?> section -> section.get('kind') == 'spaceLookAndFeel' }
        assert ((List<Map<?, ?>>) appearance.get('children')).every { Map<?, ?> entry -> entry.get('state') == 'unreadable' }
        assertFinished(read)
    }

    private static void rejectedExportsDoNotResolveWriteServices(CustomEndpointDelegate endpoint, RestFixture fixture) {
        String longTitle = 'x' * 256
        String tooMany = (1..5001).collect { int index -> '"S' + Integer.toString(index) + '"' }.join(',')
        String minimal = '{"action":"minimal","spaceKey":"DOC","parentPageId":"42","keys":'
        String detail = '{"spaceKey":"DOC","title":"'
        Map<String, String> rejected = [
            '{"action":"minimal"}': 'No space was selected',
            '{"action":"minimal","spaceKey":"DOC","parentPageId":"42","parentTitle":"Another"}':
                'exactly one of the two',
            '{"action":"minimal","spaceKey":"DOC","parentPageId":"not an id"}': 'is not a number',
            ('{"action":"minimal","spaceKey":"DOC","parentTitle":"' + longTitle + '"}'): 'overview page title exceeds 255',
            (minimal + '[]}'): 'No space was selected for the minimal table',
            (minimal + '[' + tooMany + ']}'): 'More than 5000 spaces in one request',
            '{"spaceKey":"DOC"}': 'No page title was given',
            '{"title":"Snapshot"}': 'No space was selected',
            (detail + longTitle + '"}'): 'page title exceeds 255',
            (detail + 'Snapshot","parentTitle":"' + longTitle + '"}'): 'parent page title exceeds 255',
            '{"spaceKey":"DOC","title":"Export without sections"}': 'carries no section',
        ]
        for (Map.Entry<String, String> rejectedRequest : rejected.entrySet()) {
            Components unavailable = new Components()
            Map<?, ?> refusal = json(sendRequest(endpoint, fixture, 'POST', [:], rejectedRequest.key, unavailable), 400)
            assert refusal.get('error').toString().contains(rejectedRequest.value)
            assert refusal.get('written') == false && unavailable.requested.isEmpty()
        }

        ReadOnly read = new ReadOnly(database(true, 'minimal.sql'))
        Components missing = services(read)
        missing.values.put(PageService, [getIdPageLocator: { long id ->
            throw new AssertionError('An empty selection must not look up the write target')
        }] as PageService)
        missing.values.put(PageManager, [:] as PageManager)
        String none = '{"action":"minimal","spaceKey":"DOC","parentPageId":"42","keys":["GONE"]}'
        Map<?, ?> noSpaces = json(sendRequest(endpoint, fixture, 'POST', [:], none, missing), 404)
        assert noSpaces.get('stage') == 'minimal' && noSpaces.get('written') == false
        assert noSpaces.get('error').toString().contains('None of the selected spaces was found: GONE')
        assert !missing.requested.contains(TransactionTemplate)
        assertFinished(read)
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
