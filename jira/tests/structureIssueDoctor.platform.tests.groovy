import com.almworks.integers.IntArray
import com.almworks.integers.LongArray
import com.almworks.jira.structure.api.StructureComponents
import com.almworks.jira.structure.api.forest.ForestService
import com.almworks.jira.structure.api.forest.ForestSource
import com.almworks.jira.structure.api.forest.ForestSpec
import com.almworks.jira.structure.api.forest.VersionedForest
import com.almworks.jira.structure.api.forest.raw.ArrayForest
import com.almworks.jira.structure.api.forest.raw.Forest
import com.almworks.jira.structure.api.generator.CoreStructureGenerators
import com.almworks.jira.structure.api.generator.GeneratorManager
import com.almworks.jira.structure.api.generator.GeneratorSpec
import com.almworks.jira.structure.api.item.CoreIdentities
import com.almworks.jira.structure.api.permissions.PermissionLevel
import com.almworks.jira.structure.api.row.RowManager
import com.almworks.jira.structure.api.row.StructureRow
import com.almworks.jira.structure.api.row.TransientRow
import com.almworks.jira.structure.api.structure.Structure
import com.almworks.jira.structure.api.structure.StructureManager
import com.atlassian.jira.bc.issue.IssueService
import com.atlassian.jira.component.ComponentAccessor
import com.atlassian.jira.issue.CustomFieldManager
import com.atlassian.jira.issue.MutableIssue
import com.atlassian.jira.issue.customfields.CustomFieldType
import com.atlassian.jira.issue.fields.CustomField
import com.atlassian.jira.issue.issuetype.IssueType
import com.atlassian.jira.security.JiraAuthenticationContext
import com.atlassian.jira.security.groups.GroupManager
import com.atlassian.jira.user.ApplicationUser
import com.atlassian.jira.util.SimpleErrorCollection
import com.atlassian.plugin.Plugin
import com.atlassian.plugin.PluginAccessor
import groovy.transform.TypeChecked
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy

@TypeChecked
void verifyRead() {
    ApplicationUser actor = proxy(ApplicationUser) { Method m, Object[] args ->
        throw new AssertionError((Object) m.getName())
    }
    MutableIssue parent = issue(12L, 'ABC-12', null)
    MutableIssue child = issue(11L, 'ABC-11', parent)
    CustomFieldManager fields = proxy(CustomFieldManager) { Method m, Object[] args ->
        assert m.getName() == 'getCustomFieldObjects' && args.length == 0
        return Collections.emptyList()
    }
    List<Long> reads = new ArrayList<Long>()
    IssueService service = proxy(IssueService) { Method m, Object[] args ->
        assert m.getName() == 'getIssue' && args.length == 2 && args[0].is(actor)
        Long id = (Long) args[1]
        reads.add(id)
        if (id == 11L) return new IssueService.IssueResult(child)
        if (id == 12L) return new IssueService.IssueResult(parent)
        assert id == 13L
        return new IssueService.IssueResult(null, new SimpleErrorCollection('Issue is not visible'))
    }

    ReadResult<List<IssueRelationSnapshot>> result = DoctorLiveAccess.readIssues(service, fields, actor, [11L, 11L, 13L])
    assert reads == [11L, 13L, 12L]
    assert result.getState().name() == 'INCOMPLETE'
    assert result.getReason() == 'One or more Jira work items were not visible to the logged-in user'
    assert result.getValue()*.issueKey == ['ABC-11', 'ABC-12']
    assert result.getValue().first().nativeParentId == 12L
    assert result.getValue().first().leadingParentIds == [12L]
    assert result.getValue().last().leadingParentIds.isEmpty()

    reads.clear()
    ReadResult<List<IssueRelationSnapshot>> complete = DoctorLiveAccess.readIssues(service, fields, actor, [11L, 12L])
    assert reads == [11L, 12L]
    assert complete.complete()
    assert complete.getValue()*.issueKey == ['ABC-11', 'ABC-12']

    reads.clear()
    ReadResult<List<IssueRelationSnapshot>> anonymous = DoctorLiveAccess.readIssues(service, fields, null, [11L])
    assert anonymous.getState().name() == 'FAILED'
    assert anonymous.getReason() == 'Authenticated Jira user is required'
    assert reads.isEmpty()

    IssueService unreadable = proxy(IssueService) { Method m, Object[] args ->
        assert m.getName() == 'getIssue' && args.toList() == [actor, 11L]
        reads.add(11L)
        throw new IllegalStateException('Storage unavailable')
    }
    ReadResult<List<IssueRelationSnapshot>> failed = DoctorLiveAccess.readIssues(unreadable, fields, actor, [11L, 12L])
    assert failed.getState() == ReadState.FAILED && failed.getValue() == null
    assert failed.getReason() == 'Jira relationship read failed: IllegalStateException'
    assert reads == [11L]

    long expected = 1L
    IssueService.IssueResult restrictedResult = new IssueService.IssueResult(null, new SimpleErrorCollection('Issue is not visible'))
    IssueService limited = proxy(IssueService) { Method m, Object[] args ->
        assert m.getName() == 'getIssue' && args.length == 2 && args[0].is(actor)
        assert args[1] == expected && expected <= 100_000L
        expected++
        // The forest can refer to work items the current actor can no longer browse.
        if (args[1] == 11L) return new IssueService.IssueResult(child)
        if (args[1] == 12L) return new IssueService.IssueResult(parent)
        return restrictedResult
    }
    ReadResult<List<IssueRelationSnapshot>> capped = DoctorLiveAccess.readIssues(limited, fields, actor,
        (1L..100_001L).toList())
    assert expected == 100_001L
    assert capped.getState() == ReadState.INCOMPLETE && capped.getReason() == 'Jira relationship read reached the safety limit'
    assert capped.getValue()*.issueKey == ['ABC-11', 'ABC-12']
    println 'Doctor relationship read: complete, restricted, unauthenticated, failed and bounded reads verified'
}

@TypeChecked
void verifyCustomParents() {
    ApplicationUser actor = proxy(ApplicationUser) { Method m, Object[] args ->
        throw new AssertionError((Object) m.getName())
    }
    CustomField parentLink = customField('com.atlassian.jpo:jpo-custom-field-parent')
    CustomField epicLink = customField('com.pyxis.greenhopper.jira:gh-epic-link')
    CustomField unrelated = customField('com.atlassian.jira.plugin.system.customfieldtypes:textfield')
    CustomFieldManager fields = proxy(CustomFieldManager) { Method m, Object[] args ->
        assert m.getName() == 'getCustomFieldObjects' && args.length == 0
        return [epicLink, unrelated, parentLink]
    }
    MutableIssue epic = issue(42L, 'ABC-42', null)
    MutableIssue initiative = issue(43L, 'ABC-43', null)
    MutableIssue nativeParent = issue(41L, 'ABC-41', null, { CustomField field ->
        assert field.is(parentLink) || field.is(epicLink)
        return field.is(parentLink) ? 43L : epic
    })
    MutableIssue child = issue(40L, 'ABC-40', nativeParent, { CustomField field ->
        assert field.is(parentLink) || field.is(epicLink)
        return field.is(parentLink) ? ['ABC-43', nativeParent] : epic
    })
    MutableIssue noNativeParent = issue(44L, 'ABC-44', null, { CustomField field ->
        assert field.is(parentLink) || field.is(epicLink)
        return field.is(parentLink) ? 'ABC-99' : epic
    })
    List<Object> reads = new ArrayList<Object>()
    Map<Long, MutableIssue> byId = [40L: child, 41L: nativeParent, 42L: epic,
        43L: initiative, 44L: noNativeParent]
    IssueService service = proxy(IssueService) { Method m, Object[] args ->
        assert m.getName() == 'getIssue' && args.length == 2 && args[0].is(actor)
        Object lookup = args[1]
        reads.add(lookup)
        if (m.getParameterTypes()[1] == String) {
            if (lookup == 'ABC-43') return new IssueService.IssueResult(initiative)
            assert lookup in ['ABC-99', '   ']
            return new IssueService.IssueResult(null, new SimpleErrorCollection('Issue is not visible'))
        }
        assert m.getParameterTypes()[1] == Long && lookup instanceof Long
        assert byId.containsKey((Long) lookup)
        return new IssueService.IssueResult(byId.get((Long) lookup))
    }

    ReadResult<List<IssueRelationSnapshot>> complete = DoctorLiveAccess.readIssues(
        service, fields, actor, [null, 0L, -1L, 40L, 40L])
    assert complete.complete(): "${complete.getReason()}; lookups: ${reads}"
    assert reads == [40L, 'ABC-43', 41L, 43L, 43L, 42L]
    Map<Long, IssueRelationSnapshot> relations = new LinkedHashMap<Long, IssueRelationSnapshot>()
    for (IssueRelationSnapshot relation : complete.getValue()) relations.put(relation.issueId, relation)
    assert relations.keySet() == ([40L, 41L, 42L, 43L] as Set<Long>)
    assert relations.get(40L).nativeParentId == 41L
    assert relations.get(40L).leadingParentIds == [41L, 42L, 43L]
    assert relations.get(41L).nativeParentId == 43L
    assert relations.get(41L).leadingParentIds == [42L, 43L]

    reads.clear()
    ReadResult<List<IssueRelationSnapshot>> restricted = DoctorLiveAccess.readIssues(service, fields, actor, [44L])
    assert restricted.getState() == ReadState.INCOMPLETE: restricted.getReason()
    assert reads == [44L, 'ABC-99', 42L]
    assert restricted.getValue()*.issueId == [44L, 42L]
    IssueRelationSnapshot retained = restricted.getValue().first()
    assert retained.nativeParentId == 42L && retained.leadingParentIds == [42L]

    Object emptyParent = null
    byId.put(45L, issue(45L, 'ABC-45', null, { CustomField field ->
        assert field.is(parentLink) || field.is(epicLink)
        return field.is(parentLink) ? emptyParent : null
    }))
    for (Object raw : [[], '   ', [null, 'ABC-43']]) {
        emptyParent = raw
        reads.clear()
        ReadResult<List<IssueRelationSnapshot>> normalized = DoctorLiveAccess.readIssues(service, fields, actor, [45L])
        assert normalized.complete(): normalized.getReason()
        if (raw instanceof List && !((List<?>) raw).isEmpty()) {
            assert reads == [45L, 'ABC-43', 43L]
            assert normalized.getValue().first().leadingParentIds == [43L]
        } else {
            assert reads == (raw instanceof String ? [45L, '   '] : [45L])
            assert normalized.getValue()*.issueId == [45L]
            assert normalized.getValue().first().leadingParentIds == []
            assert normalized.getValue().first().nativeParentId == null
        }
    }
    println 'Doctor custom parents: native/Parent Link/Epic Link precedence, visibility, and ancestor deduplication checked'
}

@TypeChecked
CustomField customField(String key) {
    CustomFieldType type = proxy(CustomFieldType) { Method m, Object[] args ->
        assert m.getName() == 'getKey' && args.length == 0
        return key
    }
    return proxy(CustomField) { Method m, Object[] args ->
        assert m.getName() == 'getCustomFieldType' && args.length == 0
        return type
    }
}

@TypeChecked
MutableIssue issue(long id, String key, MutableIssue parent, Closure<?> fieldValue = null) {
    IssueType type = proxy(IssueType) { Method m, Object[] args ->
        assert args.length == 0
        if (m.getName() == 'getId') return '10001'
        assert m.getName() == 'getName'
        return 'Task'
    }
    Map<String, Object> attributes = [getId: id, getKey: key, getSummary: key, getIssueType: type,
        getProjectId: 10000L, getParentObject: parent, getUpdated: new java.sql.Timestamp(42L), toString: key]
    return proxy(MutableIssue) { Method m, Object[] args ->
        if (m.getName() == 'getCustomFieldValue') {
            assert args.length == 1 && args[0] instanceof CustomField
            return fieldValue?.call((CustomField) args[0])
        }
        assert args.length == 0 && attributes.containsKey(m.getName())
        return attributes.get(m.getName())
    }
}

@TypeChecked
<T> T proxy(Class<T> api, Closure<?> route) {
    InvocationHandler handler = { Object receiver, Method m, Object[] args ->
        return route.call(m, args == null ? new Object[0] : args)
    } as InvocationHandler
    return api.cast(Proxy.newProxyInstance(api.classLoader, [api] as Class[], handler))
}

@TypeChecked
final class DoctorBrokenTopology implements Forest {
    private final Forest delegate
    DoctorBrokenTopology(Forest delegate) { this.delegate = delegate }
    @Override int size() { delegate.size() }
    @Override long getRow(int index) { delegate.getRow(index) }
    @Override int getDepth(int index) { delegate.getDepth(index) }
    @Override int getParentIndex(int index) { index == 1 ? size() : -1 }
}

@TypeChecked
void verifyForest() {
    ArrayForest data = new ArrayForest(new LongArray([21L, 22L] as long[]), new IntArray([0, 1] as int[])).makeImmutable()
    boolean corruptParentIndex = false
    Forest inconsistent = new DoctorBrokenTopology(data)
    ForestSource forest = proxy(ForestSource) { Method method, Object[] args ->
        assert method.getName() == 'getLatest' && args.length == 0
        return new VersionedForest(corruptParentIndex ? inconsistent : data, VersionedForest.EMPTY.getVersion())
    }
    ForestService forests = proxy(ForestService) { Method method, Object[] args ->
        assert method.getName() == 'getForestSource' && args.toList() == [ForestSpec.structure(7L)]
        return forest
    }
    List<Long> readIds = new ArrayList<Long>()
    boolean orphanedCreator = false
    RowManager rows = proxy(RowManager) { Method method, Object[] args ->
        assert method.getName() == 'getRow' && args.length == 1
        long rowId = (Long) args[0]
        assert rowId == 21L || rowId == 22L
        readIds.add(rowId)
        StructureRow row = proxy(StructureRow) { Method rowMethod, Object[] rowArgs ->
            assert rowMethod.getName() == 'getItemId' && rowArgs.length == 0
            return CoreIdentities.issue(rowId + 100L)
        }
        return orphanedCreator && rowId == 22L ? new TransientRow(row, 99L, 220L) : row
    }
    List<String> access = new ArrayList<String>()
    StructureManager manager = proxy(StructureManager) { Method method, Object[] args ->
        assert method.getName() == 'getStructure' && args.length == 2 && args[1] == PermissionLevel.VIEW
        assert args[0] == 7L || args[0] == 8L
        access.add('permission')
        if (args[0] == 8L) throw new IllegalStateException('Structure is unavailable')
        return proxy(Structure) { Method ignored, Object[] ignoredArgs ->
            throw new AssertionError((Object) ignored.getName())
        }
    }
    StructureComponents components = proxy(StructureComponents) { Method method, Object[] args ->
        assert args.length == 0
        switch (method.getName()) {
        case 'getStructureManager': return manager
        case 'getForestService': access.add('forest'); return forests
        case 'getRowManager': return rows
        default: throw new AssertionError((Object) method.getName())
        }
    }
    JiraAuthenticationContext auth = proxy(JiraAuthenticationContext) { Method method, Object[] args ->
        assert method.getName() == 'getLoggedInUser' && args.length == 0
        return null
    }
    ComponentAccessor.Worker worker = proxy(ComponentAccessor.Worker) { Method method, Object[] args ->
        assert method.getName() == 'getComponent' && args.toList() == [JiraAuthenticationContext]
        return auth
    }
    ComponentAccessor.Worker previous = ComponentAccessor.initialiseWorker(worker)
    try {
        ReadResult<StructureSnapshot> result = DoctorLiveAccess.readStructure(components, 7L)
        assert result.complete(): result.getReason()
        assert access == ['permission', 'forest']
        assert readIds == [21L, 22L]
        List<OccurrenceSnapshot> occurrences = result.getValue().getOccurrences()
        assert occurrences*.issueId == [121L, 122L]
        assert occurrences*.depth == [0, 1]

        orphanedCreator = true
        access.clear()
        readIds.clear()
        ReadResult<StructureSnapshot> partial = DoctorLiveAccess.readStructure(components, 7L)
        assert partial.getState().name() == 'INCOMPLETE'
        assert partial.getReason().contains('1 transient creator reference(s) could not be resolved')
        assert access == ['permission', 'forest'] && readIds == [21L, 22L]
        List<OccurrenceSnapshot> retained = partial.getValue().getOccurrences()
        assert retained*.issueId == [121L, 122L]
        assert retained*.provenance == ['PERMANENT', 'UNKNOWN']
        assert retained.first().provenanceComplete && !retained.last().provenanceComplete
        assert retained.last().creatorId == null

        orphanedCreator = false
        corruptParentIndex = true
        ReadResult<StructureSnapshot> topology = DoctorLiveAccess.readStructure(components, 7L)
        assert topology.getState() == ReadState.INCOMPLETE && !topology.getValue().complete: topology.getReason()
        assert topology.getReason() == 'Structure snapshot has incomplete generator or provenance data'
        assert topology.getValue().occurrences*.issueId == [121L, 122L]
        assert topology.getValue().occurrences*.parentPath == [[], []]
        corruptParentIndex = false

        access.clear()
        readIds.clear()
        ReadResult<StructureSnapshot> denied = DoctorLiveAccess.readStructure(components, 8L)
        assert denied.getState().name() == 'FAILED'
        assert access == ['permission'] && readIds.isEmpty()
    } finally {
        ComponentAccessor.initialiseWorker(previous)
    }
    println 'Doctor forest read: hierarchy retained and permission checked before accessing data'
}

@TypeChecked
void verifyGeneratorRead(boolean readable, boolean creatorPreviouslyRemoved = false,
                         String moduleKey = CoreStructureGenerators.EXTENDER_LINKS,
                         String expectedType = 'EXTENDER', String expectedProvenance = 'JIRA_LINK',
                         boolean firstGeneratorAtRoot = false) {
    ArrayForest data = new ArrayForest(
        new LongArray((firstGeneratorAtRoot ? [31L, 30L, 32L, 33L, 34L] : [30L, 31L, 32L, 33L, 34L]) as long[]),
        new IntArray((firstGeneratorAtRoot ? [0, 0, 1, 1, 2] : [0, 1, 2, 1, 2]) as int[])).makeImmutable()
    ForestSource source = proxy(ForestSource) { Method method, Object[] args ->
        assert method.getName() == 'getLatest' && args.length == 0
        return new VersionedForest(data, VersionedForest.EMPTY.getVersion())
    }
    ForestService forests = proxy(ForestService) { Method method, Object[] args ->
        assert method.getName() == 'getForestSource' && args.toList() == [ForestSpec.structure(7L)]
        return source
    }
    RowManager rows = proxy(RowManager) { Method method, Object[] args ->
        assert method.getName() == 'getRow' && args.length == 1
        long rowId = (Long) args[0]
        assert rowId >= 30L && rowId <= 34L
        boolean creator = rowId == 31L || rowId == 33L
        StructureRow row = proxy(StructureRow) { Method member, Object[] rowArgs ->
            assert member.getName() == 'getItemId' && rowArgs.length == 0
            return creator ? CoreIdentities.generator(71L) : CoreIdentities.issue(rowId == 30L ? 130L : 132L)
        }
        if (rowId == 32L) return new TransientRow(row, 31L, 320L)
        if (rowId == 34L) return new TransientRow(row, creatorPreviouslyRemoved ? 72L : 71L, 340L)
        return row
    }
    List<Long> reads = new ArrayList<Long>()
    Map<String, Object> parameters = [:]
    if (moduleKey == CoreStructureGenerators.EXTENDER_LINKS) parameters.put('linkType', 'Blocks')
    if (moduleKey in [CoreStructureGenerators.INSERTER_JQL, CoreStructureGenerators.FILTER_JQL]) {
        parameters.put('jql', 'project = ABC')
    }
    GeneratorManager generators = proxy(GeneratorManager) { Method method, Object[] args ->
        assert method.getName() == 'getGenerator' && args.toList() == [71L]
        reads.add((Long) args[0])
        if (!readable) throw new IllegalStateException('Definition unavailable')
        return new GeneratorSpec(moduleKey, parameters, 7L)
    }
    StructureManager manager = proxy(StructureManager) { Method method, Object[] args ->
        assert method.getName() == 'getStructure' && args.toList() == [7L, PermissionLevel.VIEW]
        return proxy(Structure) { Method ignored, Object[] ignoredArgs ->
            throw new AssertionError((Object) ignored.getName())
        }
    }
    StructureComponents components = proxy(StructureComponents) { Method method, Object[] args ->
        assert args.length == 0
        switch (method.getName()) {
        case 'getStructureManager': return manager
        case 'getForestService': return forests
        case 'getRowManager': return rows
        case 'getGeneratorManager': return generators
        default: throw new AssertionError((Object) method.getName())
        }
    }
    JiraAuthenticationContext auth = proxy(JiraAuthenticationContext) { Method method, Object[] args ->
        assert method.getName() == 'getLoggedInUser' && args.length == 0
        return null
    }
    ComponentAccessor.Worker worker = proxy(ComponentAccessor.Worker) { Method method, Object[] args ->
        assert method.getName() == 'getComponent' && args.toList() == [JiraAuthenticationContext]
        return auth
    }
    ComponentAccessor.Worker previous = ComponentAccessor.initialiseWorker(worker)
    ReadResult<StructureSnapshot> result
    try {
        result = DoctorLiveAccess.readStructure(components, 7L)
    } finally {
        ComponentAccessor.initialiseWorker(previous)
    }
    assert reads == [71L]: result.getReason()
    assert result.getState() == (readable && !creatorPreviouslyRemoved ? ReadState.COMPLETE : ReadState.INCOMPLETE): result.getReason()
    StructureSnapshot snapshot = result.getValue()
    List<OccurrenceSnapshot> occurrences = snapshot.getOccurrences()
    assert occurrences*.issueId == [130L, 132L, 132L]
    assert occurrences*.rowId == ['30', '32', '34']
    assert occurrences*.parentPath == [[], [130L], [130L]]
    assert occurrences*.parentIssueId == [null, 130L, 130L]
    assert occurrences*.position == (firstGeneratorAtRoot ? [1, 2, 4] : [0, 2, 4])
    assert occurrences*.depth == (firstGeneratorAtRoot ? [0, 1, 2] : [0, 2, 2])
    assert occurrences.get(1).occurrenceId != occurrences.get(2).occurrenceId
    assert occurrences*.creatorId == [null, '71', creatorPreviouslyRemoved ? null : '71']
    assert occurrences*.provenanceComplete == [true, readable, readable && !creatorPreviouslyRemoved]
    String expected = readable ? expectedProvenance : 'UNKNOWN'
    assert occurrences*.provenance == ['PERMANENT', expected, creatorPreviouslyRemoved ? 'UNKNOWN' : expected]
    if (readable) {
        assert snapshot.generators*.generatorId == [71L]
        GeneratorSnapshot definition = snapshot.generators.first()
        assert definition.moduleKey == moduleKey && definition.type == expectedType
        assert definition.order == (firstGeneratorAtRoot ? 0 : 1) && definition.enabled
        assert definition.parameters == parameters && definition.complete
    } else {
        String reason = 'Structure snapshot is incomplete: ' +
            (creatorPreviouslyRemoved ? '1 transient creator reference(s) could not be resolved; ' : '') +
            '1 generator definition(s) could not be read'
        assert result.getReason() == reason
        assert snapshot.generators.isEmpty()
    }
    println "Doctor generator read: ${readable ? 'visible definition retains provenance' : 'unreadable definition retains the row without claiming provenance'}"
}

@TypeChecked
void verifyHierarchyDiscovery() {
    String hierarchyApi = 'com.atlassian.rm.portfolio.publicapi.hierarchy.ExportedHierarchyLevelApi'
    List<String> calls = new ArrayList<String>()
    // The offline runner does not ship the Roadmaps API. Exercise the real
    // plugin discovery boundary without substituting a look-alike service.
    ClassLoader loader = new ClassLoader(null) {
        @Override
        Class<?> loadClass(String name) throws ClassNotFoundException {
            assert name == hierarchyApi
            calls.add(name)
            throw new ClassNotFoundException(name)
        }
    }
    Plugin roadmaps = proxy(Plugin) { Method m, Object[] args ->
        assert m.getName() == 'getClassLoader' && args.length == 0
        calls.add(m.getName())
        return loader
    }
    boolean installed = false
    PluginAccessor plugins = proxy(PluginAccessor) { Method m, Object[] args ->
        assert m.getName() == 'getPlugin' && args.toList() == ['com.atlassian.jpo']
        calls.add((String) args[0])
        return installed ? roadmaps : null
    }
    ComponentAccessor.Worker worker = proxy(ComponentAccessor.Worker) { Method m, Object[] args ->
        assert m.getName() == 'getComponent' && args.toList() == [PluginAccessor]
        return plugins
    }
    ComponentAccessor.Worker previous = ComponentAccessor.initialiseWorker(worker)
    try {
        ReadResult<HierarchySnapshot> missing = DoctorLiveAccess.readHierarchy()
        assert calls == ['com.atlassian.jpo']
        assert missing.getState() == ReadState.UNAVAILABLE && missing.getValue() == null
        assert missing.getReason() == 'Advanced Roadmaps hierarchy API is unavailable'

        installed = true
        calls.clear()
        ReadResult<HierarchySnapshot> failed = DoctorLiveAccess.readHierarchy()
        assert calls == ['com.atlassian.jpo', 'getClassLoader', hierarchyApi]
        assert failed.getState() == ReadState.FAILED && failed.getValue() == null
        assert failed.getReason() == 'Jira hierarchy read failed: ClassNotFoundException'
    } finally {
        ComponentAccessor.initialiseWorker(previous)
    }
    println 'Doctor hierarchy discovery: absent plugin and unloadable API produce distinct read states'
}

// Only the exported method shapes are modeled; Jira's ComponentAccessor and the
// Doctor's OSGi search, fallback paging, projection and authorization run unchanged.
interface DoctorBundledPlugin extends Plugin {
    DoctorServiceBundle getBundle()
}

@TypeChecked
final class DoctorServiceBundle {
    DoctorServiceContext bundleContext
}

@TypeChecked
final class DoctorServiceReference {
    DoctorServiceBundle bundle
    Object service
}

@TypeChecked
final class DoctorServiceContext {
    Object references
    final List<DoctorServiceReference> acquisitions = []
    final List<DoctorServiceReference> releases = []

    Object getAllServiceReferences(String filterClass, String filter) {
        assert filterClass == null && filter == null
        return references
    }

    Object getService(DoctorServiceReference reference) {
        acquisitions.add(reference)
        return reference.service
    }

    boolean ungetService(DoctorServiceReference reference) {
        releases.add(reference)
        return true
    }
}

@TypeChecked
final class DoctorHierarchyService {
    final List<Integer> pages = []
    long total = 2L
    boolean zeroBased
    List<DoctorHierarchyRecord> levels = []

    long count() { total }

    boolean nullFirstPage

    Collection<DoctorHierarchyRecord> findAll(int page, int size) {
        assert size == total
        pages.add(page)
        if (zeroBased && page == 1) throw new IndexOutOfBoundsException('No second page')
        if (nullFirstPage && page == 1) return null
        return levels
    }
}

@TypeChecked
final class DoctorHierarchyRecord {
    Integer rank
    String label
    List<Long> assignments

    DoctorPartialValue<Integer> getId() { new DoctorPartialValue<Integer>(rank) }
    DoctorPartialValue<String> getTitle() { label == null ? null : new DoctorPartialValue<String>(label) }
    DoctorPartialValue<List<Long>> getIssueTypeIds() { new DoctorPartialValue<List<Long>>(assignments) }
}

@TypeChecked
final class DoctorPartialValue<T> {
    private final T value

    DoctorPartialValue(T value) { this.value = value }

    T or(T fallback) { value == null ? fallback : value }
}

interface DoctorAutomationConfigService {}

final class DoctorTenant {
    public static final Object GLOBAL_TENANT = new Object()
}

@TypeChecked
final class DoctorAutomationFilter {
    final Long ruleId
    final java.time.Instant from
    final java.time.Instant to

    DoctorAutomationFilter(Set<?> issues, Long ruleId, Set<?> statuses, java.time.LocalDate firstDay,
                           java.time.LocalDate lastDay, java.time.Instant from, java.time.Instant to) {
        assert issues.isEmpty() && statuses.isEmpty() && firstDay == null && lastDay == null
        this.ruleId = ruleId
        this.from = from
        this.to = to
    }
}

@TypeChecked
final class DoctorSpringContext {
    Map<String, DoctorAutomationConfigService> beans = [:]
    int lookups

    Map<String, DoctorAutomationConfigService> getBeansOfType(Class<?> type, boolean includePrototypes,
                                                              boolean allowEagerInit) {
        assert type == DoctorAutomationConfigService && !includePrototypes && !allowEagerInit
        lookups++
        return beans
    }
}

@TypeChecked
final class DoctorPlatformServices extends ClassLoader {
    static final String HIERARCHY_API = 'com.atlassian.rm.portfolio.publicapi.hierarchy.ExportedHierarchyLevelApi'
    static final String AUTOMATION_CONFIG = 'com.codebarrel.automation.api.service.AutomationConfigService'
    final List<String> loaded = []
    final List<String> pluginLookups = []
    final DoctorServiceContext context = new DoctorServiceContext()
    final DoctorServiceBundle bundle = new DoctorServiceBundle(bundleContext: context)
    final DoctorHierarchyService hierarchy = new DoctorHierarchyService()
    final DoctorAutomationConfigService automation = new DoctorAutomationConfigService() {}
    boolean useDirectService
    boolean bundleExported = true
    boolean administrator = true
    Class<?> configType = DoctorAutomationConfigService
    ApplicationUser actor

    @Override
    Class<?> loadClass(String name) throws ClassNotFoundException {
        loaded.add(name)
        switch (name) {
            case HIERARCHY_API: return DoctorHierarchyService
            case AUTOMATION_CONFIG: return configType
            case 'org.springframework.context.ApplicationContext': return DoctorSpringContext
            case 'com.codebarrel.jira.NativeTenant': return DoctorTenant
            case 'com.codebarrel.automation.api.audit.AuditItemFilter': return DoctorAutomationFilter
            default: throw new ClassNotFoundException(name)
        }
    }
}

@TypeChecked
void verifyExportedServices() {
    DoctorPlatformServices platform = new DoctorPlatformServices()
    ApplicationUser actor = proxy(ApplicationUser) { Method m, Object[] args ->
        throw new AssertionError((Object) m.getName())
    }
    platform.actor = actor
    Plugin plugin = proxy(DoctorBundledPlugin) { Method m, Object[] args ->
        assert args.length == 0
        if (m.name == 'getClassLoader') return platform
        assert m.name == 'getBundle'
        return platform.bundleExported ? platform.bundle : null
    }
    PluginAccessor plugins = proxy(PluginAccessor) { Method m, Object[] args ->
        assert m.name == 'getPlugin' && args.length == 1
        assert args[0] in ['com.atlassian.jpo', 'com.codebarrel.addons.automation']
        platform.pluginLookups.add((String) args[0])
        return plugin
    }
    JiraAuthenticationContext auth = proxy(JiraAuthenticationContext) { Method m, Object[] args ->
        assert m.name == 'getLoggedInUser' && args.length == 0
        return platform.actor
    }
    GroupManager groups = proxy(GroupManager) { Method m, Object[] args ->
        assert m.name == 'isUserInGroup' && args.length == 2 && args[0].is(actor)
        assert args[1] == 'jira-administrators'
        return platform.administrator
    }
    Map<Class<?>, Object> components = [:]
    components.put(PluginAccessor, plugins)
    components.put(JiraAuthenticationContext, auth)
    components.put(GroupManager, groups)
    ComponentAccessor.Worker worker = proxy(ComponentAccessor.Worker) { Method m, Object[] args ->
        assert args.length == 1 && args[0] instanceof Class
        if (m.name == 'getOSGiComponentInstanceOfType') {
            if (args[0] == DoctorHierarchyService) return platform.useDirectService ? platform.hierarchy : null
            assert args[0] == platform.configType
            return null
        }
        assert m.name == 'getComponent' && components.containsKey(args[0])
        return components.get(args[0])
    }
    ComponentAccessor.Worker previous = ComponentAccessor.initialiseWorker(worker)
    try {
        verifyHierarchyService(platform)
        verifyAutomationService(platform, actor)
    } finally {
        ComponentAccessor.initialiseWorker(previous)
    }
}

@TypeChecked
void verifyHierarchyService(DoctorPlatformServices platform) {
    DoctorHierarchyService service = platform.hierarchy
    service.levels = [new DoctorHierarchyRecord(rank: 0, label: 'Task', assignments: [101L]),
        new DoctorHierarchyRecord(rank: 1, label: 'Epic', assignments: [111L, 110L, 111L])]
    platform.useDirectService = true
    ReadResult<HierarchySnapshot> direct = DoctorLiveAccess.readHierarchy()
    assert direct.getState() == ReadState.COMPLETE && direct.getReason() == null
    assert service.pages == [1]
    assert direct.getValue().levels*.name == ['Epic', 'Task']
    assert direct.getValue().levels*.levelId == ['1', '0']
    assert direct.getValue().levels*.issueTypeIds == [[110L, 111L], [101L]]
    assert platform.context.acquisitions.isEmpty()

    platform.useDirectService = false
    platform.bundleExported = false
    ReadResult<HierarchySnapshot> noBundle = DoctorLiveAccess.readHierarchy()
    assert noBundle.getState() == ReadState.UNAVAILABLE && noBundle.getValue() == null
    assert noBundle.getReason() == 'Advanced Roadmaps hierarchy API is unavailable'
    assert platform.context.acquisitions.isEmpty() && platform.context.releases.isEmpty()
    platform.bundleExported = true
    platform.bundle.bundleContext = null
    assert DoctorLiveAccess.readHierarchy().getState() == ReadState.UNAVAILABLE
    platform.bundle.bundleContext = platform.context
    assert DoctorLiveAccess.readHierarchy().getState() == ReadState.UNAVAILABLE // OSGi returns null for no matches.
    DoctorServiceReference foreign = new DoctorServiceReference(bundle: new DoctorServiceBundle(), service: service)
    DoctorServiceReference expired = new DoctorServiceReference(bundle: platform.bundle)
    DoctorServiceReference unrelated = new DoctorServiceReference(bundle: platform.bundle, service: new Object())
    DoctorServiceReference usable = new DoctorServiceReference(bundle: platform.bundle, service: service)
    platform.context.references = [foreign, expired, unrelated, usable] as DoctorServiceReference[]
    service.pages.clear()
    service.zeroBased = true
    ReadResult<HierarchySnapshot> fallback = DoctorLiveAccess.readHierarchy()
    assert fallback.complete() && fallback.getValue().fingerprint == direct.getValue().fingerprint
    assert service.pages == [1, 0]
    assert platform.context.acquisitions == [expired, unrelated, usable]
    assert platform.context.releases == [unrelated, usable]

    platform.context.references = [foreign, usable]
    platform.context.acquisitions.clear()
    platform.context.releases.clear()
    assert DoctorLiveAccess.readHierarchy().getValue()?.fingerprint == direct.getValue().fingerprint
    assert platform.context.acquisitions == [usable]
    assert platform.context.releases == [usable]

    platform.useDirectService = true
    service.pages.clear()
    service.zeroBased = false
    service.nullFirstPage = true
    ReadResult<HierarchySnapshot> emptyFirstPage = DoctorLiveAccess.readHierarchy()
    assert emptyFirstPage.complete() && emptyFirstPage.getValue().fingerprint == direct.getValue().fingerprint
    assert service.pages == [1, 0]
    service.nullFirstPage = false
    service.pages.clear()
    for (long invalidCount : [0L, 1001L]) {
        service.total = invalidCount
        ReadResult<HierarchySnapshot> failed = DoctorLiveAccess.readHierarchy()
        assert failed.getState() == ReadState.FAILED && failed.getValue() == null
        assert failed.getReason() == 'Jira hierarchy level count is outside the supported range'
        assert service.pages.isEmpty()
    }
    service.total = 3L // Simulate a concurrent change between the count and page reads.
    ReadResult<HierarchySnapshot> shortRead = DoctorLiveAccess.readHierarchy()
    assert shortRead.getState() == ReadState.INCOMPLETE && shortRead.getValue() == null
    assert shortRead.getReason() == 'Jira hierarchy read was not complete' && service.pages == [1, 0]
    service.total = 2L
    service.levels.last().label = null
    ReadResult<HierarchySnapshot> invalid = DoctorLiveAccess.readHierarchy()
    assert invalid.getState() == ReadState.FAILED && invalid.getValue() == null
    assert invalid.getReason() == 'Jira hierarchy read failed: IllegalArgumentException'
    assert !platform.pluginLookups.isEmpty() && platform.pluginLookups.toSet() == (['com.atlassian.jpo'] as Set)
    platform.useDirectService = false
}

@TypeChecked
void verifyAutomationService(DoctorPlatformServices platform, ApplicationUser actor) {
    Closure<String> reader = { Object service, Object tenant ->
        assert service.is(platform.automation) && tenant.is(DoctorTenant.GLOBAL_TENANT)
        return 'read-only snapshot'
    }
    platform.actor = null
    platform.loaded.clear()
    platform.pluginLookups.clear()
    for (ApplicationUser user : ([null, actor] as List<ApplicationUser>)) {
        platform.actor = user
        platform.administrator = false
        try {
            DoctorLiveAccess.withAutomationService(DoctorPlatformServices.AUTOMATION_CONFIG, reader)
            assert false: 'Unauthorized caller reached Automation'
        } catch (SecurityException expected) {
            assert expected.message == 'Jira administrators only'
        }
    }
    assert platform.loaded.isEmpty() && platform.pluginLookups.isEmpty()
    platform.administrator = true
    try {
        DoctorLiveAccess.withAutomationService('java.lang.Object', reader)
        assert false: 'Unlisted API was accepted'
    } catch (IllegalArgumentException expected) {
        assert expected.message == 'Unsupported read API'
    }
    assert platform.loaded.isEmpty() && platform.pluginLookups.isEmpty()

    DoctorSpringContext spring = new DoctorSpringContext()
    DoctorServiceReference reference = new DoctorServiceReference(bundle: platform.bundle, service: spring)
    DoctorServiceReference unrelated = new DoctorServiceReference(bundle: platform.bundle, service: new Object())
    platform.context.references = [unrelated] as DoctorServiceReference[]
    platform.context.acquisitions.clear()
    platform.context.releases.clear()
    assert DoctorLiveAccess.withAutomationService(DoctorPlatformServices.AUTOMATION_CONFIG, reader) == null
    assert platform.context.acquisitions == [unrelated] && platform.context.releases == [unrelated]

    platform.context.references = [reference] as DoctorServiceReference[]
    platform.context.acquisitions.clear()
    platform.context.releases.clear()
    assert DoctorLiveAccess.withAutomationService(DoctorPlatformServices.AUTOMATION_CONFIG, reader) == null
    spring.beans.put('automationConfig', platform.automation)
    assert DoctorLiveAccess.withAutomationService(DoctorPlatformServices.AUTOMATION_CONFIG, reader) == 'read-only snapshot'
    spring.beans.put('otherConfig', new DoctorAutomationConfigService() {})
    try {
        DoctorLiveAccess.withAutomationService(DoctorPlatformServices.AUTOMATION_CONFIG, reader)
        assert false: 'Ambiguous Automation beans cannot be used for a read'
    } catch (IllegalStateException expected) {
        assert expected.message == 'Ambiguous Automation service'
    }
    assert spring.lookups == 3
    assert platform.context.acquisitions == [reference, reference, reference]
    assert platform.context.releases == platform.context.acquisitions

    java.time.Instant start = java.time.Instant.parse('2026-04-10T00:00:00Z')
    java.time.Instant end = java.time.Instant.parse('2026-04-11T00:00:00Z')
    DoctorAutomationFilter filter = (DoctorAutomationFilter) DoctorLiveAccess.automationAuditFilter(345L, start, end)
    assert filter.ruleId == 345L && filter.from == start && filter.to == end
    assert platform.pluginLookups == Collections.nCopies(6, 'com.codebarrel.addons.automation')

    // Simulate a service from a separate loader with the same exported API name.
    String source = 'package com.codebarrel.automation.api.service; class AutomationConfigService {}'
    GroovyClassLoader firstLoader = new GroovyClassLoader(DoctorPlatformServices.classLoader)
    GroovyClassLoader secondLoader = new GroovyClassLoader(DoctorPlatformServices.classLoader)
    try {
        platform.configType = firstLoader.parseClass(source)
        Object reboundService = secondLoader.parseClass(source).getDeclaredConstructor().newInstance()
        assert !platform.configType.isInstance(reboundService)
        DoctorServiceReference rebound = new DoctorServiceReference(bundle: platform.bundle, service: reboundService)
        platform.context.references = [rebound] as DoctorServiceReference[]
        platform.context.acquisitions.clear()
        platform.context.releases.clear()
        assert DoctorLiveAccess.withAutomationService(DoctorPlatformServices.AUTOMATION_CONFIG, { Object selected, Object tenant ->
            assert selected.is(reboundService) && tenant.is(DoctorTenant.GLOBAL_TENANT)
            return 'matching exported name'
        }) == 'matching exported name'
        assert platform.context.acquisitions == [rebound] && platform.context.releases == [rebound]
    } finally {
        platform.configType = DoctorAutomationConfigService
        firstLoader.close()
        secondLoader.close()
    }
    println 'Doctor plugin discovery: OSGi ownership, paging, authorized Automation read and release verified'
}

verifyRead()
verifyCustomParents()
verifyHierarchyDiscovery()
verifyExportedServices()
verifyForest()
verifyGeneratorRead(true)
verifyGeneratorRead(false)
verifyGeneratorRead(false, true)
verifyGeneratorRead(true, false, CoreStructureGenerators.EXTENDER_PORTFOLIO_CHILDREN, 'EXTENDER', 'ADVANCED_ROADMAPS')
verifyGeneratorRead(true, false, CoreStructureGenerators.INSERTER_JQL, 'INSERTER', 'GENERATOR')
verifyGeneratorRead(true, false, CoreStructureGenerators.FILTER_JQL, 'FILTER', 'GENERATOR')
verifyGeneratorRead(true, false, 'synthetic:duplicates-filter', 'DUPLICATES_FILTER', 'GENERATOR', true)
verifyGeneratorRead(true, false, 'synthetic:roadmap-reconcile', 'OTHER', 'ADVANCED_ROADMAPS')