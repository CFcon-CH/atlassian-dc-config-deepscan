import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import fs, { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { syncBuiltinESMExports } from 'node:module'
import { tmpdir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import test from 'node:test'

import {
  BuildError, ENDPOINTS, SHARED_DIR, buildAll, buildEndpoint, listShared, main, parseShared, readText, repoRoot, run,
} from '../build-config-endpoints.mjs'

const generator = join(repoRoot, 'tools', 'build-config-endpoints.mjs')
const ENDPOINT = { template: 'x/endpoint.groovy', output: 'dist/x/endpoint.groovy' }

/* A throwaway repository with the files given, relative path -> text. */
function scratch(files) {
  const root = mkdtempSync(join(tmpdir(), 'config-endpoints-'))
  for (const [path, text] of Object.entries(files)) {
    mkdirSync(dirname(join(root, path)), { recursive: true })
    writeFileSync(join(root, path), text)
  }
  return root
}

function withScratch(files, body) {
  const root = scratch(files)
  try {
    return body(root)
  } finally {
    rmSync(root, { recursive: true, force: true })
  }
}

const CLASSES = '/*\n * Header that is not inlined.\n */\n\nclass Shared {\n    static int one() { 1 }\n}\n\n'
const MEMBERS = '/* Header\n * over two lines. */\nclass Host {\n\n    static int two() {\n        2\n    }\n\n}\n'
const TEMPLATE = [
  'import groovy.json.JsonOutput',
  '',
  '// @include shared/configscan/Shared.groovy',
  '',
  'class Host {',
  '    // @include-members shared/configscan/Host.members.groovy',
  '    static int three() { 3 }',
  '}',
  '',
].join('\n')
const FILES = {
  [ENDPOINT.template]: TEMPLATE,
  [`${SHARED_DIR}/Shared.groovy`]: CLASSES,
  [`${SHARED_DIR}/Host.members.groovy`]: MEMBERS,
}

function expectFailure(action, pattern) {
  assert.throws(action, error => error instanceof BuildError && pattern.test(error.message))
}

test('inlines classes and members and maps every line back to its source', () => {
  withScratch(FILES, root => {
    const built = buildEndpoint(root, ENDPOINT)
    assert.equal(built.output, ENDPOINT.output)
    assert.deepEqual(built.inputs, [`${SHARED_DIR}/Shared.groovy`, `${SHARED_DIR}/Host.members.groovy`])
    const lines = built.text.split('\n')
    assert.equal(lines.at(-1), '')
    assert.equal(lines[0], '/*')
    assert.equal(lines[1], ' * GENERATED FILE - DO NOT EDIT.')
    assert.ok(lines.includes(` * TEMPLATE ${ENDPOINT.template}`))
    assert.ok(lines.includes(` * INPUT ${SHARED_DIR}/Shared.groovy`))
    assert.ok(!built.text.includes('Header'), 'the explanatory header of a shared file is not inlined')
    assert.ok(!built.text.includes('@include'), 'no directive survives')
    const body = built.text.slice(built.text.indexOf('import groovy'))
    assert.equal(body, [
      'import groovy.json.JsonOutput',
      '',
      'class Shared {',
      '    static int one() { 1 }',
      '}',
      '',
      'class Host {',
      '    static int two() {',
      '        2',
      '    }',
      '    static int three() { 3 }',
      '}',
      '',
    ].join('\n'))
    assert.equal(built.origins.length, lines.length - 1)
    const header = lines.indexOf('import groovy.json.JsonOutput')
    assert.ok(built.origins.slice(0, header).every(origin => origin === null))
    const at = text => built.origins[lines.indexOf(text)]
    assert.deepEqual(at('import groovy.json.JsonOutput'), { path: ENDPOINT.template, line: 1 })
    assert.deepEqual(at('class Shared {'), { path: `${SHARED_DIR}/Shared.groovy`, line: 5 })
    assert.deepEqual(at('        2'), { path: `${SHARED_DIR}/Host.members.groovy`, line: 6 })
    assert.deepEqual(at('    static int three() { 3 }'), { path: ENDPOINT.template, line: 7 })
  })
})

test('a template without a trailing newline builds the same', () => {
  withScratch({ ...FILES, [ENDPOINT.template]: TEMPLATE.trimEnd() }, root => {
    const withNewline = withScratch(FILES, other => buildEndpoint(other, ENDPOINT).text)
    assert.equal(buildEndpoint(root, ENDPOINT).text, withNewline)
  })
})

test('reads CRLF sources as LF', () => {
  withScratch({ 'a.groovy': 'one\r\ntwo\rthree\n' }, root => {
    assert.equal(readText(root, 'a.groovy'), 'one\ntwo\nthree\n')
  })
})

test('refuses a shared file without its explanatory header', () => {
  expectFailure(() => parseShared('s', '\n\nclass A {}\n', false), /opens with its block comment/)
  expectFailure(() => parseShared('s', '\n\n', false), /opens with its block comment/)
  expectFailure(() => parseShared('s', '/* never closed\nclass A {}\n', false), /never closed/)
  expectFailure(() => parseShared('s', '/* only */\n\n', false), /nothing to inline/)
})

test('refuses a shared file that includes another', () => {
  expectFailure(() => parseShared('s', '/* h */\n// @include shared/configscan/B.groovy\n', false),
    /may not include another/)
})

test('refuses a members file that is not exactly one wrapped class', () => {
  expectFailure(() => parseShared('s', '/* h */\nstatic int x = 1\n', true), /exactly one class/)
  expectFailure(() => parseShared('s', '/* h */\nclass A {\n}\n', true), /exactly one class/)
  expectFailure(() => parseShared('s', '/* h */\nclass A {\n    int x\n', true), /exactly one class/)
  expectFailure(() => parseShared('s', '/* h */\nclass A {\nint x\n}\n', true), /not indented/)
  const parsed = parseShared('s', '/* h */\nclass A {\n\n    int x\n\n}\n', true)
  assert.equal(parsed.className, 'A')
  assert.deepEqual(parsed.body, [{ text: '    int x', line: 4 }])
})

test('refuses directives that point outside the shared directory or into the wrong place', () => {
  const variant = (template, extra = {}) => ({ ...FILES, ...extra, [ENDPOINT.template]: template })
  withScratch(variant('// @include ../secret.groovy\n'), root => {
    expectFailure(() => buildEndpoint(root, ENDPOINT), /x\/endpoint\.groovy:1: \.\.\/secret\.groovy is not a file under/)
  })
  withScratch(variant('class Other {\n    // @include-members shared/configscan/Host.members.groovy\n}\n'), root => {
    expectFailure(() => buildEndpoint(root, ENDPOINT), /holds members of Host, but the directive sits in Other/)
  })
  withScratch(variant('// @include-members shared/configscan/Host.members.groovy\n'), root => {
    expectFailure(() => buildEndpoint(root, ENDPOINT), /the directive sits in no class/)
  })
  withScratch(variant('class Host {\n    // @include shared/configscan/Shared.groovy\n}\n'), root => {
    expectFailure(() => buildEndpoint(root, ENDPOINT), /classes are only included outside a class/)
  })
  withScratch(variant('    // @include shared/configscan/Shared.groovy\n'), root => {
    expectFailure(() => buildEndpoint(root, ENDPOINT), /classes are only included outside a class/)
  })
})

test('refuses a shared file no template includes', () => {
  withScratch({ ...FILES, [`${SHARED_DIR}/Unused.groovy`]: CLASSES }, root => {
    expectFailure(() => buildAll(root, [ENDPOINT]), /not included by any template: shared\/configscan\/Unused\.groovy/)
  })
})

test('lists shared sources in code-unit order and ignores other files', () => {
  withScratch({
    [`${SHARED_DIR}/b.groovy`]: '', [`${SHARED_DIR}/C.groovy`]: '', [`${SHARED_DIR}/a.groovy`]: '',
    [`${SHARED_DIR}/notes.md`]: '',
  }, root => {
    assert.deepEqual(listShared(root), ['C', 'a', 'b'].map(name => `${SHARED_DIR}/${name}.groovy`))
  })
})

/* The order a directory lists its files in is the file system's: sorted on
 * one, hashed on another. The list is the same whatever order it comes in. */
test('lists shared sources in code-unit order whatever order the directory lists them in', t => {
  const listings = []
  t.mock.method(fs, 'readdirSync', path => {
    listings.push(path)
    return ['notes.md', 'b.groovy', 'a.groovy', 'C.groovy', 'B.groovy']
  })
  syncBuiltinESMExports()
  try {
    assert.deepEqual(listShared('/repo'), ['B', 'C', 'a', 'b'].map(name => `${SHARED_DIR}/${name}.groovy`))
    assert.deepEqual(listings, [join('/repo', SHARED_DIR)])
  } finally {
    t.mock.restoreAll()
    syncBuiltinESMExports()
  }
})

test('writes, then checks, then detects drift and a missing output', () => {
  withScratch(FILES, root => {
    const log = []
    run([], root, message => log.push(message), [ENDPOINT])
    assert.deepEqual(log, [`WROTE ${ENDPOINT.output}`])
    const written = readFileSync(join(root, ENDPOINT.output), 'utf8')
    assert.equal(written, buildEndpoint(root, ENDPOINT).text)

    log.length = 0
    run(['--check'], root, message => log.push(message), [ENDPOINT])
    assert.deepEqual(log, [`CURRENT ${ENDPOINT.output}`])

    writeFileSync(join(root, ENDPOINT.output), `${written}// hand edit\n`)
    expectFailure(() => run(['--check'], root, () => {}, [ENDPOINT]), /stale, run node tools\/build-config-endpoints\.mjs: dist\/x\/endpoint\.groovy/)
    assert.match(readFileSync(join(root, ENDPOINT.output), 'utf8'), /hand edit/, 'check never rewrites')

    rmSync(join(root, ENDPOINT.output))
    expectFailure(() => run(['--check'], root, () => {}, [ENDPOINT]), /stale/)
  })
})

test('refuses unknown arguments', () => {
  expectFailure(() => run(['--write'], repoRoot), /usage: build-config-endpoints\.mjs \[--check\], got --write/)
  expectFailure(() => run(['--check', '--check'], repoRoot), /usage/)
})

test('main reports a build failure as exit code 1 and rethrows anything else', () => {
  const errors = []
  assert.equal(main(['--nope'], repoRoot, () => {}, message => errors.push(message)), 1)
  assert.deepEqual(errors, ['config endpoint build failed: usage: build-config-endpoints.mjs [--check], got --nope'])
  withScratch(FILES, root => {
    assert.equal(main([], root, () => {}, () => {}, [ENDPOINT]), 0)
  })
  assert.throws(() => main(['--check'], join(repoRoot, 'no-such-root'), () => {}, () => {}), { code: 'ENOENT' })
})

test('the committed outputs are current, and every endpoint is a single file', () => {
  const run = spawnSync(process.execPath, [generator, '--check'], { cwd: repoRoot, encoding: 'utf8' })
  assert.equal(run.status, 0, run.stderr || run.stdout)
  assert.equal(run.stdout.trim().split('\n').length, ENDPOINTS.length)
  for (const endpoint of ENDPOINTS) {
    const text = readFileSync(join(repoRoot, endpoint.output), 'utf8')
    assert.ok(!text.includes('// @include'), `${endpoint.output} still has a directive`)
    assert.ok(text.startsWith('/*\n * GENERATED FILE - DO NOT EDIT.\n'))
  }
})

test('the command line reports a failure on stderr with exit code 1', () => {
  const failed = spawnSync(process.execPath, [generator, '--bogus'], { cwd: repoRoot, encoding: 'utf8' })
  assert.equal(failed.status, 1)
  assert.match(failed.stderr, /config endpoint build failed: usage/)
})

test('the repository root is the parent of tools/', () => {
  assert.equal(repoRoot, resolve(fileURLToPath(new URL('../..', import.meta.url))))
})
