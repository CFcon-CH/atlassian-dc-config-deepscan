import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import test from 'node:test'

import { buildAll, repoRoot } from '../build-config-endpoints.mjs'
import {
  CUTS, CUT_IMPORTS, CoverageError, blockRange, cutText, genericXml, main, merge, parseJacoco, run, summary,
} from '../config-coverage.mjs'

const tool = join(repoRoot, 'tools', 'config-coverage.mjs')
const JIRA = CUTS[0]

function scratchDir() {
  return mkdtempSync(join(tmpdir(), 'config-coverage-'))
}

function expectFailure(action, pattern) {
  assert.throws(action, error => error instanceof CoverageError && pattern.test(error.message))
}

/* A generated-looking endpoint: header, block from line 10 to 12, product half. */
const ENDPOINT = [
  '/*', ' * GENERATED', ' */', '', '', '', '', '', '',
  'class Pc {', '    static int one() { 1 }', '}', '', ' * END OF THE X-FREE BLOCK', 'platform()',
].join('\n')
const CUT = { output: 'dist/x.groovy', helperClass: 'Pc', banner: 'END OF THE X-FREE BLOCK' }

test('finds the product-free block by its helper class and banner', () => {
  assert.deepEqual(blockRange(ENDPOINT.split('\n'), CUT), { start: 10, end: 12 })
  const classBanner = ['', '', '', '', '', '', '', '', 'class P {', '}', '', 'class Sql {'].join('\n')
  assert.deepEqual(blockRange(classBanner.split('\n'), { ...CUT, helperClass: 'P', banner: 'class Sql {' }), { start: 9, end: 10 })
  expectFailure(() => blockRange(['class Other {'], CUT), /dist\/x\.groovy: the block from class Pc/)
  expectFailure(() => blockRange(['class Pc {', ' * END OF THE X-FREE BLOCK'], CUT), /is not there/)
  expectFailure(() => blockRange(['', 'class Pc {', '}', '', ' * END OF THE X-FREE BLOCK'], CUT), /starts on line 2, where the imports go/)
})

test('a cut keeps every line of the block at its own line number', () => {
  const text = cutText(ENDPOINT.replace(/\n/g, '\r\n'), CUT, 'println "suite"\n')
  const lines = text.split('\n')
  assert.deepEqual(lines.slice(0, CUT_IMPORTS.length), CUT_IMPORTS)
  assert.deepEqual(lines.slice(CUT_IMPORTS.length, 9), ['', ''])
  assert.equal(lines[9], 'class Pc {')
  assert.equal(lines[11], '}')
  assert.equal(lines[12], 'println "suite"')
  assert.ok(!text.includes('platform()'))
})

test('the cuts of the real endpoints line up with the generated files', () => {
  for (const cut of CUTS) {
    const endpoint = readFileSync(join(repoRoot, cut.output), 'utf8')
    const { start, end } = blockRange(endpoint.split('\n'), cut)
    const cutLines = cutText(endpoint, cut, '').split('\n')
    assert.deepEqual(cutLines.slice(start - 1, end), endpoint.split('\n').slice(start - 1, end), cut.output)
  }
})

const JACOCO = `<?xml version="1.0"?><report name="x">
<package name=""><class name="Pc" sourcefilename="jiraDCprojectConfig.groovy"/>
<sourcefile name="jiraDCprojectConfig.groovy">
<line nr="LINE_IN" mi="0" ci="3" mb="0" cb="0"/><line nr="LINE_MISS" mi="2" ci="0" mb="2" cb="0"/>
<line nr="LINE_OUT" mi="0" ci="1" mb="0" cb="0"/><line nr="1" mi="0" ci="1" mb="0" cb="0"/>
</sourcefile>
<sourcefile name="Script1.groovy"><line nr="1" mi="0" ci="1" mb="0" cb="0"/></sourcefile>
<sourcefile name="export-log.tests.groovy"><line nr="1" mi="0" ci="1" mb="0" cb="0"/></sourcefile>
<sourcefile name="executable-lines.groovy"><line nr="40" mi="0" ci="1" mb="0" cb="0"/></sourcefile>
</package>
<package name="structuredoctor"><sourcefile name="CoreSupport.groovy"><line nr="5" mi="1" ci="0" mb="0" cb="0"/></sourcefile></package>
<package name="org/codehaus/groovy/runtime"><sourcefile name="InvokerHelper.java"><line nr="5" mi="0" ci="1" mb="0" cb="0"/></sourcefile></package>
</report>`

test('maps JaCoCo lines of the block to the file and line they came from', () => {
  const built = buildAll(repoRoot)
  const jira = built.find(result => result.output === JIRA.output)
  const lines = jira.text.split('\n')
  const { start, end } = blockRange(lines, JIRA)
  const lineIn = start + 1
  const lineMiss = start + 2
  const lineOut = end + 5
  const xml = JACOCO.replace('LINE_IN', lineIn).replace('LINE_MISS', lineMiss).replace('LINE_OUT', lineOut)
  const reports = parseJacoco(xml)
  assert.deepEqual(reports.map(file => `${file.pkg}|${file.name}`), [
    '|jiraDCprojectConfig.groovy', '|Script1.groovy', '|export-log.tests.groovy', '|executable-lines.groovy',
    'structuredoctor|CoreSupport.groovy', 'org/codehaus/groovy/runtime|InvokerHelper.java',
  ])
  // A statement line inside the block is JaCoCo's to judge; one outside is not covered.
  const statements = join(scratchDir(), 'lines.txt')
  writeFileSync(statements, `${lineIn}\n${end + 1}\n\n2\n`)
  const sources = merge(repoRoot, built, reports, { [JIRA.output]: statements }, path => readFileSync(path, 'utf8'))
  rmSync(dirname(statements), { recursive: true, force: true })

  const origin = nr => jira.origins[nr - 1]
  assert.equal(sources.get(origin(lineIn).path).get(origin(lineIn).line), true)
  assert.equal(sources.get(origin(lineMiss).path).get(origin(lineMiss).line), false)
  const after = origin(end + 1)
  assert.equal(sources.get(after.path).get(after.line), false, 'the product half is reported, as not covered')
  assert.equal(sources.get('jira/structuredoctor/CoreSupport.groovy').get(5), false)
  assert.equal(sources.get('tools/executable-lines.groovy').get(40), true)
  for (const path of sources.keys()) {
    assert.ok(!path.includes('/tests/') && !path.startsWith('dist/'), path)
    assert.ok(!['Script1.groovy', 'InvokerHelper.java', 'export-log.tests.groovy'].includes(path), path)
  }
  // Line 1 of the generated file is its header and line LINE_OUT lies past the block.
  const reported = [...sources.values()].reduce((sum, file) => sum + file.size, 0)
  assert.equal(reported, 5)
})

test('a shared line is covered when either endpoint covered it', () => {
  const built = buildAll(repoRoot)
  const [jira, confluence] = CUTS.map(cut => built.find(result => result.output === cut.output))
  const findShared = result => {
    const { start, end } = blockRange(result.text.split('\n'), CUTS.find(cut => cut.output === result.output))
    for (let nr = start; nr <= end; nr += 1) {
      const origin = result.origins[nr - 1]
      if (origin && origin.path === 'shared/configscan/Http.groovy' && result.text.split('\n')[nr - 1].includes('return build(')) {
        return { nr, origin }
      }
    }
    throw new Error('no shared line')
  }
  const inJira = findShared(jira)
  const inConfluence = findShared(confluence)
  assert.deepEqual(inJira.origin, inConfluence.origin)
  const file = (name, nr, covered) => ({ pkg: '', name, lines: [{ nr, covered }] })
  for (const order of [[true, false], [false, true], [false, false]]) {
    const sources = merge(repoRoot, built, [
      file('jiraDCprojectConfig.groovy', inJira.nr, order[0]),
      file('confluenceDCspaceConfig.groovy', inConfluence.nr, order[1]),
    ])
    assert.equal(sources.get(inJira.origin.path).get(inJira.origin.line), order[0] || order[1])
  }
})

test('refuses statement lines for a file that is not generated', () => {
  expectFailure(() => merge(repoRoot, buildAll(repoRoot), [], { 'jira/x.groovy': 'x' }, () => ''), /jira\/x\.groovy is not a generated endpoint/)
})

test('writes generic coverage sorted by path and line, escaped', () => {
  const sources = new Map([
    ['b/"x"&<y>.groovy', new Map([[3, true], [1, false]])],
    ['a.groovy', new Map([[2, true]])],
  ])
  assert.equal(genericXml(sources), [
    '<coverage version="1">',
    '  <file path="a.groovy">',
    '    <lineToCover lineNumber="2" covered="true"/>',
    '  </file>',
    '  <file path="b/&quot;x&quot;&amp;&lt;y>.groovy">',
    '    <lineToCover lineNumber="1" covered="false"/>',
    '    <lineToCover lineNumber="3" covered="true"/>',
    '  </file>',
    '</coverage>',
    '',
  ].join('\n'))
  assert.deepEqual(summary(sources), {
    files: [{ path: 'a.groovy', total: 1, covered: 1 }, { path: 'b/"x"&<y>.groovy', total: 2, covered: 1 }],
    total: 3,
    covered: 2,
  })
})

test('cut and report from the command line', () => {
  const dir = scratchDir()
  try {
    const log = []
    const out = join(dir, 'cut', 'jiraDCprojectConfig.groovy')
    run(['cut', JIRA.output, out], repoRoot, message => log.push(message))
    assert.deepEqual(log, [`CUT ${JIRA.output} -> ${out}`])
    assert.ok(readFileSync(out, 'utf8').endsWith(readFileSync(join(repoRoot, JIRA.suite), 'utf8')))

    const jacoco = join(dir, 'jacoco.xml')
    writeFileSync(jacoco, JACOCO.replace(/LINE_\w+/g, '1'))
    const statements = join(dir, 'statements.txt')
    writeFileSync(statements, '')
    const report = join(dir, 'report', 'groovy.xml')
    log.length = 0
    run(['report', report, jacoco, `${JIRA.output}=${statements}`], repoRoot, message => log.push(message))
    assert.match(readFileSync(report, 'utf8'), /<file path="jira\/structuredoctor\/CoreSupport\.groovy">/)
    assert.deepEqual(log, [
      '0/1 jira/structuredoctor/CoreSupport.groovy',
      '1/1 tools/executable-lines.groovy',
      `COVERAGE 1/2 lines in 2 files -> ${report}`,
    ])
  } finally {
    rmSync(dir, { recursive: true, force: true })
  }
})

test('refuses what it cannot do', () => {
  expectFailure(() => run(['cut', 'dist/confluence/tools/spaceConfigReachabilityProbe.groovy', 'x'], repoRoot),
    /has no offline suite to cut for/)
  for (const argv of [[], ['cut', 'a'], ['report', 'out.xml'], ['other']]) {
    expectFailure(() => run(argv, repoRoot), /^usage: config-coverage\.mjs/)
  }
  const errors = []
  assert.equal(main(['nope'], repoRoot, () => {}, message => errors.push(message)), 1)
  assert.match(errors[0], /^config coverage failed: usage/)
  assert.equal(main(['cut', JIRA.output, join(scratchDir(), 'x.groovy')], repoRoot, () => {}), 0)
  const broken = scratchDir()
  try {
    mkdirSync(join(broken, 'jira'), { recursive: true })
    writeFileSync(join(broken, 'jira', 'jiraDCprojectConfig.groovy'), '// @include ../outside.groovy\n')
    errors.length = 0
    assert.equal(main(['report', join(broken, 'o.xml'), `${JIRA.output}=none`], broken, () => {}, message => errors.push(message)), 1)
    assert.match(errors[0], /^config coverage failed: jira\/jiraDCprojectConfig\.groovy:1: \.\.\/outside\.groovy is not a file under/)
  } finally {
    rmSync(broken, { recursive: true, force: true })
  }
  assert.throws(() => main(['report', join(scratchDir(), 'o.xml'), join(repoRoot, 'no-such.xml')], repoRoot, () => {}),
    { code: 'ENOENT' })
})

test('the command line reports a failure on stderr with exit code 1', () => {
  const failed = spawnSync(process.execPath, [tool, 'bogus'], { cwd: repoRoot, encoding: 'utf8' })
  assert.equal(failed.status, 1)
  assert.match(failed.stderr, /config coverage failed: usage/)
})
