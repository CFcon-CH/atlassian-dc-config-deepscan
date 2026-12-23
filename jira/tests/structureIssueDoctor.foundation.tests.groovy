import structuredoctor.AutomationRuleSnapshot
import structuredoctor.CoreAutomationJsonSupport
import structuredoctor.CoreCanonical
import structuredoctor.CoreDuplicateSupport
import structuredoctor.CoreSupport
import structuredoctor.Coverage
import structuredoctor.DuplicateAnalysis
import structuredoctor.DuplicateGroup
import structuredoctor.EvidenceRequirement
import structuredoctor.GeneratorSnapshot
import structuredoctor.HierarchyLevel
import structuredoctor.HierarchySnapshot
import structuredoctor.OccurrenceSnapshot
import structuredoctor.ReadResult
import structuredoctor.ReadState
import structuredoctor.StructureSnapshot

import java.lang.reflect.Constructor
import java.lang.reflect.InvocationTargetException

// The value types and pure helpers every Structure Doctor module builds on:
// canonical JSON and IDs, read results, the Automation JSON schema checks.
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

// Utility classes cannot be instantiated, not even reflectively.
[CoreSupport, CoreCanonical, CoreAutomationJsonSupport, CoreDuplicateSupport].each { Class<?> type ->
    Constructor<?> constructor = type.getDeclaredConstructor()
    constructor.accessible = true
    Throwable failure = (Throwable) thrown { constructor.newInstance() }
    check(type.simpleName + ' constructor is rejected', failure?.getClass(), InvocationTargetException)
    check(type.simpleName + ' rejection cause', failure?.cause?.getClass(), UnsupportedOperationException)
    check(type.simpleName + ' rejection message', failure?.cause?.message, 'utility class')
}

// Canonical IDs need a lower-case namespace.
fails('missing ID namespace', IllegalArgumentException, 'invalid deterministic ID namespace') {
    CoreCanonical.deterministicId(null, [a: 1])
}
fails('upper-case ID namespace', IllegalArgumentException, 'invalid deterministic ID namespace') {
    CoreCanonical.deterministicId('Finding', [a: 1])
}
String id = CoreCanonical.deterministicId('finding', [b: 2, a: 1])
check('deterministic ID is namespace plus key-order independent digest', id,
    CoreCanonical.deterministicId('finding', [a: 1, b: 2]))
ok('deterministic ID carries a SHA-256 digest', id ==~ /finding:[0-9a-f]{64}/)

// Planning fingerprints exist only for a fully provenanced snapshot.
HierarchySnapshot hierarchy = new HierarchySnapshot(levels: [
    new HierarchyLevel(rank: 1L, levelId: 'story', name: 'Story', issueTypeIds: [200L])], fingerprint: 'h1')
HierarchySnapshot noAssignments = hierarchy.copyWith(levels: [hierarchy.levels[0].copyWith(issueTypeIds: [])])
check('a named level without issue types does not establish a hierarchy mapping',
    [CoreDuplicateSupport.validHierarchyMapping(noAssignments), CoreDuplicateSupport.hierarchyIndex(noAssignments)],
    [false, [:]])
check('a missing hierarchy cannot establish a mapping either', CoreDuplicateSupport.validHierarchyMapping(null), false)
GeneratorSnapshot generator = new GeneratorSnapshot(generatorId: 21L, moduleKey: 'm', type: 'EXTENDER',
    order: 1, enabled: true, parameters: [:], revision: 'g1', complete: true)
OccurrenceSnapshot occurrence = new OccurrenceSnapshot(occurrenceId: 'o1', issueId: 1000L, rowId: 'r1',
    parentPath: [], parentIssueId: null, depth: 0, position: 0, provenance: 'PERMANENT', creatorId: null,
    provenanceComplete: true)
StructureSnapshot snapshot = new StructureSnapshot(structureId: 9L, revision: 'r1', hierarchy: hierarchy,
    generators: [generator], occurrences: [occurrence], relations: [], fingerprint: 'f1', complete: true)
ok('complete snapshot has a planning fingerprint', snapshot.planningFingerprint() ==~ /[0-9a-f]{64}/)
check('no snapshot cannot supply a planning fingerprint', CoreCanonical.planningFingerprint(null), null)
check('missing hierarchy withholds the planning fingerprint', snapshot.copyWith(hierarchy: null).planningFingerprint(), null)
check('incomplete generator withholds the planning fingerprint',
    snapshot.copyWith(generators: [generator.copyWith(complete: false)]).planningFingerprint(), null)
check('unproven occurrence provenance withholds the planning fingerprint',
    snapshot.copyWith(occurrences: [occurrence.copyWith(provenanceComplete: false)]).planningFingerprint(), null)

// Canonical normalisation of scalar, array and number shapes.
check('sets sort lexicographically by canonical JSON, not by insertion or numeric order',
    CoreCanonical.canonicalJson([2L, 10L, '1'] as LinkedHashSet), '["1",10,2]')
check('characters, GStrings and enums become text',
    CoreCanonical.canonicalJson([c: (char) 'x', g: "v${1}", e: ReadState.FAILED]),
    '{"c":"x","e":"FAILED","g":"v1"}')
fails('colliding map keys', IllegalArgumentException, 'canonical map key collision: 1') {
    CoreCanonical.normalize([(1): 'number', '1': 'text'])
}
check('primitive arrays become lists of longs', CoreCanonical.normalize([3, 1] as int[]), [3L, 1L])
check('object arrays keep their order', CoreCanonical.normalize(['b', 'a'] as String[]), ['b', 'a'])
check('missing values in generator parameters are preserved rather than serialized as the string null',
    CoreSupport.jsonSafe([filter: [null, true, 'status'], retired: null]),
    [filter: [null, true, 'status'], retired: null])
fails('integral overflow', IllegalArgumentException, 'integral value exceeds signed long range') {
    CoreCanonical.normalize(new BigInteger('9223372036854775808'))
}
fails('NaN', IllegalArgumentException, 'non-finite number is not canonical') {
    CoreCanonical.normalize(Double.NaN)
}
fails('a NaN float', IllegalArgumentException, 'non-finite number is not canonical') {
    CoreCanonical.normalize(Float.NaN)
}
check('finite floats are decimals', CoreCanonical.normalize(1.5f), new BigDecimal('1.5'))
check('whole decimals become longs', CoreCanonical.normalize(new BigDecimal('3.000')), 3L)
check('fractional decimals drop trailing zeros', CoreCanonical.normalize(new BigDecimal('2.50')),
    new BigDecimal('2.5'))
check('finite doubles are decimals', CoreCanonical.normalize(0.25d), new BigDecimal('0.25'))
check('primitive Jira metadata keeps byte and short numbers integral',
    CoreCanonical.canonicalJson([priority: (byte) 2, rank: (short) 320]), '{"priority":2,"rank":320}')
fails('negative integral overflow', IllegalArgumentException, 'integral value exceeds signed long range') {
    CoreCanonical.normalize(new BigInteger('-9223372036854775809'))
}
fails('decimal overflow', IllegalArgumentException, 'integral value exceeds signed long range') {
    CoreCanonical.normalize(new BigDecimal('1E+30'))
}
[Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NaN,
 Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY].each { Number value ->
    fails('non-finite ' + value.class.simpleName + ' ' + value, IllegalArgumentException,
        'non-finite number is not canonical') {
        CoreCanonical.normalize(value)
    }
}
check('a float keeps its own decimal digits instead of those of the widened double',
    CoreCanonical.normalize(0.1f), new BigDecimal('0.1'))
fails('a decimal beyond the double range is an overflow, not a non-finite number', IllegalArgumentException,
    'integral value exceeds signed long range') {
    CoreCanonical.normalize(new BigDecimal('1E+400'))
}
// Generator parameters may carry any other Number type; only its text is read.
Number textOnly = new Number() {
    @Override int intValue() { throw new UnsupportedOperationException('text only') }
    @Override long longValue() { throw new UnsupportedOperationException('text only') }
    @Override float floatValue() { throw new UnsupportedOperationException('text only') }
    @Override double doubleValue() { throw new UnsupportedOperationException('text only') }
    @Override String toString() { '1.25' }
}
check('a generator parameter of another number type is read from its text',
    CoreCanonical.canonicalJson(CoreSupport.jsonSafe([rate: textOnly])), '{"rate":1.25}')

// Read results and their coverage refuse impossible states.
fails('negative coverage request', IllegalArgumentException, 'requested must not be negative') {
    Coverage.bounded(-1L, 0L, false, null, null)
}
[-1L, 3L].each { long actual ->
    fails('impossible read count ' + actual, IllegalArgumentException, 'actual must be between zero and requested') {
        Coverage.bounded(2L, actual, false, null, null)
    }
}
ok('complete bounded count is sufficient evidence',
    ReadResult.complete(['a'], Coverage.bounded(1L, 1L, false, null, null)).complete())
ok('a short read is not complete even when the provider claims completion',
    !ReadResult.complete(['a'], Coverage.bounded(2L, 1L, false, null, null)).complete())
fails('missing evidence source', IllegalArgumentException, 'source is required') {
    new EvidenceRequirement(null, 'h1', true)
}
fails('missing evidence fingerprint', IllegalArgumentException, 'fingerprint is required') {
    new EvidenceRequirement('structure:9', null, true)
}
fails('missing failure reason', IllegalArgumentException, 'non-complete reads require a reason') {
    ReadResult.failed(null)
}
fails('blank incomplete reason', IllegalArgumentException, 'non-complete reads require a reason') {
    ReadResult.incomplete(['a'], ' ')
}
fails('blank evidence source', IllegalArgumentException, 'source is required') {
    new EvidenceRequirement(' ', 'h1', true)
}
fails('blank evidence fingerprint', IllegalArgumentException, 'fingerprint is required') {
    new EvidenceRequirement('structure:9', '  ', true)
}
Constructor<?> readResultConstructor = ReadResult.getDeclaredConstructor(
    ReadState, Object, String, Coverage)
readResultConstructor.accessible = true
Throwable stateless = (Throwable) thrown { readResultConstructor.newInstance(null, null, 'reason', null) }
check('a read result without state is rejected', stateless?.cause?.getClass(), IllegalArgumentException)
check('state rejection message', stateless?.cause?.message, 'state is required')
ReadResult<List<String>> partial = ReadResult.incomplete(['a'], 'capped')
check('incomplete read keeps state', partial.state, ReadState.INCOMPLETE)
check('incomplete read keeps its reason', partial.reason, 'capped')
ok('incomplete read is not complete', !partial.complete())

// Automation export schema checks: exact types and named messages.
fails('missing rule keys', IllegalArgumentException, 'JSON object does not match schema') {
    CoreAutomationJsonSupport.rule([id: 1] as Map<String, Object>, '1')
}
fails('null rule cannot produce a rule snapshot', IllegalArgumentException, 'JSON object does not match schema') {
    CoreAutomationJsonSupport.rule(null, '1')
}
fails('object array', IllegalArgumentException, 'components must be an object array') {
    CoreAutomationJsonSupport.objectList([[id: 1], 'text'], 'components')
}
fails('numeric text', IllegalArgumentException, 'id must be numeric') {
    CoreAutomationJsonSupport.longValue('7', 'id')
}
fails('fractional number', IllegalArgumentException, 'id must be an integer') {
    CoreAutomationJsonSupport.longValue(1.5G, 'id')
}
check('numeric identifier text is accepted', CoreAutomationJsonSupport.flexibleLong('12', 'id'), 12L)
fails('identifier overflow', IllegalArgumentException, 'id exceeds signed long range') {
    CoreAutomationJsonSupport.flexibleLong('99999999999999999999', 'id')
}
fails('non-numeric identifier', IllegalArgumentException, 'id must be a numeric identifier') {
    CoreAutomationJsonSupport.flexibleLong('A-1', 'id')
}
fails('a boolean in a DC identifier field is not converted to an ID', IllegalArgumentException, 'id must be a numeric identifier') {
    CoreAutomationJsonSupport.flexibleLong(true, 'id')
}
fails('boolean text', IllegalArgumentException, 'enabled must be boolean') {
    CoreAutomationJsonSupport.booleanValue('true', 'enabled')
}
fails('blank text', IllegalArgumentException, 'trigger must be non-blank text') {
    CoreAutomationJsonSupport.text('  ', 'trigger')
}
check('numeric revisions become text', CoreAutomationJsonSupport.revision(1700000000000L, 'updated'),
    '1700000000000')
fails('long list', IllegalArgumentException, 'projects must be an array') {
    CoreAutomationJsonSupport.longList('10', 'projects')
}
fails('string list', IllegalArgumentException, 'reads must be an array') {
    CoreAutomationJsonSupport.stringList('field:parent', 'reads')
}
fails('string list map', IllegalArgumentException, 'sourcesByTarget must be an object') {
    CoreAutomationJsonSupport.stringListMap([], 'sourcesByTarget')
}
Map<String, Object> condition = [id: 2, component: 'CONDITION', schemaVersion: 1,
    type: 'jira.issue.condition', value: [fields: [[value: 'parent']]],
    children: [], conditions: []] as Map<String, Object>
Map<String, Object> trigger = [id: 1, component: 'TRIGGER', schemaVersion: 1,
    type: 'jira.issue.event.trigger:created', value: [synchronous: false],
    children: [], conditions: [condition]] as Map<String, Object>
Map<String, Object> official = [id: '77', state: 'ENABLED', updated: 1700000000000L, trigger: trigger,
    components: [], projects: [[projectId: '10']], canOtherRuleTrigger: true] as Map<String, Object>
AutomationRuleSnapshot officialRule = CoreAutomationJsonSupport.officialRule(official)
check('official rule id', officialRule.ruleId, 77L)
check('official rule projects', officialRule.projectIds, [10L])
check('trigger conditions are flattened in order', officialRule.orderedComponents, ['TRIGGER', 'CONDITION'])
check('condition types are recorded', officialRule.conditions, ['jira.issue.condition'])
check('condition field reads are recorded', officialRule.reads, ['field:parent'])
ok('asynchronous trigger is recognised', officialRule.asynchronous)
check('missing actor is named', officialRule.actor, 'UNSPECIFIED_ACTOR')
check('numeric update becomes the revision', officialRule.revision, '1700000000000')
ok('rule without opaque action is complete', officialRule.complete)
Map<String, Object> textTrigger = new LinkedHashMap<String, Object>(official)
textTrigger.put('trigger', 'created')
fails('trigger must be an object', IllegalArgumentException, 'trigger must be an object') {
    CoreAutomationJsonSupport.officialRule(textTrigger)
}

// Hierarchy mapping and duplicate analysis state.
check('an issue type on two levels is not a valid mapping',
    CoreDuplicateSupport.validHierarchyMapping(new HierarchySnapshot(levels: [
        new HierarchyLevel(rank: 2L, levelId: 'epic', name: 'Epic', issueTypeIds: [200L]),
        new HierarchyLevel(rank: 1L, levelId: 'story', name: 'Story', issueTypeIds: [200L])
    ], fingerprint: 'h2')), false)
check('a level with an unknown issue type is not a valid mapping',
    CoreDuplicateSupport.validHierarchyMapping(new HierarchySnapshot(levels: [
        new HierarchyLevel(rank: 1L, levelId: 'story', name: 'Story', issueTypeIds: [null])
    ], fingerprint: 'h3')), false)
check('single-level mapping is valid', CoreDuplicateSupport.validHierarchyMapping(hierarchy), true)
ok('complete analysis without groups is clean',
    new DuplicateAnalysis(groups: [], findings: [], complete: true, blockers: []).clean())
ok('analysis with a group is not clean',
    !new DuplicateAnalysis(groups: [new DuplicateGroup(id: 'g1', issueId: 1L, occurrences: [],
        recommendedOccurrenceId: null, selectable: true, explanations: [], blockers: [])],
        findings: [], complete: true, blockers: []).clean())
ok('incomplete analysis is not clean',
    !new DuplicateAnalysis(groups: [], findings: [], complete: false, blockers: ['jira-hierarchy']).clean())

println "Structure Doctor foundation tests: ${passed} passed, ${failed} failed"
if (!failures.isEmpty()) {
    failures.each { println '\nFAIL: ' + it }
    System.exit(1)
}
