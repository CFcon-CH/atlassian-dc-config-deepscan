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
import com.atlassian.jira.issue.issuetype.IssueType
import com.atlassian.jira.security.JiraAuthenticationContext
import com.atlassian.jira.user.ApplicationUser
import com.atlassian.jira.util.SimpleErrorCollection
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
MutableIssue issue(long id, String key, MutableIssue parent) {
    IssueType type = proxy(IssueType) { Method m, Object[] args ->
        assert args.length == 0
        if (m.getName() == 'getId') return '10001'
        assert m.getName() == 'getName'
        return 'Task'
    }
    Map<String, Object> attributes = [getId: id, getKey: key, getSummary: key, getIssueType: type,
        getProjectId: 10000L, getParentObject: parent, getUpdated: new java.sql.Timestamp(42L)]
    return proxy(MutableIssue) { Method m, Object[] args ->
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
    ArrayForest data = new ArrayForest(new LongArray([31L, 32L] as long[]), new IntArray([0, 1] as int[])).makeImmutable()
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
        assert args[0] == 31L || args[0] == 32L
        boolean creator = args[0] == 31L
        StructureRow row = proxy(StructureRow) { Method member, Object[] rowArgs ->
            assert member.getName() == 'getItemId' && rowArgs.length == 0
            return creator ? CoreIdentities.generator(71L) : CoreIdentities.issue(132L)
        }
        return creator ? row : new TransientRow(row, 31L, 320L)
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
    assert result.complete() == readable: result.getReason()
    StructureSnapshot snapshot = result.getValue()
    assert snapshot.getOccurrences()*.issueId == [132L]
    OccurrenceSnapshot occurrence = snapshot.getOccurrences().first()
    assert occurrence.creatorId == '71' && occurrence.provenanceComplete == readable
    if (readable) {
        assert occurrence.provenance == 'JIRA_LINK'
        assert snapshot.generators*.generatorId == [71L]
        GeneratorSnapshot definition = snapshot.generators.first()
        assert definition.moduleKey == moduleKey && definition.type == 'EXTENDER'
        assert definition.parameters == parameters && definition.complete
    } else {
        assert result.getReason() == 'Structure snapshot is incomplete: 1 generator definition(s) could not be read'
        assert occurrence.provenance == 'UNKNOWN' && snapshot.generators.isEmpty()
    }
    println "Doctor generator read: ${readable ? 'visible definition retains provenance' : 'unreadable definition retains the row without claiming provenance'}"
}

verifyRead()
verifyForest()
verifyGeneratorRead(true)
verifyGeneratorRead(false)