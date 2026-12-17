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
//   report <out.xml> <input>...
//       Writes SonarQube generic test coverage. An input is a JaCoCo XML report,
//       or <endpoint>=<file> with the statement lines
//       tools/executable-lines.groovy printed for a generated endpoint.
//
// What counts as a line to cover, so the number cannot flatter:
// - In the product-free block of an endpoint, every line JaCoCo reports.
// - Everywhere else in an endpoint - the product half the offline suites
//   cannot compile - every statement line, reported as not covered.
// - A line that two endpoints share (shared/configscan) is covered when the run
//   of either endpoint covered it.
// - Only line coverage is reported. JaCoCo counts the branches of the bytecode
//   Groovy emits, most of which are the compiler's own call-site and
//   null-safety guards and have no counterpart in the source.
// - Test code and classes that exist only at test time are never reported.
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { basename, dirname, join } from 'node:path'
import { pathToFileURL } from 'node:url'

import { BuildError, ENDPOINTS, buildAll, repoRoot } from './build-config-endpoints.mjs'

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
]

/* Where a package's classes live, for sources that are not generated. A
 * script without a package is found by its file name. */
export const PACKAGE_DIRS = { structuredoctor: 'jira/structuredoctor' }
export const SCRIPT_PATHS = { 'executable-lines.groovy': 'tools/executable-lines.groovy' }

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

/* JaCoCo XML: per package and source file, which lines ran. */
export function parseJacoco(xml) {
  const files = []
  for (const pkg of xml.matchAll(/<package name="([^"]*)">([\s\S]*?)<\/package>/g)) {
    for (const source of pkg[2].matchAll(/<sourcefile name="([^"]+)">([\s\S]*?)<\/sourcefile>/g)) {
      const lines = [...source[2].matchAll(/<line nr="(\d+)" mi="\d+" ci="(\d+)"/g)]
        .map(line => ({ nr: Number(line[1]), covered: Number(line[2]) > 0 }))
      files.push({ pkg: pkg[1], name: source[1], lines })
    }
  }
  return files
}

function record(sources, origin, covered) {
  const lines = sources.get(origin.path) ?? new Map()
  sources.set(origin.path, lines)
  lines.set(origin.line, lines.get(origin.line) === true || covered)
}

/* Coverage per maintained source file: path -> (line -> covered). */
export function merge(root, built, reports, statementLines = {}, read = path => readFileSync(join(root, path), 'utf8')) {
  const sources = new Map()
  const blocks = new Map()
  for (const result of built) {
    const cut = CUTS.find(candidate => candidate.output === result.output)
    blocks.set(result.output, cut ? blockRange(linesOf(result.text), cut) : null)
  }
  const inBlock = (output, nr) => {
    const block = blocks.get(output)
    return block !== null && nr >= block.start && nr <= block.end
  }
  for (const file of reports) {
    const generated = built.find(result => basename(result.output) === file.name)
    for (const line of file.lines) {
      let origin
      if (generated) {
        origin = inBlock(generated.output, line.nr) ? generated.origins[line.nr - 1] : null
      } else {
        const dir = PACKAGE_DIRS[file.pkg] ?? file.pkg
        const path = dir ? `${dir}/${file.name}` : SCRIPT_PATHS[file.name] ?? file.name
        origin = path.includes('/tests/') || !existsSync(join(root, path)) ? null : { path, line: line.nr }
      }
      if (origin) record(sources, origin, line.covered)
    }
  }
  for (const [output, file] of Object.entries(statementLines)) {
    const generated = built.find(result => result.output === output)
    if (!generated) fail(`${output} is not a generated endpoint`)
    for (const text of linesOf(read(file))) {
      const nr = Number(text)
      if (!text.trim() || inBlock(output, nr)) continue
      const origin = generated.origins[nr - 1]
      if (origin) record(sources, origin, false)
    }
  }
  return sources
}

const escapeXml = text => text.replace(/&/g, '&amp;').replace(/"/g, '&quot;').replace(/</g, '&lt;')
const byText = (left, right) => Number(left > right) - Number(left < right)

export function genericXml(sources) {
  const out = ['<coverage version="1">']
  for (const path of [...sources.keys()].sort(byText)) {
    out.push(`  <file path="${escapeXml(path)}">`)
    for (const [nr, covered] of [...sources.get(path).entries()].sort((left, right) => left[0] - right[0])) {
      out.push(`    <lineToCover lineNumber="${nr}" covered="${covered}"/>`)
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

export function run(argv, root, log = message => process.stdout.write(`${message}\n`)) {
  const [command, ...rest] = argv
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
    for (const input of inputs) {
      const pair = /^([^=]+)=(.+)$/.exec(input)
      if (pair) statementLines[pair[1]] = pair[2]
      else reports.push(...parseJacoco(readFileSync(input, 'utf8')))
    }
    const sources = merge(root, buildAll(root, ENDPOINTS), reports, statementLines, path => readFileSync(path, 'utf8'))
    write(out, genericXml(sources))
    const result = summary(sources)
    for (const file of result.files) log(`${file.covered}/${file.total} ${file.path}`)
    log(`COVERAGE ${result.covered}/${result.total} lines in ${result.files.length} files -> ${out}`)
    return
  }
  fail('usage: config-coverage.mjs cut <endpoint> <out> | report <out.xml> <jacoco.xml | endpoint=lines.txt>...')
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
