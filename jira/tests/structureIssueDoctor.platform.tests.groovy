import com.atlassian.jira.bc.issue.IssueService
import com.atlassian.jira.issue.CustomFieldManager
import com.atlassian.jira.issue.MutableIssue
import com.atlassian.jira.issue.issuetype.IssueType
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

verifyRead()