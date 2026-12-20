import com.almworks.integers.IntArray
import com.almworks.integers.LongArray
import com.almworks.jira.structure.api.StructureComponents
import com.almworks.jira.structure.api.forest.ForestService
import com.almworks.jira.structure.api.forest.ForestSource
import com.almworks.jira.structure.api.forest.ForestSpec
import com.almworks.jira.structure.api.forest.VersionedForest
import com.almworks.jira.structure.api.forest.raw.ArrayForest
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
    println 'Doctor relationship read: complete, restricted, and unauthenticated cases behaved as specified'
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
            assert lookup == 'ABC-99'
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
void verifyForest() {
    ArrayForest data = new ArrayForest(new LongArray([21L, 22L] as long[]), new IntArray([0, 1] as int[])).makeImmutable()
    ForestSource forest = proxy(ForestSource) { Method method, Object[] args ->
        assert method.getName() == 'getLatest' && args.length == 0
        return new VersionedForest(data, VersionedForest.EMPTY.getVersion())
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
void verifyGeneratorRead(boolean readable) {
    ArrayForest data = new ArrayForest(
        new LongArray([30L, 31L, 32L, 33L, 34L] as long[]),
        new IntArray([0, 1, 2, 1, 2] as int[])).makeImmutable()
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
        if (rowId == 34L) return new TransientRow(row, 71L, 340L)
        return row
    }
    List<Long> reads = new ArrayList<Long>()
    String moduleKey = CoreStructureGenerators.EXTENDER_LINKS
    Map<String, Object> parameters = [linkType: 'Blocks']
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
    assert result.getState() == (readable ? ReadState.COMPLETE : ReadState.INCOMPLETE): result.getReason()
    StructureSnapshot snapshot = result.getValue()
    List<OccurrenceSnapshot> occurrences = snapshot.getOccurrences()
    assert occurrences*.issueId == [130L, 132L, 132L]
    assert occurrences*.rowId == ['30', '32', '34']
    assert occurrences*.parentPath == [[], [130L], [130L]]
    assert occurrences*.parentIssueId == [null, 130L, 130L]
    assert occurrences*.position == [0, 2, 4]
    assert occurrences*.depth == [0, 2, 2]
    assert occurrences.get(1).occurrenceId != occurrences.get(2).occurrenceId
    assert occurrences*.creatorId == [null, '71', '71']
    assert occurrences*.provenanceComplete == [true, readable, readable]
    String expected = readable ? 'JIRA_LINK' : 'UNKNOWN'
    assert occurrences*.provenance == ['PERMANENT', expected, expected]
    if (readable) {
        assert snapshot.generators*.generatorId == [71L]
        GeneratorSnapshot definition = snapshot.generators.first()
        assert definition.moduleKey == moduleKey && definition.type == 'EXTENDER'
        assert definition.order == 1 && definition.enabled
        assert definition.parameters == parameters && definition.complete
    } else {
        assert result.getReason() == 'Structure snapshot is incomplete: 1 generator definition(s) could not be read'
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

verifyRead()
verifyCustomParents()
verifyHierarchyDiscovery()
verifyForest()
verifyGeneratorRead(true)
verifyGeneratorRead(false)