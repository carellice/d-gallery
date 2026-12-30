import { execFile } from 'node:child_process'
import { createHash, randomBytes } from 'node:crypto'
import { closeSync, createReadStream, createWriteStream, existsSync, fsyncSync, mkdirSync, openSync, readdirSync, renameSync, rmSync, statSync, utimesSync, writeFileSync } from 'node:fs'
import { stat, statfs } from 'node:fs/promises'
import { basename, dirname, extname, join, relative } from 'node:path'
import type { Readable } from 'node:stream'
import { pipeline } from 'node:stream/promises'
import { promisify } from 'node:util'
import sharp, { type Sharp } from 'sharp'
import { looksLikeScreenshot, TRASH_DAYS, textOf, type Box, type Item, type Word } from '../../shared/media.ts'
import * as data from './db.ts'
import * as faces from './faces.ts'
import { lookAt } from './look.ts'
import { placeAt } from './places.ts'

// The files of the account: what they are, their thumbnails, uploads, trash and the scan of the folder.

sharp.cache(false)
const run = promisify(execFile)

/** Formats kept in the library. No SVG or HTML: they could run scripts in the page of whoever opens them. */
export const types: Record<string, string> = {
  '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.png': 'image/png', '.webp': 'image/webp', '.gif': 'image/gif',
  '.avif': 'image/avif', '.heic': 'image/heic', '.heif': 'image/heif', '.bmp': 'image/bmp', '.tif': 'image/tiff',
  '.tiff': 'image/tiff', '.dng': 'image/x-adobe-dng',
  '.mp4': 'video/mp4', '.m4v': 'video/mp4', '.mov': 'video/quicktime', '.3gp': 'video/3gpp', '.3g2': 'video/3gpp2',
  '.mkv': 'video/x-matroska', '.webm': 'video/webm', '.avi': 'video/x-msvideo', '.mpg': 'video/mpeg', '.mpeg': 'video/mpeg',
  '.mts': 'video/mp2t', '.m2ts': 'video/mp2t', '.wmv': 'video/x-ms-wmv',
}
export const typeOf = (path: string) => types[extname(path).toLowerCase()]

export class MediaError extends Error {
  status: number
  extra: Record<string, unknown>
  constructor(status: number, message: string, extra: Record<string, unknown> = {}) {
    super(message)
    this.status = status
    this.extra = extra
  }
}

export function item(row: data.Row): Item {
  const path = row.path ?? ''
  const folder = dirname(path)
  const album = folder === '.' ? '' : basename(folder)
  return {
    id: Number(row.id), hash: row.hash, name: basename(path), video: row.video === 1, date: row.date,
    album, width: row.width, height: row.height, size: row.size,
    duration: row.duration, mime: typeOf(path) ?? 'application/octet-stream', favorite: row.favorite === 1, trashedAt: row.trashedAt,
    place: row.place, look: row.look, quality: row.quality, text: row.text ?? '', screenshot: row.video === 0 && (row.screenshot === 1 || looksLikeScreenshot(basename(path), album)),
  }
}

/** Path of the file of a row, or null when it is not on the disk. */
export function fileOf(row: data.Row | undefined): string | null {
  if (!row?.path || row.state !== 'ok') return null
  const file = join(data.root(), row.path)
  return existsSync(file) ? file : null
}

// --- a few heavy jobs at a time ------------------------------------------------------------------

let slots = 2
const waiting: (() => void)[] = []

/** Decoding photos and videos: two at a time, a home server also has other things to do. */
async function heavy<T>(work: () => Promise<T>): Promise<T> {
  if (slots > 0) slots--
  else await new Promise<void>((resolve) => waiting.push(resolve))
  try {
    return await work()
  } finally {
    const next = waiting.shift()
    if (next) next()
    else slots++
  }
}

// --- what a file is ------------------------------------------------------------------------------

export async function sha256(file: string): Promise<string> {
  const hash = createHash('sha256')
  await pipeline(createReadStream(file, { highWaterMark: 1024 * 1024 }), hash)
  return hash.digest('hex')
}

/** Latitude and longitude. */
type Spot = [number, number]
type Exif = { date: number | null; screenshot: boolean; spot: Spot | null }

/** What the EXIF block says: when and where the photo was taken, and whether it is a screenshot. */
export function readExif(exif: Buffer | undefined): Exif {
  const out: Exif = { date: null, screenshot: false, spot: null }
  if (!exif) return out
  const tiff = exif.subarray(exif.toString('latin1', 0, 4) === 'Exif' ? 6 : 0)
  const little = tiff.toString('latin1', 0, 2) === 'II'
  const u16 = (at: number) => (little ? tiff.readUInt16LE(at) : tiff.readUInt16BE(at))
  const u32 = (at: number) => (little ? tiff.readUInt32LE(at) : tiff.readUInt32BE(at))
  const entry = (ifd: number, tag: number): number | null => {
    for (let i = 0; i < u16(ifd); i++) if (u16(ifd + 2 + i * 12) === tag) return ifd + 2 + i * 12
    return null
  }
  const text = (at: number | null) => (at == null ? '' : tiff.toString('latin1', u32(at + 8), u32(at + 8) + u32(at + 4)).replaceAll('\0', '').trim())
  /** The block that [tag] of the main one points to. */
  const block = (tag: number) => { const at = entry(u32(4), tag); return at == null ? null : u32(at + 8) }
  const steps = [
    () => {
      const ifd = block(0x8769)
      const taken = (ifd != null && text(entry(ifd, 0x9003))) || text(entry(u32(4), 0x0132))
      const m = /^(\d{4}):(\d\d):(\d\d) (\d\d:\d\d:\d\d)/.exec(taken)
      if (!m || Number(m[1]) < 1900) return
      // Without a time zone it is the time of the server, which lives where its owner lives.
      const offset = ifd == null ? '' : text(entry(ifd, 0x9011))
      const time = Date.parse(`${m[1]}-${m[2]}-${m[3]}T${m[4]}${/^[+-]\d\d:\d\d$/.test(offset) ? offset : ''}`)
      if (!Number.isNaN(time)) out.date = time
    },
    () => {
      // iPhone: the name is that of any other photo, the comment is not.
      const ifd = block(0x8769)
      out.screenshot = ifd != null && text(entry(ifd, 0x9286)).includes('Screenshot')
    },
    () => {
      const gps = block(0x8825)
      if (gps == null) return
      /** Degrees, minutes and seconds, each as a fraction; the letter before them says which half of the Earth. */
      const degrees = (tag: number, negative: string) => {
        const at = entry(gps, tag)
        const half = entry(gps, tag - 1)
        if (at == null || half == null) return NaN
        const [d, m, s] = [0, 8, 16].map((n) => u32(u32(at + 8) + n) / (u32(u32(at + 8) + n + 4) || 1))
        return (d + m / 60 + s / 3600) * (tiff.toString('latin1', half + 8, half + 9) === negative ? -1 : 1)
      }
      const [lat, lon] = [degrees(2, 'S'), degrees(4, 'W')]
      if (Number.isFinite(lat) && Number.isFinite(lon)) out.spot = [lat, lon]
    },
  ]
  for (const step of steps) try { step() } catch { /* a cut or damaged block: the rest may be good */ }
  return out
}

export type Facts = { width: number; height: number; duration: number; date: number | null; spot: Spot | null }

async function probe(file: string): Promise<Facts> {
  const { stdout } = await run('ffprobe', ['-v', 'error', '-print_format', 'json', '-show_format', '-show_streams', '-i', file], { maxBuffer: 16 * 1024 * 1024 })
  const { streams = [], format = {} } = JSON.parse(stdout) as {
    streams?: { codec_type: string; width?: number; height?: number; tags?: Record<string, string>; side_data_list?: { rotation?: number }[] }[]
    format?: { duration?: string; tags?: Record<string, string> }
  }
  const video = streams.find((s) => s.codec_type === 'video')
  if (!video) throw new Error('Nessuna immagine nel file')
  const turned = Math.abs(video.side_data_list?.find((d) => d.rotation != null)?.rotation ?? 0) % 180 === 90
  const [w, h] = [video.width ?? 0, video.height ?? 0]
  const created = Date.parse(format.tags?.creation_time ?? '')
  // ISO 6709, "+41.8902+012.4922/": the first name is Android's, the second the iPhone's.
  const where = /^([+-]\d+(?:\.\d+)?)([+-]\d+(?:\.\d+)?)/.exec(format.tags?.location ?? format.tags?.['com.apple.quicktime.location.ISO6709'] ?? '')
  return {
    width: turned ? h : w, height: turned ? w : h, duration: Math.round(Number(format.duration ?? 0) * 1000) || 0,
    date: created > Date.UTC(1980, 0) ? created : null, // cameras without a clock write 1904 or 1970
    spot: where ? [Number(where[1]), Number(where[2])] : null,
  }
}

async function facts(file: string, video: boolean): Promise<Facts> {
  if (video) return heavy(() => probe(file))
  const m = await sharp(file, { failOn: 'none' }).metadata().catch(() => null)
  if (!m) return { ...(await heavy(() => probe(file))), duration: 0 }
  return { width: m.autoOrient.width, height: m.autoOrient.height, duration: 0, ...readExif(m.exif) }
}

// --- thumbnails and previews ---------------------------------------------------------------------

/** What is known of a file that is not in the library. */
export async function about(file: string, video: boolean) {
  const { spot, ...found } = await facts(file, video).catch(() => ({ width: 0, height: 0, duration: 0, date: null, spot: null }))
  return { width: found.width, height: found.height, duration: found.duration, date: found.date, place: spot ? placeAt(...spot) : '' }
}

type Shape = { video: boolean; width: number; height: number; duration: number }

/** The small picture of the grid. Its short side fills the largest tile; a panorama doesn't grow without limit. */
export const tile = (file: string, { video, width, height, duration }: Shape): Promise<Buffer> => heavy(async () => {
  const panorama = Math.max(width, height) > 3 * Math.min(width, height)
  const side = panorama ? 1440 : 480
  return (await picture(file, video, duration)).resize({ width: side, height: side, fit: panorama ? 'inside' : 'outside', withoutEnlargement: true }).webp({ quality: 76 }).toBuffer()
})

/** A JPEG as large as the screen: light on the way out of home, and readable by every browser (HEIC is not). */
export const view = (file: string, { video, duration }: Shape, side: number): Promise<Buffer> => heavy(async () =>
  (await picture(file, video, duration)).resize({ width: side, height: side, fit: 'inside', withoutEnlargement: true }).jpeg({ quality: 84, mozjpeg: false }).toBuffer())

const shapeOf = (row: data.Row): Shape => ({ ...row, video: row.video === 1 })

/** The upright picture: with sharp, with the HEIC decoder, or a frame taken by ffmpeg. */
async function picture(file: string, video: boolean, length = 0): Promise<Sharp> {
  if (!video) {
    const image = sharp(file, { failOn: 'none', limitInputPixels: false })
    const format = (await image.metadata().catch(() => null))
    if (format?.format === 'heif' && format.compression === 'hevc') {
      const { stdout } = await run(process.execPath, [join(import.meta.dirname, 'heic.ts'), file], { encoding: 'buffer', maxBuffer: 2 ** 31 - 1 })
      return sharp(stdout.subarray(8), { limitInputPixels: false, raw: { width: stdout.readUInt32LE(0), height: stdout.readUInt32LE(4), channels: 4 } }).removeAlpha()
    }
    if (format) return image.autoOrient()
  }
  const { stdout } = await run('ffmpeg', ['-v', 'error', '-ss', String(Math.min(1, length / 2000)), '-i', file, '-frames:v', '1', '-f', 'image2pipe', '-c:v', 'mjpeg', '-q:v', '3', '-'],
    { encoding: 'buffer', maxBuffer: 64 * 1024 * 1024 })
  return sharp(stdout)
}

const thumbFile = (id: number) => join(data.thumbsDir(), `${id}.webp`)
const making = new Map<string, Promise<unknown>>()

/** The thumbnail of a row, made the first time. Null when the file can't be drawn: an empty file remembers it for a day. */
export async function thumb(row: data.Row): Promise<string | null> {
  const target = thumbFile(row.id)
  const old = existsSync(target) ? statSync(target) : null
  if (old?.size === 0 && Date.now() - old.mtimeMs > 86_400_000) rmSync(target, { force: true })
  if (!existsSync(target)) {
    let job = making.get(target)
    if (!job) {
      const file = fileOf(row)
      if (!file) return null
      job = tile(file, shapeOf(row)).catch((e: Error) => {
        console.error(`Miniatura di ${row.path} non riuscita:`, e.message.split('\n')[0])
        return Buffer.alloc(0)
      }).then((bytes) => {
        writeFileSync(`${target}.part`, bytes)
        renameSync(`${target}.part`, target)
      }).finally(() => making.delete(target))
      making.set(target, job)
    }
    await job
  }
  return existsSync(target) && statSync(target).size > 0 ? target : null
}

export async function preview(row: data.Row, side: number): Promise<Buffer | null> {
  const file = fileOf(row)
  if (!file) return null
  return view(file, shapeOf(row), side).catch(() => null)
}

/** The words written in a photo, null when it can't be drawn. [calm]: nobody is waiting for them. */
export async function text(row: data.Row, calm = false): Promise<Word[] | null> {
  const photo = await preview(row, 2048)
  if (!photo) return null
  const read = async () => {
    const job = run(process.execPath, [join(import.meta.dirname, 'text.ts'), ...(calm ? ['calm'] : [])], { maxBuffer: 64 * 1024 * 1024, timeout: calm ? 900_000 : 180_000 })
    job.child.stdin!.on('error', () => { /* it ended before reading everything: the reason is in its own error */ }).end(photo)
    return JSON.parse((await job).stdout) as Word[]
  }
  return calm ? read() : heavy(read)
}

/** The face of a person or an animal, cut out of [row]. */
export async function portrait(row: data.Row, [x, y, w, h]: Box): Promise<Buffer | null> {
  const photo = await preview(row, 2048)
  if (!photo) return null
  const { width, height } = await sharp(photo).metadata()
  const side = Math.round(Math.min(width, height, Math.max(w * width, h * height, 32) * 1.5))
  const left = Math.round(Math.min(Math.max((x + w / 2) * width - side / 2, 0), width - side))
  const top = Math.round(Math.min(Math.max((y + h / 2) * height - side / 2, 0), height - side))
  return sharp(photo).extract({ left, top, width: side, height: side }).resize(256, 256).jpeg({ quality: 86 }).toBuffer()
}

/** Raise it when read() learns something new: every library is looked at again, a file at a time. */
const READ = 1

/** What takes time to know about a file: its thumbnail, made before anybody asks for it, and what is written inside. */
async function read(row: data.Row) {
  await thumb(row)
  const file = fileOf(row)
  if (!file) return
  const inside: Partial<Facts & Exif> | null = await facts(file, row.video === 1).catch(() => null)
  const seen = row.video ? null : await heavy(async () => lookAt(await picture(file, false), row.width * row.height / 1e6)).catch(() => null)
  const now = data.byId(row.id)
  if (now?.state !== 'ok' || now.hash !== row.hash) return // it changed, or went away, while it was being read
  const found = { screenshot: inside?.screenshot ? 1 : 0, place: inside?.spot ? placeAt(...inside.spot) : '', look: seen?.look ?? '', quality: seen?.quality ?? 0 }
  data.update([row.id], { ...found, read: READ }, (Object.keys(found) as (keyof typeof found)[]).every((k) => found[k] === now[k]))
}

let writing: Promise<unknown> = Promise.resolve()

/** Keeps what is written in a photo, for the search: one photo at a time in the whole server. False when the reader failed. */
function note(id: number): Promise<boolean> {
  const job = writing.then(async () => {
    const row = data.byId(id)
    if (!row || row.video || row.trashedAt || row.text != null || !fileOf(row)) return true
    const words = await text(row, true)
    const now = data.byId(id)
    // It changed, went away or was protected in the meantime: nothing of it stays here.
    if (now?.state !== 'ok' || now.hash !== row.hash || !fileOf(now)) return true
    // A line may break in the middle of what somebody looks for. A photo that can't be drawn has no text.
    const found = textOf(words ?? []).replace(/\s+/g, ' ')
    data.update([id], { text: found }, !found)
    return true
  }).catch((e: Error) => {
    console.error(`Testo della foto ${id} non letto:`, e.message.split('\n')[0])
    return false
  })
  writing = job
  return job
}

const queues = new Map<number, Set<number>>()

/** Reads new files, after an upload or a scan: one at a time for each account. The text takes seconds, and comes after everything else. */
function warm(ids: number[]) {
  const user = data.currentUserId()
  const running = queues.get(user)
  const queue = running ?? new Set<number>()
  for (const id of ids) queue.add(id)
  if (running) return
  const unwritten = new Set(data.unwritten().map((r) => r.id))
  if (!queue.size && !unwritten.size) return
  queues.set(user, queue)
  const look = async () => {
    for (const id of queue) { // it also reaches the ids added in the meantime
      queue.delete(id)
      const row = data.byId(id)
      if (row && row.read < READ) await read(row)
      unwritten.add(id)
    }
  }
  void (async () => {
    await look()
    let failed = 0
    for (const id of unwritten) {
      unwritten.delete(id) // it may come back, if the photo changes
      // Three in a row: it is the reader that doesn't work. The next scan tries again.
      if (failed < 3) failed = await note(id) ? 0 : failed + 1
      await look() // what has just arrived has no thumbnail yet
    }
  })().catch(() => null).finally(() => queues.delete(user)) // the account may be gone in the meantime
}

// --- uploads ---------------------------------------------------------------------------------------

/** Characters that can't be in a file or folder name, on the server or on the shares that expose it. */
export function safeName(raw: string): string {
  const clean = raw.replace(/[\u0000-\u001f/\\:*?"<>|]/g, ' ').replace(/\s+/g, ' ').replace(/^[.\s]+|[.\s]+$/g, '')
  const ext = extname(clean)
  return clean.length <= 150 ? clean : clean.slice(0, 150 - ext.length).trimEnd() + ext
}

export const partsDir = () => join(data.root(), '.caricamenti')
/** How the name of a file on its way to the protected section begins. */
export const SECRET = 'protetta-'
const partOf = (hash: string) => join(partsDir(), `${hash}.part`)
export const isHash = (v: unknown): v is string => typeof v === 'string' && /^[0-9a-f]{64}$/.test(v)

/** [protected]: it is in the protected section. The apps that don't know it leave it alone like an erased one. */
export type Check = { state: 'ok' | 'trashed' | 'erased' | 'new'; id?: number; offset?: number; protected?: true }

/**
 * What the server has of a photo of the phone. "ok" is a promise: the file is on the disk now, whole.
 * The phone deletes its own copy only after this answer.
 */
export async function check(hash: string): Promise<Check> {
  const rows = data.byHash(hash)
  for (const row of rows) {
    if (row.state !== 'ok' || row.trashedAt || !row.path) continue
    const s = await stat(join(data.root(), row.path)).catch(() => null)
    if (s?.isFile() && s.size === row.size) return { state: 'ok', id: row.id }
  }
  const trashed = rows.find((r) => r.state === 'ok' && r.trashedAt)
  if (trashed) return { state: 'trashed', id: trashed.id }
  if (rows.some((r) => r.state === 'protected')) return { state: 'erased', protected: true }
  if (rows.some((r) => r.state === 'erased')) return { state: 'erased' }
  const part = await stat(partOf(hash)).catch(() => null)
  return { state: 'new', offset: part?.size ?? 0 }
}

export type Upload = {
  name: string; album: string
  /** [date] is the phone's and wins; [modified], from a browser, is used only when the file doesn't say when it was taken. */
  date: number | null; modified: number | null
  hash: string | null; size: number | null; offset: number; favorite: boolean
}

/** A library with files and a folder without anything: the disk is not mounted, and writing now would fill the wrong one. */
const unplugged = () => data.hasFiles() && !readdirSync(data.root()).some((name) => !name.startsWith('.'))

const receiving = new Map<string, { stop: () => void; ended: Promise<unknown> }>()

export function sync(path: string, flags: string) {
  const fd = openSync(path, flags)
  try {
    fsyncSync(fd)
  } finally {
    closeSync(fd)
  }
}

/**
 * Receives a file into the account folder, "<album>/<name>". With a hash an interrupted upload goes on
 * from [offset], and the file is accepted only if its bytes, read back from the disk, are the same.
 * What is in the protected section enters only when it comes from there ([out]).
 */
export async function upload(body: Readable, u: Upload, out = false): Promise<Check> {
  const name = safeName(u.name)
  if (!name || !typeOf(name)) throw new MediaError(415, 'Formato non supportato')
  if (unplugged()) throw new MediaError(503, 'Il disco delle foto non è collegato al server')
  mkdirSync(partsDir(), { recursive: true })
  const { bavail, bsize } = await statfs(data.root())
  if ((u.size ?? 0) - u.offset > bavail * bsize - 200 * 1024 * 1024) throw new MediaError(507, 'Spazio esaurito sul server')

  if (out) rmSync(partOf(u.hash!), { force: true })
  const part = u.hash ? partOf(u.hash) : join(partsDir(), `${randomBytes(12).toString('hex')}.part`)
  // The same file again (the phone lost the connection and is back): the old request must let go first.
  const before = receiving.get(part)
  if (before) {
    before.stop()
    await before.ended.catch(() => null)
  }
  const have = existsSync(part) ? statSync(part).size : 0
  if (have !== u.offset) throw new MediaError(409, 'Riprendi da un altro punto', { offset: have })
  const writing = pipeline(body, createWriteStream(part, { flags: 'a' }))
  receiving.set(part, { stop: () => body.destroy(), ended: writing })
  try {
    await writing
  } catch (e) {
    const full = (e as NodeJS.ErrnoException).code === 'ENOSPC'
    if (!u.hash || full) rmSync(part, { force: true })
    throw full ? new MediaError(507, 'Spazio esaurito sul server') : new MediaError(400, 'Caricamento interrotto')
  } finally {
    receiving.delete(part)
  }

  try {
    const size = statSync(part).size
    if (!size || (u.size != null && size !== u.size)) throw new MediaError(400, 'File incompleto')
    sync(part, 'r+')
    const hash = await sha256(part)
    if (u.hash && hash !== u.hash) throw new MediaError(422, 'File arrivato danneggiato, riprova')
    const known = await check(hash)
    if (known.state === 'ok') return known
    if (known.protected && !out) return known
    if (known.state === 'trashed' && known.id) {
      // Whoever sends it again wants it back.
      data.update([known.id], { trashedAt: 0 })
      return { state: 'ok', id: known.id }
    }
    const video = typeOf(name)!.startsWith('video/')
    const found = await facts(part, video).catch(() => ({ width: 0, height: 0, duration: 0, date: null }))
    const dir = join(data.root(), safeName(u.album) || 'Caricamenti')
    mkdirSync(dir, { recursive: true })
    const ext = extname(name)
    let target = join(dir, name)
    const path = () => relative(data.root(), target).replaceAll('\\', '/')
    for (let i = 2; existsSync(target) || data.byPath(path()); i++) target = join(dir, `${basename(name, ext)} (${i})${ext}`)
    const date = u.date ?? found.date ?? u.modified ?? Date.now()
    utimesSync(part, new Date(), new Date(date))
    renameSync(part, target)
    // The name must survive a power cut too. Folders can't be synced on Windows (development only).
    if (process.platform !== 'win32') sync(dir, 'r')
    const row = {
      hash, path: path(), size, mtime: Math.floor(statSync(target).mtimeMs),
      video: video ? 1 : 0, date, width: found.width, height: found.height, duration: found.duration, favorite: u.favorite ? 1 : 0,
    }
    // A copy that had disappeared from the disk comes back as itself.
    const lost = data.byHash(hash).find((r) => r.state !== 'erased')
    if (lost) {
      rmSync(thumbFile(lost.id), { force: true })
      data.update([lost.id], { ...row, read: 0, favorite: lost.favorite || row.favorite, state: 'ok', trashedAt: 0 })
    }
    const id = lost?.id ?? data.insert(row)
    warm([id])
    return { state: 'ok', id }
  } finally {
    rmSync(part, { force: true })
  }
}

// --- trash -----------------------------------------------------------------------------------------

export function erase(ids: number[]) {
  for (const id of ids) {
    const row = data.byId(id)
    if (!row?.trashedAt || row.state === 'erased') continue
    if (row.path) rmSync(join(data.root(), row.path), { force: true })
    rmSync(thumbFile(id), { force: true })
    data.update([id], { state: 'erased', path: null, trashedAt: 0, favorite: 0, place: '', look: '', quality: 0, text: null })
    faces.forget([id])
  }
}

/** The photo went into the protected section: its files, wherever they are, and what was known of it go away from here. */
export async function hide(hash: string) {
  const rows = data.byHash(hash)
  // It came straight there: a phone that has it must not send it here.
  if (!rows.length) data.update([data.insert({ hash, path: null, size: 0, mtime: 0, video: 0, date: 0, width: 0, height: 0, duration: 0, favorite: 0 })], { state: 'protected' })
  for (const row of rows) {
    const file = row.path && join(data.root(), row.path)
    // Changed by hand since the last scan: it is another photo, the scan will tell.
    if (file && existsSync(file)) {
      if (await sha256(file) !== hash) continue
      rmSync(file)
    }
    await making.get(thumbFile(row.id))?.catch(() => null)
    rmSync(thumbFile(row.id), { force: true })
    data.update([row.id], { state: 'protected', path: null, size: 0, mtime: 0, date: 0, width: 0, height: 0, duration: 0, trashedAt: 0, favorite: 0, place: '', look: '', quality: 0, screenshot: 0, text: null })
    faces.forget([row.id])
  }
}

/** Files on their way to the protected section when the server stopped: they are in clear, nobody resumes them. */
export function sweep() {
  for (const f of existsSync(partsDir()) ? readdirSync(partsDir()) : []) if (f.startsWith(SECRET)) rmSync(join(partsDir(), f), { force: true })
}

function purge() {
  const limit = Date.now() - TRASH_DAYS * 86_400_000
  erase(data.rows().filter((r) => r.trashedAt && r.trashedAt < limit).map((r) => r.id))
  // Uploads nobody resumed for a week.
  for (const f of existsSync(partsDir()) ? readdirSync(partsDir()) : []) {
    const file = join(partsDir(), f)
    if (!receiving.has(file) && Date.now() - statSync(file).mtimeMs > 7 * 86_400_000) rmSync(file, { force: true })
  }
}

// --- scan ------------------------------------------------------------------------------------------

/** Every photo and video in the account folder, with path relative to it. Hidden and system folders stay out. */
async function walk(dir: string, out: Map<string, { size: number; mtime: number }>) {
  for (const entry of readdirSync(join(data.root(), dir), { withFileTypes: true })) {
    if (/^[.@#$]/.test(entry.name)) continue
    const path = dir ? `${dir}/${entry.name}` : entry.name
    if (entry.isDirectory()) await walk(path, out)
    else if (entry.isFile() && typeOf(entry.name)) {
      const s = await stat(join(data.root(), path)).catch(() => null)
      if (s?.size) out.set(path, { size: s.size, mtime: Math.floor(s.mtimeMs) })
    }
  }
}

const scans = new Map<number, Promise<void>>()
export const scanning = () => scans.has(data.currentUserId())

/** Aligns the library with the folder: files copied there by hand come in, files deleted there go out. */
export function scan(): Promise<void> {
  const id = data.currentUserId()
  let job = scans.get(id)
  if (!job) {
    job = scanNow().finally(() => scans.delete(id))
    scans.set(id, job)
  }
  return job
}

async function scanNow() {
  purge()
  const files = new Map<string, { size: number; mtime: number }>()
  await walk('', files)
  const known = new Map(data.rows().filter((r) => r.path).map((r) => [r.path!, r]))
  // An empty folder with a full library is a disk that is not mounted, not a user who deleted everything.
  if (!files.size && known.size) {
    console.error(`Cartella ${data.root()} vuota: il disco è collegato? La libreria resta com'è.`)
    return
  }
  const vanished = [...known.values()].filter((r) => !files.has(r.path!) && !existsSync(join(data.root(), r.path!)))
  const lost = new Map(vanished.map((r) => [r.hash, r]))
  for (const [path, f] of files) {
    const row = known.get(path)
    if (row && row.size === f.size && row.mtime === f.mtime) {
      if (row.state === 'missing') data.update([row.id], { state: 'ok' })
      continue
    }
    try {
      const file = join(data.root(), path)
      const hash = await sha256(file)
      // An upload may have finished in the meantime.
      if (!row && data.byPath(path)) continue
      const moved = row ? undefined : lost.get(hash)
      if (moved) {
        lost.delete(hash)
        data.update([moved.id], { path, ...f, state: 'ok' })
        continue
      }
      if (row && row.hash === hash) {
        data.update([row.id], { ...f, state: 'ok' })
        continue
      }
      const video = typeOf(path)!.startsWith('video/')
      const found = await facts(file, video).catch(() => ({ width: 0, height: 0, duration: 0, date: null }))
      const fields = { hash, path, ...f, video: video ? 1 : 0, date: found.date ?? f.mtime, width: found.width, height: found.height, duration: found.duration }
      if (row) {
        rmSync(thumbFile(row.id), { force: true })
        data.update([row.id], { ...fields, read: 0, text: null, state: 'ok' })
        if (row.hash !== hash) faces.forget([row.id])
      } else data.insert({ ...fields, favorite: 0 })
    } catch (e) {
      console.error(`${path} non letto:`, (e as Error).message)
    }
  }
  const missing = [...lost.values()].filter((r) => r.state === 'ok').map((r) => r.id)
  if (missing.length) data.update(missing, { state: 'missing' })
  warm(data.unread(READ).map((r) => r.id))
}
