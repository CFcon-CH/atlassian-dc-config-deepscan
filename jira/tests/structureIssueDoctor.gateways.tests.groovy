import structuredoctor.AnalysisScope
import structuredoctor.AnalyzeRequest
import structuredoctor.AuditRequest
import structuredoctor.AutomationAuditSnapshot
import structuredoctor.AutomationRuleSnapshot
import structuredoctor.DcAutomationMapping
import structuredoctor.DcAutomationProvider
import structuredoctor.DoctorAutomationEvidence
import structuredoctor.DoctorAutomationReads
import structuredoctor.HierarchySnapshot
import structuredoctor.IssueRelationSnapshot
import structuredoctor.JsonAutomationProvider
import structuredoctor.LegacyIssueDoctor
import structuredoctor.LiveAutomationProvider
import structuredoctor.LiveConfigurationDiscovery
import structuredoctor.LiveJiraGateway
import structuredoctor.LiveStructureGateway
import structuredoctor.ReadResult
import structuredoctor.ReadState
import structuredoctor.StructureChoice
import structuredoctor.StructureSnapshot

import groovy.json.JsonOutput
import java.nio.charset.StandardCharsets
import java.time.Instant

// The read-only gateways in front of Jira, Structure and Automation: every
// failure of a reader becomes a named, non-complete read instead of an
// exception or an empty success. All platform services are synthetic.
int passed = 0
int failed = 0
List<String> failures = []
def check = { String name, Object actual, Object expected ->
    if (actual == expected) passed++
    else { failed++; failures << (name + '\n     expected: ' + expected + '\n     actual  : ' + actual) }
}
def ok = { String name, boolean condition ->
    if (condition) passed++
    else { failed++; failures << name }
}
def fails = { String name, Class<?> type, String message, Closure<?> action ->
    Throwable failure = null
    try {
        action.call()
    } catch (Throwable caught) {
        failure = caught
    }
    check(name + ' (exception type)', failure?.getClass(), type)
    check(name + ' (message)', failure?.message, message)
}
def read = { String name, ReadResult<?> result, ReadState state, String reason ->
    check(name + ' (state)', result.state, state)
    check(name + ' (reason)', result.reason, reason)
}

/* The DC Automation audit service as the provider calls it. */
class SyntheticAuditService {
    Object detail
    Closure detailResponse = { -> Optional.of(detail) }
    List<String> calls = []

    long getAuditLogRetentionPeriodDays(Object environment) {
        calls << ('retention ' + environment)
        90L
    }
    Map<String, Object> getItems(Object tenant, Object filter, long offset, long limit) {
        calls << ('items ' + offset + ' ' + limit)
        [items: offset == 0L ? [[id: 10L]] : [], total: 1L] as Map<String, Object>
    }
    Object getItem(Object tenant, Object filter, long id) {
        calls << ('item ' + id)
        detailResponse.call()
    }
}

AnalysisScope scope = new AnalysisScope(projectIds: [10L], issueTypeIds: [200L], fieldIds: [], linkTypeIds: [])
AuditRequest auditRequest = new AuditRequest(ruleIds: [9001L], issueIds: [201L], requestedDays: 30)

// ----------------------------------------------------- Live Automation reads
Closure<ReadResult<List<AutomationRuleSnapshot>>> missingRules = { AnalysisScope ignored -> null }
Closure<ReadResult<List<AutomationAuditSnapshot>>> missingAudit = { AuditRequest ignored -> null }
Closure<ReadResult<List<AutomationRuleSnapshot>>> brokenRules = { AnalysisScope ignored ->
    throw new IllegalStateException('rule API down') }
Closure<ReadResult<List<AutomationAuditSnapshot>>> brokenAudit = { AuditRequest ignored ->
    throw new IllegalStateException('audit API down') }
LiveAutomationProvider unproven = new LiveAutomationProvider(null, null)
read('unproven rule API', unproven.readRules(scope), ReadState.UNAVAILABLE,
    'The live Automation rule API has not been proven')
read('unproven audit API', unproven.readAudit(auditRequest), ReadState.UNAVAILABLE,
    'The live Automation audit API has not been proven')
LiveAutomationProvider silent = new LiveAutomationProvider(missingRules, missingAudit)
read('rule reader without result', silent.readRules(scope), ReadState.FAILED,
    'The Automation rule reader returned no result')
read('audit reader without result', silent.readAudit(auditRequest), ReadState.FAILED,
    'The Automation audit reader returned no result')
LiveAutomationProvider broken = new LiveAutomationProvider(brokenRules, brokenAudit)
read('failing rule reader', broken.readRules(scope), ReadState.FAILED, 'The Automation rule read failed')
read('failing audit reader', broken.readAudit(auditRequest), ReadState.FAILED, 'The Automation audit read failed')

// --------------------------------------------------- Automation evidence
AnalyzeRequest analyzeRequest = new AnalyzeRequest(structureId: 9L, issueKeyFilter: null, requestedAuditDays: 30,
    ruleExportRef: null, auditExportRef: null, ruleExportJson: null, auditExportJson: null)
DoctorAutomationEvidence noProviders = new DoctorAutomationEvidence(null, null)
DoctorAutomationReads unavailable = noProviders.read(analyzeRequest, scope, [201L], 30)
read('no live rules', unavailable.rules, ReadState.UNAVAILABLE, 'Live Automation rules are unavailable')
read('no live audit', unavailable.audit, ReadState.UNAVAILABLE, 'Live Automation audit is unavailable')
check('without fallback both sources stay live', [unavailable.ruleProvider, unavailable.auditProvider],
    ['LIVE', 'LIVE'])
DoctorAutomationReads inline = new DoctorAutomationReads(rules: ReadResult.complete([] as List<AutomationRuleSnapshot>),
    audit: ReadResult.complete([] as List<AutomationAuditSnapshot>), ruleProvider: 'JSON_FALLBACK',
    auditProvider: 'JSON_FALLBACK', inlineExport: true)
noProviders.remember('analysis-1', inline)
DoctorAutomationReads replayed = noProviders.readForPlan('analysis-1', true, true, scope, [201L], 30)
ok('a remembered inline export is replayed for the plan',
    replayed.rules.is(inline.rules) && replayed.audit.is(inline.audit) && replayed.inlineExport)
noProviders.remove('analysis-1')
DoctorAutomationReads forgotten = noProviders.readForPlan('analysis-1', true, true, scope, [201L], 30)
read('forgotten export without rule provider', forgotten.rules, ReadState.UNAVAILABLE,
    'Automation rule provider is unavailable')
read('forgotten export without audit provider', forgotten.audit, ReadState.UNAVAILABLE,
    'Automation audit provider is unavailable')
check('a forgotten export is still attributed to the fallback',
    [forgotten.ruleProvider, forgotten.auditProvider, forgotten.inlineExport], ['JSON_FALLBACK', 'JSON_FALLBACK', false])

// ------------------------------------------------------- Jira hierarchy
read('unproven hierarchy API', new LiveConfigurationDiscovery(null).readHierarchy(), ReadState.UNAVAILABLE,
    'The installed Jira hierarchy read API has not been proven')
Closure<ReadResult<HierarchySnapshot>> brokenHierarchy = { -> throw new IllegalStateException('down') }
read('failing hierarchy reader', new LiveConfigurationDiscovery(brokenHierarchy).readHierarchy(),
    ReadState.FAILED, 'The Jira hierarchy read failed')
fails('empty hierarchy', IllegalArgumentException, 'Jira hierarchy is empty') {
    LiveConfigurationDiscovery.mapHierarchy(null)
}
Closure<Map<String, Object>> level = { Object rank, Collection<?> types ->
    [rank: rank, levelId: 'level-' + rank, name: 'Level ' + rank, issueTypeIds: types] as Map<String, Object>
}
fails('level without types', IllegalArgumentException, 'Hierarchy level has no issue types') {
    LiveConfigurationDiscovery.mapHierarchy([level(1, [])])
}
fails('repeated ranks', IllegalArgumentException, 'Hierarchy ranks are not unique') {
    LiveConfigurationDiscovery.mapHierarchy([level(1, [200]), level('1', [300])])
}
fails('non-numeric rank', IllegalArgumentException, 'rank is invalid') {
    LiveConfigurationDiscovery.mapHierarchy([level('top', [200])])
}
HierarchySnapshot mapped = LiveConfigurationDiscovery.mapHierarchy([level(1, ['200', 200]), level(2, [300])])
check('levels are ordered from the top', mapped.levels*.rank, [2L, 1L])
check('issue types are numeric and unique', mapped.levels[1].issueTypeIds, [200L])

// ------------------------------------------------------- Jira relations
read('unproven relationship API', new LiveJiraGateway(null).readIssues([1000L]), ReadState.UNAVAILABLE,
    'The batched Jira relationship API has not been proven')
Closure<ReadResult<List<IssueRelationSnapshot>>> brokenIssues = { Collection<Long> ignored ->
    throw new IllegalStateException('down') }
read('failing relationship reader', new LiveJiraGateway(brokenIssues).readIssues([1000L]), ReadState.FAILED,
    'The Jira relationship read failed')
fails('missing issue records', IllegalArgumentException, 'Jira issue records are required') {
    LiveJiraGateway.mapIssues(null)
}
fails('non-numeric issue ID', IllegalArgumentException, 'issueId is invalid') {
    LiveJiraGateway.mapIssues([[issueId: 'DEMO-1', issueTypeId: 200] as Map<String, Object>])
}
IssueRelationSnapshot numericRelation = LiveJiraGateway.mapIssues([
    [issueId: '1000', issueTypeId: 200L, projectId: '10', leadingParentIds: ['23', 22L, 23L]]
])[0]
check('numeric Jira IDs can arrive as numbers or strings and parent IDs are deduplicated',
    [numericRelation.issueId, numericRelation.issueTypeId, numericRelation.projectId, numericRelation.leadingParentIds],
    [1000L, 200L, 10L, [22L, 23L]])

// ------------------------------------------------------------ Structure
read('unproven catalog API', new LiveStructureGateway(null, null).listStructures(), ReadState.UNAVAILABLE,
    'The Structure catalog read API has not been proven')
Closure<ReadResult<List<StructureChoice>>> brokenCatalog = { -> throw new IllegalStateException('down') }
Closure<ReadResult<StructureSnapshot>> brokenForest = { long ignored -> throw new IllegalStateException('down') }
LiveStructureGateway brokenStructure = new LiveStructureGateway(brokenCatalog, brokenForest)
read('failing catalog reader', brokenStructure.listStructures(), ReadState.FAILED, 'The Structure catalog read failed')
read('failing snapshot reader', brokenStructure.readStructure(9L), ReadState.FAILED, 'The Structure snapshot read failed')
read('non-positive Structure ID', brokenStructure.readStructure(0L), ReadState.FAILED,
    'A positive Structure ID is required')
read('unproven snapshot API', new LiveStructureGateway(null, null).readStructure(9L), ReadState.UNAVAILABLE,
    'The complete Structure snapshot API has not been proven')
fails('blank revision', IllegalArgumentException, 'Structure snapshot input is invalid') {
    LiveStructureGateway.mapStructure(9L, '', [], [], true)
}
Closure<Map<String, Object>> row = { Object issueId, Object parentIndex ->
    [issueId: issueId, parentIndex: parentIndex, rowId: 'row-' + issueId, provenance: 'PERMANENT',
     creatorId: null, provenanceComplete: true, depth: 0, position: 0] as Map<String, Object>
}
StructureSnapshot clean = LiveStructureGateway.mapStructure(9L, 'r1', [], [row(1, -1), row(2, 0)], true)
ok('a proper tree maps to a complete snapshot', clean.complete)
check('child paths follow the parent rows', clean.occurrences*.parentPath, [[], [1L]])
StructureSnapshot cyclic = LiveStructureGateway.mapStructure(9L, 'r1', [], [row(1, 1), row(2, 0)], true)
ok('a parent cycle makes the snapshot incomplete', !cyclic.complete)
check('a parent cycle still lists the rows', cyclic.occurrences*.issueId, [1L, 2L])
StructureSnapshot dangling = LiveStructureGateway.mapStructure(9L, 'r1', [], [row(1, 5)], true)
ok('a parent outside the forest makes the snapshot incomplete', !dangling.complete)
Closure<Map<String, Object>> generator = { Object id, Object order ->
    [generatorId: id, moduleKey: 'm', type: 'EXTENDER', order: order, enabled: true, parameters: [:],
     revision: 'g1', complete: true] as Map<String, Object>
}
fails('non-numeric generator', IllegalArgumentException, 'generatorId is invalid') {
    LiveStructureGateway.mapStructure(9L, 'r1', [generator('x', 1)], [], true)
}
fails('generator order overflow', IllegalArgumentException, 'order is outside the supported range') {
    LiveStructureGateway.mapStructure(9L, 'r1', [generator(21, 3000000000L)], [], true)
}
check('generators at the same position are ordered by ID', LiveStructureGateway.mapStructure(9L, 'r1',
    [generator(23, 1), generator(22, 2), generator(21, 1)], [], true).generators*.generatorId, [21L, 23L, 22L])
check('zero is not a generator reference even if present in the row map',
    LiveStructureGateway.resolveGeneratorId(0L, [(0L): 21L], [21L]), null)

LiveStructureGateway noResult = new LiveStructureGateway({ -> null }, { long id ->
    assert id == 9L
    null
})
read('catalog reader without a result', noResult.listStructures(), ReadState.FAILED,
    'The Structure catalog reader returned no result')
read('snapshot reader without a result', noResult.readStructure(9L), ReadState.FAILED,
    'The Structure snapshot reader returned no result')
read('hierarchy reader without a result', new LiveConfigurationDiscovery({ -> null }).readHierarchy(), ReadState.FAILED,
    'The Jira hierarchy reader returned no result')
read('Jira reader without a result', new LiveJiraGateway({ Collection<Long> ids ->
    assert ids == [1000L]
    null
}).readIssues([1000L]), ReadState.FAILED, 'The Jira relationship reader returned no result')

fails('empty hierarchy inventory is not a hierarchy', IllegalArgumentException, 'Jira hierarchy is empty') {
    LiveConfigurationDiscovery.mapHierarchy([])
}
fails('negative Structure identity cannot bind a snapshot', IllegalArgumentException, 'Structure snapshot input is invalid') {
    LiveStructureGateway.mapStructure(-1L, 'r1', [], [], true)
}
fails('missing forest is not an empty forest', IllegalArgumentException, 'Structure snapshot input is invalid') {
    LiveStructureGateway.mapStructure(9L, 'r1', [], null, true)
}
fails('order underflow', IllegalArgumentException, 'order is outside the supported range') {
    LiveStructureGateway.mapStructure(9L, 'r1', [generator(21, -3000000000L)], [], true)
}
for (Object missingRowId : [null, ' ']) {
    fails('occurrence cannot be identified without its Structure row ID', IllegalArgumentException, 'rowId is required') {
        LiveStructureGateway.mapStructure(9L, 'r1', [], [row(1, -1) + [rowId: missingRowId]], true)
    }
}
StructureSnapshot partialGenerator = LiveStructureGateway.mapStructure(9L, 'r1',
    [generator('21', '1') + [complete: false]], [row(1, -1)], true)
check('an unreadable generator does not hide the observed work item',
    [partialGenerator.complete, partialGenerator.generators*.generatorId, partialGenerator.occurrences*.issueId],
    [false, [21L], [1L]])
StructureSnapshot partialProvenance = LiveStructureGateway.mapStructure(9L, 'r1', [generator(21, 1)],
    [row(1, -1), row(2, 0) + [provenance: 'UNKNOWN', provenanceComplete: false]], true)
check('unresolved provenance preserves parent evidence but does not certify the snapshot',
    [partialProvenance.complete, partialProvenance.occurrences*.parentIssueId, partialProvenance.occurrences*.provenanceComplete],
    [false, [null, 1L], [true, false]])

// ---------------------------------------------------------- Legacy doctor
fails('legacy analysis without inspector', IllegalStateException, 'Legacy issue analysis is unavailable') {
    new LegacyIssueDoctor(null, null).analyze(9L, 'DEMO-1')
}
fails('legacy repair without writer', IllegalStateException, 'Legacy Parent Link repair is unavailable') {
    new LegacyIssueDoctor(null, null).repair(9L, 'DEMO-1', LegacyIssueDoctor.CONFIRMATION)
}

// ------------------------------------------------------ JSON exports
Closure<byte[]> json = { Object value -> JsonOutput.toJson(value).getBytes(StandardCharsets.UTF_8) }
Map<String, Object> ruleValue = [id: 541, enabled: true, projects: [], issueTypes: [], reads: [],
    writes: ['field:parent'], clears: [], sourcesByTarget: [:], trigger: 'issue-created',
    orderedComponents: ['TRIGGER'], conditions: [], asynchronous: false, allowOtherRuleTrigger: false,
    actor: 'CONFIGURED_ACTOR', revision: 'rule-1', complete: true] as Map<String, Object>
Map<String, Object> auditValue = [exportVersion: '1', requestedDays: 30, actualDays: 30, capped: false,
    fromInclusive: '2026-08-20', toInclusive: '2026-09-18', entries: []] as Map<String, Object>
fails('non-positive byte limit', IllegalArgumentException, 'maxBytes must be positive') {
    new JsonAutomationProvider(null, null, 0)
}
JsonAutomationProvider absent = new JsonAutomationProvider(null, null, 1000)
read('no rule export', absent.readRules(scope), ReadState.UNAVAILABLE, 'Automation rule export was not supplied')
read('no audit export', absent.readAudit(auditRequest), ReadState.UNAVAILABLE,
    'Automation audit export was not supplied')
JsonAutomationProvider exports = new JsonAutomationProvider(json([exportVersion: '1', rules: [ruleValue]]),
    json(auditValue), 100000)
ReadResult<List<AutomationRuleSnapshot>> unscopedRules = exports.readRules(null)
check('without scope every exported rule is read', unscopedRules.value*.ruleId, [541L])
ok('the unscoped rule read is complete', unscopedRules.complete())
read('audit export for another window', exports.readAudit(auditRequest.copyWith(requestedDays: 7)),
    ReadState.FAILED, 'Automation audit export was rejected')
read('audit export without request', exports.readAudit(null), ReadState.FAILED, 'Automation audit export was rejected')
JsonAutomationProvider zeroDayExport = new JsonAutomationProvider(null,
    json(auditValue + [requestedDays: 0, actualDays: 0]), 100000)
read('a matching zero-day export still cannot provide audit evidence', zeroDayExport.readAudit(auditRequest.copyWith(requestedDays: 0)),
    ReadState.FAILED, 'Automation audit export was rejected')
check('matching audit window is complete', exports.readAudit(auditRequest).state, ReadState.COMPLETE)
Map matchingEntry = [ruleId: 9001L, issueId: 201L, occurredAt: '2026-09-18T11:59:00Z',
    action: 'edit', target: 'field:parent', successful: false, revision: 'audit-10']
JsonAutomationProvider cappedExport = new JsonAutomationProvider(null, json(auditValue + [
    actualDays: 7, capped: true, fromInclusive: '2026-09-12', entries: [
        matchingEntry, matchingEntry + [ruleId: 9002L], matchingEntry + [issueId: 202L]]]), 100000)
ReadResult<List<AutomationAuditSnapshot>> partialExport = cappedExport.readAudit(auditRequest)
read('a capped export cannot establish complete audit coverage', partialExport,
    ReadState.INCOMPLETE, 'Automation audit coverage is incomplete')
check('the partial export preserves the evidenced interval and cap',
    [partialExport.coverage.requested, partialExport.coverage.actual, partialExport.coverage.capped,
     partialExport.coverage.fromInclusive, partialExport.coverage.toInclusive],
    [30L, 7L, true, '2026-09-12', '2026-09-18'])
check('only executions for the requested rule and issue survive, including failures',
    partialExport.value.collect { [it.ruleId, it.issueId, it.target, it.successful, it.revision] },
    [[9001L, 201L, 'field:parent', false, 'audit-10']])
read('rule export over the byte limit', new JsonAutomationProvider(json([exportVersion: '1', rules: [ruleValue]]),
    null, 10).readRules(scope), ReadState.FAILED, 'Automation rule export was rejected')
read('rule export that is no object', new JsonAutomationProvider('[]'.getBytes(StandardCharsets.UTF_8),
    null, 10).readRules(scope), ReadState.FAILED, 'Automation rule export was rejected')

// --------------------------------------------- DC Automation bean mapping
fails('a missing rule bean is not treated as a rule with empty fields', IllegalArgumentException, 'Missing Automation bean') {
    DcAutomationMapping.rule(null)
}
Map<String, Object> textValueTrigger = [id: 1, component: 'TRIGGER', type: 'jira.manual.trigger',
    schemaVersion: 1, value: ' {"fields":[{"value":"parent"}]}', children: [], conditions: []] as Map<String, Object>
Map<String, Object> ruleBean = [id: 9001L, state: 'ENABLED', updated: new Date(0L), trigger: textValueTrigger,
    components: [], projects: [[projectId: 10L]], canOtherRuleTrigger: false] as Map<String, Object>
AutomationRuleSnapshot dcRule = DcAutomationMapping.rule(ruleBean)
check('a JSON text component value is read as JSON', dcRule.reads, ['field:parent'])
check('the update date is the revision', dcRule.revision, '1970-01-01T00:00:00Z')
ok('a rule without actions is complete', dcRule.complete)
Map<String, Object> hugeTrigger = new LinkedHashMap<String, Object>(textValueTrigger)
hugeTrigger.put('value', '{' + ('x' * 1048576))
Map<String, Object> hugeRule = new LinkedHashMap<String, Object>(ruleBean)
hugeRule.put('trigger', hugeTrigger)
fails('oversized component value', IllegalArgumentException, 'Automation component size limit') {
    DcAutomationMapping.rule(hugeRule)
}
Map<String, Object> mappedBranch = [id: 'branch', component: 'BRANCH', type: 'jira.issue.related',
    schemaVersion: 1, value: [:], children: [], conditions: []]
Map<String, Object> deepest = mappedBranch
50.times {
    deepest = mappedBranch + [children: [deepest]]
}
check('the supported nesting boundary retains the trigger and all branches',
    DcAutomationMapping.rule(ruleBean + [components: [deepest]]).orderedComponents,
    ['TRIGGER'] + Collections.nCopies(51, 'BRANCH'))
fails('an over-deep rule does not yield a truncated safe-looking definition', IllegalArgumentException,
    'Automation component depth limit') {
    DcAutomationMapping.rule(ruleBean + [components: [mappedBranch + [children: [deepest]]]])
}
Instant executed = Instant.parse('2026-09-20T11:59:00Z')
Map<String, Object> auditBean = [id: 10L, objectItem: [id: 9001L], created: Date.from(executed),
    category: 'FAILURE', componentChanges: [],
    globalAssociatedItems: [[id: '201', typeName: 'issue'], [id: '7', typeName: 'BOARD']]] as Map<String, Object>
Map normalizedAudit = DcAutomationMapping.audit(auditBean, [201L] as Set<Long>, null)
check('an associated item of unknown type makes the audit incomplete', normalizedAudit.complete, false)
check('the requested issue is still attributed',
    ((List<AutomationAuditSnapshot>) normalizedAudit.entries)*.issueId, [201L])
check('a failed execution is recorded as unsuccessful',
    ((List<AutomationAuditSnapshot>) normalizedAudit.entries)*.successful, [false])
Map malformedAssociation = DcAutomationMapping.audit(auditBean + [globalAssociatedItems: [
    [id: 'DEMO-2', typeName: 'ISSUE'], [id: '201', typeName: 'ISSUE']]], [201L] as Set<Long>, null)
check('an issue key in a numeric audit association keeps the read partial without dropping the valid ID',
    [malformedAssociation.complete, malformedAssociation.entries*.issueId], [false, [201L]])

// --------------------------------------------- DC Automation provider
Instant now = Instant.parse('2026-09-20T12:00:00Z')
Map<String, Object> tenant = [environment: 'test'] as Map<String, Object>
SyntheticAuditService auditService = new SyntheticAuditService(detail: [id: 10L, objectItem: [id: 9002L],
    created: Date.from(executed), category: 'SUCCESS', componentChanges: [],
    globalAssociatedItems: [[id: '201', typeName: 'issue']]])
Closure<Object> connection = { String api, Closure<Object> reader -> reader.call(auditService, tenant) }
Closure filters = { Long ruleId, Instant from, Instant to -> [ruleId: ruleId] }
Closure clock = { -> now }
DcAutomationProvider dc = new DcAutomationProvider(connection, filters, clock, 10)
read('audit without request', dc.readAudit(null), ReadState.INCOMPLETE,
    'Automation-Audit: Vorgangsumfang oder g\u00FCltiges Zeitfenster fehlt')
read('audit window beyond a year', dc.readAudit(auditRequest.copyWith(requestedDays: 366)), ReadState.INCOMPLETE,
    'Automation-Audit: Vorgangsumfang oder g\u00FCltiges Zeitfenster fehlt')
ReadResult<List<AutomationAuditSnapshot>> foreignRule = dc.readAudit(auditRequest)
read('an audit detail of another rule is unreadable', foreignRule, ReadState.INCOMPLETE,
    'Audit-Datenformat nicht vollst\u00E4ndig lesbar (IllegalArgumentException)')
check('nothing is attributed from an unreadable detail', foreignRule.value, [])
ok('an unreadable detail caps the coverage', foreignRule.coverage.capped)
check('the provider read retention, one page and the detail', auditService.calls,
    ['retention test', 'items 0 10', 'item 10'])
SyntheticAuditService missingRule = new SyntheticAuditService(detail: auditBean + [objectItem: null])
DcAutomationProvider missingRuleProvider = new DcAutomationProvider(
    { String api, Closure reader -> reader.call(missingRule, tenant) }, filters, clock, 10)
ReadResult<List<AutomationAuditSnapshot>> unattributed = missingRuleProvider.readAudit(auditRequest)
read('missing rule identity in a visible detail makes the audit incomplete', unattributed, ReadState.INCOMPLETE,
    'Audit-Datenformat nicht vollst\u00E4ndig lesbar (IllegalArgumentException)')
check('the requested rule is not imputed into a detail without rule identity', [unattributed.value, unattributed.coverage.capped], [[], true])
[auditRequest.copyWith(requestedDays: 0), auditRequest.copyWith(requestedDays: 366),
 auditRequest.copyWith(issueIds: [])].each { AuditRequest outOfScope ->
    int beforeCalls = auditService.calls.size()
    read('audit without a bounded nonempty issue scope', dc.readAudit(outOfScope), ReadState.INCOMPLETE,
        'Automation-Audit: Vorgangsumfang oder g\u00FCltiges Zeitfenster fehlt')
    check('invalid window does not query the audit service', auditService.calls.size(), beforeCalls)
}
['empty Optional': Optional.empty(), 'unexpected bare detail': auditBean].each { String label, Object response ->
    SyntheticAuditService detailsMissing = new SyntheticAuditService(detailResponse: { -> response })
    DcAutomationProvider provider = new DcAutomationProvider(
        { String api, Closure reader -> reader.call(detailsMissing, tenant) }, filters, clock, 10)
    ReadResult<List<AutomationAuditSnapshot>> missing = provider.readAudit(auditRequest)
    read(label + ' cannot establish successful automation', missing, ReadState.INCOMPLETE, 'Audit-Details fehlen')
    check(label + ' yields no attributed execution and caps coverage', [missing.value, missing.coverage.capped], [[], true])
}
Closure<Object> failingConnection = { String api, Closure<Object> reader -> throw new IllegalStateException('down') }
read('audit service failure', new DcAutomationProvider(failingConnection, filters, clock, 10).readAudit(auditRequest),
    ReadState.FAILED, 'Automation-Audit konnte nicht gelesen werden (IllegalStateException)')

// Named evidence is not enough to opt into fallback when no export provider is configured.
DoctorAutomationReads noConfiguredExport = noProviders.read(
    analyzeRequest.copyWith(ruleExportRef: 'rules', auditExportRef: 'audit'), scope, [201L], 30)
check('a reference alone does not supply either export',
    [noConfiguredExport.rules.state, noConfiguredExport.audit.state,
        noConfiguredExport.ruleProvider, noConfiguredExport.auditProvider, noConfiguredExport.inlineExport],
    [ReadState.UNAVAILABLE, ReadState.UNAVAILABLE, 'LIVE', 'LIVE', false])
DoctorAutomationReads auditOnly = noProviders.read(
    analyzeRequest.copyWith(auditExportJson: JsonOutput.toJson(auditValue)), scope, [201L], 30)
check('an inline audit does not also replace the missing live rules',
    [auditOnly.rules.state, auditOnly.audit.state, auditOnly.ruleProvider, auditOnly.auditProvider, auditOnly.inlineExport],
    [ReadState.UNAVAILABLE, ReadState.COMPLETE, 'LIVE', 'JSON_FALLBACK', true])

// Complete global rules still need to intersect any field selection.
check('a global export is applicable when the caller has not narrowed any dimension', exports.readRules(
    scope.copyWith(projectIds: null, issueTypeIds: null, fieldIds: [], linkTypeIds: [])).value*.ruleId, [541L])
Map<String, Object> scopedValue = ruleValue + [projects: [10L], issueTypes: [200L]]
JsonAutomationProvider scopedExport = new JsonAutomationProvider(json([exportVersion: '1', rules: [scopedValue]]), null, 100000)
check('an unspecified project selection does not hide an otherwise matching scoped rule', scopedExport.readRules(
    scope.copyWith(projectIds: null, fieldIds: ['field:parent'])).value*.ruleId, [541L])
check('an empty project selection does not hide an otherwise matching scoped rule', scopedExport.readRules(
    scope.copyWith(projectIds: [], fieldIds: ['field:parent'])).value*.ruleId, [541L])
check('an empty project selection still preserves the field filter', scopedExport.readRules(
    scope.copyWith(projectIds: [], fieldIds: ['field:unrelated'])).value*.ruleId, [])
check('a disjoint project excludes the same rule even when issue type and field match', scopedExport.readRules(
    scope.copyWith(projectIds: [11L], fieldIds: ['field:parent'])).value*.ruleId, [])
read('official export with a textual cloud flag',
    new JsonAutomationProvider(json([cloud: 'false', rules: []]), null, 1000).readRules(scope),
    ReadState.FAILED, 'Automation rule export was rejected')

// An incomplete association page must not discard the visible matching issue.
[0L, 1L].each { long offset ->
    Map page = [offset: offset, total: 1L, results: [[id: '201', typeName: 'issue']]]
    Map result = DcAutomationMapping.audit(auditBean + [globalAssociatedItems: [], componentChanges: [
        [associatedItems: page]]], [201L] as Set<Long>, 9001L)
    check('association page completeness at offset ' + offset,
        [result.complete, result.entries*.issueId], [offset == 0L, [201L]])
}
fails('an audit record with no execution timestamp is not accepted', IllegalArgumentException, 'Missing audit date') {
    DcAutomationMapping.audit(auditBean + [created: null], [201L] as Set<Long>, 9001L)
}

println "Structure Doctor gateway tests: ${passed} passed, ${failed} failed"
if (!failures.isEmpty()) {
    failures.each { println '\nFAIL: ' + it }
    System.exit(1)
}
