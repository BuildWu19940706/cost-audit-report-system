#!/usr/bin/env node
/**
 * 跨目录安全发现并执行 node --test 的轻量脚本。
 *
 * 覆盖 src/utils、src/shared、src/domains 下的 *.test.ts；目录尚不存在时静默跳过，
 * 避免 shell glob 空匹配导致命令失败（shared/domains 在 Wave 4 迁移前尚不存在）。
 */
import { existsSync, readdirSync, statSync } from 'node:fs'
import { join, relative } from 'node:path'
import { fileURLToPath } from 'node:url'
import { spawnSync } from 'node:child_process'

const frontendRoot = join(fileURLToPath(import.meta.url), '..', '..')
const roots = ['src/utils', 'src/shared', 'src/domains']

function collectTestFiles(dir) {
  const full = join(frontendRoot, dir)
  if (!existsSync(full)) return []
  const result = []
  const walk = (d) => {
    for (const entry of readdirSync(d)) {
      const p = join(d, entry)
      if (statSync(p).isDirectory()) walk(p)
      else if (entry.endsWith('.test.ts')) result.push(relative(frontendRoot, p))
    }
  }
  walk(full)
  return result
}

const files = roots.flatMap(collectTestFiles)

if (files.length === 0) {
  console.log('未发现任何 *.test.ts，跳过测试（0 个用例）')
  process.exit(0)
}

console.log(`发现 ${files.length} 个测试文件：\n  ${files.join('\n  ')}`)
const result = spawnSync(process.execPath, ['--test', ...files], {
  stdio: 'inherit',
  cwd: frontendRoot
})
process.exit(result.status ?? 1)
