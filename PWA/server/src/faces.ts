import type { Box, Faces, PhotoFace } from '../../shared/media.ts'
import * as data from './db.ts'

// People and animals. The phones find the faces and send how each one looks, as a vector of numbers; here they
// become groups with a name, the same on every device. Same rules as Groups and FaceStore in Faces.kt.

/** How alike two vectors must be: a little strict, two groups to join are better than two people mixed up. */
const ALIKE = { person: 0.42, animal: 0.6 }
const SIZE = { person: 128, animal: 384 }
const kind = (animal: boolean) => (animal ? 'animal' as const : 'person' as const)

export type Sent = { animal: boolean; name: string; box: Box; vector: Float32Array }
export type SentPhoto = { id: number; faces: Sent[] }

type Subject = { id: number; animal: number; name: string; sum: Uint8Array }

const floats = (b: Uint8Array) => new Float32Array(b.buffer.slice(b.byteOffset, b.byteOffset + b.byteLength))
const bytes = (v: Float32Array) => new Uint8Array(v.buffer, v.byteOffset, v.byteLength)
const dot = (a: Float32Array, b: Float32Array) => { let s = 0; for (let i = 0; i < a.length; i++) s += a[i] * b[i]; return s }
const same = (a: string, b: string) => a.toLocaleLowerCase('it') === b.toLocaleLowerCase('it')

/** Checks what a phone sent; null when it is not what this server knows how to read. */
export function parse(raw: unknown): SentPhoto[] | null {
  if (!Array.isArray(raw) || raw.length > 200) return null
  const out: SentPhoto[] = []
  for (const p of raw as { id?: unknown; faces?: unknown }[]) {
    if (!Number.isInteger(p?.id) || !Array.isArray(p.faces) || p.faces.length > 200) return null
    const faces: Sent[] = []
    for (const f of p.faces as { animal?: unknown; name?: unknown; box?: unknown; vector?: unknown }[]) {
      const animal = f?.animal === true
      const packed = Buffer.from(typeof f?.vector === 'string' ? f.vector : '', 'base64')
      if (packed.length !== SIZE[kind(animal)] * 4) return null
      const vector = floats(packed)
      const length = Math.sqrt(dot(vector, vector))
      if (!Number.isFinite(length) || length === 0) return null
      const box = f.box
      if (!Array.isArray(box) || box.length !== 4 || !box.every((n) => typeof n === 'number' && n >= 0 && n <= 1)) return null
      faces.push({ animal, name: nameOf(f.name), box: box as Box, vector: vector.map((n) => n / length) })
    }
    out.push({ id: p.id as number, faces })
  }
  return out
}

export const nameOf = (raw: unknown) => (typeof raw === 'string' ? raw.trim().slice(0, 60) : '')

const touch = () => data.database().exec("INSERT INTO meta (key, value) VALUES ('faces', 1) ON CONFLICT (key) DO UPDATE SET value = value + 1")
/** Changes whenever the groups do: the clients ask for them again. */
export const revision = () => String((data.database().prepare("SELECT value FROM meta WHERE key = 'faces'").get() as { value: string } | undefined)?.value ?? '0')

/** Puts the faces of these photos in their groups. A photo that another phone has already looked at stays as it is. */
export function add(photos: SentPhoto[]) {
  const db = data.database()
  const groups = (db.prepare('SELECT * FROM subject').all() as unknown as Subject[]).map((s) => ({ ...s, animal: s.animal === 1, sum: floats(s.sum) }))
  data.transaction(() => {
    for (const photo of photos) {
      if (data.byId(photo.id)?.state !== 'ok') continue
      if (!db.prepare('INSERT OR IGNORE INTO looked (media) VALUES (?)').run(photo.id).changes) continue
      const taken = new Set<number>() // nobody is twice in the same photo
      for (const f of photo.faces) {
        const free = groups.filter((g) => g.animal === f.animal && !taken.has(g.id))
        const likeness = (sum: Float32Array) => dot(sum, f.vector) / (Math.sqrt(dot(sum, sum)) || 1)
        // The name was given by a person: it is worth more than the likeness. Two different names are two people.
        let group = f.name ? free.find((g) => same(g.name, f.name)) : undefined
        if (!group) {
          const [near] = free.filter((g) => !f.name || !g.name).map((g) => ({ g, like: likeness(g.sum) })).sort((a, b) => b.like - a.like)
          if (near && near.like >= ALIKE[kind(f.animal)]) group = near.g
        }
        if (!group) {
          const id = Number(db.prepare('INSERT INTO subject (animal, name, sum) VALUES (?, ?, ?)').run(f.animal ? 1 : 0, f.name, bytes(f.vector)).lastInsertRowid)
          group = { id, animal: f.animal, name: f.name, sum: f.vector.slice() }
          groups.push(group)
        } else {
          group.sum.forEach((n, i) => { group!.sum[i] = n + f.vector[i] })
          group.name ||= f.name
          db.prepare('UPDATE subject SET sum = ?, name = ? WHERE id = ?').run(bytes(group.sum), group.name, group.id)
        }
        taken.add(group.id)
        db.prepare('INSERT INTO face (media, subject, x, y, w, h, vector) VALUES (?, ?, ?, ?, ?, ?, ?)').run(photo.id, group.id, ...f.box, bytes(f.vector))
      }
    }
    touch()
  })
}

type Face = { media: number; subject: number; x: number; y: number; w: number; h: number }

/** Who is in the library. A face seen once is almost always a passer-by: it shows up with a second photo, or a name. */
export function list(forPhone: boolean): Faces {
  const db = data.database()
  const found = new Map<number, Face[]>()
  for (const f of db.prepare(`SELECT f.* FROM face f JOIN media m ON m.id = f.media WHERE m.state = 'ok' AND m.trashedAt = 0 ORDER BY m.date DESC`).all() as unknown as Face[]) {
    const list = found.get(f.subject)
    if (list) list.push(f)
    else found.set(f.subject, [f])
  }
  const subjects = (db.prepare('SELECT * FROM subject').all() as unknown as Subject[]).flatMap((s) => {
    const faces = found.get(s.id) ?? []
    if (faces.length < (s.name ? 1 : 2)) return []
    const cover = faces.reduce((a, b) => (b.w * b.h > a.w * a.h ? b : a)) // the closest look at them
    return [{ id: Number(s.id), animal: s.animal === 1, name: s.name, cover: cover.media, items: faces.map((f) => f.media), ...(forPhone && { sum: Buffer.from(s.sum).toString('base64') }) }]
  })
  const looked = forPhone ? (db.prepare('SELECT media FROM looked').all() as { media: number }[]).map((r) => r.media) : undefined
  return { revision: revision(), subjects, ...(looked && { looked }) }
}

export const boxOf = (subject: number, media: number) => {
  const f = data.database().prepare('SELECT * FROM face WHERE subject = ? AND media = ?').get(subject, media) as unknown as Face | undefined
  return f ? [f.x, f.y, f.w, f.h] as Box : null
}

/** Who is in this photo and where, left to right: passers-by too. */
export const inPhoto = (media: number) => (data.database().prepare(`SELECT f.subject, f.x, f.y, f.w, f.h, s.animal, s.name FROM face f JOIN subject s ON s.id = f.subject
  WHERE f.media = ? ORDER BY f.x`).all(media) as unknown as (Face & Subject)[]).map((f): PhotoFace => ({ subject: f.subject, animal: f.animal === 1, name: f.name, box: [f.x, f.y, f.w, f.h] }))

/**
 * In this photo it was not [from]: it is [to], or whoever has this [name], or someone new. When the right one is already
 * in the photo the two change places, because nobody is twice in the same photo. Answers with who it is now.
 */
export function move(media: number, from: number, to: number | null, name: string): number | null {
  const db = data.database()
  const at = (subject: number) => db.prepare('SELECT f.vector, s.animal FROM face f JOIN subject s ON s.id = f.subject WHERE f.media = ? AND f.subject = ?').get(media, subject) as { vector: Uint8Array | null; animal: number } | undefined
  const face = at(from)
  if (!face) return null
  const all = db.prepare('SELECT * FROM subject WHERE animal = ?').all(face.animal) as unknown as Subject[]
  const known = to != null ? all.find((s) => s.id === to) : name ? all.find((s) => same(s.name, name)) : undefined
  if (to != null && !known) return null
  if (known?.id === from) return from
  let id = known?.id ?? 0
  // shortcut: a face saved before 1.3.0 has no vector, and moving it doesn't teach how the two people look; it would take the phones sending it again.
  const learn = (subject: number, vector: Uint8Array | null, sign: 1 | -1) => {
    if (!vector) return
    const v = floats(vector)
    const { sum } = db.prepare('SELECT sum FROM subject WHERE id = ?').get(subject) as { sum: Uint8Array }
    db.prepare('UPDATE subject SET sum = ? WHERE id = ?').run(bytes(floats(sum).map((n, i) => n + sign * v[i])), subject)
  }
  data.transaction(() => {
    const other = known && at(id)
    if (!known) id = Number(db.prepare('INSERT INTO subject (animal, name, sum) VALUES (?, ?, ?)').run(face.animal, name, bytes(new Float32Array(SIZE[kind(face.animal === 1)]))).lastInsertRowid)
    const give = (a: number, b: number) => db.prepare('UPDATE face SET subject = ? WHERE media = ? AND subject = ?').run(b, media, a)
    if (other) {
      give(id, 0)
      learn(id, other.vector, -1)
      learn(from, other.vector, 1)
    }
    give(from, id)
    learn(from, face.vector, -1)
    learn(id, face.vector, 1)
    if (other) give(0, from)
    db.exec('DELETE FROM subject WHERE id NOT IN (SELECT subject FROM face)')
    touch()
  })
  return id
}

/** Gives a name. When someone of the same kind already has it the two become one: answers with the one that stays. */
export function rename(id: number, name: string): number | null {
  const db = data.database()
  const all = db.prepare('SELECT * FROM subject').all() as unknown as Subject[]
  const me = all.find((s) => s.id === id)
  if (!me) return null
  const twin = name ? all.find((s) => s.id !== id && s.animal === me.animal && same(s.name, name)) : undefined
  data.transaction(() => {
    if (!twin) db.prepare('UPDATE subject SET name = ? WHERE id = ?').run(name, id)
    else {
      const mine = floats(me.sum)
      db.prepare('UPDATE subject SET sum = ? WHERE id = ?').run(bytes(floats(twin.sum).map((n, i) => n + mine[i])), twin.id)
      db.prepare('UPDATE OR IGNORE face SET subject = ? WHERE subject = ?').run(twin.id, id)
      db.prepare('DELETE FROM face WHERE subject = ?').run(id)
      db.prepare('DELETE FROM subject WHERE id = ?').run(id)
    }
    touch()
  })
  return twin?.id ?? id
}

/** Nothing remains of who was in these photos: they were deleted, protected, or are not the same picture any more. */
export function forget(ids: number[]) {
  const db = data.database()
  let gone = 0
  for (const id of ids) {
    gone += Number(db.prepare('DELETE FROM looked WHERE media = ?').run(id).changes)
    db.prepare('DELETE FROM face WHERE media = ?').run(id)
  }
  if (!gone) return
  db.exec('DELETE FROM subject WHERE id NOT IN (SELECT subject FROM face)')
  touch()
}

/** Faces are biometric data: the owner can have them all deleted. */
export function clear() {
  const db = data.database()
  data.transaction(() => {
    for (const table of ['face', 'subject', 'looked']) db.exec(`DELETE FROM ${table}`)
    touch()
  })
  db.exec('VACUUM') // out of the free space of the file too
}
