import structuredoctor.Confirmation
import structuredoctor.CoreRepairCoordinator
import structuredoctor.CoreRepairPolicy
import structuredoctor.DisabledRepairInfrastructure
import structuredoctor.DoctorAnalysis
import structuredoctor.DoctorRepairApplication
import structuredoctor.EvidenceRequirement
import structuredoctor.ImpactResult
import structuredoctor.LiveRepairInfrastructure
import structuredoctor.MutationDisposition
import structuredoctor.OperationState
import structuredoctor.ProposalPlan
import structuredoctor.RepairApplyRequest
import structuredoctor.RepairAvailability
import structuredoctor.RepairCapability
import structuredoctor.RepairCoordinatorResult
import structuredoctor.RepairInfrastructure
import structuredoctor.RepairKind
import structuredoctor.RepairLockUnavailableException
import structuredoctor.RepairMutationOutcome
import structuredoctor.RepairOperation
import structuredoctor.RepairPackage
import structuredoctor.RepairRefresh
import structuredoctor.RepairStrategy
import structuredoctor.VerificationDisposition
import structuredoctor.VerificationOutcome

import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

// The repair coordinator's resume and status paths, its policy checks, the
// disabled and live infrastructures and the apply application in front of it.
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

/* A journal-backed infrastructure: find() answers from a queue first (to
 * model another node writing between the unlocked and the locked read), then
 * from the journal. Every call is recorded. */
class ScriptedInfrastructure implements RepairInfrastructure {
    RepairAvailability available = RepairAvailability.enabled()
    Map<String, RepairOperation> journal = [:]
    List<RepairOperation> scriptedFinds = []
    RepairOperation pendingForTarget
    RepairRefresh context
    RuntimeException lockFailure
    List<String> calls = []

    RepairAvailability availability() { available }
    RepairOperation find(String operationId) {
        calls << 'find'
        scriptedFinds.isEmpty() ? journal[operationId] : scriptedFinds.remove(0)
    }
    RepairOperation findPending(long structureId, List<Long> issueIds) {
        calls << 'findPending'
        pendingForTarget
    }
    Object withLocks(long structureId, List<Long> issueIds, Closure<Object> work) {
        calls << ('lock:' + structureId + ':' + issueIds)
        if (lockFailure != null) throw lockFailure
        work.call()
    }
    RepairRefresh refresh(RepairApplyRequest request) {
        calls << 'refresh'
        context
    }
    RepairRefresh resumeContext(RepairOperation operation) {
        calls << 'resumeContext'
        context
    }
    void persist(RepairOperation operation, RepairPackage repairPackage) {
        calls << ('persist:' + operation.state)
        journal[operation.operationId] = operation
    }
    RepairMutationOutcome mutate(RepairPackage repairPackage) {
        calls << 'mutate'
        new RepairMutationOutcome(disposition: MutationDisposition.APPLIED, revision: 'm1', message: 'ok')
    }
    VerificationOutcome verify(RepairRefresh refreshed, boolean restored) {
        calls << ('verify:' + restored)
        new VerificationOutcome(disposition: VerificationDisposition.VERIFIED, message: 'ok')
    }
    RepairMutationOutcome restore(RepairPackage repairPackage) {
        calls << 'restore'
        new RepairMutationOutcome(disposition: MutationDisposition.APPLIED, revision: 'r1', message: 'ok')
    }
}

String operationId = '00000000-0000-4000-8000-000000000001'
RepairPackage repairPackage = new RepairPackage(id: 'package-1', kind: RepairKind.STRUCTURE,
    strategy: RepairStrategy.RESTRICT_EXTENDER, findingGroupIds: ['g1'], affectedIssueIds: [1000L],
    generatorIds: [21L], beforeState: [enabled: true], afterState: [enabled: false], permanentRowIds: [],
    explanation: 'Restrict', warnings: [], confirmations: [Confirmation.STRUCTURE_CHANGE],
    requirements: [new EvidenceRequirement('structure:9', 's1', true)], blockers: [], selectable: true)
ImpactResult safe = new ImpactResult(complete: true, safeToApply: true, added: [], removed: [], moved: [],
    unchanged: [], blockers: [])
RepairRefresh permitted = new RepairRefresh(repairPackage: repairPackage,
    currentFingerprints: ['structure:9': 's1'], impact: safe, targetPermitted: true)
RepairApplyRequest request = new RepairApplyRequest(operationId: operationId, structureId: 9L,
    repairPackageId: 'package-1', affectedIssueIds: [1000L], actorKey: 'admin',
    expectedFingerprints: ['structure:9': 's1'], confirmations: [Confirmation.STRUCTURE_CHANGE])
RepairOperation pending = new RepairOperation(operationId: operationId, structureId: 9L,
    repairPackageId: 'package-1', fingerprint: CoreRepairPolicy.requestFingerprint(request), actorKey: 'admin',
    state: OperationState.PENDING, history: [OperationState.ANALYZED, OperationState.PLANNED,
        OperationState.CONFIRMED, OperationState.APPLIED, OperationState.VERIFYING, OperationState.PENDING])
Closure<ScriptedInfrastructure> infrastructure = { RepairRefresh context ->
    new ScriptedInfrastructure(context: context)
}

// --------------------------------------------------------- Raced apply path
fails('coordinator requires an infrastructure', IllegalArgumentException, 'infrastructure is required') {
    new CoreRepairCoordinator(null)
}

ScriptedInfrastructure occupiedTarget = infrastructure(permitted)
RepairOperation previousOperation = pending.copyWith(operationId: '00000000-0000-4000-8000-000000000002')
occupiedTarget.pendingForTarget = previousOperation
RepairCoordinatorResult occupied = new CoreRepairCoordinator(occupiedTarget).apply(request)
check('a pending operation on the same target blocks a different operation',
    [occupied.status, occupied.code, occupied.operation, occupied.blockers],
    [409, 'PENDING_OPERATION', previousOperation, [previousOperation.operationId]])
check('the pending target is checked under lock before refreshing or writing',
    occupiedTarget.calls, ['find', 'lock:9:[1000]', 'find', 'findPending'])

ScriptedInfrastructure disabledResume = infrastructure(permitted)
disabledResume.available = RepairAvailability.disabled([RepairCapability.CLUSTER_JOURNAL])
RepairCoordinatorResult unavailableResume = new CoreRepairCoordinator(disabledResume).resume(operationId, 'admin')
check('resume cannot look up a pending operation when the journal is unavailable',
    [unavailableResume.status, unavailableResume.code, disabledResume.calls], [409, 'APPLY_UNAVAILABLE', []])

ScriptedInfrastructure noKnownCapabilities = infrastructure(permitted)
noKnownCapabilities.available = RepairAvailability.disabled(null)
RepairCoordinatorResult capabilityUnknown = new CoreRepairCoordinator(noKnownCapabilities).apply(request)
check('an explicitly disabled repair without a capability list is still refused',
    [capabilityUnknown.status, capabilityUnknown.code, capabilityUnknown.blockers, noKnownCapabilities.calls],
    [409, 'APPLY_UNAVAILABLE', [], []])

// Another node journals the same request as PENDING between the unlocked
// and the locked read: the locked path resumes it instead of mutating again.
ScriptedInfrastructure raced = infrastructure(permitted)
raced.scriptedFinds = [null, pending]
RepairCoordinatorResult resumedRace = new CoreRepairCoordinator(raced).apply(request)
check('raced pending operation is verified', resumedRace.code, 'VERIFIED')
check('raced pending operation status', resumedRace.status, 200)
check('raced resume verifies without a second mutation', raced.calls, [
    'find', 'lock:9:[1000]', 'find', 'resumeContext', 'persist:VERIFYING', 'verify:false', 'persist:VERIFIED'])
check('raced resume history', resumedRace.operation.history.takeRight(3),
    [OperationState.PENDING, OperationState.VERIFYING, OperationState.VERIFIED])

ScriptedInfrastructure foreignRace = infrastructure(permitted)
foreignRace.scriptedFinds = [null, pending.copyWith(actorKey: 'someone-else')]
RepairCoordinatorResult foreign = new CoreRepairCoordinator(foreignRace).apply(request)
check('raced operation of another actor', [foreign.status, foreign.code], [403, 'OPERATION_ACTOR_MISMATCH'])
ok('raced operation of another actor is not resumed', !foreignRace.calls.contains('resumeContext'))

ScriptedInfrastructure lostContext = infrastructure(null)
lostContext.scriptedFinds = [null, pending]
RepairCoordinatorResult noContext = new CoreRepairCoordinator(lostContext).apply(request)
check('raced operation without recovery context', [noContext.status, noContext.code],
    [409, 'RECOVERY_CONTEXT_UNAVAILABLE'])
check('the unrecoverable operation is reported', noContext.operation, pending)

ScriptedInfrastructure forbidden = infrastructure(permitted.copyWith(targetPermitted: false))
forbidden.scriptedFinds = [null, pending]
RepairCoordinatorResult noPermission = new CoreRepairCoordinator(forbidden).apply(request)
check('raced operation without target permission', [noPermission.status, noPermission.code],
    [403, 'TARGET_PERMISSION_REQUIRED'])
ok('no verification without target permission', !forbidden.calls.any { String call -> call.startsWith('verify') })

// ------------------------------------------------------------- Resume path
ScriptedInfrastructure resumeInfrastructure = infrastructure(permitted)
CoreRepairCoordinator resumer = new CoreRepairCoordinator(resumeInfrastructure)
fails('resume needs a valid operation ID', IllegalArgumentException, 'valid operationId is required') {
    resumer.resume('not-a-uuid', 'admin')
}
resumeInfrastructure.journal[operationId] = pending.copyWith(state: OperationState.VERIFIED)
RepairCoordinatorResult notPending = resumer.resume(operationId, 'admin')
check('only pending operations resume', [notPending.status, notPending.code], [409, 'OPERATION_NOT_PENDING'])

ScriptedInfrastructure noResumeContext = infrastructure(null)
noResumeContext.journal[operationId] = pending
RepairCoordinatorResult contextless = new CoreRepairCoordinator(noResumeContext).resume(operationId, 'admin')
check('resume without recovery context', [contextless.status, contextless.code],
    [409, 'RECOVERY_CONTEXT_UNAVAILABLE'])
ok('resume without recovery context takes no lock',
    !noResumeContext.calls.any { String call -> call.startsWith('lock') })

ScriptedInfrastructure vanished = infrastructure(permitted)
vanished.scriptedFinds = [pending, null]
RepairCoordinatorResult gone = new CoreRepairCoordinator(vanished).resume(operationId, 'admin')
check('operation removed before the lock', [gone.status, gone.code], [404, 'OPERATION_NOT_FOUND'])

ScriptedInfrastructure reassigned = infrastructure(permitted)
reassigned.scriptedFinds = [pending, pending.copyWith(actorKey: 'someone-else')]
RepairCoordinatorResult stolen = new CoreRepairCoordinator(reassigned).resume(operationId, 'admin')
check('operation reassigned before the lock', [stolen.status, stolen.code], [403, 'OPERATION_ACTOR_MISMATCH'])

ScriptedInfrastructure namedLock = infrastructure(permitted)
namedLock.journal[operationId] = pending
RepairLockUnavailableException lockFailure = new RepairLockUnavailableException('STRUCTURE_LOCK_UNAVAILABLE')
check('lock exception message', lockFailure.getMessage(), 'STRUCTURE_LOCK_UNAVAILABLE')
check('lock exception description', lockFailure.toString(),
    'structuredoctor.RepairLockUnavailableException: STRUCTURE_LOCK_UNAVAILABLE')
check('lock exception initially has no cause', lockFailure.getCause(), null)
Throwable lockContext = new IllegalStateException('lock context')
lockFailure.initCause(lockContext)
ok('lock exception accepts a later cause', lockFailure.getCause().is(lockContext))
namedLock.lockFailure = lockFailure
RepairCoordinatorResult structureLocked = new CoreRepairCoordinator(namedLock).resume(operationId, 'admin')
check('named lock failure on resume', [structureLocked.status, structureLocked.code, structureLocked.blockers],
    [409, 'STRUCTURE_LOCK_UNAVAILABLE', ['STRUCTURE_LOCK_UNAVAILABLE']])
check('lock failure keeps the operation', structureLocked.operation, pending)
ScriptedInfrastructure anonymousLock = infrastructure(permitted)
anonymousLock.journal[operationId] = pending
anonymousLock.lockFailure = new RepairLockUnavailableException('')
RepairCoordinatorResult unnamed = new CoreRepairCoordinator(anonymousLock).resume(operationId, 'admin')
check('unnamed lock failure on resume', [unnamed.code, unnamed.blockers], ['LOCK_UNAVAILABLE', ['LOCK_UNAVAILABLE']])

// ------------------------------------------------------------- Status path
ScriptedInfrastructure statusInfrastructure = infrastructure(permitted)
statusInfrastructure.journal[operationId] = pending
CoreRepairCoordinator statusCoordinator = new CoreRepairCoordinator(statusInfrastructure)
fails('status needs a valid operation ID', IllegalArgumentException, 'valid operationId is required') {
    statusCoordinator.status('00000000-0000-1000-8000-000000000001', 'admin')
}
RepairCoordinatorResult otherActor = statusCoordinator.status(operationId, 'someone-else')
check('status is private to the actor', [otherActor.status, otherActor.code, otherActor.operation],
    [403, 'OPERATION_ACTOR_MISMATCH', null])
check('status of a pending operation', [statusCoordinator.status(operationId, 'admin').status,
    statusCoordinator.status(operationId, 'admin').code], [202, 'PENDING'])

// The state machine refuses a transition outside its table. No public path
// asks for one, so the guard is exercised directly.
Method advance = CoreRepairCoordinator.getDeclaredMethod('advance', RepairOperation, OperationState)
advance.accessible = true
Throwable skipped = (Throwable) thrown { advance.invoke(null, pending, OperationState.VERIFIED) }
check('PENDING cannot jump to VERIFIED', skipped?.getClass(), InvocationTargetException)
check('invalid transition type', skipped?.cause?.getClass(), IllegalStateException)
check('invalid transition message', skipped?.cause?.message, 'invalid repair transition')
RepairOperation advanced = (RepairOperation) advance.invoke(null, pending, OperationState.VERIFYING)
check('a listed transition appends to the history', advanced.history.last(), OperationState.VERIFYING)

// ------------------------------------------------------------------- Policy
check('changed affected issues make the plan stale',
    CoreRepairPolicy.freshnessBlockers(request.copyWith(affectedIssueIds: [1000L, 1001L]), permitted),
    ['affected-issues'])
check('a blocked package makes the plan stale',
    CoreRepairPolicy.freshnessBlockers(request, permitted.copyWith(
        repairPackage: repairPackage.copyWith(selectable: false))), ['repair-package'])
check('a fresh request has no blockers', CoreRepairPolicy.freshnessBlockers(request, permitted), [])
fails('missing request', IllegalArgumentException, 'valid operationId is required') {
    CoreRepairPolicy.validate(null)
}
fails('missing structure', IllegalArgumentException, 'repair request is incomplete') {
    CoreRepairPolicy.validate(request.copyWith(structureId: 0L))
}
fails('missing fingerprints', IllegalArgumentException, 'repair request is incomplete') {
    CoreRepairPolicy.validate(request.copyWith(expectedFingerprints: null))
}

// ------------------------------------------------------ Disabled infrastructure
DisabledRepairInfrastructure disabled = new DisabledRepairInfrastructure()
check('disabled infrastructure misses every capability', disabled.availability().missing,
    RepairCapability.values().toList().sort { RepairCapability item -> item.name() })
ok('disabled infrastructure is not enabled', !disabled.availability().enabled)
check('disabled infrastructure finds nothing', [disabled.find(operationId), disabled.findPending(9L, [1000L]),
    disabled.refresh(request), disabled.resumeContext(pending)], [null, null, null, null])
Map<String, Closure<?>> writes = [
    withLocks: { disabled.withLocks(9L, [1000L], { 'work' } as Closure<Object>) },
    persist: { disabled.persist(pending, repairPackage) },
    mutate: { disabled.mutate(repairPackage) },
    verify: { disabled.verify(permitted, false) },
    restore: { disabled.restore(repairPackage) }
]
writes.each { String name, Closure<?> write ->
    fails('disabled ' + name, UnsupportedOperationException, 'APPLY_UNAVAILABLE', write)
}

// ---------------------------------------------------------- Live infrastructure
List<String> received = []
RepairOperation journalled = pending.copyWith(state: OperationState.VERIFIED)
RepairMutationOutcome applied = new RepairMutationOutcome(disposition: MutationDisposition.APPLIED,
    revision: 'm1', message: 'applied')
VerificationOutcome verified = new VerificationOutcome(disposition: VerificationDisposition.VERIFIED,
    message: 'verified')
Map<String, Closure<?>> operations = [
    find: { String id -> received << ('find ' + id); journalled },
    findPending: { long structureId, List<Long> issueIds ->
        received << ('findPending ' + structureId + ' ' + issueIds); pending },
    withLocks: { long structureId, List<Long> issueIds, Closure<?> work ->
        received << ('withLocks ' + structureId + ' ' + issueIds); work.call() },
    refresh: { RepairApplyRequest value -> received << ('refresh ' + value.operationId); permitted },
    resumeContext: { RepairOperation value -> received << ('resumeContext ' + value.state); permitted },
    persist: { RepairOperation value, RepairPackage target ->
        received << ('persist ' + value.state + ' ' + target.id); null },
    mutate: { RepairPackage target -> received << ('mutate ' + target.id); applied },
    verify: { RepairRefresh value, boolean restored -> received << ('verify ' + restored); verified },
    restore: { RepairPackage target -> received << ('restore ' + target.id); applied }
] as Map<String, Closure<?>>
LiveRepairInfrastructure live = new LiveRepairInfrastructure(RepairCapability.values().toList(), operations)
ok('fully proven live infrastructure is enabled', live.availability().enabled)
check('live find delegates', live.find(operationId), journalled)
check('live findPending delegates', live.findPending(9L, [1000L]), pending)
check('live withLocks runs the work', live.withLocks(9L, [1000L], { 'locked work' } as Closure<Object>),
    'locked work')
check('live refresh delegates', live.refresh(request), permitted)
check('live resumeContext delegates', live.resumeContext(pending), permitted)
live.persist(pending, repairPackage)
check('live mutate delegates', live.mutate(repairPackage), applied)
check('live verify delegates', live.verify(permitted, true), verified)
check('live restore delegates', live.restore(repairPackage), applied)
check('every live operation received its arguments', received, [
    'find ' + operationId, 'findPending 9 [1000]', 'withLocks 9 [1000]', 'refresh ' + operationId,
    'resumeContext PENDING', 'persist PENDING package-1', 'mutate package-1', 'verify true',
    'restore package-1'])
LiveRepairInfrastructure unprovenLive = new LiveRepairInfrastructure([], operations)
received.clear()
RepairCoordinatorResult unprovenRepair = new CoreRepairCoordinator(unprovenLive).apply(request)
check('having callables does not prove any live repair capability',
    [unprovenRepair.status, unprovenRepair.code, unprovenRepair.blockers],
    [409, 'APPLY_UNAVAILABLE', RepairCapability.values()*.name().sort()])
check('the unproven infrastructure did not call any operation', received, [])
LiveRepairInfrastructure partial = new LiveRepairInfrastructure(RepairCapability.values().toList(),
    [mutate: operations.mutate] as Map<String, Closure<?>>)
check('missing operations disable the capability classes they back', partial.availability().missing*.name(), [
    'CLUSTER_JOURNAL', 'EXACT_RESTORE', 'ISSUE_COMPARE_AND_SET', 'RECALCULATION', 'REVISION_READ',
    'STRUCTURE_LOCK', 'STRUCTURE_PREVIEW', 'TARGET_PERMISSION', 'TARGET_VERIFICATION'])
fails('unwired live operation', IllegalStateException, 'missing repair operation: find') {
    partial.find(operationId)
}

// -------------------------------------------------------- Apply application
ScriptedInfrastructure applyInfrastructure = infrastructure(permitted)
DoctorRepairApplication application = new DoctorRepairApplication(applyInfrastructure)
check('application reports the infrastructure availability', application.availability().enabled, true)
DoctorAnalysis analysis = new DoctorAnalysis(snapshotId: 'analysis-1', structureId: 9L, requestedAuditDays: 30,
    complete: true, blockers: [], coverage: [], causalClaims: [], auditEntries: [])
ProposalPlan plan = new ProposalPlan(packages: [repairPackage], complete: true, blockers: [])
Closure<Map<String, Object>> payload = { String snapshotId, String packageId ->
    [snapshotId: snapshotId, repairPackageId: packageId, operationId: operationId,
     confirmStructureChange: true, confirmJiraDataChange: true] as Map<String, Object>
}
application.registerPlan(null, plan)
application.registerPlan(analysis, null)
RepairCoordinatorResult unknownSnapshot = application.apply(payload('analysis-1', 'package-1'), 'admin')
check('incomplete registrations are ignored', [unknownSnapshot.status, unknownSnapshot.code, unknownSnapshot.blockers],
    [404, 'SNAPSHOT_NOT_FOUND', []])
application.registerPlan(analysis, plan)
RepairCoordinatorResult unknownPackage = application.apply(payload('analysis-1', 'package-9'), 'admin')
check('unknown package', [unknownPackage.status, unknownPackage.code], [404, 'REPAIR_PACKAGE_NOT_FOUND'])
Map<String, Object> textConfirmation = payload('analysis-1', 'package-1')
textConfirmation.put('confirmJiraDataChange', 'yes')
fails('non-boolean confirmation', IllegalArgumentException, 'Apply confirmations must be boolean') {
    application.apply(textConfirmation, 'admin')
}
fails('blank snapshot', IllegalArgumentException, 'snapshotId is required') {
    application.apply(payload(' ', 'package-1'), 'admin')
}
fails('missing actor', IllegalArgumentException, 'authenticated actor is required') {
    application.apply(payload('analysis-1', 'package-1'), ' ')
}
RepairCoordinatorResult appliedResult = application.apply(payload(' analysis-1 ', 'package-1'), ' admin ')
check('a registered package is applied and verified', [appliedResult.status, appliedResult.code],
    [200, 'VERIFIED'])
check('the coordinator received the package fingerprints and both confirmations',
    CoreRepairPolicy.requestFingerprint(request.copyWith(confirmations:
        [Confirmation.STRUCTURE_CHANGE, Confirmation.JIRA_DATA_CHANGE])),
    appliedResult.operation.fingerprint)
ok('the mutation ran once', applyInfrastructure.calls.count { String call -> call == 'mutate' } == 1)
RepairCoordinatorResult status = application.status(' ' + operationId + ' ', 'admin')
check('status reads the journalled operation', [status.status, status.code], [200, 'VERIFIED'])
check('verified status exposes the operation id and ordered state history',
    DoctorRepairApplication.responsePayload(status), [ok: true, code: 'VERIFIED', replayed: false,
        blockers: [], operation: [id: operationId, state: 'VERIFIED',
            history: ['ANALYZED', 'PLANNED', 'CONFIRMED', 'APPLIED', 'VERIFYING', 'VERIFIED']]])
check('status for a different actor never exposes operation data',
    DoctorRepairApplication.responsePayload(application.status(operationId, 'other-admin')),
    [ok: false, code: 'OPERATION_ACTOR_MISMATCH', replayed: false, blockers: [], operation: null])
fails('status needs an operation ID', IllegalArgumentException, 'operationId is required') {
    application.status(null, 'admin')
}

RepairPackage twice = repairPackage.copyWith(id: 'package-2', requirements: [
    new EvidenceRequirement('structure:9', 's1', true), new EvidenceRequirement('structure:9', 's2', true)])
application.registerPlan(analysis, plan.copyWith(packages: [twice]))
RepairCoordinatorResult contradictory = application.apply(payload('analysis-1', 'package-2'), 'admin')
check('contradictory package requirements', [contradictory.status, contradictory.code, contradictory.blockers],
    [409, 'CONFLICTING_REQUIREMENTS', ['structure:9']])

RepairPackage repeatedEvidence = repairPackage.copyWith(requirements: repairPackage.requirements * 2)
ScriptedInfrastructure repeatedEvidenceInfrastructure = infrastructure(permitted)
DoctorRepairApplication withRepeatedEvidence = new DoctorRepairApplication(repeatedEvidenceInfrastructure)
withRepeatedEvidence.registerPlan(analysis, plan.copyWith(packages: [repeatedEvidence]))
RepairCoordinatorResult repeatedEvidenceResult = withRepeatedEvidence.apply(payload('analysis-1', 'package-1'), 'admin')
check('identical requirements from two sources of evidence still permit the same verified repair',
    [repeatedEvidenceResult.status, repeatedEvidenceResult.code, repeatedEvidenceResult.operation?.fingerprint],
    [200, 'VERIFIED', appliedResult.operation.fingerprint])
check('repeated evidence does not duplicate mutation', repeatedEvidenceInfrastructure.calls.count('mutate'), 1)

// Generator-only changes must still lock the Structure even without Jira issue locks.
RepairPackage structureOnly = repairPackage.copyWith(affectedIssueIds: [])
ScriptedInfrastructure generatorChange = infrastructure(permitted.copyWith(repairPackage: structureOnly))
DoctorRepairApplication generatorApplication = new DoctorRepairApplication(generatorChange)
generatorApplication.registerPlan(analysis, plan.copyWith(packages: [structureOnly]))
RepairCoordinatorResult generatorResult = generatorApplication.apply(payload('analysis-1', 'package-1'), 'admin')
check('generator-only repair verifies with a Structure-level lock and no issue locks',
    [generatorResult.code, generatorChange.calls.findAll { it.startsWith('lock:') }, generatorChange.calls.count('mutate')],
    ['VERIFIED', ['lock:9:[]'], 1])

ScriptedInfrastructure generatorResume = infrastructure(permitted.copyWith(repairPackage: structureOnly))
generatorResume.journal[operationId] = pending
RepairCoordinatorResult resumedGenerator = new CoreRepairCoordinator(generatorResume).resume(operationId, 'admin')
check('resuming generator-only repair verifies under a Structure lock without replaying the mutation',
    [resumedGenerator.code, generatorResume.calls.findAll { it.startsWith('lock:') }, generatorResume.calls.count('mutate')],
    ['VERIFIED', ['lock:9:[]'], 0])

ScriptedInfrastructure noPriorFingerprints = infrastructure(permitted)
DoctorRepairApplication withoutPriorEvidence = new DoctorRepairApplication(noPriorFingerprints)
withoutPriorEvidence.registerPlan(analysis, plan.copyWith(packages: [repairPackage.copyWith(requirements: [])]))
RepairCoordinatorResult staleEvidence = withoutPriorEvidence.apply(payload('analysis-1', 'package-1'), 'admin')
check('fresh evidence cannot retroactively authorize a request without the prior fingerprints',
    [staleEvidence.code, staleEvidence.blockers, noPriorFingerprints.calls.count('mutate')],
    ['STALE_PLAN', ['stale:structure:9'], 0])

// The plan registry keeps the latest 100 snapshots.
DoctorRepairApplication bounded = new DoctorRepairApplication(infrastructure(permitted))
(1..101).each { int index ->
    bounded.registerPlan(analysis.copyWith(snapshotId: 'analysis-' + index), plan.copyWith(packages: []))
}
bounded.registerPlan(analysis.copyWith(snapshotId: 'analysis-101'), plan.copyWith(packages: []))
check('the oldest plan is evicted', bounded.apply(payload('analysis-1', 'package-1'), 'admin').code,
    'SNAPSHOT_NOT_FOUND')
check('the second oldest plan survives a re-registration',
    bounded.apply(payload('analysis-2', 'package-1'), 'admin').code, 'REPAIR_PACKAGE_NOT_FOUND')
check('the newest plan is kept', bounded.apply(payload('analysis-101', 'package-1'), 'admin').code,
    'REPAIR_PACKAGE_NOT_FOUND')

println "Structure Doctor coordinator tests: ${passed} passed, ${failed} failed"
if (!failures.isEmpty()) {
    failures.each { println '\nFAIL: ' + it }
    System.exit(1)
}
