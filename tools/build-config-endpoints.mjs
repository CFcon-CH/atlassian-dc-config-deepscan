// Builds the shipped configuration endpoints out of their templates and the
// shared sources under shared/configscan.
//
// Each endpoint has to stay ONE self-contained file, because an administrator
// pastes it into a ScriptRunner script root on its own. Until this generator
// existed that meant the code both endpoints need was kept twice, by hand, and
// only tools/shared-renderer-drift.py stood between the two copies and drift.
// Now that code is kept once, under shared/configscan, and this generator inlines
// it wherever a template asks for it:
//
//   // @include shared/configscan/Http.groovy
//       Inlines the top-level classes of that file. Only outside any class.
//
//   // @include-members shared/configscan/Render.members.groovy
//       Inlines the members of the one class that file declares, into the class
//       of the same name the directive sits in.
//
// Every shared file opens with a block comment that explains it and is NOT
// inlined; everything after it is. The output lands under dist/, carries a
// GENERATED header and is what gets deployed. `--check` fails when an output is
// not byte-identical to what the sources produce, which is what keeps a hand
// edit of dist/ from surviving review.
//
// The build also returns, for every output line, the source file and line it
// came from. tools/config-coverage.mjs uses that to report coverage measured on
// the generated file against the file a human actually maintains.
import { existsSync, mkdirSync, readFileSync, readdirSync, writeFileSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'

export const ENDPOINTS = [
  { template: 'jira/jiraDCprojectConfig.groovy', output: 'dist/jira/jiraDCprojectConfig.groovy' },
  { template: 'confluence/confluenceDCspaceConfig.groovy', output: 'dist/confluence/confluenceDCspaceConfig.groovy' },
  { template: 'confluence/confluenceDCspaceInfo.groovy', output: 'dist/confluence/confluenceDCspaceInfo.groovy' },
  {
    template: 'confluence/tools/spaceConfigReachabilityProbe.groovy',
    output: 'dist/confluence/tools/spaceConfigReachabilityProbe.groovy',
  },
]
export const SHARED_DIR = 'shared/configscan'

const DIRECTIVE = /^([ \t]*)\/\/ @include(-members)? (\S+)$/
const SHARED_PATH = /^shared\/configscan\/[A-Za-z0-9_.-]+\.groovy$/
const CLASS_OPEN = /^class (\w+)\b/
const CLASS_LINE = /^class (\w+) \{$/

export class BuildError extends Error {}

function fail(message) {
  throw new BuildError(message)
}

export function readText(root, path) {
  return readFileSync(join(root, path), 'utf8').replace(/\r\n?/g, '\n')
}

function trimBlank(entries) {
  let first = 0
  let last = entries.length
  while (first < last && !entries[first].text.trim()) first += 1
  while (last > first && !entries[last - 1].text.trim()) last -= 1
  return entries.slice(first, last)
}

/* A shared file: its explanatory header, then what gets inlined. With
 * `members`, what gets inlined is the body of the single class it declares. */
export function parseShared(path, text, members) {
  const lines = text.split('\n')
  const opening = lines.findIndex(line => line.trim())
  if (opening < 0 || !lines[opening].startsWith('/*')) fail(`${path}: a shared file opens with its block comment`)
  const closing = lines.findIndex((line, index) => index >= opening && line.includes('*/'))
  if (closing < 0) fail(`${path}: the opening block comment is never closed`)
  let body = trimBlank(lines.slice(closing + 1).map((line, index) => ({ text: line, line: closing + index + 2 })))
  if (!body.length) fail(`${path}: nothing to inline`)
  if (body.some(entry => DIRECTIVE.test(entry.text))) fail(`${path}: a shared file may not include another`)
  if (!members) return { path, className: null, body }
  const header = CLASS_LINE.exec(body[0].text)
  if (!header || body.length < 3 || body.at(-1).text !== '}') {
    fail(`${path}: a members file declares exactly one class, opened on its first line and closed on its last`)
  }
  body = trimBlank(body.slice(1, -1))
  if (body.some(entry => /^\S/.test(entry.text))) fail(`${path}: a member line is not indented, so it is not inside the class`)
  return { path, className: header[1], body }
}

/* One endpoint: the template with every directive replaced. `origins[i]` names
 * the file and line output line i + 1 came from; null for the generated header. */
export function buildEndpoint(root, endpoint, read = readText) {
  const lines = read(root, endpoint.template).split('\n')
  if (lines.at(-1) === '') lines.pop()
  const out = []
  const inputs = []
  let current = null
  lines.forEach((text, index) => {
    const directive = DIRECTIVE.exec(text)
    if (!directive) {
      if (CLASS_OPEN.test(text)) current = CLASS_OPEN.exec(text)[1]
      else if (text === '}') current = null
      out.push({ text, path: endpoint.template, line: index + 1 })
      return
    }
    const [, indent, members, path] = directive
    const where = `${endpoint.template}:${index + 1}`
    if (!SHARED_PATH.test(path)) fail(`${where}: ${path} is not a file under ${SHARED_DIR}`)
    const shared = parseShared(path, read(root, path), Boolean(members))
    if (members && shared.className !== current) {
      fail(`${where}: ${path} holds members of ${shared.className}, but the directive sits in ${current ?? 'no class'}`)
    }
    if (!members && (current !== null || indent)) fail(`${where}: classes are only included outside a class`)
    inputs.push(path)
    for (const entry of shared.body) out.push({ text: entry.text, path, line: entry.line })
  })
  const header = [
    '/*',
    ' * GENERATED FILE - DO NOT EDIT.',
    ' * Source: tools/build-config-endpoints.mjs',
    ` * TEMPLATE ${endpoint.template}`,
    ...[...new Set(inputs)].map(path => ` * INPUT ${path}`),
    ' * Deploy THIS file. The template above is not complete on its own.',
    ' */',
  ]
  const all = [...header.map(text => ({ text, path: null, line: null })), ...out]
  return {
    output: endpoint.output,
    text: `${all.map(entry => entry.text).join('\n')}\n`,
    origins: all.map(entry => (entry.path ? { path: entry.path, line: entry.line } : null)),
    inputs: [...new Set(inputs)],
  }
}

export function buildAll(root, endpoints = ENDPOINTS, read = readText, list = listShared) {
  const built = endpoints.map(endpoint => buildEndpoint(root, endpoint, read))
  const used = new Set(built.flatMap(result => result.inputs))
  const unused = list(root).filter(path => !used.has(path))
  if (unused.length) fail(`not included by any template: ${unused.join(', ')}`)
  return built
}

export function listShared(root) {
  return readdirSync(join(root, SHARED_DIR))
    .filter(name => name.endsWith('.groovy'))
    .map(name => `${SHARED_DIR}/${name}`)
    .sort((left, right) => (left < right ? -1 : Number(left > right)))
}

export function run(argv, root, log = message => process.stdout.write(`${message}\n`), endpoints = ENDPOINTS) {
  if (argv.length > 1 || argv.some(arg => arg !== '--check')) {
    fail(`usage: build-config-endpoints.mjs [--check], got ${argv.join(' ')}`)
  }
  const check = argv.length === 1
  const stale = []
  for (const result of buildAll(root, endpoints)) {
    const target = join(root, result.output)
    if (!check) {
      mkdirSync(dirname(target), { recursive: true })
      writeFileSync(target, result.text)
      log(`WROTE ${result.output}`)
    } else if (!existsSync(target) || readFileSync(target, 'utf8') !== result.text) {
      stale.push(result.output)
    } else {
      log(`CURRENT ${result.output}`)
    }
  }
  if (stale.length) fail(`stale, run node tools/build-config-endpoints.mjs: ${stale.join(', ')}`)
}

export function main(argv, root, log, error = message => process.stderr.write(`${message}\n`), endpoints = ENDPOINTS) {
  try {
    run(argv, root, log, endpoints)
    return 0
  } catch (problem) {
    if (!(problem instanceof BuildError)) throw problem
    error(`config endpoint build failed: ${problem.message}`)
    return 1
  }
}

export const repoRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..')

if (import.meta.url === pathToFileURL(process.argv[1]).href) {
  process.exitCode = main(process.argv.slice(2), repoRoot)
}
