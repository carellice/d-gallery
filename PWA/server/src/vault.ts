import { createCipheriv, createDecipheriv, createHash, hkdfSync, randomBytes, randomInt, scrypt } from 'node:crypto'
import { closeSync, createReadStream, createWriteStream, existsSync, mkdirSync, openSync, readdirSync, readFileSync, readSync, renameSync, rmSync, statSync, writeFileSync } from 'node:fs'
import { statfs } from 'node:fs/promises'
import { basename, join } from 'node:path'
import { Transform, type Readable } from 'node:stream'
import { pipeline } from 'node:stream/promises'
import type { Item } from '../../shared/media.ts'
import * as data from './db.ts'
import * as media from './media.ts'

// The protected section of an account. Its files are encrypted on the disk, and nothing here can read them without
// the PIN: a random master key does the work, and the database keeps it only locked, once with the PIN and once with
// the secret of each device that opens the section with a fingerprint or a face. The key is in memory while the
// section is open, for those who hold the token of that opening. Without the PIN there is no way back in.
//
// In <account folder>/.protetti, for each photo or video: "<id>.foto" the file, "<id>.mini" and "<id>.vista" its
// thumbnail and preview, "<id>.dati" its name, date and the rest. The locked key is in the database, in another
// folder: whoever sees the photos over the network share has nothing to try PINs on.

const OPEN_FOR = 5 * 60_000
const FREE_TRIES = 5

type Locked = { salt: string; box: string }
type Device = Locked & { id: string; name: string }
type Keys = { pin: Locked; devices: Device[] }
type Meta = Omit<Item, 'id'>
type Open = { user: number; file: Buffer; seal: Buffer; master: Buffer; items: Map<number, Meta> }

const { MediaError } = media
const dir = () => join(data.root(), '.protetti')
const pathOf = (id: number, kind: 'foto' | 'mini' | 'vista' | 'dati') => join(dir(), `${id}.${kind}`)

// --- keys --------------------------------------------------------------------------------------------

/** AES-256-GCM: nonce, tag, content. Opening it with the wrong key throws. */
function seal(key: Buffer, content: Uint8Array): Buffer {
  const nonce = randomBytes(12)
  const cipher = createCipheriv('aes-256-gcm', key, nonce)
  const body = Buffer.concat([cipher.update(content), cipher.final()])
  return Buffer.concat([nonce, cipher.getAuthTag(), body])
}

function unseal(key: Buffer, sealed: Buffer): Buffer {
  const decipher = createDecipheriv('aes-256-gcm', key, sealed.subarray(0, 12))
  decipher.setAuthTag(sealed.subarray(12, 28))
  return Buffer.concat([decipher.update(sealed.subarray(28)), decipher.final()])
}

const derive = (secret: Buffer, salt: Buffer, use: string) => Buffer.from(hkdfSync('sha256', secret, salt, use, 32))
/** A PIN has few digits: each try costs 64 MB and a good part of a second. */
const stretch = (pin: string, salt: Buffer) => new Promise<Buffer>((resolve, reject) =>
  scrypt(pin, salt, 32, { N: 2 ** 16, r: 8, p: 1, maxmem: 2 ** 27 }, (e, key) => (e ? reject(e) : resolve(key))))

const lockWith = (key: Buffer, salt: Buffer, master: Buffer): Locked => ({ salt: salt.toString('base64'), box: seal(key, master).toString('base64') })
async function lockWithPin(pin: string, master: Buffer) {
  const salt = randomBytes(16)
  return lockWith(await stretch(pin, salt), salt, master)
}

const meta = <T>(key: string): T | null => {
  const row = data.database().prepare('SELECT value FROM meta WHERE key = ?').get(key) as { value: string } | undefined
  return row ? JSON.parse(row.value) as T : null
}
const setMeta = (key: string, value: unknown) =>
  data.database().prepare('INSERT INTO meta (key, value) VALUES (?, ?) ON CONFLICT (key) DO UPDATE SET value = excluded.value').run(key, JSON.stringify(value))
const dropMeta = (key: string) => data.database().prepare('DELETE FROM meta WHERE key = ?').run(key)

const keys = () => meta<Keys>('vault')
function needKeys(): Keys {
  const k = keys()
  if (!k) throw new MediaError(404, 'La sezione protetta non è attiva')
  return k
}

function checkPin(pin: unknown): string {
  if (typeof pin !== 'string' || !/^\d{6,12}$/.test(pin)) throw new MediaError(400, 'Il PIN deve avere da 6 a 12 cifre')
  const line = '01234567890123456789'
  if (/^(\d)\1+$/.test(pin) || line.includes(pin) || [...line].reverse().join('').includes(pin)) throw new MediaError(400, 'PIN troppo facile: evita cifre uguali o in fila')
  return pin
}

/** The master key, with the PIN. After a few mistakes every try has to wait longer, also after a restart. */
export async function masterWithPin(pin: unknown): Promise<Buffer> {
  const { pin: locked } = needKeys()
  const tries = meta<{ count: number; until: number }>('vaultTries') ?? { count: 0, until: 0 }
  const wait = Math.ceil((tries.until - Date.now()) / 1000)
  if (wait > 0) throw new MediaError(429, `Troppi tentativi: riprova tra ${wait < 90 ? `${wait} secondi` : `${Math.ceil(wait / 60)} minuti`}`, { wait })
  // Counted before trying: many tries at the same time don't get a free pass.
  const count = tries.count + 1
  setMeta('vaultTries', { count, until: count < FREE_TRIES ? 0 : Date.now() + Math.min(3600, 30 * 2 ** (count - FREE_TRIES)) * 1000 })
  try {
    const master = unseal(await stretch(String(pin), Buffer.from(locked.salt, 'base64')), Buffer.from(locked.box, 'base64'))
    dropMeta('vaultTries')
    return master
  } catch {
    throw new MediaError(403, 'PIN sbagliato')
  }
}

export function masterWithDevice(id: unknown, secret: unknown): Buffer {
  const device = needKeys().devices.find((d) => d.id === id)
  try {
    return unseal(derive(Buffer.from(String(secret), 'base64'), Buffer.from(device!.salt, 'base64'), 'device'), Buffer.from(device!.box, 'base64'))
  } catch {
    throw new MediaError(403, 'Questo dispositivo non è più riconosciuto: usa il PIN')
  }
}

// --- open and closed ----------------------------------------------------------------------------------

/** An opening belongs to the login that made it: after a logout its token is worth nothing. */
type Opening = { open: Open; session: string; at: number; busy: number }
const tokens = new Map<string, Opening>()
const expired = (t: Opening) => !t.busy && Date.now() - t.at > OPEN_FOR

/** Opens the section with the key that the functions below give, and answers with a token. */
export function enter(master: Buffer, session: string): string {
  const user = data.currentUserId()
  let open = [...tokens.values()].find((t) => t.open.user === user)?.open
  if (!open) {
    const salt = Buffer.alloc(0)
    open = { user, master, file: derive(master, salt, 'file'), seal: derive(master, salt, 'seal'), items: new Map() }
    for (const name of existsSync(dir()) ? readdirSync(dir()) : []) {
      if (!name.endsWith('.dati')) continue
      try {
        open.items.set(Number(basename(name, '.dati')), JSON.parse(unseal(open.seal, readFileSync(join(dir(), name))).toString()) as Meta)
      } catch (e) {
        console.error(`Sezione protetta: ${name} non si legge`, (e as Error).message)
      }
    }
  }
  const token = randomBytes(32).toString('hex')
  tokens.set(token, { open, session, at: Date.now(), busy: 0 })
  return token
}

function find(token: string | undefined, session: string): Opening {
  const found = token ? tokens.get(token) : undefined
  if (!found || found.open.user !== data.currentUserId() || found.session !== session || expired(found)) throw new MediaError(423, 'La sezione protetta è chiusa')
  found.at = Date.now()
  return found
}

/** The open section, for who holds its token; being used keeps it open. */
export const opened = (token: string | undefined, session: string): Open => find(token, session).open

/** The same for a job that may take longer than the section stays open by itself: a large video, many photos. */
export async function during<T>(token: string | undefined, session: string, work: (open: Open) => Promise<T>): Promise<T> {
  const found = find(token, session)
  found.busy++
  try {
    return await work(found.open)
  } finally {
    found.busy--
    found.at = Date.now()
  }
}

export const close = (token: string | undefined) => { if (token) tokens.delete(token) }
const closeAll = () => { for (const [token, t] of tokens) if (t.open.user === data.currentUserId()) tokens.delete(token) }
setInterval(() => { for (const [token, t] of tokens) if (expired(t)) tokens.delete(token) }, 60_000).unref()

/** What anybody logged in may know: that the section exists. Not how many photos it has. */
export const status = () => ({ set: keys() != null, devices: keys()?.devices.map((d) => d.id) ?? [] })

export async function setUp(pin: unknown): Promise<Buffer> {
  const good = checkPin(pin)
  if (keys()) throw new MediaError(409, 'La sezione protetta è già attiva')
  const master = randomBytes(32)
  const locked = await lockWithPin(good, master)
  if (keys()) throw new MediaError(409, 'La sezione protetta è già attiva')
  setMeta('vault', { pin: locked, devices: [] } satisfies Keys)
  return master
}

/** Whoever was inside is out: the new PIN may be there because somebody knew the old one. */
export async function changePin(current: unknown, pin: unknown): Promise<Buffer> {
  const good = checkPin(pin)
  const master = await masterWithPin(current)
  const locked = await lockWithPin(good, master)
  setMeta('vault', { ...needKeys(), pin: locked } satisfies Keys)
  closeAll()
  return master
}

/** A device that will open the section by itself, after its own fingerprint or face check. [secret] never stays here. */
export function addDevice(open: Open, name: unknown, secret: unknown): string {
  const bytes = Buffer.from(String(secret), 'base64')
  if (bytes.length !== 32) throw new MediaError(400, 'Richiesta non valida')
  const salt = randomBytes(16)
  const id = randomBytes(8).toString('hex')
  const now = needKeys()
  setMeta('vault', { ...now, devices: [...now.devices, { id, name: String(name ?? '').slice(0, 60), ...lockWith(derive(bytes, salt, 'device'), salt, open.master) }].slice(-20) } satisfies Keys)
  return id
}

export function removeDevice(id: unknown) {
  const now = needKeys()
  setMeta('vault', { ...now, devices: now.devices.filter((d) => d.id !== id) } satisfies Keys)
}

/** The key and the files go away: nobody can bring these photos back. */
export function destroy() {
  closeAll()
  dropMeta('vault')
  dropMeta('vaultTries')
  rmSync(dir(), { recursive: true, force: true })
  data.update(data.rows().filter((r) => r.state === 'protected').map((r) => r.id), { state: 'erased' })
}

// --- files --------------------------------------------------------------------------------------------

const BLOCK = 16
/** AES-256-CTR can start from any block: a video can be sought without reading it from the beginning. */
function counter(iv: Buffer, block: number): Buffer {
  const n = (BigInt(`0x${iv.toString('hex')}`) + BigInt(block)) & ((1n << 128n) - 1n)
  return Buffer.from(n.toString(16).padStart(32, '0'), 'hex')
}

function readIv(file: string): Buffer {
  const fd = openSync(file, 'r')
  try {
    const iv = Buffer.alloc(BLOCK)
    readSync(fd, iv)
    return iv
  } finally {
    closeSync(fd)
  }
}

function decrypted(key: Buffer, file: string, start = 0, end = Infinity): Readable {
  const block = Math.floor(start / BLOCK)
  const out = createDecipheriv('aes-256-ctr', key, counter(readIv(file), block))
  let skip = start - block * BLOCK
  const cut = new Transform({
    transform(chunk: Buffer, _e, done) {
      const from = Math.min(skip, chunk.length)
      skip -= from
      done(null, chunk.subarray(from))
    },
  })
  void pipeline(createReadStream(file, { start: (block + 1) * BLOCK, end: end + BLOCK }), out, cut).catch(() => null) // cut carries the error
  return cut
}

function save(file: string, content: Buffer) {
  writeFileSync(`${file}.part`, content)
  media.sync(`${file}.part`, 'r+')
}

const lines = new Map<number, Promise<unknown>>()
/** One change at a time for each account: the same photo asked twice must not come in twice. */
function inLine<T>(work: () => Promise<T>): Promise<T> {
  const user = data.currentUserId()
  const job = (lines.get(user) ?? Promise.resolve()).then(work, work)
  lines.set(user, job.catch(() => null))
  return job
}

/** Encrypts [file], reads it back, and only then says it is safe. [file] stays where it is. */
async function keep(open: Open, file: string, about: Omit<Meta, 'hash' | 'size'>, hash: string | null): Promise<{ id: number; item: Meta }> {
  const size = statSync(file).size
  const { bavail, bsize } = await statfs(data.root())
  if (size > bavail * bsize - 200 * 1024 * 1024) throw new MediaError(507, 'Spazio esaurito sul server')
  mkdirSync(dir(), { recursive: true, mode: 0o700 })
  const id = randomInt(1, 2 ** 47)
  const kinds = ['foto', 'mini', 'vista', 'dati'] as const
  try {
    const iv = randomBytes(BLOCK)
    const target = `${pathOf(id, 'foto')}.part`
    const digest = createHash('sha256')
    writeFileSync(target, iv)
    await pipeline(createReadStream(file, { highWaterMark: 1 << 20 }), async function* (from) {
      for await (const chunk of from) {
        digest.update(chunk as Buffer)
        yield chunk
      }
    }, createCipheriv('aes-256-ctr', open.file, iv), createWriteStream(target, { flags: 'a' }))
    const read = digest.digest('hex')
    if (hash && read !== hash) throw new MediaError(409, `${about.name} è cambiato nel frattempo: rileggi la cartella e riprova`)
    media.sync(target, 'r+')
    const back = createHash('sha256')
    await pipeline(decrypted(open.file, target), back)
    if (back.digest('hex') !== read) throw new MediaError(500, `${about.name} non è stato cifrato bene: resta dov’era`)
    const item: Meta = { ...about, hash: read, size }
    const mini = await media.tile(file, about).catch(() => null)
    const view = about.video ? null : await media.view(file, about, 2048).catch(() => null)
    if (mini) save(pathOf(id, 'mini'), seal(open.seal, mini))
    if (view) save(pathOf(id, 'vista'), seal(open.seal, view))
    save(pathOf(id, 'dati'), seal(open.seal, Buffer.from(JSON.stringify(item))))
    // The data come last: a photo without them doesn't exist, and its original is still in the library.
    for (const kind of kinds) if (existsSync(`${pathOf(id, kind)}.part`)) renameSync(`${pathOf(id, kind)}.part`, pathOf(id, kind))
    if (process.platform !== 'win32') media.sync(dir(), 'r')
    open.items.set(id, item)
    return { id, item }
  } catch (e) {
    for (const kind of kinds) for (const file of [pathOf(id, kind), `${pathOf(id, kind)}.part`]) rmSync(file, { force: true })
    throw e
  }
}

const has = (open: Open, hash: string) => [...open.items.values()].some((m) => m.hash === hash)

/** Moves photos of the library in here, together with their identical copies. */
export const add = (open: Open, ids: number[]) => inLine(async () => {
  for (const id of ids) {
    const row = data.byId(id)
    const file = media.fileOf(row)
    if (!row || !file || row.trashedAt) continue
    const { id: _id, hash, size: _size, ...about } = media.item({ ...row, text: null }) // nobody searches in here
    if (!has(open, hash)) await keep(open, file, about, hash)
    await media.hide(hash)
  }
  data.scrub()
})

/** A file that comes straight in here. In clear it stays on the disk only for the time to read what it is. */
export async function receive(open: Open, body: Readable, u: { name: string; album: string; date: number | null; modified: number | null; hash: string | null; size: number | null }) {
  const name = media.safeName(u.name)
  const mime = media.typeOf(name)
  if (!mime) throw new MediaError(415, 'Formato non supportato')
  const { bavail, bsize } = await statfs(data.root())
  if ((u.size ?? 0) * 2 > bavail * bsize - 200 * 1024 * 1024) throw new MediaError(507, 'Spazio esaurito sul server')
  mkdirSync(media.partsDir(), { recursive: true })
  const part = join(media.partsDir(), `${media.SECRET}${randomBytes(12).toString('hex')}.part`)
  try {
    await pipeline(body, createWriteStream(part, { mode: 0o600 })).catch(() => { throw new MediaError(400, 'Caricamento interrotto') })
    const { size } = statSync(part)
    if (!size || (u.size != null && size !== u.size)) throw new MediaError(400, 'File incompleto')
    const hash = await media.sha256(part)
    if (u.hash && hash !== u.hash) throw new MediaError(422, 'File arrivato danneggiato, riprova')
    return await inLine(async () => {
      if (!has(open, hash)) {
        const video = mime.startsWith('video/')
        const { date, place, ...found } = await media.about(part, video)
        await keep(open, part, {
          name, album: media.safeName(u.album) || 'Caricamenti', video, mime, date: u.date ?? date ?? u.modified ?? Date.now(), place, ...found,
          favorite: false, trashedAt: 0, screenshot: false, look: '', quality: 0, text: '',
        }, hash)
      }
      await media.hide(hash)
      data.scrub()
      return { state: 'ok', hash }
    })
  } finally {
    rmSync(part, { force: true })
  }
}

const remove = (open: Open, id: number) => {
  open.items.delete(id)
  for (const kind of ['dati', 'foto', 'mini', 'vista'] as const) rmSync(pathOf(id, kind), { force: true })
}

/** Back to the library, in the album it came from. */
export const restore = (open: Open, ids: number[]) => inLine(async () => {
  for (const id of ids) {
    const m = open.items.get(id)
    if (!m) continue
    await media.upload(decrypted(open.file, pathOf(id, 'foto')), { name: m.name, album: m.album, date: m.date, modified: null, hash: m.hash, size: m.size, offset: 0, favorite: m.favorite }, true)
    remove(open, id)
  }
})

/** For ever: there is no trash in here. */
export const erase = (open: Open, ids: number[]) => inLine(async () => {
  for (const id of ids) {
    const m = open.items.get(id)
    if (!m) continue
    remove(open, id)
    data.update(data.byHash(m.hash).filter((r) => r.state === 'protected').map((r) => r.id), { state: 'erased' })
  }
})

/** Negative ids: they never meet those of the library in the memory of an app. */
export const list = (open: Open): Item[] => [...open.items].map(([id, m]) => ({ id: -id, ...m }))

export function image(open: Open, id: number, kind: 'mini' | 'vista'): Buffer | null {
  const file = pathOf(id, kind)
  return open.items.has(id) && existsSync(file) ? unseal(open.seal, readFileSync(file)) : null
}

export function original(open: Open, id: number) {
  const m = open.items.get(id)
  return m ? { ...m, read: (start: number, end: number) => decrypted(open.file, pathOf(id, 'foto'), start, end) } : null
}
