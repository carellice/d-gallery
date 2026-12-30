import assert from 'node:assert/strict'
import { spawn, execFileSync, type ChildProcess } from 'node:child_process'
import { createHash, randomBytes } from 'node:crypto'
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, renameSync, rmSync, statSync, writeFileSync } from 'node:fs'
import { request } from 'node:http'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { DatabaseSync } from 'node:sqlite'
import { after, before, test } from 'node:test'
import sharp from 'sharp'
import { bytes, dayLabel, daysLeft, duration, nearestWord, similar, textOf, type Faces, type Item, type PhotoFace, type State, type Word } from '../../shared/media.ts'
import { placeAt } from '../src/places.ts'

const PORT = 18098
const base = `http://127.0.0.1:${PORT}`
const work = mkdtempSync(join(tmpdir(), 'dgallery-'))
const media = join(work, 'media')
let server: ChildProcess

async function start() {
  server = spawn(process.execPath, ['--disable-warning=ExperimentalWarning', 'src/main.ts'],
    { env: { ...process.env, DATA_DIR: join(work, 'data'), MEDIA_DIR: media, PORT: String(PORT), INVITE_CODE: 'prova' }, stdio: 'inherit' })
  for (let i = 0; i < 100; i++) {
    if (await fetch(`${base}/api/session`).then((r) => r.ok, () => false)) return
    await new Promise((r) => setTimeout(r, 100))
  }
  throw new Error('Il server non parte')
}
const stop = () => new Promise<void>((resolve) => { server.once('exit', () => resolve()); server.kill() })
before(start)
after(async () => { await stop(); rmSync(work, { recursive: true, force: true, maxRetries: 20, retryDelay: 50 }) })

type Client = { cookie: string }
async function join_(username: string): Promise<Client> {
  const r = await fetch(`${base}/api/register`, { method: 'POST', body: JSON.stringify({ username, password: 'segreta', invite: 'prova' }) })
  assert.equal(r.status, 200)
  return { cookie: r.headers.get('set-cookie')!.split(';')[0] }
}
const get = (c: Client, path: string, headers: Record<string, string> = {}) => fetch(base + path, { headers: { cookie: c.cookie, ...headers } })
const post = async (c: Client, path: string, body: unknown) => {
  const r = await fetch(base + path, { method: 'POST', headers: { cookie: c.cookie }, body: Buffer.isBuffer(body) ? new Uint8Array(body) : JSON.stringify(body) })
  return { status: r.status, body: await r.json() as any }
}
const state = async (c: Client, since = '') => await (await get(c, `/api/state${since && `?since=${since}`}`)).json() as State
/** Waits until the server has finished looking at the new files. */
const settle = async (c: Client) => {
  for (const i of (await state(c)).items) await get(c, `/api/media/${i.id}/thumb`)
  for (let n = 0; n < 100 && (await state(c)).items.some((i) => !i.video && !i.look); n++) await new Promise((r) => setTimeout(r, 40))
}
/** Waits until the server has read what is written in a photo. */
const written = async (c: Client, id: number) => {
  for (let n = 0; n < 300; n++) {
    const found = (await state(c)).items.find((i) => i.id === id)?.text
    if (found) return found
    await new Promise((r) => setTimeout(r, 100))
  }
  throw new Error(`Il testo della foto ${id} non arriva`)
}
/** On Windows a file that the server is still reading can't be moved or deleted. */
async function free(work: () => void) {
  for (let i = 0; ; i++) {
    try { return work() } catch (e) { if (i === 50) throw e }
    await new Promise((r) => setTimeout(r, 40))
  }
}
const sha = (b: Buffer) => createHash('sha256').update(b).digest('hex')
const photo = (color: string, w = 1200, h = 800) => sharp({ create: { width: w, height: h, channels: 3, background: color } })
  .withExif({ IFD2: { DateTimeOriginal: '2024:05:12 14:30:00', OffsetTimeOriginal: '+02:00' } }).jpeg().toBuffer()
/** A white sheet with a shop, and a price on the right. */
const sheet = (shop: string) => sharp(Buffer.from(`<svg xmlns="http://www.w3.org/2000/svg" width="1400" height="900"><rect width="1400" height="900" fill="#fff"/>
  <g font-family="Arial, sans-serif" font-size="90"><text x="150" y="250">${shop}</text><text x="150" y="420">Totale</text><text x="950" y="420">13,30</text></g></svg>`)).png().toBuffer()
const upload = (c: Client, body: Buffer, q: Record<string, string>) => post(c, `/api/upload?${new URLSearchParams(q)}`, body)

test('testi', () => {
  const now = new Date(2026, 11, 25, 10).getTime()
  assert.equal(dayLabel(new Date(2026, 11, 25, 0, 1).getTime(), false, now), 'Oggi')
  assert.equal(dayLabel(new Date(2026, 11, 24, 23, 59).getTime(), false, now), 'Ieri')
  assert.equal(dayLabel(new Date(2026, 11, 20).getTime(), false, now), 'Domenica 20 dicembre')
  assert.equal(dayLabel(new Date(2025, 0, 2).getTime(), false, now), '2 gennaio 2025')
  assert.equal(duration(71000), '1:11')
  assert.equal(duration(3_671_000), '1:01:11')
  assert.equal(bytes(3 * 2 ** 20), '3,0 MB')
  assert.equal(daysLeft(now, now), 30)
})

test('account: codice di invito, nomi, accesso obbligatorio', async () => {
  const anon = { cookie: '' }
  assert.equal((await get(anon, '/api/state')).status, 401)
  assert.equal((await post(anon, '/api/register', { username: 'mario', password: 'segreta', invite: 'no' })).status, 400)
  assert.equal((await post(anon, '/api/register', { username: '../x', password: 'segreta', invite: 'prova' })).status, 400)
  await join_('mario')
  assert.equal((await post(anon, '/api/register', { username: 'MARIO', password: 'segreta', invite: 'prova' })).status, 400)
  assert.equal((await post(anon, '/api/login', { username: 'mario', password: 'sbagliata' })).status, 401)
})

test('backup di una foto: verifica, copia identica, data, miniatura, niente doppioni', async () => {
  const c = await join_('anna')
  const body = await photo('#c33')
  const hash = sha(body)
  assert.deepEqual((await post(c, '/api/check', { hashes: [hash] })).body, { [hash]: { state: 'new', offset: 0 } })
  const q = { name: 'IMG_1.jpg', album: 'Camera', hash, size: String(body.length), date: '1715517000123', favorite: '1' }
  const { body: done } = await upload(c, body, q)
  assert.equal(done.state, 'ok')
  assert.deepEqual(readFileSync(join(media, 'anna/Camera/IMG_1.jpg')), body)
  const first = await state(c)
  const { hash: h, name, album, width, height, date, favorite, video, mime } = first.items[0]
  assert.deepEqual({ h, name, album, width, height, date, favorite, video, mime },
    { h: hash, name: 'IMG_1.jpg', album: 'Camera', width: 1200, height: 800, date: 1715517000123, favorite: true, video: false, mime: 'image/jpeg' })
  // Same bytes with another name: one copy.
  assert.deepEqual((await upload(c, body, { ...q, name: 'copia.jpg' })).body, { state: 'ok', id: done.id })
  // Another photo with the same name: both stay.
  const other = await photo('#3c3')
  await upload(c, other, { name: 'IMG_1.jpg', album: 'Camera' })
  assert.deepEqual(readdirSync(join(media, 'anna/Camera')).sort(), ['IMG_1 (2).jpg', 'IMG_1.jpg'])
  const delta = await state(c, first.revision)
  assert.equal(delta.reset, false)
  assert.deepEqual(delta.items.map((i) => [i.name, i.date]), [['IMG_1 (2).jpg', Date.parse('2024-05-12T14:30:00+02:00')]])
  assert.equal((await state(c, delta.revision)).items.length, 0)
  const thumb = await get(c, `/api/media/${done.id}/thumb`)
  const m = await sharp(await thumb.arrayBuffer()).metadata()
  assert.deepEqual([m.format, m.width, m.height], ['webp', 720, 480])
  assert.equal((await sharp(await (await get(c, `/api/media/${done.id}/preview`)).arrayBuffer()).metadata()).width, 1200)
})

test('un invio interrotto riprende, un file danneggiato non entra', async () => {
  const c = await join_('bruno')
  const body = await photo('#36c', 3000, 2000)
  const hash = sha(body)
  const half = Math.floor(body.length / 2)
  const q = new URLSearchParams({ name: 'lunga.jpg', album: 'Camera', hash, size: String(body.length) })
  // Declares the whole file, sends half and disappears.
  await new Promise<void>((resolve) => {
    const r = request(`${base}/api/upload?${q}`, { method: 'POST', headers: { cookie: c.cookie, 'content-length': body.length } })
    r.on('error', () => resolve())
    r.write(body.subarray(0, half), () => setTimeout(() => r.destroy(), 200))
  })
  await new Promise((r) => setTimeout(r, 300))
  assert.equal((await state(c)).items.length, 0)
  const { offset } = (await post(c, '/api/check', { hashes: [hash] })).body[hash]
  assert.equal(offset, half)
  const wrong = await upload(c, body, Object.fromEntries(q))
  assert.deepEqual([wrong.status, wrong.body.offset], [409, half])
  assert.equal((await upload(c, body.subarray(half), { ...Object.fromEntries(q), offset: String(half) })).body.state, 'ok')
  assert.deepEqual(readFileSync(join(media, 'bruno/Camera/lunga.jpg')), body)
  const bad = await upload(c, Buffer.concat([body, Buffer.from('x')]), { name: 'x.jpg', hash: sha(Buffer.from('altro')) })
  assert.equal(bad.status, 422)
  assert.equal((await upload(c, Buffer.from('<script>'), { name: 'x.svg' })).status, 415)
  assert.equal((await upload(c, body, { name: '../../fuori.jpg', album: '../..' })).body.state, 'ok') // same bytes: already there
  await upload(c, await photo('#111'), { name: '../../fuori.jpg', album: '../..' })
  assert.ok(existsSync(join(media, 'bruno/Caricamenti/fuori.jpg')))
  assert.deepEqual(readdirSync(join(media, 'bruno/.caricamenti')), [])
})

test('"ok" vale solo se il file è davvero sul disco', async () => {
  const c = await join_('carla')
  const body = await photo('#639')
  const hash = sha(body)
  await upload(c, body, { name: 'a.jpg', album: 'Camera', hash })
  await settle(c)
  const file = join(media, 'carla/Camera/a.jpg')
  const ask = async () => (await post(c, '/api/check', { hashes: [hash] })).body[hash].state
  assert.equal(await ask(), 'ok')
  writeFileSync(file, body.subarray(0, 100))
  assert.equal(await ask(), 'new')
  await free(() => rmSync(file))
  assert.equal(await ask(), 'new')
  assert.equal((await upload(c, body, { name: 'a.jpg', album: 'Camera', hash })).body.state, 'ok')
  assert.equal((await state(c)).items.length, 1)
  await settle(c)
})

test('cestino: ripristina, elimina, e il telefono non rimanda ciò che è stato eliminato', async () => {
  const c = await join_('dario')
  const body = await photo('#963')
  const hash = sha(body)
  const { id } = (await upload(c, body, { name: 'a.jpg', album: 'Camera', hash })).body
  await settle(c)
  const file = join(media, 'dario/Camera/a.jpg')
  const ask = async () => (await post(c, '/api/check', { hashes: [hash] })).body[hash].state
  await post(c, '/api/erase', { ids: [id] })
  assert.ok(existsSync(file), 'fuori dal cestino non si elimina')
  await post(c, '/api/trash', { ids: [id] })
  assert.ok((await state(c)).items[0].trashedAt > 0)
  assert.equal(await ask(), 'trashed')
  await post(c, '/api/restore', { ids: [id] })
  assert.equal(await ask(), 'ok')
  await post(c, '/api/trash', { ids: [id] })
  const { revision } = await state(c)
  await post(c, '/api/erase', { ids: [id] })
  assert.ok(!existsSync(file))
  assert.equal(await ask(), 'erased')
  assert.deepEqual((await state(c, revision)).gone, [id])
  assert.equal((await upload(c, body, { name: 'a.jpg', album: 'Camera', hash })).body.state, 'ok')
})

test('ogni account vede solo le sue foto; chi riprende un nome non trova quelle di prima', async () => {
  const a = await join_('elena')
  const b = await join_('fabio')
  const { id } = (await upload(a, await photo('#456'), { name: 'a.jpg', album: 'Camera' })).body
  assert.equal((await state(b)).items.length, 0)
  for (const what of ['thumb', 'preview', 'file']) assert.equal((await get(b, `/api/media/${id}/${what}`)).status, 404)
  await settle(a)
  assert.equal((await post(a, '/api/account/delete', { password: 'segreta' })).status, 200)
  assert.equal((await get(a, '/api/state')).status, 401)
  assert.equal((await state(await join_('elena'))).items.length, 0)
  assert.equal(readdirSync(media).filter((d) => d.startsWith('elena (eliminato')).length, 1)
})

test('la cartella del server: file copiati a mano, spostati, tolti, disco non montato', async () => {
  const c = await join_('gino')
  const dir = join(media, 'gino')
  mkdirSync(join(dir, 'Viaggi/Roma'), { recursive: true })
  writeFileSync(join(dir, 'Viaggi/Roma/r.jpg'), await photo('#789'))
  writeFileSync(join(dir, 'Viaggi/note.txt'), 'no')
  mkdirSync(join(dir, '@eaDir'))
  writeFileSync(join(dir, '@eaDir/t.jpg'), await photo('#999'))
  await post(c, '/api/scan', {})
  let { items } = await state(c)
  assert.deepEqual(items.map((i) => [i.album, i.name]), [['Roma', 'r.jpg']])
  const { id } = items[0]
  await settle(c)
  await post(c, '/api/favorite', { ids: [id], on: true })
  await free(() => renameSync(join(dir, 'Viaggi/Roma/r.jpg'), join(dir, 'Viaggi/spostata.jpg')))
  await post(c, '/api/scan', {})
  items = (await state(c)).items
  assert.deepEqual(items.map((i) => [i.id, i.album, i.name, i.favorite]), [[id, 'Viaggi', 'spostata.jpg', true]])
  // The whole folder empty: the library waits for the disk to come back.
  await free(() => renameSync(join(dir, 'Viaggi'), join(work, 'staccato')))
  await free(() => rmSync(join(dir, '@eaDir'), { recursive: true }))
  await post(c, '/api/scan', {})
  assert.equal((await state(c)).items.length, 1)
  assert.equal((await upload(c, await photo('#def'), { name: 'nuova.jpg', album: 'Camera' })).status, 503)
  writeFileSync(join(dir, 'altra.jpg'), await photo('#abc'))
  await post(c, '/api/scan', {})
  assert.deepEqual((await state(c)).items.map((i) => i.name), ['altra.jpg'])
  await free(() => renameSync(join(work, 'staccato'), join(dir, 'Viaggi')))
  await post(c, '/api/scan', {})
  assert.equal((await state(c)).items.find((i: Item) => i.id === id)?.favorite, true)
})

test('HEIC: dritta, con la data, visibile in ogni browser', async () => {
  const c = await join_('hugo')
  const { id } = (await upload(c, readFileSync('test/foto.heic'), { name: 'foto.heic', album: 'Camera' })).body
  const [i] = (await state(c)).items
  assert.deepEqual([i.width, i.height, i.date, i.mime], [800, 1200, Date.parse('2025-03-04T05:06:07+01:00'), 'image/heic'])
  const { data, info } = await sharp(await (await get(c, `/api/media/${id}/preview`)).arrayBuffer()).raw().toBuffer({ resolveWithObject: true })
  assert.deepEqual([info.width, info.height], [800, 1200])
  // Turned clockwise: the blue half, on the left of the sensor, is on top.
  const at = (x: number, y: number) => [...data.subarray((y * info.width + x) * 3, (y * info.width + x) * 3 + 3)]
  assert.ok(at(400, 200)[2] > 150 && at(400, 1000)[0] > 150, `${at(400, 200)} ${at(400, 1000)}`)
})

test('video: durata, miniatura e lettura a pezzi', async () => {
  const c = await join_('ida')
  const file = join(work, 'v.mp4')
  execFileSync('ffmpeg', ['-v', 'error', '-f', 'lavfi', '-i', 'testsrc=s=640x360:d=2', '-pix_fmt', 'yuv420p', '-metadata', 'creation_time=2023-01-02T03:04:05Z', '-y', file])
  const body = readFileSync(file)
  const { id } = (await upload(c, body, { name: 'v.mp4', album: 'Camera', hash: sha(body) })).body
  const [v] = (await state(c)).items
  assert.deepEqual([v.video, v.width, v.height, v.duration, v.date], [true, 640, 360, 2000, Date.parse('2023-01-02T03:04:05Z')])
  assert.equal((await get(c, `/api/media/${id}/thumb`)).status, 200)
  const part = await get(c, `/api/media/${id}/file`, { range: 'bytes=10-19' })
  assert.equal(part.status, 206)
  assert.deepEqual(Buffer.from(await part.arrayBuffer()), body.subarray(10, 20))
})

test('screenshot: dal nome, dalla cartella o da ciò che scrive l’iPhone', async () => {
  const c = await join_('schermi')
  const iphone = await sharp({ create: { width: 300, height: 600, channels: 3, background: '#123' } }).withExif({ IFD2: { UserComment: 'Screenshot' } }).jpeg().toBuffer()
  await upload(c, iphone, { hash: sha(iphone), name: 'IMG_0001.jpg' })
  let i = 0
  for (const [name, album] of [['Screenshot_20260101.jpg', ''], ['Schermata 2026-01-01 alle 10.00.00.jpg', 'Desktop'], ['1.jpg', 'Screenshots'], ['IMG_0002.jpg', 'Camera']]) {
    const body = await photo(`#00${++i}`)
    await upload(c, body, { hash: sha(body), name, album })
  }
  let all: Item[] = []
  for (let n = 0; n < 50 && all.filter((x) => x.screenshot).length < 4; n++) {
    all = (await state(c)).items
    await new Promise((r) => setTimeout(r, 100))
  }
  assert.deepEqual(all.filter((x) => !x.screenshot).map((x) => x.name), ['IMG_0002.jpg'])
})

test('luoghi: dalla posizione scritta nelle foto e nei video, senza internet', async () => {
  assert.equal(placeAt(41.8902, 12.4922), 'Roma') // the Colosseum
  assert.equal(placeAt(42.6480, 11.5126), 'Saturnia (GR)') // the hot springs, 2 km from the village
  assert.equal(placeAt(48.8584, 2.2945), 'Parigi (Francia)')
  assert.equal(placeAt(-33.8568, 151.2153), 'Sydney (Australia)')
  assert.equal(placeAt(0, 0), '')
  assert.equal(placeAt(35, -40), '') // in the ocean

  const c = await join_('luoghi')
  const taken = await sharp({ create: { width: 300, height: 200, channels: 3, background: '#4a4' } })
    .withExif({ IFD3: { GPSLatitudeRef: 'S', GPSLatitude: '33/1 51/1 2448/100', GPSLongitudeRef: 'E', GPSLongitude: '151/1 12/1 5508/100' } }).jpeg().toBuffer()
  await upload(c, taken, { hash: sha(taken), name: 'a.jpg' })
  const file = join(work, 'v.mp4')
  execFileSync('ffmpeg', ['-v', 'error', '-y', '-f', 'lavfi', '-i', 'testsrc=s=160x120:d=1', '-pix_fmt', 'yuv420p', '-metadata', 'location=+41.8902+012.4922/', file])
  const video = readFileSync(file)
  await upload(c, video, { hash: sha(video), name: 'v.mp4' })
  let places: string[] = []
  for (let n = 0; n < 50 && places.filter(Boolean).length < 2; n++) {
    places = (await state(c)).items.map((i) => i.place).sort()
    await new Promise((r) => setTimeout(r, 100))
  }
  assert.deepEqual(places, ['Roma', 'Sydney (Australia)'])
})

test('foto simili: stessa scena o copie, con la migliore per prima', async () => {
  const minute = 60_000
  const flip = (look: string, bits: number) => {
    let n = BigInt(`0x${look.slice(0, 32)}`)
    for (let i = 0; i < bits; i++) n ^= 1n << BigInt((i * 37) % 128)
    return n.toString(16).padStart(32, '0') + look.slice(32)
  }
  const a = '0123456789abcdef0f1e2d3c4b5a6978808080', b = 'fedcba9876543210f0e1d2c3b4a59687808080'
  const shot = (id: number, look: string, at: number, extra: Partial<Item> = {}): Item => ({
    id, hash: `${id}`, name: `${id}`, video: false, date: at * minute, album: '', width: 4000, height: 3000, size: 5, duration: 0, mime: 'image/jpeg',
    favorite: false, trashedAt: 0, screenshot: false, place: '', look, quality: 1, ...extra })
  const ids = (...items: Item[]) => similar(items).map((g) => g.map((i) => i.id))
  assert.deepEqual(ids(shot(1, a, 0), shot(2, flip(a, 20), 1, { quality: 3 }), shot(3, b, 2), shot(4, flip(a, 5), 3)), [[2, 1, 4]])
  assert.deepEqual(ids(shot(1, a, 0, { favorite: true }), shot(2, a, 1, { quality: 3 })), [[1, 2]], 'una preferita resta')
  assert.deepEqual(ids(shot(1, a, 0), shot(2, flip(a, 20), 60)), [], 'la stessa inquadratura un’ora dopo è un’altra foto')
  assert.deepEqual(ids(shot(1, a, 0), shot(2, flip(a, 5), 9999, { width: 1600, height: 1200, quality: 0.4 })), [[1, 2]], 'una copia ha qualsiasi data')
  assert.deepEqual(ids(shot(1, a, 0), shot(2, a, 9999, { width: 3000 })), [], 'un ritaglio non è una copia')
  assert.deepEqual(ids(shot(1, a, 0), shot(2, `${a.slice(0, 32)}ff8080`, 9999)), [], 'colori diversi')
  assert.deepEqual(ids(shot(1, a, 0), shot(2, '', 0), shot(3, '', 0), shot(4, a, 0, { video: true })), [])
  // A slow turn: each shot looks like the one before, the last has nothing of the first.
  assert.deepEqual(ids(...[0, 20, 40, 60].map((bits, i) => shot(i + 1, flip(a, bits), i))), [[3, 4], [1, 2]])
  // A large library doesn't freeze the page.
  let seed = 7
  const random = () => { seed = Math.imul(seed ^ (seed >>> 15), 0x2c1b3c6d) + 0x9e3779b9 | 0; return (seed >>> 0).toString(16).padStart(8, '0') }
  const many = Array.from({ length: 30_000 }, (_, i) => shot(i + 1, `${random()}${random()}${random()}${random()}808080`, i / 4))
  const start = performance.now()
  assert.equal(similar([...many, shot(99_999, flip(many[5].look, 6), 1e6)]).length, 1)
  assert.ok(performance.now() - start < 3000, `${performance.now() - start} ms`)

  const c = await join_('pulizia')
  const noise = await sharp({ create: { width: 40, height: 30, channels: 3, background: '#000', noise: { type: 'gaussian', mean: 128, sigma: 60 } } }).png().toBuffer()
  const sharpOne = await sharp(noise).resize(1200, 900, { kernel: 'nearest' }).jpeg().toBuffer()
  const blurred = await sharp(sharpOne).blur(8).jpeg().toBuffer()
  const small = await sharp(sharpOne).resize(400).jpeg().toBuffer()
  for (const [n, body] of [blurred, sharpOne, small].entries()) await upload(c, body, { hash: sha(body), name: `${n}.jpg`, date: n * 86_400_000 })
  await settle(c)
  let groups: string[][] = []
  for (let n = 0; n < 50 && groups[0]?.length !== 3; n++) {
    groups = similar((await state(c)).items).map((g) => g.map((i) => i.name))
    await new Promise((r) => setTimeout(r, 100))
  }
  assert.deepEqual(groups, [['1.jpg', '0.jpg', '2.jpg']])
})

test('persone e animali: gruppi, nomi e ritratti uguali per tutti i dispositivi', async () => {
  const c = await join_('volti')
  const ids: number[] = []
  for (const color of ['#a00', '#0a0', '#00a', '#aa0']) {
    const body = await photo(color)
    ids.push((await upload(c, body, { hash: sha(body), name: `${color}.jpg` })).body.id)
  }
  const [a, b, d, e] = ids
  const vector = (n: number, size = 128, noise = 0) => Buffer.from(Float32Array.from({ length: size }, (_, i) => (i === n ? 1 : i === size - 1 ? noise : 0)).buffer).toString('base64')
  const face = (n: number, name = '', noise = 0) => ({ animal: false, name, box: [0.4, 0.4, 0.1, 0.2], vector: vector(n, 128, noise) })
  const list = async (q = '') => await (await get(c, `/api/faces${q}`)).json() as Faces
  const before = (await state(c)).faces
  // Two people in the first photo, though they look the same; a passer-by in the last.
  assert.equal((await post(c, '/api/faces', { photos: [{ id: a, faces: [face(0), face(0)] }, { id: b, faces: [face(0, '', 0.3), { ...face(5), animal: true, vector: vector(5, 384) }] }, { id: e, faces: [face(9)] }] })).status, 200)
  assert.notEqual((await state(c)).faces, before)
  let found = await list()
  assert.deepEqual(found.subjects.map((s) => s.items.toSorted()), [[a, b]])
  assert.equal(found.looked, undefined)
  assert.equal((await get(c, `/api/faces/${found.subjects[0].id}/cover/${found.subjects[0].cover}`)).headers.get('cache-control'), 'no-store')
  // Another phone looks at the same photo: it counts once.
  await post(c, '/api/faces', { photos: [{ id: a, faces: [face(3), face(4)] }, { id: d, faces: [face(7, 'Anna')] }] })
  found = await list('?phone')
  assert.deepEqual(found.looked!.toSorted(), ids.toSorted())
  assert.deepEqual(found.subjects.map((s) => s.name), ['', 'Anna'])
  assert.equal(Buffer.from(found.subjects[0].sum!, 'base64').length, 512)
  // Two names stay two people, however alike they look.
  const twin = await photo('#0aa')
  await post(c, '/api/faces', { photos: [{ id: (await upload(c, twin, { hash: sha(twin), name: 'twin.jpg' })).body.id, faces: [face(7, 'Bice')] }] })
  assert.deepEqual((await list()).subjects.map((s) => s.name), ['', 'Anna', 'Bice'])
  // The same name joins two groups, an animal with that name is somebody else.
  const [first, anna] = found.subjects
  assert.deepEqual((await post(c, `/api/faces/${first.id}/name`, { name: ' anna ' })).body, { id: anna.id })
  found = await list()
  assert.deepEqual(found.subjects.map((s) => s.items.length), [3, 1])
  assert.deepEqual(found.subjects[0].items.toSorted(), [a, b, d].toSorted())
  assert.equal((await post(c, `/api/faces/${first.id}/name`, { name: 'x' })).status, 404)
  // In the trash they are hidden, deleted for good they are forgotten.
  await settle(c)
  await post(c, '/api/trash', { ids: [a, b] })
  assert.deepEqual((await list()).subjects[0].items, [d])
  await post(c, '/api/erase', { ids: [a, b] })
  assert.deepEqual((await list('?phone')).looked!.slice(0, 2), [d, e])
  assert.equal((await post(c, '/api/faces', { photos: [{ id: d, faces: [{ ...face(1), vector: 'AAAA' }] }] })).status, 400)
  assert.deepEqual((await list()).subjects.length, 2)
  await post(c, '/api/faces/clear', {})
  assert.deepEqual((await list('?phone')).looked, [])
})

test('testo nelle foto: dritto, di traverso, capovolto, e niente dove non ce n’è', async () => {
  const c = await join_('testo')
  const sign = await sheet('Farmacia Città')
  const read = async (body: Buffer, name: string) => {
    const { id } = (await upload(c, body, { hash: sha(body), name })).body
    const r = await get(c, `/api/media/${id}/text`)
    assert.equal(r.headers.get('cache-control'), 'no-store')
    return await r.json() as Word[]
  }
  for (const turn of [0, 90, 180]) {
    const words = await read(await sharp(sign).rotate(turn).png().toBuffer(), `${turn}.png`)
    assert.equal(textOf(words), 'Farmacia Città\nTotale 13,30', `ruotata di ${turn}`)
    assert.equal(textOf(words, [1, 2]), 'Città\nTotale')
    // The middle of "Totale", turned with the sheet.
    const [x, y] = turn === 0 ? [280, 390] : turn === 90 ? [900 - 390, 280] : [1400 - 280, 900 - 390]
    const [w, h] = turn === 90 ? [900, 1400] : [1400, 900]
    assert.deepEqual(nearestWord(words, x, y, w, h), { word: 2, far: 0 })
  }
  assert.deepEqual(await read(await photo('#357', 40, 30), 'vuota.jpg'), [])
  assert.equal((await get(c, '/api/media/999/text')).status, 404)
  assert.equal((await get({ cookie: '' }, '/api/media/1/text')).status, 401)
})

test('ricerca nel testo: il server lo legge da solo, e lo rilegge se la foto cambia', async () => {
  const c = await join_('cerca')
  const [one, two, plain] = [await sheet('Farmacia Città'), await sheet('Panificio Rossi'), await photo('#468')]
  const { id } = (await upload(c, one, { hash: sha(one), name: 'a.png', album: 'Fogli', date: '1700000000000' })).body
  const none = (await upload(c, plain, { hash: sha(plain), name: 'b.jpg', date: '1700000001000' })).body.id
  // On one line, so that what goes to a new line is found too.
  assert.equal(await written(c, id), 'Farmacia Città Totale 13,30')
  const now = await state(c)
  assert.equal(now.items.find((i) => i.id === none)!.text, '')
  await free(() => writeFileSync(join(media, 'cerca', 'Fogli', 'a.png'), two))
  await post(c, '/api/scan', {})
  assert.equal(await written(c, id), 'Panificio Rossi Totale 13,30')
  const changed = await state(c, now.revision)
  assert.deepEqual([changed.reset, changed.items.map((i) => i.id)], [false, [id]])
  // Deleted for good: its text too.
  await post(c, '/api/trash', { ids: [id] })
  await post(c, '/api/erase', { ids: [id] })
  const users = join(work, 'data', 'users')
  const db = new DatabaseSync(join(users, readdirSync(users).sort((a, b) => Number(b) - Number(a))[0], 'dgallery.db'))
  assert.deepEqual({ ...db.prepare('SELECT state, text FROM media WHERE id = ?').get(id) }, { state: 'erased', text: null })
  db.close()
})

test('volti di una foto: si vede chi è stato trovato e si corregge chi è', async () => {
  const c = await join_('correggi')
  const ids: number[] = []
  for (const color of ['#b00', '#0b0', '#00b']) {
    const body = await photo(color)
    ids.push((await upload(c, body, { hash: sha(body), name: `${color}.jpg` })).body.id)
  }
  const [a, b, d] = ids
  const face = (n: number, x: number, name = '', animal = false) => ({ animal, name, box: [x, 0.4, 0.1, 0.2],
    vector: Buffer.from(Float32Array.from({ length: animal ? 384 : 128 }, (_, i) => Number(i === n)).buffer).toString('base64') })
  await post(c, '/api/faces', { photos: [
    { id: a, faces: [face(1, 0.6, 'Bice'), face(0, 0.1, 'Anna'), face(2, 0.3, 'Fido', true)] },
    { id: b, faces: [face(0, 0.1, 'Anna')] },
    { id: d, faces: [face(5, 0.2)] },
  ] })
  const inPhoto = async (id: number) => await (await get(c, `/api/media/${id}/faces`)).json() as PhotoFace[]
  const names = async (id: number) => (await inPhoto(id)).map((f) => f.name)
  const move = (id: number, body: unknown) => post(c, `/api/media/${id}/faces`, body)
  const list = async () => await (await get(c, '/api/faces?phone')).json() as Faces
  const looks = async (name: string) => { const s = Buffer.from((await list()).subjects.find((p) => p.name === name)!.sum!, 'base64'); return [0, 1, 5].map((i) => s.readFloatLE(i * 4)) }
  // Left to right, a passer-by too: GET /api/faces doesn't show them.
  assert.deepEqual(await names(a), ['Anna', 'Fido', 'Bice'])
  assert.deepEqual((await inPhoto(a))[0].box, [0.1, 0.4, 0.1, 0.2])
  assert.deepEqual(await names(d), [''])
  const [anna, fido, bice] = (await inPhoto(a)).map((f) => f.subject)
  const passer = (await inPhoto(d))[0].subject

  // The stranger was Anna: her group learns how she looks there, theirs is gone.
  const { revision } = await list()
  assert.deepEqual(await move(d, { from: passer, to: anna }), { status: 200, body: { id: anna } })
  assert.deepEqual(await names(d), ['Anna'])
  assert.deepEqual(await looks('Anna'), [2, 0, 1])
  assert.notEqual((await list()).revision, revision)
  assert.equal((await move(d, { from: passer, to: anna })).status, 404)
  // Both are in the photo: they change places.
  assert.equal((await move(a, { from: anna, to: bice })).body.id, bice)
  assert.deepEqual(await names(a), ['Bice', 'Fido', 'Anna'])
  assert.deepEqual([await looks('Anna'), await looks('Bice')], [[1, 1, 1], [1, 0, 0]])
  // By name: whoever has it already, or someone new. An animal never becomes a person.
  assert.equal((await move(b, { from: anna, name: ' bice ' })).body.id, bice)
  const carla = (await move(b, { from: bice, name: 'Carla' })).body.id
  assert.deepEqual((await list()).subjects.map((s) => [s.name, s.items.length]).toSorted(), [['Anna', 2], ['Bice', 1], ['Carla', 1], ['Fido', 1]])
  assert.deepEqual(await looks('Carla'), [1, 0, 0])
  assert.equal((await move(a, { from: fido, to: carla })).status, 404)
  assert.notEqual((await move(a, { from: fido, name: 'Anna' })).body.id, anna)
  for (const wrong of [{}, { from: 'x', to: 1 }, { from: carla, to: 'x' }]) assert.equal((await move(b, wrong)).status, 400)
  assert.equal((await get({ ...await join_('estraneo') }, `/api/media/${a}/faces`)).status, 404)

  // A library of 1.2.1 has no vectors: the faces move all the same, and what the groups know stays as it was.
  await stop()
  const accounts = new DatabaseSync(join(work, 'data', 'accounts.db'))
  const { id } = accounts.prepare("SELECT id FROM users WHERE username = 'correggi'").get() as { id: number }
  accounts.close()
  const db = new DatabaseSync(join(work, 'data', 'users', String(id), 'dgallery.db'))
  db.exec('ALTER TABLE face DROP COLUMN vector')
  db.close()
  await start()
  const before = await looks('Anna')
  assert.equal((await move(d, { from: anna, name: '' })).status, 200)
  assert.deepEqual(await names(d), [''])
  assert.deepEqual(await looks('Anna'), before)
})

test('sezione protetta: senza PIN non si legge niente, né dal server né dal disco', async () => {
  const c = await join_('segreto')
  const other = { ...c } // another browser, same account
  const call = async (who: Client, path: string, body: unknown = {}) => {
    const r = await fetch(`${base}/api/vault${path}`, { method: 'POST', headers: { cookie: who.cookie }, body: Buffer.isBuffer(body) ? new Uint8Array(body) : JSON.stringify(body) })
    const set = r.headers.get('set-cookie')
    if (set) who.cookie = `${who.cookie.split('; ')[0]}; ${set.split(';')[0]}`
    return { status: r.status, body: await r.json() as any, cookie: set }
  }
  const items = async (who: Client) => { const r = await get(who, '/api/vault/items'); return { status: r.status, items: r.ok ? (await r.json() as { items: Item[] }).items : [] } }
  const root = join(media, 'segreto')
  const one = await sharp({ create: { width: 640, height: 480, channels: 3, background: '#000', noise: { type: 'gaussian', mean: 128, sigma: 30 } } })
    .composite([{ input: await sharp(await sheet('Codice 4471')).resize(480).toBuffer() }]).jpeg().toBuffer()
  const { id } = (await upload(c, one, { hash: sha(one), name: 'mare.jpg', album: 'Camera', date: '1700000000000', favorite: '1' })).body
  mkdirSync(join(root, 'Copie'))
  writeFileSync(join(root, 'Copie', 'copia.jpg'), one) // the same photo, twice
  await post(c, '/api/scan', {})
  await settle(c)
  const vector = Buffer.from(new Float32Array(128).fill(1).buffer).toString('base64')
  await post(c, '/api/faces', { photos: [{ id, faces: [{ animal: false, name: 'Ada', box: [0, 0, 1, 1], vector }] }] })
  const secret_ = 'Codice 4471 Totale 13,30'
  assert.equal(await written(c, id), secret_)
  const before = (await state(c)).items.find((i) => i.id === id)!

  assert.equal((await call(c, '/open', { pin: '271828' })).status, 404)
  for (const pin of ['12345', '111111', '345678', '876543', 'abcdef', '']) assert.equal((await call(c, '/setup', { pin })).status, 400, pin)
  const made = await call(c, '/setup', { pin: '271828' })
  assert.match(made.cookie!, /Path=\/api\/vault; HttpOnly; SameSite=Strict/)
  assert.equal((await call(c, '/setup', { pin: '314159' })).status, 409)

  // In: the photo and its copy leave the library, the folder, the thumbnails and the faces.
  const { revision } = await state(c)
  assert.equal((await call(c, '/add', { ids: [id] })).status, 200)
  const after = await state(c, revision)
  assert.equal(after.gone.length, 2)
  assert.deepEqual((await state(c)).items, [])
  assert.ok(!existsSync(join(root, 'Camera/mare.jpg')) && !existsSync(join(root, 'Copie/copia.jpg')))
  assert.equal((await get(c, `/api/media/${id}/thumb`)).status, 404)
  assert.equal((await get(c, `/api/media/${id}/file`)).status, 404)
  assert.deepEqual((await (await get(c, '/api/faces')).json() as Faces).subjects, [])
  const files = readdirSync(work, { recursive: true, withFileTypes: true }).filter((f) => f.isFile()).map((f) => join(f.parentPath, f.name))
  const jpeg = one.subarray(-900, -800)
  assert.deepEqual(files.filter((f) => [jpeg, 'mare.jpg', secret_].some((b) => readFileSync(f).includes(b))), [], 'né la foto, né il nome, né il testo sul disco')
  // No phone sends it back, and nobody finds it by uploading it.
  assert.deepEqual((await post(c, '/api/check', { hashes: [sha(one)] })).body[sha(one)], { state: 'erased', protected: true })
  assert.equal((await upload(c, one, { hash: sha(one), name: 'mare.jpg' })).body.protected, true)
  assert.deepEqual((await state(c)).items, [])

  const [kept] = (await items(c)).items
  const { look, quality, ...rest } = before
  assert.deepEqual({ ...kept, look, quality }, { ...rest, id: kept.id, look, quality, text: '' })
  assert.ok(kept.id < 0)
  const at = (kind: string) => `/api/vault/${-kept.id}/${kind}`
  for (const kind of ['thumb', 'preview', 'file']) {
    const r = await get(c, at(kind))
    assert.equal(r.status, 200)
    assert.equal(r.headers.get('cache-control'), 'no-store')
    if (kind === 'file') assert.deepEqual(Buffer.from(await r.arrayBuffer()), one)
    // Same account, but it never gave the PIN.
    assert.equal((await get(other, at(kind))).status, 423)
  }
  for (const [range, from, to] of [['bytes=5-20', 5, 21], ['bytes=16-31', 16, 32], ['bytes=33-', 33, one.length], ['bytes=-7', one.length - 7, one.length]] as const) {
    const r = await fetch(base + at('file'), { headers: { cookie: c.cookie, range } })
    assert.equal(r.status, 206)
    assert.deepEqual(Buffer.from(await r.arrayBuffer()), one.subarray(from, to), range)
  }
  assert.equal((await items(other)).status, 423)
  for (const path of ['/add', '/restore', '/erase', '/upload?name=a.jpg', '/device', '/pin']) assert.equal((await call(other, path, { ids: [id] })).status, 423, path)
  // The token of this browser is worth nothing with the login of another one, even of the same person.
  const again = await fetch(`${base}/api/login`, { method: 'POST', body: JSON.stringify({ username: 'segreto', password: 'segreta' }) })
  assert.equal((await items({ ...c, cookie: `${again.headers.get('set-cookie')!.split(';')[0]}; ${c.cookie.split('; ')[1]}` })).status, 423)

  // A video straight in.
  const film = join(work, 'segreto.mp4')
  execFileSync('ffmpeg', ['-v', 'error', '-y', '-f', 'lavfi', '-i', 'testsrc=s=160x120:d=2', '-pix_fmt', 'yuv420p', film])
  const video = readFileSync(film)
  rmSync(film)
  assert.deepEqual((await call(c, `/upload?name=film.mp4&album=Mare&size=${video.length}&modified=1600000000000`, video)).body, { state: 'ok', hash: sha(video) })
  const clip = (await items(c)).items.find((i) => i.video)!
  assert.deepEqual([clip.name, clip.album, clip.width, clip.duration, clip.date], ['film.mp4', 'Mare', 160, 2000, 1600000000000])
  assert.equal((await get(c, `/api/vault/${-clip.id}/thumb`)).status, 200)
  assert.deepEqual((await state(c)).items, [])
  assert.equal((await post(c, '/api/check', { hashes: [sha(video)] })).body[sha(video)].protected, true)
  assert.deepEqual(readdirSync(join(root, '.caricamenti')), [])

  // A device with its own secret; then a new PIN sends everybody out.
  const secret = randomBytes(32).toString('base64')
  const device = (await call(c, '/device', { name: 'Telefono', secret })).body.id
  assert.equal((await call(other, '/open', { device, secret: randomBytes(32).toString('base64') })).status, 403)
  assert.equal((await call(other, '/open', { device, secret })).status, 200)
  assert.equal((await items(other)).items.length, 2)
  assert.equal((await call(c, '/pin', { current: '000001', pin: '314159' })).status, 403)
  assert.equal((await call(c, '/pin', { current: '271828', pin: '314159' })).status, 200)
  assert.equal((await items(other)).status, 423)
  assert.equal((await items(c)).items.length, 2)
  await call(c, '/lock')
  assert.equal((await items(c)).status, 423)

  // Everything is still there after a restart, and still closed.
  await stop()
  await start()
  assert.equal((await items(c)).status, 423)
  const tries = [] // many at once don't get around the limit
  for (const r of await Promise.all(Array.from({ length: 9 }, () => call({ ...other }, '/open', { pin: '271828' })))) tries.push(r.status)
  assert.deepEqual(tries.sort(), [403, 403, 403, 403, 403, 429, 429, 429, 429])
  const late = await call(c, '/open', { pin: '314159' })
  assert.equal(late.status, 429, 'anche il PIN giusto aspetta')
  assert.ok(late.body.wait > 20)
  await call(c, '/open', { device, secret })
  assert.equal((await items(c)).items.length, 2)

  // Out: the photo is the one of before, in its album.
  assert.equal((await call(c, '/restore', { ids: [kept.id] })).status, 200)
  assert.deepEqual(readFileSync(join(root, 'Camera/mare.jpg')), one)
  await settle(c)
  await written(c, (await state(c)).items[0].id)
  const [back] = (await state(c)).items
  assert.deepEqual({ ...back, id: 0 }, { ...before, id: 0 })
  assert.equal((await post(c, '/api/check', { hashes: [sha(one)] })).body[sha(one)].state, 'ok')
  assert.equal((await call(c, '/erase', { ids: [clip.id] })).status, 200)
  assert.deepEqual((await items(c)).items, [])
  assert.deepEqual(readdirSync(join(root, '.protetti')), [])
  assert.equal((await post(c, '/api/check', { hashes: [sha(video)] })).body[sha(video)].state, 'erased')

  // Without PIN and device the password of the account closes the section for good.
  await call(c, '/add', { ids: [back.id] })
  assert.equal((await call(other, '/destroy', { password: 'sbagliata' })).status, 400)
  assert.equal((await call(other, '/destroy', { password: 'segreta' })).status, 200)
  assert.deepEqual(await (await get(c, '/api/vault')).json(), { set: false, devices: [] })
  assert.equal((await items(c)).status, 423)
  assert.ok(!existsSync(join(root, '.protetti')))
})

test('una libreria di una versione precedente si aggiorna da sola', async () => {
  const c = await join_('vecchia')
  const body = await sheet('Vecchia Bottega')
  const { id: item } = (await upload(c, body, { hash: sha(body), name: 'Screenshot_1.png' })).body
  await settle(c)
  await written(c, item)
  const before = await state(c)
  const users = join(work, 'data', 'users')
  const id = readdirSync(users).sort((a, b) => Number(b) - Number(a))[0]
  const without = async (columns: string[]) => {
    await stop()
    const db = new DatabaseSync(join(users, id, 'dgallery.db'))
    for (const column of columns) db.exec(`ALTER TABLE media DROP COLUMN ${column}`)
    db.close()
    await start()
    await settle(c)
    await written(c, item)
  }
  await without(['read', 'screenshot', 'place', 'look', 'quality', 'text'])
  const now = await state(c, before.revision)
  assert.equal(now.reset, true) // the phones and the browsers download the new fields
  assert.deepEqual(now.items, before.items)
  // From 1.6.0 only the text is missing: it arrives as a change, without downloading everything again.
  await without(['text'])
  const after = await state(c, now.revision)
  assert.deepEqual([after.reset, after.items], [false, before.items])
})

test('tutto resta dopo un riavvio', async () => {
  const login = async () => {
    const r = await fetch(`${base}/api/login`, { method: 'POST', body: JSON.stringify({ username: 'ida', password: 'segreta' }) })
    return { cookie: r.headers.get('set-cookie')!.split(';')[0] }
  }
  const before = await state(await login())
  await stop()
  await start()
  const again = await state(await login(), before.revision)
  assert.deepEqual([again.reset, again.items.length], [false, 0])
  assert.ok(statSync(join(work, 'data/accounts.db')).size > 0)
})
