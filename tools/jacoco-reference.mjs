// This is a comparison tool, not the Sonar import. Supply a complete reference
// class directory from a single build, not a JaCoCo class dump. The same class
// bytes must be used by each suite. JaCoCo merges the original probes, never
// the counts from separate XML reports.
import { execFileSync } from 'node:child_process'
import { isAbsolute } from 'node:path'

const classRow = /^\s*(?:\d+\s+){5}class 0x([0-9a-f]{16})\s+(\S+)\s*$/
const probeRow = /^([0-9a-f]{16})\s+\d+ of\s+\d+\s+(\S+)\s*$/

function rows(output, pattern, heading) {
  return output.split(/\r?\n/).filter(line => line.trim() && !heading.test(line)).map(line => {
    const match = pattern.exec(line)
    if (!match) throw new Error(`Unexpected JaCoCo output: ${line}`)
    return match.slice(1)
  })
}

function referenceReport([java, cli, classes, output, ...runs]) {
  if (!java || !cli || !classes || !output || !runs.length) {
    throw new Error('Usage: jacoco-reference.mjs <absolute-java> <jacoco-cli.jar> <class-directory> <report.xml> <run.exec>...')
  }
  if (!isAbsolute(java)) throw new Error('Supply the absolute path to the JDK java executable')
  const jacoco = (...args) => execFileSync(java, ['-jar', cli, ...args], { encoding: 'utf8', maxBuffer: 16 * 1024 * 1024 })
  const ids = new Map()
  for (const [id, name] of rows(jacoco('classinfo', classes), classRow, /^\s*INST\s/)) {
    const previous = ids.get(name)
    if (previous && previous !== id) throw new Error(`${name}: multiple reference class ids (${previous}, ${id})`)
    ids.set(name, id)
  }
  if (!ids.size) throw new Error('No reference classes found')

  const outsideReference = new Set()
  const probeHeading = /^(?:\[INFO\] Loading exec file |CLASS ID\s|Session ")/
  for (const [id, name] of rows(jacoco('execinfo', ...runs), probeRow, probeHeading)) {
    const reference = ids.get(name)
    if (!reference) outsideReference.add(name)
    else if (reference !== id) throw new Error(`${name}: execution class id ${id} differs from reference ${reference}`)
  }
  // JVM-generated Groovy call-site classes can appear only in execution data.
  // They do not own any sources in this precompiled reference. Report that
  // scope explicitly rather than treating them as measured production classes.
  console.log(`Reference classes: ${ids.size}; execution-only class names outside reference: ${outsideReference.size}`)
  console.log(jacoco('report', ...runs, '--classfiles', classes, '--xml', output).trimEnd())
}

try {
  referenceReport(process.argv.slice(2))
} catch (error) {
  console.error(`Reference coverage: ${error.message}`)
  process.exitCode = 1
}
