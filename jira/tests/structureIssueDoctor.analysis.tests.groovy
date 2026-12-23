import structuredoctor.AutomationAnalysis
import structuredoctor.AutomationAuditSnapshot
import structuredoctor.AutomationRuleSnapshot
import structuredoctor.CausalContext
import structuredoctor.CausalEdge
import structuredoctor.CausalEdgeType
import structuredoctor.Confirmation
import structuredoctor.CoreAutomationAnalyzer
import structuredoctor.CoreCausalityEngine
import structuredoctor.CoreDuplicateAnalyzer
import structuredoctor.CoreHierarchyAnalyzer
import structuredoctor.CoreImpactSimulator
import structuredoctor.CoreProposalPlanner
import structuredoctor.DuplicateAnalysis
import structuredoctor.DuplicateGroup
import structuredoctor.DuplicateOccurrence
import structuredoctor.EvidenceRequirement
import structuredoctor.Finding
import structuredoctor.FindingType
import structuredoctor.GeneratorSnapshot
import structuredoctor.HierarchyAnalysis
import structuredoctor.HierarchyLevel
import structuredoctor.HierarchySnapshot
import structuredoctor.ImpactResult
import structuredoctor.IssueRelationSnapshot
import structuredoctor.OccurrenceSnapshot
import structuredoctor.ProposalCandidate
import structuredoctor.ProposalPlan
import structuredoctor.ProposalSource
import structuredoctor.ReadResult
import structuredoctor.RepairKind
import structuredoctor.RepairPackage
import structuredoctor.RepairSelection
import structuredoctor.RepairStrategy
import structuredoctor.SimulationRequest
import structuredoctor.StructureSnapshot

// The analysers, the causality grading, the impact simulator and the
// proposal planner on the edges of their input: missing or contradictory
// evidence must block, never pass as a clean result.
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

// Two levels: Epic (rank 2, type 300) above Story (rank 1, type 200).
HierarchySnapshot hierarchy = new HierarchySnapshot(levels: [
    new HierarchyLevel(rank: 2L, levelId: 'epic', name: 'Epic', issueTypeIds: [300L]),
    new HierarchyLevel(rank: 1L, levelId: 'story', name: 'Story', issueTypeIds: [200L])
], fingerprint: 'hierarchy-r1')
GeneratorSnapshot generator = new GeneratorSnapshot(generatorId: 21L, moduleKey: 'synthetic:extender',
    type: 'EXTENDER', order: 1, enabled: true, parameters: [:], revision: 'generator-r1', complete: true)
Closure<IssueRelationSnapshot> relation = { long issueId, long typeId, Long nativeParentId, List<Long> leading ->
    new IssueRelationSnapshot(issueId: issueId, issueTypeId: typeId, projectId: 10L,
        issueKey: 'DEMO-' + issueId, summary: 'Item ' + issueId, issueTypeName: 'Type ' + typeId,
        nativeParentId: nativeParentId, leadingParentIds: leading, revisions: [issue: 'rev-' + issueId])
}
Closure<OccurrenceSnapshot> occurrence = { String id, long issueId, Long parentId ->
    new OccurrenceSnapshot(occurrenceId: id, issueId: issueId, rowId: 'row-' + id,
        parentPath: parentId == null ? [] : [parentId], parentIssueId: parentId,
        depth: parentId == null ? 0 : 1, position: 0, provenance: 'GENERATED', creatorId: '21',
        provenanceComplete: true)
}
Closure<StructureSnapshot> snapshotOf = { List<OccurrenceSnapshot> occurrences, List<IssueRelationSnapshot> relations ->
    new StructureSnapshot(structureId: 9L, revision: 'r1', hierarchy: hierarchy, generators: [generator],
        occurrences: occurrences, relations: relations, fingerprint: 'forest-r1', complete: true)
}

// ---------------------------------------------------------------- Automation
AutomationRuleSnapshot rule = new AutomationRuleSnapshot(ruleId: 71L, enabled: true, projectIds: [10L],
    issueTypeIds: [200L], reads: [], writes: ['field:parent'], clears: [], sourcesByTarget: [:],
    trigger: 'issue-created', orderedComponents: ['TRIGGER'], conditions: [], asynchronous: false,
    allowOtherRuleTrigger: false, actor: 'CONFIGURED_ACTOR', revision: 'rule-r1', exportVersion: '1',
    complete: true)
AutomationAnalysis unscoped = new CoreAutomationAnalyzer().analyze(
    ReadResult.complete([rule]), ReadResult.complete([] as List<AutomationAuditSnapshot>), null)
check('analysis without context names scope and hierarchy as blockers', unscoped.blockers,
    ['analysis-scope', 'jira-hierarchy'])
ok('analysis without context is incomplete', !unscoped.complete)
check('without a scope every enabled rule is relevant', unscoped.rules*.ruleId, [71L])
check('a single writer is no conflict', unscoped.findings, [])

// ----------------------------------------------------------------- Causality
CoreCausalityEngine causality = new CoreCausalityEngine()
CausalEdge edge = new CausalEdge(id: 'edge-1', type: CausalEdgeType.AUTOMATION_TO_JIRA_DATA,
    fromId: 'automation-rule:71', toId: 'jira-issue:1000', evidenceId: 'audit-1', present: true, direct: true)
CausalContext context = new CausalContext(findingId: 'finding-1', edges: [edge], configurationConflict: false,
    auditCoverage: null, requirements: [], blockers: [])
fails('missing causal context', IllegalArgumentException, 'findingId is required') { causality.claim(null) }
fails('blank finding', IllegalArgumentException, 'findingId is required') {
    causality.claim(context.copyWith(findingId: ' '))
}
fails('edge without identity', IllegalArgumentException, 'causal edge identity is incomplete') {
    causality.claim(context.copyWith(edges: [edge.copyWith(toId: '')]))
}
fails('present edge without evidence', IllegalArgumentException, 'present causal edge requires evidence') {
    causality.claim(context.copyWith(edges: [edge.copyWith(evidenceId: null)]))
}
fails('direct edge that is absent', IllegalArgumentException, 'direct causal edge must be present') {
    causality.claim(context.copyWith(edges: [edge.copyWith(present: false, evidenceId: null)]))
}

// ---------------------------------------------------------------- Duplicates
CoreDuplicateAnalyzer duplicates = new CoreDuplicateAnalyzer()
DuplicateAnalysis noForest = duplicates.analyze(null)
check('no snapshot: no groups', noForest.groups, [])
check('no snapshot: forest blocker', noForest.blockers, ['structure-forest'])
ok('no snapshot: incomplete', !noForest.complete)

List<IssueRelationSnapshot> relations = [
    relation(2000L, 300L, null, []), relation(2001L, 300L, null, []), relation(1000L, 200L, 2000L, [2000L])]
DuplicateAnalysis placed = duplicates.analyze(snapshotOf([
    occurrence('epic-root', 2000L, null), occurrence('epic-nested', 2000L, 2001L),
    occurrence('story-root', 1000L, null), occurrence('story-under-epic', 1000L, 2000L)], relations))
DuplicateGroup epicGroup = placed.groups.find { DuplicateGroup group -> group.issueId == 2000L }
DuplicateGroup storyGroup = placed.groups.find { DuplicateGroup group -> group.issueId == 1000L }
check('a top-level item is valid only as a root', epicGroup.occurrences*.hierarchyValid, [true, false])
check('the single valid top-level occurrence is recommended', epicGroup.recommendedOccurrenceId, 'epic-root')
check('a lower-level root is not hierarchy-valid', storyGroup.occurrences*.hierarchyValid, [false, true])
check('the lower-level occurrence under its parent is recommended',
    storyGroup.recommendedOccurrenceId, 'story-under-epic')
ok('both groups are selectable', placed.groups.every { DuplicateGroup group -> group.selectable })
ok('the complete analysis has no blockers', placed.complete && placed.blockers.isEmpty())

List<OccurrenceSnapshot> twice = [occurrence('a', 1000L, 2000L), occurrence('b', 1000L, 2000L)]
List<OccurrenceSnapshot> permanentSiblings = twice.collect { it.copyWith(provenance: 'PERMANENT', creatorId: null) }
DuplicateGroup repeatedPlacement = duplicates.analyze(snapshotOf(permanentSiblings, relations)).groups[0]
check('two permanent rows at the same position do not imply generated overlap', repeatedPlacement.explanations,
    ['No enabled duplicates filter is present', 'Semantically identical occurrences remain separate physical rows'])
GeneratorSnapshot secondSource = generator.copyWith(generatorId: 42L, order: 2)
DuplicateGroup overlappingSources = duplicates.analyze(snapshotOf([
    twice[0], twice[1].copyWith(creatorId: '42')
], relations).copyWith(generators: [generator, secondSource])).groups[0]
check('coincident rows from different sources are not described as semantically identical',
    overlappingSources.explanations, ['Multiple generators render this work item', 'No enabled duplicates filter is present'])
DuplicateAnalysis incompleteGenerator = duplicates.analyze(
    snapshotOf(twice, relations).copyWith(generators: [generator.copyWith(complete: false)]))
check('an incomplete generator blocks the group', incompleteGenerator.blockers, ['structure-generators'])
ok('an incomplete generator makes the analysis incomplete', !incompleteGenerator.complete)
DuplicateAnalysis withoutHierarchy = duplicates.analyze(snapshotOf(twice, relations).copyWith(hierarchy: null))
ok('a missing hierarchy blocks the group', withoutHierarchy.blockers.contains('jira-hierarchy'))
DuplicateAnalysis unknownType = duplicates.analyze(snapshotOf(twice, [relation(1000L, 999L, null, [])]))
check('an issue type outside the hierarchy blocks the group',
    unknownType.groups[0].blockers, ['jira-hierarchy', 'no-hierarchy-valid-occurrence'])
DuplicateAnalysis sameRow = duplicates.analyze(snapshotOf(
    [occurrence('a', 1000L, 2000L), occurrence('a', 1000L, 2000L)], relations))
ok('a repeated occurrence ID blocks the group',
    sameRow.groups[0].blockers.contains('physical-occurrence-identity'))
ok('a repeated occurrence ID is not selectable', !sameRow.groups[0].selectable)
DuplicateAnalysis missingIdentity = duplicates.analyze(snapshotOf([
    twice[0], twice[1].copyWith(occurrenceId: null)
], relations))
check('a physical row without a stable occurrence ID stays visible but cannot be selected',
    [missingIdentity.complete, missingIdentity.groups[0].selectable, missingIdentity.groups[0].occurrences*.rowId,
     missingIdentity.groups[0].blockers],
    [false, false, twice*.rowId, ['physical-occurrence-identity']])

// ----------------------------------------------------------------- Hierarchy
CoreHierarchyAnalyzer hierarchyAnalyzer = new CoreHierarchyAnalyzer()
HierarchyAnalysis sharedType = hierarchyAnalyzer.analyze(snapshotOf([], relations).copyWith(
    hierarchy: hierarchy.copyWith(levels: [hierarchy.levels[0],
        hierarchy.levels[1].copyWith(issueTypeIds: [200L, 300L])])))
check('an issue type on two levels blocks the analysis', sharedType.blockers, ['jira-hierarchy'])
check('a blocked hierarchy reports no findings', sharedType.findings, [])
HierarchyAnalysis repeatedRelation = hierarchyAnalyzer.analyze(
    snapshotOf([], relations + [relation(1000L, 200L, 2000L, [2000L])]))
check('a repeated relation blocks the analysis', repeatedRelation.blockers, ['jira-relations'])
check('missing relations', hierarchyAnalyzer.analyze(snapshotOf([], null)).blockers, ['jira-relations'])
check('missing forest', hierarchyAnalyzer.analyze(snapshotOf(null, relations)).blockers, ['structure-forest'])

HierarchyAnalysis findings = hierarchyAnalyzer.analyze(snapshotOf([
    occurrence('occ-b', 1000L, 2001L), occurrence('occ-a', 1000L, 2001L), occurrence('ghost', 4242L, null)
], [
    relation(2000L, 300L, null, []), relation(2001L, 300L, null, []),
    relation(2002L, 200L, null, [2000L, 2001L]),
    relation(1000L, 200L, 2002L, [2001L]),
    relation(1001L, 777L, null, []),
    relation(1002L, 200L, 5555L, []),
    relation(1003L, 200L, 1001L, [])
]))
check('findings sort by issue, type and occurrences', findings.findings.collect { Finding finding ->
    finding.issueId + ':' + finding.type + ':' + finding.occurrenceIds.join(',')
}, [
    '1000:CONFLICTING_PARENT:', '1000:INVALID_LEVEL:', '1000:WRONG_PATH:occ-a', '1000:WRONG_PATH:occ-b',
    '2002:CONFLICTING_PARENT:'
])
check('competing parents are named', findings.findings.find { Finding finding ->
    finding.issueId == 2002L }.summary, 'Multiple parent relationships compete')
check('unknown types, parents and issues block the analysis', findings.blockers,
    ['jira-hierarchy', 'jira-relations'])
ok('a blocked hierarchy analysis is incomplete', !findings.complete)
check('every finding depends on the hierarchy fingerprint',
    findings.findings.collect { Finding finding -> finding.requirements[0].fingerprint }.unique(),
    ['hierarchy-r1'])

// A forest can outlive a Jira relation or the generator that produced a row.
check('unavailable occurrence list does not imply no duplicates',
    duplicates.analyze(snapshotOf(null, relations)).blockers, ['structure-forest'])
DuplicateAnalysis noRelations = duplicates.analyze(snapshotOf(twice, null))
check('missing Jira relations prohibit choosing either retained row',
    noRelations.groups[0].blockers, ['jira-relations', 'no-hierarchy-valid-occurrence'])
check('missing Jira relations leave both paths invalid',
    noRelations.groups[0].occurrences*.hierarchyValid, [false, false])

List<OccurrenceSnapshot> overlap = [
    twice[0].copyWith(provenance: 'PERMANENT', creatorId: null),
    twice[1].copyWith(parentIssueId: 2001L, parentPath: [2001L])
]
GeneratorSnapshot filter = generator.copyWith(generatorId: 22L, type: 'DUPLICATES_FILTER', order: 0)
Closure<DuplicateGroup> filteredGroup = { List<GeneratorSnapshot> generators ->
    duplicates.analyze(snapshotOf(overlap, relations).copyWith(generators: generators)).groups[0]
}
String provenanceOverlap = 'Permanent and generated occurrences overlap'
check('an enabled filter before its source leaves a timing explanation',
    filteredGroup([filter, generator]).explanations,
    ['Occurrences follow multiple paths', provenanceOverlap, 'Duplicates filter runs before an occurrence source'])
check('a late filter does not get the early-filter explanation',
    filteredGroup([generator, filter.copyWith(order: 2)]).explanations,
    ['Occurrences follow multiple paths', provenanceOverlap])
check('a disabled filter is not evidence of deduplication',
    filteredGroup([generator, filter.copyWith(enabled: false)]).explanations,
    ['Occurrences follow multiple paths', provenanceOverlap, 'No enabled duplicates filter is present'])
check('a filter cannot be ordered relative to an unknown source',
    filteredGroup([filter]).explanations, ['Occurrences follow multiple paths', provenanceOverlap])
check('the native parent wins over another hierarchy-valid path',
    filteredGroup([filter, generator]).recommendedOccurrenceId, 'a')

DuplicateAnalysis brokenEvidence = duplicates.analyze(snapshotOf([
    twice[0].copyWith(occurrenceId: ' ', creatorId: ' '),
    twice[1].copyWith(provenance: ' ', creatorId: null)
], relations).copyWith(hierarchy: hierarchy.copyWith(fingerprint: ' '), fingerprint: ''))
check('blank row and provenance identities block selection even for valid paths', brokenEvidence.blockers,
    ['jira-hierarchy', 'occurrence-provenance', 'physical-occurrence-identity'])
check('blank snapshot fingerprints do not become evidence requirements',
    brokenEvidence.findings[0].requirements, [])
DuplicateAnalysis emptyLevels = duplicates.analyze(snapshotOf(twice, relations).copyWith(
    hierarchy: hierarchy.copyWith(levels: []), generators: null))
check('an empty hierarchy cannot validate any occurrence', emptyLevels.groups[0].blockers,
    ['jira-hierarchy', 'no-hierarchy-valid-occurrence'])
DuplicateAnalysis inconsistentLevels = duplicates.analyze(snapshotOf(twice, relations).copyWith(
    hierarchy: hierarchy.copyWith(levels: [hierarchy.levels[0],
        hierarchy.levels[1].copyWith(issueTypeIds: [200L, 300L])])))
check('a type assigned twice blocks duplicate selection', inconsistentLevels.blockers,
    ['jira-hierarchy', 'no-hierarchy-valid-occurrence'])
check('an occurrence whose apparent parent is absent is not recommended', duplicates.analyze(
    snapshotOf([twice[0], twice[1].copyWith(parentIssueId: 9999L, parentPath: [9999L])],
        relations)).groups[0].occurrences*.hierarchyValid, [true, false])

StructureSnapshot hierarchyInput = snapshotOf([], relations)
[null, hierarchyInput.copyWith(complete: false), hierarchyInput.copyWith(hierarchy: null),
 hierarchyInput.copyWith(hierarchy: hierarchy.copyWith(levels: null)),
 hierarchyInput.copyWith(hierarchy: hierarchy.copyWith(levels: [])),
 hierarchyInput.copyWith(hierarchy: hierarchy.copyWith(fingerprint: null)),
 hierarchyInput.copyWith(hierarchy: hierarchy.copyWith(
     levels: [hierarchy.levels[0].copyWith(issueTypeIds: null), hierarchy.levels[1]])),
 hierarchyInput.copyWith(hierarchy: hierarchy.copyWith(fingerprint: ' ')),
 hierarchyInput.copyWith(hierarchy: hierarchy.copyWith(
     levels: [hierarchy.levels[0].copyWith(issueTypeIds: [null]), hierarchy.levels[1]]))
].eachWithIndex { StructureSnapshot evidence, int index ->
    HierarchyAnalysis unavailable = hierarchyAnalyzer.analyze(evidence)
    check('invalid hierarchy evidence ' + index, [unavailable.complete, unavailable.blockers, unavailable.findings],
        [false, ['jira-hierarchy'], []])
}
HierarchyAnalysis disagreement = hierarchyAnalyzer.analyze(snapshotOf([], [
    relations[0], relations[1], relation(1000L, 200L, 2000L, [2000L, 2001L])
]))
check('an agreeing link does not erase another competing relationship',
    disagreement.findings*.type, [FindingType.CONFLICTING_PARENT])
check('competing relationships can be reported with complete input', disagreement.complete, true)

// -------------------------------------------------------------------- Impact
RepairPackage repairPackage = new RepairPackage(id: 'package-1', kind: RepairKind.STRUCTURE,
    strategy: RepairStrategy.RESTRICT_EXTENDER, findingGroupIds: ['dup-1', 'level-1'],
    affectedIssueIds: [1000L], generatorIds: [21L], beforeState: [:], afterState: [:],
    permanentRowIds: [], explanation: 'Restrict', warnings: [],
    confirmations: [Confirmation.STRUCTURE_CHANGE],
    requirements: [new EvidenceRequirement('structure:9', 's1', true)], blockers: [], selectable: true)
Finding duplicateFinding = new Finding(id: 'dup-1', type: FindingType.DUPLICATE, issueId: 1000L,
    occurrenceIds: ['a', 'b'], summary: 'dup', requirements: [], blockers: [])
Finding levelFinding = new Finding(id: 'level-1', type: FindingType.INVALID_LEVEL, issueId: 1000L,
    occurrenceIds: [], summary: 'level', requirements: [], blockers: [])
StructureSnapshot before = snapshotOf([occurrence('a', 1000L, 2000L), occurrence('b', 1000L, 2001L)], relations)
SimulationRequest simulation = new SimulationRequest(beforeSnapshot: before,
    afterSnapshot: before.copyWith(occurrences: [occurrence('a', 1000L, 2000L).copyWith(position: 3)]),
    repairPackage: repairPackage, retainOccurrenceByGroup: [:], selectedFindingIds: ['dup-1', 'level-1'],
    approvedNewFindingIds: [], beforeFindings: [duplicateFinding, levelFinding], afterFindings: [],
    currentFingerprints: ['structure:9': 's1'], selectedPermanentRowIds: [], capabilityAvailable: true)
CoreImpactSimulator simulator = new CoreImpactSimulator()
ImpactResult missingInput = simulator.simulate(null)
check('missing simulation input', missingInput.blockers, ['simulation-input'])
ok('missing simulation input is neither complete nor safe', !missingInput.complete && !missingInput.safeToApply)
ImpactResult moved = simulator.simulate(simulation)
check('a repositioned occurrence is moved', moved.moved, ['a'])
check('a dropped occurrence is removed', moved.removed, ['b'])
check('only the duplicate finding needs a retained occurrence', moved.blockers,
    ['retain-occurrence-required:dup-1'])
ImpactResult blockedInput = simulator.simulate(simulation.copyWith(
    beforeSnapshot: before.copyWith(complete: false),
    afterSnapshot: before.copyWith(occurrences: [occurrence('a', 1000L, 2000L), occurrence('a', 1000L, 2001L),
        occurrence(null, 1000L, null)]),
    repairPackage: repairPackage.copyWith(selectable: false),
    retainOccurrenceByGroup: ['dup-1': 'a']))
check('incomplete population, blocked package and broken identities all block', blockedInput.blockers, [
    'incomplete-before-population', 'invalid-after-occurrence-identity', 'repair-package-blocked'])
ok('an incomplete before population is not a complete simulation', !blockedInput.complete)

// ------------------------------------------------------------------ Planning
CoreProposalPlanner planner = new CoreProposalPlanner()
ProposalPlan nothing = planner.plan(null, null, null, null)
check('every missing planning input is named', nothing.blockers,
    ['structure-snapshot', 'duplicate-analysis', 'repair-selection', 'proposal-source'])
check('a blocked plan has no packages', nothing.packages, [])

Closure<DuplicateGroup> group = { String id, boolean selectable ->
    new DuplicateGroup(id: id, issueId: 1000L, occurrences: [
        new DuplicateOccurrence(occurrenceId: id + '-keep', retainChoiceId: 'retain:' + id + '-keep',
            ordinal: 1, rowId: 'r', parentPath: [2000L], parentIssueId: 2000L, provenance: 'GENERATED',
            creatorId: '21', hierarchyValid: true, nativeHierarchy: true, recommended: true, explanations: [])],
        recommendedOccurrenceId: id + '-keep', selectable: selectable, explanations: [], blockers: [])
}
DuplicateAnalysis groups = new DuplicateAnalysis(groups: [group('g1', true), group('g2', false)],
    findings: [], complete: true, blockers: [])
StructureSnapshot planned = snapshotOf([occurrence('a', 1000L, 2000L)], relations)
ProposalSource unused = { StructureSnapshot ignored -> ReadResult.complete([] as List<ProposalCandidate>) } as ProposalSource
ProposalPlan badSelection = planner.plan(planned, groups, new RepairSelection(
    findingGroupIds: ['g1', 'g1', 'g2'], retainOccurrenceByGroup: [g1: 'g1-keep', g2: 'g2-keep', g9: 'x'],
    selectedPermanentRowIds: []), unused)
check('repeated, blocked and stray selections are named', badSelection.blockers, [
    'blocked-finding-group:g2', 'duplicate-finding-selection', 'unexpected-retain-selection:g9'])
ok('an invalid selection is incomplete', !badSelection.complete)

ProposalCandidate candidate = new ProposalCandidate(sourceId: 'candidate-1',
    strategy: RepairStrategy.RESTRICT_EXTENDER, kind: RepairKind.STRUCTURE, findingGroupIds: ['g1'],
    affectedIssueIds: [1000L, 4242L], generatorIds: [21L, 99L], beforeState: [enabled: true],
    afterState: [enabled: false], permanentRowIds: [], explanation: 'Restrict', warnings: [],
    requirements: [new EvidenceRequirement('jira-hierarchy', 'other-hierarchy', true)], blockers: [])
ProposalSource source = { StructureSnapshot ignored -> ReadResult.complete([candidate]) } as ProposalSource
RepairSelection selection = new RepairSelection(findingGroupIds: ['g1'],
    retainOccurrenceByGroup: [g1: 'g1-keep'], selectedPermanentRowIds: [])
RepairPackage conflicting = planner.plan(planned, groups, selection, source).packages[0]
check('unknown dependencies and conflicting fingerprints block the package', conflicting.blockers, [
    'dependency-fingerprint:generator:99', 'dependency-fingerprint:jira-issue:4242',
    'dependency-conflict:jira-hierarchy'])
ok('a package with blockers is not selectable', !conflicting.selectable)
check('the first fingerprint of a source is kept',
    conflicting.requirements.find { EvidenceRequirement item -> item.source == 'jira-hierarchy' }.fingerprint,
    'hierarchy-r1')
RepairPackage unhierarchical = planner.plan(planned.copyWith(hierarchy: hierarchy.copyWith(fingerprint: null)),
    groups, selection, { StructureSnapshot ignored ->
        ReadResult.complete([candidate.copyWith(affectedIssueIds: [1000L], generatorIds: [21L], requirements: [])])
    } as ProposalSource).packages[0]
check('a hierarchy without fingerprint blocks the package', unhierarchical.blockers,
    ['dependency-fingerprint:jira-hierarchy'])

ProposalSource forbiddenRead = { StructureSnapshot ignored ->
    throw new AssertionError('Rejected selections must not query the proposal source')
} as ProposalSource
check('an incomplete snapshot blocks a proposal before any source call', planner.plan(
    planned.copyWith(complete: false), groups, selection, forbiddenRead).blockers, ['structure-snapshot'])
check('incomplete duplicate analysis blocks otherwise valid selections', planner.plan(
    planned, new DuplicateAnalysis(groups: groups.groups, findings: [], complete: false, blockers: ['structure-forest']),
    selection, forbiddenRead).blockers, ['duplicate-analysis'])
check('an explicit null selection list plans nothing', planner.plan(planned, groups,
    selection.copyWith(findingGroupIds: null), forbiddenRead).packages, [])
check('an unknown group is rejected without consulting proposal source', planner.plan(planned, groups,
    selection.copyWith(findingGroupIds: ['gone'], retainOccurrenceByGroup: [:]), forbiddenRead).blockers,
    ['unknown-finding-group:gone'])
check('a missing retain map cannot implicitly choose a row', planner.plan(planned, groups,
    selection.copyWith(retainOccurrenceByGroup: null), forbiddenRead).blockers,
    ['invalid-retain-occurrence:g1'])
check('a retain ID from a different group is not accepted', planner.plan(planned, groups,
    selection.copyWith(retainOccurrenceByGroup: [g1: 'g2-keep']), forbiddenRead).blockers,
    ['invalid-retain-occurrence:g1'])

[null, ReadResult.unavailable('proposal index unavailable'), ReadResult.complete(null)].each { result ->
    ProposalPlan unreadable = planner.plan(planned, groups, selection, { StructureSnapshot supplied ->
        assert supplied.is(planned)
        result
    } as ProposalSource)
    check('no authoritative candidate payload: ' + result?.state,
        [unreadable.complete, unreadable.blockers, unreadable.packages], [false, ['proposal-source'], []])
}
ProposalPlan irrelevant = planner.plan(planned, groups, selection, { StructureSnapshot ignored ->
    ReadResult.complete([candidate.copyWith(findingGroupIds: ['g8'])])
} as ProposalSource)
check('other groups cannot satisfy the selected repair', [irrelevant.complete, irrelevant.blockers, irrelevant.packages],
    [false, ['no-proposal:g1'], []])

println "Structure Doctor analysis tests: ${passed} passed, ${failed} failed"
if (!failures.isEmpty()) {
    failures.each { println '\nFAIL: ' + it }
    System.exit(1)
}
