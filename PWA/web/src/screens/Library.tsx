import { useEffect, useRef, useState } from 'react'
import { animate, AnimatePresence, motion, useMotionValue, useTransform } from 'framer-motion'
import { count } from '../../../shared/media.ts'
import { back, download, erase, favorite, CLEANUP, itemsOf, navigate, PEOPLE, personOf, PLACES, restore, SCREENSHOTS, selected, set, share, similarOf, thumbUrl, titleOf, toast, trash as toTrash, TRASH, useStore, VAULT, type Person, type Route } from '../lib/store.ts'
import { lock } from '../lib/vault.ts'
import { addDropped, pickFiles } from '../lib/upload.ts'
import { Action, Bouncy, danger, Field, gold, Headline, Icon, Logo, muted, ProgressLine, Shelf, Tool, type IconName } from '../components/ui.tsx'
import { ease, spring, tween } from '../components/motion.ts'
import { Cleanup } from './Cleanup.tsx'
import { Folders, People, Places } from './Folders.tsx'
import { Protected, ProtectedActions } from './Protected.tsx'
import { pageKey, Timeline } from './Timeline.tsx'

const sections: [string, IconName][] = [['Galleria', 'photo_library'], ['Album', 'collections_bookmark'], ['Preferiti', 'favorite']]

function useWide() {
  const query = '(min-width: 740px) and (min-height: 430px)'
  const [wide, setWide] = useState(() => matchMedia(query).matches)
  useEffect(() => {
    const m = matchMedia(query)
    const on = () => setWide(m.matches)
    m.addEventListener('change', on)
    return () => m.removeEventListener('change', on)
  }, [])
  return wide
}

/** Header, page, floating bar or side bar (Screens.kt Library). */
export function Library() {
  const wide = useWide()
  const route = useStore((s) => s.route)
  const loaded = useStore((s) => s.loaded)
  const offline = useStore((s) => s.offline)
  const uploading = useStore((s) => s.uploading)
  const selecting = useStore((s) => s.selection.size > 0)
  const last = useRef({ route, dir: 1 })
  if (last.current.route !== route) last.current = { route, dir: route.folder != null || route.tab > last.current.route.tab ? 1 : -1 }
  const { dir } = last.current
  const bottom = !wide || selecting ? 104 : 24
  const source = useStore((s) => itemsOf(s, route))
  const [over, setOver] = useState(false)
  return (
    <div className="fill row status-pad" style={{ alignItems: 'stretch' }}
      onDragOver={(e) => { if (e.dataTransfer.types.includes('Files')) { e.preventDefault(); setOver(true) } }}
      onDragLeave={(e) => { if (!e.currentTarget.contains(e.relatedTarget as Node | null)) setOver(false) }}
      onDrop={(e) => { e.preventDefault(); setOver(false); void addDropped(e.dataTransfer) }}>
      {wide && <Sidebar selecting={selecting} />}
      <main className="grow column" style={{ position: 'relative' }}>
        <Header />
        {(uploading || (offline && loaded)) && (
          <div style={{ padding: '0 20px 10px' }}>
            {uploading ? (
              <div className="card" style={{ padding: '12px 14px', borderRadius: 18 }}>
                <div className="t-label-l" style={{ paddingBottom: 10 }}>Carico {uploading.done + 1} di {uploading.total} · {Math.floor(uploading.part * 100)}%</div>
                <ProgressLine value={uploading.part} />
              </div>
            ) : <Shelf icon="dns" title="Server non raggiungibile" detail="Controlla la connessione (e Tailscale). Riprovo da solo." />}
          </div>
        )}
        <div className="grow" style={{ position: 'relative', overflow: 'clip' }}>
          <AnimatePresence initial={false} custom={dir}>
            <motion.div key={pageKey(route)} className="fill" custom={dir} initial="enter" animate="center" exit="exit"
              variants={{
                enter: (d: number) => ({ x: `${d * 8.3}%`, opacity: 0 }),
                center: { x: 0, opacity: 1, transition: { x: tween(460, ease.reveal), opacity: tween(300, undefined, 60) } },
                exit: (d: number) => ({ x: `${d * -8.3}%`, opacity: 0, pointerEvents: 'none' as const, transition: { x: tween(300), opacity: tween(160) } }),
              }}>
              {!loaded ? <Skeleton offline={offline} /> : route.tab === 1 && route.folder == null ? <Folders bottom={bottom} /> : route.folder === PLACES ? <Places bottom={bottom} /> : route.folder === PEOPLE ? <People bottom={bottom} /> : route.folder === CLEANUP ? <Cleanup bottom={bottom} /> : route.folder === VAULT ? <Protected bottom={bottom} /> : <Timeline route={route} source={source} bottom={bottom} />}
            </motion.div>
          </AnimatePresence>
        </div>
      </main>
      {(selecting || !wide) && <FloatingBar selecting={selecting} />}
      {over && <div className="fill center t-headline-s" style={{ zIndex: 15, pointerEvents: 'none', background: '#050505c7', border: '2px dashed var(--primary)', borderRadius: 28, margin: 14 }}>Rilascia per caricare</div>}
    </div>
  )
}

function Skeleton({ offline }: { offline: boolean }) {
  if (offline) {
    return <div style={{ padding: 20 }}><Shelf icon="dns" title="Server non raggiungibile" detail="Controlla la connessione (e Tailscale). Riprovo da solo." /></div>
  }
  return (
    <div className="column" style={{ padding: '0 14px', gap: 4 }} aria-label="Caricamento">
      <div className="shimmer" style={{ width: 150, height: 26, borderRadius: 10, margin: '14px 6px' }} />
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(3, 1fr)', gap: 4 }}>
        {Array.from({ length: 12 }, (_, i) => <div key={i} className="shimmer" style={{ aspectRatio: '1', borderRadius: 14 }} />)}
      </div>
    </div>
  )
}

function Header() {
  const route = useStore((s) => s.route)
  const source = useStore((s) => itemsOf(s, route))
  const albums = useStore((s) => s.albums)
  const loaded = useStore((s) => s.loaded)
  const searching = useStore((s) => s.searching)
  const query = useStore((s) => s.query)
  const selection = useStore((s) => s.selection)
  const inBin = route.folder === TRASH
  const items = route.tab === 2 ? source.filter((i) => i.favorite) : source
  const title = useStore((s) => (route.folder != null ? titleOf(s, route.folder) : sections[route.tab][0]))
  const person = useStore((s) => personOf(s, route.folder))
  const places = useStore((s) => s.places.length)
  const people = useStore((s) => s.people)
  const inPeople = route.folder === PEOPLE
  const inCleanup = route.folder === CLEANUP
  const inVault = route.folder === VAULT
  const closed = useStore((s) => inVault && s.vault == null)
  const similar = useStore((s) => (inCleanup ? similarOf(s).length : 0))
  /** A page of folders, not of photos. */
  const shelves = route.tab === 1 && (route.folder == null || route.folder === PLACES || inPeople || inCleanup)
  const detail = !loaded ? '' : closed ? 'Chiusa' : inCleanup ? count(similar, 'gruppo di foto simili', 'gruppi di foto simili') : route.folder === PLACES ? count(places, 'posto', 'posti') : inPeople ? peopleDetail(people) : route.tab === 1 && route.folder == null ? count(albums.length, 'cartella', 'cartelle') : count(items.length, 'elemento', 'elementi')
  return (
    <header className="row" style={{ minHeight: 84, padding: '0 14px 0 20px', flexShrink: 0 }}>
      {selection.size > 0 ? (
        <>
          <Tool icon="close" label="Annulla" onClick={() => set({ selection: new Set() })} />
          <div className="t-headline-s" style={{ paddingLeft: 12 }}>{count(selection.size, 'selezionato', 'selezionati')}</div>
        </>
      ) : searching ? (
        <>
          <Tool icon="arrow_back" label="Indietro" onClick={back} />
          <div className="grow" style={{ padding: '0 8px' }}>
            <Field value={query} onChange={(q) => set({ query: q })} icon="search" autoFocus placeholder={route.folder === PLACES ? 'Cerca luogo' : inPeople ? 'Cerca per nome' : shelves ? 'Cerca album' : 'Testo, album, luogo o mese'} />
          </div>
        </>
      ) : (
        <>
          {route.folder != null && <Tool icon="arrow_back" label="Album" onClick={back} />}
          <div className="grow" style={{ padding: `0 8px 0 ${route.folder != null ? 12 : 0}px` }}>
            {route.folder != null ? <h1 className="t-headline-m ellipsis" style={inPeople ? { fontSize: 'min(26px, 5.3vw)' } : undefined}>{title}</h1> : <Headline key={title} text={title} word={title} className="t-display-s" />}
            <div className="t-body-m ellipsis" style={{ paddingTop: 2 }}>{detail}</div>
          </div>
          {inBin && items.length > 0 && <Tool icon="delete_forever" label="Svuota cestino" color={danger} onClick={() => erase(items)} />}
          {person && <Tool icon="edit" label="Cambia nome" color={gold} onClick={() => set({ naming: person })} />}
          {!inBin && !shelves && !inVault && source.length > 0 && (
            <Tool icon="slideshow" label="Presentazione" color={gold} onClick={() => (items.length ? set({ slides: { name: title, items } }) : toast('Nessun elemento da mostrare'))} />
          )}
          {!inBin && !person && !inPeople && !inCleanup && !closed && <Tool icon="cloud_upload" label="Carica" onClick={pickFiles} />}
          {!inCleanup && !inVault && <Tool icon="search" label="Cerca" onClick={() => set({ searching: true })} />}
          {inVault && !closed && <Tool icon="lock" label="Chiudi a chiave" color={gold} onClick={() => void lock()} />}
          <Tool icon="tune" label="Opzioni" onClick={() => set(inVault && !closed ? { vaultOptions: true } : { options: true })} />
        </>
      )}
    </header>
  )
}

function peopleDetail(people: Person[]) {
  const animals = people.filter((p) => p.animal).length
  const persons = people.length - animals
  return [persons && count(persons, 'persona', 'persone'), animals && count(animals, 'animale', 'animali')].filter(Boolean).join(' · ') || 'Nessuno, per ora'
}

function Sidebar({ selecting }: { selecting: boolean }) {
  const route = useStore((s) => s.route)
  const albums = useStore((s) => s.albums)
  const places = useStore((s) => s.places.length > 0)
  const people = useStore((s) => s.people.length > 0)
  const protection = useStore((s) => s.protection)
  const entry = (key: string, active: boolean, to: Route, icon: React.ReactNode, name: string) => (
    <Bouncy key={key} onClick={() => navigate(to)} press={0.97} disabled={selecting} className="row"
      style={{ height: 52, margin: '2px 0', padding: '0 10px', borderRadius: 18, color: active ? 'var(--on-primary)' : muted, background: active ? 'linear-gradient(135deg, var(--primary), #ffcd32)' : '#0000' }}>
      {icon}<span className="t-label-l ellipsis" style={{ paddingLeft: 10 }}>{name}</span>
    </Bouncy>
  )
  return (
    <nav className="bar scroll" style={{ width: 224, margin: '12px 0 calc(env(safe-area-inset-bottom) + 14px) 14px', padding: 12, flexShrink: 0 }}>
      <div className="row" style={{ padding: '10px 6px', marginBottom: 10 }}><Logo size={38} /><div className="t-title-l" style={{ paddingLeft: 12 }}>D Gallery</div></div>
      {sections.map(([name, icon], i) => entry(name, route.tab === i && route.folder == null, { tab: i, folder: null }, <Icon name={icon} style={{ margin: '0 4px' }} />, name))}
      <div className="t-title-m" style={{ padding: '20px 0 6px 10px' }}>Album</div>
      {([[TRASH, 'delete_outline', 'Cestino'], [SCREENSHOTS, 'screenshot', 'Screenshot'], [CLEANUP, 'cleaning_services', 'Pulizia'], ...(places ? [[PLACES, 'place', 'Luoghi']] : []), ...(people ? [[PEOPLE, 'face', 'Persone e animali']] : []), ...(protection ? [[VAULT, 'lock', 'Protetta']] : [])] as [string, IconName, string][]).map(([folder, icon, name]) =>
        entry(folder, route.folder === folder, { tab: 1, folder }, <Icon name={icon} style={{ margin: '0 4px' }} />, name))}
      {albums.slice(0, 10).map((a) => entry(`a${a.name}`, route.folder === a.name, { tab: 1, folder: a.name },
        <img src={thumbUrl(a.items[0])} alt="" width={36} height={36} style={{ borderRadius: 10, objectFit: 'cover', flexShrink: 0 }} />, a.name))}
    </nav>
  )
}

function FloatingBar({ selecting }: { selecting: boolean }) {
  return (
    <div className="layer" style={{ zIndex: 5 }}>
      <div style={{ position: 'absolute', bottom: 0, left: 0, right: 0, height: 130, pointerEvents: 'none', background: 'linear-gradient(180deg, transparent, #050505eb)' }} />
      <div className="bar" style={{ position: 'absolute', bottom: 'calc(env(safe-area-inset-bottom) + 12px)', left: 20, right: 20, maxWidth: 420, margin: '0 auto', height: 68, overflow: 'hidden' }}>
        <AnimatePresence initial={false}>
          <motion.div key={String(selecting)} className="fill" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={tween(220)}>
            {selecting ? <Actions /> : <BottomNav />}
          </motion.div>
        </AnimatePresence>
      </div>
    </div>
  )
}

/** The golden indicator stretches like a drop: the edge it moves towards gets there first. */
function BottomNav() {
  const tab = useStore((s) => s.route.tab)
  const left = useMotionValue(tab / 3)
  const right = useMotionValue((tab + 1) / 3)
  const memory = useRef(tab)
  useEffect(() => {
    const forward = tab > memory.current
    memory.current = tab
    const fast = tween(260, ease.reveal)
    const slow = tween(620, ease.reveal)
    const a = animate(left, tab / 3, forward ? slow : fast)
    const b = animate(right, (tab + 1) / 3, forward ? fast : slow)
    return () => { a.stop(); b.stop() }
  }, [tab, left, right])
  return (
    <nav className="fill row" style={{ margin: 6 }}>
      <motion.div style={{ position: 'absolute', top: 0, bottom: 0, left: useTransform(left, (v) => `${v * 100}%`), right: useTransform(right, (v) => `${(1 - v) * 100}%`), borderRadius: 22, background: 'linear-gradient(135deg, var(--primary), #ffcd32)' }} />
      {sections.map(([name, icon], i) => (
        <Bouncy key={name} onClick={() => navigate({ tab: i, folder: null })} label={name} className="action" style={{ height: '100%', position: 'relative', color: i === tab ? 'var(--on-primary)' : muted, transition: 'color 260ms' }}>
          <motion.div key={String(i === tab)} initial={i === tab ? { scale: 0.6, rotate: -14 } : false} animate={{ scale: 1, rotate: 0 }} transition={{ scale: spring(0.35, 500), rotate: spring(0.3, 300) }}><Icon name={icon} /></motion.div>
          <span className="t-label-s">{name}</span>
        </Bouncy>
      ))}
    </nav>
  )
}

function Actions() {
  const bin = useStore((s) => s.route.folder === TRASH)
  const inVault = useStore((s) => s.route.folder === VAULT)
  const protection = useStore((s) => s.protection)
  useStore((s) => s.selection)
  const clear = () => set({ selection: new Set() })
  if (bin) return <div className="fill row" style={{ margin: 6 }}><TrashActions items={selected} /></div>
  if (inVault) return <div className="fill row" style={{ margin: 6 }}><ProtectedActions items={selected} /></div>
  const fav = selected().length > 0 && selected().every((i) => i.favorite)
  return (
    <div className="fill row" style={{ margin: 6 }}>
      <Action icon="share" label="Condividi" onClick={() => void share(selected())} />
      <Action icon="download" label="Scarica" onClick={() => { download(selected()); clear() }} />
      <Action icon={fav ? 'favorite' : 'favorite_border'} label="Preferiti" color={gold} onClick={() => { favorite(selected()); clear() }} />
      {protection && <Action icon="lock" label="Proteggi" onClick={() => set({ protecting: selected() })} />}
      <Action icon="delete_outline" label="Elimina" color={danger} onClick={() => toTrash(selected())} />
    </div>
  )
}

/** In the trash there are only two ways out. */
export function TrashActions({ items }: { items: () => ReturnType<typeof selected> }) {
  return (
    <>
      <Action icon="restore_from_trash" label="Ripristina" color={gold} onClick={() => restore(items())} />
      <Action icon="delete_forever" label="Elimina per sempre" color={danger} onClick={() => erase(items())} />
    </>
  )
}
