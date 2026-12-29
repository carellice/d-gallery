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

/** Days in the trash before the server deletes the file, like Android's own trash. */
export const TRASH_DAYS = 30

/** Screenshots by the name that phones and computers give them, or by their folder. Same rule in Media.kt. */
export const looksLikeScreenshot = (name: string, album: string) =>
  /^(screen[ _-]?shot|schermata|cattura)/i.test(name) || /^(screen[ _-]?shots?|schermate|catture di schermo)$/i.test(album)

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
