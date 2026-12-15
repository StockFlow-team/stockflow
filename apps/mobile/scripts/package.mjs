import { spawnSync } from 'node:child_process'
import { copyFile, mkdir } from 'node:fs/promises'
import { join } from 'node:path'
import metadata from '../package.json' with { type: 'json' }

const root = join(import.meta.dirname, '..')
const android = join(root, 'android')
const windows = process.platform === 'win32'
const env = { ...process.env }

if (!env.ANDROID_HOME && !env.ANDROID_SDK_ROOT && windows && env.LOCALAPPDATA) {
  env.ANDROID_HOME = join(env.LOCALAPPDATA, 'Android', 'Sdk')
}

const result = spawnSync(windows ? 'gradlew.bat :app:assembleDebug' : 'sh ./gradlew :app:assembleDebug', {
  cwd: android,
  shell: true,
  stdio: 'inherit',
  env,
})

if (result.error) throw result.error
if (result.status !== 0) process.exit(result.status ?? 1)

const release = join(root, 'release')
const apk = join(release, `StockFlow-${metadata.version}-qa.apk`)
await mkdir(release, { recursive: true })
await copyFile(join(android, 'app/build/outputs/apk/debug/app-debug.apk'), apk)
console.log(apk)
