// What the server knows about a photo or a video, as the web app and the Android app receive it
// (GET /api/state). Same meaning as Media in the Android app (Media.kt).

export type Item = {
  id: number
  /** SHA-256 of the file: the same photo on the phone and on the server has the same hash. */
  hash: string
  name: string
  video: boolean
  /** When it was taken, epoch milliseconds. */
  date: number
  /** Folder on the server, "" for the files outside any folder. */
  album: string
  width: number
  height: number
  size: number
  /** Milliseconds, 0 for photos. */
  duration: number
  mime: string
  favorite: boolean
  /** 0, or when it went to the trash. */
  trashedAt: number
  screenshot: boolean
  /** Where it was taken, "Saturnia (GR)" or "Parigi (Francia)"; "" when nobody knows. */
  place: string
  /** What the photo looks like (server/src/look.ts), "" for the videos and until the server has looked. */
  look: string
  /** How sharp and large it is: only good to choose among similar photos. */
  quality: number
  /** What is written in the photo, on one line, for the search; "" also until the server has read it. */
  text: string
}

export type State = {
  revision: string
  /** True: [items] is the whole library. False: only what changed since the revision the client sent. */
  reset: boolean
  items: Item[]
  /** Ids no longer in the library. */
  gone: number[]
  scanning: boolean
  /** The account folder as the user sees it on the server, and the free space there. */
  folder: string
  free: number
  /** Changes when the people and the animals do: ask for GET /api/faces again. */
  faces: string
  /** The account has a protected section (server/src/vault.ts). */
  vault: boolean
}

/** Left, top, width and height, from 0 to 1 of the upright photo. */
export type Box = [number, number, number, number]

/** GET /api/faces. */
export type Faces = {
  revision: string
  subjects: {
    id: number; animal: boolean; name: string
    /** The photo with the best look at them, for GET /api/faces/<id>/cover/<cover>. */
    cover: number
    items: number[]
    /** Only for the phones: the sum of the vectors, little endian floats in base64. */
    sum?: string
  }[]
  /** Only for the phones: the photos where nobody has to look for faces any more. */
  looked?: number[]
}

/** GET /api/media/<id>/faces: one of the faces in a photo. The name is "" until somebody gives one. */
export type PhotoFace = { subject: number; animal: boolean; name: string; box: Box }

/** GET /api/media/<id>/text: a word read in a photo, and what follows it, a space or a new line. */
export type Word = {
  text: string
  after: string
  /** Clockwise from the top left as it is read, from 0 to 1 of the upright photo: a word may be tilted. */
  corners: [number, number][]
}

/** The words of [range], both ends included, or all of them. */
export const textOf = (words: Word[], range?: [number, number] | null) =>
  (range ? words.slice(range[0], range[1] + 1) : words).map((w) => w.text + w.after).join('').trim()

/** The word nearest to a point of the photo, drawn [w] by [h] pixels, and how far it is: 0 is inside. Same rule in Words.kt. */
export function nearestWord(words: Word[], x: number, y: number, w: number, h: number): { word: number; far: number } {
  let best = { word: 0, far: Infinity }
  words.forEach(({ corners }, word) => {
    const [a, b, , d] = corners.map(([cx, cy]) => [cx * w, cy * h])
    const beyond = (to: number[]) => {
      const side = [to[0] - a[0], to[1] - a[1]]
      const length = Math.hypot(side[0], side[1]) || 1e-3
      return Math.max(0, Math.abs(((x - a[0]) * side[0] + (y - a[1]) * side[1]) / length - length / 2) - length / 2)
    }
    const far = Math.hypot(beyond(b), beyond(d))
    if (far < best.far) best = { word, far }
  })
  return best
}

/** Days in the trash before the server deletes the file, like Android's own trash. */
export const TRASH_DAYS = 30

/** Screenshots by the name that phones and computers give them, or by their folder. Same rule in Media.kt. */
export const looksLikeScreenshot = (name: string, album: string) =>
  /^(screen[ _-]?shot|schermata|cattura)/i.test(name) || /^(screen[ _-]?shots?|schermate|catture di schermo)$/i.test(album)

// --- similar photos (Cleanup.kt) -----------------------------------------------------------------

/** Different bits, out of 128: the same scene shot again, and a copy of the same photo. Two unrelated photos have 45 or more. */
const SCENE = 26, COPY = 7
/** Shots of the same scene are close in time. */
const PAUSE = 10 * 60_000

type Seen = { item: Item; bits: number[]; color: number[] }

function pop(n: number): number {
  n -= (n >>> 1) & 0x55555555
  n = (n & 0x33333333) + ((n >>> 2) & 0x33333333)
  return Math.imul((n + (n >>> 4)) & 0x0f0f0f0f, 0x01010101) >>> 24
}
const distance = (a: Seen, b: Seen) => a.bits.reduce((sum, n, i) => sum + pop(n ^ b.bits[i]), 0)
/** A copy may be smaller or compressed again, but it has the same shape and the same colors. */
const copies = (a: Seen, b: Seen) => distance(a, b) <= COPY && a.color.every((n, i) => Math.abs(n - b.color[i]) <= 12) &&
  Math.abs(shape(a.item) - shape(b.item)) < 0.03
/** The same for a photo and for its rotated copy: a phone may not know which side is up. */
const shape = (i: Item) => Math.log(Math.max(i.width, i.height) / Math.min(i.width, i.height))

/**
 * The photos that are almost the same, together: the best one first, then the others by date. The favorites come before
 * any other, then the sharpest. A group is compared with its first shot only, or a slow turn of the camera would chain
 * together two views that have nothing in common.
 */
export function similar(items: Item[]): Item[][] {
  const photos = items.filter((i) => i.look && !i.video && !i.trashedAt && i.width && i.height).sort((a, b) => a.date - b.date || a.id - b.id)
    .map((item): Seen => ({ item, bits: [0, 8, 16, 24].map((at) => parseInt(item.look.slice(at, at + 8), 16) | 0), color: [32, 34, 36].map((at) => parseInt(item.look.slice(at, at + 2), 16)) }))
  const groups: Seen[][] = []
  let open: Seen[][] = []
  for (const photo of photos) {
    open = open.filter((g) => photo.item.date - g.at(-1)!.item.date <= PAUSE)
    const near = open.map((g) => ({ g, d: distance(g[0], photo) })).filter((x) => x.d <= SCENE).sort((a, b) => a.d - b.d)[0]
    if (near) near.g.push(photo)
    else {
      const g = [photo]
      open.push(g)
      groups.push(g)
    }
  }
  // Copies can have any date. With 7 different bits at most, at least one of the 8 pieces of 16 bits is the same.
  const buckets = new Map<number, Seen[][]>()
  const merged = new Set<Seen[]>()
  for (const group of groups) {
    const keys = group[0].bits.flatMap((n, i) => [n >>> 16, n & 0xffff].map((v, k) => (i * 2 + k) * 65536 + v)).filter((k) => k % 65536 !== 0 && k % 65536 !== 65535)
    const twin = keys.flatMap((k) => buckets.get(k) ?? []).find((g) => copies(g[0], group[0]))
    if (twin) {
      twin.push(...group)
      merged.add(group)
      continue
    }
    for (const k of keys) {
      const bucket = buckets.get(k)
      if (bucket) bucket.push(group)
      else buckets.set(k, [group])
    }
  }
  const best = (a: Item, b: Item) => Number(b.favorite) - Number(a.favorite) || b.quality - a.quality || b.size - a.size || a.id - b.id
  return groups.filter((g) => g.length > 1 && !merged.has(g)).map((g) => {
    const list = g.map((s) => s.item)
    const first = [...list].sort(best)[0]
    return [first, ...list.filter((i) => i !== first).sort((a, b) => a.date - b.date || a.id - b.id)]
  }).sort((a, b) => b[0].date - a[0].date)
}

// --- texts (MediaStoreRepo in Media.kt) --------------------------------------------------------

const capital = (s: string) => s.charAt(0).toUpperCase() + s.slice(1)
const midnight = (t: number) => new Date(t).setHours(0, 0, 0, 0)

/** Same day, same key. */
export const dayKey = midnight

const weekday = new Intl.DateTimeFormat('it-IT', { weekday: 'long', day: 'numeric', month: 'long' })
const full = new Intl.DateTimeFormat('it-IT', { day: 'numeric', month: 'long', year: 'numeric' })
const month = new Intl.DateTimeFormat('it-IT', { month: 'long', year: 'numeric' })

export function dayLabel(date: number, withYear = false, now = Date.now()): string {
  if (!withYear) {
    // Rounded: with daylight saving a day lasts 23 or 25 hours.
    const diff = Math.round((midnight(now) - midnight(date)) / 86_400_000)
    if (diff === 0) return 'Oggi'
    if (diff === 1) return 'Ieri'
    if (new Date(date).getFullYear() === new Date(now).getFullYear()) return capital(weekday.format(date))
  }
  return full.format(date)
}

export const monthLabel = (date: number) => capital(month.format(date))

/** Days left in the trash, rounded up. */
export const daysLeft = (trashedAt: number, now = Date.now()) =>
  Math.max(0, Math.ceil((trashedAt + TRASH_DAYS * 86_400_000 - now) / 86_400_000))

export function duration(ms: number): string {
  const s = Math.floor(ms / 1000)
  const two = (n: number) => String(n).padStart(2, '0')
  return s >= 3600 ? `${Math.floor(s / 3600)}:${two(Math.floor(s / 60) % 60)}:${two(s % 60)}` : `${Math.floor(s / 60)}:${two(s % 60)}`
}

export function bytes(n: number): string {
  const one = (v: number) => v.toFixed(1).replace('.', ',')
  if (n >= 2 ** 40) return `${one(n / 2 ** 40)} TB`
  if (n >= 2 ** 30) return `${one(n / 2 ** 30)} GB`
  if (n >= 2 ** 20) return `${one(n / 2 ** 20)} MB`
  return `${Math.floor(n / 1024)} KB`
}

export const count = (n: number, one: string, many: string) => `${n.toLocaleString('it-IT')} ${n === 1 ? one : many}`
