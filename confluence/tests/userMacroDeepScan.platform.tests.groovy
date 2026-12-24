import com.atlassian.bandana.BandanaContext
import com.atlassian.bandana.BandanaManager
import com.atlassian.confluence.impl.renderer.persistence.UserMacroStore
import com.atlassian.confluence.macro.browser.beans.MacroParameter
import com.atlassian.confluence.macro.browser.beans.MacroParameterType
import com.atlassian.confluence.renderer.UserMacroConfig
import com.atlassian.confluence.renderer.UserMacroLibrary
import com.atlassian.confluence.setup.bandana.ConfluenceBandanaContext
import com.atlassian.sal.api.component.ComponentLocator
import com.atlassian.sal.api.pluginsettings.PluginSettings
import com.atlassian.sal.api.pluginsettings.PluginSettingsFactory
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
        boolean failAllReads
        String removedAfterNameSnapshot
        int bulkReads
        @Override UserMacroConfig get(String name) {
            individualReads.add(name)
            if (name == 'broken') throw new IllegalArgumentException('Synthetic definition could not be read')
            return configs.get(name)
        }
        @Override Map<String, UserMacroConfig> getAll() {
            bulkReads++
            if (bulkReads == 1 && failFirstRead) throw new IllegalStateException('Synthetic bulk read failed')
            if (failAllReads) throw new IllegalStateException('Fixture macro catalogue unavailable')
            Map<String, UserMacroConfig> snapshot = new LinkedHashMap<String, UserMacroConfig>(configs)
            if (bulkReads == 2 && removedAfterNameSnapshot != null) configs.remove(removedAfterNameSnapshot)
            return snapshot
        }
        @Override Set<String> getNames() { throw new AssertionError('Unexpected storage name enumeration') }
        @Override void put(String name, UserMacroConfig value) { throw new AssertionError('Report attempted to write a macro') }
        @Override void remove(String name) { throw new AssertionError('Report attempted to remove a macro') }
    }

    static final class Components extends ComponentLocator {
        UserMacroLibrary library
        PluginSettingsFactory settings
        BandanaManager bandana
        boolean settingsLookupUnavailable
        int reads
        @Override protected <T> T getComponentInternal(Class<T> type) {
            if (type == PluginSettingsFactory) {
                if (settingsLookupUnavailable) throw new IllegalStateException('fixture service registry unavailable')
                return type.cast(settings)
            }
            if (type == BandanaManager) return type.cast(bandana)
            if (type != UserMacroLibrary) throw new AssertionError('Unexpected component: ' + type.name)
            reads++
            return type.cast(library)
        }
    }

    static final class UnreadableTemplate extends UserMacroConfig {
        @Override String getTemplate() { throw new IllegalStateException('Synthetic template read failed') }
    }

    static final class UnreadableParameters extends UserMacroConfig {
        @Override List<MacroParameter> getParameters() { throw new IllegalStateException('Synthetic parameter read failed') }
    }

    static final class UnreadableTitle extends UserMacroConfig {
        @Override String getTitle() { throw new IllegalStateException('Synthetic title read failed') }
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
        salLookupReturnsRegisteredComponent(loader)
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
        macroRemovedBetweenEnumerationAndLookupDoesNotHideOtherDefinitions(get, fixture)
        unreadableCatalogueIsNotAnEmptySuccessfulRead(get, fixture)
        exportsKeepPostedMarksAndFormat(get, post, fixture, components)
        shadowComparesTheWholeLibrary(get, fixture, components)
        unavailableShadowStoresDoNotInvalidateReadableMacros(get, fixture)
        unlistedBandanaKeysDoNotClaimCompleteness(get, fixture)
        unnamedMacroUsesItsLibraryKey(get, fixture)
        singleDefinitionFailuresDoNotEraseReadableRows(get, fixture, components)
        parameterFailuresPreserveReadableDefinitions(get, fixture)
        htmlExplainsTemplateSignalsWithoutLoadingResources(get, fixture)
        exportsDistinguishUnassessedMacrosFromIncompleteReads(get, post, fixture)
        println "User macro HTTP behavior passed (${args[0]})"
    }

    private static void macroRemovedBetweenEnumerationAndLookupDoesNotHideOtherDefinitions(
        CustomEndpointDelegate.Endpoint get, RestFixture fixture) {
        // A library refresh can remove a definition after the names were read.
        Store store = new Store(failFirstRead: true, removedAfterNameSnapshot: 'archived')
        store.configs.put('archived', config('archived', 'Retired documentation', '<p>Archived</p>'))
        store.configs.put('current', config('current', 'Current documentation', '<p>Current</p>'))
        UserMacroLibrary library = new UserMacroLibrary(store, null, null)
        Map<?, ?> report = json(request(get, fixture, [format: 'json'], '', new Components(library: library)), 200)
        assert report.get('readComplete') == false && report.get('count') == 1
        assert store.bulkReads == 2 && store.individualReads == ['archived', 'current']
        List<?> diagnostics = (List<?>) report.get('diagnostics')
        assert diagnostics.contains('getMacros() failed: IllegalStateException: Synthetic bulk read failed')
        assert diagnostics.contains('Fell back to getMacroNames().')
        Map<?, ?> row = (Map<?, ?>) ((List<?>) report.get('macros')).first()
        assert row.get('macroKey') == 'current' && row.get('name') == 'current'
        assert row.get('title') == 'Current documentation'
    }

    private static void unreadableCatalogueIsNotAnEmptySuccessfulRead(CustomEndpointDelegate.Endpoint get, RestFixture fixture) {
        Store unavailable = new Store(failAllReads: true)
        Components components = new Components(library: new UserMacroLibrary(unavailable, null, null))
        Map<?, ?> report = json(request(get, fixture, [format: 'json'], '', components), 200)
        assert report.get('readComplete') == false && report.get('macros') == []
        assert report.get('diagnostics') == [
            'getMacros() failed: IllegalStateException: Fixture macro catalogue unavailable',
            'getMacroNames() failed: Fixture macro catalogue unavailable',
        ]
        assert unavailable.bulkReads == 2 && unavailable.individualReads.isEmpty()
        assert report.get('writeOperationsPerformed') == false
    }

    private static void htmlExplainsTemplateSignalsWithoutLoadingResources(CustomEndpointDelegate.Endpoint get, RestFixture fixture) {
        String template = '''#if ($content && $permissionHelper)
  <p>$content.getTitle() $siteLabel</p>
  <img src="https://img.example.invalid/banner.png" alt="Fixture">
  <a href="https://docs.example.invalid/guide">Guide</a>
  <ac:structured-macro ac:name="note" />
#end'''
        Store store = new Store()
        store.configs.put('preview', config('page-preview', 'Preview', template))
        Components components = new Components(library: new UserMacroLibrary(store, null, null))
        RestFixture.Reply reply = request(get, fixture, [format: 'html', analyze: 'true', template: 'true'], '', components)
        assert reply.status() == 200 && reply.type() == 'text/html; charset=utf-8'
        String html = reply.entity().toString()
        assert html.contains('Velocity logic') && html.contains('content metadata')
        assert html.contains('permission logic')
        assert html.contains('<span class="key">preview</span>')
        assert html.contains('loads from: img.example.invalid') && html.contains('links to: docs.example.invalid')
        assert html.contains('macro candidates: note') && html.contains('1 method call')
        assert html.contains('$content.getTitle()')
        assert !html.contains('<img src="https://img.example.invalid')
        assert !html.contains('<a href="https://docs.example.invalid')
        assert !html.contains('<ac:structured-macro ac:name="note"')
        Map<?, ?> report = json(request(get, fixture, [format: 'json', analyze: 'true'], '', components), 200)
        Map<?, ?> row = (Map<?, ?>) ((List<?>) report.get('macros')).first()
        assert row.get('name') == 'page-preview' && row.get('macroKey') == 'preview'
        assert ((Map<?, ?>) row.get('analysis')).get('otherVelocityVars') == ['siteLabel']
    }

    private static void parameterFailuresPreserveReadableDefinitions(CustomEndpointDelegate.Endpoint get, RestFixture fixture) {
        Store store = new Store()
        UserMacroConfig complete = config('configured', 'Configured', 'fixture body')
        MacroParameter parameter = new MacroParameter('fixture-macros', 'configured', 'palette',
            MacroParameterType.ENUM, true, false, 'blue', false)
        parameter.addAlias('colour')
        parameter.addEnumValue('blue')
        parameter.addEnumValue('green')
        complete.setParameters([parameter, null] as List<MacroParameter>)
        store.configs.put('configured', complete)
        UserMacroConfig partial = new UnreadableParameters()
        partial.setName('partial')
        partial.setTitle('Still readable')
        store.configs.put('partial', partial)
        UserMacroConfig unreadable = new UnreadableTitle()
        unreadable.setName('unreadable')
        store.configs.put('unreadable', unreadable)

        Components components = new Components(library: new UserMacroLibrary(store, null, null))
        Map<?, ?> report = json(request(get, fixture, [format: 'json'], '', components), 200)
        assert report.get('readComplete') == false && report.get('count') == 2
        List<Map<?, ?>> rows = (List<Map<?, ?>>) report.get('macros')
        assert rows.collect { Map<?, ?> row -> row.get('name') } == ['configured', 'partial']
        assert rows[0].get('parameterCount') == 1
        Map<?, ?> declaration = (Map<?, ?>) ((List<?>) rows[0].get('parameters')).first()
        assert declaration.get('name') == 'palette' && declaration.get('defaultValue') == 'blue'
        assert declaration.get('required') == true && declaration.get('multiple') == false
        assert declaration.get('aliases') == ['colour'] && declaration.get('enumValues') == ['blue', 'green']
        assert rows[1].get('title') == 'Still readable'
        assert rows[1].get('parameterCount') == 0 && rows[1].get('parameters') == []
        List<?> diagnostics = (List<?>) report.get('diagnostics')
        assert diagnostics.contains("getParameters() for 'partial' failed: Synthetic parameter read failed".toString())
        assert diagnostics.contains("Macro 'unreadable' skipped: IllegalStateException: Synthetic title read failed".toString())
    }

    private static void exportsKeepPostedMarksAndFormat(CustomEndpointDelegate.Endpoint get,
                                                        CustomEndpointDelegate.Endpoint post,
                                                        RestFixture fixture, Components components) {
        Store store = new Store()
        store.configs.put('demo', config('demo', '<b>Demo</b>', 'example text'))
        components.library = new UserMacroLibrary(store, null, null)
        String marks = '"marks":[{"macro":"demo","needed":true,"remark":"=1+1"},' +
            '{"macro":"demo","needed":false,"remark":"duplicate remark"}]'
        Map<?, ?> assessed = json(request(post, fixture, [:], '{"format":"json",' + marks + '}', components), 200)
        assert assessed.get('readComplete') == true && assessed.get('count') == 1
        Map<?, ?> macro = (Map<?, ?>) ((List<?>) assessed.get('macros')).first()
        assert macro.get('stillNeeded') == true && macro.get('remark') == '=1+1'
        assert macro.get('template') == 'example text' && macro.get('analysis') instanceof Map
        assert ((Map<?, ?>) assessed.get('assessment')).get('assessed') == 1
        RestFixture.Reply csv = request(post, fixture, [format: 'html'], '{"format":"csv",' + marks + '}', components)
        assert csv.status() == 200 && csv.type() == 'text/csv; charset=utf-8'
        assert csv.disposition() == 'attachment; filename="confluence-user-macros.csv"'
        assert csv.entity().toString().contains("'=1+1") && !csv.entity().toString().contains('duplicate remark')
        RestFixture.Reply markdown = request(post, fixture, [:], '{"format":"markdown",' + marks + '}', components)
        assert markdown.status() == 200 && markdown.type() == 'text/markdown; charset=utf-8'
        assert markdown.disposition() == 'attachment; filename="confluence-user-macros.md"'
        assert markdown.entity().toString().contains('All 1 macro was marked as still needed')
        RestFixture.Reply html = request(get, fixture, [:], '', components)
        assert html.status() == 200 && html.type() == 'text/html; charset=utf-8'
        assert html.entity().toString().contains('&lt;b&gt;Demo&lt;/b&gt;')
        assert !html.entity().toString().contains('<b>Demo</b>')
        assert html.disposition() == null && store.individualReads.isEmpty()
    }

    private static void shadowComparesTheWholeLibrary(CustomEndpointDelegate.Endpoint get, RestFixture fixture,
                                                      Components components) {
        Store visible = new Store()
        visible.configs.put('healthy', config('healthy', 'Healthy', 'fixture'))
        visible.configs.put('second', config('second', 'Second', 'fixture'))
        components.library = new UserMacroLibrary(visible, null, null)
        Map<String, UserMacroConfig> stored = [HEALTHY: visible.configs.get('healthy'),
            SECOND: visible.configs.get('second'), hidden: config('hidden', 'Hidden', 'fixture')]
        List<String> reads = new ArrayList<String>()
        PluginSettings miss = [get: { String key -> reads.add(key); return null }] as PluginSettings
        components.settings = [createGlobalSettings: { -> miss }] as PluginSettingsFactory
        List<String> discovered = new ArrayList<String>()
        components.bandana = [
            getKeys: { BandanaContext context ->
                assert context.is(ConfluenceBandanaContext.GLOBAL_CONTEXT)
                return [null, 'unrelated', 'stored-macros'] as List<String>
            },
            getValue: { BandanaContext context, String key ->
                assert context.is(ConfluenceBandanaContext.GLOBAL_CONTEXT)
                discovered.add(key)
                return key == 'stored-macros' ? stored : null
            }] as BandanaManager
        Map<String, String> query = [format: 'json', name: 'healthy', template: 'false', analyze: 'false']
        Map<?, ?> withoutOptIn = json(request(get, fixture, query, '', components), 200)
        assert withoutOptIn.get('shadowCheck') == [:] && reads.isEmpty() && discovered.isEmpty()
        query.put('shadowCheck', 'true')
        Map<?, ?> report = json(request(get, fixture, query, '', components), 200)
        assert report.get('count') == 1
        Map<?, ?> shadow = (Map<?, ?>) report.get('shadowCheck')
        assert shadow.get('scanned') == true && shadow.get('visibleMacroCount') == 2
        assert shadow.get('storedMacroCount') == 3 && shadow.get('hiddenMacroNames') == ['hidden']
        assert shadow.get('sourceKeys') == ['stored-macros']
        assert shadow.get('readVia').toString().startsWith('BandanaManager')
        assert reads == ['atlassian.confluence.user.macros'] && discovered == ['unrelated', 'stored-macros']

        RestFixture.Reply fallback = request(get, fixture,
            [format: 'markdown', name: 'healthy', template: 'false', analyze: 'false', shadowCheck: 'true'], '', components)
        assert fallback.status() == 200 && fallback.type() == 'text/markdown; charset=utf-8'
        String markdownFallback = fallback.entity().toString()
        assert markdownFallback.contains('| Hidden by a plugin macro | 1 |')
        assert markdownFallback.contains('- hidden\n')
        assert markdownFallback.contains('- note: candidate key(s) atlassian.confluence.user.macros held no user macros - falling back to key discovery.\n\n')

        PluginSettings hit = [get: { String key -> assert key == 'atlassian.confluence.user.macros'; return stored }] as PluginSettings
        components.settings = [createGlobalSettings: { -> hit }] as PluginSettingsFactory
        Map<?, ?> fromNamedStore = json(request(get, fixture, query, '', components), 200)
        Map<?, ?> named = (Map<?, ?>) fromNamedStore.get('shadowCheck')
        assert named.get('readVia') == 'PluginSettings' && named.get('hiddenMacroNames') == ['hidden']
        query.put('format', 'html')
        RestFixture.Reply withHidden = request(get, fixture, query, '', components)
        assert withHidden.status() == 200 && withHidden.type() == 'text/html; charset=utf-8'
        assert withHidden.entity().toString().contains('1 stored user macro is hidden')
        assert withHidden.entity().toString().contains('<li>hidden</li>')
        assert withHidden.entity().toString().contains('read via PluginSettings')

        stored.remove('hidden')
        RestFixture.Reply withoutHidden = request(get, fixture, query, '', components)
        assert withoutHidden.status() == 200 && withoutHidden.type() == 'text/html; charset=utf-8'
        assert withoutHidden.entity().toString().contains('Shadow check passed.')
        assert withoutHidden.entity().toString().contains('2 stored, 2 visible, none hidden by a plugin macro.')
        assert !withoutHidden.entity().toString().contains('<li>hidden</li>')
        query.put('format', 'markdown')
        RestFixture.Reply complete = request(get, fixture, query, '', components)
        assert complete.status() == 200 && complete.type() == 'text/markdown; charset=utf-8'
        assert complete.entity().toString().contains('No stored user macro is hidden.')
        assert complete.entity().toString().contains('| Hidden by a plugin macro | 0 |')
        assert discovered == ['unrelated', 'stored-macros', 'unrelated', 'stored-macros']
    }

    private static void unavailableShadowStoresDoNotInvalidateReadableMacros(CustomEndpointDelegate.Endpoint get,
                                                                             RestFixture fixture) {
        Components components = new Components()
        Store store = new Store()
        store.configs.put('known', config('known', 'Known macro', 'readable definition'))
        components.library = new UserMacroLibrary(store, null, null)
        List<String> attempts = new ArrayList<String>()
        components.settings = [createGlobalSettings: { ->
            attempts.add('named store')
            throw new IllegalStateException('fixture settings unavailable')
        }] as PluginSettingsFactory
        components.bandana = [getKeys: { BandanaContext context ->
            assert context.is(ConfluenceBandanaContext.GLOBAL_CONTEXT)
            attempts.add('key discovery')
            throw new IllegalStateException('fixture key discovery unavailable')
        }, getValue: { BandanaContext context, String key ->
            throw new AssertionError('No key can be read when enumeration failed')
        }] as BandanaManager

        Map<?, ?> report = json(request(get, fixture, [format: 'json', shadowCheck: 'true'], '', components), 200)
        assert report.get('readComplete') == true && report.get('count') == 1
        assert ((Map<?, ?>) ((List<?>) report.get('macros')).first()).get('name') == 'known'
        Map<?, ?> shadow = (Map<?, ?>) report.get('shadowCheck')
        assert shadow.get('scanned') == false && shadow.get('reason').toString().contains('Hidden macros UNKNOWN, not zero')
        assert !shadow.containsKey('storedMacroCount')
        List<?> notes = (List<?>) shadow.get('notes')
        assert notes.any { Object note -> note.toString().contains('fixture settings unavailable') }
        assert notes.any { Object note -> note.toString().startsWith('key discovery failed:') }

        RestFixture.Reply html = request(get, fixture, [format: 'html', shadowCheck: 'true'], '', components)
        assert html.status() == 200 && html.type() == 'text/html; charset=utf-8'
        assert html.entity().toString().contains('Completeness UNKNOWN.') && html.entity().toString().contains('Known macro')
        RestFixture.Reply markdown = request(get, fixture, [format: 'markdown', shadowCheck: 'true'], '', components)
        assert markdown.status() == 200 && markdown.type() == 'text/markdown; charset=utf-8'
        assert markdown.entity().toString().contains('Hidden macros remain UNKNOWN.')
        assert markdown.entity().toString().contains('Known macro')
        assert attempts == ['named store', 'key discovery', 'named store', 'key discovery', 'named store', 'key discovery']

        components.bandana = null
        Map<?, ?> missing = json(request(get, fixture, [format: 'json', shadowCheck: 'true'], '', components), 200)
        Map<?, ?> missingShadow = (Map<?, ?>) missing.get('shadowCheck')
        assert missing.get('count') == 1 && missing.get('readComplete') == true
        assert missingShadow.get('scanned') == false && !missingShadow.containsKey('storedMacroCount')
        assert ((List<?>) missingShadow.get('notes')).contains('BandanaManager not resolvable - key discovery unavailable.')

        components.settingsLookupUnavailable = true
        Map<?, ?> unavailable = json(request(get, fixture, [format: 'json', shadowCheck: 'true'], '', components), 200)
        Map<?, ?> unavailableShadow = (Map<?, ?>) unavailable.get('shadowCheck')
        assert unavailable.get('macros') == missing.get('macros') && unavailable.get('readComplete') == true
        assert unavailableShadow.get('scanned') == false && !unavailableShadow.containsKey('storedMacroCount')
        assert unavailableShadow.get('reason') == 'shadow check failed: IllegalStateException: fixture service registry unavailable'
    }

    private static void unlistedBandanaKeysDoNotClaimCompleteness(CustomEndpointDelegate.Endpoint get, RestFixture fixture) {
        Store store = new Store()
        store.configs.put('known', config('known', 'Known macro', 'readable definition'))
        Components components = new Components(library: new UserMacroLibrary(store, null, null))
        components.bandana = [getKeys: { BandanaContext ignored -> null },
            getValue: { BandanaContext ignored, String key ->
                throw new AssertionError((Object) ('Unexpected value lookup for ' + key))
            }] as BandanaManager
        Map<?, ?> report = json(request(get, fixture, [format: 'json', shadowCheck: 'true'], '', components), 200)
        Map<?, ?> shadow = (Map<?, ?>) report.get('shadowCheck')
        assert shadow.get('scanned') == false && !shadow.containsKey('storedMacroCount')
        assert report.get('readComplete') == true && report.get('count') == 1
        assert ((Map<?, ?>) ((List<?>) report.get('macros')).first()).get('name') == 'known'
    }

    private static void unnamedMacroUsesItsLibraryKey(CustomEndpointDelegate.Endpoint get, RestFixture fixture) {
        UserMacroConfig unnamed = new UserMacroConfig() {
            @Override String getName() { return null }
            @Override Set<String> getCategories() { return null }
        }
        unnamed.setTitle('Legacy definition')
        Store store = new Store()
        store.configs.put('legacy-key', unnamed)
        Components components = new Components(library: new UserMacroLibrary(store, null, null))
        Map<?, ?> report = json(request(get, fixture, [format: 'json', name: 'legacy-key'], '', components), 200)
        assert report.get('readComplete') == true && report.get('count') == 1
        Map<?, ?> macro = (Map<?, ?>) ((List<?>) report.get('macros')).first()
        assert macro.get('name') == 'legacy-key' && macro.get('title') == 'Legacy definition'
        assert macro.get('categories') == []
    }

    private static void singleDefinitionFailuresDoNotEraseReadableRows(CustomEndpointDelegate.Endpoint get,
                                                                      RestFixture fixture, Components components) {
        Store store = new Store()
        store.configs.put('missing', null)
        UnreadableTemplate partial = new UnreadableTemplate()
        partial.setName('partial')
        partial.setTitle('Still listed')
        store.configs.put('partial', partial)
        store.configs.put('working', config('working', 'Works', 'known fixture template'))
        components.library = new UserMacroLibrary(store, null, null)
        Map<?, ?> response = json(request(get, fixture, [format: 'json'], '', components), 200)
        assert response.get('count') == 2 && response.get('readComplete') == false
        List<Map<?, ?>> macros = (List<Map<?, ?>>) response.get('macros')
        assert macros.collect { Map<?, ?> macro -> macro.get('name') } == ['partial', 'working']
        assert macros.first().get('title') == 'Still listed' && macros.first().get('templateAvailable') == false
        assert macros.last().get('template') == 'known fixture template' && macros.last().get('templateAvailable') == true
        List<?> diagnostics = (List<?>) response.get('diagnostics')
        assert diagnostics.any { Object item -> item.toString().contains("Entry 'missing' is null") }
        assert diagnostics.any { Object item -> item.toString().contains('Synthetic template read failed') }
    }

    private static void exportsDistinguishUnassessedMacrosFromIncompleteReads(CustomEndpointDelegate.Endpoint get,
                                                                              CustomEndpointDelegate.Endpoint post,
                                                                              RestFixture fixture) {
        Store store = new Store()
        store.configs.put('alpha', config('alpha', 'alpha', '''## Ticket: DOC-21
## Ticket: NOT-THE-FIRST-VALUE
## Macro has a body: N
#foreach ($entry in $content.getChildren())
$content.getTitle()
#end
'''))
        store.configs.put('beta', config('beta', 'Beta', '## Owner: Documentation\n<p>Text</p>'))
        Components components = new Components(library: new UserMacroLibrary(store, null, null))
        Map<?, ?> report = json(request(get, fixture, [format: 'json', analyze: 'true'], null, components), 200)
        List<?> macros = (List<?>) report.get('macros')
        Map<?, ?> analysis = (Map<?, ?>) ((Map<?, ?>) macros.first()).get('analysis')
        assert analysis.get('hasConditionalLogic') == true
        assert ((Map<?, ?>) analysis.get('documentedHeader')).get('Ticket') == 'DOC-21'

        String body = '{"format":"md","marks":[{"macro":"alpha","needed":true},{"macro":"beta","needed":true}]}'
        RestFixture.Reply assessed = request(post, fixture, [:], body, components)
        assert assessed.status() == 200 && assessed.type() == 'text/markdown; charset=utf-8'
        assert assessed.entity().toString().contains('All 2 macros were marked as still needed.')
        assert assessed.entity().toString().contains('#end\n```')

        RestFixture.Reply inventory = request(get, fixture, [format: 'html', analyze: 'true', template: 'false'], '', components)
        assert inventory.status() == 200
        assert inventory.entity().toString().contains('name="macro.0" value="alpha"')
        assert inventory.entity().toString().contains('name="macro.1" value="beta"')
        assert inventory.entity().toString().contains('template not requested (template=false)')
        assert !inventory.entity().toString().contains('no template recorded')
        assert inventory.entity().toString().contains('2 method calls')

        store.configs.put('starter', config('starter', 'Starter', '## Macro has a body: Y or N\n<p>Text</p>'))
        RestFixture.Reply placeholder = request(get, fixture, [format: 'html', analyze: 'true', name: 'starter'], '', components)
        assert placeholder.status() == 200
        String warnings = placeholder.entity().toString()
        assert warnings.contains('Macro has a body still holds the placeholder from the Atlassian template')
        assert !warnings.contains('which is neither yes nor no')

        store.configs.put('legacy', config('legacy', 'Before migration', null))
        RestFixture.Reply missingTemplate = request(get, fixture, [format: 'html', name: 'legacy'], '', components)
        assert missingTemplate.status() == 200
        assert missingTemplate.entity().toString().contains('Before migration')
        assert missingTemplate.entity().toString().contains('no template recorded')
        assert !missingTemplate.entity().toString().contains('template not requested (template=false)')

        Store partial = new Store(failFirstRead: true)
        partial.configs.put('alpha', store.configs.get('alpha'))
        components.library = new UserMacroLibrary(partial, null, null)
        RestFixture.Reply incomplete = request(get, fixture, [format: 'md'], '', components)
        assert incomplete.status() == 200
        assert incomplete.entity().toString().contains('1 of 1 macros were NOT assessed')
        assert incomplete.entity().toString().contains('### Warning: incomplete read')
        assert incomplete.entity().toString().contains('This list is therefore NOT evidence of completeness.')
        assert incomplete.entity().toString().contains('1. alpha')
        assert partial.individualReads == ['alpha']
    }

    private static void salLookupReturnsRegisteredComponent(ClassLoader loader) {
        Components components = new Components()
        components.library = new UserMacroLibrary(new Store(), null, null)
        ComponentLocator.setComponentLocator(components)
        try {
            Object found = Class.forName('Uma', true, loader).getDeclaredMethod('salComponent', String)
                .invoke(null, UserMacroLibrary.name)
            assert components.library.is(found)
            assert components.reads == 1
        } finally {
            ComponentLocator.setComponentLocator(null)
        }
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
