import { api, ApiError } from './api.ts'
import { getStore, read, refresh, set, toast, VAULT, write } from './store.ts'
import type { Item } from '../../../shared/media.ts'

// The protected section (server/src/vault.ts). It is open only while its page is on screen: the server holds the
// key, this page only shows what it answers, and nothing of it stays in the browser.

const IDLE = 5 * 60_000

/** Uploads and moves under way: the section closes for real when they end, or they would stop half way. */
let jobs = 0
let late = false
let used = Date.now()

const show = (items: Item[] | null) => {
  const { viewer, selection } = getStore()
  const open = viewer?.items[viewer.index]
  // An open photo follows its section: closed with it, or on to the next one.
  const left = open && open.id < 0 ? (items ?? []).filter((i) => viewer!.items.some((v) => v.id === i.id)) : null
  const at = left?.findIndex((i) => i.id === open!.id) ?? -1
  set({
    ...(!items && { vaultOptions: false }),
    vault: items && [...items].sort((a, b) => b.date - a.date || a.id - b.id),
    selection: new Set([...selection].filter((id) => id > 0 || items?.some((i) => i.id === id))),
    ...(left && { viewer: left.length ? { items: left, index: at >= 0 ? at : Math.min(viewer!.index, left.length - 1) } : null, closing: false }),
  })
}

async function load() {
  show((await api<{ items: Item[] }>('/api/vault/items')).items)
  used = Date.now()
}

/** Off the screen at once, then closed on the server too. */
export async function lock() {
  if (getStore().vault) show(null)
  late = jobs > 0
  if (!late) await fetch('/api/vault/lock', { method: 'POST', keepalive: true }).catch(() => { /* it closes by itself after 5 minutes */ })
}

export async function working<T>(work: () => Promise<T>): Promise<T> {
  jobs++
  try {
    return await work()
  } finally {
    jobs--
    if (!jobs && late) await lock()
    else if (getStore().vault) await load().catch(() => null)
  }
}

export type Key = { pin: string } | { device: string; secret: string }

/** Opens the section on its page; without [stay] only for a job, like protecting photos from the gallery. */
export async function open(key: Key, stay = true) {
  await api('/api/vault/open', { method: 'POST', json: key })
  late = false
  if (stay) await load()
}

export async function setUp(pin: string) {
  await api('/api/vault/setup', { method: 'POST', json: { pin } })
  late = false
  set({ protection: true })
  await load()
}

export const changePin = (current: string, pin: string) => api('/api/vault/pin', { method: 'POST', json: { current, pin } })

export async function destroy(password: string) {
  await api('/api/vault/destroy', { method: 'POST', json: { password } })
  forgetDevice()
  show(null)
  set({ protection: false })
  await refresh()
}

/** Moves photos of the library in there: a few at a time, to show how far it is. */
export const protect = (list: Item[], progress: (done: number) => void) => working(async () => {
  try {
    for (let n = 0; n < list.length; n += 4) {
      progress(n)
      await api('/api/vault/add', { method: 'POST', json: { ids: list.slice(n, n + 4).map((i) => i.id) } })
    }
  } finally {
    await refresh()
  }
})

const move = (path: string, list: Item[], done: string) => {
  set({ selection: new Set() })
  void working(() => api(path, { method: 'POST', json: { ids: list.map((i) => i.id) } })).then(() => { toast(done); void refresh() }, (e: Error) => toast(e.message))
}
export const unprotect = (list: Item[]) => move('/api/vault/restore', list, 'Di nuovo in galleria')
export const eraseProtected = (list: Item[]) => set({ confirm: {
  title: 'Eliminare definitivamente?', button: 'Elimina',
  text: `Elementi selezionati: ${list.length}. Da qui non passano dal cestino: questa operazione è irreversibile.`,
  run: () => move('/api/vault/erase', list, 'Eliminato definitivamente'),
} })

// --- closing by itself ------------------------------------------------------------------------------

let picking = false
/** The window to choose the files covers the page: that is not leaving it. */
export const pickingFiles = (on: boolean) => { picking = on }

/** While the page of the section is open: it closes when the user leaves, hides the browser or goes away from the desk. */
export function guard(): () => void {
  const touch = () => { used = Date.now() }
  const hide = () => {
    if (document.hidden) return void (!picking && lock())
    if (Date.now() - used > IDLE) void lock()
    setTimeout(() => { picking = false }, 1500) // an old browser doesn't tell when the window is closed without choosing
  }
  const events = ['pointerdown', 'pointermove', 'keydown', 'wheel'] as const
  for (const e of events) addEventListener(e, touch, { passive: true })
  document.addEventListener('visibilitychange', hide)
  const leave = () => void lock()
  addEventListener('pagehide', leave)
  const timer = setInterval(() => {
    if (!getStore().vault || jobs) return
    if ([...document.querySelectorAll('video')].some((v) => !v.paused)) touch()
    if (Date.now() - used > IDLE) return void lock()
    // Asking keeps it open on the server too, and shows what another device has put there.
    const before = used
    load().then(() => { used = before }, (e: Error) => { if (e instanceof ApiError && e.status === 423) show(null) })
  }, 60_000)
  return () => {
    for (const e of events) removeEventListener(e, touch)
    document.removeEventListener('visibilitychange', hide)
    removeEventListener('pagehide', leave)
    clearInterval(timer)
    void lock()
  }
}

// --- fingerprint or face ------------------------------------------------------------------------------

// A passkey of this device gives the same secret every time, but only after the check of the finger or the face (the
// PRF extension of WebAuthn). The server opens the section with that secret and never keeps it.

type Saved = { device: string; credential: string; salt: string }
type Prf = { prf?: { enabled?: boolean; results?: { first?: BufferSource } } }
const place = () => `vault.${getStore().session?.username.toLowerCase()}`
const saved = (): Saved | null => JSON.parse(read(place()) ?? 'null') as Saved | null
export const forgetDevice = () => write(place(), 'null')

const random = (n: number) => crypto.getRandomValues(new Uint8Array(n))
const text = (b: BufferSource) => btoa(String.fromCharCode(...new Uint8Array(b instanceof ArrayBuffer ? b : b.buffer.slice(b.byteOffset, b.byteOffset + b.byteLength))))
const bytes = (s: string) => Uint8Array.from(atob(s), (c) => c.charCodeAt(0))

/** Only over HTTPS and with a name: browsers give no passkeys to an address made of numbers. */
export async function canUseBody(): Promise<boolean> {
  if (!isSecureContext || !('PublicKeyCredential' in window) || /^[\d.]+$|:/.test(location.hostname)) return false
  return PublicKeyCredential.isUserVerifyingPlatformAuthenticatorAvailable().catch(() => false)
}

/** Whether this browser can open the section without the PIN. A device removed elsewhere is forgotten here too. */
export async function hasBody(): Promise<boolean> {
  const mine = saved()
  if (!mine) return false
  const { devices } = await api<{ devices: string[] }>('/api/vault')
  if (devices.includes(mine.device)) return true
  forgetDevice()
  return false
}

async function ask({ credential, salt }: Omit<Saved, 'device'>): Promise<string> {
  const answer = await navigator.credentials.get({ publicKey: {
    challenge: random(32), userVerification: 'required', allowCredentials: [{ type: 'public-key', id: bytes(credential) }],
    extensions: { prf: { eval: { first: bytes(salt) } } } as AuthenticationExtensionsClientInputs,
  } }) as PublicKeyCredential
  const secret = (answer.getClientExtensionResults() as Prf).prf?.results?.first
  if (!secret) throw new Error('Questo browser non sa aprire la sezione con impronta o volto')
  return text(secret)
}

export async function addBody() {
  const salt = random(32)
  const name = `Sezione protetta di ${getStore().session?.username}`
  const made = await navigator.credentials.create({ publicKey: {
    challenge: random(32), rp: { name: 'D Gallery' }, user: { id: random(16), name, displayName: name },
    pubKeyCredParams: [{ type: 'public-key', alg: -7 }, { type: 'public-key', alg: -257 }],
    authenticatorSelection: { authenticatorAttachment: 'platform', userVerification: 'required', residentKey: 'discouraged' },
    extensions: { prf: { eval: { first: salt } } } as AuthenticationExtensionsClientInputs,
  } }) as PublicKeyCredential
  const { prf } = made.getClientExtensionResults() as Prf
  if (!prf?.enabled && !prf?.results) throw new Error('Questo browser non sa aprire la sezione con impronta o volto')
  const key = { credential: text(made.rawId), salt: text(salt) }
  const secret = prf.results?.first ? text(prf.results.first) : await ask(key)
  const { id } = await api<{ id: string }>('/api/vault/device', { method: 'POST', json: { name: navigator.userAgent.slice(0, 60), secret } })
  write(place(), JSON.stringify({ device: id, ...key } satisfies Saved))
}

export async function removeBody() {
  const mine = saved()
  forgetDevice()
  if (mine) await api('/api/vault/device/remove', { method: 'POST', json: { id: mine.device } })
}

export async function bodyKey(): Promise<Key> {
  const mine = saved()!
  return { device: mine.device, secret: await ask(mine) }
}

/** The page is there and the section is closed: what arrives must be refused, not sent to the gallery. */
export const closedHere = () => getStore().route.folder === VAULT && !getStore().vault
