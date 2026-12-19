import structuredoctor.AnalysisScope
import structuredoctor.AnalyzeRequest
import structuredoctor.AuditRequest
import structuredoctor.AutomationAuditSnapshot
import structuredoctor.AutomationDataProvider
import structuredoctor.AutomationRuleSnapshot
import structuredoctor.Confirmation
import structuredoctor.Coverage
import structuredoctor.DoctorAnalysis
import structuredoctor.DoctorApplication
import structuredoctor.DoctorBoundaryException
import structuredoctor.DoctorHttpGuard
import structuredoctor.DoctorRenderer
import structuredoctor.GeneratorSnapshot
import structuredoctor.HierarchyLevel
import structuredoctor.HierarchyProvider
import structuredoctor.HierarchySnapshot
import structuredoctor.IssueRelationSnapshot
import structuredoctor.JiraDataProvider
import structuredoctor.OccurrenceSnapshot
import structuredoctor.PlanRequest
import structuredoctor.ProposalCandidate
import structuredoctor.ProposalPlan
import structuredoctor.ProposalSource
import structuredoctor.ReadResult
import structuredoctor.ReadState
import structuredoctor.RepairKind
import structuredoctor.RepairPackage
import structuredoctor.RepairStrategy
import structuredoctor.SourceCoverage
import structuredoctor.StructureCatalogProvider
import structuredoctor.StructureChoice
import structuredoctor.StructureSnapshot
import structuredoctor.StructureSnapshotProvider

// The application boundary: request parsing, the analysis and plan flow
// with missing providers and with live Automation evidence, the JSON body
// parser and the rendered page fragments (escaping included).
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
def thrown = { Closure<?> action ->
    Throwable failure = null
    try {
        action.call()
    } catch (Throwable caught) {
        failure = caught
    }
    failure
}
def fails = { String name, Class<?> type, String message, Closure<?> action ->
    Throwable failure = (Throwable) thrown(action)
    check(name + ' (exception type)', failure?.getClass(), type)
    check(name + ' (message)', failure?.message, message)
}
def contains = { String name, String html, String fragment ->
    if (html.contains(fragment)) passed++
    else { failed++; failures << (name + '\n     missing: ' + fragment) }
}

class SyntheticCatalog implements StructureCatalogProvider {
    ReadResult<List<StructureChoice>> listStructures() {
        ReadResult.complete([new StructureChoice(id: 9L, name: 'Portfolio')])
    }
}

class SyntheticWorld implements HierarchyProvider, StructureSnapshotProvider, JiraDataProvider {
    HierarchySnapshot hierarchy
    StructureSnapshot snapshot
    List<IssueRelationSnapshot> relations

    ReadResult<HierarchySnapshot> readHierarchy() { ReadResult.complete(hierarchy) }
    ReadResult<StructureSnapshot> readStructure(long structureId) { ReadResult.complete(snapshot) }
    ReadResult<List<IssueRelationSnapshot>> readIssues(Collection<Long> issueIds) { ReadResult.complete(relations) }
}

/* Live Automation with two global rules writing the same target. */
class SyntheticAutomation implements AutomationDataProvider {
    String revision = 'rule-r1'
    List<String> calls = []

    ReadResult<List<AutomationRuleSnapshot>> readRules(AnalysisScope scope) {
        calls << ('rules ' + scope.issueTypeIds)
        ReadResult.complete([rule(71L), rule(72L)])
    }
    ReadResult<List<AutomationAuditSnapshot>> readAudit(AuditRequest request) {
        calls << ('audit ' + request.ruleIds + ' ' + request.requestedDays)
        ReadResult.complete([] as List<AutomationAuditSnapshot>,
            Coverage.bounded(request.requestedDays, request.requestedDays, false, '2026-08-20', '2026-09-18'))
    }
    private AutomationRuleSnapshot rule(long id) {
        new AutomationRuleSnapshot(ruleId: id, enabled: true, projectIds: [], issueTypeIds: [], reads: [],
            writes: ['field:parent'], clears: [], sourcesByTarget: [:], trigger: 'issue-updated',
            orderedComponents: ['TRIGGER'], conditions: [], asynchronous: false, allowOtherRuleTrigger: false,
            actor: 'CONFIGURED_ACTOR', revision: revision, exportVersion: 'jira-automation-dc', complete: true)
    }
}

class NoCandidates implements ProposalSource {
    ReadResult<List<ProposalCandidate>> readCandidates(StructureSnapshot snapshot) {
        ReadResult.complete([] as List<ProposalCandidate>)
    }
}

Closure<AnalyzeRequest> analyzeRequest = { long structureId, Integer days, String issueKey ->
    new AnalyzeRequest(structureId: structureId, issueKeyFilter: issueKey, requestedAuditDays: days,
        ruleExportRef: null, auditExportRef: null, ruleExportJson: null, auditExportJson: null)
}
Closure<PlanRequest> planRequest = { String snapshotId ->
    new PlanRequest(snapshotId: snapshotId, findingGroupIds: [], retainOccurrenceByGroup: [:],
        selectedPermanentRowIds: [])
}

// ----------------------------------------------------- Missing providers
DoctorApplication bare = new DoctorApplication(new SyntheticCatalog(), null, null, null, null, null, null)
fails('non-positive Structure', IllegalArgumentException, 'A positive Structure ID is required') {
    bare.analyze(analyzeRequest(0L, null, null))
}
fails('malformed issue key', IllegalArgumentException, 'Issue key filter is invalid') {
    bare.analyze(analyzeRequest(9L, null, 'not a key'))
}
DoctorAnalysis blind = bare.analyze(analyzeRequest(9L, 1, null))
check('every missing provider is named in the coverage', blind.coverage.take(3).collect { SourceCoverage item ->
    item.source + ' ' + item.state + ' ' + item.reason
}, [
    'jira-hierarchy UNAVAILABLE Jira hierarchy provider is unavailable',
    'structure-snapshot UNAVAILABLE Structure snapshot provider is unavailable',
    'jira-data UNAVAILABLE Jira relationship provider is unavailable'])
check('no snapshot without a Structure provider', blind.snapshot, null)
ok('a blind analysis is incomplete', !blind.complete)
check('a blind analysis has no dependency fingerprint', blind.dependencyFingerprint, null)
check('an analysis is retrievable by its snapshot ID', bare.analysis(blind.snapshotId), blind)

// The analysis registry keeps the latest 100 analyses.
List<String> snapshotIds = (2..101).collect { int days -> bare.analyze(analyzeRequest(9L, days, null)).snapshotId }
check('the oldest analysis is evicted', bare.analysis(blind.snapshotId), null)
check('an evicted analysis cannot be planned', bare.plan(planRequest(blind.snapshotId)).blockers,
    ['unknown-snapshot'])
ok('the newer analyses are kept', snapshotIds.every { String id -> bare.analysis(id) != null })
check('a plan without request', bare.plan(null).blockers, ['invalid-snapshot-id'])
check('a plan without snapshot ID', bare.plan(planRequest('')).blockers, ['invalid-snapshot-id'])
ok('a blocked plan is incomplete and empty', !bare.plan(null).complete && bare.plan(null).packages.isEmpty())

// ------------------------------------------- Live Automation evidence
HierarchySnapshot hierarchy = new HierarchySnapshot(levels: [
    new HierarchyLevel(rank: 2L, levelId: 'epic', name: 'Epic', issueTypeIds: [300L]),
    new HierarchyLevel(rank: 1L, levelId: 'story', name: 'Story', issueTypeIds: [200L])], fingerprint: 'h1')
SyntheticWorld world = new SyntheticWorld(hierarchy: hierarchy, relations: [
    new IssueRelationSnapshot(issueId: 2000L, issueTypeId: 300L, nativeParentId: null, leadingParentIds: [],
        revisions: [issue: 'p1']),
    new IssueRelationSnapshot(issueId: 1000L, issueTypeId: 200L, nativeParentId: 2000L,
        leadingParentIds: [2000L], revisions: [issue: 'i1'])],
    snapshot: new StructureSnapshot(structureId: 9L, revision: 'r1', hierarchy: null,
        generators: [new GeneratorSnapshot(generatorId: 21L, moduleKey: 'm', type: 'EXTENDER', order: 1,
            enabled: true, parameters: [:], revision: 'g1', complete: true)],
        occurrences: [new OccurrenceSnapshot(occurrenceId: 'o1', issueId: 1000L, rowId: 'row-1',
            parentPath: [2000L], parentIssueId: 2000L, depth: 1, position: 0, provenance: 'GENERATED',
            creatorId: '21', provenanceComplete: true)],
        relations: [], fingerprint: 'forest-r1', complete: true))
SyntheticAutomation automation = new SyntheticAutomation()
DoctorApplication application = new DoctorApplication(new SyntheticCatalog(), world, world, world,
    automation, null, new NoCandidates())
DoctorAnalysis analysis = application.analyze(analyzeRequest(9L, 30, null))
ok('a complete analysis has a dependency fingerprint', analysis.dependencyFingerprint ==~ /[0-9a-f]{64}/)
check('live rules and the audit for their IDs were read', automation.calls, ['rules [200, 300]', 'audit [71, 72] 30'])
check('two writers of one target are reported',
    analysis.automation.findings.collect { it.type.name() + ' ' + it.ruleIds }, ['MULTIPLE_WRITERS [71, 72]'])
ProposalPlan fresh = application.plan(planRequest(analysis.snapshotId))
ok('an unchanged world plans without blockers', fresh.complete && fresh.blockers.isEmpty())
automation.revision = 'rule-r2'
check('a changed rule revision makes the analysis stale',
    application.plan(planRequest(analysis.snapshotId)).blockers, ['stale-snapshot'])
ok('the rule revision is part of the dependency fingerprint',
    application.analyze(analyzeRequest(9L, 30, null)).dependencyFingerprint != analysis.dependencyFingerprint)

// --------------------------------------------------------------- Rendering
DoctorRenderer renderer = new DoctorRenderer()
String page = renderer.render(application.listStructures(), analysis, null)
contains('automation findings are listed with their rules', page,
    '<li><strong>MULTIPLE_WRITERS</strong>: Multiple enabled rules write the same target (Regeln 71, 72)</li>')
contains('the analysed Structure is selected', page, '<option value="9" selected>Portfolio (#9)</option>')
RepairPackage repairPackage = new RepairPackage(id: 'package-1', kind: RepairKind.STRUCTURE,
    strategy: RepairStrategy.RESTRICT_EXTENDER, findingGroupIds: ['g1'], affectedIssueIds: [1000L, 1001L],
    generatorIds: [21L], beforeState: [:], afterState: [:], permanentRowIds: [],
    explanation: '<b>Restrict</b> & keep', warnings: ['Check "rows"', 'twice'],
    confirmations: [Confirmation.STRUCTURE_CHANGE], requirements: [], blockers: ['stale:<x>'], selectable: false)
String planPage = renderer.render(application.listStructures(), null, new ProposalPlan(packages: [repairPackage],
    complete: false, blockers: ['stale-snapshot']))
contains('a package is rendered escaped', planPage, '<article><h3>RESTRICT_EXTENDER</h3>' +
    '<p>&lt;b&gt;Restrict&lt;/b&gt; &amp; keep</p><p>Wirkung: Work Items 1000, 1001; Generatoren 21</p>' +
    '<p>Warnungen: Check &quot;rows&quot; twice</p>')
contains('package blockers are listed escaped', planPage, '<li>Weitere Pr\u00FCfung erforderlich <code>(stale:&lt;x&gt;)</code></li>')
contains('plan blockers are listed', planPage, '<section class="card"><h2>Reparaturplan</h2><details class="blockers">' +
    '<summary>Offene Voraussetzungen (1)</summary><ul><li>Daten wurden ge\u00E4ndert. Bitte erneut analysieren. ' +
    '<code>(stale-snapshot)</code></li></ul></details><article>')
contains('an empty plan says so', renderer.render(application.listStructures(), null,
    new ProposalPlan(packages: [], complete: true, blockers: [])),
    '<section class="card"><h2>Reparaturplan</h2><p>Keine ausf\u00fchrbare Reparatur ausgew\u00e4hlt.</p></section>')
String brokenCatalog = renderer.render(ReadResult.failed('<down> & "out"'), null, null)
contains('an incomplete catalog is reported escaped', brokenCatalog,
    '<section class="card error"><strong>Structure-Liste unvollst\u00e4ndig</strong>' +
    '<p>&lt;down&gt; &amp; &quot;out&quot;</p></section>')
ok('no analysis section without analysis', !brokenCatalog.contains('<section class="card" data-snapshot-id='))

// ------------------------------------------------------------- Requests
Closure<Map<String, Object>> analyzePayload = { Map<String, Object> overrides ->
    Map<String, Object> value = [structureId: '9', issueKeyFilter: null, requestedAuditDays: null,
        ruleExportRef: null, auditExportRef: null, ruleExportJson: null, auditExportJson: null] as Map<String, Object>
    value.putAll(overrides)
    value
}
fails('non-numeric Structure ID', IllegalArgumentException, 'Analyze request has invalid numeric values') {
    DoctorApplication.parseAnalyzeRequest(analyzePayload([structureId: 'nine'] as Map<String, Object>))
}
fails('invalid upload reference', IllegalArgumentException, 'Upload reference is invalid') {
    DoctorApplication.parseAnalyzeRequest(analyzePayload([ruleExportRef: '../rules'] as Map<String, Object>))
}
fails('export that is no text', IllegalArgumentException, 'Automation export must be JSON text') {
    DoctorApplication.parseAnalyzeRequest(analyzePayload([auditExportJson: [entries: []]] as Map<String, Object>))
}
AnalyzeRequest parsed = DoctorApplication.parseAnalyzeRequest(analyzePayload([
    issueKeyFilter: ' DEMO-1 ', ruleExportRef: 'upload:1', ruleExportJson: '  '] as Map<String, Object>))
check('analyze values are normalised', [parsed.structureId, parsed.issueKeyFilter, parsed.requestedAuditDays,
    parsed.ruleExportRef, parsed.ruleExportJson], [9L, 'DEMO-1', 30, 'upload:1', null])

Closure<Map<String, Object>> planPayload = { Object groups, Object retain ->
    [snapshotId: ' analysis-1 ', findingGroupIds: groups, retainOccurrenceByGroup: retain,
     selectedPermanentRowIds: [' row-1 ']] as Map<String, Object>
}
fails('plan with wrong value types', IllegalArgumentException, 'Plan request has invalid value types') {
    DoctorApplication.parsePlanRequest(planPayload('g1', [:]))
}
fails('plan with blank group', IllegalArgumentException, 'findingGroupIds is required') {
    DoctorApplication.parsePlanRequest(planPayload([' '], [:]))
}
fails('plan with blank retained occurrence', IllegalArgumentException, 'retain occurrence is required') {
    DoctorApplication.parsePlanRequest(planPayload(['g1'], [g1: '']))
}
Map<String, Object> blankSnapshot = planPayload(['g1'], [g1: 'o1'])
blankSnapshot.put('snapshotId', 42)
fails('plan with non-text snapshot', IllegalArgumentException, 'snapshotId is required') {
    DoctorApplication.parsePlanRequest(blankSnapshot)
}
PlanRequest parsedPlan = DoctorApplication.parsePlanRequest(planPayload([' g1 '], [' g1 ': ' o1 ']))
check('plan values are trimmed', [parsedPlan.snapshotId, parsedPlan.findingGroupIds,
    parsedPlan.retainOccurrenceByGroup, parsedPlan.selectedPermanentRowIds],
    ['analysis-1', ['g1'], [g1: 'o1'], ['row-1']])

// ------------------------------------------------------------- JSON body
check('a JSON object body is parsed', DoctorHttpGuard.parseJsonObject('{"structureId":9}'), [structureId: 9])
Throwable array = (Throwable) thrown { DoctorHttpGuard.parseJsonObject('[9]') }
check('a JSON array body is rejected', array?.getClass(), DoctorBoundaryException)
check('rejected body status and code', [((DoctorBoundaryException) array)?.status,
    ((DoctorBoundaryException) array)?.code], [400, 'INVALID_JSON'])

println "Structure Doctor boundary tests: ${passed} passed, ${failed} failed"
if (!failures.isEmpty()) {
    failures.each { println '\nFAIL: ' + it }
    System.exit(1)
}
