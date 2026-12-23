import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import structuredoctor.AnalysisScope
import structuredoctor.AuditRequest
import structuredoctor.AutomationAnalysis
import structuredoctor.AutomationAnalysisContext
import structuredoctor.AutomationAuditSnapshot
import structuredoctor.AutomationConflictType
import structuredoctor.AutomationRuleSnapshot
import structuredoctor.CoreAutomationAnalyzer
import structuredoctor.Coverage
import structuredoctor.HierarchyLevel
import structuredoctor.HierarchySnapshot
import structuredoctor.JsonAutomationProvider
import structuredoctor.ReadResult
import structuredoctor.ReadState

int passed = 0
int failed = 0
List<String> failures = []

def check = { String name, Object actual, Object expected ->
    if (actual == expected) {
        passed++
    } else {
        failed++
        failures << (name + '\n     expected: ' + expected + '\n     actual  : ' + actual)
    }
}

def ok = { String name, boolean condition ->
    if (condition) {
        passed++
    } else {
        failed++
        failures << name
    }
}

File fixtureRoot = new File(System.getProperty('repoRoot', '.'),
    'jira/tests/fixtures/structuredoctor')
byte[] validRules = new File(fixtureRoot, 'automation-rules-valid.json').bytes
byte[] partialAudit = new File(fixtureRoot, 'automation-audit-partial.json').bytes
AnalysisScope selectedScope = new AnalysisScope(
    projectIds: [101L],
    issueTypeIds: [200L],
    fieldIds: ['field:parent', 'field:source-a', 'field:source-b'],
    linkTypeIds: [900L]
)

JsonAutomationProvider provider = new JsonAutomationProvider(validRules, partialAudit, 65536)
ReadResult<List<AutomationRuleSnapshot>> ruleRead = provider.readRules(selectedScope)
check('valid rule export is complete', ruleRead.state, ReadState.COMPLETE)
check('valid export normalizes two enabled rules', ruleRead.value*.ruleId, [541L, 562L])
check('rule target writes are normalized', ruleRead.value[0].writes, ['field:parent'])
check('source-to-target mapping is normalized',
    ruleRead.value[0].sourcesByTarget, ['field:parent': ['field:source-a']])
check('ordered components are preserved',
    ruleRead.value[0].orderedComponents, ['TRIGGER', 'CONDITION', 'ACTION'])
AnalysisScope unrelatedScope = selectedScope.copyWith(projectIds: [999L])
check('rule provider filters non-overlapping scope',
    provider.readRules(unrelatedScope).value, [])

ReadResult<List<AutomationAuditSnapshot>> auditRead = provider.readAudit(
    new AuditRequest(ruleIds: [541L, 562L], issueIds: [1000L], requestedDays: 30))
check('partial audit export stays incomplete', auditRead.state, ReadState.INCOMPLETE)
check('partial audit requested coverage', auditRead.coverage.requested, 30L)
check('partial audit actual coverage', auditRead.coverage.actual, 7L)
check('partial audit keeps matching entries', auditRead.value*.ruleId, [541L])

Map completeAudit = (Map) new JsonSlurper().parse(partialAudit)
completeAudit.actualDays = 30
completeAudit.fromInclusive = '2026-08-20'
Map originalEntry = completeAudit.entries[0]
completeAudit.entries.add(originalEntry + [ruleId: 562, revision: 'audit-2'])
completeAudit.entries.add(originalEntry + [issueId: 1099, revision: 'audit-3'])
JsonAutomationProvider auditProvider = new JsonAutomationProvider(validRules,
    JsonOutput.toJson(completeAudit).getBytes('UTF-8'), 65536)
[[rules: null, issues: [1000L], revisions: ['audit-1', 'audit-2']],
 [rules: [], issues: [1000L], revisions: ['audit-1', 'audit-2']],
 [rules: [541L], issues: null, revisions: ['audit-1', 'audit-3']],
 [rules: [541L], issues: [], revisions: ['audit-1', 'audit-3']],
 [rules: [541L], issues: [1000L], revisions: ['audit-1']]].each { example ->
    ReadResult<List<AutomationAuditSnapshot>> filtered = auditProvider.readAudit(new AuditRequest(
        ruleIds: example.rules, issueIds: example.issues, requestedDays: 30))
    check('complete scoped audit ' + example, [filtered.state, filtered.value*.revision],
        [ReadState.COMPLETE, example.revisions])
}
[0, 7].each { int days ->
    ReadResult<List<AutomationAuditSnapshot>> rejected = auditProvider.readAudit(new AuditRequest(
        ruleIds: [], issueIds: [], requestedDays: days))
    check('mismatched audit window ' + days, [rejected.state, rejected.reason, rejected.value],
        [ReadState.FAILED, 'Automation audit export was rejected', null])
}
check('matching project is insufficient with unrelated issue types', provider.readRules(
    selectedScope.copyWith(issueTypeIds: [300L])).value, [])
check('matching project and type are insufficient with unrelated fields', provider.readRules(
    selectedScope.copyWith(fieldIds: ['field:unrelated'], linkTypeIds: [])).value, [])

byte[] unknownVersion = '{"exportVersion":"99","rules":[]}'.getBytes('UTF-8')
check('unknown export version is rejected',
    new JsonAutomationProvider(unknownVersion, null, 1024).readRules(selectedScope).state,
    ReadState.FAILED)
check('invalid JSON is rejected',
    new JsonAutomationProvider('{'.getBytes('UTF-8'), null, 1024)
        .readRules(selectedScope).state,
    ReadState.FAILED)
check('missing rules field is rejected',
    new JsonAutomationProvider('{"exportVersion":"1"}'.getBytes('UTF-8'), null, 1024)
        .readRules(selectedScope).state,
    ReadState.FAILED)
check('unknown top-level key is rejected',
    new JsonAutomationProvider(
        '{"exportVersion":"1","rules":[],"execute":true}'.getBytes('UTF-8'), null, 1024)
        .readRules(selectedScope).state,
    ReadState.FAILED)
check('oversized rule export is rejected',
    new JsonAutomationProvider(new byte[1025], null, 1024)
        .readRules(selectedScope).state,
    ReadState.FAILED)

byte[] officialRules = new File(fixtureRoot, 'automation-rules-official.json').bytes
ReadResult<List<AutomationRuleSnapshot>> officialRuleRead =
    new JsonAutomationProvider(officialRules, null, 65536).readRules(selectedScope)
check('official Jira Automation export is accepted',
    officialRuleRead.state, ReadState.COMPLETE)
check('official export keeps rule identity', officialRuleRead.value*.ruleId, [9001L])
check('official export normalizes trigger fields without executing scripts',
    officialRuleRead.value[0].reads, ['field:customfield_10001', 'link:900'])
check('opaque script action makes rule evidence incomplete',
    officialRuleRead.value[0].complete, false)
check('official export preserves component order',
    officialRuleRead.value[0].orderedComponents,
    ['TRIGGER', 'BRANCH', 'CONDITION', 'ACTION'])

Closure<ReadResult<List<AutomationRuleSnapshot>>> readOfficial = { Closure change ->
    Map export = (Map) new JsonSlurper().parse(officialRules)
    change(export.rules[0])
    byte[] payload = JsonOutput.toJson(export).getBytes('UTF-8')
    new JsonAutomationProvider(payload, null, 65536).readRules(null)
}
ReadResult<List<AutomationRuleSnapshot>> triggerOnly = readOfficial { Map exported ->
    exported.components = []
    exported.trigger.value.synchronous = true
    exported.updated = 1789689600000L
}
check('a synchronous trigger-only export has no opaque action', triggerOnly.state, ReadState.COMPLETE)
check('trigger-only export retains its revision and field dependency',
    triggerOnly.value.collect { [it.asynchronous, it.complete, it.revision, it.reads] },
    [[false, true, '1789689600000', ['field:customfield_10001']]])
ReadResult<List<AutomationRuleSnapshot>> nestedPredicate = readOfficial { Map exported ->
    Map branch = exported.components[0]
    branch.conditions = [branch.children[0]]
    branch.children = [branch.children[1]]
    branch.value.linkTypes = ['900']
    exported.trigger.value.remove('synchronous')
}
check('nested conditions and string link IDs survive normalization', nestedPredicate.state, ReadState.COMPLETE)
check('children and conditions are retained in the documented traversal order',
    nestedPredicate.value*.orderedComponents, [['TRIGGER', 'BRANCH', 'ACTION', 'CONDITION']])
check('conditions are reported and a missing synchronous flag is not treated as asynchronous',
    nestedPredicate.value.collect { [it.conditions, it.asynchronous, it.reads] },
    [[['jira.jql.condition'], false, ['field:customfield_10001', 'link:900']]])
Map<String, Closure> invalidExports = [
    'component is not an object': { Map exported -> exported.components = ['ill-typed'] },
    'project id is not numeric': { Map exported -> exported.projects[0].projectId = 'missing' },
    'trigger type is blank': { Map exported -> exported.trigger.type = ' ' },
    'trigger type is not text': { Map exported -> exported.trigger.type = 17 },
    'components must be a list': { Map exported -> exported.components = [:] },
    'nested link id is not numeric': { Map exported -> exported.components[0].value.linkTypes = ['not-an-id'] },
    'branch contains an unexpected property': { Map exported -> exported.components[0].unknown = true },
    'branch lacks a required property': { Map exported -> exported.components[0].remove('children') }
]
invalidExports.each { String description, Closure change ->
    ReadResult<List<AutomationRuleSnapshot>> rejected = readOfficial(change)
    check(description, [rejected.state, rejected.reason, rejected.value],
        [ReadState.FAILED, 'Automation rule export was rejected', null])
}

byte[] cappedAudit = '''{
  "exportVersion":"1",
  "requestedDays":30,
  "actualDays":30,
  "capped":true,
  "fromInclusive":"2026-08-20",
  "toInclusive":"2026-09-18",
  "entries":[]
}'''.getBytes('UTF-8')
check('capped audit export is incomplete',
    new JsonAutomationProvider(validRules, cappedAudit, 65536).readAudit(
        new AuditRequest(ruleIds: [], issueIds: [], requestedDays: 30)).state,
    ReadState.INCOMPLETE)

def automationRule = { long id, List<String> reads, List<String> writes,
                       List<String> clears, Map<String, List<String>> sources,
                       boolean asynchronous, boolean allowRuleTrigger,
                       List<Long> issueTypeIds = [200L] ->
    new AutomationRuleSnapshot(
        ruleId: id,
        enabled: true,
        projectIds: [101L],
        issueTypeIds: issueTypeIds,
        reads: reads,
        writes: writes,
        clears: clears,
        sourcesByTarget: sources,
        trigger: 'ISSUE_UPDATED',
        orderedComponents: ['TRIGGER', 'ACTION'],
        conditions: [],
        asynchronous: asynchronous,
        allowOtherRuleTrigger: allowRuleTrigger,
        actor: 'AUTOMATION',
        revision: 'r-' + id,
        exportVersion: '1',
        complete: true
    )
}

AutomationRuleSnapshot writerA = automationRule(
    541L, ['field:source-a'], ['field:parent'], [],
    ['field:parent': ['field:source-a']], true, true)
AutomationRuleSnapshot writerB = automationRule(
    562L, ['field:source-b'], ['field:parent'], ['field:parent'],
    ['field:parent': ['field:source-b']], false, false)
AutomationRuleSnapshot chainReader = automationRule(
    600L, ['field:parent'], ['link:900'], [],
    ['link:900': ['field:parent']], false, true)
AutomationRuleSnapshot invalidTypeWriter = automationRule(
    700L, ['field:source-a'], ['field:parent'], [],
    ['field:parent': ['field:source-a']], false, false, [200L, 999L])

HierarchySnapshot hierarchy = new HierarchySnapshot(
    levels: [
        new HierarchyLevel(rank: 2L, levelId: 'upper', name: 'Upper', issueTypeIds: [300L]),
        new HierarchyLevel(rank: 1L, levelId: 'lower', name: 'Lower', issueTypeIds: [200L])
    ],
    fingerprint: 'automation-hierarchy-fingerprint'
)
AutomationAnalysisContext context = new AutomationAnalysisContext(
    scope: selectedScope,
    hierarchy: hierarchy,
    hierarchyTargets: ['field:parent'],
    structureConsumedValues: ['field:parent', 'link:900']
)
ReadResult<List<AutomationRuleSnapshot>> analyzerRules = ReadResult.complete(
    [writerA, writerB, chainReader, invalidTypeWriter])
AutomationAnalysis analysis = new CoreAutomationAnalyzer().analyze(
    analyzerRules, auditRead, context)

check('multiple overlapping writers are detected',
    analysis.findings.findAll { it.type == AutomationConflictType.MULTIPLE_WRITERS }.size(), 1)
check('conflicting source fields are detected',
    analysis.findings.findAll { it.type == AutomationConflictType.CONFLICTING_SOURCES }.size(), 1)
check('clear-on-empty risk is detected',
    analysis.findings.findAll { it.type == AutomationConflictType.CLEAR_ON_EMPTY }.size(), 1)
check('asynchronous last-writer race is detected',
    analysis.findings.findAll { it.type == AutomationConflictType.ASYNCHRONOUS_RACE }.size(), 1)
check('possible rule chain is detected',
    analysis.findAll(AutomationConflictType.POSSIBLE_CHAIN).size(), 1)
check('hierarchy-invalid target issue type is detected',
    analysis.findAll(AutomationConflictType.INVALID_TARGET_LEVEL).size(), 1)
ok('Structure-consumed relation writes are detected',
    analysis.findAll(AutomationConflictType.STRUCTURE_CONSUMED_WRITE).size() >= 1)
check('partial audit coverage keeps analysis incomplete', analysis.complete, false)
check('partial audit blocker is explicit',
    analysis.blockers.contains('automation-audit-coverage'), true)

ReadResult<List<AutomationAuditSnapshot>> fullEmptyAudit = ReadResult.complete(
    [], Coverage.bounded(30L, 30L, false, '2026-08-20', '2026-09-18'))
AutomationAnalysis officialAnalysis = new CoreAutomationAnalyzer().analyze(
    officialRuleRead, fullEmptyAudit, context)
check('incompletely normalized official rule remains visible',
    officialAnalysis.rules*.ruleId, [9001L])
check('opaque official action keeps analysis incomplete',
    officialAnalysis.complete, false)
check('opaque official action has explicit blocker',
    officialAnalysis.blockers.contains('automation-rule-normalization'), true)

CoreAutomationAnalyzer analyzer = new CoreAutomationAnalyzer()
AutomationAnalysis noReads = analyzer.analyze(null, null, context.copyWith(scope: null))
check('missing automation inputs cannot establish a clean analysis',
    [noReads.complete, noReads.blockers, noReads.rules, noReads.findings],
    [false, ['analysis-scope', 'automation-audit-coverage', 'automation-rules'], [], []])
AutomationAnalysis missingHierarchy = analyzer.analyze(
    ReadResult.complete(null), fullEmptyAudit, context.copyWith(hierarchy: hierarchy.copyWith(levels: null)))
check('an absent rule payload is not an empty export', missingHierarchy.blockers,
    ['automation-rules', 'jira-hierarchy'])
AutomationAnalysis emptyExport = analyzer.analyze(ReadResult.complete([]), fullEmptyAudit, context)
check('a complete empty export is conclusive', [emptyExport.complete, emptyExport.findings], [true, []])

AutomationRuleSnapshot globalWriter = writerA.copyWith(projectIds: [], issueTypeIds: [],
    asynchronous: false, sourcesByTarget: [:], revision: ' ')
AutomationRuleSnapshot globalReader = chainReader.copyWith(projectIds: null, issueTypeIds: null,
    writes: [], sourcesByTarget: null, revision: null)
List<AutomationRuleSnapshot> mixedRules = [globalReader,
    writerB.copyWith(enabled: false), writerB.copyWith(projectIds: [999L]),
    writerB.copyWith(issueTypeIds: [300L]), globalWriter]
AutomationAnalysis globals = analyzer.analyze(ReadResult.complete(mixedRules), fullEmptyAudit, context)
check('disabled and unrelated rules cannot contribute evidence', globals.rules*.ruleId, [600L, 541L])
check('global rules can feed each other without manufacturing writer conflicts', globals.findings*.type,
    [AutomationConflictType.POSSIBLE_CHAIN, AutomationConflictType.STRUCTURE_CONSUMED_WRITE])
check('unversioned rules do not supply fingerprint evidence', globals.findings*.requirements, [[], []])
check('missing rule revisions do not turn current warnings into blockers', globals.complete, true)

List<AutomationRuleSnapshot> sameProject = [writerA.copyWith(asynchronous: false, writes: ['field:parent', 'link:900']),
    writerB.copyWith(allowOtherRuleTrigger: true, reads: [], writes: ['field:parent', 'link:900'], clears: ['link:900', 'field:parent'],
        sourcesByTarget: ['field:parent': ['field:source-a']])]
AutomationAnalysis disjointTypes = analyzer.analyze(ReadResult.complete([
    sameProject[0], sameProject[1].copyWith(issueTypeIds: [300L])
]), fullEmptyAudit, context.copyWith(scope: selectedScope.copyWith(issueTypeIds: [])))
check('project overlap alone is not a competing write across disjoint issue types',
    disjointTypes.findAll(AutomationConflictType.MULTIPLE_WRITERS), [])
AutomationAnalysis matching = analyzer.analyze(ReadResult.complete(sameProject), fullEmptyAudit, context)
check('writers with the same sources do not create a source conflict',
    matching.findAll(AutomationConflictType.CONFLICTING_SOURCES), [])
check('synchronous writers do not get an asynchronous warning',
    matching.findAll(AutomationConflictType.ASYNCHRONOUS_RACE), [])
check('two independent targets get their own ordered writer findings',
    matching.findAll(AutomationConflictType.MULTIPLE_WRITERS)*.target, ['field:parent', 'link:900'])
check('each conflict records both rule revisions',
    matching.findAll(AutomationConflictType.MULTIPLE_WRITERS)*.requirements.collect { it*.fingerprint },
    [['r-541', 'r-562'], ['r-541', 'r-562']])
check('clear warnings are ordered by target even if rule action order is reversed',
    matching.findAll(AutomationConflictType.CLEAR_ON_EMPTY)*.target, ['field:parent', 'link:900'])

// The analyzer also accepts typed snapshots directly, without the JSON parsers.
def clearWarnings = analyzer.analyze(ReadResult.complete([
    writerB.copyWith(clears: ['link:900', null, 'field:parent'])
]), fullEmptyAudit, context).findAll(AutomationConflictType.CLEAR_ON_EMPTY)
check('clear warnings from a direct snapshot sort a null target first',
    clearWarnings*.target, [null, 'field:parent', 'link:900'])

AutomationAnalysis separateProjects = analyzer.analyze(ReadResult.complete([
    writerA, writerB.copyWith(projectIds: [102L])
]), fullEmptyAudit, context.copyWith(scope: selectedScope.copyWith(projectIds: [101L, 102L])))
check('two projects in the report do not make their project-local rule writes compete',
    [separateProjects.rules*.ruleId, separateProjects.findAll(AutomationConflictType.MULTIPLE_WRITERS)],
    [[541L, 562L], []])

AutomationAnalysis globalAndLocal = analyzer.analyze(ReadResult.complete([
    writerA, writerB.copyWith(projectIds: null, issueTypeIds: null, sourcesByTarget: null)
]), fullEmptyAudit, context)
check('a global rule competes with the local writer',
    globalAndLocal.findAll(AutomationConflictType.MULTIPLE_WRITERS)*.ruleIds, [[541L, 562L]])
check('a missing source set is distinct from the local rule source',
    globalAndLocal.findAll(AutomationConflictType.CONFLICTING_SOURCES)*.target, ['field:parent'])

ReadResult<List<AutomationRuleSnapshot>> writerRules = ReadResult.complete([writerA])
check('the writer has a valid target in the original hierarchy',
    analyzer.analyze(writerRules, fullEmptyAudit, context).findAll(AutomationConflictType.INVALID_TARGET_LEVEL), [])
AutomationAnalysis emptyLevel = analyzer.analyze(writerRules, fullEmptyAudit,
    context.copyWith(hierarchy: hierarchy.copyWith(levels: [hierarchy.levels[1].copyWith(issueTypeIds: [])])))
check('a hierarchy level without assignments does not validate a rule target',
    emptyLevel.findAll(AutomationConflictType.INVALID_TARGET_LEVEL)*.target, ['field:parent'])

AutomationRuleSnapshot nonChainingReader = chainReader.copyWith(allowOtherRuleTrigger: false)
AutomationAnalysis unchained = analyzer.analyze(ReadResult.complete([writerA, nonChainingReader]), fullEmptyAudit, context)
check('a downstream rule that disallows other rule triggers is not reported as an automation chain',
    [unchained.rules*.ruleId, unchained.findAll(AutomationConflictType.POSSIBLE_CHAIN)], [[541L, 600L], []])

Set<String> providerMethods = JsonAutomationProvider.declaredMethods*.name as Set<String>
ok('JSON provider exposes readRules', providerMethods.contains('readRules'))
ok('JSON provider exposes readAudit', providerMethods.contains('readAudit'))
ok('JSON provider exposes no Automation mutation method',
    providerMethods.intersect([
        'writeRule', 'updateRule', 'deleteRule', 'enableRule',
        'disableRule', 'importRule', 'publishRule'
    ] as Set<String>).isEmpty())

File providerSource = new File(System.getProperty('repoRoot', '.'),
    'jira/structuredoctor/JsonAutomationProvider.groovy')
if (providerSource.isFile()) {
    String providerText = providerSource.getText('UTF-8')
    ok('JSON provider source contains no Automation write verbs',
        !(providerText =~ /(?i)\b(updateRule|deleteRule|enableRule|disableRule|importRule|publishRule)\b/).find())
}

String officialFixtureText = new File(fixtureRoot, 'automation-rules-official.json')
    .getText('UTF-8')
ok('official fixture proves script payload is treated as inert data',
    officialFixtureText.contains('throw new IllegalStateException'))

['automationRuleExport1', 'automationRuleExport2'].eachWithIndex {
    String propertyName, int index ->
        String exportPath = System.getProperty(propertyName)
        if (exportPath != null && !exportPath.trim().isEmpty()) {
            ReadResult<List<AutomationRuleSnapshot>> actualExport =
                new JsonAutomationProvider(new File(exportPath).bytes, null, 1048576)
                    .readRules(selectedScope.copyWith(
                        projectIds: [], issueTypeIds: [], fieldIds: [], linkTypeIds: []))
            check('authorized official export ' + (index + 1) + ' parses',
                actualExport.state, ReadState.COMPLETE)
            ok('authorized official export ' + (index + 1) + ' contains rules',
                actualExport.value != null && !actualExport.value.isEmpty())
            println 'AUTHORIZED_EXPORT_' + (index + 1) +
                ' state=' + actualExport.state +
                ' rules=' + (actualExport.value?.size() ?: 0) +
                ' completeRules=' + (actualExport.value?.count {
                    AutomationRuleSnapshot value -> value.complete
                } ?: 0)
        }
}

println 'PASSED: ' + passed
println 'FAILED: ' + failed
failures.each { String failure -> println '  FAIL ' + failure }
if (failed > 0) {
    System.exit(1)
}
println 'ALL TESTS PASSED'
