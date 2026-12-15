import { readFile } from 'node:fs/promises'
import { join } from 'node:path'
import { app, BrowserWindow, dialog, Menu, protocol, session } from 'electron'
import { APP_ORIGIN, createTransport } from './transport.js'

protocol.registerSchemesAsPrivileged([{
  scheme: 'stockflow',
  privileges: { standard: true, secure: true, supportFetchAPI: true, corsEnabled: true },
}])

const contentPolicy = [
  "default-src 'none'",
  "script-src 'self'",
  "style-src 'self' 'unsafe-inline'", // Material UI injects styles via Emotion.
  "img-src 'self' data:",
  "connect-src 'self'",
  "base-uri 'none'",
  "form-action 'none'",
  "frame-ancestors 'none'",
].join('; ')

async function serveAsset(path: string) {
  const index = path === '/' || path === '/index.html'
  if (!index && !/^\/assets\/[\w-]+\.(js|css)$/.test(path)) {
    return new Response(null, { status: 404 })
  }

  const name = index ? 'index.html' : path.slice(1)
  const mime = index ? 'text/html' : path.endsWith('.js') ? 'text/javascript' : 'text/css'
  const file = await readFile(join(import.meta.dirname, 'renderer', name))
  return new Response(file, {
    headers: {
      'Content-Type': `${mime}; charset=utf-8`,
      'Content-Security-Policy': contentPolicy,
      'X-Content-Type-Options': 'nosniff',
      'Referrer-Policy': 'no-referrer',
    },
  })
}

function showStartupError() {
  dialog.showErrorBox('StockFlow', 'No se pudo abrir StockFlow. Revisa la instalación y la configuración de la aplicación.')
  app.quit()
}

async function start() {
  const environment = process.env.STOCKFLOW_DESKTOP_ENV ?? (app.isPackaged ? 'qa' : 'local')
  const localOrigin = !app.isPackaged && environment === 'local'
    ? (await import('./development/loopback.js')).origin
    : undefined
  const api = createTransport(environment, fetch, localOrigin)
  const local = session.fromPartition('stockflow', { cache: false })
  local.setPermissionRequestHandler((_contents, _permission, respond) => respond(false))
  local.setPermissionCheckHandler(() => false)
  local.on('will-download', event => event.preventDefault())

  local.protocol.handle('stockflow', async request => {
    if (!request.url.startsWith(`${APP_ORIGIN}/`)) {
      return new Response(null, { status: 403 })
    }

    const { pathname } = new URL(request.url)
    try {
      if (pathname.startsWith('/api/')) return await api(request)
      if (request.method === 'GET') return await serveAsset(pathname)
      return new Response(null, { status: 405 })
    } catch {
      return new Response(null, { status: 500 })
    }
  })

  Menu.setApplicationMenu(null)
  const window = new BrowserWindow({
    width: 1280,
    height: 840,
    minWidth: 900,
    minHeight: 640,
    backgroundColor: '#F5F7FB',
    icon: join(app.getAppPath(), 'resources', 'icon.png'),
    show: false,
    webPreferences: {
      session: local,
      nodeIntegration: false,
      contextIsolation: true,
      sandbox: true,
      webSecurity: true,
      devTools: !app.isPackaged,
      spellcheck: false,
    },
  })

  window.webContents.setWindowOpenHandler(() => ({ action: 'deny' }))
  window.webContents.on('will-frame-navigate', event => event.preventDefault())
  window.webContents.on('will-redirect', event => event.preventDefault())
  window.webContents.on('render-process-gone', showStartupError)
  window.once('ready-to-show', () => window.show())
  await window.loadURL(`${APP_ORIGIN}/`)
}

app.setAppUserModelId('com.stockflow.desktop')
app.on('window-all-closed', () => app.quit())
app.whenReady().then(start).catch(showStartupError)
