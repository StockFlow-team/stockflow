import { copyFile, cp, mkdir, rm } from 'node:fs/promises'
import { join } from 'node:path'

const web = join(import.meta.dirname, '../../web/dist')
const renderer = join(import.meta.dirname, '../dist/renderer')

// Turbo builds Web first. Only ship its entry point and bundled assets.
await rm(renderer, { recursive: true, force: true })
await mkdir(renderer, { recursive: true })
await copyFile(join(web, 'index.html'), join(renderer, 'index.html'))
await cp(join(web, 'assets'), join(renderer, 'assets'), { recursive: true })
