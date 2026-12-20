import structuredoctor.*
import groovy.json.JsonSlurper
import java.time.Instant

// Synthetic service contracts, no Jira access or rule execution.
def now = Instant.parse('2026-09-20T12:00:00Z')
def tenant = new Expando(environment: 'test')
def rule = new JsonSlurper().parse(new File('jira/tests/fixtures/structuredoctor/automation-rules-official.json')).rules[0]
def calls = []
def ruleService = new Expando(getRules: { context, project -> calls << project; [rule] })
def detail = [id: 10L, objectItem: [id: 9001L], created: Date.from(now.minusSeconds(60)),
    category: 'SUCCESS', globalAssociatedItems: [[id: '201', typeName: 'issue']], componentChanges: []]
def auditService = new Expando(
    getAuditLogRetentionPeriodDays: { env -> 90 },
    getItems: { context, filter, offset, limit -> [items: offset == 0 ? [[id: 10L]] : [], total: 1L] },
    getItem: { context, filter, id -> Optional.of(detail) })
def connection = { String api, Closure reader -> reader.call(api.endsWith('AuditService') ? auditService : ruleService, tenant) }
def filters = []
def filterFactory = { Long id, Instant from, Instant to -> filters << [id, from, to]; [ruleId: id] }
def provider = new DcAutomationProvider(connection, filterFactory, { now }, 10)
def scope = new AnalysisScope(projectIds: [101L, 102L], issueTypeIds: [], fieldIds: [], linkTypeIds: [])
def rules = provider.readRules(scope)
assert rules.complete()
assert calls == ['101', '102']
assert rules.value*.ruleId == [9001L]
assert !rules.value[0].complete // ScriptRunner actions remain opaque, never executed.
assert provider.readRules(scope.copyWith(projectIds: [])).state == ReadState.INCOMPLETE
def request = new AuditRequest(ruleIds: [9001L], issueIds: [201L], requestedDays: 30)
def audit = provider.readAudit(request)
assert audit.complete()
assert audit.value*.issueId == [201L]
assert audit.value[0].action == 'RULE_EXECUTION'
assert audit.value[0].target == 'UNPROVEN_FIELD_EFFECT'
assert audit.value[0].successful
assert filters[0] == [9001L, now.minusSeconds(30L * 86400L), now]
assert provider.readAudit(request.copyWith(issueIds: [202L])).value.empty
assert provider.readAudit(request.copyWith(ruleIds: [])).value*.ruleId == [9001L]
assert filters.last()[0] == null // Query historic executions, not a fabricated empty success.
def offsets = []
auditService.getItems = { context, filter, offset, limit ->
    offsets << offset
    [items: [[id: offset == 0 ? 10L : 11L]], total: 2L]
}
auditService.getItem = { context, filter, id -> Optional.of(detail + [id: id]) }
assert provider.readAudit(request).complete()
assert offsets == [0L, 1L]
auditService.getItems = { context, filter, offset, limit -> [items: [[id: 10L]], total: 0L] }
def inconsistentPage = provider.readAudit(request)
assert inconsistentPage.state == ReadState.INCOMPLETE
assert inconsistentPage.reason.contains('Audit-Seite \u00FCberschreitet gemeldete Gesamtzahl')
assert inconsistentPage.reason.contains('total=0, offset=0, gelesen=1, limit=10')
assert !inconsistentPage.reason.contains('w\u00E4hrend des Lesens ge\u00E4ndert')
auditService.getItems = { context, filter, offset, limit -> [items: [[id: 10L]], total: -1L] }
assert provider.readAudit(request).reason.contains('Audit-Gesamtzahl nicht verf\u00FCgbar (total=-1')
auditService.getItems = { context, filter, offset, limit -> [items: (1L..11L).collect { [id: it] }, total: 11L] }
assert provider.readAudit(request).reason.contains('Audit-Seite \u00FCberschreitet angefragte Seitengr\u00F6\u00DFe')
auditService.getItems = { context, filter, offset, limit -> [items: [[id: 10L + offset]], total: offset == 0 ? 2L : 3L] }
assert provider.readAudit(request).reason.contains('Audit-Gesamtzahl zwischen Seiten ge\u00E4ndert (vorher=2, total=3')
auditService.getItems = { context, filter, offset, limit -> [items: (1L..limit).collect { [id: it] }, total: 11L] }
assert provider.readAudit(request).reason.contains('Audit-Leselimit erreicht (10 Eintr\u00E4ge)')
auditService.getItems = { context, filter, offset, limit -> [items: [[id: 10L]], total: 1L] }
auditService.getItem = { context, filter, id -> Optional.of(detail + [componentChanges: [
    [associatedItems: [results: [], offset: 0L, total: 2L]]]]) }
assert provider.readAudit(request).state == ReadState.INCOMPLETE
auditService.getItem = { context, filter, id -> Optional.of(detail + [category: 'IN_PROGRESS']) }
assert !provider.readAudit(request).value[0].successful
auditService.getItem = { context, filter, id -> Optional.of(detail + [created: Date.from(now.plusSeconds(1))]) }
assert provider.readAudit(request).state == ReadState.INCOMPLETE
auditService.getItem = { context, filter, id -> Optional.of(detail) }
auditService.getAuditLogRetentionPeriodDays = { env -> 7 }
assert provider.readAudit(request).state == ReadState.INCOMPLETE
assert provider.readAudit(request).coverage.actual == 7
auditService.getAuditLogRetentionPeriodDays = { env -> 90 }
auditService.getItems = { context, filter, offset, limit -> [items: [[id: 10L]], total: 11L] }
assert provider.readAudit(request).state == ReadState.INCOMPLETE // cap or repeated page
auditService.getItems = { context, filter, offset, limit -> [items: [], total: 1L] }
assert provider.readAudit(request).state == ReadState.INCOMPLETE
auditService.getItems = { context, filter, offset, limit -> [items: [[id: 10L]], total: 1L] }
auditService.getItem = { context, filter, id -> Optional.empty() }
assert provider.readAudit(request).state == ReadState.INCOMPLETE
ruleService.getRules = { context, project -> null }
assert provider.readRules(scope).state == ReadState.FAILED
def unavailable = new DcAutomationProvider({ api, reader -> null }, filterFactory, { now }, 10)
assert unavailable.readRules(scope).state == ReadState.UNAVAILABLE
assert unavailable.readAudit(request).state == ReadState.UNAVAILABLE
def denied = new DcAutomationProvider({ api, reader -> throw new SecurityException('private detail') }, filterFactory, { now }, 10)
assert denied.readRules(scope).state == ReadState.FAILED
assert !denied.readRules(scope).reason.contains('private detail')
int projectReads = 0
ruleService.getRules = { context, project -> projectReads++; [] }
assert provider.readRules(scope.copyWith(projectIds: (1L..101L).toList())).state == ReadState.INCOMPLETE
assert projectReads == 100
// An empty page is definitive only when the service also reports total zero.
Instant started = Instant.now()
auditService.getItems = { context, filter, offset, limit ->
    assert context.is(tenant)
    assert filter.ruleId == 9001L
    assert offset == 0L && limit == 50L
    [items: [], total: 0L]
}
auditService.getItem = { context, filter, id ->
    assert false: 'An empty audit page must not request execution details'
}
def emptyAudit = new DcAutomationProvider(connection, filterFactory).readAudit(request)
Instant finished = Instant.now()
assert emptyAudit.complete() && emptyAudit.value.empty
assert emptyAudit.coverage.actual == 30L
Instant upperBound = (Instant) filters.last()[2]
assert !upperBound.isBefore(started) && !upperBound.isAfter(finished)
assert filters.last() == [9001L, upperBound.minusSeconds(30L * 86400L), upperBound]
// A rule edited while the project inventories are read cannot prove a stable snapshot.
calls.clear()
ruleService.getRules = { context, project ->
    assert context.is(tenant)
    calls << project
    [rule + [updated: Date.from(now.minusSeconds(project == '101' ? 60 : 0))]]
}
def drift = provider.readRules(scope)
assert calls == ['101', '102']
assert drift.state == ReadState.INCOMPLETE && drift.reason.contains('Revision')
assert drift.value.collect { [it.ruleId, it.revision] } == [[9001L, now.toString()]]

// The cross-project cap is separate from the limit on a single project response.
def ruleBatch = { long first, long last -> (first..last).collect { rule + [id: it] } }
[[501, false], [500, true]].each { int firstPageSize, boolean splitAcrossProjects ->
    calls.clear()
    ruleService.getRules = { context, project ->
        assert context.is(tenant)
        calls << project
        if (project == '101') return ruleBatch(1L, firstPageSize)
        if (project == '102') return splitAcrossProjects ? ruleBatch(501L, 501L) : []
        assert project == '103' && !splitAcrossProjects
        return []
    }
    def cappedRules = provider.readRules(scope.copyWith(projectIds: [101L, 102L, 103L]))
    assert cappedRules.state == ReadState.INCOMPLETE && cappedRules.reason.contains('Leselimit')
    assert cappedRules.value*.ruleId == (1L..500L).toList()
    // The per-project limit still permits reading another project; the aggregate limit stops the scan.
    assert calls == (splitAcrossProjects ? ['101', '102'] : ['101', '102', '103'])
}

// An unbounded retention policy still queries only the requested window.
auditService.getAuditLogRetentionPeriodDays = { environment ->
    assert environment == tenant.environment
    -1L
}
auditService.getItems = { context, filter, offset, limit ->
    assert context.is(tenant) && filter.ruleId == 9001L && offset == 0L
    [items: [[id: 10L]], total: 1L]
}
auditService.getItem = { context, filter, id ->
    assert context.is(tenant) && filter.ruleId == 9001L && id == 10L
    Optional.of(detail + [created: Date.from(now.minusSeconds(30L * 86400L)),
        globalAssociatedItems: [[id: 'automation', typeName: 'AUTOMATION_SYSTEM'], [id: '201', typeName: 'Issue']],
        componentChanges: [[associatedItems: [offset: 0L, total: 2L,
            results: [[id: 'actor', typeName: 'USER'], [id: '201', typeName: 'ISSUE']]]]]])
}
def inclusive = provider.readAudit(request)
assert inclusive.complete() && inclusive.coverage.actual == 30L
assert inclusive.value.collect { [it.ruleId, it.issueId, it.successful] } == [[9001L, 201L, true]]
assert filters.last() == [9001L, now.minusSeconds(30L * 86400L), now]

auditService.getItem = { context, filter, id ->
    Optional.of(detail + [created: Date.from(now.minusSeconds(30L * 86400L + 1L))])
}
def expired = provider.readAudit(request)
assert expired.state == ReadState.INCOMPLETE && expired.value.empty
assert expired.reason.contains('Audit-Zeitfilter nicht eingehalten')

auditService.getAuditLogRetentionPeriodDays = { environment -> -2L }
auditService.getItems = { context, filter, offset, limit -> assert false: 'Unknown retention must stop the read' }
def unknownRetention = provider.readAudit(request)
assert unknownRetention.state == ReadState.FAILED
assert unknownRetention.reason == 'Automation-Audit konnte nicht gelesen werden (IllegalArgumentException)'
println 'PASS: live Automation contract assertions'
