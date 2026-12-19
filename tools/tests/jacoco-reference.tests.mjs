import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { copyFileSync, existsSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { test } from 'node:test'
import { fileURLToPath } from 'node:url'

const dir = process.env.JACOCO_DIR
const jar = pattern => dir && readdirSync(dir).filter(name => pattern.test(name)).sort()[0]
const cli = jar(/^org\.jacoco\.cli-.*-nodeps\.jar$/)
const agent = jar(/^org\.jacoco\.agent-.*-runtime\.jar$/)
const tool = fileURLToPath(new URL('../jacoco-reference.mjs', import.meta.url))
const options = { skip: !cli || !agent ? 'JaCoCo CLI and agent are required' : false }
const java = process.env.JAVA_HOME ? join(process.env.JAVA_HOME, 'bin', process.platform === 'win32' ? 'java.exe' : 'java') : '/usr/bin/java'

function run(command, args) {
  return spawnSync(command, args, { encoding: 'utf8' })
}

function checked(command, args) {
  const result = run(command, args)
  assert.equal(result.status, 0, result.stderr || result.error?.message || result.stdout)
  return result.stdout
}

function fixture(t) {
  const root = mkdtempSync(join(tmpdir(), 'jacoco-reference-'))
  t.after(() => rmSync(root, { force: true, recursive: true }))
  const dirA = join(root, 'reference')
  const dirB = join(root, 'different')
  mkdirSync(dirA)
  mkdirSync(dirB)
  const code = `public class Decision {
    static int choose(boolean yes) { return yes ? 1 : 2; }
    public static void main(String[] args) { System.out.println(choose(Boolean.parseBoolean(args[0]))); }
  }`
  const source = join(root, 'Decision.java')
  const unused = join(root, 'NeverLoaded.java')
  writeFileSync(source, code)
  writeFileSync(unused, `public class NeverLoaded {
    static int choose(boolean yes) { return yes ? 3 : 4; }
  }`)
  checked('javac', ['-g', '-d', dirA, source, unused])
  writeFileSync(source, code.replace('? 1 : 2', '? 5 : 6'))
  checked('javac', ['-g', '-d', dirB, source])
  const execute = (label, classes, value, answer) => {
    const file = join(root, `${label}.exec`)
    assert.equal(checked('java', [`-javaagent:${join(dir, agent)}=destfile=${file},includes=Decision`, '-cp', classes, 'Decision', value]).trim(), answer)
    return file
  }
  const path = join(root, 'reference.xml')
  const report = (...execs) => invoke(join(dir, cli), dirA, path, ...execs)
  return {
    root, execute, dirA, dirB, path, report,
    xml: () => readFileSync(path, 'utf8'),
  }
}

function invoke(...args) {
  return run(process.execPath, [tool, java, ...args])
}

function decision(xml, file) {
  const text = xml.split(`<sourcefile name="${file}.java">`)[1]?.split('</sourcefile>')[0]
  const result = /<line nr="2" mi="\d+" ci="\d+" mb="(\d+)" cb="(\d+)"\/>/.exec(text)
  assert.ok(result, `expected branch data for ${file}.java:2`)
  return result.slice(1).map(Number)
}

test('reference reporting merges probes before XML and retains the never-loaded class', options, t => {
  const { report, xml, execute, dirA } = fixture(t)
  const left = execute('left', dirA, 'true', '1')
  const same = execute('same', dirA, 'true', '1')
  const right = execute('right', dirA, 'false', '2')
  for (const [runs, branch] of [[[left], [1, 1]], [[left, same], [1, 1]],
    [[left, right], [0, 2]], [[right, left, left], [0, 2]]]) {
    const result = report(...runs)
    assert.equal(result.status, 0, result.stderr || result.stdout)
    assert.deepEqual(decision(xml(), 'Decision'), branch)
    assert.deepEqual(decision(xml(), 'NeverLoaded'), [2, 0])
  }
})

test('a different class id is rejected even when matching probes are also present', options, t => {
  const { report, path, execute, dirA, dirB } = fixture(t)
  const valid = execute('valid', dirA, 'true', '1')
  const other = execute('other', dirB, 'false', '6')
  const result = report(valid, other)
  assert.equal(result.status, 1, result.stderr || result.stdout)
  assert.match(result.stderr, /Decision: execution class id .* differs from reference/)
  assert.equal(existsSync(path), false)
})

test('requires complete CLI arguments before running JaCoCo', () => {
  const missing = run(process.execPath, [tool])
  assert.equal(missing.status, 1)
  assert.match(missing.stderr, /Usage: jacoco-reference\.mjs/)
  for (const args of [[], ['cli.jar'], ['cli.jar', 'classes'], ['cli.jar', 'classes', 'report.xml']]) {
    const result = invoke(...args)
    assert.equal(result.status, 1)
    assert.match(result.stderr, /Usage: jacoco-reference\.mjs/)
  }
})

test('rejects Java executable names resolved through PATH', () => {
  const result = run(process.execPath, [tool, 'java', 'cli.jar', 'classes', 'report.xml', 'run.exec'])
  assert.equal(result.status, 1)
  assert.match(result.stderr, /absolute path to the JDK java executable/)
})

test('refuses an empty reference and conflicting class definitions in the reference', options, t => {
  const { root, dirA, dirB, path, execute, report } = fixture(t)
  const valid = execute('valid', dirA, 'true', '1')
  const empty = join(root, 'empty')
  mkdirSync(empty)
  const noClasses = invoke(join(dir, cli), empty, path, valid)
  assert.equal(noClasses.status, 1, noClasses.stderr || noClasses.stdout)
  assert.match(noClasses.stderr, /No reference classes/)
  const duplicate = join(dirA, 'other')
  mkdirSync(duplicate)
  copyFileSync(join(dirB, 'Decision.class'), join(duplicate, 'Decision.class'))
  const conflict = report(valid)
  assert.equal(conflict.status, 1, conflict.stderr || conflict.stdout)
  assert.match(conflict.stderr, /Decision: multiple reference class ids/)
  assert.equal(existsSync(path), false)
})

test('does not attribute unrelated execution data to the selected reference', options, t => {
  const { root, dirA, path, execute, xml } = fixture(t)
  const reference = join(root, 'unused')
  mkdirSync(reference)
  copyFileSync(join(dirA, 'NeverLoaded.class'), join(reference, 'NeverLoaded.class'))
  const onlyOutside = execute('other', dirA, 'true', '1')
  const result = invoke(join(dir, cli), reference, path, onlyOutside)
  assert.equal(result.status, 0, result.stderr || result.stdout)
  assert.match(result.stdout, /execution-only class names outside reference: 1/)
  assert.deepEqual(decision(xml(), 'NeverLoaded'), [2, 0])
  assert.ok(!xml().includes('Decision.java'))
})

test('an unrecognized class inventory fails before a report can be published', options, t => {
  const { root, dirA, path } = fixture(t)
  const source = join(root, 'WrongCli.java')
  const wrongCli = join(root, 'wrong-cli.jar')
  writeFileSync(source, `public class WrongCli {
    public static void main(String[] args) { System.out.println("Unexpected inventory format"); }
  }`)
  checked('javac', ['-d', root, source])
  checked('jar', ['--create', '--file', wrongCli, '--main-class', 'WrongCli', '-C', root, 'WrongCli.class'])
  const result = invoke(wrongCli, dirA, path, 'run.exec')
  assert.equal(result.status, 1)
  assert.match(result.stderr, /Unexpected JaCoCo output: Unexpected inventory format/)
  assert.equal(existsSync(path), false)
})
