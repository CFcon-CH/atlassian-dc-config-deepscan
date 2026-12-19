import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { delimiter, join } from 'node:path'
import { test } from 'node:test'
import { fileURLToPath } from 'node:url'

const runner = fileURLToPath(new URL('../coverage.sh', import.meta.url))

function fixture(t) {
  const root = mkdtempSync(join(tmpdir(), 'groovy-coverage-test-'))
  t.after(() => rmSync(root, { force: true, recursive: true }))
  const bin = join(root, 'bin')
  const jars = join(root, 'jars')
  mkdirSync(bin)
  mkdirSync(jars)
  writeFileSync(join(jars, 'org.jacoco.agent-test-runtime.jar'), '')
  writeFileSync(join(jars, 'org.jacoco.cli-test-nodeps.jar'), '')
  const shim = (name, commands) => writeFileSync(join(bin, name), `#!/usr/bin/env bash\nset -eu\n${commands}\n`, { mode: 0o755 })
  shim('git', 'printf "%s\\n" tools/executable-lines.groovy')
  shim('node', `case "$2" in
    --check) exit 0;;
    cut) printf 'cut\\n' > "$4";;
    endpoints) echo 'jira/jiraDCprojectConfig.groovy dist/jira/jiraDCprojectConfig.groovy';;
    report)
      printf '%s\\n' "$3" >> publications.txt
      printf '%s\\n' "$RUN" > "$3"
      if [[ "$RUN" == fail ]]; then exit 42; fi;;
    *) exit 3;;
  esac`)
  shim('java', `for arg; do
    if [[ "$arg" == -javaagent:* ]]; then
      exec_path=\${arg#*destfile=}; exec_path=\${exec_path%%,*}
      classes=\${arg#*classdumpdir=}; classes=\${classes%%,*}
      if [[ "$RUN" != fail && ( -e "$exec_path" || -e "$classes/fixture.class" ) ]]; then
        echo 'An earlier invocation left probes or classes in this suite directory' >&2
        exit 41
      fi
      printf '%s\\n' "$exec_path" >> runs.txt
      touch "$exec_path" "$classes/fixture.class"
    elif [[ "$arg" == --xml ]]; then
      shift
      touch "$1"
      break
    fi
    shift
  done`)
  return run => {
    const result = spawnSync('bash', [runner], {
      cwd: root, encoding: 'utf8',
      env: { ...process.env, GROOVY_CP: 'fixture', JACOCO_DIR: jars, PATH: `${bin}${delimiter}${process.env.PATH}`, RUN: run },
    })
    return { result, read: path => readFileSync(join(root, path), 'utf8') }
  }
}

const posix = { skip: process.platform === 'win32' }

test('a second coverage invocation cannot inherit the first run’s probes or class dumps', posix, t => {
  const run = fixture(t)
  const first = run('first')
  assert.equal(first.result.status, 0, first.result.stderr)
  assert.equal(first.read('build/coverage/groovy.xml'), 'first\n')
  const second = run('second')
  assert.equal(second.result.status, 0, second.result.stderr)
  assert.equal(second.read('build/coverage/groovy.xml'), 'second\n')
  const paths = second.read('runs.txt').trim().split('\n')
  assert.equal(new Set(paths).size, paths.length)
})

test('a failed report does not replace the last successful Sonar input', posix, t => {
  const run = fixture(t)
  const first = run('first')
  assert.equal(first.result.status, 0, first.result.stderr)
  const failed = run('fail')
  assert.equal(failed.result.status, 42, failed.result.stderr)
  assert.equal(failed.read('build/coverage/groovy.xml'), 'first\n')
  const paths = failed.read('publications.txt').trim().split('\n')
  assert.notEqual(paths[0], paths[1])
})
