// Parallel branch measurement for generated endpoints. Not used by the line-only Sonar import.
import { createHash } from 'node:crypto'
import { basename } from 'node:path'

import { CUTS, CoverageError, blockRange, cutText } from './config-coverage.mjs'

const digest = input => createHash('sha256').update(input).digest('hex')
const onlyLine = /^ nr="(\d+)" mi="\d+" ci="(\d+)" mb="(\d+)" cb="(\d+)"\/$/

function canonicalLines(reference) {
  const { output, xml } = reference
  const sources = [...xml.matchAll(/<package name="">([\s\S]*?)<\/package>/g)]
    .flatMap(block => [...block[1].matchAll(/<sourcefile name="([^"]+)">([\s\S]*?)<\/sourcefile>/g)])
    .filter(source => source[1] === basename(output))
  if (sources.length !== 1) throw new CoverageError(`${output}: expected exactly one JaCoCo source in the default package`)
  const lines = new Map()
  for (const [, attributes] of sources[0][2].matchAll(/<line\b([^<>]*)>/g)) {
    const parsed = onlyLine.exec(attributes)
    if (!parsed) throw new CoverageError(`${output}: missing or invalid JaCoCo line counters: ${attributes}`)
    const [nr, instructions, missed, covered] = parsed.slice(1).map(Number)
    const total = missed + covered
    if (nr < 1 || ![nr, instructions, total].every(Number.isSafeInteger) || lines.has(nr)) {
      throw new CoverageError(`${output}: invalid or duplicate JaCoCo line ${nr}`)
    }
    lines.set(nr, { total, covered, executed: instructions > 0 })
  }
  return lines
}

function rangeFor(build, reference, readSuite) {
  if (reference.mode === 'whole') {
    return { source: build.text, start: 1, end: Infinity }
  }
  const cut = CUTS.find(candidate => candidate.output === build.output)
  if (reference.mode !== 'cut' || !cut) throw new CoverageError(`${build.output}: unsupported reference mode ${reference.mode}`)
  return {
    source: cutText(build.text, cut, readSuite(cut.suite)),
    ...blockRange(build.text.split('\n'), cut),
  }
}

function selectReferences(built, measurements, readSuite) {
  const selected = new Map()
  const seen = new Set()
  for (const reference of measurements) {
    const { output, mode, sourceSha256, reportSha256, xml } = reference
    const build = built.find(candidate => candidate.output === output)
    if (!build) throw new CoverageError(`${output}: no matching generated output`)
    const { source, start, end } = rangeFor(build, reference, readSuite)
    if (digest(source) !== sourceSha256) throw new CoverageError(`${output}: source hash mismatch for ${mode}`)
    if (digest(xml) !== reportSha256) throw new CoverageError(`${output}: report hash mismatch for ${mode}`)
    const key = `${mode}:${output}`
    if (seen.has(key)) throw new CoverageError(`${output}: duplicate ${mode} report`)
    seen.add(key)
    const lines = canonicalLines(reference)
    if (!selected.has(output) || mode === 'whole') selected.set(output, { start, end, build, lines })
  }
  return selected
}

const sourceKey = (path, line) => `${path}:${line}`

function buildCoverageOwners(selected) {
  const candidates = new Map()
  for (const [output, { start, end, build }] of selected) {
    for (let nr = start; nr <= Math.min(end, build.origins.length); nr += 1) {
      const origin = build.origins[nr - 1]
      if (!origin) continue
      const key = sourceKey(origin.path, origin.line)
      const outputs = candidates.get(key) ?? new Set()
      outputs.add(output)
      candidates.set(key, outputs)
    }
  }
  return candidates
}

function declaredOwner(path, line, candidates, owners) {
  const available = candidates.get(sourceKey(path, line))
  const owner = owners.get(path)
  if (owner) {
    if (!available.has(owner)) throw new CoverageError(`owner ${owner} does not own ${path}:${line}`)
    return owner
  }
  if (available.size === 1) return available.values().next().value
  throw new CoverageError(`no explicit branch owner for ${path}:${line}`)
}

// `measurements` holds one canonical, probe-merged report per output and mode.
// Hashes must describe the exact input compiled and exact report produced by
// the collector. Repeated shared code is never merged across reference builds.
export function mapGeneratedBranches(built, measurements, owners, readSuite) {
  const selected = selectReferences(built, measurements, readSuite)
  const candidates = buildCoverageOwners(selected)
  const results = new Map()
  const shared = []
  for (const [output, { start, end, build, lines }] of selected) {
    for (const [nr, evidence] of lines) {
      if (nr < start || nr > end || evidence.total === 0) continue
      const origin = build.origins[nr - 1]
      // The generator adds six fixed header lines plus one per shared input.
      if (nr <= 6 + build.inputs.length && origin === null) continue
      if (!origin) throw new CoverageError(`${output}:${nr}: missing origin for branch evidence`)
      const { path, line } = origin
      const owner = declaredOwner(path, line, candidates, owners)
      if (owner !== output) {
        shared.push({ path, line, owner })
        continue
      }
      const records = results.get(path) ?? new Map()
      if (records.has(line)) throw new CoverageError(`${path}:${line}: duplicate branch origin in ${output}`)
      records.set(line, evidence)
      results.set(path, records)
    }
  }
  for (const { path, line, owner } of shared) {
    if (!results.get(path)?.has(line)) throw new CoverageError(`${path}:${line}: branch owner ${owner} has no evidence`)
  }
  return results
}
