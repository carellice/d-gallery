import { createServer as createHttp, type IncomingMessage, type ServerResponse } from 'node:http'
import { createServer as createHttps } from 'node:https'
import { createReadStream, existsSync, readFileSync, statSync } from 'node:fs'
import { statfs } from 'node:fs/promises'
import { pipeline } from 'node:stream'
import { basename, extname, join, normalize } from 'node:path'
import { promisify } from 'node:util'
import { gzip } from 'node:zlib'
import type { State } from '../../shared/media.ts'
import * as data from './db.ts'
import * as accounts from './accounts.ts'
import * as faces from './faces.ts'
import * as media from './media.ts'
import * as vault from './vault.ts'

const PORT = Number(process.env.PORT ?? 8080)
const HTTPS_PORT = Number(process.env.HTTPS_PORT ?? 8443)
const publicDir = process.env.PUBLIC_DIR ?? join(import.meta.dirname, '..', 'public')
const certDir = join(data.dataDir, 'certs')
// The version the updater compares with GitHub: bump it in package.json to release.
const VERSION = JSON.parse(readFileSync(join(import.meta.dirname, '..', 'package.json'), 'utf8')).version as string

// Node runs this file with type stripping: no enums, namespaces or parameter properties.
class HttpError extends Error {
  status: number
  constructor(status: number, message: string) {
    super(message)
    this.status = status
  }
}

// --- helpers ---------------------------------------------------------------------------------

function json(res: ServerResponse, status: number, body: unknown) {
  const text = JSON.stringify(body)
  res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' })
  res.end(text)
}

async function readBody(req: IncomingMessage, limit = 4 * 1024 * 1024): Promise<Buffer> {
  const chunks: Buffer[] = []
  let size = 0
  for await (const chunk of req) {
    size += (chunk as Buffer).length
    if (size > limit) throw new HttpError(413, 'Richiesta troppo grande')
    chunks.push(chunk as Buffer)
  }
  return Buffer.concat(chunks)
}

async function readJson<T>(req: IncomingMessage): Promise<T> {
  const body = await readBody(req)
  try {
    return JSON.parse(body.toString('utf8')) as T
  } catch {
    throw new HttpError(400, 'Richiesta non valida')
  }
}

function cookies(req: IncomingMessage): Record<string, string> {
  const out: Record<string, string> = {}
  for (const part of (req.headers.cookie ?? '').split(';')) {
    const [k, ...v] = part.trim().split('=')
    if (k) out[k] = decodeURIComponent(v.join('='))
  }
  return out
}

const secure = (req: IncomingMessage) =>
  (req.socket as { encrypted?: boolean }).encrypted === true || req.headers['x-forwarded-proto'] === 'https'

// --- auth: one account per person, each with its own data -----------------------------------

const SESSION = 'dgallery_session'

const sessionUser = (req: IncomingMessage) => accounts.sessionUser(cookies(req)[SESSION])

function startSession(req: IncomingMessage, res: ServerResponse, userId: number) {
  const token = accounts.startSession(userId)
  const flags = `Path=/; HttpOnly; SameSite=Lax; Max-Age=${60 * 60 * 24 * 400}${secure(req) ? '; Secure' : ''}`
  res.setHeader('Set-Cookie', `${SESSION}=${token}; ${flags}`)
}

function clearSession(res: ServerResponse) {
  res.setHeader('Set-Cookie', `${SESSION}=; Path=/; HttpOnly; SameSite=Lax; Max-Age=0`)
}

/** Account mistakes (name taken, short password...) reach the user as they are. */
function accountCall(work: () => void) {
  try {
    work()
  } catch (e) {
    if (e instanceof accounts.AccountError) throw new HttpError(400, e.message)
    throw e
  }
}

// --- static files ----------------------------------------------------------------------------

const types: Record<string, string> = {
  '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8',
  '.json': 'application/json', '.webmanifest': 'application/manifest+json', '.png': 'image/png', '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg', '.webp': 'image/webp', '.svg': 'image/svg+xml', '.ttf': 'font/ttf', '.woff2': 'font/woff2',
  '.ico': 'image/x-icon', '.crt': 'application/x-x509-ca-cert', '.txt': 'text/plain; charset=utf-8',
}

function sendFile(req: IncomingMessage, res: ServerResponse, file: string, cache: string, type?: string) {
  const { size, mtimeMs } = statSync(file)
  sendBytes(req, res, { size, etag: `"${size.toString(16)}-${mtimeMs.toString(16)}"`, read: (start, end) => createReadStream(file, { start, end }) },
    cache, type ?? types[extname(file).toLowerCase()] ?? 'application/octet-stream')
}

/** Sends a file, with HTTP ranges ("bytes=start-end") so videos can be sought and Safari can play them. */
function sendBytes(req: IncomingMessage, res: ServerResponse, { size, etag, read }: { size: number; etag: string; read: (start: number, end: number) => NodeJS.ReadableStream }, cache: string, type: string) {
  const headers = {
    'Content-Type': type,
    'Cache-Control': cache,
    'Accept-Ranges': 'bytes',
    'X-Content-Type-Options': 'nosniff',
    ETag: etag,
  }
  const range = /^bytes=(\d*)-(\d*)$/.exec(req.headers.range ?? '')
  if (range && (range[1] || range[2])) {
    let start = range[1] ? Number(range[1]) : size - Number(range[2])
    let end = range[1] && range[2] ? Number(range[2]) : size - 1
    start = Math.max(0, start)
    end = Math.min(end, size - 1)
    if (start > end) {
      res.writeHead(416, { 'Content-Range': `bytes */${size}` })
      res.end()
      return
    }
    res.writeHead(206, { ...headers, 'Content-Range': `bytes ${start}-${end}/${size}`, 'Content-Length': end - start + 1 })
    if (req.method === 'HEAD') res.end()
    else send(read(start, end), res)
    return
  }
  if (req.headers['if-none-match'] === etag) {
    res.writeHead(304)
    res.end()
    return
  }
  res.writeHead(200, { ...headers, 'Content-Length': size })
  if (req.method === 'HEAD') res.end()
  else send(read(0, size - 1), res)
}

/** A client that goes away or a disk error ends this answer, not the server. */
const send = (from: NodeJS.ReadableStream, res: ServerResponse) => pipeline(from, res, () => {})

function serveStatic(req: IncomingMessage, res: ServerResponse, path: string) {
  const clean = normalize(decodeURIComponent(path)).replace(/^([/\\])+/, '')
  const file = join(publicDir, clean)
  if (file.startsWith(publicDir) && clean && existsSync(file) && statSync(file).isFile()) {
    const immutable = clean.startsWith('assets')
    sendFile(req, res, file, immutable ? 'public, max-age=31536000, immutable' : 'no-cache')
    return
  }
  // Single page app: every other path gets the shell.
  sendFile(req, res, join(publicDir, 'index.html'), 'no-cache')
}

// --- API -------------------------------------------------------------------------------------

type Handler = (req: IncomingMessage, res: ServerResponse, params: string[], url: URL, user: accounts.User) => Promise<void> | void
const routes: [string, RegExp, Handler][] = []
const route = (method: string, pattern: string, handler: Handler) =>
  routes.push([method, new RegExp('^' + pattern.replace(/:\w+/g, '([^/]+)') + '$'), handler])

route('GET', '/api/session', (req, res) => {
  const user = sessionUser(req)
  json(res, 200, { loggedIn: user != null, username: user?.username ?? null, version: VERSION, invite: Boolean(process.env.INVITE_CODE?.trim()) })
})

route('POST', '/api/register', async (req, res) => {
  const { username, password, invite } = await readJson<{ username?: string; password?: string; invite?: string }>(req)
  accountCall(() => {
    const user = accounts.register(String(username ?? ''), String(password ?? ''), String(invite ?? ''))
    startSession(req, res, user.id)
    json(res, 200, { username: user.username })
  })
})

route('POST', '/api/login', async (req, res) => {
  const { username, password } = await readJson<{ username?: string; password?: string }>(req)
  const user = accounts.login(String(username ?? ''), String(password ?? ''))
  if (!user) {
    await new Promise((r) => setTimeout(r, 800))
    throw new HttpError(401, 'Nome utente o password sbagliati')
  }
  startSession(req, res, user.id)
  json(res, 200, { username: user.username })
})

route('POST', '/api/logout', (req, res) => {
  const token = cookies(req)[SESSION]
  if (token) accounts.endSession(token)
  clearSession(res)
  json(res, 200, { ok: true })
})

route('POST', '/api/account/password', async (req, res, _p, _u, user) => {
  const { current, password } = await readJson<{ current?: string; password?: string }>(req)
  accountCall(() => accounts.changePassword(user.id, String(current ?? ''), String(password ?? '')))
  json(res, 200, { ok: true })
})

route('POST', '/api/account/delete', async (req, res, _p, _u, user) => {
  const { password } = await readJson<{ password?: string }>(req)
  accountCall(() => accounts.deleteAccount(user.id, String(password ?? '')))
  clearSession(res)
  json(res, 200, { ok: true })
})

const zip = promisify(gzip)

/** The library: all of it, or only what changed since the revision the client already has. */
route('GET', '/api/state', async (req, res, _p, url) => {
  const since = url.searchParams.get('since')
  const { bavail, bsize } = await statfs(data.root())
  // Nothing awaits from here to the end of the read: rows and revision belong together.
  const changed = since ? data.changes(since) : null
  const rows = changed ?? data.rows()
  const state: State = {
    revision: data.revision(), reset: changed == null, items: rows.filter((r) => r.state === 'ok').map(media.item),
    gone: changed ? rows.filter((r) => r.state !== 'ok').map((r) => r.id) : [],
    scanning: media.scanning(), folder: folderName(), free: bavail * bsize, faces: faces.revision(), vault: vault.status().set,
  }
  if (state.items.length < 50 || !/\bgzip\b/.test(String(req.headers['accept-encoding'] ?? ''))) return json(res, 200, state)
  const body = await zip(JSON.stringify(state))
  res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8', 'Content-Encoding': 'gzip', 'Content-Length': body.length, 'Cache-Control': 'no-store' })
  res.end(body)
})

route('POST', '/api/scan', async (_req, res) => {
  await media.scan()
  json(res, 200, { revision: data.revision() })
})

/** What the server has of the photos of a phone, by hash. "ok" means the file is on the disk: see media.check. */
route('POST', '/api/check', async (req, res) => {
  const { hashes } = await readJson<{ hashes?: unknown }>(req)
  if (!Array.isArray(hashes) || hashes.length > 1000 || !hashes.every(media.isHash)) throw new HttpError(400, 'Richiesta non valida')
  const out: Record<string, media.Check> = {}
  for (const hash of hashes) out[hash] = await media.check(hash)
  json(res, 200, out)
})

const whole = (v: string | null) => (v != null && /^\d{1,15}$/.test(v) ? Number(v) : null)

/** The body is the file. ?name&album&size, then &modified from a browser or &date&hash&offset&favorite from the phone. */
route('POST', '/api/upload', async (req, res, _p, url) => {
  const q = url.searchParams
  const hash = q.get('hash')
  if (hash != null && !media.isHash(hash)) throw new HttpError(400, 'Richiesta non valida')
  json(res, 200, await media.upload(req, {
    name: q.get('name') ?? '', album: q.get('album') ?? '', date: whole(q.get('date')), modified: whole(q.get('modified')), hash, size: whole(q.get('size')),
    offset: hash ? whole(q.get('offset')) ?? 0 : 0, favorite: q.get('favorite') === '1',
  }))
})

/** Actions on a list of photos: they answer with the new revision, the client then asks for the changes. */
function action(path: string, work: (rows: data.Row[], body: { on?: boolean }) => void) {
  route('POST', path, async (req, res) => {
    const body = await readJson<{ ids?: unknown; on?: boolean }>(req)
    if (!Array.isArray(body.ids) || !body.ids.every(Number.isInteger)) throw new HttpError(400, 'Richiesta non valida')
    work((body.ids as number[]).map((id) => data.byId(id)).filter((r) => r?.state === 'ok') as data.Row[], body)
    json(res, 200, { revision: data.revision() })
  })
}
const ids = (rows: data.Row[]) => rows.map((r) => r.id)

action('/api/favorite', (rows, { on }) => data.update(ids(rows), { favorite: on ? 1 : 0 }))
action('/api/trash', (rows) => data.update(ids(rows.filter((r) => !r.trashedAt)), { trashedAt: Date.now() }))
action('/api/restore', (rows) => data.update(ids(rows), { trashedAt: 0 }))
action('/api/erase', (rows) => media.erase(ids(rows)))

// The address of a picture carries its hash (?v=), so the browser can keep it forever.
const FOREVER = 'private, max-age=31536000, immutable'

function rowOf(id: string): data.Row {
  const row = data.byId(Number(id))
  if (!row || row.state !== 'ok') throw new HttpError(404, 'Elemento non trovato')
  return row
}

route('GET', '/api/media/:id/thumb', async (req, res, [id]) => {
  const file = await media.thumb(rowOf(id))
  if (!file) throw new HttpError(404, 'Miniatura non disponibile')
  sendFile(req, res, file, FOREVER)
})

route('GET', '/api/media/:id/preview', async (_req, res, [id], url) => {
  const body = await media.preview(rowOf(id), url.searchParams.get('large') === '1' ? 4096 : 2048)
  if (!body) throw new HttpError(404, 'Anteprima non disponibile')
  res.writeHead(200, { 'Content-Type': 'image/jpeg', 'Content-Length': body.length, 'Cache-Control': FOREVER })
  res.end(body)
})

/** What is written in a photo, read now: it takes seconds. */
route('GET', '/api/media/:id/text', async (_req, res, [id]) => {
  const row = rowOf(id)
  const words = row.video ? null : await media.text(row)
  if (!words) throw new HttpError(404, 'Questa foto non si può leggere')
  json(res, 200, words)
})

/** The original, byte by byte. */
route('GET', '/api/media/:id/file', (req, res, [id], url) => {
  const row = rowOf(id)
  const file = media.fileOf(row)
  if (!file) throw new HttpError(404, 'Il file non è più sul server')
  if (url.searchParams.has('download')) res.setHeader('Content-Disposition', `attachment; filename*=UTF-8''${encodeURIComponent(basename(file))}`)
  sendFile(req, res, file, FOREVER, media.types[extname(file).toLowerCase()])
})

// --- people and animals ----------------------------------------------------------------------------

/** With ?phone also what a phone needs to go on by itself: how each group looks, and the photos already looked at. */
route('GET', '/api/faces', (_req, res, _p, url) => json(res, 200, faces.list(url.searchParams.has('phone'))))

/** What a phone found in some photos, [{ id, faces: [{ animal, name, box, vector }] }]. */
route('POST', '/api/faces', async (req, res) => {
  const photos = faces.parse((await readJson<{ photos?: unknown }>(req)).photos)
  if (!photos) throw new HttpError(400, 'Richiesta non valida')
  faces.add(photos)
  json(res, 200, { revision: faces.revision() })
})

route('POST', '/api/faces/clear', (_req, res) => {
  faces.clear()
  json(res, 200, { revision: faces.revision() })
})

route('POST', '/api/faces/:id/name', async (req, res, [id]) => {
  const stays = faces.rename(Number(id), faces.nameOf((await readJson<{ name?: unknown }>(req)).name))
  if (stays == null) throw new HttpError(404, 'Non c’è più: aggiorna la pagina')
  json(res, 200, { id: stays })
})

route('GET', '/api/media/:id/faces', (_req, res, [id]) => json(res, 200, faces.inPhoto(rowOf(id).id)))

/** A face given to the wrong one: { from, to } moves it to someone known, { from, name } to whoever has that name or to someone new. */
route('POST', '/api/media/:id/faces', async (req, res, [id]) => {
  const { from, to, name } = await readJson<{ from?: unknown; to?: unknown; name?: unknown }>(req)
  if (!Number.isInteger(from) || (to != null && !Number.isInteger(to))) throw new HttpError(400, 'Richiesta non valida')
  const now = faces.move(rowOf(id).id, from as number, (to as number | undefined) ?? null, faces.nameOf(name))
  if (now == null) throw new HttpError(404, 'Non c’è più: aggiorna la pagina')
  json(res, 200, { id: now })
})

const portraits = new Map<string, Buffer>()

/** Never kept by the browser: the photo it comes from may be deleted, or hidden, at any time. */
route('GET', '/api/faces/:id/cover/:media', async (_req, res, [id, photo]) => {
  const row = rowOf(photo)
  const box = faces.boxOf(Number(id), row.id)
  if (!box) throw new HttpError(404, 'Elemento non trovato')
  const key = `${data.currentUserId()}/${row.hash}/${box.join()}`
  let body = portraits.get(key)
  if (!body) {
    const made = await media.portrait(row, box)
    if (!made) throw new HttpError(404, 'Miniatura non disponibile')
    if (portraits.size >= 300) portraits.delete(portraits.keys().next().value!)
    portraits.set(key, body = made)
  }
  res.writeHead(200, { 'Content-Type': 'image/jpeg', 'Content-Length': body.length, 'Cache-Control': 'no-store' })
  res.end(body)
})

// --- protected section -----------------------------------------------------------------------------

const VAULT = 'dgallery_vault'
const vaultOf = (req: IncomingMessage) => vault.opened(cookies(req)[VAULT], cookies(req)[SESSION])

/** The cookie lives as long as the browser, the opening much less: see vault.ts. */
function letIn(req: IncomingMessage, res: ServerResponse, key: Buffer) {
  vault.close(cookies(req)[VAULT])
  const token = vault.enter(key, cookies(req)[SESSION])
  res.setHeader('Set-Cookie', `${VAULT}=${token}; Path=/api/vault; HttpOnly; SameSite=Strict${secure(req) ? '; Secure' : ''}`)
  json(res, 200, { ok: true })
}

route('GET', '/api/vault', (_req, res) => json(res, 200, vault.status()))
route('POST', '/api/vault/setup', async (req, res) => letIn(req, res, await vault.setUp((await readJson<{ pin?: unknown }>(req)).pin)))
route('POST', '/api/vault/open', async (req, res) => {
  const { pin, device, secret } = await readJson<{ pin?: unknown; device?: unknown; secret?: unknown }>(req)
  letIn(req, res, device ? vault.masterWithDevice(device, secret) : await vault.masterWithPin(pin))
})
route('POST', '/api/vault/lock', (req, res) => {
  vault.close(cookies(req)[VAULT])
  res.setHeader('Set-Cookie', `${VAULT}=; Path=/api/vault; HttpOnly; SameSite=Strict; Max-Age=0`)
  json(res, 200, { ok: true })
})
route('POST', '/api/vault/pin', async (req, res) => {
  vaultOf(req)
  const { current, pin } = await readJson<{ current?: unknown; pin?: unknown }>(req)
  letIn(req, res, await vault.changePin(current, pin))
})
route('POST', '/api/vault/device', async (req, res) => {
  const open = vaultOf(req)
  const { name, secret } = await readJson<{ name?: unknown; secret?: unknown }>(req)
  json(res, 200, { id: vault.addDevice(open, name, secret) })
})
route('POST', '/api/vault/device/remove', async (req, res) => {
  vault.removeDevice((await readJson<{ id?: unknown }>(req)).id)
  json(res, 200, { ok: true })
})
/** For who forgot the PIN too: it takes the password of the account, and everything inside is lost. */
route('POST', '/api/vault/destroy', async (req, res, _p, _u, user) => {
  const { password } = await readJson<{ password?: string }>(req)
  accountCall(() => { accounts.confirmPassword(user.id, String(password ?? '')) })
  vault.destroy()
  json(res, 200, { revision: data.revision() })
})
route('GET', '/api/vault/items', (req, res) => json(res, 200, { items: vault.list(vaultOf(req)) }))

/** [ids] of the library for "add", of the section for the others. */
for (const [name, work] of Object.entries({ add: vault.add, restore: vault.restore, erase: vault.erase })) {
  route('POST', `/api/vault/${name}`, async (req, res) => {
    const { ids } = await readJson<{ ids?: unknown }>(req)
    if (!Array.isArray(ids) || !ids.every(Number.isInteger)) throw new HttpError(400, 'Richiesta non valida')
    await vault.during(cookies(req)[VAULT], cookies(req)[SESSION], (open) => work(open, ids.map((id: number) => Math.abs(id))))
    json(res, 200, { revision: data.revision() })
  })
}

route('POST', '/api/vault/upload', async (req, res, _p, url) => {
  const q = url.searchParams
  const hash = q.get('hash')
  if (hash != null && !media.isHash(hash)) throw new HttpError(400, 'Richiesta non valida')
  const about = { name: q.get('name') ?? '', album: q.get('album') ?? '', date: whole(q.get('date')), modified: whole(q.get('modified')), hash, size: whole(q.get('size')) }
  json(res, 200, await vault.during(cookies(req)[VAULT], cookies(req)[SESSION], (open) => vault.receive(open, req, about)))
})

// Nothing of this section stays in the browser.
for (const [name, kind] of [['thumb', 'mini'], ['preview', 'vista']] as const) {
  route('GET', `/api/vault/:id/${name}`, (req, res, [id]) => {
    const open = vaultOf(req)
    const body = vault.image(open, Number(id), kind) ?? vault.image(open, Number(id), 'mini')
    if (!body) throw new HttpError(404, 'Miniatura non disponibile')
    res.writeHead(200, { 'Content-Type': body.toString('latin1', 8, 12) === 'WEBP' ? 'image/webp' : 'image/jpeg', 'Content-Length': body.length, 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff' })
    res.end(body)
  })
}

route('GET', '/api/vault/:id/file', (req, res, [id], url) => {
  const file = vault.original(vaultOf(req), Number(id))
  if (!file) throw new HttpError(404, 'Elemento non trovato')
  if (url.searchParams.has('download')) res.setHeader('Content-Disposition', `attachment; filename*=UTF-8''${encodeURIComponent(file.name)}`)
  sendBytes(req, res, { size: file.size, etag: `"${file.hash}"`, read: file.read }, 'no-store', file.mime)
})

/** The name of the account folder as the user sees it on the server (shown in the options). */
const folderName = () => join(process.env.MEDIA_HOST_DIR ?? data.mediaDir, basename(data.root())).replaceAll('\\', '/')

// --- server ----------------------------------------------------------------------------------

const open = new Set(['/api/session', '/api/register', '/api/login', '/api/logout'])

async function handle(req: IncomingMessage, res: ServerResponse) {
  const url = new URL(req.url ?? '/', 'http://localhost')
  const path = url.pathname
  try {
    if (path === '/certificato' || path === '/dgallery-ca.crt') {
      const ca = join(certDir, 'dgallery-ca.crt')
      if (!existsSync(ca)) throw new HttpError(404, 'HTTPS locale non attivo')
      if (path === '/dgallery-ca.crt') sendFile(req, res, ca, 'no-cache')
      else {
        res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' })
        res.end(certificatePage(req))
      }
      return
    }
    if (path.startsWith('/api/')) {
      const user = sessionUser(req)
      if (!open.has(path) && !user) throw new HttpError(401, 'Accesso richiesto')
      for (const [method, pattern, handler] of routes) {
        const match = pattern.exec(path)
        if (match && (method === req.method || (method === 'GET' && req.method === 'HEAD'))) {
          // Everything the handler reads or writes belongs to the logged in account.
          if (user) await data.withUser(user, () => handler(req, res, match.slice(1), url, user))
          else await handler(req, res, match.slice(1), url, { id: 0, username: '' })
          return
        }
      }
      throw new HttpError(404, 'Non trovato')
    }
    serveStatic(req, res, path)
  } catch (e) {
    const known = e instanceof HttpError || e instanceof media.MediaError
    if (!known) console.error(e)
    if (res.headersSent) return void res.end()
    // An upload refused half way: the rest of the body is not worth reading.
    if (!req.complete) res.setHeader('Connection', 'close')
    json(res, known ? e.status : 500, { error: known ? e.message : 'Errore del server', ...(e instanceof media.MediaError ? e.extra : {}) })
  }
}

/** How to trust the local certificate authority, for the "HTTPS in casa" mode. */
function certificatePage(req: IncomingMessage): string {
  const host = (req.headers.host ?? '').split(':')[0]
  return `<!doctype html><html lang="it"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>D Gallery · certificato</title><style>body{font-family:system-ui,sans-serif;background:#050505;color:#FFFAF0;max-width:560px;margin:auto;padding:24px;line-height:1.5}
a.b{display:inline-block;background:linear-gradient(90deg,#FFD84D,#FFB800);color:#161006;padding:14px 22px;border-radius:99px;text-decoration:none;font-weight:600}li{margin:6px 0}</style></head><body>
<h1>Installa il certificato di D Gallery</h1><p>Serve una volta sola per telefono: dopo, D Gallery si apre in HTTPS e si può installare come app.</p>
<p><a class="b" href="/dgallery-ca.crt">Scarica il certificato</a></p>
<h3>Android</h3><ol><li>Scarica il file qui sopra.</li><li>Impostazioni → Sicurezza e privacy → Altre impostazioni di sicurezza → Installa da memoria → <b>Certificato CA</b>.</li><li>Scegli <i>dgallery-ca.crt</i> e conferma.</li></ol>
<h3>iPhone</h3><ol><li>Apri questa pagina con Safari e scarica il file.</li><li>Impostazioni → Profilo scaricato → Installa.</li><li>Impostazioni → Generali → Info → Impostazioni attendibilità certificati → attiva <i>D Gallery CA</i>.</li></ol>
<p>Poi apri <b>https://${host}:${HTTPS_PORT}</b></p></body></html>`
}

/** Files copied into the folders by hand come in, and the trash loses what is older than 30 days. */
async function scanAll() {
  for (const user of accounts.users()) {
    await data.withUser(user, media.scan).catch((e) => console.error(`Scansione di ${user.username} non riuscita`, e))
  }
}
for (const user of accounts.users()) data.withUser(user, media.sweep)
void scanAll()
setInterval(scanAll, 60 * 60 * 1000)

// Node cuts requests longer than 5 minutes: a long video over a slow connection takes more.
const http = createHttp(handle)
http.requestTimeout = 0
http.listen(PORT, () => console.log(`D Gallery ${VERSION} su http://0.0.0.0:${PORT}`))

const cert = join(certDir, 'server.crt')
const key = join(certDir, 'server.key')
if (existsSync(cert) && existsSync(key)) {
  const https = createHttps({ cert: readFileSync(cert), key: readFileSync(key) }, handle)
  https.requestTimeout = 0
  https.listen(HTTPS_PORT, () => console.log(`D Gallery in HTTPS su https://0.0.0.0:${HTTPS_PORT}`))
}
