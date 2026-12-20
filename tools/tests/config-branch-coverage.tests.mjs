import assert from 'node:assert/strict'
import { execFileSync, spawnSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import { copyFileSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { basename, join } from 'node:path'
import { test } from 'node:test'

import { buildAll, repoRoot } from '../build-config-endpoints.mjs'
import { CUTS, CoverageError, blockRange, cutText, genericXml } from '../config-coverage.mjs'
import * as branchCoverage from '../config-branch-coverage.mjs'

const { mapGeneratedBranches } = branchCoverage

const builds = buildAll(repoRoot)
const [jira, confluence, spaceInfo] = builds
const text = path => readFileSync(join(repoRoot, path), 'utf8')
const sha = value => createHash('sha256').update(value).digest('hex')
const line = (nr, missed, hit, instructions = hit) =>
  `<line nr="${nr}" mi="1" ci="${instructions}" mb="${missed}" cb="${hit}"/>`

const counter = (missed, covered) => `<counter type="BRANCH" missed="${missed}" covered="${covered}"/>`
const classXml = (name, source, slots, methods = '') =>
  `<class name="${name}" sourcefilename="${source}">${methods}${counter(...slots)}</class>`
const report = (source, classes, lines) =>
  `<report name="reference"><package name="">${classes}<sourcefile name="${source}">${lines.join('')}</sourcefile></package></report>`
const reportWithDigest = xml => ({ xml, reportSha256: sha(xml) })
const methodXml = (name, nr, slots) => `<method name="${name}" desc="()I" line="${nr}">${counter(...slots)}</method>`

function measurement(build, cut, lines, slots = [0, 0], methods) {
  const mode = cut ? 'cut' : 'whole'
  const source = cut ? cutText(build.text, cut, text(cut.suite)) : build.text
  const name = basename(build.output)
  const xml = report(name, classXml('Example', name, slots, methods), lines)
  return { output: build.output, mode, sourceSha256: sha(source), ...reportWithDigest(xml) }
}

const reportSource = basename(spaceInfo.output)
const exampleClass = classXml('Example', reportSource, [1, 1])
const hasMessage = message => error => error instanceof CoverageError && error.message === message

for (const [scenario, classes, message] of [
  ['malformed BRANCH counter', classXml('Example', reportSource, [-1, 1]),
    'Example: invalid or duplicate BRANCH counter'],
  ['out-of-range BRANCH counter', classXml('Example', reportSource, [Number.MAX_SAFE_INTEGER + 1, 0]),
    'Example: invalid or duplicate BRANCH counter'],
  ['duplicate BRANCH counter', exampleClass.replace('</class>', `${counter(1, 1)}</class>`),
    'Example: invalid or duplicate BRANCH counter'],
  ['BRANCH counter without SourceFile', exampleClass.replace(` sourcefilename="${reportSource}"`, ''),
    'Example has BRANCH counters without SourceFile'],
  ['missing class evidence', '', 'missing or malformed JaCoCo class evidence'],
  ['malformed class evidence alongside a valid class', `${exampleClass}<class sourcefilename="${reportSource}"/>`,
    'missing or malformed JaCoCo class evidence'],
  ['duplicate class', exampleClass.repeat(2), 'duplicate JaCoCo class Example'],
]) {
  test(`rejects ${scenario}`, () => {
    const data = { ...measurement(spaceInfo, undefined, []), ...reportWithDigest(report(reportSource, classes, [])) }
    assert.throws(() => map([data]), hasMessage(`${spaceInfo.output}: ${message}`))
  })
}

test('rejects duplicate or malformed JaCoCo method evidence', () => {
  const method = methodXml('decide', 1, [1, 1])
  for (const [methods, message] of [
    [method.repeat(2), 'Example.decide()I: duplicate JaCoCo method'],
    [method.replace(' line="1"', ' line="0"'), 'Example: malformed JaCoCo method'],
  ]) {
    const data = measurement(spaceInfo, undefined, [], [1, 1], methods)
    assert.throws(() => map([data]), hasMessage(`${spaceInfo.output}: ${message}`))
  }
})

test('rejects overflow when summing individually valid method counters', () => {
  const methods = methodXml('first', 1, [Number.MAX_SAFE_INTEGER, 0]) + methodXml('second', 2, [1, 0])
  assert.throws(() => map([measurement(spaceInfo, undefined, [], [0, 0], methods)]),
    hasMessage('JaCoCo BRANCH counter overflow'))
})

test('rejects a missing default package', () => {
  const data = measurement(spaceInfo, undefined, [])
  const xml = data.xml.replace('<package name="">', '<package name="named">')
  assert.throws(() => map([{ ...data, ...reportWithDigest(xml) }]),
    hasMessage(`${spaceInfo.output}: expected exactly one JaCoCo source in the default package`))
})

test('accepts an empty sourcefile with relevant, foreign and source-less zero-slot classes', () => {
  const classes = `<class name="Example" sourcefilename="${reportSource}"/><class name="Foreign" sourcefilename="Other.groovy"/>` +
    '<class name="NoSource"/>'
  const xml = report(reportSource, classes, []).replace('></sourcefile>', '/>')
  assert.deepEqual(map([{ ...measurement(spaceInfo, undefined, []), ...reportWithDigest(xml) }]), new Map())
})

test('rejects missing or divergent isolated methods even when class totals match', () => {
  const nr = firstOrigin(spaceInfo, value => value === 'class P {')
  const methods = methodXml('first', nr, [1, 0]) + methodXml('second', nr, [0, 1])
  const a = classXml('A', reportSource, [1, 1], methods)
  const b = classXml('B', reportSource, [1, 1])
  const rows = [line(nr, 1, 1), line(nr + 1, 1, 1)]
  const data = { ...measurement(spaceInfo, undefined, []), ...reportWithDigest(report(reportSource, a + b, rows)) }
  const scopedB = reportWithDigest(report(reportSource, b, [rows[1]]))
  const withMethods = isolatedMethods => ({ ...data, classReports: [
    reportWithDigest(report(reportSource, classXml('A', reportSource, [1, 1], isolatedMethods), [rows[0]])), scopedB,
  ] })
  assert.equal(getBranch(map([withMethods(methods)]), spaceInfo, nr).covered, 1)
  for (const isolatedMethods of [methodXml('replacement', nr, [1, 1]),
    methodXml('first', nr, [0, 1]) + methodXml('second', nr, [1, 0])]) {
    assert.throws(() => map([withMethods(isolatedMethods)]),
      hasMessage(`${spaceInfo.output}: inconsistent class-scoped method BRANCH report for A.first()I`))
  }
})

test('distinguishes missing combined branch lines from unexpected isolated branch slots', () => {
  const nr = firstOrigin(spaceInfo, value => value === 'class P {')
  const a = classXml('A', reportSource, [1, 1])
  const b = classXml('B', reportSource, [1, 1])
  const scopedA = reportWithDigest(report(reportSource, a, [line(nr + 2, 1, 1)]))
  for (const [rows, scopedLine, message] of [
    [[line(nr, 2, 2)], nr, `${nr + 2}: class-scoped BRANCH lines disagree with combined report`],
    [[line(nr, 1, 1), line(nr + 1, 1, 1)], nr + 1, `${nr}: missing class-scoped BRANCH line`],
  ]) {
    const data = { ...measurement(spaceInfo, undefined, []), ...reportWithDigest(report(reportSource, a + b, rows)),
      classReports: [scopedA, reportWithDigest(report(reportSource, b, [line(scopedLine, 1, 1)]))] }
    assert.throws(() => map([data]), hasMessage(`${spaceInfo.output}:${message}`))
  }
})

test('rejects unreconciled missed and covered counters before clipping or producing XML', () => {
  const cut = CUTS.find(c => c.output === spaceInfo.output)
  const { start } = blockRange(spaceInfo.text.split('\n'), cut)
  for (const raw of [[10, 0], [0, 2]]) {
    const data = measurement(spaceInfo, cut, [line(start - 1, 2, 0)], raw)
    assert.throws(() => genericXml(new Map(), map([data])), error =>
      error instanceof CoverageError && /BRANCH.*Example.*raw.*line/.test(error.message))
  }
})

test('checks method-level BRANCH counters when the XML reports methods', () => {
  const nr = firstOrigin(spaceInfo, value => value === 'class P {')
  const method = (slots, lineAttr) => `<method name="decide" desc="(Z)I"${lineAttr}>${counter(...slots)}</method>`
  const data = (slots, lineAttr = ` line="${nr}"`) => measurement(spaceInfo, undefined,
    [line(nr, 1, 1)], [1, 1], method(slots, lineAttr))
  assert.throws(() => map([data([2, 0])]), /method.*BRANCH/)
  assert.throws(() => map([data([1, 1], '')]), /decide\(Z\)I.*line/)
  assert.equal(getBranch(map([data([1, 1])]), spaceInfo, nr).total, 2)
})

test('never nets BRANCH differences across classes sharing one source', () => {
  const nr = firstOrigin(spaceInfo, value => value === 'class P {')
  const source = basename(spaceInfo.output)
  const a = classXml('A', source, [1, 1])
  const b = classXml('B', source, [1, 1])
  const rows = [line(nr, 2, 0), line(nr + 1, 0, 2)]
  const xml = report(source, a + b, rows)
  const data = { ...measurement(spaceInfo, undefined, []), xml, reportSha256: sha(xml) }
  assert.throws(() => map([data]), /class-scoped/)
  const classReport = xml => ({ xml, reportSha256: sha(xml) })
  const netted = [classReport(report(source, a, rows.slice(0, 1))), classReport(report(source, b, rows.slice(1)))]
  assert.throws(() => map([{ ...data, classReports: netted }]), /BRANCH.*A.*raw.*line/)
  const reconciledRows = [line(nr, 1, 1), line(nr + 1, 1, 1)]
  const reconciled = report(source, a + b, reconciledRows)
  const isolated = [
    classReport(report(source, a, reconciledRows.slice(0, 1))),
    classReport(report(source, b, reconciledRows.slice(1))),
  ]
  const good = { ...data, ...classReport(reconciled), classReports: isolated }
  assert.equal(getBranch(map([good]), spaceInfo, nr).covered, 1)
  assert.throws(() => map([{ ...good, classReports: [isolated[0]] }]), /missing class-scoped/)
  assert.throws(() => map([{ ...good, classReports: [isolated[0], isolated[0]] }]), /inconsistent class-scoped/)
  assert.throws(() => map([{ ...good, classReports: [{ ...isolated[0], reportSha256: 'wrong' }] }]), /class-scoped report hash mismatch/)
  assert.throws(() => map([{ ...data, classReports: isolated }]), /class-scoped BRANCH lines disagree/)
})

test('conserves SpaceInfo cut slots and hits individually before clipping', () => {
  const cut = CUTS.find(c => c.output === spaceInfo.output)
  const { start, end } = blockRange(spaceInfo.text.split('\n'), cut)
  const data = measurement(spaceInfo, cut, [line(start, 154, 92), line(end + 1, 153, 125)], [307, 217])
  const result = map([data])
  assert.deepEqual(getBranch(result, spaceInfo, start), { total: 246, covered: 92, executed: true })
  assert.equal([...result.values()].flatMap(rows => [...rows]).length, 1)
})

test('real JaCoCo 0.8.13 rejects a class with branches and no LineNumberTable', { skip: !process.env.JACOCO_DIR }, t => {
  const dir = mkdtempSync(join(tmpdir(), 'branch-lines-'))
  t.after(() => rmSync(dir, { recursive: true, force: true }))
  const run = (program, ...args) => execFileSync(program, args, { cwd: dir, encoding: 'utf8' })
  const agent = join(process.env.JACOCO_DIR, 'org.jacoco.agent-0.8.13-runtime.jar')
  const cli = join(process.env.JACOCO_DIR, 'org.jacoco.cli-0.8.13-nodeps.jar')
  const source = `public class Example {
  static int decide(boolean x) { return x ? 1 : 0; }
  public static void main(String[] args) { decide(true); Hidden.decide(true); }
}
class Hidden {
  static int decide(boolean x) { return x ? 1 : 0; }
}
`
  writeFileSync(join(dir, 'Example.java'), source)
  run('javac', '-g', '-d', 'classes', 'Example.java')
  run('javac', '-g:source', '-d', 'lineless', 'Example.java')
  copyFileSync(join(dir, 'lineless', 'Hidden.class'), join(dir, 'classes', 'Hidden.class'))
  assert.match(run('javap', '-l', '-classpath', 'classes', 'Example'), /LineNumberTable:/)
  assert.doesNotMatch(run('javap', '-l', '-classpath', 'classes', 'Hidden'), /LineNumberTable:/)
  run('java', `-javaagent:${agent}=destfile=fixture.exec`, '-cp', 'classes', 'Example')
  run('java', '-jar', cli, 'report', 'fixture.exec', '--classfiles', 'classes', '--xml', 'fixture.xml')
  const xml = readFileSync(join(dir, 'fixture.xml'), 'utf8')
  for (const cls of ['Example', 'Hidden']) {
    const block = xml.match(new RegExp(`<class name="${cls}" sourcefilename="Example.java">([^]*?)</class>`))[1]
    assert.ok(block.slice(block.lastIndexOf('</method>')).includes(counter(1, 1)))
  }
  const lineSlots = [...xml.matchAll(/<line [^>]*mb="(\d+)" cb="(\d+)"/g)]
  assert.deepEqual(lineSlots.reduce(([m, c], [, mb, cb]) => [m + Number(mb), c + Number(cb)], [0, 0]), [1, 1])
  const output = 'Example.java'
  const fixture = { output, text: source, inputs: [], origins: source.split('\n').map((_, index) => ({ path: output, line: index + 1 })) }
  const data = { output, mode: 'whole', xml, sourceSha256: sha(source), reportSha256: sha(xml) }
  assert.throws(() => genericXml(new Map(), map([data], new Map(), [fixture])), error =>
    error instanceof CoverageError && /Hidden\.decide\(Z\)I.*BRANCH.*LineNumberTable/.test(error.message))
  if (process.env.GROOVY_CP) {
    assertBranchToolRefusal(dir, cli, 'classes', 'fixture.exec', /Hidden\.decide: branch without source line/)
  }
})

function assertBranchToolRefusal(dir, cli, classes, probes, message) {
  const result = spawnSync('java', ['-cp', `${process.env.GROOVY_CP}${process.platform === 'win32' ? ';' : ':'}${cli}`,
    'groovy.ui.GroovyMain', join(repoRoot, 'tools', 'branch-outcomes.groovy'), classes, probes], { cwd: dir, encoding: 'utf8' })
  assert.ifError(result.error)
  assert.notEqual(result.status, 0)
  assert.equal(result.stdout, '')
  assert.match(result.stderr, message)
}

function map(measurements, owners = new Map(), built = builds) {
  return mapGeneratedBranches(built, measurements, owners, text)
}

function firstOrigin(build, needle) {
  const nr = build.text.split('\n').findIndex(needle) + 1
  assert.ok(build.origins[nr - 1], `${build.output}:${nr}`)
  return nr
}

function getBranch(branches, build, nr) {
  const { path, line: sourceLine } = build.origins[nr - 1]
  return branches.get(path).get(sourceLine)
}

test('clips the cut before origin mapping and emits 0/2, 1/2 and 2/2 without erasing legacy lines', () => {
  const cut = CUTS.find(c => c.output === spaceInfo.output)
  const { start, end } = blockRange(spaceInfo.text.split('\n'), cut)
  const branches = map([measurement(spaceInfo, cut, [line(1, 2, 0), line(start, 2, 0),
    line(start + 1, 1, 1), line(start + 2, 0, 2), line(end + 1, 2, 0), line(end + 5000, 1, 1)], [8, 4])])
  const { path, line: first } = spaceInfo.origins[start - 1]
  const xml = genericXml(new Map([[path, new Map([[first, true], [first + 10, true]])]]), branches)
  for (const [nr, covered, hit] of [[first, true, 0], [first + 1, true, 1], [first + 2, true, 2]]) {
    assert.ok(xml.includes(`<lineToCover lineNumber="${nr}" covered="${covered}" branchesToCover="2" coveredBranches="${hit}"/>`), xml)
  }
  assert.ok(xml.includes(`<lineToCover lineNumber="${first + 10}" covered="true"/>`))
  assert.equal([...branches.values()].reduce((sum, records) => sum + records.size, 0), 3)
})

test('whole reference owns branch data at the cut overlap and beyond it, regardless of order', () => {
  const cut = CUTS.find(c => c.output === spaceInfo.output)
  const { start, end } = blockRange(spaceInfo.text.split('\n'), cut)
  const whole = measurement(spaceInfo, undefined, [line(start, 1, 1), line(end + 1, 2, 0)], [3, 1])
  const cutRun = measurement(spaceInfo, cut, [line(start, 0, 2), line(start + 1, 0, 2)], [0, 4])
  for (const runs of [[whole, cutRun], [cutRun, whole]]) {
    const branches = map(runs)
    assert.deepEqual(getBranch(branches, spaceInfo, start), { total: 2, covered: 1, executed: true })
    assert.deepEqual(getBranch(branches, spaceInfo, end + 1), { total: 2, covered: 0, executed: false })
    assert.equal(getBranch(branches, spaceInfo, start + 1), undefined)
  }
})

test('shared lines require an explicit reference owner; counts from other builds never contribute', () => {
  const marker = text('shared/configscan/Http.groovy').split('\n').find(value => value.includes('return build('))
  assert.ok(marker)
  const nrA = firstOrigin(jira, value => value === marker)
  const nrB = firstOrigin(confluence, value => value === marker)
  const source = jira.origins[nrA - 1].path
  const a = measurement(jira, undefined, [line(nrA, 1, 1)], [1, 1])
  const b = measurement(confluence, undefined, [line(nrB, 1, 1)], [1, 1])
  assert.throws(() => map([a, b]), /no explicit branch owner for shared\/configscan\/Http\.groovy/)
  const owner = new Map([[source, jira.output]])
  for (const runs of [[a, b], [b, a]]) {
    assert.deepEqual(getBranch(map(runs, owner), jira, nrA), { total: 2, covered: 1, executed: true })
  }
  const silentA = measurement(jira, undefined, [line(nrA, 0, 0)])
  assert.throws(() => map([silentA, b], owner), /branch owner .* has no evidence/)
  assert.throws(() => map([b], owner), /owner .* does not own/)
  assert.throws(() => map([a, b], new Map([[source, spaceInfo.output]])), /owner .* does not own/)
})

test('shared branch slots count once, and complementary outcomes are both credited', () => {
  const scopeA = new Map([['false', false], ['true', true]])
  const scopeB = new Map([['true', false], ['false', true]])
  assert.deepEqual(branchCoverage.mergeBranchOutcomes('shared.groovy:3', [scopeA, scopeB]), { total: 2, covered: 2 })
  assert.deepEqual(branchCoverage.mergeBranchOutcomes('shared.groovy:3', [scopeA, scopeA]), { total: 2, covered: 1 })
})

test('equal denominators do not forgive unrecognized shared branch identities', () => {
  const scopeA = new Map([['a', false], ['b', true]])
  const scopeB = new Map([['a', true], ['different', false]])
  assert.throws(() => branchCoverage.mergeBranchOutcomes('shared.groovy:3', [scopeA, scopeB]), /shared\.groovy:3:.*branch identity/)
})

test('real compiler and JaCoCo expose different outcomes of the same decision', {
  skip: !process.env.JACOCO_DIR || !process.env.GROOVY_CP,
}, t => {
  const dir = mkdtempSync(join(tmpdir(), 'branch-outcomes-'))
  t.after(() => rmSync(dir, { recursive: true, force: true }))
  const agent = join(process.env.JACOCO_DIR, 'org.jacoco.agent-0.8.13-runtime.jar')
  const cli = join(process.env.JACOCO_DIR, 'org.jacoco.cli-0.8.13-nodeps.jar')
  const run = (program, ...args) => execFileSync(program, args, { cwd: dir, encoding: 'utf8' })
  writeFileSync(join(dir, 'Example.java'), `class Example {
    public static void main(String[] args) { System.out.println(args.length > 0 ? 1 : 0); }
  }`)
  run('javac', '-g', '-d', 'classes', 'Example.java')
  const readSlots = (name, args) => {
    run('java', `-javaagent:${agent}=destfile=${name}.exec`, '-cp', 'classes', 'Example', ...args)
    const json = run('java', '-cp', `${process.env.GROOVY_CP}${process.platform === 'win32' ? ';' : ':'}${cli}`,
      'groovy.ui.GroovyMain', join(repoRoot, 'tools', 'branch-outcomes.groovy'), 'classes', `${name}.exec`)
    const [row] = JSON.parse(json)
    assert.equal(row.source, 'Example.java')
    assert.equal(row.line, 2)
    return new Map(row.hits.map((hit, slot) => [`${row.method}:${row.shape}:${row.instruction}:${slot}`, hit]))
  }
  const a = readSlots('without', [])
  const b = readSlots('with', ['true'])
  assert.deepEqual([...a.values()].sort(), [false, true])
  assert.deepEqual([...b.values()].sort(), [false, true])
  assert.deepEqual(branchCoverage.mergeBranchOutcomes('Example.java:2', [a, b]), { total: 2, covered: 2 })
  copyFileSync(join(dir, 'classes', 'Example.class'), join(dir, 'classes', 'Copy.class'))
  assertBranchToolRefusal(dir, cli, 'classes', 'with.exec', /Duplicate reference class: Example/)
  run('javac', '-g:none', '-d', 'changed', 'Example.java')
  assertBranchToolRefusal(dir, cli, 'changed', 'with.exec', /Class ID mismatch: Example/)
})

test('project measurement refuses a lost branch outcome before canonical source mapping', () => {
  const nr = firstOrigin(spaceInfo, value => value === 'class P {')
  const data = measurement(spaceInfo, undefined, [line(nr, 1, 1)], [1, 1])
  const row = { source: basename(data.output), owner: 'Example', method: 'decision()V',
    shape: 'e'.repeat(64), instruction: 0, line: nr, hits: [false, true] }
  const reference = { ...data, outcomes: [row] }
  const mapper = item => branchCoverage.mapProjectBranches([spaceInfo], [item], text)
  assert.equal(getBranch(mapper(reference), spaceInfo, nr).covered, 1)
  assert.throws(() => mapper({ ...reference, outcomes: [] }), /branch slots disagree/)
  assert.throws(() => mapper({ ...reference, outcomes: [{ ...row, line: nr + 1 }] }), /branch slots disagree/)
  const copy = { ...spaceInfo, output: `another/${basename(spaceInfo.output)}` }
  const silent = { ...measurement(copy, undefined, [line(nr, 0, 0)]), outcomes: [] }
  assert.throws(() => branchCoverage.mapProjectBranches([spaceInfo, copy], [reference, silent], text), /missing branch identity/)
})

test('project outcomes fail closed on malformed rows, mismatched provenance and ambiguous origins', () => {
  const output = 'example/Decision.groovy'
  const build = { output, text: 'if (a) one()\nif (b) two()\n',
    origins: [{ path: output, line: 1 }, { path: output, line: 2 }] }
  const row = { source: basename(output), owner: 'Example', method: 'decide()V',
    shape: 'e'.repeat(64), instruction: 0, line: 1, hits: [false, true] }
  const data = { ...measurement(build, undefined, [line(1, 1, 1)], [1, 1]), outcomes: [row] }
  const map = (refs, builds = [build]) => branchCoverage.mapProjectBranches(builds, refs, text)
  const reject = (refs, message, builds) => assert.throws(() => map(refs, builds), hasMessage(`${output}${message}`))
  const unrelated = [{ ...row, source: 'Foreign.groovy' }, { ...row, owner: 'foreign/Example' }, { ...row, owner: null }]
  assert.deepEqual(getBranch(map([{ ...data, outcomes: [...unrelated, row] }]), build, 1),
    { total: 2, covered: 1, executed: true })

  for (const invalid of [{ owner: 'Other' }, { method: null }, { shape: 'not-a-shape' },
    { instruction: 0.5 }, { instruction: -1 }, { line: 1.5 }, { line: 0 },
    { hits: null }, { hits: [true] }, { hits: [true, 1] }]) {
    reject([{ ...data, outcomes: [{ ...row, ...invalid }] }], `: malformed branch outcome or unknown owner ${invalid.owner ?? row.owner}`)
  }
  for (const field of ['sourceSha256', 'reportSha256']) {
    reject([{ ...data, [field]: '0'.repeat(64) }], ': source or report hash mismatch')
  }
  reject([data, data], ': duplicate whole reference')
  reject([data], ': no matching compiled output', [])
  reject([{ ...data, outcomes: [row, row] }], ':1: duplicate branch identity')
  reject([data], ':1: missing origin for branch outcomes', [{ ...build, origins: [null, build.origins[1]] }])
  const twice = { ...measurement(build, undefined, [line(1, 1, 1), line(2, 1, 1)], [2, 2]),
    outcomes: [row, { ...row, instruction: 4, line: 2 }] }
  reject([twice], ':2: duplicate canonical origin', [{ ...build, origins: [build.origins[0], build.origins[0]] }])
})

test('module branch input uses its package to distinguish otherwise matching classes', () => {
  const output = 'jira/structuredoctor/Example.groovy'
  const source = 'if (a) one()\n'
  const build = { output, text: source, origins: [{ path: output, line: 1 }] }
  const name = basename(output)
  const pkg = 'structuredoctor'
  const owner = `${pkg}/Example`
  const xml = report(name, classXml(owner, name, [1, 1]), [line(1, 1, 1)])
    .replace('<package name="">', `<package name="${pkg}">`)
  const row = { source: name, owner, method: 'decide()V', shape: 'e'.repeat(64), instruction: 0, line: 1, hits: [true, false] }
  const data = { output, pkg, mode: 'whole', sourceSha256: sha(source), ...reportWithDigest(xml),
    outcomes: [{ ...row, owner: 'Example' }, row] }
  const result = branchCoverage.mapProjectBranches([build], [data], text)
  assert.deepEqual(getBranch(result, build, 1), { total: 2, covered: 1, executed: true })
})

test('project cuts verify outcomes outside the maintained block without importing them', () => {
  const cut = CUTS.find(item => item.output === spaceInfo.output)
  const { start, end } = blockRange(spaceInfo.text.split('\n'), cut)
  const rows = [start - 1, start, end + 1]
  const data = measurement(spaceInfo, cut, rows.map(nr => line(nr, 1, 1)), [3, 3])
  const outcomes = rows.map((nr, instruction) => ({ source: basename(data.output), owner: 'Example',
    method: 'decide()V', shape: 'e'.repeat(64), instruction, line: nr, hits: [false, true] }))
  const result = branchCoverage.mapProjectBranches([spaceInfo], [{ ...data, outcomes }], text)
  assert.deepEqual(getBranch(result, spaceInfo, start), { total: 2, covered: 1, executed: true })
  assert.equal([...result.values()].flatMap(found => [...found]).length, 1)
  assert.throws(() => branchCoverage.mapProjectBranches([spaceInfo], [{ ...data, outcomes: outcomes.slice(1) }], text),
    hasMessage(`${spaceInfo.output}: class Example branch slots disagree with JaCoCo`))
})

test('fails mismatched report or build provenance and missing non-generated origins', () => {
  const nr = firstOrigin(spaceInfo, value => value === 'class P {')
  const data = measurement(spaceInfo, undefined, [line(nr, 0, 2)], [0, 2])
  assert.throws(() => map([{ ...data, sourceSha256: 'wrong' }]), /source hash mismatch/)
  assert.throws(() => map([{ ...data, reportSha256: 'wrong' }]), /report hash mismatch/)
  assert.throws(() => map([{ ...data, output: 'other/confluenceDCspaceInfo.groovy' }]), /no matching generated output/)
  assert.throws(() => map([{ ...data, mode: 'fallback' }]), /unsupported reference mode/)
  assert.throws(() => map([data, data]), /duplicate whole report/)
  const hole = { ...spaceInfo, origins: spaceInfo.origins.with(nr - 1, null) }
  assert.throws(() => map([data], new Map(), [hole]), /missing origin/)
  assert.throws(() => map([measurement(spaceInfo, undefined, [line(1, 2, 0)], [2, 0])]), /missing origin/)
  assert.throws(() => map([measurement(spaceInfo, undefined, [line(spaceInfo.origins.length + 1, 2, 0)], [2, 0])]), /missing origin/)
  const document = data.xml.replace(`<sourcefile name="${basename(spaceInfo.output)}"`, '<sourcefile name="same-shape-but-different.groovy"')
  assert.throws(() => map([{ ...data, xml: document, reportSha256: sha(document) }]), /exactly one JaCoCo source/)
})

test('refuses incomplete counters and duplicate compiled or canonical branch rows', () => {
  const nr = firstOrigin(spaceInfo, value => value === 'class P {')
  const incomplete = `<line nr="${nr}" mi="0" ci="3"/>`
  assert.throws(() => map([measurement(spaceInfo, undefined, [incomplete])]), /missing or invalid JaCoCo line counters/)
  for (const lines of [[line(nr, 1, 1), line(nr, 1, 1)], [line(0, 2, 0)], [line(nr, 9007199254740991, 1)]]) {
    assert.throws(() => map([measurement(spaceInfo, undefined, lines)]), /invalid or duplicate JaCoCo line/)
  }
  const overlap = { ...spaceInfo, origins: spaceInfo.origins.with(nr, spaceInfo.origins[nr - 1]) }
  const duplicate = measurement(overlap, undefined, [line(nr, 1, 1), line(nr + 1, 1, 1)], [2, 2])
  assert.throws(() => map([duplicate], new Map(), [overlap]), /duplicate branch origin/)
})

test('a branch on a generated brace line keeps the canonical line in alternative XML', () => {
  const nr = firstOrigin(spaceInfo, value => value.trim() === '}')
  const { path, line: original } = spaceInfo.origins[nr - 1]
  const branches = map([measurement(spaceInfo, undefined, [line(nr, 2, 0)], [2, 0])])
  assert.match(genericXml(new Map(), branches), new RegExp(`<file path="${path}">\\s*<lineToCover lineNumber="${original}" covered="false" branchesToCover="2" coveredBranches="0"/>`))
})
