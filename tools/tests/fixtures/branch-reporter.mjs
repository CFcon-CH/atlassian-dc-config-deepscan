import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { copyFileSync, mkdirSync, writeFileSync } from 'node:fs'
import { delimiter, resolve } from 'node:path'

// Driven by the coverage runner, which supplies the precompiled reporter.
const [work, agent, reporterClasspath, reporterProbes] = process.argv.slice(2)
assert.ok(work && agent && reporterClasspath && reporterProbes, 'Expected fixture directory, JaCoCo agent, reporter classpath and probe file')
mkdirSync(work)
const env = { ...process.env, LC_ALL: 'C' }
const invoke = (command, args) => {
  const result = spawnSync(command, args, { cwd: work, env, encoding: 'utf8', timeout: 60_000 })
  assert.ifError(result.error)
  return result
}
const run = (command, ...args) => {
  const result = invoke(command, args)
  assert.equal(result.status, 0, result.stderr)
  return result.stdout
}
const withAgent = path => `-javaagent:${resolve(agent)}=destfile=${path}`
const reporterAgent = `${withAgent(resolve(reporterProbes))},includes=branch-outcomes*:MethodShape*:SlotAnalyzer*`
const classpath = reporterClasspath.split(delimiter).map(entry => resolve(entry)).join(delimiter)
const report = (...args) => invoke('java', [reporterAgent, '-cp', classpath, 'branch-outcomes', ...args])
const outcomes = (...args) => {
  const result = report(...args)
  assert.equal(result.status, 0, result.stderr)
  return JSON.parse(result.stdout)
}
const refuses = (message, ...args) => {
  const result = report(...args)
  assert.equal(result.status, 1, result.stderr)
  assert.equal(result.stdout, '')
  assert.match(result.stderr, message)
}

// Fallthrough gives a switch target two incoming paths and therefore its own
// JaCoCo probe.
const fixture = `class SwitchFixture {
  static int dense(int choice) {
    int result = 0;
    switch (choice) {
      case 1: result += 7;
      case 2: result += 11; break;
      case 3: result = 13; break;
      default: result = -1;
    }
    return result;
  }

  static int sparse(int choice) {
    int result = 0;
    switch (choice) {
      case 1: result += 2;
      case 1000: result += 3; break;
      default: result = -2;
    }
    return result;
  }

  public static void main(String[] args) {
    int choice = Integer.parseInt(args[0]);
    System.out.println(dense(choice) + ":" + sparse(choice));
  }
}
`
writeFileSync(resolve(work, 'SwitchFixture.java'), fixture)
run('javac', '-g', '-d', 'classes', 'SwitchFixture.java')
writeFileSync(resolve(work, 'classes', 'README.txt'), 'Not a class file\n')
const switchLines = fixture.split('\n').flatMap((line, index) => line.includes('switch (choice)') ? [index + 1] : [])
const methods = ['dense(I)I', 'sparse(I)I']
const switches = (rows, hits) => {
  const ordered = [...rows].sort((a, b) => a.line - b.line)
  assert.deepEqual(ordered.map(({ source, owner, method, line, hits: vector }) => [source, owner, method, line, vector]),
    methods.map((method, index) => ['SwitchFixture.java', 'SwitchFixture', method, switchLines[index], hits[index]]))
  return ordered.map(({ shape, instruction }) => [shape, instruction])
}
const identities = []
for (const [choice, printed, dense, sparse] of [
  ['1', '18:5', [false, true, false, false], [false, true, false]],
  ['2', '11:-2', [false, false, true, false], [true, false, false]],
  ['3', '13:-2', [false, false, false, true], [true, false, false]],
  ['1000', '-1:3', [true, false, false, false], [false, false, true]],
]) {
  const path = `${choice}.exec`
  assert.equal(run('java', withAgent(path), '-cp', 'classes', 'SwitchFixture', choice).trim(), printed)
  identities.push(switches(outcomes('classes', path), [dense, sparse]))
}
assert.deepEqual(switches(outcomes('classes', '1.exec', '2.exec', '3.exec', '1000.exec'),
  [[true, true, true, true], [true, true, true]]), identities[0])
assert.deepEqual(identities, Array.from({ length: identities.length }, () => identities[0]))

// A dense switch can share a target between case labels. Pin the current
// fail-closed result when JaCoCo's raw slot indices cannot be reconciled;
// accepting these files would require fixing attribution, not dropping the guard.
writeFileSync(resolve(work, 'SwitchFixture.java'), fixture.replace('case 1: result += 7;', 'case 0: case 1: result += 7;'))
run('javac', '-g', '-d', 'shared-target', 'SwitchFixture.java')
assert.equal(run('java', withAgent('shared.exec'), '-cp', 'shared-target', 'SwitchFixture', '3').trim(), '13:-2')
refuses(/SwitchFixture\.dense: inconsistent branch slot inventory/, 'shared-target', 'shared.exec')
writeFileSync(resolve(work, 'SwitchFixture.java'), fixture)

// Existing numeric samples cannot describe a rebuild with the same class name.
run('javac', '-g:none', '-d', 'rebuilt', 'SwitchFixture.java')
refuses(/Class ID mismatch: SwitchFixture/, 'rebuilt', '1.exec')
// Fresh probes match the rebuilt bytes but no source line can be reported.
run('java', withAgent('rebuilt.exec'), '-cp', 'rebuilt', 'SwitchFixture', '1')
refuses(/SwitchFixture\.(dense|sparse): branch without source line/, 'rebuilt', 'rebuilt.exec')
refuses(/usage: branch-outcomes\.groovy/, 'classes')
refuses(/Not a class directory: missing/, 'missing', '1.exec')
mkdirSync(resolve(work, 'empty'))
refuses(/No reference classes: empty/, 'empty', '1.exec')
copyFileSync(resolve(work, 'classes/SwitchFixture.class'), resolve(work, 'classes/Duplicate.class'))
refuses(/Duplicate reference class: SwitchFixture/, 'classes', '1.exec')
console.log('branch reporter: dense and sparse outcomes, multi-run union and CLI refusals verified')
