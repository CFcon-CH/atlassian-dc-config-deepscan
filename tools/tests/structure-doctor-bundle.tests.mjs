import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { basename, join, relative, resolve, sep } from 'node:path'
import { fileURLToPath } from 'node:url'
import test from 'node:test'

import { main, parseArgs, run } from '../build-structure-doctor-bundle.mjs'

const repoRoot = resolve(fileURLToPath(new URL('../..', import.meta.url)))
const generator = join(repoRoot, 'tools', 'build-structure-doctor-bundle.mjs')
const controller = join(repoRoot, 'jira', 'structureIssueDoctor.groovy')
const moduleDir = join(repoRoot, 'jira', 'structuredoctor')

const toRepoPath = file => relative(repoRoot, file).split(sep).join('/')
const modules = readdirSync(moduleDir, { withFileTypes: true })
  .filter(entry => entry.isFile() && entry.name.endsWith('.groovy'))
  .map(entry => join(moduleDir, entry.name))
  .sort((left, right) => {
    const leftName = basename(left)
    const rightName = basename(right)
    return leftName < rightName ? -1 : leftName > rightName ? 1 : 0
  })
const expectedInputs = [controller, ...modules].map(toRepoPath)

function runGenerator(args) {
  return spawnSync(process.execPath, [generator, ...args], {
    cwd: repoRoot,
    encoding: 'utf8',
  })
}

function count(text, pattern) {
  return [...text.matchAll(pattern)].length
}

function expectedBody(file) {
  const lines = readFileSync(file, 'utf8').replace(/\r\n?/g, '\n').split('\n')
    .filter(line => !/^\s*(?:package|import)\s+/.test(line))
  while (lines.length && !lines[0].trim()) lines.shift()
  while (lines.length && !lines.at(-1).trim()) lines.pop()
  return lines.join('\n')
}

test('bundles the exact maintained sources deterministically', () => {
  assert.equal(modules.length, 38, 'the maintained module inventory changed')
  const dir = mkdtempSync(join(tmpdir(), 'structure-doctor-bundle-'))
  try {
    const first = join(dir, 'first.groovy')
    const second = join(dir, 'second.groovy')
    const firstRun = runGenerator(['--output', first])
    assert.equal(firstRun.status, 0, firstRun.stderr || firstRun.stdout)
    const secondRun = runGenerator(['--output', second])
    assert.equal(secondRun.status, 0, secondRun.stderr || secondRun.stdout)

    const firstBytes = readFileSync(first)
    const secondBytes = readFileSync(second)
    assert.deepEqual(firstBytes, secondBytes)
    const bundle = firstBytes.toString('utf8')
    assert.ok(bundle.endsWith('\n'))
    assert.ok(!bundle.endsWith('\n\n'))
    assert.ok(!bundle.includes('\r'))

    assert.equal(count(bundle, /^package structuredoctor$/gm), 0)
    const imports = [...bundle.matchAll(/^import(?: static)? .+$/gm)].map(match => match[0])
    assert.deepEqual(imports, [...new Set(imports)])
    assert.equal(imports.filter(line => /^import(?: static)? structuredoctor\./.test(line)).length, 0)
    assert.deepEqual(
      imports.filter(line => line.startsWith('import static CoreRepairPolicy.')),
      [
        'confirmationBlockers', 'freshnessBlockers', 'operationStatus',
        'requestFingerprint', 'result', 'validOperationId', 'validate',
      ].map(name => `import static CoreRepairPolicy.${name}`),
    )

    const manifestInputs = [...bundle.matchAll(/^ \* INPUT (.+)$/gm)].map(match => match[1])
    assert.deepEqual(manifestInputs, expectedInputs)
    assert.equal(count(bundle, /^ \* INPUT_SHA256 [a-f0-9]{64}$/gm), 1)
    const sourceMarkers = [...bundle.matchAll(/^\/\/ SOURCE: (.+)$/gm)].map(match => match[1])
    assert.deepEqual(sourceMarkers, [...expectedInputs.slice(1), expectedInputs[0]])
    for (const file of [...modules, controller]) {
      assert.ok(bundle.includes(`// SOURCE: ${toRepoPath(file)}\n${expectedBody(file)}`))
    }
  } finally {
    rmSync(dir, { recursive: true, force: true })
  }
})

test('preserves endpoint and repair security boundaries', () => {
  const dir = mkdtempSync(join(tmpdir(), 'structure-doctor-security-'))
  try {
    const output = join(dir, 'doctor.groovy')
    const result = runGenerator(['--output', output])
    assert.equal(result.status, 0, result.stderr || result.stdout)
    const bundle = readFileSync(output, 'utf8')

    assert.equal(count(bundle, /^structureIssueDoctor\w*\(httpMethod:/gm), 6)
    assert.equal(count(bundle, /groups: \["jira-administrators"\]/g), 6)
    const authenticationGate = /if \(user == null\) return respondJson\.call\(401, \[ok: false, error: 'AUTHENTICATION_REQUIRED'\]\)/g
    assert.equal(count(bundle, authenticationGate), count(readFileSync(controller, 'utf8'), authenticationGate))
    assert.match(bundle, /new DisabledRepairInfrastructure\(\)/)
    assert.match(bundle, /SET_PARENT_LINK/)
    assert.equal(
      count(bundle, /static ReadResult<HierarchySnapshot> readHierarchy\(/g),
      1,
      'Groovy forbids mixing private and non-private overloads of readHierarchy',
    )
    assert.match(
      bundle,
      /private static ReadResult<HierarchySnapshot> readHierarchyService\(/,
    )
    assert.doesNotMatch(bundle, /structure-doctor-(?:capability|mutation)-probe/)
  } finally {
    rmSync(dir, { recursive: true, force: true })
  }
})

test('check mode detects drift without overwriting the artifact', () => {
  const dir = mkdtempSync(join(tmpdir(), 'structure-doctor-check-'))
  try {
    const output = join(dir, 'doctor.groovy')
    const generated = runGenerator(['--output', output])
    assert.equal(generated.status, 0, generated.stderr || generated.stdout)
    const drifted = `${readFileSync(output, 'utf8')}// local drift\n`
    writeFileSync(output, drifted, 'utf8')

    const stale = runGenerator(['--check', '--output', output])
    assert.notEqual(stale.status, 0)
    assert.match(`${stale.stdout}${stale.stderr}`, /stale/i)
    assert.equal(readFileSync(output, 'utf8'), drifted)

    const refreshed = runGenerator(['--output', output])
    assert.equal(refreshed.status, 0, refreshed.stderr || refreshed.stdout)
    const current = runGenerator(['--check', '--output', output])
    assert.equal(current.status, 0, current.stderr || current.stdout)
  } finally {
    rmSync(dir, { recursive: true, force: true })
  }
})

test('refuses malformed arguments before reading a source', () => {
  assert.deepEqual(parseArgs([]), { check: false, output: null })
  assert.deepEqual(parseArgs(['--output', 'x.groovy', '--check']), { check: true, output: 'x.groovy' })
  assert.throws(() => parseArgs(['--check', '--check']), { message: 'Duplicate --check' })
  assert.throws(() => parseArgs(['--output', 'a', '--output', 'b']), { message: 'Duplicate --output' })
  assert.throws(() => parseArgs(['--output']), { message: 'Missing value for --output' })
  assert.throws(() => parseArgs(['--force']), { message: 'Unknown argument: --force' })

  const unknown = runGenerator(['--force'])
  assert.equal(unknown.status, 1)
  assert.equal(unknown.stdout, '')
  assert.equal(unknown.stderr, 'structure-doctor bundle failed: Unknown argument: --force\n')
})

/* A source tree shaped like the repository's: the controller and 38 modules,
 * each module in package structuredoctor, plus what discovery must ignore. */
function sourceTree() {
  const root = mkdtempSync(join(tmpdir(), 'structure-doctor-tree-'))
  const dir = join(root, 'jira', 'structuredoctor')
  mkdirSync(join(dir, 'nested.groovy'), { recursive: true })
  writeFileSync(join(dir, 'README.md'), 'not a module\n')
  writeFileSync(join(root, 'jira', 'structureIssueDoctor.groovy'),
    'import static structuredoctor.M00.helper\r\nimport structuredoctor.M01\r\n\r\nprintln helper()\r\n\r\n')
  for (let index = 0; index < 38; index += 1) {
    const name = `M${String(index).padStart(2, '0')}`
    writeFileSync(join(dir, `${name}.groovy`), `package structuredoctor\nimport java.util.List\n\nclass ${name} {}\n`)
  }
  return root
}

const module = (root, name) => join(root, 'jira', 'structuredoctor', `${name}.groovy`)

test('bundles a source tree into the default artifact and checks it in place', () => {
  const root = sourceTree()
  try {
    const log = []
    const artifact = join(root, 'dist', 'structuredoctor', 'structureIssueDoctor.groovy')
    assert.equal(main(['--check'], root, root, message => log.push(message), message => log.push(message)), 1)
    assert.deepEqual(log, [`structure-doctor bundle failed: Bundle is stale: ${artifact}`], 'no artifact yet')
    assert.ok(!existsSync(artifact), 'check mode never writes')

    log.length = 0
    run([], root, tmpdir(), message => log.push(message))
    assert.deepEqual(log, [`WROTE ${artifact}`])
    const bundle = readFileSync(artifact, 'utf8')
    const header = bundle.split('\n').slice(0, 4)
    assert.deepEqual(header, ['/*', ' * GENERATED FILE - DO NOT EDIT.', ' * Source: tools/build-structure-doctor-bundle.mjs',
      ' * INPUT jira/structureIssueDoctor.groovy'])
    assert.equal(count(bundle, /^ \* INPUT jira\/structuredoctor\/M\d\d\.groovy$/gm), 38, 'only the .groovy files are modules')
    assert.ok(bundle.includes('\n\nimport java.util.List\nimport static M00.helper\n\n// SOURCE: jira/structuredoctor/M00.groovy\nclass M00 {}\n\n'))
    assert.ok(!bundle.includes('import structuredoctor.'), 'an import of a bundled class is dropped')
    assert.ok(bundle.endsWith('// SOURCE: jira/structureIssueDoctor.groovy\nprintln helper()\n'))

    log.length = 0
    run(['--check'], root, tmpdir(), message => log.push(message))
    assert.deepEqual(log, [`CURRENT ${artifact}`])
  } finally {
    rmSync(root, { recursive: true, force: true })
  }
})

test('a relative output is taken from the working directory', () => {
  const root = sourceTree()
  const cwd = mkdtempSync(join(tmpdir(), 'structure-doctor-cwd-'))
  try {
    const log = []
    assert.equal(main(['--output', join('out', 'doctor.groovy')], root, cwd, message => log.push(message)), 0)
    assert.deepEqual(log, [`WROTE ${join(cwd, 'out', 'doctor.groovy')}`])
    assert.match(readFileSync(join(cwd, 'out', 'doctor.groovy'), 'utf8'), /^\/\*\n \* GENERATED FILE/)
    assert.ok(!existsSync(join(root, 'dist')), 'the default artifact is untouched')
  } finally {
    rmSync(root, { recursive: true, force: true })
    rmSync(cwd, { recursive: true, force: true })
  }
})

test('a failed write leaves neither an artifact nor a temporary file behind', () => {
  const root = sourceTree()
  try {
    const target = join(root, 'occupied')
    mkdirSync(join(target, 'inside'), { recursive: true })
    const errors = []
    assert.equal(main(['--output', target], root, root, () => assert.fail('nothing is written'), message => errors.push(message)), 1)
    assert.equal(errors.length, 1)
    assert.match(errors[0], /^structure-doctor bundle failed: E[A-Z]+: .*rename/)
    assert.deepEqual(readdirSync(root).sort(), ['jira', 'occupied'])
    assert.deepEqual(readdirSync(target), ['inside'])
  } finally {
    rmSync(root, { recursive: true, force: true })
  }
})

test('refuses a source tree that is not the Structure Doctor layout', () => {
  const cases = [
    ['a controller that is a directory', root => {
      const controller = join(root, 'jira', 'structureIssueDoctor.groovy')
      rmSync(controller)
      mkdirSync(controller)
    }, 'Controller is not a regular file'],
    ['a module missing', root => rmSync(module(root, 'M37')), 'Expected 38 Structure Doctor modules, found 37'],
    ['a module too many', root => writeFileSync(module(root, 'M38'), 'package structuredoctor\nclass M38 {}\n'),
      'Expected 38 Structure Doctor modules, found 39'],
    ['a blank controller', root => writeFileSync(join(root, 'jira', 'structureIssueDoctor.groovy'), ' \r\n\t\n'),
      'Blank input: jira/structureIssueDoctor.groovy'],
    ['a controller in a package', root => writeFileSync(join(root, 'jira', 'structureIssueDoctor.groovy'), 'package doctor\nprintln 1\n'),
      'Controller declares a package: jira/structureIssueDoctor.groovy'],
    ['a module without a package', root => writeFileSync(module(root, 'M05'), 'class M05 {}\n'),
      'Expected exactly package structuredoctor: jira/structuredoctor/M05.groovy'],
    ['a module in another package', root => writeFileSync(module(root, 'M05'), 'package structuredoctor.inner\nclass M05 {}\n'),
      'Expected exactly package structuredoctor: jira/structuredoctor/M05.groovy'],
    ['a module with two packages', root => writeFileSync(module(root, 'M05'), 'package structuredoctor\npackage structuredoctor\nclass M05 {}\n'),
      'Expected exactly package structuredoctor: jira/structuredoctor/M05.groovy'],
    ['a module of nothing but declarations', root => writeFileSync(module(root, 'M05'), 'package structuredoctor\n\nimport java.util.List\n\n'),
      'Empty body: jira/structuredoctor/M05.groovy'],
  ]
  for (const [description, damage, message] of cases) {
    const root = sourceTree()
    try {
      damage(root)
      const errors = []
      assert.equal(main([], root, root, () => assert.fail(description), text => errors.push(text)), 1, description)
      assert.deepEqual(errors, [`structure-doctor bundle failed: ${message}`], description)
      assert.ok(!existsSync(join(root, 'dist')), `${description}: nothing written`)
    } finally {
      rmSync(root, { recursive: true, force: true })
    }
  }
})
