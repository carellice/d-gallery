import { AsyncLocalStorage } from 'node:async_hooks'
import { DatabaseSync } from 'node:sqlite'
import { randomBytes } from 'node:crypto'
import { mkdirSync } from 'node:fs'
import { join } from 'node:path'

// Data of one account. Every account has its own SQLite file under data/users/<id>/ and its own
// folder of photos under MEDIA_DIR/<username>/, picked per request with withUser(): the functions
// below never take a user id, they just read and write "the current account".

export const dataDir = process.env.DATA_DIR ?? join(process.cwd(), 'data')
mkdirSync(dataDir, { recursive: true })
export const mediaDir = process.env.MEDIA_DIR ?? join(dataDir, 'media')
mkdirSync(mediaDir, { recursive: true })

// The files are the truth: a row says what the last scan or upload found at [path], relative to the
// account folder. state: "ok"; "missing" when the file is not there any more (it may come back: the
// disk was not mounted, the folder was moved); "erased" when it was deleted from the trash; "protected"
// when it went into the protected section (vault.ts), and here nothing remains but its hash. These last
// rows stay, so a phone that still has that photo does not send it again.
const schema = `
CREATE TABLE IF NOT EXISTS media (
  id INTEGER PRIMARY KEY AUTOINCREMENT, hash TEXT NOT NULL, path TEXT UNIQUE,
  size INTEGER NOT NULL, mtime INTEGER NOT NULL, video INTEGER NOT NULL, date INTEGER NOT NULL,
  width INTEGER NOT NULL, height INTEGER NOT NULL, duration INTEGER NOT NULL,
  favorite INTEGER NOT NULL DEFAULT 0, trashedAt INTEGER NOT NULL DEFAULT 0,
  state TEXT NOT NULL DEFAULT 'ok', rev INTEGER NOT NULL,
  read INTEGER NOT NULL DEFAULT 0, screenshot INTEGER NOT NULL DEFAULT 0, place TEXT NOT NULL DEFAULT '',
  look TEXT NOT NULL DEFAULT '', quality REAL NOT NULL DEFAULT 0, text TEXT);
CREATE INDEX IF NOT EXISTS index_media_hash ON media (hash);
CREATE INDEX IF NOT EXISTS index_media_rev ON media (rev);
CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS subject (id INTEGER PRIMARY KEY AUTOINCREMENT, animal INTEGER NOT NULL, name TEXT NOT NULL, sum BLOB NOT NULL);
CREATE TABLE IF NOT EXISTS face (media INTEGER NOT NULL, subject INTEGER NOT NULL, x REAL NOT NULL, y REAL NOT NULL, w REAL NOT NULL, h REAL NOT NULL, vector BLOB,
  PRIMARY KEY (media, subject)) WITHOUT ROWID;
CREATE INDEX IF NOT EXISTS index_face_subject ON face (subject);
CREATE TABLE IF NOT EXISTS looked (media INTEGER PRIMARY KEY);
`

// Columns added after 1.1.0: a library made before gets them when it opens.
const added = {
  read: 'INTEGER NOT NULL DEFAULT 0', screenshot: 'INTEGER NOT NULL DEFAULT 0', place: "TEXT NOT NULL DEFAULT ''",
  look: "TEXT NOT NULL DEFAULT ''", quality: 'REAL NOT NULL DEFAULT 0',
}

export type Row = {
  id: number; hash: string; path: string | null; size: number; mtime: number; video: number; date: number
  width: number; height: number; duration: number; favorite: number; trashedAt: number
  state: 'ok' | 'missing' | 'erased' | 'protected'; rev: number
  /** Which version of media.read() has looked inside the file: 0 is none. */
  read: number; screenshot: number; place: string; look: string; quality: number
  /** What is written in the photo; null until somebody has read it. */
  text: string | null
}

// --- accounts: every account has its own database, picked per request -------------------------

export type Owner = { id: number; username: string }
type UserData = { id: number; db: DatabaseSync; root: string; thumbs: string; epoch: string; rev: number }

const opened = new Map<number, UserData>()
const current = new AsyncLocalStorage<UserData>()

export const userDir = (userId: number) => join(dataDir, 'users', String(userId))

function open(owner: Owner): UserData {
  const known = opened.get(owner.id)
  if (known) return known
  const dir = userDir(owner.id)
  const thumbs = join(dir, 'thumbs')
  mkdirSync(thumbs, { recursive: true })
  const root = join(mediaDir, owner.username)
  mkdirSync(root, { recursive: true })
  const db = new DatabaseSync(join(dir, 'dgallery.db'))
  db.exec('PRAGMA journal_mode = WAL; PRAGMA secure_delete = ON;') // what is deleted doesn't stay in the free space of the file
  db.exec(schema)
  const columns = new Set((db.prepare('PRAGMA table_info(media)').all() as { name: string }[]).map((c) => c.name))
  const missing = Object.entries(added).filter(([name]) => !columns.has(name))
  for (const [name, type] of missing) db.exec(`ALTER TABLE media ADD COLUMN ${name} ${type}`)
  // Every file is read again to fill the new fields, and the clients, with another epoch, download everything again.
  if (missing.length) db.exec("UPDATE media SET read = 0; DELETE FROM meta WHERE key = 'epoch'")
  // Added after 1.6.0: it fills up little by little, and every text reaches the clients as a change of its photo.
  if (!columns.has('text')) db.exec('ALTER TABLE media ADD COLUMN text TEXT')
  // Added after 1.2.1: the faces found before stay without it.
  if (!db.prepare("SELECT 1 FROM pragma_table_info('face') WHERE name = 'vector'").get()) db.exec('ALTER TABLE face ADD COLUMN vector BLOB')
  db.prepare("INSERT OR IGNORE INTO meta (key, value) VALUES ('epoch', ?)").run(randomBytes(6).toString('hex'))
  const { value: epoch } = db.prepare("SELECT value FROM meta WHERE key = 'epoch'").get() as { value: string }
  const { rev } = db.prepare('SELECT COALESCE(MAX(rev), 0) AS rev FROM media').get() as { rev: number }
  const data = { id: owner.id, db, root, thumbs, epoch, rev: Number(rev) }
  opened.set(owner.id, data)
  return data
}

/** Runs [work] on the data of [owner]: every function of this module then reads and writes there. */
export function withUser<T>(owner: Owner, work: () => T): T {
  return current.run(open(owner), work)
}

export function closeUser(userId: number) {
  opened.get(userId)?.db.close()
  opened.delete(userId)
}

function user(): UserData {
  const data = current.getStore()
  if (!data) throw new Error('Nessun account attivo')
  return data
}

/** The account's folder of photos and videos. */
export const root = () => user().root
export const thumbsDir = () => user().thumbs
export const currentUserId = () => user().id
export const database = () => user().db

/** What was deleted leaves the journal of the database too, not only the database. */
export const scrub = () => user().db.exec('PRAGMA wal_checkpoint(TRUNCATE)')

export function transaction(work: () => void) {
  const { db } = user()
  db.exec('BEGIN')
  try {
    work()
    db.exec('COMMIT')
  } catch (e) {
    db.exec('ROLLBACK')
    throw e
  }
}

const all = (sql: string, ...values: (string | number)[]) => user().db.prepare(sql).all(...values) as unknown as Row[]

// --- media -------------------------------------------------------------------------------------

export const rows = () => all('SELECT * FROM media')
export const hasFiles = () => all("SELECT * FROM media WHERE state = 'ok' LIMIT 1").length > 0
export const byId = (id: number): Row | undefined => all('SELECT * FROM media WHERE id = ?', id)[0]
export const byPath = (path: string): Row | undefined => all('SELECT * FROM media WHERE path = ?', path)[0]
/** Files that this version of the server has not looked inside yet, newest first. */
export const unread = (version: number) => all("SELECT * FROM media WHERE state = 'ok' AND read < ? ORDER BY date DESC", version)
/** Photos whose text nobody has read yet, newest first. */
export const unwritten = () => all("SELECT * FROM media WHERE state = 'ok' AND video = 0 AND trashedAt = 0 AND text IS NULL ORDER BY date DESC")
export const byHash = (hash: string) => all('SELECT * FROM media WHERE hash = ? ORDER BY id', hash)

export type Fields = Partial<Omit<Row, 'id' | 'rev'>>

/**
 * Every write stamps the rows with a new revision: clients ask only for what changed since theirs.
 * With [quiet] there is nothing new to show, and nobody downloads the rows again.
 */
export function update(ids: number[], fields: Fields, quiet = false) {
  const { db } = user()
  const rev = quiet ? null : ++user().rev
  const keys = Object.keys(fields) as (keyof Fields)[]
  const query = db.prepare(`UPDATE media SET ${keys.map((k) => `${k} = ?`).join(', ')}, rev = COALESCE(?, rev) WHERE id = ?`)
  transaction(() => { for (const id of ids) query.run(...keys.map((k) => fields[k] as string | number | null), rev, id) })
}

export function insert(fields: Omit<Row, 'id' | 'rev' | 'trashedAt' | 'state' | 'read' | 'screenshot' | 'place' | 'look' | 'quality' | 'text'>): number {
  const rev = ++user().rev
  const keys = [...Object.keys(fields), 'rev']
  return Number(user().db.prepare(`INSERT INTO media (${keys.join(', ')}) VALUES (${keys.map(() => '?').join(', ')})`)
    .run(...(Object.values(fields) as (string | number | null)[]), rev).lastInsertRowid)
}

// --- revisions ---------------------------------------------------------------------------------

/** "<epoch>-<number>": the epoch changes with the database, so a phone never trusts a number of another library. */
export const revision = () => `${user().epoch}-${user().rev}`

/** Rows changed since [since], or null when the client must start over. */
export function changes(since: string): Row[] | null {
  const [epoch, number] = since.split('-')
  const rev = Number(number)
  if (epoch !== user().epoch || !Number.isInteger(rev) || rev > user().rev) return null
  return all('SELECT * FROM media WHERE rev > ?', rev)
}
