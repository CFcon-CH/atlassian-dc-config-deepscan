import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { mkdtempSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { test } from 'node:test'
import { fileURLToPath } from 'node:url'

const repo = fileURLToPath(new URL('../../', import.meta.url))

test('SpaceInfo registers and serves strict platform contracts in isolated namespace profiles', {
  skip: !process.env.GROOVY_CP || process.platform === 'win32' ? 'requires a Linux Groovy/Java toolchain' : false,
}, t => {
  const dir = mkdtempSync(join(tmpdir(), 'spaceinfo-platform-'))
  t.after(() => rmSync(dir, { force: true, recursive: true }))
  const result = spawnSync('bash', ['tools/tests/spaceinfo-platform.sh', join(dir, 'run')], {
    cwd: repo, encoding: 'utf8', timeout: 180_000,
  })
  assert.equal(result.status, 0, result.error?.message || result.stderr || result.stdout)
  for (const profile of ['javax', 'jakarta', 'both', 'no-sal']) {
    assert.ok(result.stdout.includes(`SpaceInfo platform contracts passed: ${profile}\n`), result.stdout)
  }
})