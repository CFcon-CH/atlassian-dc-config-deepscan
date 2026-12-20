// Coverage for the generated configuration endpoints, reported against the
// files a human maintains.
//
// The offline suites run the product-free block of a generated endpoint. They
// used to compile a cut that started at that block, so every line number in it
// was off by the length of everything above, and coverage measured on it could
// not be put back on the template or shared file a line came from.
//
//   cut <endpoint> <out>
//       Writes the suite input for a generated endpoint with every line of the
//       block at the line number it has in the endpoint: the imports the block
//       needs sit on the first lines (the endpoint's generated header there),
//       the lines up to the block are blank, the suite follows the block. Name
//       <out> like the endpoint, so its classes carry the endpoint's file name.
//
//   endpoints
//       Prints "<template> <generated file>" for every generated endpoint.
//
//   report <out.xml> <input>...
//       Writes SonarQube generic test coverage. An input is a JaCoCo XML report,
//       or <file>=<lines> with the executable lines tools/executable-lines.groovy
//       printed for a generated endpoint or a Groovy source.
//
// What counts as a line to cover, so the number cannot flatter:
// - Every line JaCoCo saw an instruction on, covered when one of them ran,
//   and every line tools/executable-lines.groovy names for a file: where a
//   statement or a field initialiser that runs code starts. The syntax tree is
//   what names the lines of code no suite compiles, above all the product half
//   of each endpoint; JaCoCo's lines are never dropped for it.
// - Not a line that holds nothing but syntax - closing brackets, `try {`,
//   `} else {`, `} finally {`. Groovy puts the jump after a return or the end
//   of a catch on such a line, an instruction no test can ever reach that has
//   no statement in the source.
// - Groovy gives a static initialiser that is not final, and every instance
//   initialiser, no line in the bytecode. Such an initialiser is covered when
//   its class, in the block a suite compiled, ran what shows the initialiser
//   ran (initialiserRan): the class initialiser, a constructor, or - where the
//   constructor is the one Groovy generates, which JaCoCo leaves out - a
//   method that runs on an instance. Otherwise it is not covered.
// - The product half of an endpoint, which no offline suite can compile, is
//   in that count and reported as not covered.
// - A line that two endpoints share (shared/configscan) is covered when the run
//   of either endpoint covered it.
// - The branch inventory counts attributed JaCoCo bytecode outcomes, not
//   inferred source predicates. Indy removes classic dispatch scaffolding but
//   can still emit branches for language semantics and generated guards.
// - Test code and classes that exist only at test time are never reported.
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { createHash } from 'node:crypto'
import { basename, dirname, join } from 'node:path'
import { pathToFileURL } from 'node:url'

import { BuildError, ENDPOINTS, buildAll, repoRoot } from './build-config-endpoints.mjs'
import { STRUCTURE_DOCTOR_OUTPUT, buildDoctorCoverageOrigins } from './build-structure-doctor-bundle.mjs'
import { mapProjectBranches } from './config-branch-coverage.mjs'

export const CUT_IMPORTS = [
  'import groovy.json.JsonOutput',
  'import org.codehaus.groovy.runtime.InvokerHelper',
  'import java.time.ZonedDateTime',
  'import java.time.format.DateTimeFormatter',
  'import java.util.regex.Pattern',
  'import java.util.regex.Matcher',
  'import java.lang.reflect.Method',
]

/* The product-free block of each endpoint that has an offline suite: from its
 * helper class to two lines above the banner, which is a class line or the
 * text of a banner comment. */
export const CUTS = [
  {
    output: 'dist/jira/jiraDCprojectConfig.groovy', helperClass: 'Pc',
    banner: 'END OF THE JIRA-FREE BLOCK', suite: 'jira/tests/jiraDCprojectConfig.tests.groovy',
  },
  {
    output: 'dist/confluence/confluenceDCspaceConfig.groovy', helperClass: 'Pc',
    banner: 'END OF THE CONFLUENCE-FREE BLOCK', suite: 'confluence/tests/confluenceDCspaceConfig.tests.groovy',
  },
  {
    output: 'dist/confluence/confluenceDCspaceInfo.groovy', helperClass: 'P',
    banner: 'class Sql {', suite: 'confluence/tests/confluenceDCspaceInfo.tests.groovy',
  },
  {
    output: 'confluence/userMacroDeepScan.groovy', helperClass: 'Uma',
    banner: 'END OF THE OFFLINE-TESTABLE BLOCK', suite: 'confluence/tests/userMacroDeepScan.tests.groovy',
  },
]

/* Where a package's classes live, for sources that are not generated. A
 * script without a package is found by its file name. */
export const PACKAGE_DIRS = { structuredoctor: 'jira/structuredoctor' }
export const SCRIPT_PATHS = {
  'branch-outcomes.groovy': 'tools/branch-outcomes.groovy',
  'dashboardFilterEditor.groovy': 'jira/dashboardFilterEditor.groovy',
  'config-overview-typecheck.groovy': 'tools/config-overview-typecheck.groovy',
  'executable-lines.groovy': 'tools/executable-lines.groovy',
  'parsecheck.groovy': 'tools/parsecheck.groovy',
  'scopecheck.groovy': 'tools/scopecheck.groovy',
  'structure-doctor-capability-probe.groovy': 'tools/structure-doctor-capability-probe.groovy',
  'structure-doctor-mutation-probe.groovy': 'tools/structure-doctor-mutation-probe.groovy',
  'userMacroDeepScan.groovy': 'confluence/userMacroDeepScan.groovy',
}

export class CoverageError extends Error {}

function fail(message) {
  throw new CoverageError(message)
}

const linesOf = text => text.replace(/\r\n?/g, '\n').split('\n')

export function blockRange(lines, cut) {
  const start = lines.indexOf(`class ${cut.helperClass} {`) + 1
  const marker = cut.banner.startsWith('class ') ? cut.banner : ` * ${cut.banner}`
  const end = lines.indexOf(marker) - 1
  if (start < 1 || end <= start) fail(`${cut.output}: the block from class ${cut.helperClass} to "${cut.banner}" is not there`)
  if (start <= CUT_IMPORTS.length) fail(`${cut.output}: class ${cut.helperClass} starts on line ${start}, where the imports go`)
  return { start, end }
}

export function cutText(endpointText, cut, suiteText) {
  const lines = linesOf(endpointText)
  const { start, end } = blockRange(lines, cut)
  const head = [...CUT_IMPORTS, ...new Array(start - 1 - CUT_IMPORTS.length).fill('')]
  return `${[...head, ...lines.slice(start - 1, end)].join('\n')}\n${suiteText}`
}

const ranInstructions = body => Number(/<counter type="INSTRUCTION" missed="\d+" covered="(\d+)"\/>/.exec(body)?.[1] ?? 0) > 0

/* The methods of a class that ran an instruction, <clinit> and <init>
 * included. JaCoCo leaves out what it filters, such as a constructor Groovy
 * generated. */
const ranMethods = body => [...body.matchAll(/<method name="([^"]+)"[^>]*>([\s\S]*?)<\/method>/g)]
  .filter(method => ranInstructions(method[2]))
  .map(method => method[1].replace(/&lt;/g, '<').replace(/&gt;/g, '>'))

/* JaCoCo XML: per package and source file, which lines ran and which methods
 * of the file's classes ran. */
export function parseJacoco(xml) {
  const files = []
  for (const pkg of xml.matchAll(/<package name="([^"]*)">([\s\S]*?)<\/package>/g)) {
    const classes = [...pkg[2].matchAll(/<class name="([^"]+)" sourcefilename="([^"]+)"(?:\/>|>([\s\S]*?)<\/class>)/g)]
    for (const source of pkg[2].matchAll(/<sourcefile name="([^"]+)"(?:>([\s\S]*?)<\/sourcefile>|\/>)/g)) {
      const lines = [...(source[2] ?? '').matchAll(/<line nr="(\d+)" mi="\d+" ci="(\d+)"/g)]
        .map(line => ({ nr: Number(line[1]), covered: Number(line[2]) > 0 }))
      const ran = classes.filter(cls => cls[2] === source[1]).map(cls => ({ name: cls[1], ran: ranMethods(cls[3] ?? '') }))
      files.push({ pkg: pkg[1], name: source[1], lines, classes: ran })
    }
  }
  return files
}

/* Whether a field initialiser ran, by what tools/executable-lines.groovy says
 * shows it, from the methods of its class that ran. */
export function initialiserRan(line, ran) {
  if (line.kind === 'static') return ran.has('<clinit>')
  if (line.kind === 'instance') return ran.has('<init>')
  if (line.kind === 'object') return [...ran].some(name => name !== '<clinit>' && !line.statics.includes(name))
  return false
}

function record(sources, origin, covered) {
  const lines = sources.get(origin.path) ?? new Map()
  sources.set(origin.path, lines)
  lines.set(origin.line, lines.get(origin.line) === true || covered)
}

/* A line that holds nothing but syntax: closing brackets, `try {`,
 * `} else {`, `} finally {`. */
export const syntaxOnly = text => /^(?:[)\]}][)\]};,\s]*|(?:\}\s*)?(?:try|else|finally)\s*\{)?$/.test(text.trim())

/* Full endpoint reports contribute measured lines only. Cut reports retain
 * their existing initializer fallback within the product-free block. */
function measured(root, built, reports) {
  const blocks = new Map(built.map(result => [result.output, { start: 0, end: -1 }]))
  for (const cut of CUTS) {
    blocks.set(cut.output, blockRange(linesOf(readFileSync(join(root, cut.output), 'utf8')), cut))
  }
  const runs = new Map()
  for (const file of reports) {
    const generated = built.find(result => basename(result.output) === file.name &&
      (result.output !== STRUCTURE_DOCTOR_OUTPUT || file.whole))
    const dir = PACKAGE_DIRS[file.pkg] ?? file.pkg
    const path = generated?.output ?? (dir ? `${dir}/${file.name}` : SCRIPT_PATHS[file.name] ?? file.name)
    if (!generated && (path.includes('/tests/') || !existsSync(join(root, path)))) continue
    const block = blocks.get(path) ?? { start: 1, end: Infinity }
    const run = runs.get(path) ?? { block, lines: new Map(), classes: new Map(), constants: new Map() }
    runs.set(path, run)
    for (const line of file.lines) {
      if (file.whole || (line.nr >= block.start && line.nr <= block.end)) {
        run.lines.set(line.nr, run.lines.get(line.nr) === true || line.covered)
      }
    }
    if (file.whole) {
      for (const [owner, names] of file.constants ?? []) {
        if (run.constants.has(owner)) fail(`multiple constant inventories for ${path}: ${owner}`)
        run.constants.set(owner, names)
      }
      continue
    }
    for (const cls of file.classes ?? []) {
      const ran = run.classes.get(cls.name) ?? new Set()
      run.classes.set(cls.name, new Set([...ran, ...cls.ran]))
    }
  }
  return runs
}

/* One line of tools/executable-lines.groovy: a statement, or an initialiser
 * with what shows it ran. */
function parseExecutable(text) {
  const [nr, kind, owner, statics] = text.trim().split(/\s+/)
  const field = kind === 'static' && statics?.startsWith('field=') ? statics.slice(6) : undefined
  return { nr: Number(nr), kind, owner, field, statics: statics ? statics.split(',') : [] }
}

/* Coverage per maintained source file: path -> (line -> covered). */
export function merge(root, built, reports, executableLines, read) {
  const runs = measured(root, built, reports)
  const sources = new Map()
  const texts = new Map()
  const place = (path, nr) => {
    const generated = built.find(result => result.output === path)
    return generated ? generated.origins[nr - 1] : { path, line: nr }
  }
  const sourceLine = (path, nr) => {
    if (!texts.has(path)) {
      const generated = built.find(result => result.output === path)
      texts.set(path, linesOf(generated ? generated.text : readFileSync(join(root, path), 'utf8')))
    }
    return texts.get(path)[nr - 1] ?? ''
  }
  const empty = { block: { start: 0, end: -1 }, lines: new Map(), classes: new Map(), constants: new Map() }
  for (const [path, file] of Object.entries(executableLines)) {
    const run = runs.get(path) ?? empty
    runs.delete(path)
    const named = new Set()
    for (const line of linesOf(read(file)).filter(text => text.trim()).map(parseExecutable)) {
      const origin = place(path, line.nr)
      if (!origin) continue
      if (!run.lines.has(line.nr) && run.constants.get(line.owner)?.has(line.field)) continue
      named.add(line.nr)
      const compiled = line.nr >= run.block.start && line.nr <= run.block.end
      const initialiser = compiled && run.classes.has(line.owner) && initialiserRan(line, run.classes.get(line.owner))
      record(sources, origin, run.lines.get(line.nr) === true || initialiser)
    }
    for (const [nr, covered] of run.lines) {
      const origin = named.has(nr) || syntaxOnly(sourceLine(path, nr)) ? null : place(path, nr)
      if (origin) record(sources, origin, covered)
    }
  }
  for (const [path, run] of runs) {
    for (const [nr, covered] of run.lines) {
      const origin = syntaxOnly(sourceLine(path, nr)) ? null : place(path, nr)
      if (origin) record(sources, origin, covered)
    }
  }
  return sources
}

const escapeXml = text => text.replace(/&/g, '&amp;').replace(/"/g, '&quot;').replace(/</g, '&lt;')
const byText = (left, right) => Number(left > right) - Number(left < right)

export function genericXml(sources, branches = new Map()) {
  const out = ['<coverage version="1">']
  const paths = new Set([...sources.keys(), ...branches.keys()])
  for (const path of [...paths].sort(byText)) {
    out.push(`  <file path="${escapeXml(path)}">`)
    const lines = sources.get(path) ?? new Map()
    const conditions = branches.get(path) ?? new Map()
    const numbers = new Set([...lines.keys(), ...conditions.keys()])
    for (const nr of [...numbers].sort((left, right) => left - right)) {
      const decision = conditions.get(nr)
      const covered = lines.get(nr) === true || decision?.executed === true
      const counts = decision ? ` branchesToCover="${decision.total}" coveredBranches="${decision.covered}"` : ''
      out.push(`    <lineToCover lineNumber="${nr}" covered="${covered}"${counts}/>`)
    }
    out.push('  </file>')
  }
  out.push('</coverage>')
  return `${out.join('\n')}\n`
}

export function summary(sources) {
  const files = [...sources.entries()].sort((left, right) => byText(left[0], right[0])).map(([path, lines]) => {
    const total = lines.size
    const covered = [...lines.values()].filter(Boolean).length
    return { path, total, covered }
  })
  return {
    files,
    total: files.reduce((sum, file) => sum + file.total, 0),
    covered: files.reduce((sum, file) => sum + file.covered, 0),
  }
}

function write(path, text) {
  mkdirSync(dirname(path), { recursive: true })
  writeFileSync(path, text)
}

function constantFields(text) {
  const classes = new Map()
  for (const entry of linesOf(text).filter(Boolean)) {
    const pair = /^(\S+) (\S+)$/.exec(entry)
    if (!pair) fail(`invalid ConstantValue evidence: ${entry}`)
    const [, owner, name] = pair
    const fields = classes.get(owner) ?? new Set()
    if (fields.has(name)) fail(`duplicate ConstantValue evidence: ${entry}`)
    fields.add(name)
    classes.set(owner, fields)
  }
  return classes
}

function wholeReport(endpoint, path) {
  const known = endpoint === STRUCTURE_DOCTOR_OUTPUT || ENDPOINTS.some(entry => entry.output === endpoint) ||
    CUTS.some(entry => entry.output === endpoint && SCRIPT_PATHS[basename(endpoint)] === endpoint)
  if (!known) fail(`unknown whole endpoint: ${endpoint}`)
  const files = parseJacoco(readFileSync(path, 'utf8'))
  const [file] = files
  if (files.length !== 1 || file.pkg !== '' || file.name !== basename(endpoint) || file.lines.length === 0) {
    fail(`expected only the measured source of ${endpoint} in its whole report`)
  }
  const constants = `${path}.constants`
  return { ...file, whole: true, endpoint,
    constants: existsSync(constants) ? constantFields(readFileSync(constants, 'utf8')) : new Map() }
}

function includeDoctorOrigins(root, built, reports) {
  const doctorReports = reports.filter(file => file.endpoint === STRUCTURE_DOCTOR_OUTPUT)
  if (!doctorReports.length) return
  let doctor
  try {
    doctor = buildDoctorCoverageOrigins(root)
  } catch (error) {
    fail(`cannot map Structure Doctor coverage: ${error.message}`)
  }
  for (const report of doctorReports) {
    const unmapped = report.lines.find(({ nr }) => !doctor.origins[nr - 1])
    if (unmapped) fail(`unmapped Structure Doctor coverage line: ${unmapped.nr}`)
  }
  built.push(doctor)
}

// Branch inputs carry their originating compilation scope. Do not infer it
// from a basename: generated endpoints and their templates share those names.
function branchInputs(root, built, inputs, inventory) {
  const reads = path => readFileSync(join(root, path), 'utf8')
  const digest = value => createHash('sha256').update(value).digest('hex')
  const measurements = []
  for (const { mode, output, report } of inputs) {
    const xml = readFileSync(report, 'utf8')
    const outcomes = JSON.parse(readFileSync(`${report}.branches`, 'utf8'))
    const targets = mode === 'modules' ? parseJacoco(xml).map(file => {
      if (file.pkg !== 'structuredoctor') fail(`unexpected module package: ${file.pkg}`)
      return { output: `${PACKAGE_DIRS.structuredoctor}/${file.name}`, pkg: file.pkg }
    }) : [{ output, pkg: '' }]
    for (const target of targets) {
      const source = reads(target.output)
      if (!built.some(build => build.output === target.output)) {
        built.push({ output: target.output, text: source,
          origins: linesOf(source).map((_, i) => ({ path: target.output, line: i + 1 })) })
      }
      const cut = mode === 'cut' && CUTS.find(row => row.output === target.output)
      if (mode === 'cut' && !cut) fail(`${target.output}: unknown coverage cut`)
      const compiled = cut ? cutText(source, cut, reads(cut.suite)) : source
      const recorded = cut ? readFileSync(`${report}.source`, 'utf8') : source
      measurements.push({ ...target, mode: cut ? 'cut' : 'whole', xml, outcomes,
        sourceSha256: digest(recorded), reportSha256: digest(xml) })
      if (compiled !== recorded) fail(`${target.output}: compiled cut source differs`)
    }
  }
  if (inventory !== undefined) {
    const measured = new Set(measurements.filter(ref => ref.mode === 'whole').map(ref => ref.output))
    for (const { output } of [...buildAll(root), { output: STRUCTURE_DOCTOR_OUTPUT }]) {
      if (!measured.has(output)) fail(`missing whole Groovy reference: ${output}`)
    }
    for (const { output } of CUTS) {
      if (!measurements.some(ref => ref.output === output && ref.mode === 'cut')) fail(`missing Groovy cut: ${output}`)
    }
    const declared = new Set(linesOf(inventory).filter(Boolean))
    const mapped = new Set(built.filter(build => measured.has(build.output))
      .flatMap(build => build.origins.filter(Boolean).map(origin => origin.path)))
    if (!declared.size) fail('empty Groovy source inventory')
    for (const path of declared) {
      if (!mapped.has(path) || (path.startsWith(`${PACKAGE_DIRS.structuredoctor}/`) && !measured.has(path))) {
        fail(`missing compiled Groovy scope: ${path}`)
      }
    }
    for (const path of mapped) if (!declared.has(path)) fail(`unknown compiled Groovy scope: ${path}`)
  }
  return mapProjectBranches(built, measurements, reads)
}

export function run(argv, root, log = message => process.stdout.write(`${message}\n`)) {
  const [command, ...rest] = argv
  if (command === 'endpoints' && rest.length === 0) {
    for (const endpoint of ENDPOINTS) log(`${endpoint.template} ${endpoint.output}`)
    return
  }
  if (command === 'cut' && rest.length === 2) {
    const [endpoint, out] = rest
    const cut = CUTS.find(candidate => candidate.output === endpoint)
    if (!cut) fail(`${endpoint} has no offline suite to cut for`)
    const read = path => readFileSync(join(root, path), 'utf8')
    write(out, cutText(read(cut.output), cut, read(cut.suite)))
    log(`CUT ${endpoint} -> ${out}`)
    return
  }
  if (command === 'report' && rest.length >= 2) {
    const [out, ...inputs] = rest
    const statementLines = {}
    const reports = []
    const branchReports = []
    let inventory
    for (const input of inputs) {
      const pair = /^([^=]+)=(.+)$/.exec(input)
      if (pair?.[1].startsWith('whole:')) reports.push(wholeReport(pair[1].slice(6), pair[2]))
      else if (pair?.[1].startsWith('branch:')) {
        const [, mode, output] = pair[1].split(':')
        if (!['whole', 'cut', 'modules'].includes(mode) || !output) fail(`invalid branch input: ${pair[1]}`)
        branchReports.push({ mode, output, report: pair[2] })
      } else if (pair?.[1] === 'inventory') inventory = readFileSync(pair[2], 'utf8')
      else if (pair) statementLines[pair[1]] = pair[2]
      else reports.push(...parseJacoco(readFileSync(input, 'utf8')))
    }
    const built = buildAll(root, ENDPOINTS)
    includeDoctorOrigins(root, built, reports)
    /* The runs measured the files on disk; their lines only map back through
     * the build if the build still produces exactly those files. */
    const stale = built.filter(result => readFileSync(join(root, result.output), 'utf8') !== result.text)
    if (stale.length) fail(`stale, regenerate and measure again: ${stale.map(result => result.output).join(', ')}`)
    const sources = merge(root, built, reports, statementLines, path => readFileSync(path, 'utf8'))
    const branches = branchReports.length || inventory !== undefined ? branchInputs(root, built, branchReports, inventory) : new Map()
    for (const [path, lines] of branches) {
      for (const [nr, { executed }] of lines) record(sources, { path, line: nr }, executed)
    }
    write(out, genericXml(sources, branches))
    const result = summary(sources)
    for (const file of result.files) log(`${file.covered}/${file.total} ${file.path}`)
    log(`COVERAGE ${result.covered}/${result.total} lines in ${result.files.length} files -> ${out}`)
    const decisions = [...branches.values()].flatMap(lines => [...lines.values()])
    const total = decisions.reduce((count, row) => count + row.total, 0)
    const hit = decisions.reduce((count, row) => count + row.covered, 0)
    if (decisions.length) log(`GROOVY CONDITIONS ${hit}/${total} across ${decisions.length} lines`)
    return
  }
  fail('usage: config-coverage.mjs endpoints | cut <endpoint> <out> | report <out.xml> <jacoco.xml | file=lines.txt | whole:endpoint=jacoco.xml>...')
}

export function main(argv, root, log, error = message => process.stderr.write(`${message}\n`)) {
  try {
    run(argv, root, log)
    return 0
  } catch (problem) {
    if (!(problem instanceof CoverageError) && !(problem instanceof BuildError)) throw problem
    error(`config coverage failed: ${problem.message}`)
    return 1
  }
}

if (import.meta.url === pathToFileURL(process.argv[1]).href) {
  process.exitCode = main(process.argv.slice(2), repoRoot)
}
