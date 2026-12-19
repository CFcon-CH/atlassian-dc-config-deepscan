import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { basename, join } from 'node:path'
import { test } from 'node:test'

import { buildAll, repoRoot } from '../build-config-endpoints.mjs'
import { CUTS, blockRange, cutText, genericXml } from '../config-coverage.mjs'
import { mapGeneratedBranches } from '../config-branch-coverage.mjs'

const builds = buildAll(repoRoot)
const [jira, confluence, spaceInfo] = builds
const text = path => readFileSync(join(repoRoot, path), 'utf8')
const sha = value => createHash('sha256').update(value).digest('hex')
const line = (nr, missed, hit, instructions = hit) =>
  `<line nr="${nr}" mi="1" ci="${instructions}" mb="${missed}" cb="${hit}"/>`

function measurement(build, cut, lines) {
  const mode = cut ? 'cut' : 'whole'
  const source = cut ? cutText(build.text, cut, text(cut.suite)) : build.text
  const xml = `<report name="reference"><package name=""><sourcefile name="${basename(build.output)}">${lines.join('')}</sourcefile></package></report>`
  return { output: build.output, mode, sourceSha256: sha(source), reportSha256: sha(xml), xml }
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
    line(start + 1, 1, 1), line(start + 2, 0, 2), line(end + 1, 2, 0), line(end + 5000, 1, 1)])])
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
  const whole = measurement(spaceInfo, undefined, [line(1, 2, 0), line(start, 1, 1), line(end + 1, 2, 0)])
  const cutRun = measurement(spaceInfo, cut, [line(start, 0, 2), line(start + 1, 0, 2)])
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
  const a = measurement(jira, undefined, [line(nrA, 1, 1)])
  const b = measurement(confluence, undefined, [line(nrB, 1, 1)])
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

test('fails mismatched report or build provenance and missing non-generated origins', () => {
  const nr = firstOrigin(spaceInfo, value => value === 'class P {')
  const data = measurement(spaceInfo, undefined, [line(nr, 0, 2)])
  assert.throws(() => map([{ ...data, sourceSha256: 'wrong' }]), /source hash mismatch/)
  assert.throws(() => map([{ ...data, reportSha256: 'wrong' }]), /report hash mismatch/)
  assert.throws(() => map([{ ...data, output: 'other/confluenceDCspaceInfo.groovy' }]), /no matching generated output/)
  assert.throws(() => map([{ ...data, mode: 'fallback' }]), /unsupported reference mode/)
  assert.throws(() => map([data, data]), /duplicate whole report/)
  const hole = { ...spaceInfo, origins: spaceInfo.origins.with(nr - 1, null) }
  assert.throws(() => map([data], new Map(), [hole]), /missing origin/)
  assert.throws(() => map([measurement(spaceInfo, undefined, [line(spaceInfo.origins.length + 1, 2, 0)])]), /missing origin/)
  const document = data.xml.replace(basename(spaceInfo.output), 'same-shape-but-different.groovy')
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
  const report = measurement(overlap, undefined, [line(nr, 1, 1), line(nr + 1, 1, 1)])
  assert.throws(() => map([report], new Map(), [overlap]), /duplicate branch origin/)
})

test('a branch on a generated brace line keeps the canonical line in alternative XML', () => {
  const nr = firstOrigin(spaceInfo, value => value.trim() === '}')
  const { path, line: original } = spaceInfo.origins[nr - 1]
  const branches = map([measurement(spaceInfo, undefined, [line(nr, 2, 0)])])
  assert.match(genericXml(new Map(), branches), new RegExp(`<file path="${path}">\\s*<lineToCover lineNumber="${original}" covered="false" branchesToCover="2" coveredBranches="0"/>`))
})
