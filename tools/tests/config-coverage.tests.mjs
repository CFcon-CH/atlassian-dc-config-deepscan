import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { cpSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { basename, join } from 'node:path'
import test from 'node:test'

import { ENDPOINTS, buildAll, repoRoot } from '../build-config-endpoints.mjs'
import { STRUCTURE_DOCTOR_OUTPUT, buildDoctorCoverageOrigins } from '../build-structure-doctor-bundle.mjs'
import {
  CUTS, CUT_IMPORTS, CoverageError, SCRIPT_PATHS, blockRange, cutText, genericXml, initialiserRan, main, merge, parseJacoco,
  run, summary, syntaxOnly,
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
<sourcefile name="executable-lines.groovy"><line nr="TOOL_LINE" mi="0" ci="1" mb="0" cb="0"/></sourcefile>
</package>
<package name="structuredoctor"><sourcefile name="CoreSupport.groovy"><line nr="8" mi="1" ci="0" mb="0" cb="0"/></sourcefile></package>
<package name="org/codehaus/groovy/runtime"><sourcefile name="InvokerHelper.java"><line nr="5" mi="0" ci="1" mb="0" cb="0"/></sourcefile></package>
</report>`

/* The first line of a generated block, from `from` on, whose text passes. */
function lineWhere(result, from, to, predicate) {
  const lines = result.text.split('\n')
  for (let nr = from; nr <= to; nr += 1) {
    if (result.origins[nr - 1] && predicate(lines[nr - 1].trim())) return nr
  }
  throw new Error(`no such line in ${result.output}`)
}

test('maps JaCoCo lines of the block to the file and line they came from', () => {
  const built = buildAll(repoRoot)
  const jira = built.find(result => result.output === JIRA.output)
  const lines = jira.text.split('\n')
  const { start, end } = blockRange(lines, JIRA)
  const lineIn = lineWhere(jira, start, end, text => text.startsWith('return '))
  const lineMiss = lineWhere(jira, start, end, text => text.startsWith('static final '))
  const lineBrace = lineWhere(jira, lineIn, end, text => text === '}')
  const lineOut = end + 5
  const xml = JACOCO.replace('LINE_IN', lineIn).replace('LINE_MISS', lineMiss).replace('LINE_OUT', lineOut).replace('TOOL_LINE', 40)
    .replace('<line nr="1" mi="0" ci="1"', `<line nr="${lineBrace}" mi="0" ci="1"`)
  const reports = parseJacoco(xml)
  assert.deepEqual(reports.map(file => `${file.pkg}|${file.name}`), [
    '|jiraDCprojectConfig.groovy', '|Script1.groovy', '|export-log.tests.groovy', '|executable-lines.groovy',
    'structuredoctor|CoreSupport.groovy', 'org/codehaus/groovy/runtime|InvokerHelper.java',
  ])
  // The executable lines name what JaCoCo cannot see; a statement past the
  // block never runs here. JaCoCo's own lines are kept beside them.
  const executable = {
    [JIRA.output]: `${lineIn}\n${lineOut}\n${end + 1}\n\n2\n999999\n`,
    'tools/executable-lines.groovy': '40\n41\n',
    'jira/dashboardFilterEditor.groovy': '3\n',
  }
  const support = readFileSync(join(repoRoot, 'jira/structuredoctor/CoreSupport.groovy'), 'utf8').split('\n')
  const code = support.map((text, index) => (syntaxOnly(text) || text.trim().startsWith('@') ? 0 : index + 1)).filter(Boolean)
  const brace = support.findIndex(text => text.trim() === '}') + 1
  const extra = [{
    pkg: 'structuredoctor', name: 'CoreSupport.groovy',
    lines: [{ nr: code[0], covered: true }, { nr: code[1], covered: false }, { nr: brace, covered: false }],
  }]
  const sources = merge(repoRoot, built, [...reports, ...extra], executable, text => text)
  const origin = nr => jira.origins[nr - 1]
  const at = nr => sources.get(origin(nr).path).get(origin(nr).line)
  assert.equal(at(lineIn), true)
  assert.equal(at(lineMiss), false, 'a line JaCoCo reports is a line to cover even where the syntax tree names none')
  assert.equal(sources.get(origin(lineBrace).path)?.get(origin(lineBrace).line), undefined,
    'a line of nothing but syntax is not a line to cover, even where Groovy put an instruction on it')
  assert.equal(at(lineOut), false, 'the product half is reported, as not covered, even where a suite ran past it')
  assert.equal(at(end + 1), false)
  assert.equal(sources.get('tools/executable-lines.groovy').get(40), true)
  assert.equal(sources.get('tools/executable-lines.groovy').get(41), false)
  assert.equal(sources.get('jira/dashboardFilterEditor.groovy').get(3), false, 'a file no suite ran is reported')
  // Without executable lines every line JaCoCo reports counts but syntax;
  // two runs of one file merge.
  const byLine = (left, right) => left[0] - right[0]
  assert.deepEqual([...sources.get('jira/structuredoctor/CoreSupport.groovy')].sort(byLine),
    [[8, false], [code[0], true], [code[1], false]].sort(byLine))
  for (const path of sources.keys()) {
    assert.ok(!path.includes('/tests/') && !path.startsWith('dist/'), path)
    assert.ok(!['Script1.groovy', 'InvokerHelper.java', 'export-log.tests.groovy'].includes(path), path)
  }
  // The header line 2 and line 999999 have no source; nothing else was added.
  const reported = [...sources.values()].reduce((sum, file) => sum + file.size, 0)
  assert.equal(reported, 4 + 2 + 1 + 3)
})

test('whole reports add product hits without crediting a cut suite’s trailing lines', () => {
  const built = buildAll(repoRoot)
  const jira = built.find(result => result.output === JIRA.output)
  const { start, end } = blockRange(jira.text.split('\n'), JIRA)
  const code = text => text.startsWith('return ')
  const inside = lineWhere(jira, start, end, code)
  const hit = lineWhere(jira, end + 1, Infinity, code)
  const miss = lineWhere(jira, hit + 1, Infinity, code)
  const name = 'jiraDCprojectConfig.groovy'
  const cut = { pkg: '', name, lines: [inside, miss].map(nr => ({ nr, covered: true })) }
  const whole = { pkg: '', name, whole: true, lines: [{ nr: hit, covered: true }, { nr: miss, covered: false }] }
  const statementLines = { [JIRA.output]: `${inside}\n${hit}\n${miss}\n` }
  for (const reports of [[cut, whole], [whole, cut]]) {
    const result = merge(repoRoot, built, reports, statementLines, text => text)
    const covered = nr => {
      const { path, line } = jira.origins[nr - 1]
      return result.get(path).get(line)
    }
    assert.deepEqual([covered(inside), covered(hit), covered(miss)], [true, true, false])
  }
})

test('the command-line tools with a suite are reported under their own paths', () => {
  const tools = ['branch-outcomes', 'config-overview-typecheck', 'executable-lines', 'parsecheck', 'scopecheck',
    'structure-doctor-capability-probe', 'structure-doctor-mutation-probe']
  assert.deepEqual(Object.keys(SCRIPT_PATHS).filter(name => SCRIPT_PATHS[name].startsWith('tools/')),
    tools.map(name => `${name}.groovy`))
  const line = name => readFileSync(join(repoRoot, `tools/${name}.groovy`), 'utf8').split('\n')
    .findIndex(text => /^(?:println|return|static String fingerprint)\b/.test(text.trim())) + 1
  const reports = tools.map(name => ({ pkg: '', name: `${name}.groovy`, lines: [{ nr: line(name), covered: true }] }))
  const sources = merge(repoRoot, [], reports, {}, () => '')
  assert.deepEqual([...sources.keys()].sort(), tools.map(name => `tools/${name}.groovy`))
  for (const name of tools) assert.deepEqual([...sources.get(`tools/${name}.groovy`)], [[line(name), true]], name)
})

test('attributes the full dashboard script to its maintained Jira source, not its fixture', () => {
  const path = 'jira/dashboardFilterEditor.groovy'
  const lines = readFileSync(join(repoRoot, path), 'utf8').split('\n')
  const registration = lines.findIndex(line => line.startsWith('dashboardFilterEditor(')) + 1
  assert.ok(registration > 0)
  const reports = parseJacoco(`<report><package name="">
    <sourcefile name="dashboardFilterEditor.groovy"><line nr="${registration}" mi="0" ci="3" mb="0" cb="0"/></sourcefile>
    <sourcefile name="dashboardFilterEditor.compilation.tests.groovy"><line nr="1" mi="0" ci="3" mb="0" cb="0"/></sourcefile>
    </package></report>`)
  const sources = merge(repoRoot, [], reports, { [path]: `${registration}\n` }, () => `${registration}\n`)
  assert.deepEqual([...sources.keys()], [path])
  assert.equal(sources.get(path).get(registration), true)
})

test('a line JaCoCo places past the end of the source is no line to cover', () => {
  const toolLines = readFileSync(join(repoRoot, 'tools/executable-lines.groovy'), 'utf8').split('\n')
  const statement = toolLines.findIndex(text => text.trim() === 'return null') + 1
  const sources = merge(repoRoot, [], [{
    pkg: '', name: 'executable-lines.groovy',
    lines: [{ nr: statement, covered: false }, { nr: toolLines.length + 10, covered: true }],
  }], {}, () => '')
  assert.deepEqual([...sources.get('tools/executable-lines.groovy')], [[statement, false]])
})

test('a method without an instruction counter did not run, and only an initialiser runs with its class', () => {
  const [file] = parseJacoco(`<report><package name=""><class name="Cx" sourcefilename="x.groovy">
<method name="render" desc="()V" line="3"></method>
<method name="&lt;init&gt;" desc="()V"><counter type="INSTRUCTION" missed="0" covered="2"/></method></class>
<sourcefile name="x.groovy"></sourcefile></package></report>`)
  assert.deepEqual(file.classes, [{ name: 'Cx', ran: ['<init>'] }])
  const ran = new Set(['<clinit>', '<init>', 'render'])
  assert.equal(initialiserRan({ kind: 'instance', statics: [] }, ran), true)
  for (const kind of [undefined, 'statement', 'Static']) {
    assert.equal(initialiserRan({ kind, statics: [] }, ran), false, `kind ${kind}`)
  }
})

test('a compiled interface without executable lines still accounts for its source', () => {
  const xml = '<report><package name="structuredoctor"><class name="structuredoctor/Port" sourcefilename="Ports.groovy"/>' +
    '<sourcefile name="Ports.groovy"/></package></report>'
  assert.deepEqual(parseJacoco(xml), [{ pkg: 'structuredoctor', name: 'Ports.groovy',
    lines: [], classes: [{ name: 'structuredoctor/Port', ran: [] }] }])
})

test('only a line of nothing but syntax is filtered', () => {
  for (const text of ['', '   ', '}', '    })', '  ]', '),', '}]);', 'try {', '} else {', '}else{', '} finally {', '  else {']) {
    assert.equal(syntaxOnly(text), true, JSON.stringify(text))
  }
  for (const text of ['} catch (Exception e) {', '} else if (x) {', '}.join()', '} as Set', 'return x', 'x)',
    'static final Pattern P = Pattern.compile("}")', 'default:', 'try { run() }']) {
    assert.equal(syntaxOnly(text), false, JSON.stringify(text))
  }
})

/* Cx.members.groovy:168, `static final Pattern TBODY = Pattern.compile(...)`,
 * runs in <clinit>. JaCoCo sees it run; the syntax tree once did not name it,
 * and the line fell out of the generic report and so out of Sonar's count. */
test('an initialiser JaCoCo saw run is in the generic report, covered', () => {
  const built = buildAll(repoRoot)
  const jira = built.find(result => result.output === JIRA.output)
  const { start, end } = blockRange(jira.text.split('\n'), JIRA)
  const tbody = jira.origins.findIndex(origin => origin?.path === 'shared/configscan/Cx.members.groovy' && origin.line === 168) + 1
  assert.ok(tbody >= start && tbody <= end, 'TBODY is in the block a suite compiles')
  assert.match(jira.text.split('\n')[tbody - 1], /static final java\.util\.regex\.Pattern TBODY = /)
  const jacoco = cls => parseJacoco(`<report><package name=""><class name="Cx" sourcefilename="jiraDCprojectConfig.groovy">
<method name="&lt;clinit&gt;" desc="()V" line="${tbody}"><counter type="INSTRUCTION" missed="0" covered="${cls}"/></method>
<method name="&lt;init&gt;" desc="()V"><counter type="INSTRUCTION" missed="3" covered="0"/></method></class>
<sourcefile name="jiraDCprojectConfig.groovy">${cls ? `<line nr="${tbody}" mi="0" ci="15" mb="0" cb="0"/>` : ''}</sourcefile></package></report>`)
  const report = (reports, lines) => genericXml(merge(repoRoot, built, reports, { [JIRA.output]: lines }, text => text))
  const tbodyLine = covered => `    <lineToCover lineNumber="168" covered="${covered}"/>`
  const cxFile = xml => xml.split('  <file path="shared/configscan/Cx.members.groovy">')[1]?.split('  </file>')[0] ?? ''

  // The syntax tree names only another line: JaCoCo's line stays in the count.
  const statementOnly = report(jacoco(15), `${start + 1}\n`)
  assert.ok(cxFile(statementOnly).includes(tbodyLine(true)), statementOnly)
  // The syntax tree names the initialiser: covered by JaCoCo's line or by
  // <clinit> having run, not covered when neither ran.
  assert.ok(cxFile(report(jacoco(15), `${tbody} static Cx\n`)).includes(tbodyLine(true)))
  assert.ok(cxFile(report(jacoco(0), `${tbody} static Cx\n`)).includes(tbodyLine(false)))
  const classOnly = parseJacoco(`<report><package name=""><class name="Cx" sourcefilename="jiraDCprojectConfig.groovy">
<method name="&lt;clinit&gt;" desc="()V"><counter type="INSTRUCTION" missed="0" covered="4"/></method></class>
<sourcefile name="jiraDCprojectConfig.groovy"></sourcefile></package></report>`)
  assert.deepEqual(classOnly[0].classes, [{ name: 'Cx', ran: ['<clinit>'] }])
  assert.ok(cxFile(report(classOnly, `${tbody} static Cx\n`)).includes(tbodyLine(true)),
    'an initialiser Groovy gave no line is covered when its class initialiser ran')
  assert.ok(cxFile(report(classOnly, `${tbody} instance Cx\n`)).includes(tbodyLine(false)),
    'an instance initialiser needs a constructor to have run')
  // Groovy's generated constructor is not in the report: a method that runs
  // on an instance stands in for it, a static one does not.
  const methods = (...ran) => [{ pkg: '', name: 'jiraDCprojectConfig.groovy', lines: [], classes: [{ name: 'Cx', ran }] }]
  assert.ok(cxFile(report(methods('<clinit>', 'render'), `${tbody} object Cx\n`)).includes(tbodyLine(true)))
  assert.ok(cxFile(report(methods('<clinit>', 'render'), `${tbody} object Cx parse,render\n`)).includes(tbodyLine(false)))
  assert.ok(cxFile(report(methods('<init>'), `${tbody} object Cx render\n`)).includes(tbodyLine(true)))
  assert.ok(cxFile(report(methods('<clinit>'), `${tbody} object Cx\n`)).includes(tbodyLine(false)))
  assert.ok(cxFile(report(methods('render'), `${tbody} object Other\n`)).includes(tbodyLine(false)), 'another class ran')
  // In code no suite compiles, the class having run elsewhere does not count.
  const confluence = built.find(result => result.output === CUTS[1].output)
  const product = lineWhere(confluence, blockRange(confluence.text.split('\n'), CUTS[1]).end + 1, Infinity,
    text => text.startsWith('static final '))
  const outside = merge(repoRoot, built, [{ pkg: '', name: 'confluenceDCspaceConfig.groovy', lines: [],
    classes: [{ name: 'Cx', ran: ['<clinit>', '<init>'] }] }], { [CUTS[1].output]: `${product} static Cx\n` }, text => text)
  const productOrigin = confluence.origins[product - 1]
  assert.equal(outside.get(productOrigin.path).get(productOrigin.line), false)
})

test('ConstantValue proof suppresses only the corresponding AST fallback, never measured instructions', () => {
  const path = 'confluence/userMacroDeepScan.groovy'
  const reports = [{ pkg: '', name: 'userMacroDeepScan.groovy', whole: true, lines: [{ nr: 18, covered: false }],
    constants: new Map([['Uma', new Set(['FOLDED', 'MEASURED'])]]) }]
  const statements = { [path]: '16 static Uma field=FOLDED\n17 static Uma field=RUNTIME\n18 static Uma field=MEASURED\n' }
  const merged = merge(repoRoot, [], reports, statements, text => text)
  assert.deepEqual([...merged.get(path)], [[17, false], [18, false]])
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
    ], {}, () => '')
    assert.equal(sources.get(inJira.origin.path).get(inJira.origin.line), order[0] || order[1])
  }
})

test('the report command imports reconciled outcomes and refuses an incomplete source inventory', t => {
  const dir = scratchDir()
  t.after(() => rmSync(dir, { recursive: true, force: true }))
  const build = buildAll(repoRoot).find(item => item.output.endsWith('/confluenceDCspaceInfo.groovy'))
  const nr = lineWhere(build, 1, Infinity, text => text.includes('return rows.isEmpty() ?'))
  const origin = build.origins[nr - 1]
  const name = 'confluenceDCspaceInfo.groovy'
  const report = join(dir, 'jacoco.xml')
  const result = join(dir, 'groovy.xml')
  const inventory = join(dir, 'sources.txt')
  writeFileSync(report, `<report><package name=""><class name="Rows" sourcefilename="${name}">` +
    '<counter type="BRANCH" missed="1" covered="1"/></class>' +
    `<sourcefile name="${name}"><line nr="${nr}" mi="2" ci="2" mb="1" cb="1"/></sourcefile></package></report>`)
  const branches = [{ source: name, owner: 'Rows', method: 'first()Ljava/util/Map;', shape: 'a'.repeat(64),
    instruction: 2, line: nr, hits: [false, true] }]
  writeFileSync(`${report}.branches`, JSON.stringify(branches))
  const args = ['report', result, `whole:${build.output}=${report}`, `branch:whole:${build.output}=${report}`]
  run(args, repoRoot, () => {})
  const original = readFileSync(result, 'utf8')
  assert.ok(original.includes(`<file path="${origin.path}">`))
  assert.ok(original.includes(`lineNumber="${origin.line}" covered="true" branchesToCover="2" coveredBranches="1"`))
  writeFileSync(inventory, `${origin.path}\n`)
  expectFailure(() => run([...args, `inventory=${inventory}`], repoRoot, () => {}), /missing whole Groovy reference/)
  assert.equal(readFileSync(result, 'utf8'), original)
})

function branchReport(dir, id, pkg, files) {
  const path = join(dir, `${id}.xml`)
  const rows = files.map(({ name, nr = 1 }) =>
    `<class name="${pkg ? `${pkg}/` : ''}${name.replace(/\.groovy$/, '')}" sourcefilename="${name}"/>` +
    `<sourcefile name="${name}"><line nr="${nr}" mi="1" ci="0" mb="0" cb="0"/></sourcefile>`).join('')
  writeFileSync(path, `<report><package name="${pkg}">${rows}</package></report>`)
  writeFileSync(`${path}.branches`, '[]')
  return path
}

test('report validates the complete inventory and preserves the last successful output on refusal', t => {
  const dir = scratchDir()
  t.after(() => rmSync(dir, { recursive: true, force: true }))
  const out = join(dir, 'groovy.xml')
  const inventory = join(dir, 'inventory.txt')
  const doctor = buildDoctorCoverageOrigins(repoRoot)
  const builds = [...buildAll(repoRoot), doctor]
  const whole = builds.map(build => {
    const nr = build.origins.findIndex(Boolean) + 1
    const report = branchReport(dir, `whole-${basename(build.output)}`, '', [{ name: basename(build.output), nr }])
    return `branch:whole:${build.output}=${report}`
  })
  // A standalone harness has no generated origin map; its whole run must cover its own source.
  const macro = CUTS.at(-1).output
  const macroReport = branchReport(dir, 'whole-macro', '', [{ name: basename(macro) }])
  const cutInputs = CUTS.map(cut => {
    const report = branchReport(dir, `cut-${basename(cut.output)}`, '', [{ name: basename(cut.output) }])
    run(['cut', cut.output, `${report}.source`], repoRoot, () => {})
    return `branch:cut:${cut.output}=${report}`
  })
  const files = readdirSync(join(repoRoot, 'jira/structuredoctor')).filter(name => name.endsWith('.groovy'))
    .map(name => ({ name }))
  const moduleReport = (id, pkg, entries) => `branch:modules:jira/structuredoctor=${branchReport(dir, id, pkg, entries)}`
  const modules = moduleReport('modules', 'structuredoctor', files)
  const moduleWithoutCore = moduleReport('without-core', 'structuredoctor', files.filter(({ name }) => name !== 'CoreSupport.groovy'))
  const sources = [...new Set([...builds.flatMap(build => build.origins.filter(Boolean).map(origin => origin.path)),
    ...files.map(({ name }) => `jira/structuredoctor/${name}`), macro])]
  const args = ['report', out, whole.at(-1).replace('branch:whole:', 'whole:'), join(dir, 'modules.xml'), ...whole,
    `branch:whole:${macro}=${macroReport}`, `inventory=${inventory}`]
  const report = (paths, ...inputs) => {
    writeFileSync(inventory, paths.length ? `${paths.join('\n')}\n` : '')
    run([...args, ...inputs], repoRoot, () => {})
  }
  report(sources, modules, ...cutInputs)
  const original = readFileSync(out, 'utf8')
  assert.match(original, /<file path="jira\/structuredoctor\/CoreSupport\.groovy">/)
  const reject = (action, message) => {
    assert.throws(action, error => error instanceof CoverageError && error.message === message)
    assert.equal(readFileSync(out, 'utf8'), original)
  }
  reject(() => report(sources, modules, ...cutInputs.slice(1)), `missing Groovy cut: ${CUTS[0].output}`)
  reject(() => report([], modules, ...cutInputs), 'empty Groovy source inventory')
  reject(() => report([...sources, 'missing.groovy'], modules, ...cutInputs), 'missing compiled Groovy scope: missing.groovy')
  reject(() => report(sources, moduleWithoutCore, ...cutInputs), 'missing compiled Groovy scope: jira/structuredoctor/CoreSupport.groovy')
  reject(() => report(sources.filter(path => path !== macro), modules, ...cutInputs), `unknown compiled Groovy scope: ${macro}`)
  reject(() => report(sources, moduleReport('wrong-package', 'other', files), ...cutInputs), 'unexpected module package: other')
  reject(() => report(sources, modules, `branch:cut:tools/parsecheck.groovy=${macroReport}`, ...cutInputs),
    'tools/parsecheck.groovy: unknown coverage cut')
  const stale = branchReport(dir, 'stale-cut', '', [{ name: basename(macro) }])
  run(['cut', macro, `${stale}.source`], repoRoot, () => {})
  writeFileSync(`${stale}.source`, `${readFileSync(`${stale}.source`, 'utf8')}// stale\n`)
  reject(() => report(sources, modules, ...cutInputs.slice(0, -1), `branch:cut:${macro}=${stale}`),
    `${macro}: compiled cut source differs`)
})

test('report reads ConstantValue evidence from disk and rejects invalid or duplicate entries', t => {
  const dir = scratchDir()
  t.after(() => rmSync(dir, { recursive: true, force: true }))
  const path = 'confluence/userMacroDeepScan.groovy'
  const source = readFileSync(join(repoRoot, path), 'utf8').split('\n')
  const folded = source.findIndex(text => text.includes('static final String')) + 1
  const measured = source.findIndex((text, i) => i > folded && text.trim().startsWith('return ')) + 1
  assert.ok(folded > 0 && measured > folded)
  const report = branchReport(dir, 'macro', '', [{ name: basename(path), nr: measured }])
  const statements = join(dir, 'statements.txt')
  const out = join(dir, 'groovy.xml')
  writeFileSync(statements, `${folded} static Uma field=FOLDED\n${measured} static Uma field=MEASURED\n`)
  const reportWith = evidence => {
    writeFileSync(`${report}.constants`, evidence)
    run(['report', out, `whole:${path}=${report}`, `${path}=${statements}`], repoRoot, () => {})
  }
  reportWith('Uma FOLDED\r\nUma MEASURED\r\n')
  const original = readFileSync(out, 'utf8')
  assert.equal(original, genericXml(new Map([[path, new Map([[measured, false]])]])))
  expectFailure(() => reportWith('Uma\n'), /^invalid ConstantValue evidence: Uma$/)
  expectFailure(() => reportWith('Uma FOLDED\nUma FOLDED\n'), /^duplicate ConstantValue evidence: Uma FOLDED$/)
  const second = branchReport(dir, 'second-macro', '', [{ name: basename(path), nr: measured }])
  writeFileSync(`${report}.constants`, 'Uma FOLDED\n')
  writeFileSync(`${second}.constants`, 'Uma MEASURED\n')
  expectFailure(() => run(['report', out, `whole:${path}=${report}`, `whole:${path}=${second}`], repoRoot),
    /^multiple constant inventories for confluence\/userMacroDeepScan\.groovy: Uma$/)
  assert.equal(readFileSync(out, 'utf8'), original)
})

test('executable-lines preserves a source line shared by two initializers', { skip: !process.env.GROOVY_CP }, t => {
  const dir = scratchDir()
  t.after(() => rmSync(dir, { recursive: true, force: true }))
  const path = join(dir, 'Fields.groovy')
  writeFileSync(path, [
    'class Fields {',
    '    static final String A = "a" + "b"; static final String B = System.lineSeparator()',
    '    static final String C = "c" + "d"',
    '}',
  ].join('\n'))
  const result = spawnSync('java', ['-cp', process.env.GROOVY_CP, 'groovy.ui.GroovyMain',
    join(repoRoot, 'tools', 'executable-lines.groovy'), path], { encoding: 'utf8' })
  assert.ifError(result.error)
  assert.equal(result.status, 0, result.stderr)
  assert.deepEqual(result.stdout.trim().split(/\r?\n/), ['2 static Fields', '3 static Fields field=C'])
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

function copyGeneratedCoverageInputs(root) {
  cpSync(join(repoRoot, 'shared'), join(root, 'shared'), { recursive: true })
  const paths = new Set([
    ...ENDPOINTS.flatMap(({ template, output }) => [template, output]),
    ...CUTS.map(({ output }) => output),
  ])
  for (const path of paths) cpSync(join(repoRoot, path), join(root, path))
}

test('refuses to report against generated files the sources no longer produce', () => {
  const root = scratchDir()
  try {
    copyGeneratedCoverageInputs(root)
    const stale = ENDPOINTS[1].output
    writeFileSync(join(root, stale), `${readFileSync(join(root, stale), 'utf8')}// hand edit\n`)
    expectFailure(() => run(['report', join(root, 'out.xml'), `${stale}=none`], root, () => {}),
      /^stale, regenerate and measure again: dist\/confluence\/confluenceDCspaceConfig\.groovy$/)
  } finally {
    rmSync(root, { recursive: true, force: true })
  }
})

test('lists the generated endpoints with their templates', () => {
  const log = []
  run(['endpoints'], repoRoot, message => log.push(message))
  assert.deepEqual(log, ENDPOINTS.map(endpoint => `${endpoint.template} ${endpoint.output}`))
  expectFailure(() => run(['endpoints', 'extra'], repoRoot), /^usage/)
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
    const toolLine = readFileSync(join(repoRoot, 'tools/executable-lines.groovy'), 'utf8').split('\n')
      .findIndex(text => text.trim() === 'return null') + 1
    writeFileSync(jacoco, JACOCO.replace(/LINE_\w+/g, '1').replace('TOOL_LINE', toolLine))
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

test('validates whole report identity before mapping it to maintained source', () => {
  const dir = scratchDir()
  try {
    const report = join(dir, 'out.xml')
    const input = join(dir, 'whole.xml')
    const tag = `whole:${JIRA.output}=${input}`
    const reportFor = (name, pkg = '', lines = '<line nr="1" mi="1" ci="0"/>') =>
      `<report><package name="${pkg}"><sourcefile name="${name}">${lines}</sourcefile></package></report>`
    for (const xml of ['<report/>', reportFor('other.groovy'), reportFor('jiraDCprojectConfig.groovy', 'other'),
      reportFor('jiraDCprojectConfig.groovy', '', '')]) {
      writeFileSync(input, xml)
      expectFailure(() => run(['report', report, tag], repoRoot), /expected only the measured source/)
    }
    const jira = buildAll(repoRoot).find(result => result.output === JIRA.output)
    const { end } = blockRange(jira.text.split('\n'), JIRA)
    const hit = lineWhere(jira, end + 1, Infinity, text => text.startsWith('return '))
    writeFileSync(input, reportFor('jiraDCprojectConfig.groovy', '', `<line nr="${hit}" mi="0" ci="1"/>`))
    expectFailure(() => run(['report', report, `whole:dist/unknown.groovy=${input}`], repoRoot), /unknown whole endpoint/)
    run(['report', report, tag], repoRoot, () => {})
    const { path, line } = jira.origins[hit - 1]
    assert.ok(readFileSync(report, 'utf8').includes(`<file path="${path}">\n    <lineToCover lineNumber="${line}" covered="true"/>`))
  } finally {
    rmSync(dir, { recursive: true, force: true })
  }
})

test('maps whole standalone endpoint lines beyond its offline cut', () => {
  const dir = scratchDir()
  try {
    const path = 'confluence/userMacroDeepScan.groovy'
    const cut = CUTS.find(entry => entry.output === path)
    const lines = readFileSync(join(repoRoot, path), 'utf8').split('\n')
    const { end } = blockRange(lines, cut)
    const line = lines.findIndex((text, index) => index >= end && text.startsWith('userMacros(httpMethod:')) + 1
    assert.ok(line > end)
    const input = join(dir, 'whole.xml')
    const output = join(dir, 'out.xml')
    writeFileSync(input, `<report><package name=""><sourcefile name="userMacroDeepScan.groovy"><line nr="${line}" mi="0" ci="1"/></sourcefile></package></report>`)
    run(['report', output, `whole:${path}=${input}`], repoRoot, () => {})
    assert.ok(readFileSync(output, 'utf8').includes(`<file path="${path}">\n    <lineToCover lineNumber="${line}" covered="true"/>`))
    expectFailure(() => run(['report', output, `whole:other/userMacroDeepScan.groovy=${input}`], repoRoot), /unknown whole endpoint/)
  } finally {
    rmSync(dir, { recursive: true, force: true })
  }
})

test('maps whole Structure Doctor reports to the controller and separately compiled modules', () => {
  const dir = scratchDir()
  const output = 'dist/structuredoctor/structureIssueDoctor.groovy'
  const controller = 'jira/structureIssueDoctor.groovy'
  const module = 'jira/structuredoctor/LiveJiraGateway.groovy'
  const marker = 'if (actor == null) return ReadResult.failed'
  const moduleMarker = 'return ReadResult.unavailable(\'The batched Jira relationship API'
  const find = (path, text) => {
    const number = readFileSync(join(repoRoot, path), 'utf8').split('\n').findIndex(line => line.includes(text)) + 1
    assert.ok(number > 0, `missing ${text} in ${path}`)
    return number
  }
  const line = (nr, hit) => `<line nr="${nr}" mi="${Number(!hit)}" ci="${Number(hit)}"/>`
  const reportFor = (source, pkg, lines) => `<report><package name="${pkg}"><sourcefile name="${source}">${lines}</sourcefile></package></report>`
  try {
    const whole = join(dir, 'doctor.xml')
    const standalone = join(dir, 'module.xml')
    const report = join(dir, 'coverage.xml')
    writeFileSync(whole, reportFor('structureIssueDoctor.groovy', '',
      line(find(output, marker), true) + line(find(output, moduleMarker), false)))
    writeFileSync(standalone, reportFor('LiveJiraGateway.groovy', 'structuredoctor', line(find(module, moduleMarker), true)))
    run(['report', report, `whole:${output}=${whole}`, standalone], repoRoot, () => {})
    const xml = readFileSync(report, 'utf8')
    for (const [file, text] of [[controller, marker], [module, moduleMarker]]) {
      assert.ok(xml.includes(`<file path="${file}">\n    <lineToCover lineNumber="${find(file, text)}" covered="true"/>`))
    }
    assert.ok(!xml.includes(`<file path="${output}">`))

    writeFileSync(whole, reportFor('structureIssueDoctor.groovy', '', line(1, true)))
    expectFailure(() => run(['report', report, `whole:${output}=${whole}`], repoRoot, () => {}),
      /unmapped Structure Doctor coverage line: 1/)
    assert.equal(readFileSync(report, 'utf8'), xml)
  } finally {
    rmSync(dir, { recursive: true, force: true })
  }
})

test('refuses Structure Doctor coverage if a maintained bundle module is missing', () => {
  const root = scratchDir()
  try {
    copyGeneratedCoverageInputs(root)
    const controller = 'jira/structureIssueDoctor.groovy'
    const bundle = 'dist/structuredoctor/structureIssueDoctor.groovy'
    const modules = 'jira/structuredoctor'
    cpSync(join(repoRoot, controller), join(root, controller))
    cpSync(join(repoRoot, bundle), join(root, bundle))
    cpSync(join(repoRoot, modules), join(root, modules), { recursive: true })
    const nr = readFileSync(join(root, bundle), 'utf8').split('\n')
      .findIndex(line => line.includes('if (actor == null) return ReadResult.failed')) + 1
    assert.ok(nr > 0)
    const input = join(root, 'doctor.xml')
    const output = join(root, 'out.xml')
    writeFileSync(input, `<report><package name=""><sourcefile name="structureIssueDoctor.groovy"><line nr="${nr}" mi="0" ci="1"/></sourcefile></package></report>`)
    const argv = ['report', output, `whole:${bundle}=${input}`]
    const errors = []
    assert.equal(main(argv, root, () => {}, error => errors.push(error)), 0)
    const published = readFileSync(output, 'utf8')
    assert.match(published, /<file path="jira\/structureIssueDoctor\.groovy">/)

    rmSync(join(root, modules, 'LiveJiraGateway.groovy'))
    assert.equal(main(argv, root, () => {}, error => errors.push(error)), 1)
    assert.deepEqual(errors, ['config coverage failed: cannot map Structure Doctor coverage: Expected 38 Structure Doctor modules, found 37'])
    assert.equal(readFileSync(output, 'utf8'), published)
  } finally {
    rmSync(root, { recursive: true, force: true })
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

test('the command line lists the endpoint pairs on stdout', () => {
  const result = spawnSync(process.execPath, [tool, 'endpoints'], { cwd: repoRoot, encoding: 'utf8' })
  assert.ifError(result.error)
  assert.equal(result.status, 0)
  assert.equal(result.stderr, '')
  assert.equal(result.stdout, ENDPOINTS.map(({ template, output }) => `${template} ${output}\n`).join(''))
})

test('the command line reports a failure on stderr with exit code 1', () => {
  const failed = spawnSync(process.execPath, [tool, 'bogus'], { cwd: repoRoot, encoding: 'utf8' })
  assert.ifError(failed.error)
  assert.equal(failed.status, 1)
  assert.equal(failed.stdout, '')
  assert.match(failed.stderr, /config coverage failed: usage/)
})
