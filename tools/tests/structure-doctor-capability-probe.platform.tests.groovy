import com.almworks.jira.structure.api.StructureComponents
import com.atlassian.jira.component.ComponentAccessor
import com.atlassian.jira.config.properties.ApplicationProperties
import com.atlassian.jira.issue.CustomFieldManager
import com.atlassian.jira.issue.IssueManager
import com.atlassian.jira.issue.changehistory.ChangeHistoryManager
import com.atlassian.plugin.Plugin
import com.atlassian.plugin.PluginAccessor
import com.atlassian.plugin.PluginInformation
import groovy.json.JsonSlurper
import groovy.transform.TypeChecked

import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy

@TypeChecked
final class CapabilityProbeSuite {
    private final List<String> unexpected = []
    private boolean degraded

    private <T> T stub(Class<T> api, Closure<?> call) {
        InvocationHandler handler = { Object receiver, Method method, Object[] args ->
            call.call(method.name, args == null ? [] : args.toList())
        } as InvocationHandler
        api.cast(Proxy.newProxyInstance(api.classLoader, [api] as Class[], handler))
    }

    private Object reject(String name, List<Object> args) {
        unexpected.add(name + '/' + args.size())
        throw new AssertionError((Object) name)
    }

    private void verify(ClassLoader loader) {
        PluginInformation structureInfo = new PluginInformation(version: '17.15.0')
        PluginInformation automationInfo = new PluginInformation()
        Plugin structure = stub(Plugin) { String name, List<Object> args ->
            if (args.isEmpty() && name == 'getPluginInformation') return structureInfo
            if (args.isEmpty() && name == 'getClassLoader') return StructureComponents.classLoader
            reject(name, args)
        }
        Plugin automation = stub(Plugin) { String name, List<Object> args ->
            if (args.isEmpty() && name == 'getPluginInformation') return automationInfo
            reject(name, args)
        }
        PluginAccessor plugins = stub(PluginAccessor) { String name, List<Object> args ->
            if (name != 'getPlugin' || args.size() != 1) return reject(name, args)
            switch (args.first()) {
                case 'com.almworks.jira.structure': return degraded ? null : structure
                case 'com.atlassian.jpo': return null
                case 'com.codebarrel.addons.automation':
                    if (degraded) throw new IllegalStateException('fixture dependency failure')
                    return automation
                default: return reject(name, args)
            }
        }
        ApplicationProperties properties = stub(ApplicationProperties) { String name, List<Object> args ->
            if (name == 'getString' && args == ['jira.version']) return degraded ? null : '11.3.1'
            reject(name, args)
        }
        StructureComponents components = stub(StructureComponents, this.&reject)
        ChangeHistoryManager history = stub(ChangeHistoryManager, this.&reject)
        IssueManager issues = stub(IssueManager, this.&reject)
        ComponentAccessor.Worker worker = stub(ComponentAccessor.Worker) { String name, List<Object> args ->
            if (name == 'getOSGiComponentInstanceOfType' && args == [StructureComponents]) return components
            if (name != 'getComponent' || args.size() != 1) return reject(name, args)
            if (args == [PluginAccessor]) return plugins
            if (args == [ApplicationProperties]) return properties
            if (args == [ChangeHistoryManager]) return history
            if (args == [CustomFieldManager]) return null
            if (args == [IssueManager]) {
                if (degraded) throw new IllegalStateException('fixture dependency failure')
                return issues
            }
            reject(name, args)
        }
        Class<? extends Script> probe = loader.loadClass('structure-doctor-capability-probe').asSubclass(Script)
        ComponentAccessor.Worker previous = ComponentAccessor.initialiseWorker(worker)
        try {
            Map normal = read(probe)
            assert normal.get('schema') == 'cfcon.structure-doctor.capabilities.v1'
            assert normal.get('mode') == 'READ_ONLY' && normal.get('jiraVersion') == '11.3.1'
            assert normal.get('guarantees') == [hierarchyWrites: false, automationWrites: false, customerDataIncluded: false]
            List<Map> products = rows(normal, 'products')
            assert products*.get('state') == ['AVAILABLE', 'UNAVAILABLE', 'AVAILABLE']
            // Jira's real PluginInformation defaults to 0.0; it is not missing metadata.
            assert products*.get('version') == ['17.15.0', null, '0.0']
            List<Map> direct = rows(normal, 'directServices')
            assert direct*.get('label') == ['StructureComponents', 'Jira change history', 'Jira custom fields', 'Jira issues']
            assert direct[0].get('state') == 'AVAILABLE'
            assert ((List<String>) direct[0].get('signatures')).contains('getForestService():com.almworks.jira.structure.api.forest.ForestService')
            List<String> signatures = (List<String>) direct[1].get('signatures')
            assert signatures.contains('getChangeHistoryById(java.lang.Long):com.atlassian.jira.issue.changehistory.ChangeHistory')
            assert signatures == signatures.unique(false).sort(false)
            assert signatures.every { String signature -> !signature.startsWith('getClass(') }
            assert direct[2].get('state') == 'UNAVAILABLE'
            assert rows(normal, 'pluginServices')*.get('state') == ['NO_MATCHING_METHODS'] * 3

            degraded = true
            Map partial = read(probe)
            assert partial.get('jiraVersion') == 'UNKNOWN'
            assert rows(partial, 'products')*.get('state') == ['UNAVAILABLE', 'UNAVAILABLE', 'FAILED']
            assert rows(partial, 'pluginServices')*.get('state') == ['NO_MATCHING_METHODS', 'NO_MATCHING_METHODS', 'FAILED']
            List<Map> results = rows(partial, 'directServices')
            assert results[0].get('state') == 'UNAVAILABLE'
            assert results[3].get('state') == 'FAILED'
            assert results[3].get('reason') == IllegalStateException.name
            assert !results[3].toString().contains('fixture dependency failure')
        } finally {
            ComponentAccessor.initialiseWorker(previous)
            assert unexpected.isEmpty(): unexpected
        }
    }

    private static Map read(Class<? extends Script> probe) {
        String json = (String) probe.getDeclaredConstructor().newInstance().run()
        (Map) new JsonSlurper().parseText(json)
    }

    private static List<Map> rows(Map report, String key) {
        (List<Map>) report.get(key)
    }

    static void verifyProbe(ClassLoader loader) {
        new CapabilityProbeSuite().verify(loader)
    }
}

CapabilityProbeSuite.verifyProbe(this.class.classLoader)
println 'Structure Doctor capability probe: read-only signatures, missing services and degraded dependencies'
