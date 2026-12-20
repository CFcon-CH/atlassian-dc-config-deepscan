import groovy.json.JsonOutput
import java.security.MessageDigest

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

File repository = new File(System.getProperty('repoRoot', '.')).canonicalFile
File sourceFile = new File(repository, 'tools/structure-doctor-mutation-probe.groovy')
ok('mutation probe exists', sourceFile.isFile())
if (!sourceFile.isFile()) {
    println "Structure Doctor mutation probe tests: ${passed} passed, ${failed} failed"
    System.exit(1)
}

GroovyClassLoader loader = new GroovyClassLoader(this.class.classLoader)
loader.parseClass(sourceFile)
Class<?> probeType = loader.loadClass('StructureDoctorMutationProbe')
Class<?> adapterType = loader.loadClass('MutationProbeAdapter')
Object probe = probeType.getDeclaredConstructor().newInstance()

def fingerprint = { Map value ->
    String json = JsonOutput.toJson(new TreeMap<String, Object>(value))
    MessageDigest.getInstance('SHA-256').digest(json.getBytes('UTF-8'))
        .collect { String.format('%02x', it & 0xff) }.join('')
}

Map state = [generatorId: 21L, enabled: true]
List<String> order = []
Object adapter = ([
    snapshot: { long ignored -> new LinkedHashMap<>(state) },
    applySmallestReversibleMutation: { long ignored, Map before ->
        order << 'mutate'
        state.enabled = false
        'revision-2'
    },
    waitForRevision: { long ignored, String revision, int seconds ->
        order << 'wait:' + revision
        revision
    },
    restore: { long ignored, Map before ->
        order << 'restore'
        state = new LinkedHashMap<>(before)
        'revision-3'
    }
] as Map).asType(adapterType)

Map request = [
    structureId: 9L,
    authorizedDisposable: true,
    confirmation: 'AUTHORIZE_REVERSIBLE_STRUCTURE_PROBE',
    expectedFingerprint: fingerprint(state),
    timeoutSeconds: 30
]
Map result = (Map) probe.run(request, adapter)
check('probe restores exact state', state, [generatorId: 21L, enabled: true])
check('probe reports restored', result.status, 'RESTORED')
check('probe order', order, ['mutate', 'wait:revision-2', 'restore', 'wait:revision-3'])
ok('probe output excludes snapshot payload', !result.containsKey('snapshot'))

int writes = 0
Object countingAdapter = ([
    snapshot: { long ignored -> [generatorId: 21L, enabled: true] },
    applySmallestReversibleMutation: { long ignored, Map before -> writes++; 'r2' },
    waitForRevision: { long ignored, String revision, int seconds -> revision },
    restore: { long ignored, Map before -> writes++; 'r3' }
] as Map).asType(adapterType)
['authorizedDisposable', 'confirmation', 'expectedFingerprint'].each { String field ->
    Map invalid = new LinkedHashMap<>(request)
    if (field == 'authorizedDisposable') invalid[field] = false
    if (field == 'confirmation') invalid[field] = 'WRONG'
    if (field == 'expectedFingerprint') invalid[field] = '0' * 64
    boolean rejected = false
    try { probe.run(invalid, countingAdapter) }
    catch (IllegalArgumentException ignored) { rejected = true }
    ok(field + ' is required before mutation', rejected)
}
check('rejected probes do not write', writes, 0)

Map failingState = [generatorId: 21L, enabled: true]
int restores = 0
Object failingAdapter = ([
    snapshot: { long ignored -> new LinkedHashMap<>(failingState) },
    applySmallestReversibleMutation: { long ignored, Map before ->
        failingState.enabled = false
        throw new IllegalStateException('synthetic mutation failure')
    },
    waitForRevision: { long ignored, String revision, int seconds -> revision },
    restore: { long ignored, Map before ->
        restores++
        failingState = new LinkedHashMap<>(before)
        'r3'
    }
] as Map).asType(adapterType)
boolean mutationFailurePropagated = false
try { probe.run(request, failingAdapter) }
catch (IllegalStateException ignored) { mutationFailurePropagated = true }
ok('mutation failure propagates', mutationFailurePropagated)
check('finally restores after mutation failure', restores, 1)
check('failed mutation still restores exact state', failingState,
    [generatorId: 21L, enabled: true])

// Validate the request before even reading the target, not just before writing.
List<Map> invalidRequests = [null, request + [extra: true], request - [timeoutSeconds: 30],
    request + [structureId: '9'], request + [structureId: 0L],
    request + [expectedFingerprint: 42], request + [expectedFingerprint: 'invalid'],
    request + [timeoutSeconds: '30'], request + [timeoutSeconds: 0], request + [timeoutSeconds: 601]]
Object unreadableAdapter = ([snapshot: { long id -> throw new AssertionError((Object) 'invalid request reached snapshot') }] as Map).asType(adapterType)
invalidRequests.each { Map invalid ->
    try {
        probe.run(invalid, unreadableAdapter)
        ok('invalid request was refused', false)
    } catch (IllegalArgumentException expected) {
        ok('invalid request was refused', expected.message != 'expected fingerprint does not match target')
    }
}
try {
    probe.run(request, null)
    ok('null adapter was refused', false)
} catch (IllegalArgumentException expected) {
    check('null adapter was refused', expected.message, 'adapter is required')
}

Map nested = [generatorId: 21L, config: [rules: [[summary: 'example', order: 1], null], enabled: true]]
Map reordered = [config: [enabled: true, rules: [[order: 1, summary: 'example'], null]], generatorId: 21L]
String canonical = (String) probeType.fingerprint(nested)
check('nested map key order does not change a fingerprint', probeType.fingerprint(reordered), canonical)
ok('list order changes a fingerprint', probeType.fingerprint(nested + [config: [rules: [null, [order: 1, summary: 'example']], enabled: true]]) != canonical)

def verifyFailure = { Map spec ->
    List<String> calls = []
    Object boundary = ([
        snapshot: { long id ->
            assert id == 9L
            boolean first = calls.isEmpty()
            calls.add('snapshot')
            first ? spec.get('snapshot', nested) : spec.get('restored', nested)
        },
        applySmallestReversibleMutation: { long id, Map before ->
            assert id == 9L && before == nested
            calls.add('mutate')
            before.config.rules.clear()
            spec.get('mutationRevision', 'r2')
        },
        waitForRevision: { long id, String revision, int timeout ->
            assert id == 9L && timeout == 30
            calls.add('wait:' + revision)
            spec.get('observed-' + revision, revision)
        },
        restore: { long id, Map before ->
            assert id == 9L && before == nested && before.config.rules.size() == 2
            calls.add('restore')
            spec.get('restoreRevision', 'r3')
        }
    ] as Map).asType(adapterType)
    try {
        probe.run(request + [expectedFingerprint: canonical], boundary)
        ok('failure was propagated: ' + spec.message, false)
    } catch (IllegalArgumentException | IllegalStateException expected) {
        check('failure was propagated', expected.message, spec.message)
    }
    check('boundary calls after ' + spec.message, calls, spec.calls)
}
List<String> verification = ['snapshot', 'mutate', 'wait:r2', 'restore', 'wait:r3']
verifyFailure(snapshot: null, message: 'snapshot is unavailable', calls: ['snapshot'])
verifyFailure(snapshot: [unsupported: new Date(0)], message: 'unsupported snapshot value', calls: ['snapshot'])
verifyFailure(mutationRevision: null, message: 'mutation revision is unavailable',
    calls: ['snapshot', 'mutate', 'restore', 'wait:r3', 'snapshot'])
verifyFailure('observed-r2': 'old', message: 'mutation revision was not observed', calls: verification + ['snapshot'])
verifyFailure(restoreRevision: ' ', message: 'restore revision is unavailable', calls: verification.take(4))
verifyFailure('observed-r3': 'r2', message: 'restore revision was not observed', calls: verification)
verifyFailure(restored: [generatorId: 21L], message: 'restored target does not match original snapshot',
    calls: verification + ['snapshot'])

String source = sourceFile.getText('UTF-8')
ok('probe contains finally restore',
    source.contains('finally') && source.contains('adapter.restore'))
List<String> networkTokens = [
    'new ' + 'URL(', 'URL' + 'Connection', 'Http' + 'Client', 'Socket' + '('
]
ok('probe has no network client',
    networkTokens.every { String token -> !source.contains(token) })

println "Structure Doctor mutation probe tests: ${passed} passed, ${failed} failed"
if (!failures.isEmpty()) {
    failures.each { println '\nFAIL: ' + it }
    System.exit(1)
}
