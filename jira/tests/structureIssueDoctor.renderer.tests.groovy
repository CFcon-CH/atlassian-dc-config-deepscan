import structuredoctor.*

// Synthetic, permission-scoped records only. This exercises the actual mapper,
// analyzers and renderer, rather than checking source-code strings.
def relations = LiveJiraGateway.mapIssues([
    [issueId: 1L, issueTypeId: 10L, issueKey: 'DEMO-1', summary: 'Ziel A', issueTypeName: 'Ziel', leadingParentIds: []],
    [issueId: 2L, issueTypeId: 10L, issueKey: 'DEMO-2', summary: 'Ziel B', issueTypeName: 'Ziel', leadingParentIds: []],
    [issueId: 3L, issueTypeId: 20L, issueKey: 'DEMO-3', summary: 'KPI <script>alert(1)</script>', issueTypeName: 'KPI', nativeParentId: 1L, leadingParentIds: [1L]],
    [issueId: 4L, issueTypeId: 20L, issueKey: 'DEMO-4', summary: 'KPI ohne Zuordnung', issueTypeName: 'KPI', leadingParentIds: []]
])
def hierarchy = new HierarchySnapshot(levels: [
    new HierarchyLevel(rank: 2L, levelId: 'goal', name: 'Strategisches Ziel', issueTypeIds: [10L]),
    new HierarchyLevel(rank: 1L, levelId: 'kpi', name: 'Aktionsfeld', issueTypeIds: [20L])
], fingerprint: 'hierarchy-1')
def occurrence = { String id, long issueId, Long parent, String provenance ->
    new OccurrenceSnapshot(occurrenceId: id, issueId: issueId, rowId: id,
        parentIssueId: parent, parentPath: parent == null ? [] : [parent],
        depth: parent == null ? 0 : 1, position: 0, provenance: provenance,
        creatorId: provenance == 'PERMANENT' ? null : '21', provenanceComplete: true)
}
def snapshot = new StructureSnapshot(structureId: 9L, revision: 'v1', hierarchy: hierarchy,
    generators: [new GeneratorSnapshot(generatorId: 21L, moduleKey: 'synthetic:children',
        type: 'EXTENDER', order: 1, enabled: true, parameters: [:], revision: 'g1', complete: true)],
    occurrences: [occurrence('r1', 1L, null, 'PERMANENT'), occurrence('r2', 2L, null, 'PERMANENT'),
        occurrence('keep', 3L, 1L, 'ADVANCED_ROADMAPS'), occurrence('remove', 3L, 2L, 'PERMANENT'),
        occurrence('orphan', 4L, null, 'PERMANENT')],
    relations: relations, fingerprint: 'forest-1', complete: true)
def coverage = ['jira-hierarchy', 'structure-snapshot', 'jira-data', 'automation-rules', 'automation-audit'].collect { name ->
    new SourceCoverage(source: name, provider: 'LIVE',
        state: name.startsWith('automation') ? ReadState.UNAVAILABLE : ReadState.COMPLETE,
        reason: name.startsWith('automation') ? 'API not proven' : null)
}
def analysis = new DoctorAnalysis(snapshotId: 'analysis-synthetic', structureId: 9L,
    requestedAuditDays: 7, snapshot: snapshot, coverage: coverage,
    hierarchy: new CoreHierarchyAnalyzer().analyze(snapshot),
    duplicates: new CoreDuplicateAnalyzer().analyze(snapshot),
    causalClaims: [], complete: false, blockers: ['automation-rules', 'automation-audit'])
def renderer = new DoctorRenderer()
def catalogue = ReadResult.complete([new StructureChoice(id: 9L, name: 'Demo Portfolio')])
String page = renderer.render(catalogue, analysis, null)
def failures = []
int passed = 0
def check = { String name, boolean result -> if (result) passed++ else failures.add(name) }
check('readable issue key survives mapper', page.contains('DEMO-3'))
check('title is HTML escaped', page.contains('KPI &lt;script&gt;alert(1)&lt;/script&gt;'))
check('no injected script', !page.contains('<script>alert(1)</script>'))
check('type is displayed', page.contains('Vorgangstyp: KPI'))
check('expected Jira parent is named', page.contains('Jira-Parent (Soll f\u00FCr die Structure)'))
check('actual Structure parent is named separately', page.contains('Parent in der Structure (Ist)'))
check('orphan is not equated with invalid Jira data', page.contains('nicht automatisch ein Fehler'))
check('read-only investigation is distinguished from repair', page.contains('Pr\u00FCfschritt, keine automatische Reparatur'))
check('missing automation is not a clean bill of health', page.contains('Nicht gepr\u00FCft: Automation-Regeln'))
check('false negative conflict message absent', !page.contains('Keine belegten Konflikte.'))
check('unavailable rules do not become a total of zero', page.contains('Gesamtzahl aktiver Regeln unbekannt'))
check('unavailable audit does not become an absence claim', page.contains('kein Nachweis f\u00FCr ausgebliebene Ausf\u00FChrungen'))
check('duplicate choice is opt-in', page.contains('De-Dupe f\u00FCr diese Gruppe'))
check('duplicate evidence remains understandable', page.contains('Die Vorkommen liegen auf unterschiedlichen Structure-Pfaden.'))
def wrongLevel = snapshot.copyWith(occurrences: snapshot.occurrences.collect {
    it.occurrenceId == 'remove' ? occurrence('remove', 3L, null, 'PERMANENT') : it
})
String mixedLevels = renderer.render(catalogue, analysis.copyWith(snapshot: wrongLevel,
    hierarchy: new CoreHierarchyAnalyzer().analyze(wrongLevel),
    duplicates: new CoreDuplicateAnalyzer().analyze(wrongLevel)), null)
check('a misplaced root row is shown as a measured hierarchy mismatch, not missing evidence',
    (mixedLevels =~ /Direkte Hierarchiestufe: <strong>passt<\/strong>/).count == 1 &&
    (mixedLevels =~ /Direkte Hierarchiestufe: <strong>passt nicht<\/strong>/).count == 1)
check('only duplicate groups have finding checkboxes', (page =~ /class="finding"/).count == 1)
check('hierarchy findings have issue-specific cards', (page =~ /class="finding-card"/).count == 2)
check('no selection is prechecked', !(page =~ /<input[^>]+\schecked(?:\s|>)/).find())
check('selected structure is preserved', page.contains('value="9" selected'))
check('audit window is preserved', page.contains('max="365" value="7"'))
check('issue link has safe context-relative destination', page.contains('href="../../../../browse/DEMO-3"'))
def report = new DoctorReportSupport(analysis)
String structurePath = report.path([1L, 2L], 3L)
check('path separators use an HTML-encoded ASCII chevron',
    (structurePath =~ /<span aria-hidden="true"> &gt; <\/span>/).count == 2)
check('path separator survives a Latin-1 encoding round trip',
    new String(structurePath.getBytes('ISO-8859-1'), 'ISO-8859-1') == structurePath)
check('path keeps all work-item links in order',
    structurePath.indexOf('DEMO-1') < structurePath.indexOf('DEMO-2') &&
        structurePath.indexOf('DEMO-2') < structurePath.indexOf('DEMO-3'))
check('root-only path has no separator', report.path([], 1L) == report.issue(1L))
def incomplete = analysis.copyWith(snapshot: snapshot.copyWith(complete: false),
    hierarchy: new HierarchyAnalysis(findings: [], complete: false, blockers: ['jira-hierarchy']),
    duplicates: new DuplicateAnalysis(groups: [], findings: [], complete: false, blockers: ['structure-snapshot']),
    coverage: coverage.collect { it.source == 'jira-hierarchy' ? it.copyWith(state: ReadState.UNAVAILABLE) : it })
String missing = renderer.render(catalogue, incomplete, null)
check('empty failed read does not claim no findings', missing.contains('Hierarchie nicht vollst\u00E4ndig gepr\u00FCft'))
check('empty failed duplicate read does not claim none', missing.contains('Duplikate nicht vollst\u00E4ndig gepr\u00FCft'))
String focused = renderer.render(catalogue, analysis.copyWith(issueKeyFilter: 'DEMO-4', displayIssueId: 4L), null)
check('display filter removes unrelated duplicate group', !focused.contains('class="finding"'))
check('display filter preserved', focused.contains('value="DEMO-4"'))
def titledRelations = relations.collect { it.copyWith(summary: 'Changed display title') }
check('display metadata does not change repair fingerprint',
    snapshot.planningFingerprint() == snapshot.copyWith(relations: titledRelations).planningFingerprint())
String fallback = renderer.render(catalogue, analysis.copyWith(snapshot: snapshot.copyWith(
    relations: relations.collect { it.copyWith(issueKey: null, summary: null, issueTypeName: null) })), null)
check('missing metadata is explicitly identified', fallback.contains('Vorgang #3 (Details nicht verf\u00FCgbar)'))
def cappedCoverage = coverage.collect { it.source == 'automation-audit' ?
    it.copyWith(state: ReadState.COMPLETE, coverage: Coverage.bounded(7L, 2L, true, '2026-09-19', '2026-09-20')) : it }
String capped = renderer.render(catalogue, analysis.copyWith(coverage: cappedCoverage), null)
check('COMPLETE state with capped audit coverage remains unverified', capped.contains('Ausf\u00FChrungen nicht vollst\u00E4ndig gepr\u00FCft.'))
check('actual read coverage is visible', capped.contains('2 von 7') && capped.contains('begrenzt'))
String unnormalized = renderer.render(catalogue, analysis.copyWith(
    coverage: coverage.collect { it.source == 'automation-rules' ? it.copyWith(state: ReadState.COMPLETE) : it },
    automation: new AutomationAnalysis(findings: [], rules: [], complete: false, blockers: ['automation-rule-normalization'])), null)
check('unsupported rule normalization cannot report no conflicts', !unnormalized.contains('Keine Konflikte nach den implementierten Regelpr\u00FCfungen erkannt.'))
def execution = new AutomationAuditSnapshot(ruleId: 9001L, issueId: 3L,
    occurredAt: '2026-09-20T12:00:00Z', action: 'RULE_EXECUTION', target: 'UNPROVEN_FIELD_EFFECT', successful: true, revision: 'r1')
String auditEvidence = renderer.render(catalogue, analysis.copyWith(auditEntries: [execution]), null)
check('audit association is visible', auditEvidence.contains('Erfolg protokolliert') && auditEvidence.contains('9001'))
check('audit association is not field-change proof', auditEvidence.contains('belegt keine konkrete Parent-\u00C4nderung'))
check('partial audit does not claim globally newest entries', auditEvidence.contains('h\u00F6chstens 20 der gelesenen Zuordnungen, nach Zeitpunkt sortiert'))
String auditFiltered = renderer.render(catalogue, analysis.copyWith(auditEntries: [execution], displayIssueId: 4L), null)
check('audit follows display-only issue filter', !auditFiltered.contains('Erfolg protokolliert'))
def movedRelations = relations.collect { it.copyWith(projectId: 99L) }
check('project scope affects repair fingerprint', snapshot.planningFingerprint() != snapshot.copyWith(relations: movedRelations).planningFingerprint())
def activeRule = new AutomationRuleSnapshot(ruleId: 9001L, enabled: true, projectIds: [], issueTypeIds: [],
    reads: [], writes: [], clears: [], sourcesByTarget: [:], trigger: 'test-trigger', orderedComponents: [],
    conditions: [], asynchronous: false, allowOtherRuleTrigger: false, actor: 'test', revision: 'r1', complete: false)
def activeAnalysis = new CoreAutomationAnalyzer().analyze(ReadResult.complete([
    activeRule, activeRule.copyWith(ruleId: 9002L, enabled: false)]), ReadResult.complete([]),
    new AutomationAnalysisContext(scope: new AnalysisScope(projectIds: [], issueTypeIds: [], fieldIds: [], linkTypeIds: []),
        hierarchy: hierarchy, hierarchyTargets: [], structureConsumedValues: []))
String activeEvidence = renderer.render(catalogue, analysis.copyWith(automation: activeAnalysis,
    coverage: coverage.collect { it.copyWith(state: ReadState.COMPLETE) }), null)
check('only enabled rules appear as active', activeEvidence.contains('1 aktive Regeln') && !activeEvidence.contains('<td>9002</td>'))
// Preserve the distinction between a measured disagreement and missing Jira evidence.
def duplicate = analysis.duplicates.groups[0]
String filteredDuplicate = renderer.render(catalogue, analysis.copyWith(displayIssueId: 3L), null)
check('focused report keeps the matching duplicate and omits unrelated hierarchy findings',
    filteredDuplicate.contains('class="duplicate-card"') && !filteredDuplicate.contains('DEMO-4'))

['jira-hierarchy', 'jira-data'].each { String missingSource ->
    String incompleteEvidence = renderer.render(catalogue, analysis.copyWith(coverage: coverage.collect {
        it.source == missingSource ? it.copyWith(state: ReadState.UNAVAILABLE, reason: 'source unavailable') : it
    }), null)
    check('missing ' + missingSource + ' suppresses the retain recommendation',
        incompleteEvidence.contains('Direkte Hierarchiestufe: <strong>nicht gepr\u00FCft</strong>') &&
        !incompleteEvidence.contains('class="badge">Empfehlung'))
    if (missingSource == 'jira-data') {
        check('missing Jira data suppresses parent agreement',
            incompleteEvidence.contains('mit Jira-Parent: <strong>nicht gepr\u00FCft</strong>'))
    }
}

String noParent = renderer.render(catalogue, analysis.copyWith(snapshot: snapshot.copyWith(relations: relations.collect {
    it.issueId == 3L ? it.copyWith(nativeParentId: null) : it
})), null)
check('known absence of a Jira parent has a different label',
    noParent.contains('mit Jira-Parent: <strong>kein Jira-Parent erfasst</strong>'))

def withoutJiraRow = snapshot.copyWith(relations: relations.findAll { it.issueId != 3L })
def blockedGroup = duplicate.copyWith(selectable: false, explanations: ['Missing <generator> evidence'],
    blockers: ['jira-data'])
String withheld = renderer.render(catalogue, analysis.copyWith(snapshot: withoutJiraRow,
    duplicates: analysis.duplicates.copyWith(groups: [blockedGroup])), null)
check('missing Jira record cannot claim an expected parent or verified agreement',
    withheld.contains('Jira-Parent (Soll f\u00FCr die Structure):</strong> Nicht ermittelt') &&
    withheld.contains('mit Jira-Parent: <strong>nicht gepr\u00FCft</strong>'))
check('blocked group cannot be selected', (withheld =~ /class="finding"[^>]+ disabled>/).find())
check('untranslated evidence is preserved and escaped', withheld.contains('Missing &lt;generator&gt; evidence'))

// The catalog and coverage table surface what was read, not assumed defaults.
String failedCatalog = renderer.render(ReadResult.failed('catalog read failed'), null, null)
check('catalog failure is explicit', failedCatalog.contains('catalog read failed') &&
    !failedCatalog.contains('value="9"'))
def boundedAudit = new SourceCoverage(source: 'automation-audit', provider: 'LIVE', state: ReadState.COMPLETE,
    coverage: Coverage.bounded(2L, 2L, false, null, null))
def extension = new SourceCoverage(source: 'future <provider>', provider: 'LIVE', state: ReadState.UNAVAILABLE,
    reason: 'not installed')
String extraSources = renderer.render(catalogue, analysis.copyWith(coverage: [boundedAudit, extension]), null)
check('unknown period and extension provider remain readable',
    extraSources.contains('Zeitraum: nicht angegeben bis nicht angegeben') &&
    extraSources.contains('future &lt;provider&gt;') && extraSources.contains('not installed'))

// A known Jira ancestor can be diagnosed even when it has no Structure row.
def ancestorIssue = relations[0].copyWith(summary: null)
def ancestorOnly = new Finding(id: 'ancestor-only', type: FindingType.ORPHAN, issueId: ancestorIssue.issueId,
    occurrenceIds: [], summary: 'Ancestor read from Jira', requirements: [], blockers: [])
def ancestorEvidence = snapshot.copyWith(occurrences: snapshot.occurrences.findAll { it.issueId != ancestorIssue.issueId },
    relations: [ancestorIssue] + relations.drop(1))
String ancestorPage = renderer.render(catalogue, analysis.copyWith(snapshot: ancestorEvidence,
    hierarchy: new HierarchyAnalysis(findings: [ancestorOnly], complete: true, blockers: [])), null)
check('Jira-only ancestor is linked by key and has no Structure placement',
    ancestorPage.contains('browse/DEMO-1') &&
    ancestorPage.contains('kein eigenes Vorkommen in dieser Structure') &&
    ancestorPage.contains('Keine \u00FCbergeordnete Ebene ermittelt'))

def conflictingRelations = relations.collect {
    it.issueId == 3L ? it.copyWith(leadingParentIds: [1L, 2L]) : it
}
def jiraOnly = snapshot.copyWith(occurrences: [], relations: conflictingRelations)
def hierarchyOnly = new CoreHierarchyAnalyzer().analyze(jiraOnly)
def parentConflict = hierarchyOnly.findings.find { it.type == FindingType.CONFLICTING_PARENT && it.issueId == 3L }
assert parentConflict != null
def configurationClaim = new CausalClaim(id: 'configuration-claim', findingId: parentConflict.id,
    grade: EvidenceGrade.CONFIGURATION_CONFLICT, edgeIds: [], presentEvidence: [], missingEvidence: ['Automation'])
String jiraOnlyPage = renderer.render(catalogue, analysis.copyWith(snapshot: jiraOnly,
    hierarchy: hierarchyOnly, duplicates: new CoreDuplicateAnalyzer().analyze(jiraOnly),
    causalClaims: [configurationClaim]), null)
check('Jira conflict remains visible when the forest has no rows',
    jiraOnlyPage.contains('Widerspr\u00FCchliche Elternbeziehungen') &&
    jiraOnlyPage.contains('kein eigenes Vorkommen in dieser Structure') &&
    !jiraOnlyPage.contains('class="occurrence"'))
check('the hierarchy claim keeps its issue association without any duplicate findings',
    jiraOnlyPage.contains('>DEMO-3</a>: <strong>Konfigurationskonflikt</strong>'))

def duplicateFinding = analysis.duplicates.findings[0]
def duplicateClaim = new CausalClaim(id: 'dup-claim', findingId: duplicateFinding.id,
    grade: EvidenceGrade.POSSIBLE_CAUSE, edgeIds: [], presentEvidence: [], missingEvidence: ['Audit'])
def unmatchedClaim = duplicateClaim.copyWith(id: 'stale-claim', findingId: 'missing-finding',
    missingEvidence: ['stale correlation'])
String duplicateOnlyPage = renderer.render(catalogue, analysis.copyWith(displayIssueId: 3L,
    hierarchy: new HierarchyAnalysis(findings: [], complete: true, blockers: []),
    causalClaims: [unmatchedClaim, duplicateClaim]), null)
check('a duplicate claim is rendered conservatively with no hierarchy findings',
    duplicateOnlyPage.contains('>DEMO-3</a>: <strong>M\u00F6gliche Ursache, nicht nachgewiesen</strong>; fehlende Belege: Audit') &&
    !duplicateOnlyPage.contains('class="finding-card"'))
check('a causal claim without a visible finding is not rendered',
    !duplicateOnlyPage.contains('stale correlation'))
check('missing generator definition does not erase the known creator ID',
    new DoctorReportSupport(analysis.copyWith(snapshot: snapshot.copyWith(generators: [])))
        .provenance('GENERATOR', '21') == 'Generator #21')
check('a creator ID does not invent provenance when the source label is absent',
    new DoctorReportSupport(analysis.copyWith(snapshot: snapshot.copyWith(generators: [])))
        .provenance(null, '21') == 'Herkunft nicht ermittelt #21')
check('with no hierarchy inventory the report does not infer an expected level from an issue type',
    new DoctorReportSupport(analysis.copyWith(snapshot: snapshot.copyWith(hierarchy: null)))
        .expectedLevel(3L) == 'Keine \u00FCbergeordnete Ebene ermittelt')
check('future provenance is retained without inventing a generator',
    report.provenance('Future <source>', null) == 'Future &lt;source&gt;')
check('catalog without read evidence shows the default availability warning',
    renderer.render(null, null, null).contains('Keine Lesedeckung'))

def rulesOnly = new AutomationAnalysis(findings: [], rules: [], complete: false, blockers: ['automation-audit-coverage'])
String ruleEvidence = renderer.render(catalogue, analysis.copyWith(automation: rulesOnly,
    coverage: coverage.collect { it.source == 'automation-rules' ? it.copyWith(state: ReadState.COMPLETE) : it }), null)
check('complete rules and missing audit are explained separately',
    ruleEvidence.contains('Keine Konflikte nach den implementierten Regelpr\u00FCfungen erkannt.') &&
    ruleEvidence.contains('Ausf\u00FChrungen nicht vollst\u00E4ndig gepr\u00FCft.'))

String rulesWithoutAnalysis = renderer.render(catalogue, analysis.copyWith(automation: null,
    coverage: coverage.collect { it.source == 'automation-rules' ? it.copyWith(state: ReadState.COMPLETE) : it }), null)
check('reading the rule inventory without evaluating it is not a clean result',
    rulesWithoutAnalysis.contains('Automation-Regeln nicht vollst\u00E4ndig ausgewertet.') &&
    !rulesWithoutAnalysis.contains('Keine Konflikte nach den implementierten Regelpr\u00FCfungen erkannt.'))

String missingCoverage = renderer.render(catalogue, analysis.copyWith(coverage: []), null)
check('an empty coverage inventory adds no synthetic rows and does not imply automation was checked',
    missingCoverage.contains('<th>Bedeutung</th></tr></thead><tbody></tbody></table>') &&
    missingCoverage.contains('Nicht gepr\u00FCft: Automation-Regeln'))

String unknownRulesState = renderer.render(catalogue, analysis.copyWith(coverage: [
    new SourceCoverage(source: 'automation-rules', provider: 'LIVE', reason: 'Producer returned no read state')
]), null)
check('a recorded source with no read state shows uncertainty and the original reason',
    unknownRulesState.contains('<td>Automation-Regeln</td><td>Unbekannt</td><td>LIVE</td>') &&
    unknownRulesState.contains('Producer returned no read state') &&
    unknownRulesState.contains('Nicht gepr\u00FCft: Automation-Regeln'))

def unclassified = new Finding(id: 'unclassified', type: FindingType.GENERATOR_OVERLAP, issueId: 3L,
    summary: 'Overlap <unclassified>', occurrenceIds: [], requirements: [], blockers: [])
String unclassifiedPage = renderer.render(catalogue, analysis.copyWith(
    hierarchy: new HierarchyAnalysis(findings: [unclassified], complete: false, blockers: [])), null)
check('an unclassified finding retains its type and escaped evidence without inventing a diagnosis',
    unclassifiedPage.contains('<h3>GENERATOR_OVERLAP</h3>') &&
    unclassifiedPage.contains('<p>Overlap &lt;unclassified&gt;</p>') &&
    unclassifiedPage.contains('Hierarchie nicht vollst\u00E4ndig gepr\u00FCft.'))

String unexplainedDuplicates = renderer.render(catalogue, analysis.copyWith(duplicates:
    analysis.duplicates.copyWith(groups: analysis.duplicates.groups.collect { it.copyWith(explanations: []) })), null)
check('duplicates without explanations still show both occurrences but assert no cause',
    unexplainedDuplicates.contains('<strong>2 Vorkommen desselben Jira-Vorgangs</strong>') &&
    unexplainedDuplicates.contains('<summary>Beobachtungen zu dieser Gruppe</summary><ul></ul>') &&
    unexplainedDuplicates.contains('Keine vollst\u00E4ndige Ursachenkette belegt.'))

if (System.getProperty('previewOutput')) new File(System.getProperty('previewOutput')).setText(page, 'UTF-8')
println "Structure Doctor renderer tests: ${passed} passed, ${failures.size()} failed"
failures.each { println 'FAIL: ' + it }
assert failures.isEmpty()
