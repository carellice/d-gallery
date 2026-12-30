import { useSyncExternalStore } from 'react'
import { api, ApiError } from './api.ts'
import { monthLabel, dayKey, dayLabel, similar, type Faces, type Item, type PhotoFace, type State } from '../../../shared/media.ts'

// The Hub of the Android app (Hub.kt): the library, what is open on screen, the actions.
// The library comes from the server (GET /api/state, then only the changes) and a copy stays in the
// browser, so the app opens at once.

/** [from] is the page to go back to, when it is not the Album page. */
export type Route = { tab: number; folder: string | null; from?: string | null }
/** Pages of the Album tab that are not a folder: the slash keeps them apart from a folder with the same name. */
export const TRASH = '/cestino', SCREENSHOTS = '/screenshot', PLACES = '/luoghi', PEOPLE = '/persone', CLEANUP = '/pulizia', VAULT = '/protetta'
/** One place, one person: the name or the id follows. */
const PLACE = `${PLACES}/`, PERSON = '/persona/'
export const NO_ALBUM = 'Senza album'
export type Album = { name: string; items: Item[] }
/** A person or an animal, recognized by a phone (the server keeps the groups). [cover] is the photo that shows them best. */
export type Person = Album & { id: number; animal: boolean; cover: number }

type Store = {
  /** undefined while checking, null when nobody is logged in. */
  session: { username: string } | null | undefined
  invite: boolean
  version: string
  /** Newest first, without what is in the trash. */
  library: Item[]
  /** The gallery: the library without the screenshots, which have a page of their own. */
  all: Item[]
  screenshots: Item[]
  trash: Item[]
  albums: Album[]
  places: Album[]
  people: Person[]
  /** The account has a protected section; what is in it, only while it is open (vault.ts). */
  protection: boolean
  vault: Item[] | null
  vaultOptions: boolean
  /** Photos waiting for the PIN to go in there. */
  protecting: Item[] | null
  loaded: boolean
  offline: boolean
  scanning: boolean
  folder: string
  free: number
  route: Route
  filter: number
  query: string
  searching: boolean
  columns: number
  selection: ReadonlySet<number>
  viewer: { items: Item[]; index: number } | null
  /** The viewer is going back into its tile. */
  closing: boolean
  slides: { name: string; items: Item[] } | null
  options: boolean
  confirm: { title: string; text: string; button: string; run: () => void } | null
  /** Who is being given a name. */
  naming: Person | null
  /** The face of a photo that may be somebody else's, and all the ones found there. */
  assigning: { item: Item; face: PhotoFace; faces: PhotoFace[] } | null
  intro: boolean
  /** Files being sent: how many are done, how many in all, and the part of the bytes sent. */
  uploading: { done: number; total: number; part: number } | null
  toast: string | null
  /** Version of a new web app waiting in the service worker. */
  update: string | null
}

const KEY = 'dgallery.'
export function read(key: string): string | null {
  try { return localStorage.getItem(KEY + key) } catch { return null }
}
export function write(key: string, value: string) {
  try { localStorage.setItem(KEY + key, value) } catch { /* private mode */ }
}

let store: Store = {
  session: undefined, invite: false, version: '', library: [], all: [], screenshots: [], trash: [], albums: [], places: [], people: [], protection: false, vault: null, vaultOptions: false, protecting: null, loaded: false, offline: false, scanning: false,
  folder: '', free: 0, route: { tab: 0, folder: null }, filter: 0, query: '', searching: false,
  columns: Math.min(6, Math.max(2, Number(read('columns') ?? 3) || 3)), selection: new Set(), viewer: null, closing: false, slides: null,
  options: false, confirm: null, naming: null, assigning: null, intro: read('introSeen') == null, uploading: null, toast: null, update: null,
}
const listeners = new Set<() => void>()

export function set(patch: Partial<Store>) {
  store = { ...store, ...patch }
  listeners.forEach((l) => l())
}

export const getStore = () => store
export function useStore<T>(selector: (s: Store) => T): T {
  return useSyncExternalStore((l) => { listeners.add(l); return () => listeners.delete(l) }, () => selector(store))
}
export const toast = (text: string) => set({ toast: text })

// --- library -------------------------------------------------------------------------------------

let items = new Map<number, Item>()
let revision = ''

export const albumOf = (i: Item) => i.album || NO_ALBUM

/** Camera first, then the fullest (MediaStoreRepo.albums). */
export function albumsOf(all: Item[]): Album[] {
  const groups = new Map<string, Item[]>()
  for (const i of all) {
    const name = albumOf(i)
    const group = groups.get(name)
    if (group) group.push(i)
    else groups.set(name, [i])
  }
  const camera = (a: Album) => (a.name.toLowerCase() === 'camera' ? 1 : 0)
  return [...groups].map(([name, items]) => ({ name, items })).sort((a, b) => camera(b) - camera(a) || b.items.length - a.items.length)
}

/** What a page shows. Always the same array until the library changes. */
export function itemsOf(s: Store, { tab, folder }: Route): Item[] {
  if (folder === TRASH) return s.trash
  if (folder === SCREENSHOTS) return s.screenshots
  if (folder === VAULT) return s.vault ?? NOTHING
  if (folder?.startsWith(PLACE)) return s.places.find((a) => a.name === folder.slice(PLACE.length))?.items ?? NOTHING
  if (folder?.startsWith(PERSON)) return personOf(s, folder)?.items ?? NOTHING
  if (folder != null) return s.albums.find((a) => a.name === folder)?.items ?? NOTHING
  return tab === 2 ? s.library : s.all
}
const NOTHING: Item[] = []

export const personOf = (s: Store, folder: string | null) => (folder?.startsWith(PERSON) ? s.people.find((p) => p.id === Number(folder.slice(PERSON.length))) : undefined)
export const placeFolder = (name: string) => PLACE + name
export const personFolder = (id: number) => PERSON + id

export function titleOf(s: Store, folder: string): string {
  if (folder.startsWith(PLACE)) return folder.slice(PLACE.length)
  if (folder.startsWith(PERSON)) return personOf(s, folder)?.name || 'Senza nome'
  return { [TRASH]: 'Cestino', [SCREENSHOTS]: 'Screenshot', [PLACES]: 'Luoghi', [PEOPLE]: 'Persone e animali', [CLEANUP]: 'Pulizia', [VAULT]: 'Protetta' }[folder] ?? folder
}

/** The places, the fullest first. */
function placesOf(all: Item[]): Album[] {
  const groups = new Map<string, Item[]>()
  for (const i of all) {
    if (!i.place) continue
    const group = groups.get(i.place)
    if (group) group.push(i)
    else groups.set(i.place, [i])
  }
  return [...groups].map(([name, items]) => ({ name, items })).sort((a, b) => b.items.length - a.items.length || a.name.localeCompare(b.name))
}

/** The groups of similar photos that the user wants to keep as they are, by id. */
const keptKey = () => `kept.${store.session?.username.toLowerCase()}`
let clean: { all: Item[]; user: string; groups: Item[][] } = { all: NOTHING, user: '', groups: [] }

/** Photos almost the same, the best one first (shared/media.ts). Worked out again only when the library changes. */
export function similarOf(s: Store): Item[][] {
  const user = s.session?.username ?? ''
  if (clean.all !== s.all || clean.user !== user) {
    const kept = (JSON.parse(read(keptKey()) ?? '[]') as number[][]).map((ids) => new Set(ids))
    clean = { all: s.all, user, groups: similar(s.all).filter((g) => !kept.some((ids) => g.every((i) => ids.has(i.id)))) }
  }
  return clean.groups
}

/** This group doesn't come back, unless another similar photo arrives. */
export function keepAll(group: Item[]) {
  write(keptKey(), JSON.stringify([...JSON.parse(read(keptKey()) ?? '[]') as number[][], group.map((i) => i.id)]))
  clean = { ...clean, groups: clean.groups.filter((g) => g !== group) }
  set({})
}

let subjects: Faces['subjects'] = []
let facesRevision = ''

/** Who has a name first, then who appears more. */
function peopleOf(): Person[] {
  return subjects.map((p) => ({ ...p, items: p.items.map((id) => items.get(id)).filter((i): i is Item => i != null && !i.trashedAt) }))
    .filter((p) => p.items.length >= (p.name ? 1 : 2))
    .sort((a, b) => Number(!a.name) - Number(!b.name) || b.items.length - a.items.length)
}

function rebuild(extra: Partial<Store> = {}) {
  const sorted = [...items.values()].sort((a, b) => b.date - a.date || b.id - a.id)
  const library = sorted.filter((i) => !i.trashedAt)
  const all = library.filter((i) => !i.screenshot)
  const trash = sorted.filter((i) => i.trashedAt).sort((a, b) => b.trashedAt - a.trashedAt)
  const { viewer, selection } = store
  // The open viewer keeps its list: what left the library leaves it too, the rest is the fresh copy.
  const wasTrash = viewer?.items[0]?.trashedAt
  const inVault = viewer != null && viewer.items[0]?.id < 0 // it has its own: vault.ts
  const left = inVault ? viewer.items : viewer?.items.map((i) => items.get(i.id)).filter((i): i is Item => i != null && Boolean(i.trashedAt) === Boolean(wasTrash))
  const same = left?.findIndex((i) => i.id === viewer!.items[viewer!.index].id) ?? -1
  set({
    library, all, screenshots: library.filter((i) => i.screenshot), trash, albums: albumsOf(all), places: placesOf(all), people: peopleOf(), loaded: true,
    viewer: viewer && left?.length ? { items: left, index: same >= 0 ? same : Math.min(viewer.index, left.length - 1) } : null,
    selection: selection.size ? new Set([...selection].filter((id) => id < 0 || items.has(id))) : selection,
    ...extra,
  })
}

const CACHE = 'library' // not "dgallery-": the service worker clears those at every update
const cachePath = () => `/library/${encodeURIComponent(store.session?.username.toLowerCase() ?? '')}`

/** The copy of the last time. Only over HTTPS: without it the browser has no Cache, and the server answers anyway. */
export async function loadCache() {
  try {
    const saved = await (await caches.open(CACHE)).match(cachePath())
    if (!saved || store.loaded) return
    const state = await saved.json() as { revision: string; items: Item[] }
    if (store.loaded) return
    revision = state.revision
    items = new Map(state.items.map((i) => [i.id, i]))
    rebuild()
  } catch { /* no copy */ }
}

async function saveCache() {
  try {
    await (await caches.open(CACHE)).put(cachePath(), new Response(JSON.stringify({ revision, items: [...items.values()] })))
  } catch { /* no Cache or no space */ }
}

let refreshing: Promise<void> | null = null
let again = false

/** Asks the server what changed. A call while another is running makes it run once more. */
export function refresh(): Promise<void> {
  if (refreshing) {
    again = true
    return refreshing
  }
  refreshing = (async () => {
    do {
      again = false
      try {
        const state = await api<State>(`/api/state${revision ? `?since=${revision}` : ''}`)
        const base = { offline: false, scanning: state.scanning, folder: state.folder, free: state.free, protection: state.vault }
        const changed = state.reset || state.items.length > 0 || state.gone.length > 0
        const before = items
        items = new Map(state.reset ? [] : before)
        for (const i of state.items) items.set(i.id, i)
        for (const id of state.gone) items.delete(id)
        void evict([...before.values()].filter((i) => !items.has(i.id)))
        revision = state.revision
        if (changed || !store.loaded) {
          rebuild(base)
          void saveCache()
        } else set(base)
        if (state.faces !== facesRevision) {
          const found = await api<Faces>('/api/faces')
          subjects = found.subjects
          facesRevision = found.revision
          set({ people: peopleOf() })
        }
      } catch (e) {
        if (e instanceof ApiError && e.status !== 401) set({ offline: true })
      }
    } while (again)
  })().finally(() => { refreshing = null })
  return refreshing
}

/** Photos no longer in the library, deleted or protected: the browser had their pictures, and would show them without asking. */
async function evict(gone: Item[]) {
  for (const i of gone) for (const url of [thumbUrl(i), previewUrl(i), previewUrl(i, true), fileUrl(i)]) {
    const kept = await fetch(url, { cache: 'only-if-cached', mode: 'same-origin' }).catch(() => null)
    // The server has nothing there any more: its answer takes the place of the picture. A video is kept in pieces, and doesn't tell.
    if (kept?.ok || (i.video && url === fileUrl(i))) await fetch(url, { cache: 'reload' }).catch(() => null)
  }
}

/** Logged in, or out: nothing of the previous account stays in memory. */
export function setSession(username: string | null) {
  items = new Map()
  subjects = []
  revision = facesRevision = ''
  if (username) write('user', username)
  set({ session: username ? { username } : null, library: [], all: [], screenshots: [], trash: [], albums: [], places: [], people: [], protection: false, vault: null, vaultOptions: false, protecting: null, naming: null, assigning: null, loaded: false, viewer: null, closing: false, slides: null, options: false, selection: new Set(), route: { tab: 0, folder: null }, searching: false, query: '', filter: 0 })
}

/** The browser keeps no copy of the library after the user logs out. */
export async function forgetCache() {
  try { await caches.delete(CACHE) } catch { /* plain HTTP */ }
}

// --- navigation ------------------------------------------------------------------------------------

export function navigate(route: Route) {
  set({ route, selection: new Set(), query: '', searching: false, filter: 0 })
}

export const canGoBack = (s: Store) =>
  s.confirm != null || s.naming != null || s.assigning != null || s.protecting != null || s.vaultOptions || s.options || s.slides != null || (s.viewer != null && !s.closing) || s.selection.size > 0 || s.searching || s.route.folder != null || s.route.tab !== 0

export function back() {
  const s = store
  if (s.confirm) set({ confirm: null })
  else if (s.naming) set({ naming: null })
  else if (s.assigning) set({ assigning: null })
  else if (s.protecting) set({ protecting: null })
  else if (s.vaultOptions) set({ vaultOptions: false })
  else if (s.options) set({ options: false })
  else if (s.slides) {
    // The player closes its own panels first (galleryBack in slides/js/ui.js).
    const player = document.querySelector<HTMLIFrameElement>('iframe.slides')?.contentWindow as { galleryBack?: () => void } | null | undefined
    if (player?.galleryBack) player.galleryBack()
    else set({ slides: null })
  }
  else if (s.viewer) set({ closing: true })
  else if (s.selection.size) set({ selection: new Set() })
  else if (s.searching) set({ searching: false, query: '' })
  else if (s.route.folder != null) navigate({ tab: 1, folder: s.route.folder.startsWith(PLACE) ? PLACES : s.route.from ?? null })
  else navigate({ tab: 0, folder: null })
}

/**
 * The back gesture of the browser does what BackHandler does on Android. One extra entry in the history
 * exists as long as there is something to go back from; it leaves when the user closes it from the screen.
 */
export function watchHistory() {
  let armed = false
  let leaving = false
  const sync = () => {
    const can = canGoBack(store)
    if (can && !armed) {
      history.pushState({ dgallery: 1 }, '')
      armed = true
    } else if (!can && armed && !leaving) {
      leaving = true
      history.back()
    }
  }
  const onPop = () => {
    armed = false
    if (leaving) leaving = false
    else if (canGoBack(store)) back()
    sync()
  }
  listeners.add(sync)
  addEventListener('popstate', onPop)
  return () => {
    listeners.delete(sync)
    removeEventListener('popstate', onPop)
  }
}

// --- actions ---------------------------------------------------------------------------------------

export function setColumns(columns: number) {
  write('columns', String(columns))
  set({ columns })
}

export function finishIntro() {
  write('introSeen', '1')
  set({ intro: false })
}

export function toggleSelect(id: number) {
  const selection = new Set(store.selection)
  if (!selection.delete(id)) selection.add(id)
  set({ selection })
}

export const selected = () => [...store.library, ...store.trash, ...store.vault ?? []].filter((i) => store.selection.has(i.id))

/** Shows the result at once, then the server confirms it or the library goes back to what the server has. */
async function change(path: string, list: Item[], patch: (i: Item) => Item | null, done: string, body: object = {}) {
  if (!list.length) return
  for (const i of list) {
    const next = patch(items.get(i.id) ?? i)
    if (next) items.set(i.id, next)
    else items.delete(i.id)
  }
  rebuild()
  try {
    await api(path, { method: 'POST', json: { ids: list.map((i) => i.id), ...body } })
    toast(done)
  } catch (e) {
    revision = ''
    toast((e as Error).message)
  }
  void refresh()
}

export function favorite(list: Item[]) {
  const on = !list.every((i) => i.favorite)
  void change('/api/favorite', list, (i) => ({ ...i, favorite: on }), on ? 'Aggiunto ai preferiti' : 'Tolto dai preferiti', { on })
}

export function trash(list: Item[]) {
  set({ selection: new Set() })
  void change('/api/trash', list, (i) => ({ ...i, trashedAt: Date.now() }), 'Spostato nel cestino')
}

export function restore(list: Item[]) {
  set({ selection: new Set() })
  void change('/api/restore', list, (i) => ({ ...i, trashedAt: 0 }), 'Ripristinato')
}

export function erase(list: Item[]) {
  set({ confirm: {
    title: 'Eliminare definitivamente?', button: 'Elimina',
    text: `Elementi selezionati: ${list.length}. I file spariscono dal server: questa operazione è irreversibile.`,
    run: () => {
      set({ selection: new Set() })
      void change('/api/erase', list, () => null, 'Eliminato definitivamente')
    },
  } })
}

/** Two groups with the same name become one: the page that was open follows it. */
export async function rename(person: Person, name: string) {
  set({ naming: null })
  try {
    const { id } = await api<{ id: number }>(`/api/faces/${person.id}/name`, { method: 'POST', json: { name } })
    await refresh()
    if (id === person.id) return
    toast(`Unito a ${name.trim()}`)
    if (store.route.folder === personFolder(person.id)) navigate({ ...store.route, folder: personFolder(id) })
  } catch (e) { toast((e as Error).message) }
}

/** The open face is [to], or whoever has this [name], or, without either, someone still unknown. */
export async function assign(to: number | null, name = '') {
  const { item, face } = store.assigning!
  set({ assigning: null })
  try {
    const { id } = await api<{ id: number }>(`/api/media/${item.id}/faces`, { method: 'POST', json: { from: face.subject, ...(to == null ? { name } : { to }) } })
    await refresh()
    const now = store.people.find((p) => p.id === id)?.name
    toast(now ? `Ora è ${now}` : 'Volto spostato')
    // It was the last photo of the page open behind the viewer.
    if (store.route.folder?.startsWith(PERSON) && !personOf(store, store.route.folder)) navigate({ tab: 1, folder: store.route.from ?? null })
  } catch (e) { toast((e as Error).message) }
}

export function forgetFaces() {
  set({ confirm: {
    title: 'Cancellare volti e nomi?', button: 'Cancella',
    text: 'I gruppi e i nomi spariscono dal server e da tutti i dispositivi. Le foto restano dove sono. I telefoni con il riconoscimento acceso ricominceranno da capo.',
    run: () => { void api('/api/faces/clear', { method: 'POST' }).then(refresh).then(() => toast('Volti e nomi cancellati'), (e: Error) => toast(e.message)) },
  } })
}

// --- timeline (Grid.kt timeline) ---------------------------------------------------------------------

export type Section = { label: string; start: number; count: number }
export type Page = { list: Item[]; sections: Section[] }

/** The copy of the library in the browser may be older than these fields. */
const contains = (s: string | undefined, query: string) => (s ?? '').toLowerCase().includes(query.trim().toLowerCase())

/** Where the gallery searches: a screenshot stays in its own page, unless what is looked for is written in it. */
export const searchable = (library: Item[], query: string) => library.filter((i) => !i.screenshot || contains(i.text, query))

export function timeline(source: Item[], favorites: boolean, query: string, kind: number): Page {
  const q = query.trim()
  const has = (s: string | undefined) => contains(s, q)
  const list: Item[] = []
  const sections: Section[] = []
  let day = NaN
  let label = ''
  let month = ''
  let start = 0
  const close = () => { if (start < list.length) sections.push({ label, start, count: list.length - start }) }
  for (const i of source) {
    if ((favorites && !i.favorite) || (kind === 1 && i.video) || (kind === 2 && !i.video)) continue
    const key = dayKey(i.date)
    if (key !== day) {
      close()
      start = list.length
      day = key
      label = dayLabel(i.date)
      if (q) month = monthLabel(i.date)
    }
    if (!q || has(i.name) || has(albumOf(i)) || has(i.place) || has(month) || has(label) || has(i.text)) list.push(i)
  }
  close()
  return { list, sections }
}

// --- addresses ---------------------------------------------------------------------------------------

const v = (i: Item) => i.hash.slice(0, 12)
/** The ids of the protected section are negative. */
const addressOf = (i: Item) => (i.id < 0 ? `/api/vault/${-i.id}` : `/api/media/${i.id}`)
export const thumbUrl = (i: Item) => `${addressOf(i)}/thumb?v=${v(i)}`
export const portraitUrl = (p: Person) => `/api/faces/${p.id}/cover/${p.cover}`
export const fileUrl = (i: Item) => `${addressOf(i)}/file?v=${v(i)}`
/** Screen sized. An animated GIF only moves in the original. */
export const previewUrl = (i: Item, large = false) => (i.mime === 'image/gif' ? fileUrl(i) : `${addressOf(i)}/preview?v=${v(i)}${large ? '&large=1' : ''}`)

export function download(list: Item[]) {
  list.forEach((i, n) => setTimeout(() => {
    const a = document.createElement('a')
    a.href = `${addressOf(i)}/file?download&v=${v(i)}`
    a.download = i.name
    a.click()
  }, n * 400)) // one at a time, or the browser keeps only the last
}

export async function copy(text: string) {
  try {
    if (navigator.clipboard) await navigator.clipboard.writeText(text)
    else {
      // Without HTTPS the browser only has the old way.
      const area = document.createElement('textarea')
      area.value = text
      area.style.cssText = 'position: fixed; opacity: 0; user-select: text; -webkit-user-select: text'
      document.body.append(area)
      area.select()
      const done = document.execCommand('copy')
      area.remove()
      if (!done) throw new Error()
    }
    toast('Testo copiato')
  } catch { toast('Copia non riuscita') }
}

let ready: { key: string; files: File[] } | null = null

/** The system share sheet with the original files; where it doesn't exist, a download. */
export async function share(list: Item[]) {
  if (!navigator.canShare?.({ files: [new File([''], 'a.jpg', { type: 'image/jpeg' })] })) return download(list)
  const key = list.map((i) => i.id).join()
  try {
    if (ready?.key !== key) {
      toast('Preparo i file…')
      const files = []
      for (const i of list) {
        const r = await fetch(fileUrl(i))
        if (!r.ok) throw new Error()
        files.push(new File([await r.blob()], i.name, { type: i.mime }))
      }
      ready = { key, files }
    }
    await navigator.share({ files: ready.files })
    ready = null
  } catch (e) {
    // The browser opens the sheet only right after a tap: large files take longer than that to arrive.
    if ((e as Error).name === 'NotAllowedError') toast('File pronti: tocca di nuovo Condividi')
    else if ((e as Error).name !== 'AbortError') toast('Condivisione non riuscita')
  }
}
