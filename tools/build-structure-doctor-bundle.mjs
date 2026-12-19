import { createHash, randomUUID } from 'node:crypto'
import {
  existsSync,
  mkdirSync,
  readFileSync,
  readdirSync,
  renameSync,
  rmSync,
  statSync,
  writeFileSync,
} from 'node:fs'
import { basename, dirname, isAbsolute, join, relative, resolve, sep } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'

export const repoRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..')

export function parseArgs(argv) {
  let check = false
  let output = null
  for (let index = 0; index < argv.length; index += 1) {
    const arg = argv[index]
    if (arg === '--check') {
      if (check) throw new Error('Duplicate --check')
      check = true
    } else if (arg === '--output') {
      if (output !== null) throw new Error('Duplicate --output')
      if (index + 1 >= argv.length) throw new Error('Missing value for --output')
      output = argv[index += 1]
    } else {
      throw new Error(`Unknown argument: ${arg}`)
    }
  }
  return { check, output }
}

// Locale-independent UTF-16 code unit order, the same order as Array#sort()
// without a comparator, stated explicitly so the bundle is reproducible.
function byCodeUnit(left, right) {
  return Number(left > right) - Number(left < right)
}

export function discoverSources(root) {
  const controllerPath = join(root, 'jira', 'structureIssueDoctor.groovy')
  const moduleDir = join(root, 'jira', 'structuredoctor')
  const modulePaths = readdirSync(moduleDir, { withFileTypes: true })
    .filter(entry => entry.isFile() && entry.name.endsWith('.groovy'))
    .map(entry => join(moduleDir, entry.name))
    .sort((left, right) => byCodeUnit(basename(left), basename(right)))

  if (!statSync(controllerPath).isFile()) throw new Error('Controller is not a regular file')
  if (modulePaths.length !== 38) {
    throw new Error(`Expected 38 Structure Doctor modules, found ${modulePaths.length}`)
  }
  return { controllerPath, modulePaths }
}

function repoPath(root, file) {
  return relative(root, file).split(sep).join('/')
}

export function parseGroovySource(root, file, isController) {
  const relativePath = repoPath(root, file)
  const normalized = readFileSync(file, 'utf8').replace(/\r\n?/g, '\n')
  if (!normalized.trim()) throw new Error(`Blank input: ${relativePath}`)

  const lines = normalized.split('\n')
  const packages = lines.filter(line => /^\s*package\s+/.test(line))
  if (isController) {
    if (packages.length !== 0) throw new Error(`Controller declares a package: ${relativePath}`)
  } else if (packages.length !== 1 || packages[0].trim() !== 'package structuredoctor') {
    throw new Error(`Expected exactly package structuredoctor: ${relativePath}`)
  }

  const imports = lines
    .filter(line => /^\s*import\s+/.test(line))
    .map(line => line.trim())
  const bodyLines = lines.map((text, index) => ({ text, line: index + 1 }))
    .filter(({ text }) => !/^\s*(?:package|import)\s+/.test(text))
  while (bodyLines.length && !bodyLines[0].text.trim()) bodyLines.shift()
  while (bodyLines.length && !bodyLines.at(-1).text.trim()) bodyLines.pop()
  // No package or import line can remain: bodyLines drops every line that
  // starts with one, so the bundle never carries a declaration twice.
  const body = bodyLines.map(({ text }) => text).join('\n')
  if (!body) throw new Error(`Empty body: ${relativePath}`)
  return { relativePath, normalized, imports: [...new Set(imports)], body, bodyLines }
}

function fingerprint(sources) {
  const hash = createHash('sha256')
  for (const source of sources) {
    hash.update(source.relativePath)
    hash.update('\0')
    hash.update(source.normalized)
    hash.update('\0')
  }
  return hash.digest('hex')
}

function bundleSections(controller, modules) {
  const manifestOrder = [controller, ...modules]
  const bodyOrder = [...modules, controller]
  const imports = [...new Set(manifestOrder.flatMap(source => source.imports))]
    .map(line => line.startsWith('import static structuredoctor.')
      ? line.replace('import static structuredoctor.', 'import static ')
      : line)
    .filter(line => !line.startsWith('import structuredoctor.'))
    .sort(byCodeUnit)
  const header = [
    '/*',
    ' * GENERATED FILE - DO NOT EDIT.',
    ' * Source: tools/build-structure-doctor-bundle.mjs',
    ...manifestOrder.map(source => ` * INPUT ${source.relativePath}`),
    ` * INPUT_SHA256 ${fingerprint(manifestOrder)}`,
    ' */',
  ].join('\n')
  const bodies = bodyOrder.map(source => ({ text: `// SOURCE: ${source.relativePath}\n${source.body}`, source }))
  return [{ text: header }, { text: imports.join('\n') }, ...bodies].filter(({ text }) => text.length > 0)
}

function renderSections(sections) {
  return sections.map(({ text }) => text).join('\n\n') + '\n'
}

export function renderBundle(controller, modules) {
  return renderSections(bundleSections(controller, modules))
}

export const STRUCTURE_DOCTOR_OUTPUT = 'dist/structuredoctor/structureIssueDoctor.groovy'

export function buildDoctorCoverageOrigins(root) {
  const { controllerPath, modulePaths } = discoverSources(root)
  const controller = parseGroovySource(root, controllerPath, true)
  const modules = modulePaths.map(file => parseGroovySource(root, file, false))
  const sections = bundleSections(controller, modules)
  // The generated SOURCE marker and separator have no maintained source line.
  const origins = sections.flatMap(({ text: section, source }) => source
    ? [null, ...source.bodyLines.map(({ line }) => ({ path: source.relativePath, line })), null]
    : Array.from({ length: section.split('\n').length + 1 }, () => null))
  return { output: STRUCTURE_DOCTOR_OUTPUT, text: renderSections(sections), origins }
}

/* The committed artifact under root by default; a relative --output is taken
 * from cwd. */
export function resolveOutput(root, cwd, value) {
  if (!value) return join(root, STRUCTURE_DOCTOR_OUTPUT)
  return isAbsolute(value) ? value : resolve(cwd, value)
}

function writeAtomically(target, bytes) {
  mkdirSync(dirname(target), { recursive: true })
  const temporary = join(dirname(target), `.${basename(target)}.${process.pid}.${randomUUID()}.tmp`)
  try {
    writeFileSync(temporary, bytes, { flag: 'wx' })
    renameSync(temporary, target)
  } finally {
    if (existsSync(temporary)) rmSync(temporary)
  }
}

/* Bundles the Structure Doctor sources under root, or with --check verifies
 * that the artifact is current without touching it. */
export function run(argv, root, cwd, log = message => process.stdout.write(`${message}\n`)) {
  const args = parseArgs(argv)
  const { controllerPath, modulePaths } = discoverSources(root)
  const controller = parseGroovySource(root, controllerPath, true)
  const modules = modulePaths.map(file => parseGroovySource(root, file, false))
  const bytes = Buffer.from(renderBundle(controller, modules), 'utf8')
  const output = resolveOutput(root, cwd, args.output)

  if (args.check) {
    let current = null
    try {
      current = readFileSync(output)
    } catch {}
    if (!current || !current.equals(bytes)) throw new Error(`Bundle is stale: ${output}`)
    log(`CURRENT ${output}`)
    return
  }

  writeAtomically(output, bytes)
  log(`WROTE ${output}`)
}

export function main(argv, root, cwd, log, error = message => process.stderr.write(`${message}\n`)) {
  try {
    run(argv, root, cwd, log)
    return 0
  } catch (problem) {
    error(`structure-doctor bundle failed: ${problem.message}`)
    return 1
  }
}

if (import.meta.url === pathToFileURL(process.argv[1]).href) {
  process.exitCode = main(process.argv.slice(2), repoRoot, process.cwd())
}
