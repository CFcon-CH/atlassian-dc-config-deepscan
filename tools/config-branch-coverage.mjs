// Parallel branch measurement for generated endpoints. Not used by the line-only Sonar import.
import { createHash } from 'node:crypto'
import { basename } from 'node:path'

import { CUTS, CoverageError, blockRange, cutText } from './config-coverage.mjs'

const digest = input => createHash('sha256').update(input).digest('hex')
const onlyLine = /^ nr="(\d+)" mi="\d+" ci="(\d+)" mb="(\d+)" cb="(\d+)"\/$/
const zero = [0, 0]
const equalSlots = ([m, c], [otherM, otherC]) => m === otherM && c === otherC
const hasSlots = ([missed, covered]) => missed > 0 || covered > 0
const lineSlots = ({ total, covered }) => [total - covered, covered]

function addSlots([m, c], [missed, covered]) {
  const sum = [m + missed, c + covered]
  if (!sum.every(Number.isSafeInteger)) throw new CoverageError('JaCoCo BRANCH counter overflow')
  return sum
}

function branchCounter(body, context) {
  const counters = [...body.matchAll(/<counter\b([^<>]*\btype="BRANCH"[^<>]*)>/g)]
  if (counters.length === 0) return zero // JaCoCo omits zero counters.
  const parsed = /^ type="BRANCH" missed="(\d+)" covered="(\d+)"\/$/.exec(counters[0][1])
  const slots = parsed?.slice(1).map(Number)
  if (counters.length !== 1 || !slots?.every(Number.isSafeInteger)) {
    throw new CoverageError(`${context}: invalid or duplicate BRANCH counter`)
  }
  return slots
}

function classCounter(body, context) {
  const methods = /<method name="([^"]+)" desc="([^"]+)"(?: line="([1-9]\d*)")?(?:>([\s\S]*?)<\/method>|\/>)/g
  let methodSlots = zero
  const methodsBySignature = new Map()
  const classBody = body.replace(methods, (_, name, descriptor, firstLine, counters = '') => {
    const signature = `${name}${descriptor}`
    const method = `${context}.${signature}`
    if (methodsBySignature.has(signature)) throw new CoverageError(`${method}: duplicate JaCoCo method`)
    const slots = branchCounter(counters, method)
    if (hasSlots(slots) && !firstLine) {
      throw new CoverageError(`${method}: BRANCH evidence has no source line (missing LineNumberTable evidence)`)
    }
    methodsBySignature.set(signature, slots)
    methodSlots = addSlots(methodSlots, slots)
    return ''
  })
  if (/<\/?method\b/.test(classBody)) throw new CoverageError(`${context}: malformed JaCoCo method`)
  const raw = branchCounter(classBody, context)
  if (methodsBySignature.size && !equalSlots(raw, methodSlots)) {
    throw new CoverageError(`${context}: method BRANCH sum (${methodSlots}) disagrees with class (${raw})`)
  }
  return { raw, methodsBySignature }
}

function parseSource(output, xml, packageName = '') {
  const packages = [...xml.matchAll(/<package name="([^"]*)">([\s\S]*?)<\/package>/g)]
    .filter(match => match[1] === packageName)
  const packageBody = packages[0]?.[2] ?? ''
  const filename = basename(output)
  const sources = [...packageBody.matchAll(/<sourcefile name="([^"]+)"(?:>([\s\S]*?)<\/sourcefile>|\/>)/g)]
    .filter(source => source[1] === filename)
  if (packages.length !== 1 || sources.length !== 1) {
    throw new CoverageError(`${output}: expected exactly one JaCoCo source in ${packageName || 'the default package'}`)
  }
  const classes = new Map()
  const remainder = packageBody.replace(/<class name="([^"]+)"(?: sourcefilename="([^"]+)")?(?:>([\s\S]*?)<\/class>|\/>)/g,
    (_, name, source, body = '') => {
      if (source && source !== filename) return ''
      const evidence = classCounter(body, `${output}: ${name}`)
      if (!source) {
        if (hasSlots(evidence.raw)) throw new CoverageError(`${output}: ${name} has BRANCH counters without SourceFile`)
      } else {
        if (classes.has(name)) throw new CoverageError(`${output}: duplicate JaCoCo class ${name}`)
        classes.set(name, evidence)
      }
      return ''
    })
  if (!classes.size || /<\/?class\b/.test(remainder)) {
    throw new CoverageError(`${output}: missing or malformed JaCoCo class evidence`)
  }
  const lines = new Map()
  for (const [, attributes] of (sources[0][2] ?? '').matchAll(/<line\b([^<>]*)>/g)) {
    const parsed = onlyLine.exec(attributes)
    if (!parsed) throw new CoverageError(`${output}: missing or invalid JaCoCo line counters: ${attributes}`)
    const [nr, instructions, missed, covered] = parsed.slice(1).map(Number)
    const total = missed + covered
    if (nr < 1 || ![nr, instructions, total].every(Number.isSafeInteger) || lines.has(nr)) {
      throw new CoverageError(`${output}: invalid or duplicate JaCoCo line ${nr}`)
    }
    lines.set(nr, { total, covered, executed: instructions > 0 })
  }
  return { classes, lines }
}

function reconcile(output, context, raw, lines) {
  const bound = Array.from(lines.values(), lineSlots).reduce((sum, slots) => addSlots(sum, slots), zero)
  // XML has no jump offsets or LineNumberTable entries. A deficit alone is not
  // an inventory of lineless branches; this mapper admits only zero residual.
  if (!equalSlots(raw, bound)) {
    throw new CoverageError(`${output}: BRANCH mismatch for ${context}: raw (${raw}) vs line (${bound}) (missed, covered)`)
  }
}

function verifyClassReports(output, classReports, branching, lines) {
  if (!Array.isArray(classReports)) throw new CoverageError(`${output}: class-scoped BRANCH reports required`)
  const seen = new Set()
  const grouped = new Map()
  for (const { xml, reportSha256 } of classReports) {
    if (digest(xml) !== reportSha256) throw new CoverageError(`${output}: class-scoped report hash mismatch`)
    const scoped = parseSource(output, xml)
    const [[name, evidence]] = scoped.classes
    const combined = branching.get(name)
    if (scoped.classes.size !== 1 || !combined || seen.has(name) || !equalSlots(combined.raw, evidence.raw)) {
      throw new CoverageError(`${output}: inconsistent class-scoped BRANCH report for ${name}`)
    }
    for (const [signature, slots] of combined.methodsBySignature) {
      const scopedSlots = evidence.methodsBySignature.get(signature)
      if (!scopedSlots || !equalSlots(slots, scopedSlots)) {
        throw new CoverageError(`${output}: inconsistent class-scoped method BRANCH report for ${name}.${signature}`)
      }
    }
    seen.add(name)
    reconcile(output, name, evidence.raw, scoped.lines)
    for (const [nr, line] of scoped.lines) {
      grouped.set(nr, addSlots(grouped.get(nr) ?? zero, lineSlots(line)))
    }
  }
  if (seen.size !== branching.size) throw new CoverageError(`${output}: missing class-scoped BRANCH reports`)
  // Check missing lines before comparing totals, which can also flag the extra
  // or altered row where the missing slots ended up.
  for (const [nr, line] of lines) {
    if (line.total && !grouped.has(nr)) throw new CoverageError(`${output}:${nr}: missing class-scoped BRANCH line`)
  }
  for (const [nr, slots] of grouped) {
    if (!equalSlots(slots, lineSlots(lines.get(nr) ?? { total: 0, covered: 0 }))) {
      throw new CoverageError(`${output}:${nr}: class-scoped BRANCH lines disagree with combined report`)
    }
  }
}

function canonicalLines({ output, xml, classReports }) {
  const { classes, lines } = parseSource(output, xml)
  const branching = new Map([...classes].filter(([, { raw }]) => hasSlots(raw)))
  const raw = Array.from(branching.values(), evidence => evidence.raw).reduce((sum, slots) => addSlots(sum, slots), zero)
  reconcile(output, [...classes.keys()].join(', '), raw, lines)
  // Sourcefile rows are aggregated: equality is sufficient only when a single
  // class can contribute. With multiple contributors require isolated reports.
  if (branching.size > 1) verifyClassReports(output, classReports, branching, lines)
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

// Per-line totals do not identify outcomes: two 1/2 reports may have
// exercised either the same outcome or complementary ones.
export function mergeBranchOutcomes(context, scopes) {
  const [first, ...others] = scopes
  const merged = new Map(first)
  for (const scope of others) {
    if (scope.size !== merged.size || [...scope.keys()].some(id => !merged.has(id))) {
      throw new CoverageError(`${context}: branch identity differs between compiled scopes`)
    }
    for (const [id, hit] of scope) if (hit) merged.set(id, true)
  }
  return { total: merged.size, covered: [...merged.values()].filter(Boolean).length }
}

function outcomeRow(scope, report, { owner, method, shape, instruction, line, hits }) {
  if (!report.classes.has(owner) || typeof method !== 'string' || !/^[a-f0-9]{64}$/.test(shape) ||
      !Number.isSafeInteger(instruction) || instruction < 0 || !Number.isSafeInteger(line) || line < 1 ||
      !Array.isArray(hits) || hits.length < 2 || hits.some(hit => typeof hit !== 'boolean')) {
    throw new CoverageError(`${scope}: malformed branch outcome or unknown owner ${owner}`)
  }
  const covered = hits.filter(Boolean).length
  report.classSlots.set(owner, addSlots(report.classSlots.get(owner) ?? zero, [hits.length - covered, covered]))
  const perLine = report.outcomes.get(line) ?? new Map()
  const classIdentity = owner.replace(/^structuredoctor\//, '').replace(/_closure\d+/g, '_closure')
  for (const [slot, hit] of hits.entries()) {
    const identity = JSON.stringify([classIdentity, method, shape, instruction, slot])
    if (perLine.has(identity)) throw new CoverageError(`${scope}:${line}: duplicate branch identity`)
    perLine.set(identity, hit)
  }
  report.outcomes.set(line, perLine)
}

function validateOutcomes({ output, pkg = '', outcomes, xml }) {
  const report = { ...parseSource(output, xml, pkg), classSlots: new Map(), outcomes: new Map() }
  for (const row of outcomes) {
    if (row.source !== basename(output)) continue
    if (row.owner?.slice(0, row.owner.lastIndexOf('/') + 1) !== (pkg ? `${pkg}/` : '')) continue
    outcomeRow(output, report, row)
  }
  for (const [owner, { raw }] of report.classes) {
    if (!equalSlots(raw, report.classSlots.get(owner) ?? zero)) {
      throw new CoverageError(`${output}: class ${owner} branch slots disagree with JaCoCo`)
    }
  }
  for (const nr of new Set([...report.lines.keys(), ...report.outcomes.keys()])) {
    const slots = report.outcomes.get(nr) ?? new Map()
    const covered = [...slots.values()].filter(Boolean).length
    const row = report.lines.get(nr)
    if (row?.total !== slots.size || row.covered !== covered) {
      throw new CoverageError(`${output}:${nr}: line branch slots disagree with JaCoCo`)
    }
  }
  return report
}

// Keep hits from every equivalent scope. Reconcile raw outcomes before clipping.
export function mapProjectBranches(built, measurements, readSuite) {
  const files = new Map()
  const seen = new Set()
  const candidates = new Map()
  for (const reference of measurements) {
    const { output, mode, sourceSha256, reportSha256, xml } = reference
    const build = built.find(candidate => candidate.output === output)
    if (!build) throw new CoverageError(`${output}: no matching compiled output`)
    const key = `${mode}:${output}`
    if (seen.has(key)) throw new CoverageError(`${output}: duplicate ${mode} reference`)
    seen.add(key)
    const { source, start, end } = rangeFor(build, reference, readSuite)
    if (digest(source) !== sourceSha256 || digest(xml) !== reportSha256) {
      throw new CoverageError(`${output}: source or report hash mismatch`)
    }
    candidates.set(key, { start, end, build })
    const { outcomes, lines } = validateOutcomes(reference)
    for (const [nr, slots] of outcomes) {
      if (nr < start || nr > end) continue
      const origin = build.origins[nr - 1]
      if (!origin) throw new CoverageError(`${output}:${nr}: missing origin for branch outcomes`)
      const file = files.get(origin.path) ?? new Map()
      const evidence = file.get(origin.line) ?? { collected: [], scopes: new Set(), executed: false }
      if (evidence.scopes.has(key)) throw new CoverageError(`${output}:${nr}: duplicate canonical origin`)
      evidence.scopes.add(key)
      evidence.collected.push(slots)
      evidence.executed ||= lines.get(nr).executed
      file.set(origin.line, evidence)
      files.set(origin.path, file)
    }
  }
  for (const [origin, scopes] of buildCoverageOwners(candidates)) {
    const boundary = origin.lastIndexOf(':')
    const evidence = files.get(origin.slice(0, boundary))?.get(Number(origin.slice(boundary + 1)))
    if (evidence && evidence.scopes.size !== scopes.size) {
      const missing = [...scopes].filter(scope => !evidence.scopes.has(scope))
      throw new CoverageError(`${origin}: missing branch identity in ${missing.join(', ')}`)
    }
  }
  return new Map([...files].map(([path, file]) => [path, new Map([...file].map(([nr, evidence]) => [nr, {
    ...mergeBranchOutcomes(sourceKey(path, nr), evidence.collected), executed: evidence.executed,
  }]))]))
}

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
