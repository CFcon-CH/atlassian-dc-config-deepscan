import com.atlassian.confluence.api.service.settings.ExtendedPluginSettings
import com.atlassian.confluence.api.service.settings.ExtendedPluginSettingsFactory
import com.atlassian.confluence.content.service.PageService
import com.atlassian.confluence.content.service.SpaceService
import com.atlassian.confluence.content.service.page.PageLocator
import com.atlassian.confluence.content.service.space.SpaceLocator
import com.atlassian.confluence.core.ContentEntityObject
import com.atlassian.confluence.core.DefaultSaveContext
import com.atlassian.confluence.core.SaveContext
import com.atlassian.confluence.impl.renderer.persistence.UserMacroStore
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
import com.atlassian.confluence.plugin.descriptor.ThemeModuleDescriptor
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
import com.atlassian.confluence.setup.settings.SettingsManager
import com.atlassian.confluence.setup.settings.Settings
import com.atlassian.confluence.spaces.Space
import com.atlassian.confluence.renderer.UserMacroConfig
import com.atlassian.confluence.renderer.UserMacroLibrary
import com.atlassian.confluence.themes.BaseColourScheme
import com.atlassian.confluence.themes.ColourSchemeManager
import com.atlassian.confluence.themes.ThemeManager
import com.atlassian.confluence.user.AuthenticatedUserThreadLocal
import com.atlassian.confluence.user.ConfluenceUser
import com.atlassian.plugin.Plugin
import com.atlassian.plugin.PluginAccessor
import com.atlassian.plugin.ModuleDescriptor
import com.atlassian.plugin.metadata.PluginMetadataManager
import com.atlassian.plugin.module.Element
import com.atlassian.plugin.module.ModuleFactory
import com.atlassian.sal.api.ApplicationProperties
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
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DatabaseMetaData
import java.sql.DriverManager
import java.sql.SQLException
import java.sql.Statement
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
        NO_CONNECTION('No database connection was available'),
        POOL_FAILURE('SQLException - fixture pool unavailable'),
        FACTORY_FAILURE('IllegalStateException - fixture factory unavailable')

        final String diagnostic

        InventoryFault(String diagnostic) { this.diagnostic = diagnostic }
    }

    static final class InventoryExecutor implements TransactionalExecutorFactory, TransactionalExecutor {
        final InventoryFault fault
        int acquisitions
        int executions

        InventoryExecutor(InventoryFault fault) { this.fault = fault }

        @Override TransactionalExecutor createReadOnly() {
            acquisitions++
            if (fault == InventoryFault.FACTORY_FAILURE) throw new IllegalStateException('fixture factory unavailable')
            return fault == InventoryFault.NO_EXECUTOR ? null : this
        }
        @Override <A> A execute(ConnectionCallback<A> callback) {
            executions++
            if (fault == InventoryFault.POOL_FAILURE) throw new SQLException('fixture pool unavailable')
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

    // Load only the compiled endpoint classes in isolation. The platform fixtures
    // still share their API types, but the endpoint cannot link this optional API.
    private static final class PlatformWithoutMacroMetadataSource extends ClassLoader {
        PlatformWithoutMacroMetadataSource(ClassLoader parent) { super(parent) }

        @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            // Default-package classes belong to the endpoint, not to its platform parent.
            if (!name.contains('.') || name == MacroMetadataSource.name) throw new ClassNotFoundException(name)
            return super.loadClass(name, resolve)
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
        spaceIdentitySurvivesMissingReadExecutor(endpoint, fixture)
        reportIdentityPreservesAuthoritativeValues(endpoint, fixture)
        exportIdentityUsesSettingsOnlyForMissingFields()
        unreadableSpaceSchemaPreservesIndependentIdentity(endpoint, fixture)
        estatePreservesReadableColumns(endpoint, fixture)
        estateDoesNotAttributeBlankNamespaces(endpoint, fixture)
        estateKeepsStoredColumnsAndJournalDiagnostics(endpoint, fixture, true)
        estateKeepsStoredColumnsAndJournalDiagnostics(endpoint, fixture, false)
        spaceHtmlDistinguishesJournalFromReportData(endpoint, fixture)
        expandedReportPreservesDepthInFormatLinks(endpoint, fixture)
        estateOmitsCappedColumnsRatherThanShowingZero(endpoint, fixture)
        estateKeepsOtherColumnsWhenStylesheetMigrationIsIncomplete(endpoint, fixture)
        postInventoryDoesNotEnterWritePath(endpoint, fixture)
        callbackSqlFailurePreservesCause()
        storedSpaceKeysDistinguishUnreadableAndEmpty()
        optionalPageEvidenceDoesNotInventLinks()
        postInventoryDistinguishesInfrastructureFailures(endpoint, fixture)
        poolFailurePreservesReportContracts(endpoint, fixture)
        poolFailureKeepsKnownSpaceDetailsUnreadable(endpoint, fixture)
        minimalReportDistinguishesAbsentAndUnmeasured(endpoint, fixture)
        minimalReportReturnsEmptyRowsForReadableEmptyEstate(endpoint, fixture)
        minimalReportOmitsMarkupOnlyDescription(endpoint, fixture)
        minimalReportDistinguishesPersonalLabelsFromSpaceCategories(endpoint, fixture)
        estateDoesNotCountTemplateLabelsAsSpaceCategories(endpoint, fixture)
        minimalReportOmitsDescriptionWhenAssociationIsAbsent(endpoint, fixture)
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
        minimalExportRefusesDisappearingOverview(endpoint, fixture)
        for (MinimalExport result : MinimalExport.values()) minimalExportSavesOnlyItsOverview(endpoint, fixture, result)
        minimalExportCreatesOrRejectsOverview(endpoint, fixture, true)
        minimalExportCreatesOrRejectsOverview(endpoint, fixture, false)
        minimalExportRefusesMissingSpaceOrFailedOverviewSave(endpoint, fixture)
        detailExportDoesNotFallBackToRootWhenParentFails(endpoint, fixture)
        for (FullExport result : FullExport.values()) fullExportRequiresReadbackAndCommit(endpoint, fixture, result)
        detailExportRefusesUnverifiedDestination(endpoint, fixture)
        detailExportReadsBackNewParentBeforeWritingChild(endpoint, fixture, true)
        detailExportReadsBackNewParentBeforeWritingChild(endpoint, fixture, false)
        rebuildRejectsWrongSpaceOrUnreadableChildren(endpoint, fixture)
        exportPersistenceReadback(endpoint, fixture)
        macroUsagePreservesPartialLowerBounds(endpoint, fixture)
        macroUsageSeparatesAppAndUserOwnership(endpoint, fixture, true)
        URL endpointClasses = endpoint.getClass().protectionDomain.codeSource.location
        try (URLClassLoader isolated = new URLClassLoader([endpointClasses] as URL[], new PlatformWithoutMacroMetadataSource(loader))) {
            Class<?> isolatedType = Class.forName('confluenceDCspaceConfig', true, isolated)
            assert isolatedType.classLoader == isolated
            CustomEndpointDelegate isolatedEndpoint = CustomEndpointDelegate.cast(isolatedType.getDeclaredConstructor().newInstance())
            isolatedEndpoint.run()
            macroUsageSeparatesAppAndUserOwnership(isolatedEndpoint, fixture, false)
        }
        macroUsageDistinguishesNoHitsFromAnIndexFailure(endpoint, fixture)
        permissionGrantsStayScopedAndAttributed(endpoint, fixture)
        storeCapGrantAndLimitGroups(endpoint, fixture)
        templatesAndLabelsDistinguishMissingFromEmpty(endpoint, fixture)
        incompleteCatalogueEntriesKeepTheirStoredIdentity(endpoint, fixture)
        templatesAndLabelsExposeCatalogueBoundaries(endpoint, fixture)
        macroCatalogueGapsPreserveOtherOwners(endpoint, fixture)
        macroPrerequisiteFailuresDoNotScan(endpoint, fixture)
        macroBudgetSkipsUnstartedNames()
        templatesStaySeparatedByOwnership(endpoint, fixture)
        lookAndFeelResolvesInstalledThemeDescriptors(endpoint, fixture)
        lookAndFeelPreservesKeysWithoutDescriptorCatalogue(endpoint, fixture)
        lookAndFeelReportsStoredOverrides(endpoint, fixture, 'custom', '{"colours":{"topbar":"#123456"}}')
        lookAndFeelReportsStoredOverrides(endpoint, fixture, 'global', null)
        lookAndFeelReportsStoredOverrides(endpoint, fixture, null, '{"colours":{"topbar":"#123456"}}')
        lookAndFeelReportsStoredOverrides(endpoint, fixture, 'global', 'null')
        lookAndFeelReportsStoredOverrides(endpoint, fixture, 'global', '{"colours":{"topbar":"#123456"}}')
        brokenSpaceThemeDoesNotHideSiteTheme(endpoint, fixture)
        lookAndFeelWithoutSpaceDoesNotCallColourService(endpoint, fixture)
        sectionAcquisitionFailuresDoNotEraseStoredProperties(endpoint, fixture)
        rejectedExportsDoNotResolveWriteServices(endpoint, fixture)
        unavailableExportServicesPreventWriting(endpoint, fixture)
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

        ReadOnly missingMinimal = new ReadOnly(database(false, 'minimal.sql'))
        Map<?, ?> noMinimal = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', report: 'minimal', format: 'json'],
            '', services(missingMinimal)), 404)
        assert noMinimal == [ok: false, error: 'No space with key DOC was found.']
        assertFinished(missingMinimal)

        ReadOnly present = new ReadOnly(database(true))
        RestFixture.Reply reply = sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json'], '', services(present))
        Map<?, ?> report = json(reply, 200)
        assert report.get('space') == [key: 'DOC', name: 'Documentation & Operations', id: '11', type: 'global']
        List<Map<?, ?>> sections = (List<Map<?, ?>>) report.get('sections')
        Map<?, ?> details = sections.find { Map<?, ?> section -> section.get('kind') == 'spaceDetails' }
        List<Map<?, ?>> fields = (List<Map<?, ?>>) details.get('children')
        assert fields.find { Map<?, ?> field -> field.get('label') == 'Created by' }.get('value') == 'fixture-editor (u1)'
        Map<?, ?> absentHome = fields.find { Map<?, ?> field -> field.get('label') == 'Home page id' }
        assert absentHome.get('state') == 'absent' && absentHome.get('value') == 'No home page is set for this space.'
        Map<?, ?> permissions = sections.find { Map<?, ?> section -> section.get('kind') == 'spacePermissions' }
        assert permissions.get('state') == 'unreadable'
        assert permissions.get('diagnostics').toString().contains('spacepermissions')
        assertFinished(present)

        ReadOnly withHome = new ReadOnly(database(true, 'space-homepage.sql'))
        Map<?, ?> configured = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json'], '', services(withHome)), 200)
        Map<?, ?> home = storeChildren(storeSection(configured, 'spaceDetails')).find {
            Map<?, ?> field -> field.get('label') == 'Home page id'
        }
        assert home.get('state') == 'read' && home.get('value') == '321'
        assertFinished(withHome)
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

    private static void reportIdentityPreservesAuthoritativeValues(CustomEndpointDelegate endpoint, RestFixture fixture) {
        String salUrl = 'https://confluence.example.invalid/wiki'
        for (String state : ['complete', 'missing-title', 'missing-address', 'sal-failed']) {
            ReadOnly read = new ReadOnly(database(true))
            Components components = services(read)
            if (state == 'sal-failed') {
                components.failures.put(ApplicationProperties, new IllegalStateException('SAL identity unavailable'))
                components.failures.put(SettingsManager, new IllegalStateException('global settings unavailable'))
            } else {
                components.values.put(ApplicationProperties, [
                    getBaseUrl: { -> state == 'missing-address' ? null : salUrl },
                    getDisplayName: { -> state == 'missing-title' ? null : 'SAL title' },
                    getVersion: { -> '10.2.15' }
                ] as ApplicationProperties)
            }
            Map<?, ?> result = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json'], '', components), 200)
            Map<?, ?> identity = (Map<?, ?>) result.get('instance')
            assert components.requested.count(SettingsManager) == (state == 'complete' ? 0 : 1)
            boolean hasAddress = state in ['complete', 'missing-title']
            assert identity.get('baseUrl') == (hasAddress ? salUrl : null)
            assert identity.get('title') == (state in ['complete', 'missing-address'] ? 'SAL title' : null)
            assert identity.get('confluenceVersion') == (state == 'sal-failed' ? null : '10.2.15')
            String diagnostics = result.get('diagnostics').toString()
            assert diagnostics.contains('SAL identity unavailable') == (state == 'sal-failed')
            assert diagnostics.contains('global settings unavailable') == (state == 'sal-failed')
            assert diagnostics.contains('no deep link could be built') == !hasAddress
            assertFinished(read)
        }
    }

    private static void exportIdentityUsesSettingsOnlyForMissingFields() {
        Method identity = Class.forName('Cw').getMethod('instanceIdentity')
        String salUrl = 'https://sal.example.invalid/wiki'
        String settingsUrl = 'https://settings.example.invalid/wiki'
        Settings settings = new Settings()
        settings.setBaseUrl(settingsUrl)
        settings.setSiteTitle('Settings title')
        for (String missing : ['', 'title', 'baseUrl']) {
            Components components = new Components()
            components.values.put(ApplicationProperties, [
                getBaseUrl: { -> missing == 'baseUrl' ? null : salUrl },
                getDisplayName: { -> missing == 'title' ? null : 'SAL title' },
                getVersion: { -> '10.2.15' }
            ] as ApplicationProperties)
            components.values.put(SettingsManager, [getGlobalSettings: { -> settings }] as SettingsManager)
            ComponentLocator.setComponentLocator(components)
            try {
                assert identity.invoke(null) == [
                    baseUrl: missing == 'baseUrl' ? settingsUrl : salUrl,
                    title: missing == 'title' ? 'Settings title' : 'SAL title',
                    confluenceVersion: '10.2.15'
                ]
                assert components.requested.count(SettingsManager) == (missing.isEmpty() ? 0 : 1)
            } finally {
                ComponentLocator.setComponentLocator(null)
            }
        }
    }

    private static void unreadableSpaceSchemaPreservesIndependentIdentity(CustomEndpointDelegate endpoint, RestFixture fixture) {
        try (Connection persisted = database(true)) {
            List<String> tables = new ArrayList<String>()
            DatabaseMetaData actualMetadata = persisted.metaData
            DatabaseMetaData metadata = (DatabaseMetaData) Proxy.newProxyInstance(DatabaseMetaData.class.classLoader,
                [DatabaseMetaData] as Class<?>[], { Object proxy, Method method, Object[] args ->
                    assert method.name == 'getColumns'
                    String table = args[2].toString()
                    tables.add(table)
                    if (table.equalsIgnoreCase('spaces')) throw new SQLException('database catalogue permission denied', '42501')
                    return method.invoke(actualMetadata, args)
                } as InvocationHandler)
            Connection guarded = (Connection) Proxy.newProxyInstance(Connection.class.classLoader,
                [Connection] as Class<?>[], { Object proxy, Method method, Object[] args ->
                    if (method.name == 'getMetaData') return metadata
                    if (method.name == 'prepareStatement') {
                        assert !args[0].toString().toLowerCase(Locale.ROOT).contains('from spaces'):
                            'Unchecked read attempted after catalogue failure'
                    }
                    return method.invoke(persisted, args)
                } as InvocationHandler)
            ReadOnly read = new ReadOnly(guarded)
            Components components = services(read)
            Space available = new Space('DOC')
            available.setName('Space directory identity')
            components.values.put(SpaceService, [getKeySpaceLocator: { String key ->
                assert key == 'DOC'
                return { -> available } as SpaceLocator
            }] as SpaceService)
            Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json'], '', components), 200)
            assert ((Map<?, ?>) report.get('space')).get('name') == 'Space directory identity'
            Map<?, ?> failed = catalogueSection(report, 'spaceDetails')
            assert failed.get('state') == 'unreadable'
            String error = failed.get('diagnostics').toString()
            assert error.contains('The database catalogue could not be read') && error.contains('database catalogue permission denied')
            assert error.contains('could not be verified, so nothing was read') && tables.first().equalsIgnoreCase('spaces')
            assertFinished(read)
        }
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

    private static void estateDoesNotAttributeBlankNamespaces(CustomEndpointDelegate endpoint, RestFixture fixture) {
        ReadOnly executor = new ReadOnly(database(true, 'estate.sql', 'minimal.sql', 'properties.sql',
            'space-blank-key.sql', 'estate-blank-namespaces.sql'))
        Components components = services(executor)
        List<String> journalReads = new ArrayList<String>()
        PluginSettings journal = [get: { String key ->
            journalReads.add(key)
            return null
        }, put: { String key, Object value -> throw new AssertionError('Estate read attempted to write the journal') }] as PluginSettings
        components.values.put(PluginSettingsFactory, [createGlobalSettings: { -> journal }] as PluginSettingsFactory)

        RestFixture.Reply reply = sendRequest(endpoint, fixture, 'GET', [:], '', components)
        assert reply.status() == 200
        String html = (String) reply.entity()
        int name = html.indexOf('<td class="col-name">No usable key</td>')
        assert name >= 0
        String unkeyed = html.substring(html.lastIndexOf('<tr', name), html.indexOf('</tr>', name))
        assert unkeyed.contains('<td class="col-key mono"><span class="state state-unreadable">unreadable</span>')
        assert !unkeyed.contains('data-key=') && !unkeyed.contains('bulk-pick')
        String tag = unkeyed.substring(0, unkeyed.indexOf('>'))
        assert !(tag =~ /data-flags="(?:[^"]* )?(?:css|app)(?: |")/)
        assert html.contains('<div class="summary-value">1</div><div class="summary-label">carrying app configuration</div>')
        assert html.contains('<div class="summary-value">1</div><div class="summary-label">with a custom stylesheet</div>')
        assert estateRow(html, 'DOC').contains('<td class="col-appconfig" data-sort="2">plugin settings, Bandana</td>')
        assert estateRow(html, 'DOC').contains('<td class="col-stylesheet num" data-sort="1"><span class="muted">yes</span>')
        assert journalReads == ['cfcon.cfgexport.confluence.ARCH', 'cfcon.cfgexport.confluence.DOC']
        assertFinished(executor)
    }

    private static void estateKeepsStoredColumnsAndJournalDiagnostics(CustomEndpointDelegate endpoint, RestFixture fixture,
                                                                     boolean corruptEntry) {
        ReadOnly executor = new ReadOnly(database(true, 'estate.sql', 'minimal.sql', 'properties.sql'))
        Components components = services(executor)
        List<String> journalReads = new ArrayList<String>()
        PluginSettings journal = [get: { String key ->
            journalReads.add(key)
            if (key == 'cfcon.cfgexport.confluence.ARCH') return corruptEntry ? 'unreadable stored text' : null
            assert key == 'cfcon.cfgexport.confluence.DOC'
            return '{"product":"confluence","key":"DOC","exportedAt":"2026-12-20T00:00:00Z",' +
                '"spaceKey":"DOC","title":"Saved snapshot","parentTitle":"Reports & Notes"}'
        }, put: { String ignored, Object value -> throw new AssertionError('Estate read attempted to write the journal') }] as PluginSettings
        components.values.put(PluginSettingsFactory, [createGlobalSettings: { -> journal }] as PluginSettingsFactory)
        RestFixture.Reply reply = sendRequest(endpoint, fixture, 'GET', [:], '', components)
        assert reply.status() == 200
        String html = (String) reply.entity()
        assert html.contains('id="estateTable"')
        assert html.contains('ARCH: the stored value is not valid JSON.') == corruptEntry
        assert !html.contains('<li></li>')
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

    private static void expandedReportPreservesDepthInFormatLinks(CustomEndpointDelegate endpoint, RestFixture fixture) {
        ReadOnly read = new ReadOnly(database(true))
        RestFixture.Reply reply = sendRequest(endpoint, fixture, 'GET', [space: 'DOC', depth: 'full'], '', services(read))
        assert reply.status() == 200 && reply.type().startsWith('text/html')
        String html = reply.entity().toString()
        assert html.contains('class="section-head" role="button" tabindex="0" aria-expanded="true"')
        assert html.contains('href="?space=DOC&amp;format=json&amp;depth=full"')
        assert html.contains('href="?space=DOC">Leave always-expanded mode</a>')
        assertFinished(read)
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

    private static void estateKeepsOtherColumnsWhenStylesheetMigrationIsIncomplete(CustomEndpointDelegate endpoint,
                                                                                 RestFixture fixture) {
        ReadOnly executor = new ReadOnly(database(true, 'estate.sql', 'minimal.sql', 'properties.sql',
            'estate-stylesheet-incomplete.sql'))
        RestFixture.Reply reply = sendRequest(endpoint, fixture, 'GET', [:], '', services(executor))
        assert reply.status() == 200
        String html = reply.entity().toString()
        assert html.contains('custom_stylesheet') && html.contains('css_content')
        for (String key : ['ARCH', 'DOC']) {
            String row = estateRow(html, key)
            assert row.contains('class="col-stylesheet num" data-sort="-1"><span class="state state-unreadable">')
            assert !row.substring(0, row.indexOf('>')).contains(' css')
        }
        String doc = estateRow(html, 'DOC')
        assert doc.contains('<td class="col-appconfig" data-sort="2">plugin settings, Bandana</td>')
        assert doc.contains('<td class="col-categories num" data-sort="2">2</td>')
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
        List<?> spaces = (List<?>) result.get('spaces')
        Map<String, String> unnamed = [key: 'NO-NAME', name: 'NO-NAME']
        assert spaces.size() == 3 && spaces.contains(unnamed)
        // H2 and production databases differ on the position of a null name.
        assert spaces.findAll { Object row -> row != unnamed } == [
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
            boolean noExecution = fault in [InventoryFault.NO_EXECUTOR, InventoryFault.FACTORY_FAILURE]
            assert executor.acquisitions == 1 && executor.executions == (noExecution ? 0 : 1)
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
        assert result.keySet() == (['ok', 'written', 'stage', 'error', 'executionMs'] as Set)
        assert result.get('error').toString().contains(reason)
        assert result.get('error').toString().contains('That is a failed read, not an instance without spaces.')
        assert !result.containsKey('spaces') && components.requested == [TransactionalExecutorFactory]
    }

    private static void callbackSqlFailurePreservesCause() {
        ReadOnly executor = new ReadOnly(database(true))
        SQLException failure = new SQLException('fixture callback SQL failure')
        Method withConnection = Class.forName('Db').getMethod('withConnection', Object, Closure)
        try {
            withConnection.invoke(null, executor, { Connection ignored -> throw failure })
            assert false: 'A failing callback must not be mistaken for an empty result'
        } catch (InvocationTargetException observed) {
            assert observed.cause.is(failure)
        }
        assertFinished(executor)
    }

    private static void poolFailurePreservesReportContracts(CustomEndpointDelegate endpoint, RestFixture fixture) {
        Components components = new Components()
        InventoryExecutor executor = new InventoryExecutor(InventoryFault.POOL_FAILURE)
        components.values.put(TransactionalExecutorFactory, executor)
        String reason = executor.fault.diagnostic

        RestFixture.Reply estate = sendRequest(endpoint, fixture, 'GET', [:], '', components)
        assert estate.status() == 200 && estate.type() == 'text/html; charset=UTF-8'
        assert estate.entity().toString().contains(reason)

        Map<?, ?> space = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json'], '', components), 404)
        assert space.keySet() == (['ok', 'error', 'diagnostics', 'executionMs'] as Set)
        assert space.get('ok') == false && space.get('diagnostics').toString().contains(reason)

        Map<String, String> query = [space: 'DOC', report: 'minimal', format: 'json']
        Map<?, ?> minimal = json(sendRequest(endpoint, fixture, 'GET', query, '', components), 500)
        assert minimal.keySet() == (['ok', 'error'] as Set)
        assert minimal.get('ok') == false && minimal.get('error').toString().contains(reason)

        components.values.put(PageManager, [:] as PageManager)
        components.values.put(PageService, [:] as PageService)
        components.values.put(SpaceService, [:] as SpaceService)
        String request = '{"action":"minimal","spaceKey":"DOC","parentPageId":"42","keys":["DOC"]}'
        Map<?, ?> export = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), 500)
        assert export.keySet() == (['ok', 'written', 'stage', 'error', 'executionMs'] as Set)
        assert export.get('ok') == false && export.get('written') == false && export.get('stage') == 'minimal'
        assert export.get('error').toString().contains(reason)
        assert !components.requested.contains(TransactionTemplate)
    }

    private static void poolFailureKeepsKnownSpaceDetailsUnreadable(CustomEndpointDelegate endpoint, RestFixture fixture) {
        Components components = new Components()
        components.values.put(TransactionalExecutorFactory, new InventoryExecutor(InventoryFault.POOL_FAILURE))
        Space available = new Space('DOC')
        available.setName('Space directory identity')
        components.values.put(SpaceService, [getKeySpaceLocator: { String key ->
            assert key == 'DOC'
            return { -> available } as SpaceLocator
        }] as SpaceService)

        Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json'], '', components), 200)
        assert ((Map<?, ?>) report.get('space')).get('name') == 'Space directory identity'
        Map<?, ?> details = catalogueSection(report, 'spaceDetails')
        assert details.get('state') == 'unreadable'
        assert details.get('diagnostics').toString().contains('The database connection failed before the space details were read.')
        assert report.get('diagnostics').toString().contains(InventoryFault.POOL_FAILURE.diagnostic)
    }

    private static void minimalReportDistinguishesAbsentAndUnmeasured(CustomEndpointDelegate endpoint, RestFixture fixture) {
        Map<String, String> query = [space: 'DOC', report: 'minimal', format: 'json']
        ReadOnly empty = new ReadOnly(database(false))
        Map<?, ?> missing = json(sendRequest(endpoint, fixture, 'GET', query, '', services(empty)), 404)
        assert missing.get('error') == 'No space with key DOC was found.'
        assertFinished(empty)

        ReadOnly withoutSpaceAdmins = new ReadOnly(database(true, 'estate.sql', 'minimal.sql', 'minimal-no-space-admins.sql'))
        Map<?, ?> scoped = json(sendRequest(endpoint, fixture, 'GET', query, '', services(withoutSpaceAdmins)), 200)
        Map<?, ?> scopedValues = (Map<?, ?>) scoped.get('minimal')
        // A global grant and a local view grant are not space administrators.
        assert scopedValues.get('admins') == [state: 'absent']
        assert scopedValues.get('category') == [value: ['docs', 'ops']]
        assertFinished(withoutSpaceAdmins)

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

    private static void minimalReportReturnsEmptyRowsForReadableEmptyEstate(CustomEndpointDelegate endpoint, RestFixture fixture) {
        ReadOnly read = new ReadOnly(database(false))
        Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [report: 'minimal', format: 'json'],
            '', services(read)), 200)
        assert report.get('ok') == true && report.get('report') == 'minimal'
        assert report.get('rows') == [] && !report.containsKey('space') && !report.containsKey('error')
        assertFinished(read)
    }

    private static void minimalReportOmitsMarkupOnlyDescription(CustomEndpointDelegate endpoint, RestFixture fixture) {
        ReadOnly read = new ReadOnly(database(true, 'minimal.sql', 'minimal-blank-description.sql'))
        Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', report: 'minimal', format: 'json'],
            '', services(read)), 200)
        assert report.get('space') == [key: 'DOC', name: 'Documentation & Operations']
        Map<?, ?> values = (Map<?, ?>) report.get('minimal')
        assert values.get('description') == [state: 'absent']
        assert values.get('category') == [value: ['docs', 'ops']]
        assertFinished(read)
    }

    private static void minimalReportDistinguishesPersonalLabelsFromSpaceCategories(CustomEndpointDelegate endpoint,
                                                                                     RestFixture fixture) {
        ReadOnly read = new ReadOnly(database(true, 'minimal.sql', 'minimal-no-category.sql'))
        Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', report: 'minimal', format: 'json'],
            '', services(read)), 200)
        assert report.get('space') == [key: 'DOC', name: 'Documentation & Operations']
        Map<?, ?> values = (Map<?, ?>) report.get('minimal')
        assert values.get('category') == [state: 'absent']
        assert values.get('description') == [value: 'Reference material']
        assertFinished(read)
    }

    private static void estateDoesNotCountTemplateLabelsAsSpaceCategories(CustomEndpointDelegate endpoint, RestFixture fixture) {
        ReadOnly read = new ReadOnly(database(true, 'estate.sql', 'minimal.sql', 'minimal-no-category.sql'))
        RestFixture.Reply reply = sendRequest(endpoint, fixture, 'GET', [:], '', services(read))
        assert reply.status() == 200 && reply.type() == 'text/html; charset=UTF-8'
        String row = estateRow((String) reply.entity(), 'DOC')
        assert row.contains('<td class="col-categories num" data-sort="0">0</td>')
        assert row.contains('<td class="col-stylesheet num" data-sort="1"><span class="muted">yes</span>')
        assertFinished(read)
    }

    private static void minimalReportOmitsDescriptionWhenAssociationIsAbsent(CustomEndpointDelegate endpoint,
                                                                                    RestFixture fixture) {
        ReadOnly read = new ReadOnly(database(true, 'estate.sql', 'minimal.sql'))
        Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'ARCH', report: 'minimal', format: 'json'],
            '', services(read)), 200)
        assert report.get('space') == [key: 'ARCH', name: 'Archived']
        Map<?, ?> values = (Map<?, ?>) report.get('minimal')
        assert values.get('description') == [state: 'absent']
        assert values.get('pages') == [value: '0']
        assertFinished(read)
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

        String validSearch = '{"action":"pages","spaceKey":"DOC","query":"Guide"}'
        Components noPageLookup = new Components()
        noPageLookup.values.put(SearchManager, [scan: { -> throw new AssertionError('No page lookup available') }] as SearchManager)
        Components noSearch = new Components()
        noSearch.values.put(PageService, [getTitleAndSpaceKeyPageLocator: { String space, String title ->
            throw new AssertionError('No index search available')
        }] as PageService)
        for (Map.Entry<String, Components> entry : ['PageService': noPageLookup, 'SearchManager': noSearch].entrySet()) {
            Map<?, ?> failure = json(sendRequest(endpoint, fixture, 'POST', [:], validSearch, entry.value), 500)
            assert failure.get('stage') == 'pages' && failure.get('written') == false
            assert failure.get('error').toString().contains('could not be resolved (' + entry.key + ')')
            assert !failure.containsKey('pages')
            assert entry.value.requested == [PageService, SearchManager]
        }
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
            // An index document without a stored content id cannot become a destination.
            hits.accept(Collections.<String, String[]>emptyMap())
            for (String id : indexedIds) {
                hits.accept([(idField): [id] as String[]])
            }
            return (long) indexedIds.size() + 1L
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
                assert propertyField(entries, 'item.reviewed', 'Value').get('value').toString()
                    .startsWith('dateval = 2026-03-01 12:30:00')
                assert propertyField(entries, 'item.empty', 'Stored in').get('value') == 'content properties'
                assert propertyField(entries, 'item.empty', 'Value').get('value') ==
                    'stored, but the value is empty or could not be rendered'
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
            if (key == 'fixture.property.4') return new Object() {
                // A plugin may return an object with a broken string representation instead of a string.
                String toString() { return null }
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
        Map<?, ?> nullText = propertyField(entries, 'fixture.property.4', 'Value')
        assert nullText.get('value').toString().endsWith(' = null')
        Map<?, ?> nullTextOrigin = propertyField(entries, 'fixture.property.4', 'Stored in')
        assert nullTextOrigin.get('value') == 'named by the plugin settings API, not located in a table'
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

    private static void minimalExportRefusesDisappearingOverview(CustomEndpointDelegate endpoint, RestFixture fixture) {
        ReadOnly read = new ReadOnly(database(true, 'minimal.sql'))
        RecordingTransaction transaction = new RecordingTransaction(read)
        Page overview = page(42L, 'DOC', 'Overview')
        overview.setVersion(3)
        overview.setBodyAsString('<p>Existing overview.</p>')
        List<Long> reads = new ArrayList<Long>()
        List<Page> writes = new ArrayList<Page>()
        Components components = services(read)
        components.values.put(TransactionTemplate, transaction)
        components.values.put(SpaceService, [:] as SpaceService)
        components.values.put(PageManager, [saveContentEntity: { Page updated, Object... args ->
            writes.add(updated)
            throw new AssertionError('A disappearing overview must not trigger a write')
        }] as PageManager)
        components.values.put(PageService, [getIdPageLocator: { long id ->
            assert transaction.active && id == 42L
            reads.add(id)
            int lookup = reads.size()
            return { -> lookup == 1 ? overview : null } as PageLocator
        }] as PageService)
        String request = '{"action":"minimal","spaceKey":"DOC","parentPageId":"42","keys":["DOC"]}'
        Map<?, ?> reply = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), 409)
        assert reply.get('stage') == 'minimal' && reply.get('written') == false
        assert reply.get('error').toString().contains('The overview page could not be read.')
        assert reads == [42L, 42L] && writes.isEmpty()
        assert overview.version == 3 && overview.bodyAsString == '<p>Existing overview.</p>'
        assert transaction.committed == 0 && transaction.rejected == 1
        assertFinished(read)
    }

    enum MinimalExport { NO_MACRO_INDEX, COMMIT_FAILED, MACRO_LOWER_BOUND, MACROS_MEASURED }

    private static void minimalExportSavesOnlyItsOverview(CustomEndpointDelegate endpoint, RestFixture fixture,
                                                          MinimalExport outcome) {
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
        transaction.failCommit = outcome == MinimalExport.COMMIT_FAILED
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
        boolean withIndex = outcome in [MinimalExport.MACRO_LOWER_BOUND, MinimalExport.MACROS_MEASURED]
        List<String> scanned = withIndex ? configureMacroUsage(components, outcome == MinimalExport.MACRO_LOWER_BOUND) : []
        if (outcome == MinimalExport.MACROS_MEASURED) {
            UserMacroStore emptyStore = [getAll: { -> Collections.<String, UserMacroConfig>emptyMap() }] as UserMacroStore
            components.values.put(UserMacroLibrary, new UserMacroLibrary(emptyStore, null, null))
        }
        String request = '{"action":"minimal","spaceKey":"DOC","parentPageId":"42","keys":["DOC","GONE"]}'
        Map<?, ?> answer = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), transaction.failCommit ? 500 : 200)
        if (transaction.failCommit) {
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
        if (withIndex) {
            assert scanned == ['healthy', 'missing']
            List<String> macroWarnings = ((List<?>) answer.get('warnings')).collect { Object entry -> entry.toString() }
                .findAll { String warning -> warning.startsWith('Macro usage ') }
            if (outcome == MinimalExport.MACRO_LOWER_BOUND) {
                assert macroWarnings.size() == 1 && macroWarnings.first().startsWith('Macro usage is a lower bound (*): ')
                assert macroWarnings.first().contains('1 macro name(s) whose scan failed')
            } else {
                assert macroWarnings.isEmpty()
            }
            return
        }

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

    private static void minimalExportRefusesMissingSpaceOrFailedOverviewSave(CustomEndpointDelegate endpoint,
                                                                             RestFixture fixture) {
        for (String outcome : ['missing', 'lookup-failed', 'save-failed']) {
            ReadOnly read = new ReadOnly(database(true, 'minimal.sql'))
            RecordingTransaction transaction = new RecordingTransaction(read)
            Components components = services(read)
            List<String> operations = new ArrayList<String>()
            Space space = new Space('DOC')
            components.values.put(TransactionTemplate, transaction)
            components.values.put(PageService, [getTitleAndSpaceKeyPageLocator: { String key, String title ->
                assert transaction.active && key == 'DOC' && title == 'Report index'
                operations.add('lookup overview')
                return { -> null as Page } as PageLocator
            }] as PageService)
            components.values.put(SpaceService, [getKeySpaceLocator: { String key ->
                assert transaction.active && key == 'DOC'
                operations.add('lookup space')
                return { ->
                    if (outcome == 'lookup-failed') throw new IllegalStateException('space directory unavailable')
                    return outcome == 'missing' ? null : space
                } as SpaceLocator
            }] as SpaceService)
            components.values.put(PageManager, [saveContentEntity: { ContentEntityObject entity, SaveContext context ->
                assert transaction.active && outcome == 'save-failed'
                assert entity instanceof Page && ((Page) entity).space.is(space) && entity.title == 'Report index'
                assert context.is(DefaultSaveContext.SUPPRESS_NOTIFICATIONS)
                operations.add('save overview')
                throw new com.atlassian.confluence.pages.exceptions.ExternalChangesException('overview revision changed')
            }] as PageManager)
            String request = '{"action":"minimal","spaceKey":"DOC","parentTitle":"Report index","keys":["DOC"]}'
            Map<?, ?> answer = json(sendRequest(endpoint, fixture, 'POST', [:], request, components),
                outcome == 'missing' ? 400 : 500)
            assert answer.get('written') == false && transaction.committed == 0 && transaction.rejected == 1
            String error = answer.get('error').toString()
            if (outcome == 'save-failed') {
                assert answer.get('stage') == 'parent'
                assert error.contains('could not be created in "DOC"') && error.contains('overview revision changed')
                assert operations == ['lookup overview', 'lookup space', 'save overview']
            } else {
                assert answer.get('stage') == 'minimal'
                assert error.contains(outcome == 'missing' ? 'There is no space with the key "DOC"' : 'space directory unavailable')
                assert operations == ['lookup overview', 'lookup space']
            }
            assertFinished(read)
        }
    }

    private static void detailExportDoesNotFallBackToRootWhenParentFails(CustomEndpointDelegate endpoint,
                                                                         RestFixture fixture) {
        for (boolean failLookup : [true, false]) {
            RecordingTransaction transaction = new RecordingTransaction(null)
            Components components = new Components()
            List<String> operations = new ArrayList<String>()
            Space space = new Space('DOC')
            components.values.put(TransactionTemplate, transaction)
            components.values.put(SpaceService, [getKeySpaceLocator: { String key ->
                assert transaction.active && key == 'DOC'
                return { -> space } as SpaceLocator
            }] as SpaceService)
            components.values.put(PageService, [getTitleAndSpaceKeyPageLocator: { String key, String title ->
                assert transaction.active && key == 'DOC' && title in ['Configuration detail', 'Report index']
                operations.add(title)
                return { ->
                    if (failLookup && title == 'Report index') throw new IllegalStateException('title index unavailable')
                    return null as Page
                } as PageLocator
            }] as PageService)
            components.values.put(PageManager, [saveContentEntity: { ContentEntityObject entity, SaveContext context ->
                assert transaction.active && !failLookup && entity.title == 'Report index'
                assert context.is(DefaultSaveContext.SUPPRESS_NOTIFICATIONS)
                operations.add('save index')
                throw new com.atlassian.confluence.pages.exceptions.ExternalChangesException('parent revision changed')
            }] as PageManager)
            String request = '{"spaceKey":"DOC","title":"Configuration detail","parentTitle":"Report index",' +
                '"sections":[{"kind":"details","label":"Details","children":[]}]}'
            Map<?, ?> answer = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), 500)
            assert answer.get('stage') == 'parent' && answer.get('written') == false
            assert answer.get('error').toString().contains(failLookup ? 'title index unavailable' : 'parent revision changed')
            assert operations == (failLookup ? ['Configuration detail', 'Report index'] :
                ['Configuration detail', 'Report index', 'save index'])
            assert transaction.committed == 0 && transaction.rejected == 1
            assert !components.requested.contains(PluginSettingsFactory)
        }
    }

    enum FullExport { COMMITTED, AUTHENTICATED, NO_READBACK, COMMIT_FAILED, LOG_WRITE_FAILED, NO_JOURNAL_KEY, NO_TRANSACTION }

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
        if (outcome != FullExport.NO_TRANSACTION) components.values.put(TransactionTemplate, transaction)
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
        if (outcome == FullExport.NO_JOURNAL_KEY) {
            // A destination key does not substitute for the report identity used by the journal.
            request = request.replace('"space":{"key":"DOC","name":"Docs"}', '"space":{"name":"Docs"}')
        }
        boolean committed = outcome in [FullExport.COMMITTED, FullExport.AUTHENTICATED,
            FullExport.LOG_WRITE_FAILED, FullExport.NO_JOURNAL_KEY]
        boolean authenticated = outcome == FullExport.AUTHENTICATED
        Map<?, ?> response
        if (authenticated) {
            ConfluenceUser actor = [getName: { -> 'fixture-admin' }] as ConfluenceUser
            try (AutoCloseable ignored = AuthenticatedUserThreadLocal.asUser(actor)) {
                response = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), 200)
            }
        } else {
            response = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), committed ? 200 : 500)
        }
        if (outcome == FullExport.NO_TRANSACTION) {
            assert response.get('written') == false && response.get('stage') == 'transaction'
            assert response.get('error').toString().contains('The SAL transaction component could not be resolved')
            assert !response.containsKey('pageId') && !response.containsKey('exportLog')
            assert components.requested.contains(TransactionTemplate) && !components.requested.contains(PluginSettingsFactory)
            assert saves.isEmpty() && titles.isEmpty() && journalCalls.isEmpty()
            return
        }
        assert saves.size() == 1 && titles == ['Snapshot', 'Snapshot']
        if (committed) {
            assert response.get('written') == true && response.get('action') == 'created'
            assert response.get('pageId') == '71' && response.get('pageVersion') == 1
            assert response.get('parentAction') == 'none' && response.get('parentPageId') == null
            assert ((Map<?, ?>) response.get('overview')).get('state') == 'skipped'
            assert transaction.committed == 1 && transaction.rejected == 0
            Map<?, ?> exportLog = (Map<?, ?>) response.get('exportLog')
            if (outcome == FullExport.COMMITTED || authenticated) {
                assert journalCalls == ['open', 'put', 'get'] && journal.size() == 1
                assert exportLog.get('state') == 'recorded'
                Map<?, ?> entry = (Map<?, ?>) exportLog.get('entry')
                assert entry.get('product') == 'confluence' && entry.get('key') == 'DOC'
                assert entry.get('pageId') == response.get('pageId') && entry.get('title') == 'Snapshot'
                Object actorName = authenticated ? 'fixture-admin' : null
                assert entry.get('by') == actorName
                String stored = journal.values().first().toString()
                assert ((Map<?, ?>) new JsonSlurper().parseText(stored)).get('by') == actorName
                if (!authenticated) existingFullExportCanMoveWithoutLosingItsHistory(endpoint, fixture, space, saves.first(), request)
            } else if (outcome == FullExport.NO_JOURNAL_KEY) {
                assert exportLog == [state: 'failed', reason: 'The export named no space key, so it was not logged.']
                assert !components.requested.contains(PluginSettingsFactory) && journalCalls.isEmpty() && journal.isEmpty()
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

    enum InvalidDestination {
        OTHER_SPACE_PARENT, MISSING_SPACE, UNREADABLE_SPACE, MISSING_PARENT, UNREADABLE_PARENT, OVERFLOW_PARENT,
        UNREADABLE_LOOKUP, MANUAL_PAGE, UNREADABLE_PAGE
    }

    private static void detailExportRefusesUnverifiedDestination(CustomEndpointDelegate endpoint, RestFixture fixture) {
        for (InvalidDestination failure : InvalidDestination.values()) {
            RecordingTransaction transaction = new RecordingTransaction(null)
            List<String> reads = new ArrayList<String>()
            Space space = new Space('DOC')
            Page manual = page(73L, 'DOC', 'Snapshot')
            manual.setBodyAsString('<p>Existing author text must survive.</p>')
            boolean byId = failure in [InvalidDestination.OTHER_SPACE_PARENT, InvalidDestination.MISSING_PARENT,
                InvalidDestination.UNREADABLE_PARENT]
            PageService pages = [getIdPageLocator: { long id ->
                assert transaction.active && byId && id == 74L
                reads.add('parent')
                return { ->
                    if (failure == InvalidDestination.UNREADABLE_PARENT) throw new IllegalStateException('parent read unavailable')
                    return failure == InvalidDestination.MISSING_PARENT ? null : page(74L, 'OTHER', 'Unrelated overview')
                } as PageLocator
            }, getTitleAndSpaceKeyPageLocator: { String key, String title ->
                assert transaction.active && key == 'DOC' && title == 'Snapshot'
                reads.add('detail')
                return { ->
                    if (failure == InvalidDestination.UNREADABLE_LOOKUP) throw new IllegalStateException('detail lookup unavailable')
                    return failure == InvalidDestination.UNREADABLE_PAGE ? new UnreadableDetailPage() : manual
                } as PageLocator
            }] as PageService
            SpaceService spaces = [getKeySpaceLocator: { String key ->
                assert transaction.active && key == 'DOC'
                reads.add('space')
                return { ->
                    if (failure == InvalidDestination.UNREADABLE_SPACE) throw new IllegalStateException('space read unavailable')
                    return failure == InvalidDestination.MISSING_SPACE ? null : space
                } as SpaceLocator
            }] as SpaceService
            PageManager noWrites = [saveContentEntity: { Object... ignored ->
                throw new AssertionError('An unverified destination must not be written')
            }] as PageManager
            Components components = new Components()
            components.values.put(PageService, pages)
            components.values.put(SpaceService, spaces)
            components.values.put(PageManager, noWrites)
            components.values.put(TransactionTemplate, transaction)
            String parent = failure == InvalidDestination.OVERFLOW_PARENT ? '"parentPageId":"9223372036854775808",' :
                byId ? '"parentPageId":"74",' : '"parentTitle":"New overview",'
            String request = '{"spaceKey":"DOC","title":"Snapshot",' + parent +
                '"space":{"key":"DOC"},"sections":[{"kind":"details","label":"Details","children":[]}]}'
            int status = failure in [InvalidDestination.OTHER_SPACE_PARENT, InvalidDestination.MISSING_PARENT,
                InvalidDestination.MISSING_SPACE, InvalidDestination.OVERFLOW_PARENT] ? 400 :
                failure in [InvalidDestination.UNREADABLE_PARENT, InvalidDestination.UNREADABLE_SPACE] ? 500 : 409
            Map<?, ?> refusal = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), status)
            assert refusal.get('ok') == false && refusal.get('written') == false
            assert !refusal.containsKey('exportLog') && !components.requested.contains(PluginSettingsFactory)
            assert transaction.committed == 0 && transaction.rejected == 1
            if (byId) {
                assert reads == ['space', 'parent'] && refusal.get('stage') == 'validate'
                String expected = failure == InvalidDestination.MISSING_PARENT ? 'There is no page with the ID 74' :
                    failure == InvalidDestination.UNREADABLE_PARENT ? 'parent read unavailable' : 'sits in space "OTHER", not in "DOC"'
                assert refusal.get('error').toString().contains(expected)
            } else if (failure == InvalidDestination.OVERFLOW_PARENT) {
                assert reads == ['space'] && refusal.get('stage') == 'validate'
                assert refusal.get('error') == 'The parent page ID "9223372036854775808" is not a number.'
            } else if (failure in [InvalidDestination.MISSING_SPACE, InvalidDestination.UNREADABLE_SPACE]) {
                assert reads == ['space'] && refusal.get('stage') == 'validate'
                String expected = failure == InvalidDestination.MISSING_SPACE ? 'There is no space with the key "DOC"' :
                    'space read unavailable'
                assert refusal.get('error').toString().contains(expected)
            } else {
                // The operator's typed parent must not even be looked up after a failed remark read.
                assert reads == ['space', 'detail'] && refusal.get('stage') == 'read'
                if (failure == InvalidDestination.UNREADABLE_PAGE) {
                    assert refusal.get('error').toString().contains('fixture detail body unavailable')
                } else if (failure == InvalidDestination.UNREADABLE_LOOKUP) {
                    assert refusal.get('error').toString().contains('detail lookup unavailable')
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
                if (transaction.committed == 0) assert previous.version == 1 && previous.bodyAsString == previousDetail
                else assert previous.version == 2 && ((Page) previous).parent.is(parent)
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

        String savedOverview = parent.bodyAsString
        operations.clear()
        Map<?, ?> rerun = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), 200)
        assert rerun.get('pageId') == '71' && rerun.get('pageVersion') == 3
        // Without a new parent instruction, refresh the report but leave its position and overview alone.
        assert rerun.get('parentMove') == 'not-requested' && rerun.containsKey('parentApplied') && rerun.get('parentApplied') == null
        assert operations == ['detail'] && existing.parent.is(parent) && transaction.committed == 2
        assert parent.bodyAsString == savedOverview

        List<Long> inspectionReads = new ArrayList<Long>()
        Components inspection = new Components()
        inspection.values.put(PageService, [getIdPageLocator: { long id ->
            assert !transaction.active && id == parent.id
            inspectionReads.add(id)
            return { -> parent } as PageLocator
        }] as PageService)
        String inspectRequest = '{"action":"exported","spaceKey":"DOC","parentPageId":"43"}'
        Map<?, ?> inspected = json(sendRequest(endpoint, fixture, 'POST', [:], inspectRequest, inspection), 200)
        assert inspected.get('parentTitle') == 'Report index' && inspected.get('minimalKeys') == []
        assert inspected.get('exports') == [[id: '71', space: 'DOC', title: 'Snapshot']]
        assert inspectionReads == [43L] && inspection.requested == [PageService]
        assert parent.bodyAsString == savedOverview && transaction.committed == 2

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

        components.values.remove(PageService)
        Map<?, ?> missingService = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), 500)
        assert missingService.get('written') == false && missingService.get('stage') == 'validate'
        assert missingService.get('error').toString().contains('could not be resolved (PageService)')
        components.failures.put(PageService, new IllegalStateException('fixture page service unavailable'))
        Map<?, ?> failedService = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), 500)
        assert failedService.get('written') == false && failedService.get('stage') == 'validate'
        assert failedService.get('error').toString().contains('fixture page service unavailable')
        assert transaction.rejected == 3

        components.failures.remove(PageService)
        Components missingManager = new Components()
        missingManager.values.put(PageService, pages)
        Map<?, ?> missing = json(sendRequest(endpoint, fixture, 'POST', [:], request, missingManager), 500)
        assert missing.get('written') == false && missing.get('stage') == 'validate'
        assert missing.get('error').toString().contains('could not be resolved (PageManager)')
        assert !missingManager.requested.contains(TransactionTemplate)

        components.values.put(PageService, [getIdPageLocator: { long id ->
            assert transaction.active && id == 53L
            return { -> null } as PageLocator
        }] as PageService)
        Map<?, ?> absent = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), 400)
        assert absent.get('written') == false && absent.get('stage') == 'validate'
        assert absent.get('error').toString().contains('There is no page with the ID 53')
        components.values.put(PageService, [getIdPageLocator: { long id ->
            assert transaction.active && id == 53L
            return { -> throw new IllegalStateException('fixture overview read failed') } as PageLocator
        }] as PageService)
        Map<?, ?> unreadable = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), 500)
        assert unreadable.get('written') == false && unreadable.get('stage') == 'validate'
        assert unreadable.get('error').toString().contains('fixture overview read failed')
        assert transaction.committed == 0 && transaction.rejected == 5
    }

    private static void macroUsagePreservesPartialLowerBounds(CustomEndpointDelegate endpoint, RestFixture fixture) {
        ReadOnly executor = new ReadOnly(database(true, 'minimal.sql'))
        Components components = services(executor)
        List<String> scanned = configureMacroUsage(components, true)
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

    private static List<String> configureMacroUsage(Components components, boolean partial) {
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
            if (name == 'missing') {
                if (partial) throw new IllegalStateException('Index unavailable for this name')
                return 0L
            }
            assert name == 'healthy'
            for (String key : ['DOC', ' DOC ', ' ', 'OTHER']) {
                hits.accept([(field): [key] as String[]])
            }
            return 4L
        }] as SearchManager
        components.values.put(SearchManager, search)
        return scanned
    }

    private static void macroUsageSeparatesAppAndUserOwnership(CustomEndpointDelegate endpoint, RestFixture fixture,
                                                              boolean descriptorApiAvailable) {
        ReadOnly executor = new ReadOnly(database(true, 'minimal.sql'))
        Components components = services(executor)
        ModuleDescriptor<?> namedModule = fixtureMacroDescriptor('descriptor-key', 'declared-macro')
        ModuleDescriptor<?> fallbackModule = fixtureMacroDescriptor('fallback-macro', null)
        ModuleDescriptor<?> keyOnly = fixtureMacroDescriptor('key-only-macro', null, false)
        ModuleDescriptor<?> unidentified = fixtureMacroDescriptor(' ', null, false)
        ModuleDescriptor<?> unrelated = [getKey: { -> 'unrelated-module' }] as ModuleDescriptor
        Plugin unnamed = [getKey: { -> 'fixture.catalog' }, getName: { -> ' ' },
            getModuleDescriptors: { -> [namedModule, fallbackModule, keyOnly, unidentified, unrelated] }] as Plugin
        components.values.put(PluginAccessor, [getPlugins: { -> [unnamed] }] as PluginAccessor)
        Set<MacroMetadata> catalog = [
            MacroMetadata.builder().setMacroName('shared-name').setPluginKey('fixture.catalog').build(),
            MacroMetadata.builder().setMacroName('foreign-only').setPluginKey('fixture.catalog').build(),
        ] as Set<MacroMetadata>
        components.values.put(MacroMetadataManager, [getAllMacroMetadata: { -> catalog }] as MacroMetadataManager)
        UserMacroConfig sharedName = new UserMacroConfig()
        sharedName.setName('shared-name')
        UserMacroConfig unnamedMacro = new UserMacroConfig()
        UserMacroConfig neverUsed = new UserMacroConfig()
        neverUsed.setName('never-used')
        components.values.put(UserMacroLibrary, new UserMacroLibrary(null, null, null) {
            @Override Map<String, UserMacroConfig> getMacros() {
                return ['shared-entry': sharedName, 'stored-name': unnamedMacro, 'unused-entry': neverUsed] as Map<String, UserMacroConfig>
            }
        })

        String field = SearchFieldMappings.SPACE_KEY.name
        List<String> scanned = new ArrayList<String>()
        components.values.put(SearchManager, [scan: { List<Index> indexes, SearchQuery query, Set<String> fields,
                                                       Consumer<Map<String, String[]>> hits ->
            assert indexes == [Index.CONTENT] && fields == ([field] as Set<String>)
            String name = ((MacroUsageQuery) query).macroName
            scanned.add(name)
            if (name == 'never-used') return 0L
            String key = name == 'foreign-only' ? 'OTHER' : 'DOC'
            hits.accept([(field): [key] as String[]])
            hits.accept([(field): [key] as String[]])
            return 2L
        }] as SearchManager)
        Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', report: 'minimal', format: 'json'],
            '', components), 200)
        assert ((Map<?, ?>) report.get('macroScan')).get('state') == 'measured':
            'Catalogue and user-macro search must still be measured without descriptor discovery'
        List<String> expectedNames = ['foreign-only', 'never-used', 'shared-name', 'stored-name']
        if (descriptorApiAvailable) expectedNames.addAll(['declared-macro', 'fallback-macro', 'key-only-macro'])
        assert scanned.sort() == expectedNames.sort()
        Map<?, ?> values = (Map<?, ?>) report.get('minimal')
        assert ((Map<?, ?>) values.get('apps')).get('value') == ['fixture.catalog']
        assert ((Map<?, ?>) values.get('appMacros')).get('value') == (descriptorApiAvailable ? '4' : '1')
        assert ((Map<?, ?>) values.get('userMacros')).get('value') == '2'
        assertFinished(executor)
    }

    private static void macroUsageDistinguishesNoHitsFromAnIndexFailure(CustomEndpointDelegate endpoint,
                                                                       RestFixture fixture) {
        Plugin primary = [getKey: { -> 'fixture.primary' }, getName: { -> 'Primary App' },
            getModuleDescriptors: { -> Collections.emptyList() }] as Plugin
        Plugin secondary = [getKey: { -> 'fixture.secondary' }, getName: { -> 'Secondary App' },
            getModuleDescriptors: { -> Collections.emptyList() }] as Plugin
        Set<MacroMetadata> catalog = [
            MacroMetadata.builder().setMacroName('shared').setPluginKey('fixture.primary').build(),
            MacroMetadata.builder().setMacroName('shared').setPluginKey('fixture.secondary').build(),
            MacroMetadata.builder().setMacroName('only-elsewhere').setPluginKey('fixture.primary').build(),
        ] as Set<MacroMetadata>
        String field = SearchFieldMappings.SPACE_KEY.name
        for (String outcome : ['deduplicated', 'absent', 'partial']) {
            ReadOnly read = new ReadOnly(database(true, 'minimal.sql'))
            Components components = services(read)
            components.values.put(PluginAccessor, [getPlugins: { -> [primary, secondary] }] as PluginAccessor)
            components.values.put(MacroMetadataManager, [getAllMacroMetadata: { -> catalog }] as MacroMetadataManager)
            components.values.put(UserMacroLibrary, new UserMacroLibrary(null, null, null) {
                @Override Map<String, UserMacroConfig> getMacros() { return Collections.emptyMap() }
            })
            List<String> scanned = new ArrayList<String>()
            components.values.put(SearchManager, [scan: { List<Index> indexes, SearchQuery query, Set<String> fields,
                                                           Consumer<Map<String, String[]>> hits ->
                assert indexes == [Index.CONTENT] && fields == ([field] as Set<String>)
                String name = ((MacroUsageQuery) query).macroName
                scanned.add(name)
                if (name == 'shared' && outcome == 'partial') throw new IllegalStateException('index shard unavailable')
                // A hit can lack the requested stored field and must not belong to any space.
                hits.accept(Collections.<String, String[]>emptyMap())
                String key = name == 'shared' && outcome == 'deduplicated' ? 'DOC' : 'OTHER'
                hits.accept([(field): [key] as String[]])
                return 2L
            }] as SearchManager)

            Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', report: 'minimal', format: 'json'],
                '', components), 200)
            assert scanned.sort() == ['only-elsewhere', 'shared']
            Map<?, ?> scan = (Map<?, ?>) report.get('macroScan')
            Map<?, ?> values = (Map<?, ?>) report.get('minimal')
            Map<?, ?> apps = (Map<?, ?>) values.get('apps')
            Map<?, ?> macros = (Map<?, ?>) values.get('appMacros')
            if (outcome == 'deduplicated') {
                assert scan.get('state') == 'measured'
                assert apps.get('value') == ['Primary App', 'Secondary App']
                assert macros.get('value') == '1'
            } else {
                boolean partial = outcome == 'partial'
                assert scan.get('state') == (partial ? 'partial' : 'measured')
                assert apps == [state: partial ? 'partial' : 'absent', value: '']
                assert macros.get('state') == (partial ? 'partial' : 'read') && macros.get('value') == '0'
                if (partial) assert macros.get('note').toString().contains('1 macro name(s) whose scan failed')
            }
            assertFinished(read)
        }
    }

    private static ModuleDescriptor<?> fixtureMacroDescriptor(String key, String declaredName, boolean metadataUnavailable = true) {
        return (ModuleDescriptor<?>) Proxy.newProxyInstance(SpaceConfigPlatformSuite.class.classLoader,
            [ModuleDescriptor, MacroMetadataSource] as Class<?>[], { Object proxy, Method method, Object[] args ->
                if (method.name == 'getKey') return key
                if (method.name == 'getMacroMetadata') {
                    if (declaredName == null) {
                        if (metadataUnavailable) throw new IllegalStateException('fixture descriptor metadata unavailable')
                        return null
                    }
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

    // Insert these members immediately before templatesStaySeparatedByOwnership.
    // Invoke from main (no additional imports):

    private static Map<?, ?> catalogueSection(Map<?, ?> report, String kind) {
        List<Map<?, ?>> sections = (List<Map<?, ?>>) report.get('sections')
        Map<?, ?> result = sections.find { Map<?, ?> section -> section.get('kind') == kind }
        assert result != null: kind
        return result
    }

    private static Components catalogueServices(ReadOnly read, Space space, List<PageTemplate> global,
                                                List<Label> categories, List<Space> labelReads) {
        Components components = services(read)
        components.values.put(SpaceService, [getKeySpaceLocator: { String key ->
            assert key == 'DOC'
            return { -> space } as SpaceLocator
        }] as SpaceService)
        components.values.put(PageTemplateManager, [getGlobalPageTemplates: { -> global }] as PageTemplateManager)
        components.values.put(SpaceLabelManager, [getLabelsOnSpace: { Space target ->
            labelReads.add(target)
            return categories
        }] as SpaceLabelManager)
        return components
    }

    private static void templatesAndLabelsDistinguishMissingFromEmpty(CustomEndpointDelegate endpoint, RestFixture fixture) {
        for (String sample : ['empty', 'null-collections', 'no-space-object']) {
            Space space = sample == 'empty' ? new Space('DOC') : null
            if (sample == 'null-collections') {
                space = new Space('DOC') {
                    @Override List<PageTemplate> getPageTemplates() { return null }
                }
            }
            List<PageTemplate> global = sample == 'null-collections' ? null : Collections.<PageTemplate>emptyList()
            List<Label> labels = sample == 'empty' ? Collections.<Label>emptyList() : null
            List<Space> labelReads = new ArrayList<Space>()
            ReadOnly read = new ReadOnly(database(true))
            Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json'], '',
                catalogueServices(read, space, global, labels, labelReads)), 200)
            assert ((Map<?, ?>) report.get('space')).get('key') == 'DOC'
            List<Map<?, ?>> groups = (List<Map<?, ?>>) catalogueSection(report, 'spaceTemplates').get('children')
            assert groups.collect { Map<?, ?> group -> group.get('label') } ==
                ['Templates of this space', 'Global templates available in this space']
            Map<?, ?> categories = catalogueSection(report, 'spaceCategories')
            assert groups.every { Map<?, ?> group -> !group.get('children') }
            assert !categories.get('children')
            assert labelReads == (space == null ? [] : [space])
            if (sample == 'empty') {
                assert groups.every { Map<?, ?> group -> group.get('state') == 'absent' }
                assert groups[1].get('value') == 'This instance has no global templates.'
                assert categories.get('state') == 'absent' && categories.get('value') == 'No category is set on this space.'
            } else {
                assert groups[0].get('state') == 'unreadable' && categories.get('state') == 'unreadable'
                if (sample == 'null-collections') {
                    assert groups[0].get('diagnostics').toString().contains('Space.getPageTemplates() did not return a collection')
                    assert groups[1].get('state') == 'unreadable'
                    assert groups[1].get('diagnostics').toString().contains('getGlobalPageTemplates() returned nothing at all')
                    assert categories.get('diagnostics').toString().contains('getLabelsOnSpace did not return a collection')
                } else {
                    assert groups[0].get('diagnostics').toString().contains('The Space object was not available')
                    assert groups[1].get('state') == 'absent'
                    assert categories.get('diagnostics').toString().contains('The Space object was not available')
                }
            }
            assertFinished(read)
        }
    }

    private static void incompleteCatalogueEntriesKeepTheirStoredIdentity(CustomEndpointDelegate endpoint, RestFixture fixture) {
        Space space = new Space('DOC')
        PageTemplate template = new PageTemplate()
        template.setId(733L)
        template.setDescription('Legacy template awaiting a title')
        Label label = new Label(' ', (Namespace) null)
        label.setId(734L)
        ReadOnly read = new ReadOnly(database(true))
        List<Space> labelReads = new ArrayList<Space>()
        Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json'], '',
            catalogueServices(read, space, [template], [label], labelReads)), 200)
        List<Map<?, ?>> groups = storeChildren(catalogueSection(report, 'spaceTemplates'))
        Map<?, ?> globalTemplate = storeChildren(groups[1]).first()
        assert globalTemplate.get('label') == 'Template without a name'
        assert globalTemplate.get('id') == '733' && globalTemplate.get('value') == 'Legacy template awaiting a title'
        Map<?, ?> category = storeChildren(catalogueSection(report, 'spaceCategories')).first()
        assert category.get('label') == 'Category without a name'
        assert category.get('id') == '734' && category.get('value') == null
        assert labelReads == [space]
        assertFinished(read)
    }

    private static void templatesAndLabelsExposeCatalogueBoundaries(CustomEndpointDelegate endpoint, RestFixture fixture) {
        for (int excess : [0, 1]) {
            Space space = new Space('DOC')
            PageTemplate local = new PageTemplate()
            local.setName('Local runbook')
            space.addPageTemplate(local)
            List<PageTemplate> global = new ArrayList<PageTemplate>()
            List<String> expectedTemplates = new ArrayList<String>()
            for (int i = 0; i < 500 + excess; i++) {
                PageTemplate template = new PageTemplate()
                // Defensive descending order: sorting would surface the omitted row first.
                String name = 'Runbook ' + Integer.toString(1500 - i)
                template.setId(1000L + i)
                template.setName(name)
                global.add(template)
                if (i < 500) expectedTemplates.add(name)
            }
            List<Label> labels = new ArrayList<Label>()
            List<String> expectedLabels = new ArrayList<String>()
            for (int i = 0; i < 200 + excess; i++) {
                String name = 'category-' + Integer.toString(1200 - i)
                Label label = new Label(name, Namespace.TEAM)
                label.setId(2000L + i)
                labels.add(label)
                if (i < 200) expectedLabels.add(name)
            }
            ReadOnly read = new ReadOnly(database(true))
            List<Space> labelReads = new ArrayList<Space>()
            Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json'], '',
                catalogueServices(read, space, global, labels, labelReads)), 200)
            List<Map<?, ?>> groups = (List<Map<?, ?>>) catalogueSection(report, 'spaceTemplates').get('children')
            Map<?, ?> categories = catalogueSection(report, 'spaceCategories')
            List<Map<?, ?>> globalRows = (List<Map<?, ?>>) groups[1].get('children')
            List<Map<?, ?>> categoryRows = (List<Map<?, ?>>) categories.get('children')
            assert labelReads == [space]
            assert groups[0].get('state') == 'read' && groups[0].get('value') == '1 template'
            assert globalRows.collect { Map<?, ?> row -> row.get('label') } == expectedTemplates
            assert categoryRows.collect { Map<?, ?> row -> row.get('label') } == expectedLabels
            assert globalRows.last().get('id') == '1499' && categoryRows.last().get('id') == '2199'
            assert categoryRows.last().get('value') == Namespace.TEAM.toString()
            String state = excess == 0 ? 'read' : 'truncated'
            assert groups[1].get('state') == state && categories.get('state') == state
            String templateNotes = groups[1].get('notes').toString()
            String labelNotes = categories.get('notes').toString()
            if (excess == 0) {
                assert !templateNotes.contains('first 500 templates') && !labelNotes.contains('first 200 categories')
            } else {
                assert templateNotes.contains('first 500 templates') && templateNotes.contains('order PageTemplateManager returned')
                assert labelNotes.contains('first 200 categories') && labelNotes.contains('order SpaceLabelManager returned')
                assert templateNotes.contains('Templates screen') && labelNotes.contains('Edit space labels screen')
            }
            assertFinished(read)
        }
    }

    private static SearchManager catalogueSearch(List<String> names) {
        String field = SearchFieldMappings.SPACE_KEY.name
        return [scan: { List<Index> indexes, SearchQuery query, Set<String> fields,
                        Consumer<Map<String, String[]>> hits ->
            assert indexes == [Index.CONTENT] && fields == ([field] as Set<String>)
            names.add(((MacroUsageQuery) query).macroName)
            hits.accept([(field): ['DOC'] as String[]])
            return 1L
        }] as SearchManager
    }

    private static void macroCatalogueGapsPreserveOtherOwners(CustomEndpointDelegate endpoint, RestFixture fixture) {
        for (String sample : ['no-list', 'catalogue-error', 'skipped-entry', 'missing-catalogue']) {
            ReadOnly read = new ReadOnly(database(true, 'minimal.sql'))
            Components components = services(read)
            Plugin descriptorOwner = [getKey: { -> 'fixture.descriptor' }, getName: { -> 'Descriptor App' },
                getModuleDescriptors: { -> [fixtureMacroDescriptor('module-key', 'descriptor-name')] }] as Plugin
            Plugin catalogueOwner = [getKey: { -> 'fixture.catalog' }, getName: { -> 'Catalogue App' },
                getModuleDescriptors: { -> throw new IllegalStateException('descriptor list unavailable') }] as Plugin
            components.values.put(PluginAccessor, [getPlugins: { -> [descriptorOwner, catalogueOwner] }] as PluginAccessor)
            Set<MacroMetadata> entries = new LinkedHashSet<MacroMetadata>()
            entries.add(new MacroMetadata(MacroMetadata.builder().setMacroName('unreadable').setPluginKey('fixture.catalog')) {
                @Override String getMacroName() { throw new IllegalStateException('stale macro metadata') }
            })
            entries.add(MacroMetadata.builder().setMacroName('catalogue-name').setPluginKey('fixture.catalog').build())
            entries.add(MacroMetadata.builder().setMacroName(' ').setPluginKey('fixture.catalog').build())
            entries.add(MacroMetadata.builder().setMacroName('unattributed').setPluginKey(' ').build())
            if (sample != 'missing-catalogue') {
                components.values.put(MacroMetadataManager, [getAllMacroMetadata: { ->
                    if (sample == 'catalogue-error') throw new IllegalStateException('catalogue service unavailable')
                    return sample == 'no-list' ? null : entries
                }] as MacroMetadataManager)
            }
            // Optional classification failing must not discard either contribution.
            if (sample == 'skipped-entry') {
                components.values.put(PluginMetadataManager, [isSystemProvided: { Plugin plugin ->
                    if (plugin.is(catalogueOwner)) throw new IllegalStateException('classification unavailable for app')
                    return false
                }] as PluginMetadataManager)
            } else {
                components.failures.put(PluginMetadataManager, new IllegalStateException('classification unavailable'))
            }
            components.values.put(UserMacroLibrary, new UserMacroLibrary(null, null, null) {
                @Override Map<String, UserMacroConfig> getMacros() {
                    if (sample == 'catalogue-error') throw new IllegalStateException('library unavailable')
                    UserMacroConfig config = new UserMacroConfig() {
                        @Override String getName() { throw new IllegalStateException('config name unavailable') }
                    }
                    return ['stored-user-name': config, 'retired-macro': null, ' ': null] as Map<String, UserMacroConfig>
                }
            })
            List<String> names = new ArrayList<String>()
            components.values.put(SearchManager, catalogueSearch(names))
            Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', report: 'minimal', format: 'json'],
                '', components), 200)
            Map<?, ?> scan = (Map<?, ?>) report.get('macroScan')
            Map<?, ?> values = (Map<?, ?>) report.get('minimal')
            Map<?, ?> app = (Map<?, ?>) values.get('apps')
            Map<?, ?> appCount = (Map<?, ?>) values.get('appMacros')
            Map<?, ?> userCount = (Map<?, ?>) values.get('userMacros')
            if (sample == 'skipped-entry') {
                assert names == ['descriptor-name', 'catalogue-name', 'stored-user-name', 'retired-macro']
                assert scan.get('state') == 'measured' && scan.get('note') == null
                assert app.get('value') == ['Catalogue App', 'Descriptor App']
                assert appCount.get('value') == '2' && userCount.get('value') == '2'
            } else {
                assert scan.get('state') == 'partial'
                assert app.get('state') == 'partial' && app.get('value') == ['Descriptor App']
                assert appCount.get('state') == 'partial' && appCount.get('value') == '1'
                String note = scan.get('note').toString()
                if (sample == 'no-list' || sample == 'missing-catalogue') {
                    assert names == ['descriptor-name', 'stored-user-name', 'retired-macro']
                    assert userCount.get('state') == 'partial' && userCount.get('value') == '2'
                    assert note == 'the macro catalogue gave no list'
                } else {
                    assert names == ['descriptor-name']
                    assert userCount.get('state') == 'partial' && userCount.get('value') == '0'
                    assert note.contains('the macro catalogue could not be read') && note.contains('catalogue service unavailable')
                    assert note.contains('the user macros could not be read') && note.contains('library unavailable')
                }
            }
            assertFinished(read)
        }
    }

    private static void macroPrerequisiteFailuresDoNotScan(CustomEndpointDelegate endpoint, RestFixture fixture) {
        for (Class<?> unavailable : [SearchManager, PluginAccessor]) {
            ReadOnly read = new ReadOnly(database(true, 'minimal.sql'))
            Components components = services(read)
            List<String> names = new ArrayList<String>()
            components.values.put(SearchManager, catalogueSearch(names))
            components.failures.put(unavailable, new IllegalStateException('fixture unavailable: ' + unavailable.simpleName))
            Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', report: 'minimal', format: 'json'],
                '', components), 200)
            Map<?, ?> scan = (Map<?, ?>) report.get('macroScan')
            Map<?, ?> values = (Map<?, ?>) report.get('minimal')
            String why = unavailable == SearchManager ? 'this Confluence offers no macro usage query' :
                'the installed apps could not be read'
            assert scan.get('state') == 'failed' && scan.get('note').toString().contains(why)
            assert scan.get('note').toString().contains('fixture unavailable: ' + unavailable.simpleName)
            for (String key : ['apps', 'appMacros', 'userMacros']) {
                Map<?, ?> entry = (Map<?, ?>) values.get(key)
                assert entry.get('state') == 'notMeasured' && entry.get('value') == null
            }
            assert names.isEmpty() && !components.requested.contains(UserMacroLibrary)
            assertFinished(read)
        }
    }

    private static void storedSpaceKeysDistinguishUnreadableAndEmpty() {
        // This retained reconciliation helper must not interpret an incomplete
        // catalogue as permission to mark every previously exported space gone.
        Method keys = Class.forName('MinimalScan').getMethod('existingKeys', Connection)
        try (Connection seeded = database(true, 'space-blank-key.sql')) {
            assert keys.invoke(null, seeded) == (['DOC'] as Set<String>)
        }
        try (Connection empty = database(false)) {
            assert keys.invoke(null, empty) == Collections.emptySet()
        }
        try (Connection unavailable = DriverManager.getConnection('jdbc:h2:mem:missing-space-catalogue;DATABASE_TO_LOWER=TRUE')) {
            assert keys.invoke(null, unavailable) == null
        }
        // A connection can close before prepareStatement acquires a handle.
        Connection expired = database(true)
        expired.close()
        Method query = Class.forName('Db').getMethod('query', Connection, String, List, List, Integer.TYPE)
        Map<?, ?> result = (Map<?, ?>) query.invoke(null, expired, 'SELECT spacekey FROM spaces', [], ['spacekey'], 10)
        assert ((List<?>) result.get('rows')).isEmpty() && result.get('truncated') == false
        assert result.get('failure').toString().startsWith('The statement failed:')
    }

    private static void optionalPageEvidenceDoesNotInventLinks() {
        Class<?> writer = Class.forName('Cw')
        Method browseUrl = writer.getMethod('pageUrl', String, String)
        String site = 'https://wiki.example.org/confluence/'
        assert browseUrl.invoke(null, site, ' 42 ') == 'https://wiki.example.org/confluence/pages/viewpage.action?pageId=42'
        assert browseUrl.invoke(null, site, (String) null) == null
        assert browseUrl.invoke(null, site, ' ') == null
        assert browseUrl.invoke(null, (String) null, '42') == null
        Method first = writer.getMethod('firstIndexValue', Map, String)
        assert first.invoke(null, (Map) null, 'spaceKey') == null
        assert first.invoke(null, [spaceKey: new String[0]], 'spaceKey') == null
        assert first.invoke(null, [spaceKey: ['DOC'] as String[]], 'spaceKey') == 'DOC'
    }

    private static void macroBudgetSkipsUnstartedNames() {
        // Use the real compiled scanner, not the route's fixed two-minute budget.
        Method scan = Class.forName('MinimalScan', true, SpaceConfigPlatformSuite.class.classLoader)
            .getMethod('macros', Long.TYPE)
        final long budget = 1L
        List<String> names = new ArrayList<String>()
        Components components = new Components()
        Plugin plugin = [getKey: { -> 'fixture.catalog' }, getName: { -> 'Catalogue App' },
            getModuleDescriptors: { -> Collections.emptyList() }] as Plugin
        components.values.put(PluginAccessor, [getPlugins: { -> [plugin] }] as PluginAccessor)
        Set<MacroMetadata> entries = [
            MacroMetadata.builder().setMacroName('onboarding').setPluginKey('fixture.catalog').build(),
            MacroMetadata.builder().setMacroName('release-notes').setPluginKey('fixture.catalog').build(),
        ] as Set<MacroMetadata>
        components.values.put(MacroMetadataManager, [getAllMacroMetadata: { ->
            // The scanner established its deadline before this callback. Cross a
            // known upper bound for that deadline, regardless of setup latency.
            long latestDeadline = System.currentTimeMillis() + budget
            long stop = System.nanoTime() + 2_000_000_000L
            while (System.currentTimeMillis() <= latestDeadline) {
                if (System.nanoTime() - stop >= 0L) throw new IllegalStateException('wall clock did not advance')
                Thread.onSpinWait()
            }
            return entries
        }] as MacroMetadataManager)
        components.values.put(UserMacroLibrary, new UserMacroLibrary(null, null, null) {
            @Override Map<String, UserMacroConfig> getMacros() { return Collections.<String, UserMacroConfig>emptyMap() }
        })
        components.values.put(SearchManager, catalogueSearch(names))
        ComponentLocator.setComponentLocator(components)
        try {
            Map<?, ?> expired = (Map<?, ?>) scan.invoke(null, budget)
            assert expired.get('state') == 'partial'
            assert expired.get('note') == '2 macro name(s) not scanned within the 0.001 s budget'
            assert expired.get('apps') == [:] && expired.get('appMacros') == [:] && expired.get('userMacros') == [:]
            assert names.isEmpty()
            Map<?, ?> unlimited = (Map<?, ?>) scan.invoke(null, 0L)
            assert names == ['onboarding', 'release-notes']
            assert unlimited.get('state') == 'measured' && unlimited.get('note') == null
            assert unlimited.get('apps') == [DOC: (['Catalogue App'] as Set<String>)]
            assert unlimited.get('appMacros') == [DOC: (['onboarding', 'release-notes'] as Set<String>)]
            assert unlimited.get('userMacros') == [:]
        } finally {
            ComponentLocator.setComponentLocator(null)
        }
    }

    private static void exportPersistenceReadback(CustomEndpointDelegate endpoint, RestFixture fixture) {
        String detailStorage = ''
        for (ExportPosition outcome : ExportPosition.values()) {
            String storage = detailPositionReadback(endpoint, fixture, outcome, detailStorage)
            if (outcome == ExportPosition.CONFIRMED) detailStorage = storage
        }
        for (OverviewPersistence outcome : OverviewPersistence.values()) {
            rebuildPersistenceReadback(endpoint, fixture, detailStorage, outcome)
        }
        for (MinimalPersistence outcome : MinimalPersistence.values()) {
            minimalPersistenceReadback(endpoint, fixture, outcome)
        }
    }

    private static final class UnreadableExportAncestors extends Page {
        @Override List<Page> getAncestors() { throw new IllegalStateException('ancestor association unavailable') }
    }

    private static final class UnreadableExportParent extends Page {
        @Override Page getParent() { throw new IllegalStateException('former parent association unavailable') }
    }

    private static final class ExportParentFixture extends Page {
        // Model the transient child association without Hibernate-backed Page.equals.
        @Override void addChild(Page child) {
            if (!getChildren().any { Page attached -> attached.is(child) }) getChildren().add(child)
        }
    }

    private enum ExportPosition {
        CONFIRMED, PARENT_WITHOUT_ANCESTORS, SPARSE_ANCESTORS, STAYED_AT_ROOT, MOVE_REFUSED,
        ANCESTORS_UNREADABLE, ANCESTORS_MISSING, PAGE_UNREADABLE, SAVE_REFUSED
    }

    private static String detailPositionReadback(CustomEndpointDelegate endpoint, RestFixture fixture,
                                                 ExportPosition outcome, String initialReport) {
        boolean parentWithoutAncestors = outcome == ExportPosition.PARENT_WITHOUT_ANCESTORS
        Page parent = new ExportParentFixture()
        parent.setId(210L)
        parent.setTitle('Configuration index')
        parent.setSpace(new Space('DOC'))
        parent.setBodyAsString('<p>Preserve the overview introduction.</p>')
        parent.setVersion(3)
        Page root = page(211L, 'DOC', 'Front page')
        if (parentWithoutAncestors) {
            // Feed an incomplete association at the PageService boundary, not a normal root page.
            parent.setAncestors(null)
        } else {
            parent.setParentPage(root)
            parent.setAncestors([root])
        }
        boolean update = !(outcome in [ExportPosition.CONFIRMED, ExportPosition.PARENT_WITHOUT_ANCESTORS,
            ExportPosition.SPARSE_ANCESTORS])
        assert !update || !initialReport.isEmpty()
        String statusText = update ? 'Updated configuration' : 'Initial configuration'
        Page report = outcome == ExportPosition.MOVE_REFUSED ? new UnreadableExportParent() : new Page()
        report.setId(212L)
        report.setSpace(parent.space)
        report.setTitle('Storage snapshot')
        report.setVersion(4)
        report.setBodyAsString(initialReport)
        List<Page> writes = new ArrayList<Page>()
        List<Page> overviewWrites = new ArrayList<Page>()
        List<String> calls = new ArrayList<String>()
        RecordingTransaction transaction = new RecordingTransaction(null)
        Components components = new Components()
        components.values.put(TransactionTemplate, transaction)
        components.values.put(SpaceService, [getKeySpaceLocator: { String key ->
            assert transaction.active && key == 'DOC'
            return { -> parent.space } as SpaceLocator
        }] as SpaceService)
        components.values.put(com.atlassian.sal.api.ApplicationProperties,
            [getBaseUrl: { -> 'https://confluence.example.invalid/wiki' },
             getDisplayName: { -> 'Documentation instance' }, getVersion: { -> '10.2.15' }] as com.atlassian.sal.api.ApplicationProperties)
        components.values.put(PageService, [getTitleAndSpaceKeyPageLocator: { String key, String title ->
            assert transaction.active && key == 'DOC'
            if (title == parent.title) {
                calls.add('typed parent lookup')
                return { -> parent } as PageLocator
            }
            assert title == report.title
            return { ->
                calls.add('report lookup')
                if (writes.isEmpty()) return update ? report : null
                if (outcome == ExportPosition.PAGE_UNREADABLE) throw new IllegalStateException('saved report lookup unavailable')
                return writes.first()
            } as PageLocator
        }, getIdPageLocator: { long id ->
            assert transaction.active && id == parent.id
            calls.add('overview by ID')
            return { -> overviewWrites.isEmpty() ? (Page) parent.clone() : (Page) overviewWrites.first().clone() } as PageLocator
        }] as PageService)
        components.values.put(PageManager, [saveContentEntity: { Object... arguments ->
            assert transaction.active && arguments.last().is(DefaultSaveContext.SUPPRESS_NOTIFICATIONS)
            Page submitted = (Page) arguments[0]
            if (submitted.id == parent.id) {
                assert arguments.length == 3 && !submitted.is(parent)
                Page original = (Page) arguments[1]
                assert original.id == parent.id && original.version == 3 && original.bodyAsString == parent.bodyAsString
                assert submitted.bodyAsString.contains(parent.bodyAsString) && submitted.bodyAsString.contains(report.title)
                Page persistedOverview = (Page) submitted.clone()
                persistedOverview.setVersion(4)
                overviewWrites.add(persistedOverview)
                calls.add('save overview')
                return
            }
            assert submitted.title == report.title && submitted.bodyAsString.contains(statusText)
            assert submitted.bodyAsString.contains('Documentation instance, Confluence 10.2.15')
            assert !submitted.bodyAsString.contains('Browser-supplied')
            calls.add('save report')
            if (update) {
                assert arguments.length == 3 && submitted.is(report)
                Page original = (Page) arguments[1]
                assert !original.is(submitted) && original.version == 4 && original.bodyAsString == initialReport
            } else {
                assert arguments.length == 2 && submitted.version == 1
                assert submitted.parent.is(parent)
                assert submitted.ancestors*.id == (parentWithoutAncestors ? [parent.id] : [root.id, parent.id])
                assert parent.children.size() == 1 && parent.children.first().is(submitted)
            }
            if (outcome == ExportPosition.SAVE_REFUSED) {
                throw new com.atlassian.confluence.pages.exceptions.ExternalChangesException('A newer draft must be reconciled')
            }
            Page persisted = outcome == ExportPosition.ANCESTORS_UNREADABLE ? new UnreadableExportAncestors() : new Page()
            persisted.setId(report.id)
            persisted.setTitle(submitted.title)
            persisted.setSpace(submitted.space)
            persisted.setBodyAsString(submitted.bodyAsString)
            // A subsequent revision before the re-read must win over the predicted save version.
            persisted.setVersion(outcome == ExportPosition.STAYED_AT_ROOT ? 6 : (update ? 5 : 1))
            if (!update) {
                persisted.setParentPage(parent)
                List<Page> storedChain = new ArrayList<Page>()
                if (!parentWithoutAncestors) storedChain.add(root)
                storedChain.add(parent)
                if (outcome == ExportPosition.SPARSE_ANCESTORS) storedChain.add(null)
                persisted.setAncestors(storedChain)
            } else if (outcome == ExportPosition.MOVE_REFUSED) {
                persisted.setParentPage(root)
                persisted.setAncestors([root])
            } else if (outcome == ExportPosition.ANCESTORS_MISSING) {
                persisted.setAncestors(null)
            } else {
                persisted.setAncestors(Collections.<Page>emptyList())
            }
            writes.add(persisted)
        }, movePageAsChild: { Page child, Page target ->
            assert transaction.active && child.is(report) && target.is(parent) && writes.size() == 1
            calls.add('move')
            if (outcome == ExportPosition.MOVE_REFUSED) throw new IllegalStateException('target hierarchy changed during move')
            // A normal return is not evidence of position: the separate reader supplies the stored chain.
        }] as PageManager)
        String request = '{"spaceKey":"DOC","title":"Storage snapshot","parentTitle":"Configuration index",' +
            '"instance":{"baseUrl":"https://browser.example.invalid","title":"Browser-supplied","confluenceVersion":"0"},' +
            '"space":{"key":"DOC","name":"Docs"},"sections":[{"kind":"details","label":"Details","children":[' +
            '{"kind":"field","label":"Status","value":"' + statusText + '","children":[]}]}]}'
        boolean refused = outcome == ExportPosition.SAVE_REFUSED || outcome == ExportPosition.PAGE_UNREADABLE
        int status = outcome == ExportPosition.SAVE_REFUSED ? 409 : (refused ? 500 : 200)
        Map<?, ?> response = json(sendRequest(endpoint, fixture, 'POST', [:], request, components), status)
        List<String> expected = ['report lookup', 'typed parent lookup', 'save report']
        if (outcome == ExportPosition.SAVE_REFUSED) {
            assert calls == expected && writes.isEmpty() && overviewWrites.isEmpty()
            assert response.get('error').toString().contains('unreconciled collaborative-editing changes')
        } else {
            if (update) expected.add('move')
            expected.add('report lookup')
            assert writes.size() == 1 && !writes.first().is(report)
            if (outcome == ExportPosition.PAGE_UNREADABLE) {
                assert calls == expected && overviewWrites.isEmpty()
                assert response.get('error').toString().contains('saved report lookup unavailable')
            }
        }
        if (refused) {
            assert response.get('stage') == 'write' && response.get('written') == false && !response.containsKey('exportLog')
            assert transaction.rejected == 1 && transaction.committed == 0
            return ''
        }
        assert calls == expected + ['overview by ID', 'save overview', 'overview by ID']
        assert response.get('written') == true && response.get('parentAction') == 'found'
        assert response.get('pageId') == '212' && response.get('pageVersion') == writes.first().version
        assert response.get('pageUrl') == 'https://confluence.example.invalid/wiki/pages/viewpage.action?pageId=212'
        assert response.get('parentPageId') == '210' && overviewWrites.size() == 1
        assert ((Map<?, ?>) response.get('overview')).get('state') == 'updated'
        assert transaction.committed == 1 && transaction.rejected == 0
        if (!update) {
            assert response.get('parentApplied') == 'true' && response.get('parentAppliedReason') == null
        } else {
            String reason = (String) response.get('parentAppliedReason')
            if (outcome in [ExportPosition.ANCESTORS_UNREADABLE, ExportPosition.ANCESTORS_MISSING]) {
                assert response.get('parentApplied') == 'unknown' && reason.contains('position could not be read back')
            } else {
                assert response.get('parentApplied') == 'false'
                if (outcome == ExportPosition.MOVE_REFUSED) {
                    assert reason.contains('under page 211') && reason.contains('target hierarchy changed during move')
                } else {
                    assert reason.contains('at the top level of the space') && !reason.contains('The move reported')
                }
            }
            assert ((List<?>) response.get('warnings')).contains(reason)
        }
        return writes.first().bodyAsString
    }

    private enum OverviewPersistence { CONFIRMED, ROW_MISSING_AFTER_WRITE, COLLABORATIVE_REFUSAL, SAVE_ERROR }

    private static void rebuildPersistenceReadback(CustomEndpointDelegate endpoint, RestFixture fixture,
                                                   String reportStorage, OverviewPersistence outcome) {
        assert !reportStorage.isEmpty()
        String intro = '<p>Keep the operator-maintained introduction.</p>'
        Page parent = page(220L, 'DOC', 'Rebuild target')
        parent.setVersion(7)
        parent.setBodyAsString(intro)
        Page detail = page(221L, 'DOC', 'Storage snapshot')
        detail.setBodyAsString(reportStorage)
        Page unreadable = new UnreadableDetailPage()
        unreadable.setId(222L)
        unreadable.setTitle('Unavailable snapshot')
        unreadable.setSpace(parent.space)
        parent.setChildren([detail, unreadable])
        List<Page> persisted = new ArrayList<Page>()
        List<String> calls = new ArrayList<String>()
        RecordingTransaction transaction = new RecordingTransaction(null)
        Components components = new Components()
        components.values.put(TransactionTemplate, transaction)
        components.values.put(PageService, [getIdPageLocator: { long id ->
            assert transaction.active && id == parent.id
            return { ->
                calls.add('read')
                return persisted.isEmpty() ? (Page) parent.clone() : (Page) persisted.first().clone()
            } as PageLocator
        }] as PageService)
        components.values.put(PageManager, [saveContentEntity: { ContentEntityObject updated, ContentEntityObject original, SaveContext context ->
            assert transaction.active && calls == ['read', 'read'] && context.is(DefaultSaveContext.SUPPRESS_NOTIFICATIONS)
            assert updated.id == original.id && updated.id == parent.id && !updated.is(original)
            assert original.version == 7 && original.bodyAsString == intro
            assert updated.bodyAsString.contains(intro) && updated.bodyAsString.contains(detail.title)
            assert !updated.bodyAsString.contains(unreadable.title)
            calls.add('save')
            if (outcome == OverviewPersistence.COLLABORATIVE_REFUSAL) {
                throw new com.atlassian.confluence.pages.exceptions.ExternalChangesException('Collaborative revision is newer')
            }
            if (outcome == OverviewPersistence.SAVE_ERROR) throw new IllegalStateException('overview storage unavailable')
            // A newer revision alone cannot confirm the row: model a concurrent revision with different content.
            Page version = (Page) ((Page) updated).clone()
            version.setVersion(8)
            if (outcome == OverviewPersistence.ROW_MISSING_AFTER_WRITE) version.setBodyAsString(intro + '<p>New operator note.</p>')
            persisted.add(version)
        }] as PageManager)
        Map<?, ?> response = json(sendRequest(endpoint, fixture, 'POST', [:],
            '{"action":"rebuild-overview","spaceKey":"DOC","parentPageId":"220"}', components), 200)
        assert response.get('complete') == false && response.get('children') == 2
        List<Map<?, ?>> pages = (List<Map<?, ?>>) response.get('pages')
        assert pages[0].get('pageId') == '221' && pages[1].get('pageId') == '222'
        assert pages[1].get('result') == 'unread' && pages[1].get('reason').toString().contains('fixture detail body unavailable')
        Map<?, ?> overview = (Map<?, ?>) response.get('overview')
        if (outcome == OverviewPersistence.CONFIRMED) {
            assert overview.get('state') == 'updated' && overview.get('pageVersion') == 8 && pages[0].get('result') == 'added'
            assert response.get('counts') == [added: 1, present: 0, skipped: 0, unread: 1, unconfirmed: 0]
        } else if (outcome == OverviewPersistence.COLLABORATIVE_REFUSAL) {
            assert overview.get('state') == 'failed' && overview.get('reason').toString().contains('Collaborative revision is newer')
            assert pages[0].get('result') == 'skipped' && persisted.isEmpty()
            assert response.get('counts') == [added: 0, present: 0, skipped: 1, unread: 1, unconfirmed: 0]
        } else {
            assert overview.get('state') == 'unknown' && pages[0].get('result') == 'unconfirmed'
            assert response.get('counts') == [added: 0, present: 0, skipped: 0, unread: 1, unconfirmed: 1]
            if (outcome == OverviewPersistence.SAVE_ERROR) {
                assert overview.get('reason').toString().contains('overview storage unavailable') && persisted.isEmpty()
            } else {
                assert overview.get('pageVersion') == 8 && persisted.first().bodyAsString.contains('New operator note.')
            }
        }
        assert calls == (outcome == OverviewPersistence.COLLABORATIVE_REFUSAL ? ['read', 'read', 'save'] : ['read', 'read', 'save', 'read'])
        assert transaction.committed == 1 && transaction.rejected == 0 && parent.bodyAsString == intro
    }

    private enum MinimalPersistence { CONFIRMED, ROW_MISSING_AFTER_WRITE, COLLABORATIVE_REFUSAL }

    private static void minimalPersistenceReadback(CustomEndpointDelegate endpoint, RestFixture fixture, MinimalPersistence outcome) {
        String intro = '<p>Keep the manually maintained summary.</p>'
        Page parent = page(230L, 'DOC', 'Space summary index')
        parent.setBodyAsString(intro)
        parent.setVersion(5)
        ReadOnly read = new ReadOnly(database(true, 'minimal.sql'))
        RecordingTransaction transaction = new RecordingTransaction(read)
        Components components = services(read)
        List<Page> persisted = new ArrayList<Page>()
        List<String> calls = new ArrayList<String>()
        components.values.put(TransactionTemplate, transaction)
        components.values.put(SpaceService, [getKeySpaceLocator: { String key ->
            throw new AssertionError('Minimal export to an existing overview must not resolve a new space')
        }] as SpaceService)
        components.values.put(PageService, [getIdPageLocator: { long id ->
            assert transaction.active && id == parent.id
            calls.add('read')
            return { -> persisted.isEmpty() ? (Page) parent.clone() : (Page) persisted.first().clone() } as PageLocator
        }] as PageService)
        components.values.put(PageManager, [saveContentEntity: { ContentEntityObject updated, ContentEntityObject original, SaveContext context ->
            assert transaction.active && calls == ['read', 'read'] && context.is(DefaultSaveContext.SUPPRESS_NOTIFICATIONS)
            assert original.id == updated.id && original.id == parent.id && original.version == 5 && original.bodyAsString == intro
            assert updated.bodyAsString.contains(intro) && updated.bodyAsString.contains('Documentation &amp; Operations')
            calls.add('save')
            if (outcome == MinimalPersistence.COLLABORATIVE_REFUSAL) {
                throw new com.atlassian.confluence.pages.exceptions.ExternalChangesException('Summary has unreconciled changes')
            }
            Page version = (Page) ((Page) updated).clone()
            version.setVersion(6)
            if (outcome == MinimalPersistence.ROW_MISSING_AFTER_WRITE) version.setBodyAsString(intro + '<p>Concurrent summary edit.</p>')
            persisted.add(version)
        }] as PageManager)
        boolean refused = outcome == MinimalPersistence.COLLABORATIVE_REFUSAL
        Map<?, ?> response = json(sendRequest(endpoint, fixture, 'POST', [:],
            '{"action":"minimal","spaceKey":"DOC","parentPageId":"230","keys":["DOC"]}', components), refused ? 409 : 200)
        assertFinished(read)
        if (refused) {
            assert response.get('stage') == 'minimal' && response.get('written') == false
            assert response.get('error').toString().contains('Summary has unreconciled changes')
            assert transaction.rejected == 1 && transaction.committed == 0
            assert persisted.isEmpty() && parent.bodyAsString == intro && calls == ['read', 'read', 'save']
        } else {
            assert transaction.committed == 1 && transaction.rejected == 0 && calls == ['read', 'read', 'save', 'read']
            assert persisted.size() == 1 && !persisted.first().is(parent)
            Map<?, ?> table = (Map<?, ?>) response.get('table')
            assert response.get('keys') == ['DOC'] && response.get('rows') == 1
            if (outcome == MinimalPersistence.CONFIRMED) {
                assert table.get('state') == 'updated' && table.get('pageVersion') == 6 && response.get('written') == true
            } else {
                assert table.get('state') == 'unknown' && response.get('written') == false
                assert table.get('reason').toString().contains('could not be confirmed after the write for DOC')
            }
        }
    }

    // Insert inside SpaceConfigPlatformSuite. In main, call storeCapGrantAndLimitGroups(endpoint, fixture).
    private static void storeCapGrantAndLimitGroups(CustomEndpointDelegate endpoint, RestFixture fixture) {
        storePropertyCapsAreIndependent(endpoint, fixture)
        storePropertyEmptyIsMeasured(endpoint, fixture)
        storePropertyQueryGapsPreserveReadableRows(endpoint, fixture)
        storeGrantCapKeepsScopedOrderedPrefix(endpoint, fixture)
        storeGrantQueryGapIsNotAbsence(endpoint, fixture)
        storeEstateNamespaceCapsOmitOnlyAppConfig(endpoint, fixture)
        storeEstateNamespacesUseSpaceSuffixNotPrefix(endpoint, fixture)
        storeEstateQueryGapsOmitOnlyFailedColumns(endpoint, fixture)
        storeEstateCoreGapsAreNotEmptyEstates(endpoint, fixture)
        emptyEstateIsNotAFailedRead(endpoint, fixture)
        minimalReportKeepsIndependentDescriptionAndPageEvidence(endpoint, fixture)
        minimalReportKeepsFactsAfterDescriptionStatementFails(endpoint, fixture)
        storeSpaceShapeGapDoesNotMeanMissing(endpoint, fixture)
        storeMinimalGrantsUseBestAvailableNames(endpoint, fixture)
        storeMinimalSideCapKeepsOtherFacts(endpoint, fixture)
        storeInventoryAndMinimalUseDifferentCapSemantics(endpoint, fixture)
        storeApiListCapsPreserveManagerOrder(endpoint, fixture)
    }

    private static Map<?, ?> storeSection(Map<?, ?> report, String kind) {
        return ((List<Map<?, ?>>) report.get('sections')).find { Map<?, ?> section -> section.get('kind') == kind }
    }

    private static List<Map<?, ?>> storeChildren(Map<?, ?> node) {
        return (List<Map<?, ?>>) node.get('children')
    }

    private static void storeInstallSettings(Components components, boolean fail) {
        ExtendedPluginSettings empty = [getKeys: { -> Collections.emptySet() }] as ExtendedPluginSettings
        components.values.put(ExtendedPluginSettingsFactory, [createSettingsForKey: { String key ->
            assert key == 'DOC'
            if (fail) throw new IllegalStateException('fixture settings API unavailable')
            return empty
        }] as ExtendedPluginSettingsFactory)
    }

    private static void storePropertyCapsAreIndependent(CustomEndpointDelegate endpoint, RestFixture fixture) {
        Map<String, String> sources = [plugin: 'plugin settings', bandana: 'Bandana', content: 'content properties']
        Map<String, String> query = [space: 'DOC', format: 'json', values: 'true']
        for (String source : sources.keySet()) {
            ReadOnly read = new ReadOnly(database(true, 'properties.sql', 'store-property-' + source + '-cap.sql'))
            Components components = services(read)
            storeInstallSettings(components, false)
            Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', query, '', components), 200)
            Map<?, ?> props = storeSection(report, 'spaceProperties')
            assert props.get('state') == 'truncated'
            assert props.get('notes').toString().contains('Only the first 1000 properties per store')
            List<Map<?, ?>> rows = storeChildren(props)
            String prefix = 'bulk.' + source + '.'
            List<String> labels = rows.collect { Map<?, ?> item -> item.get('label').toString() }
                .findAll { String label -> label.startsWith(prefix) }
            assert labels.size() == 1000
            assert labels.first() == prefix + '0001' && labels.last() == prefix + '1000'
            assert !labels.contains(prefix + '1001')
            assert propertyField(rows, prefix + '0001', 'Stored in').get('value') == sources.get(source)
            // Each cap leaves rows from the other tables visible.
            if (source != 'bandana') {
                assert propertyField(rows, 'layout.name', 'Stored in').get('value') == 'Bandana'
            }
            if (source != 'content') {
                assert propertyField(rows, 'item.count', 'Value').get('value') == 'longval = 3'
            } else {
                assert propertyField(rows, prefix + '1000', 'Value').get('value') == 'longval = 1000'
                assert propertyField(rows, 'view.mode', 'Value').get('value') == 'grid'
            }
            assertFinished(read)
        }
    }

    private static void storePropertyEmptyIsMeasured(CustomEndpointDelegate endpoint, RestFixture fixture) {
        for (boolean apiFails : [false, true]) {
            ReadOnly read = new ReadOnly(database(true, 'properties.sql', 'store-property-empty.sql'))
            Components components = services(read)
            storeInstallSettings(components, apiFails)
            Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json'], '', components), 200)
            Map<?, ?> props = storeSection(report, 'spaceProperties')
            assert !props.get('children')
            if (apiFails) {
                assert props.get('state') == 'unreadable'
                String diagnostics = props.get('diagnostics').toString()
                assert diagnostics.contains('Plugin settings API:') && diagnostics.contains('fixture settings API unavailable')
                assert diagnostics.contains('cannot be reported as having none')
            } else {
                assert props.get('state') == 'absent'
                assert props.get('value').toString().contains('All three were read successfully')
            }
            assertFinished(read)
        }
    }

    private static void storePropertyQueryGapsPreserveReadableRows(CustomEndpointDelegate endpoint, RestFixture fixture) {
        for (boolean values : [false, true]) {
            ReadOnly read = new ReadOnly(database(true, 'properties.sql', 'store-property-query-gaps.sql'))
            Components components = services(read)
            storeInstallSettings(components, false)
            Map<String, String> query = [space: 'DOC', format: 'json', values: String.valueOf(values)]
            Map<?, ?> props = storeSection(json(sendRequest(endpoint, fixture, 'GET', query, '', components), 200), 'spaceProperties')
            String diagnostics = props.get('diagnostics').toString()
            List<Map<?, ?>> rows = storeChildren(props)
            assert diagnostics.contains('Bandana: The statement failed:')
            assert diagnostics.contains('Content properties: The statement failed:')
            assert props.get('notes').toString().contains('not everything this space carries')
            assert propertyField(rows, 'view.mode', 'Stored in').get('value') == 'plugin settings'
            assert rows.every { Map<?, ?> row -> row.get('label') != 'item.count' && row.get('label') != 'legacy.string' }
            Map<?, ?> value = propertyField(rows, 'view.mode', 'Value')
            if (values) {
                assert value.get('value') == 'grid'
            } else {
                assert value.get('state') == 'redacted'
            }
            assertFinished(read)
        }
    }

    private static void storeGrantCapKeepsScopedOrderedPrefix(CustomEndpointDelegate endpoint, RestFixture fixture) {
        ReadOnly read = new ReadOnly(database(true, 'permissions-schema.sql', 'store-permission-cap.sql'))
        Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json'], '', services(read)), 200)
        Map<?, ?> permissions = storeSection(report, 'spacePermissions')
        assert permissions.get('state') == 'truncated'
        String notes = permissions.get('notes').toString()
        assert notes.contains('Only the first 2000 grants')
        assert notes.contains('permission type, then group name, then user name, then grant id')
        assert notes.contains('Permissions screen')
        List<Map<?, ?>> groups = storeChildren(permissions)
        assert groups.collect { Map<?, ?> row -> row.get('label') } == ['VIEWSPACE', 'Change history']
        List<Map<?, ?>> grants = storeChildren(groups.first())
        assert grants.collect { Map<?, ?> grant -> grant.get('id') } == (1..2000).collect { int id -> String.valueOf(id) }
        assert grants.first().get('label') == 'Group: fixture-readers'
        assert storeChildren(grants.first()).find { Map<?, ?> row -> row.get('label') == 'Granted by' }
            .get('value') == 'fixture-editor (u1)'
        assertFinished(read)
    }

    private static void storeGrantQueryGapIsNotAbsence(CustomEndpointDelegate endpoint, RestFixture fixture) {
        ReadOnly read = new ReadOnly(database(true, 'permissions-schema.sql', 'permissions.sql', 'store-permission-query-gap.sql'))
        Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json'], '', services(read)), 200)
        Map<?, ?> permissions = storeSection(report, 'spacePermissions')
        assert permissions.get('state') == 'unreadable'
        assert !permissions.get('children')
        assert permissions.get('diagnostics').toString().contains('The statement failed:')
        assert storeSection(report, 'spaceDetails').get('state') == 'read'
        assertFinished(read)
    }

    private static void storeEstateNamespaceCapsOmitOnlyAppConfig(CustomEndpointDelegate endpoint, RestFixture fixture) {
        for (String source : ['', 'plugin', 'bandana']) {
            List<String> sql = ['estate.sql', 'minimal.sql', 'properties.sql']
            if (source) sql.add('store-estate-' + source + '-cap.sql')
            ReadOnly read = new ReadOnly(database(true, sql.toArray(new String[0])))
            RestFixture.Reply reply = sendRequest(endpoint, fixture, 'GET', [:], '', services(read))
            assert reply.status() == 200
            String html = reply.entity().toString()
            String doc = estateRow(html, 'DOC')
            assert doc.contains('<td class="col-categories num" data-sort="2">2</td>')
            assert doc.contains('<td class="col-stylesheet num" data-sort="1">')
            if (source) {
                String store = source == 'plugin' ? 'Plugin settings' : 'Bandana'
                assert html.contains(store + ': more than 5000 namespaces are stored')
                for (String key : ['DOC', 'ARCH']) {
                    assert estateRow(html, key).find(/<td class="col-appconfig"[^>]*><span class="state state-unreadable">/)
                }
                assert !doc.contains('plugin settings, Bandana</td>')
            } else {
                assert doc.contains('<td class="col-appconfig" data-sort="2">plugin settings, Bandana</td>')
                assert !html.contains('namespaces are stored, which is past')
            }
            assertFinished(read)
        }
    }

    private static void storeEstateNamespacesUseSpaceSuffixNotPrefix(CustomEndpointDelegate endpoint, RestFixture fixture) {
        ReadOnly read = new ReadOnly(database(true, 'estate.sql', 'minimal.sql', 'store-estate-namespaces.sql'))
        RestFixture.Reply reply = sendRequest(endpoint, fixture, 'GET', [:], '', services(read))
        assert reply.status() == 200
        String html = (String) reply.entity()
        assert estateRow(html, 'ARCH').contains('<td class="col-appconfig" data-sort="0">')
        assert estateRow(html, 'DOC').contains('<td class="col-appconfig" data-sort="2">plugin settings, Bandana</td>')
        assertFinished(read)
    }

    private static void storeEstateQueryGapsOmitOnlyFailedColumns(CustomEndpointDelegate endpoint, RestFixture fixture) {
        ReadOnly read = new ReadOnly(database(true, 'estate.sql', 'minimal.sql', 'properties.sql', 'store-estate-query-gaps.sql'))
        RestFixture.Reply reply = sendRequest(endpoint, fixture, 'GET', [:], '', services(read))
        assert reply.status() == 200
        String html = reply.entity().toString()
        String doc = estateRow(html, 'DOC')
        assert doc.contains('<td class="col-grants num" data-sort="1">1</td>')
        for (String column : ['categories', 'stylesheet']) {
            assert doc.contains('class="col-' + column + ' num" data-sort="-1"><span class="state state-unreadable">')
        }
        assert doc.find(/<td class="col-appconfig"[^>]*><span class="state state-unreadable">/)
        assert html.contains('Plugin settings: The statement failed:')
        assert !html.contains('The estate could not be read.')
        assertFinished(read)
    }

    private static void storeEstateCoreGapsAreNotEmptyEstates(CustomEndpointDelegate endpoint, RestFixture fixture) {
        Map<String, List<String>> fixtures = new LinkedHashMap<String, List<String>>()
        fixtures.put('spacepermissions', Collections.emptyList())
        fixtures.put('The table spaces does not carry the column spacestatus', ['estate.sql', 'estate-space-status-missing.sql'])
        fixtures.put('The statement failed:', ['estate.sql', 'store-estate-core-gap.sql'])
        for (Map.Entry<String, List<String>> sample : fixtures.entrySet()) {
            ReadOnly read = new ReadOnly(database(true, sample.value.toArray(new String[0])))
            Components components = services(read)
            RestFixture.Reply reply = sendRequest(endpoint, fixture, 'GET', [:], '', components)
            assert reply.status() == 200
            String html = reply.entity().toString()
            assert html.contains('The estate could not be read.')
            assert html.contains(sample.key)
            assert !html.contains('id="estateTable"') && !html.contains('data-key="DOC"')
            assert !components.requested.contains(PluginSettingsFactory)
            assertFinished(read)
        }
    }

    private static void emptyEstateIsNotAFailedRead(CustomEndpointDelegate endpoint, RestFixture fixture) {
        ReadOnly empty = new ReadOnly(database(false, 'estate.sql', 'empty-estate.sql'))
        RestFixture.Reply reply = sendRequest(endpoint, fixture, 'GET', [:], '', services(empty))
        assert reply.status() == 200
        String page = reply.entity().toString()
        assert page.contains('id="estateTable"')
        assert !page.contains('The estate could not be read.') && !page.contains('id="bulkRun"')
        assertFinished(empty)

        InventoryExecutor lost = new InventoryExecutor(InventoryFault.NO_RESULT)
        Components components = new Components()
        components.values.put(TransactionalExecutorFactory, lost)
        RestFixture.Reply missing = sendRequest(endpoint, fixture, 'GET', [:], '', components)
        assert missing.status() == 200
        String unavailable = missing.entity().toString()
        assert unavailable.contains('The read-only executor returned no result at all')
        assert !unavailable.contains('id="estateTable"') && !unavailable.contains('id="bulkRun"')
        assert lost.acquisitions == 1 && lost.executions == 1
    }

    private static void minimalReportKeepsIndependentDescriptionAndPageEvidence(CustomEndpointDelegate endpoint,
                                                                                RestFixture fixture) {
        Map<String, String> query = [space: 'DOC', report: 'minimal', format: 'json']
        ReadOnly source = new ReadOnly(database(true, 'minimal.sql', 'minimal-independent-fields.sql'))
        Map<?, ?> observed = (Map<?, ?>) json(sendRequest(endpoint, fixture, 'GET', query, '', services(source)), 200).get('minimal')
        assert observed.get('category') == [value: ['docs', 'ops']]
        assert observed.get('pages') == [value: '0']
        String description = ((Map<?, ?>) observed.get('description')).get('value').toString()
        assert description == ('A' * 1000) + ' [...]'
        assertFinished(source)

        ReadOnly unavailable = new ReadOnly(database(true))
        Map<?, ?> limited = (Map<?, ?>) json(sendRequest(endpoint, fixture, 'GET', query, '', services(unavailable)), 200).get('minimal')
        for (String field : ['description', 'pages']) {
            Map<?, ?> cell = (Map<?, ?>) limited.get(field)
            assert cell.get('state') == 'failed'
            assert !cell.containsKey('value')
        }
        assert limited.get('key') == [value: 'DOC']
        assertFinished(unavailable)

        ReadOnly cleared = new ReadOnly(database(true, 'minimal.sql', 'minimal-cleared-description.sql'))
        Map<?, ?> clearedReport = (Map<?, ?>) json(sendRequest(endpoint, fixture, 'GET', query, '', services(cleared)), 200)
            .get('minimal')
        assert clearedReport.get('description') == [state: 'absent']
        assert clearedReport.get('category') == [value: ['docs', 'ops']]
        assert clearedReport.get('pages') == [value: '1']
        assertFinished(cleared)
    }

    private static void minimalReportKeepsFactsAfterDescriptionStatementFails(CustomEndpointDelegate endpoint,
                                                                               RestFixture fixture) {
        try (Connection actual = database(true, 'minimal.sql')) {
            List<String> denied = new ArrayList<String>()
            Connection restricted = (Connection) Proxy.newProxyInstance(Connection.class.classLoader,
                [Connection] as Class<?>[], { Object proxy, Method method, Object[] args ->
                    if (method.name == 'prepareStatement' && args[0].toString().contains('JOIN bodycontent')) {
                        denied.add(args[0].toString())
                        throw new SQLException('SELECT denied on BODYCONTENT', '42501')
                    }
                    return method.invoke(actual, args)
                } as InvocationHandler)
            ReadOnly read = new ReadOnly(restricted)
            Map<String, String> query = [space: 'DOC', report: 'minimal', format: 'json']
            Map<?, ?> values = (Map<?, ?>) json(sendRequest(endpoint, fixture, 'GET', query, '', services(read)), 200)
                .get('minimal')
            assert denied.size() == 1
            Map<?, ?> description = (Map<?, ?>) values.get('description')
            assert description.get('state') == 'failed' && !description.containsKey('value')
            assert description.get('note').toString().contains('SELECT denied on BODYCONTENT')
            assert values.get('key') == [value: 'DOC'] && values.get('pages') == [value: '1']
            assert values.get('category') == [value: ['docs', 'ops']]
            assertFinished(read)
        }
    }

    private static void storeSpaceShapeGapDoesNotMeanMissing(CustomEndpointDelegate endpoint, RestFixture fixture) {
        ReadOnly read = new ReadOnly(database(true, 'store-space-shape-gap.sql'))
        Map<?, ?> failure = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json'], '', services(read)), 500)
        assert failure.get('ok') == false
        assert failure.get('error').toString().contains('whether the space exists is UNKNOWN')
        assert !failure.containsKey('sections')
        assertFinished(read)
    }

    private static void storeMinimalGrantsUseBestAvailableNames(CustomEndpointDelegate endpoint, RestFixture fixture) {
        ReadOnly read = new ReadOnly(database(true, 'minimal.sql', 'permissions-schema.sql', 'store-minimal-grants.sql'))
        Map<String, String> query = [space: 'DOC', report: 'minimal', format: 'json']
        Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', query, '', services(read)), 200)
        assert report.get('space') == [key: 'DOC', name: 'Documentation & Operations']
        Map<?, ?> values = (Map<?, ?>) report.get('minimal')
        assert values.get('admins') == [value: ['deleted-user-key', 'Editor Display', 'fixture-admins', 'fixture-mapped']]
        assert values.get('category') == [value: ['docs', 'ops']]
        assert values.get('pages') == [value: '1']
        assertFinished(read)
    }

    private static void storeMinimalSideCapKeepsOtherFacts(CustomEndpointDelegate endpoint, RestFixture fixture) {
        ReadOnly read = new ReadOnly(database(true, 'minimal.sql', 'permissions-schema.sql', 'store-minimal-grants.sql', 'store-minimal-side-cap.sql'))
        Map<String, String> query = [space: 'DOC', report: 'minimal', format: 'json']
        Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', query, '', services(read)), 200)
        Map<?, ?> values = (Map<?, ?>) report.get('minimal')
        assert values.get('category') == [state: 'failed', note: "More than 20000 rows, past this report's own cap."]
        assert values.get('description') == [value: 'Reference material']
        assert values.get('pages') == [value: '1']
        assert values.get('admins') == [value: ['deleted-user-key', 'Editor Display', 'fixture-admins', 'fixture-mapped']]
        assertFinished(read)
    }

    private static void storeInventoryAndMinimalUseDifferentCapSemantics(CustomEndpointDelegate endpoint, RestFixture fixture) {
        ReadOnly picker = new ReadOnly(database(true, 'store-space-limit.sql'))
        Map<?, ?> result = json(sendRequest(endpoint, fixture, 'POST', [:], '{"action":"spaces"}', services(picker)), 200)
        assert result.get('ok') == true && result.get('truncated') == true && result.get('cap') == 20000
        assert result.get('order') == 'space name, then space key'
        List<Map<?, ?>> rows = (List<Map<?, ?>>) result.get('spaces')
        assert rows.size() == 20000
        assert rows.first() == [key: 'DOC', name: 'Documentation & Operations']
        assert rows[1] == [key: 'L00001', name: 'Fixture space']
        assert rows.last() == [key: 'L19999', name: 'Fixture space']
        assert rows.every { Map<?, ?> row -> !(row.get('key') in ['L20000', 'ARCH-LIMIT']) }
        assertFinished(picker)

        ReadOnly minimal = new ReadOnly(database(true, 'store-space-limit.sql'))
        Map<String, String> query = [space: 'DOC', report: 'minimal', format: 'json']
        Map<?, ?> failure = json(sendRequest(endpoint, fixture, 'GET', query, '', services(minimal)), 500)
        assert failure.get('ok') == false
        assert failure.get('error').toString().contains("More than 20000 rows, past this report's own cap.")
        assert !failure.containsKey('minimal') && !failure.containsKey('spaces')
        assertFinished(minimal)
    }

    private static void storeApiListCapsPreserveManagerOrder(CustomEndpointDelegate endpoint, RestFixture fixture) {
        List<PageTemplate> templates = (501..1).collect { int n ->
            PageTemplate template = new PageTemplate()
            template.setName('Global fixture ' + n)
            return template
        }
        List<Label> categories = (201..1).collect { int n -> new Label('fixture-' + n, Namespace.TEAM) }
        ReadOnly read = new ReadOnly(database(true))
        Components components = services(read)
        Space space = new Space('DOC')
        components.values.put(SpaceService, [getKeySpaceLocator: { String key ->
            assert key == 'DOC'
            return { -> space } as SpaceLocator
        }] as SpaceService)
        components.values.put(PageTemplateManager, [getGlobalPageTemplates: { -> templates }] as PageTemplateManager)
        components.values.put(SpaceLabelManager, [getLabelsOnSpace: { Space selected ->
            assert selected.is(space)
            return categories
        }] as SpaceLabelManager)
        Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json'], '', components), 200)
        List<Map<?, ?>> groups = storeChildren(storeSection(report, 'spaceTemplates'))
        assert groups.first().get('state') == 'absent'
        Map<?, ?> global = groups.last()
        assert global.get('state') == 'truncated'
        assert global.get('notes').toString().contains('Only the first 500 templates')
        assert storeChildren(global).collect { Map<?, ?> row -> row.get('label') } == templates.take(500)*.name
        Map<?, ?> category = storeSection(report, 'spaceCategories')
        assert category.get('state') == 'truncated'
        assert category.get('notes').toString().contains('Only the first 200 categories')
        assert storeChildren(category).collect { Map<?, ?> row -> row.get('label') } == categories.take(200)*.name
        assertFinished(read)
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

    private static ThemeModuleDescriptor installedTheme(String key, String name) {
        Plugin plugin = [getKey: { -> 'fixture.themes' }, getScopeKey: { -> Optional.empty() }] as Plugin
        Map<String, String> attributes = [key: key, name: name, 'class': 'com.atlassian.confluence.themes.BasicTheme']
        // Adapt the fixture's descriptor metadata; the actual descriptor builds its own complete key.
        Element element = [attributeValue: { String attribute, Object... ignored -> attributes.get(attribute) },
            element: { String ignored -> null }, elementTextTrim: { String ignored -> null },
            elements: { Object... ignored -> Collections.emptyList() }] as Element
        ThemeModuleDescriptor descriptor = new ThemeModuleDescriptor(ModuleFactory.LEGACY_MODULE_FACTORY, null, null)
        descriptor.init(plugin, element)
        return descriptor
    }

    private static void lookAndFeelResolvesInstalledThemeDescriptors(CustomEndpointDelegate endpoint, RestFixture fixture) {
        // An unresolved catalogue entry must not hide a named descriptor farther down the list.
        List<ThemeModuleDescriptor> descriptors = [null, installedTheme('other', 'Other theme'),
            installedTheme('space-theme', 'Documentation theme'), installedTheme('site-theme', null)]
        ReadOnly read = new ReadOnly(database(true))
        Components components = services(read)
        components.values.put(ThemeManager, [getSpaceThemeKey: { String key ->
            assert key == 'DOC'
            return 'fixture.themes:space-theme'
        }, getGlobalThemeKey: { -> 'fixture.themes:site-theme' },
            getAvailableThemeDescriptors: { -> descriptors }] as ThemeManager)
        Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json'], '', components), 200)
        Map<?, ?> style = catalogueSection(report, 'spaceLookAndFeel')
        List<Map<?, ?>> items = (List<Map<?, ?>>) style.get('children')
        Map<?, ?> spaceTheme = items.find { Map<?, ?> item -> item.get('label') == 'Space theme' }
        Map<?, ?> globalTheme = items.find { Map<?, ?> item -> item.get('label') == 'Global theme' }
        assert spaceTheme.get('value') == 'Documentation theme (fixture.themes:space-theme)'
        assert globalTheme.get('value') == 'site-theme (fixture.themes:site-theme)'
        assertFinished(read)
    }

    private static void lookAndFeelPreservesKeysWithoutDescriptorCatalogue(CustomEndpointDelegate endpoint,
                                                                            RestFixture fixture) {
        ReadOnly read = new ReadOnly(database(true))
        Components components = services(read)
        components.values.put(ThemeManager, [getSpaceThemeKey: { String key ->
            assert key == 'DOC'
            return 'fixture.themes:space-theme'
        }, getGlobalThemeKey: { -> 'fixture.themes:site-theme' },
            getAvailableThemeDescriptors: { -> null }] as ThemeManager)
        Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json'], '', components), 200)
        List<Map<?, ?>> items = storeChildren(storeSection(report, 'spaceLookAndFeel'))
        assert items.find { Map<?, ?> item -> item.get('label') == 'Space theme' }.get('value') == 'fixture.themes:space-theme'
        assert items.find { Map<?, ?> item -> item.get('label') == 'Global theme' }.get('value') == 'fixture.themes:site-theme'
        assertFinished(read)
    }

    private static void lookAndFeelReportsStoredOverrides(CustomEndpointDelegate endpoint, RestFixture fixture,
                                                         String mode, String stored) {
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
        // Confluence 10.2.15 returns a BaseColourScheme even for a missing storage key.
        components.values.put(ColourSchemeManager, [getColourSchemeSetting: { Space requested ->
            assert requested.is(space)
            return mode
        }, getSpaceColourSchemeIsolated: { String key ->
            assert key == 'DOC'
            return new BaseColourScheme(['topbar': '#123456'])
        }, getSpaceColourScheme: { Object ignored ->
            throw new AssertionError('Merged colour scheme cannot establish override ownership')
        }] as ColourSchemeManager)
        PluginSettings storedColours = [get: { String key ->
            assert key == 'atlassian.confluence.colour.scheme'
            return stored
        }] as PluginSettings
        PluginSettingsFactory factory = [createGlobalSettings: { -> [:] as PluginSettings }, createSettingsForKey: { String key ->
            assert key == 'DOC'
            return storedColours
        }] as PluginSettingsFactory
        components.values.put(PluginSettingsFactory, factory)
        Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json'], '', components), 200)
        List<Map<?, ?>> sections = (List<Map<?, ?>>) report.get('sections')
        Map<?, ?> style = sections.find { Map<?, ?> section -> section.get('kind') == 'spaceLookAndFeel' }
        List<Map<?, ?>> entries = (List<Map<?, ?>>) style.get('children')
        assert entries.find { Map<?, ?> item -> item.get('label') == 'Space theme' }.get('state') == 'absent'
        assert entries.find { Map<?, ?> item -> item.get('label') == 'Global theme' }.get('value') == 'fixture:site-theme'
        Map<?, ?> setting = entries.find { Map<?, ?> item -> item.get('label') == 'Colour scheme setting' }
        Map<?, ?> override = entries.find { Map<?, ?> item -> item.get('label') == 'Space colour scheme override' }
        if (mode == null) {
            assert setting.get('state') == 'absent'
            assert setting.get('value') == 'No colour scheme setting is stored for this space.'
        } else {
            assert setting.get('value') == mode
        }
        if (stored != null && stored != 'null') {
            assert override.get('value') == 'Yes. This space stores colour values of its own.'
        } else {
            assert override.get('state') == 'absent'
            assert override.get('value') == 'No. This space stores no colour values of its own.'
        }
        assertFinished(read)
    }

    private static void brokenSpaceThemeDoesNotHideSiteTheme(CustomEndpointDelegate endpoint, RestFixture fixture) {
        ReadOnly read = new ReadOnly(database(true))
        Components components = services(read)
        List<String> calls = new ArrayList<String>()
        components.values.put(ThemeManager, [getSpaceThemeKey: { String key ->
            assert key == 'DOC'
            calls.add('space')
            throw new NoClassDefFoundError('fixture.space.ThemeProvider')
        }, getGlobalThemeKey: { ->
            calls.add('global')
            return 'fixture:site-theme'
        }, getAvailableThemeDescriptors: { ->
            calls.add('catalogue')
            return Collections.emptyList()
        }] as ThemeManager)
        Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json'], '', components), 200)
        List<Map<?, ?>> appearance = storeChildren(storeSection(report, 'spaceLookAndFeel'))
        Map<?, ?> failed = appearance.find { Map<?, ?> item -> item.get('label') == 'Space theme' }
        assert failed.get('state') == 'unreadable'
        assert failed.get('diagnostics').toString().contains('NoClassDefFoundError - fixture.space.ThemeProvider')
        assert appearance.find { Map<?, ?> item -> item.get('label') == 'Global theme' }.get('value') == 'fixture:site-theme'
        assert calls == ['space', 'global', 'catalogue']
        assertFinished(read)
    }

    private static void lookAndFeelWithoutSpaceDoesNotCallColourService(CustomEndpointDelegate endpoint,
                                                                        RestFixture fixture) {
        ReadOnly read = new ReadOnly(database(true))
        Components components = services(read)
        components.values.put(SpaceService, [getKeySpaceLocator: { String key ->
            assert key == 'DOC'
            return { -> throw new IllegalStateException('space object unavailable after lookup') } as SpaceLocator
        }] as SpaceService)
        List<Space> colourReads = new ArrayList<Space>()
        components.values.put(ColourSchemeManager, [getColourSchemeSetting: { Space target ->
            colourReads.add(target)
            return 'global'
        }] as ColourSchemeManager)
        Map<?, ?> report = json(sendRequest(endpoint, fixture, 'GET', [space: 'DOC', format: 'json'], '', components), 200)
        assert report.get('space') == [key: 'DOC', name: 'Documentation & Operations', id: '11', type: 'global']
        assert report.get('diagnostics').toString().contains('space object unavailable after lookup')
        List<Map<?, ?>> appearance = storeChildren(storeSection(report, 'spaceLookAndFeel'))
        for (String label : ['Colour scheme setting', 'Space colour scheme override']) {
            Map<?, ?> item = appearance.find { Map<?, ?> candidate -> candidate.get('label') == label }
            assert item.get('state') == 'unreadable'
            assert item.get('diagnostics').toString().contains('The Space object was not available')
        }
        assert colourReads.isEmpty()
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
            '{"action":"rebuild-overview"}': 'No space was selected',
            '{"action":"rebuild-overview","spaceKey":"DOC","parentPageId":"not an id"}': 'A rebuild never creates a parent page',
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

    private static void unavailableExportServicesPreventWriting(CustomEndpointDelegate endpoint, RestFixture fixture) {
        String detail = '{"spaceKey":"DOC","title":"Snapshot","sections":[{"kind":"spaceIdentity","label":"Identity"}]}'
        String minimal = '{"action":"minimal","spaceKey":"DOC","parentPageId":"42","keys":["DOC"]}'
        List<Class<?>> types = [PageManager, PageService, SpaceService]
        // None of these methods may be reached before all the acquisitions succeed.
        Map<Class<?>, Object> dependencies = new LinkedHashMap<Class<?>, Object>()
        dependencies.put(PageManager, [saveContentEntity: { Object page, Object context ->
            throw new AssertionError('Refused request must not save a page')
        }] as PageManager)
        dependencies.put(PageService, [getIdPageLocator: { long id ->
            throw new AssertionError('Refused request must not resolve a destination page')
        }] as PageService)
        dependencies.put(SpaceService, [getKeySpaceLocator: { String key ->
            throw new AssertionError('Refused request must not resolve the destination space')
        }] as SpaceService)

        for (Class<?> missing : types) {
            Components components = new Components()
            components.values.putAll(dependencies)
            components.values.remove(missing)
            Map<?, ?> noDetail = json(sendRequest(endpoint, fixture, 'POST', [:], detail, components), 500)
            assert noDetail.get('stage') == 'validate' && noDetail.get('written') == false
            assert noDetail.get('error') == "A required Confluence component could not be resolved (${missing.simpleName}).".toString()
            assert components.requested == types
            components.requested.clear()
            Map<?, ?> noMinimal = json(sendRequest(endpoint, fixture, 'POST', [:], minimal, components), 500)
            assert noMinimal.get('stage') == 'minimal' && noMinimal.get('written') == false
            assert noMinimal.get('error') == 'A required Confluence component could not be resolved.'
            assert components.requested == types
        }

        Components unavailable = new Components()
        unavailable.values.putAll(dependencies)
        unavailable.failures.put(PageService, new IllegalStateException('fixture page service unavailable'))
        for (String body : [detail, minimal]) {
            unavailable.requested.clear()
            Map<?, ?> failure = json(sendRequest(endpoint, fixture, 'POST', [:], body, unavailable), 500)
            assert failure.get('stage') == (body == detail ? 'validate' : 'minimal')
            assert failure.get('written') == false
            assert failure.get('error').toString().contains('fixture page service unavailable')
            assert unavailable.requested == [PageManager, PageService]
        }

        Components noDatabase = new Components()
        noDatabase.values.putAll(dependencies)
        Map<?, ?> noExecutor = json(sendRequest(endpoint, fixture, 'POST', [:], minimal, noDatabase), 500)
        assert noExecutor.get('stage') == 'minimal' && noExecutor.get('written') == false
        assert noExecutor.get('error') == 'The read-only database executor is not available, so no space was read. Nothing is written.'
        assert !noDatabase.requested.contains(TransactionTemplate)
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
