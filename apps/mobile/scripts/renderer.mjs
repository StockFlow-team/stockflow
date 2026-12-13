import { cp, readFile, rm, writeFile } from 'node:fs/promises'
import { join } from 'node:path'
import { strict as assert } from 'node:assert'
import config from '../capacitor.config.json' with { type: 'json' }

const web = join(import.meta.dirname, '../../web/dist')
const mobile = join(import.meta.dirname, '../dist')
const assets = join(mobile, 'assets')

assert.equal(config.appId, 'com.stockflow.mobile')
assert.equal(config.webDir, 'dist')
assert.equal(config.loggingBehavior, 'none')
assert.deepEqual(config.server, { hostname: 'localhost', androidScheme: 'https', cleartext: false })
assert.equal(config.android.allowMixedContent, false)
assert.equal(config.android.webContentsDebuggingEnabled, false)
assert.equal(config.plugins.CapacitorHttp.disabled, true)
assert.equal(config.plugins.CapacitorCookies.disabled, true)

// Install the native adapter before the same Vite entry point used by Web.
const html = await readFile(join(web, 'index.html'), 'utf8')
assert.match(html, /<head>[\s\S]*<script type="module"/)
const policy = "default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; base-uri 'none'; form-action 'none'"
const entry = html.replace('<head>', `<head>
    <meta http-equiv="Content-Security-Policy" content="${policy}" />
    <script type="module" src="/transport.js"></script>`)

await rm(assets, { recursive: true, force: true })
await cp(join(web, 'assets'), assets, { recursive: true })
await writeFile(join(mobile, 'index.html'), entry)
