import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { delimiter, join } from 'node:path'
import { test } from 'node:test'
import { fileURLToPath } from 'node:url'

const runner = fileURLToPath(new URL('../coverage.sh', import.meta.url))
const abiLoader = fileURLToPath(new URL('./jira-coverage-abi.sh', import.meta.url))
const doctorAbiLoader = fileURLToPath(new URL('./structure-doctor-coverage-abi.sh', import.meta.url))

function fixture(t) {
  const root = mkdtempSync(join(tmpdir(), 'groovy-coverage-test-'))
  t.after(() => rmSync(root, { force: true, recursive: true }))
  const bin = join(root, 'bin')
  const jars = join(root, 'jars')
  mkdirSync(bin)
  mkdirSync(jars)
  const suites = join(root, 'tools', 'tests')
  mkdirSync(suites, { recursive: true })
  const modules = join(root, 'jira', 'structuredoctor')
  mkdirSync(modules, { recursive: true })
  writeFileSync(join(modules, 'Fixture.groovy'), '')
  const suite = (name, profiles, checks = '') => writeFileSync(join(suites, `${name}.sh`), `set -eu
test -f "$JACOCO_AGENT"
${checks}
mkdir -p "$1/endpoint"
for profile in ${profiles}; do touch "$1/$profile.exec"; done
`)
  suite('spaceinfo-platform', 'javax jakarta both no-sal', `printf '%s\\n' "$JAVA_TOOL_OPTIONS" > platform-compiler-options.txt`)
  const confluenceChecks = `test -d "$CONFLUENCE_LIB_DIR"
test -f "$H2_JAR"
[[ $(command -v java) == "$JAVA_HOME_21_X64/bin/java" ]]`
  suite('spaceconfig-platform', 'javax jakarta', confluenceChecks)
  suite('spaceconfig-probe-platform', 'javax jakarta', confluenceChecks)
  suite('usermacro-platform', 'javax jakarta', confluenceChecks)
  suite('structure-doctor-platform', 'doctor javax jakarta capability', `if [[ "$GITHUB_ACTIONS" == true ]]; then
  [[ -z "\${STRUCTURE_API_JAR:-}" && -f "$STRUCTURE_INTEGERS_JAR" ]]
  test -f "$JIRA_CORE_JAR"
  test -d "$JIRA_LIB_DIR"
  [[ $(command -v java) == "$JAVA_HOME_21_X64/bin/java" ]]
else
  test -n "$STRUCTURE_API_JAR"
  test -n "$STRUCTURE_INTEGERS_JAR"
fi
if [[ "$RUN" == doctor-fails ]]; then exit 44; fi
mkdir -p "$1/capability"`)
  suite('jira-project-read-platform', 'javax jakarta', `if [[ "$JIRA_LIB_DIR" != fixture ]]; then
  test -f "$JIRA_CORE_JAR"
  test -f "$JSM_API_JAR"
  test -d "$JIRA_LIB_DIR"
  [[ $(command -v java) == "$JAVA_HOME_21_X64/bin/java" ]]
fi`)
  writeFileSync(join(suites, 'confluence-coverage-abi.sh'), `set -eu
if [[ "$RUN" == confluence-download-fails ]]; then exit 44; fi
mkdir -p "$1/lib"
touch "$1/h2-2.3.232.jar"
`)
  writeFileSync(join(suites, 'jira-coverage-abi.sh'), `set -eu
if [[ "$RUN" == jira-download-fails ]]; then exit 43; fi
mkdir -p "$1/lib"
touch "$1/jira-core-11.3.1.jar" "$1/jira-servicedesk-api-11.3.8.jar"
`)
  writeFileSync(join(suites, 'structure-doctor-coverage-abi.sh'), `set -eu
if [[ "$RUN" == doctor-download-fails ]]; then exit 46; fi
touch "$1"
`)
  const java21 = join(root, 'jdk21')
  mkdirSync(join(java21, 'bin'), { recursive: true })
  writeFileSync(join(java21, 'bin', 'java'), `#!/usr/bin/env bash\nexec ${JSON.stringify(join(bin, 'java'))} "$@"\n`, { mode: 0o755 })
  writeFileSync(join(jars, 'org.jacoco.agent-test-runtime.jar'), '')
  writeFileSync(join(jars, 'org.jacoco.cli-test-nodeps.jar'), '')
  const shim = (name, commands) => writeFileSync(join(bin, name), `#!/usr/bin/env bash\nset -eu\n${commands}\n`, { mode: 0o755 })
  shim('git', 'printf "%s\\n" tools/executable-lines.groovy')
  shim('javap', 'printf \'SourceFile: "jiraDCprojectConfig.groovy"\\n\'')
  shim('node', `if [[ "$1" == tools/tests/fixtures/branch-reporter.mjs ]]; then
    if [[ "$RUN" == branch-reporter-fails ]]; then exit 47; fi
    touch "$5"
    exit
  fi
  if [[ "$1" == tools/jacoco-reference.mjs ]]; then
    [[ -x "$2" && -f "$3" && -d "$4" ]]
    for probe in "\${@:6}"; do test -f "$probe"; done
    if [[ "$4" == */branch-tool ]]; then printf '%s\\n' "\${@:6}" > reporter-probes.txt; fi
    if [[ "$4" == */endpoint || "$4" == */capability ]]; then printf '%s\\n' "\${@:6}" >> platform-probes.txt; fi
    touch "$5"
    exit
  fi
  case "$2" in
    --check) exit 0;;
    cut) printf 'cut\\n' > "$4";;
    endpoints) echo 'jira/jiraDCprojectConfig.groovy dist/jira/jiraDCprojectConfig.groovy';;
    report)
      out="$3"
      shift 3
      for input; do
        if [[ "$input" == whole:* ]]; then
          test -f "\${input#*=}"
          printf '%s\\n' "\${input%%=*}" >> whole-reports.txt
        elif [[ "$input" == branch:whole:* ]]; then
          test -f "\${input#*=}.branches"
          printf '%s\\n' "\${input%%=*}=\${input#*=}" >> branch-reports.txt
        fi
      done
      printf '%s\\n' "$out" >> publications.txt
      printf '%s\\n' "$RUN" > "$out"
      if [[ "$RUN" == fail ]]; then exit 42; fi;;
    *) exit 3;;
  esac`)
  shim('java', `for arg; do
    if [[ "$arg" == -d ]]; then
      shift
      mkdir -p "$1"
      break
    elif [[ "$arg" == -javaagent:* ]]; then
      exec_path=\${arg#*destfile=}; exec_path=\${exec_path%%,*}
      if [[ "$arg" != *classdumpdir=* ]]; then touch "$exec_path"; break; fi
      classes=\${arg#*classdumpdir=}; classes=\${classes%%,*}
      if [[ "$RUN" != fail && ( -e "$exec_path" || -e "$classes/fixture.class" ) ]]; then
        echo 'An earlier invocation left probes or classes in this suite directory' >&2
        exit 41
      fi
      printf '%s\\n' "$exec_path" >> runs.txt
      touch "$exec_path" "$classes/fixture.class"
      if [[ "$RUN" == duplicate-product && "$classes" == */jiraDCprojectConfig/dump ]]; then
        touch "$classes/Pc.0000000000000001.class" "$classes/Pc.0000000000000002.class"
      fi
    elif [[ "$arg" == --xml ]]; then
      shift
      touch "$1"
      break
    fi
    shift
  done`)
  return (run, { jira = '', github = '', structure = '' } = {}) => {
    const result = spawnSync('bash', [runner], {
      cwd: root, encoding: 'utf8',
      env: { ...process.env, GROOVY_CP: 'fixture', JACOCO_DIR: jars, PATH: `${bin}${delimiter}${process.env.PATH}`, RUN: run,
        JIRA_LIB_DIR: jira, JIRA_CORE_JAR: jira, CONFLUENCE_LIB_DIR: '', H2_JAR: '',
        GITHUB_ACTIONS: github, JAVA_HOME_21_X64: java21, JAVA_TOOL_OPTIONS: '-Dfile.encoding=UTF-8',
        STRUCTURE_API_JAR: structure, STRUCTURE_INTEGERS_JAR: structure },
    })
    return { result, read: path => readFileSync(join(root, path), 'utf8') }
  }
}

const posix = { skip: process.platform === 'win32' }

test('the Doctor mutation suite runs once per coverage report', posix, t => {
  const { result, read } = fixture(t)('first')
  assert.equal(result.status, 0, result.stderr)
  assert.equal(read('runs.txt').split('\n').filter(path => path.endsWith('/structure-doctor-mutation-probe/jacoco.exec')).length, 1)
})

test('reporter test probes join the reference and a failure preserves the previous report', posix, t => {
  const run = fixture(t)
  const first = run('first')
  assert.equal(first.result.status, 0, first.result.stderr)
  assert.match(first.read('reporter-probes.txt'), /\/branch-reporter\.tests\.exec\n/)
  const failure = run('branch-reporter-fails')
  assert.equal(failure.result.status, 47, failure.result.stderr)
  assert.equal(failure.read('build/coverage/groovy.partial.xml'), 'first\n')
})

test('coverage enables invokedynamic in the platform compiler processes', posix, t => {
  const { result, read } = fixture(t)('first')
  assert.equal(result.status, 0, result.stderr)
  assert.equal(read('platform-compiler-options.txt'), '-Dfile.encoding=UTF-8 -Dgroovy.target.indy=true\n')
})

test('a duplicate product class cannot be silently removed before publication', posix, t => {
  const run = fixture(t)
  const first = run('first')
  assert.equal(first.result.status, 0, first.result.stderr)
  const failure = run('duplicate-product')
  assert.equal(failure.result.status, 1, failure.result.stderr)
  assert.match(failure.result.stderr, /duplicate product class.*Pc/)
  assert.equal(failure.read('build/coverage/groovy.partial.xml'), 'first\n')
})

test('an opt-in Structure Doctor report participates in the same atomic publication', posix, t => {
  const run = fixture(t)
  const options = { jira: 'fixture', structure: 'fixture' }
  const success = run('first', options)
  assert.equal(success.result.status, 0, success.result.stderr)
  assert.match(success.read('whole-reports.txt'), /whole:dist\/structuredoctor\/structureIssueDoctor\.groovy/)
  assert.match(success.read('platform-probes.txt'), /\/doctor\.exec\n/)
  assert.match(success.read('platform-probes.txt'), /\/capability\.exec\n/)
  const failure = run('doctor-fails', options)
  assert.equal(failure.result.status, 44, failure.result.stderr)
  assert.equal(failure.read('build/coverage/groovy.partial.xml'), 'first\n')
})

test('platform reports enter the same atomic publication with all profile probes', posix, t => {
  const run = fixture(t)
  const normal = run('first')
  assert.equal(normal.result.status, 0, normal.result.stderr)
  const space = 'whole:dist/confluence/confluenceDCspaceInfo.groovy'
  assert.equal(normal.read('whole-reports.txt'), `${space}\n`)
  const withJira = run('second', { jira: 'fixture' })
  assert.equal(withJira.result.status, 0, withJira.result.stderr)
  assert.equal(withJira.read('whole-reports.txt'), `${space}\n${space}\nwhole:dist/jira/jiraDCprojectConfig.groovy\n`)
  assert.deepEqual(withJira.read('platform-probes.txt').trim().split('\n').map(path => path.split('/').at(-1)),
    ['javax.exec', 'jakarta.exec', 'both.exec', 'no-sal.exec', 'javax.exec', 'jakarta.exec', 'both.exec', 'no-sal.exec', 'javax.exec', 'jakarta.exec'])
})

test('GitHub runs the platform matrices and Structure Doctor on Java 21 with atomic publication', posix, t => {
  const run = fixture(t)
  const github = { github: 'true' }
  const successful = run('first', github)
  assert.equal(successful.result.status, 0, successful.result.stderr)
  assert.deepEqual(successful.read('whole-reports.txt').trim().split('\n'), [
    'whole:dist/confluence/confluenceDCspaceInfo.groovy',
    'whole:dist/confluence/confluenceDCspaceConfig.groovy',
    'whole:dist/confluence/tools/spaceConfigReachabilityProbe.groovy',
    'whole:confluence/userMacroDeepScan.groovy',
    'whole:dist/jira/jiraDCprojectConfig.groovy',
    'whole:dist/structuredoctor/structureIssueDoctor.groovy',
  ])
  assert.deepEqual(successful.read('platform-probes.txt').trim().split('\n').map(path => path.split('/').slice(-2).join('/')), [
    'spaceinfo-platform/javax.exec', 'spaceinfo-platform/jakarta.exec',
    'spaceinfo-platform/both.exec', 'spaceinfo-platform/no-sal.exec',
    'spaceconfig-platform/javax.exec', 'spaceconfig-platform/jakarta.exec',
    'spaceconfig-probe-platform/javax.exec', 'spaceconfig-probe-platform/jakarta.exec',
    'usermacro-platform/javax.exec', 'usermacro-platform/jakarta.exec',
    'jira-project-read-platform/javax.exec', 'jira-project-read-platform/jakarta.exec',
    'structure-doctor-platform/doctor.exec',
    'structure-doctor-platform/javax.exec', 'structure-doctor-platform/jakarta.exec',
    'structure-doctor-platform/capability.exec',
  ])
  const branchReports = successful.read('branch-reports.txt').trim().split('\n')
  const doctorReferences = branchReports.filter(row => row.startsWith('branch:whole:tools/structure-doctor-'))
  assert.deepEqual(doctorReferences.map(row => row.replace(/=build\/coverage\/\.groovy\.[^/]+\//, '=')), [
    'branch:whole:tools/structure-doctor-mutation-probe.groovy=structure-doctor-mutation-probe/report.xml',
    'branch:whole:tools/structure-doctor-capability-probe.groovy=structure-doctor-platform/capability.xml',
  ])
  for (const [failure, code] of [['confluence-download-fails', 44], ['jira-download-fails', 43],
    ['doctor-download-fails', 46], ['doctor-fails', 44]]) {
    const failed = run(failure, github)
    assert.equal(failed.result.status, code, failed.result.stderr)
    assert.equal(failed.read('build/coverage/groovy.xml'), 'first\n')
  }
})

test('a corrupted Doctor dependency is never published or left in the temporary directory', posix, t => {
  const root = mkdtempSync(join(tmpdir(), 'doctor-abi-test-'))
  t.after(() => rmSync(root, { force: true, recursive: true }))
  writeFileSync(join(root, 'curl'), `#!/usr/bin/env bash
set -eu
while [[ "$1" != -o ]]; do shift; done
printf 'corrupt' > "$2"
`, { mode: 0o755 })
  const result = spawnSync('bash', [doctorAbiLoader, 'integers.jar'], {
    cwd: root, encoding: 'utf8', env: { ...process.env, PATH: `${root}${delimiter}${process.env.PATH}` },
  })
  assert.equal(result.status, 1, result.stderr)
  assert.match(result.stderr, /Structure Doctor integers checksum mismatch/)
  assert.deepEqual(readdirSync(root), ['curl'])
})

test('the ABI loader refuses corrupted downloads before exposing a JAR', posix, t => {
  const root = mkdtempSync(join(tmpdir(), 'jira-abi-test-'))
  t.after(() => rmSync(root, { force: true, recursive: true }))
  mkdirSync(join(root, 'tools', 'tests'), { recursive: true })
  writeFileSync(join(root, 'tools', 'tests', 'jira-coverage-abi.lock'),
    `${'0'.repeat(64)} https://repo.maven.apache.org/maven2/fixture.jar\n`)
  writeFileSync(join(root, 'curl'), `#!/usr/bin/env bash
set -eu
while [[ "$1" != -o ]]; do shift; done
printf 'corrupt' > "$2"
`, { mode: 0o755 })
  const result = spawnSync('bash', [abiLoader, 'fixture-out'], {
    cwd: root, encoding: 'utf8', env: { ...process.env, PATH: `${root}${delimiter}${process.env.PATH}` },
  })
  assert.equal(result.status, 1, result.stderr)
  assert.match(result.stderr, /checksum mismatch: fixture\.jar/)
  assert.throws(() => readFileSync(join(root, 'fixture-out', 'lib', 'fixture.jar')), { code: 'ENOENT' })
})

test('the ABI loader refuses malformed pins before starting any download', posix, t => {
  const root = mkdtempSync(join(tmpdir(), 'jira-pin-test-'))
  t.after(() => rmSync(root, { force: true, recursive: true }))
  mkdirSync(join(root, 'tools', 'tests'), { recursive: true })
  writeFileSync(join(root, 'tools', 'tests', 'jira-coverage-abi.lock'), [
    `${'0'.repeat(64)} https://repo.maven.apache.org/maven2/valid.jar`,
    `${'0'.repeat(62)} https://repo.maven.apache.org/maven2/truncated.jar`,
  ].join('\n') + '\n')
  writeFileSync(join(root, 'curl'), '#!/usr/bin/env bash\n: > download-started\nexit 45\n', { mode: 0o755 })
  const result = spawnSync('bash', [abiLoader, 'fixture-out'], {
    cwd: root, encoding: 'utf8', env: { ...process.env, PATH: `${root}${delimiter}${process.env.PATH}` },
  })
  assert.equal(result.status, 1, result.stderr)
  assert.match(result.stderr, /Malformed SHA-256 pin on line 2/)
  assert.throws(() => readFileSync(join(root, 'download-started')), { code: 'ENOENT' })
})

test('a second coverage invocation cannot inherit the first run’s probes or class dumps', posix, t => {
  const run = fixture(t)
  const first = run('first')
  assert.equal(first.result.status, 0, first.result.stderr)
  assert.equal(first.read('build/coverage/groovy.partial.xml'), 'first\n')
  const second = run('second')
  assert.equal(second.result.status, 0, second.result.stderr)
  assert.equal(second.read('build/coverage/groovy.partial.xml'), 'second\n')
  assert.throws(() => second.read('build/coverage/groovy.xml'), { code: 'ENOENT' })
  const paths = second.read('runs.txt').trim().split('\n')
  assert.equal(new Set(paths).size, paths.length)
})

test('a failed report does not replace the last successful Sonar input', posix, t => {
  const run = fixture(t)
  const first = run('first')
  assert.equal(first.result.status, 0, first.result.stderr)
  const failed = run('fail')
  assert.equal(failed.result.status, 42, failed.result.stderr)
  assert.equal(failed.read('build/coverage/groovy.partial.xml'), 'first\n')
  const paths = failed.read('publications.txt').trim().split('\n')
  assert.notEqual(paths[0], paths[1])
})
