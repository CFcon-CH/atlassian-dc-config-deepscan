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

// The host's plugin implementation (not the Plugin interface) exposes these
// methods. Model the reflective boundary without depending on Felix internals.
interface BundlePlugin {
    ProbeBundle getBundle()
}

interface ParameterizedBundlePlugin {
    ProbeBundle getBundle(String name)
}

final class ProbeBundle {
    ProbeBundleContext bundleContext
}

final class ProbeReference {
    ProbeBundle bundle
}

final class ProbeBundleContext {
    Map<ProbeReference, Object> services

    ProbeReference[] getAllServiceReferences(String type, String filter) {
        assert type == null && filter == null
        services == null ? null : services.keySet().toArray(new ProbeReference[0])
    }

    Object getService(ProbeReference reference) {
        assert services.containsKey(reference)
        services.get(reference)
    }
}

@TypeChecked
final class CapabilityProbeSuite {
    private final List<String> unexpected = []
    private boolean degraded
    private boolean noRegistryEntries

    private <T> T stub(Class<T> api, Class<?> extra = null, Closure<?> call) {
        InvocationHandler handler = { Object receiver, Method method, Object[] args ->
            call.call(method.name, args == null ? [] : args.toList())
        } as InvocationHandler
        Class[] interfaces = extra == null ? [api] as Class[] : [api, extra] as Class[]
        api.cast(Proxy.newProxyInstance(this.class.classLoader, interfaces, handler))
    }

    private Object reject(String name, List<Object> args) {
        unexpected.add(name + '/' + args.size())
        throw new AssertionError((Object) name)
    }

    private void verify(ClassLoader loader) {
        PluginInformation structureInfo = new PluginInformation(version: '17.15.0')
        PluginInformation automationInfo = new PluginInformation()
        ProbeBundleContext context = new ProbeBundleContext()
        ProbeBundle bundle = new ProbeBundle(bundleContext: context)
        ProbeReference foreign = new ProbeReference(bundle: new ProbeBundle())
        // Intentionally reverse class-name order in the registry. Include an
        // Object-only service and a reference whose service has disappeared.
        context.services = [
            (new ProbeReference(bundle: bundle)): new Date(0L),
            (foreign): new File('private foreign service'),
            (new ProbeReference(bundle: bundle)): null,
            (new ProbeReference(bundle: bundle)): new Object(),
            (new ProbeReference(bundle: bundle)): new StringBuilder('private registry payload')
        ] as Map<ProbeReference, Object>
        Plugin structure = stub(Plugin, BundlePlugin) { String name, List<Object> args ->
            if (args.isEmpty() && name == 'getPluginInformation') return structureInfo
            if (args.isEmpty() && name == 'getClassLoader') return StructureComponents.classLoader
            if (args.isEmpty() && name == 'getBundle') return bundle
            reject(name, args)
        }
        Plugin automation = stub(Plugin, ParameterizedBundlePlugin) { String name, List<Object> args ->
            if (args.isEmpty() && name == 'getPluginInformation') return noRegistryEntries ? null : automationInfo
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
            assert signatures == signatures.unique(false).toSorted()
            assert signatures.every { String signature -> !signature.startsWith('getClass(') }
            assert direct[2].get('state') == 'UNAVAILABLE'
            List<Map> inventory = rows(normal, 'pluginServices')
            // Ordering, owner scoping and omission of stale/Object-only services
            // are visible in the report; non-token methods must remain visible.
            assert inventory*.get('serviceClass') == [StringBuilder.name, Date.name, null, null]
            assert inventory.take(2)*.get('product') == ['Structure', 'Structure']
            assert ((List<String>) inventory[0].get('signatures')).contains('length():int')
            assert ((List<String>) inventory[1].get('signatures')).contains('getTime():long')
            assert !inventory.toString().contains('private registry payload')
            assert inventory.drop(2) == [
                [label: 'Advanced Roadmaps', state: 'NO_MATCHING_METHODS'],
                [label: 'Automation', state: 'NO_MATCHING_METHODS']
            ]

            noRegistryEntries = true
            context.services = null
            Map emptyRegistry = read(probe)
            assert rows(emptyRegistry, 'pluginServices')*.get('state') == ['NO_MATCHING_METHODS'] * 3
            assert rows(emptyRegistry, 'products')[2] == [name: 'Automation',
                key: 'com.codebarrel.addons.automation', state: 'AVAILABLE', version: 'UNKNOWN']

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
