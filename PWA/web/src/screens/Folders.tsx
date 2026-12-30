import { useLayoutEffect, useMemo, useRef, useState } from 'react'
import { count, monthLabel, type Item } from '../../../shared/media.ts'
import { CLEANUP, getStore, navigate, PEOPLE, personFolder, placeFolder, PLACES, portraitUrl, SCREENSHOTS, set, similarOf, thumbUrl, TRASH, useStore, VAULT, type Album, type Person } from '../lib/store.ts'
import { Appear, Bouncy, Chip, Gap, gold, Icon, Pill, type IconName } from '../components/ui.tsx'

/** Trash, memories, people, folders (Grid.kt Folders). */
export function Folders({ bottom }: { bottom: number }) {
  const all = useStore((s) => s.all)
  const albums = useStore((s) => s.albums)
  const trash = useStore((s) => s.trash)
  const screenshots = useStore((s) => s.screenshots)
  const places = useStore((s) => s.places)
  const similar = useStore((s) => similarOf(s).length)
  const protection = useStore((s) => s.protection)
  const everybody = useStore((s) => s.people)
  const query = useStore((s) => s.query.trim().toLowerCase())
  const memories = useMemo(() => {
    const months = new Map<string, Item[]>()
    for (const i of all) {
      if (i.video) continue
      const d = new Date(i.date)
      const key = `${d.getFullYear()}-${d.getMonth()}`
      const group = months.get(key)
      if (group) group.push(i)
      else if (months.size === 12) break
      else months.set(key, [i])
    }
    return [...months.values()]
  }, [all])
  const folders = albums.filter((a) => a.name.toLowerCase().includes(query))
  const people = everybody.filter((p) => !query || p.name.toLowerCase().includes(query))
  return (
    <div className="fill scroll" style={{ padding: `4px 20px ${bottom}px` }}>
      {!query && (
        <div className="folders quick">
          <Quick icon="delete_outline" title="Cestino" detail={trash.length ? count(trash.length, 'elemento', 'elementi') : 'Vuoto'} open={() => navigate({ tab: 1, folder: TRASH })} />
          {screenshots.length > 0 && <Quick icon="screenshot" title="Screenshot" detail={count(screenshots.length, 'elemento', 'elementi')} open={() => navigate({ tab: 1, folder: SCREENSHOTS })} />}
          {places.length > 0 && <Quick icon="place" title="Luoghi" detail={count(places.length, 'posto', 'posti')} open={() => navigate({ tab: 1, folder: PLACES })} />}
          {all.length > 0 && <Quick icon="cleaning_services" title="Pulizia" detail={similar ? count(similar, 'gruppo simile', 'gruppi simili') : 'Nessun doppione'} open={() => navigate({ tab: 1, folder: CLEANUP })} />}
          {protection && <Quick icon="lock" title="Protetta" detail="Chiusa a chiave" open={() => navigate({ tab: 1, folder: VAULT })} />}
        </div>
      )}
      {!query && memories.length > 0 && (
        <section style={{ paddingTop: 20 }}>
          <h2 className="t-headline-s">Ricordi</h2>
          <div className="t-body-m">Un mese alla volta</div>
          <Row gap={12}>
            {memories.map((group, i) => (
              <Appear key={group[0].id} index={i} style={{ flexShrink: 0 }}>
                <Bouncy onClick={() => set({ viewer: { items: group, index: 0 }, closing: false })} label={monthLabel(group[0].date)}
                  className="card" style={{ position: 'relative', width: 196, height: 224, overflow: 'hidden' }}>
                  <img className="cover" data-tile={group[0].id} src={thumbUrl(group[0])} alt="" draggable={false} />
                  <div className="fill" style={{ background: 'linear-gradient(180deg, transparent 45%, #050505f0)' }} />
                  <div style={{ position: 'absolute', left: 18, bottom: 18 }}>
                    <div className="t-headline-s">{monthLabel(group[0].date)}</div>
                    <Gap h={6} />
                    <Pill text={`${group.length} foto`} />
                  </div>
                </Bouncy>
              </Appear>
            ))}
          </Row>
        </section>
      )}
      {([['Persone', false], ['Animali', true]] as const).map(([title, animal]) => {
        const shown = people.filter((p) => p.animal === animal)
        return shown.length > 0 && (
          <section key={title} style={{ paddingTop: 26 }}>
            <div className="row" style={{ justifyContent: 'space-between' }}>
              <h2 className="t-headline-s">{title}</h2>
              <Bouncy onClick={() => { navigate({ tab: 1, folder: PEOPLE }); set({ filter: animal ? 2 : 1 }) }} label={`Vedi tutti: ${title}`} className="row" style={{ minHeight: 44, margin: '-9px -6px -9px 0', color: gold }}>
                <span className="t-label-l">Vedi tutti</span><Icon name="chevron_right" size={20} />
              </Bouncy>
            </div>
            <Row gap={14}>{shown.map((p, i) => <Appear key={p.id} index={i} style={{ flexShrink: 0 }}><Portrait person={p} /></Appear>)}</Row>
          </section>
        )
      })}
      {folders.length > 0 && <h2 className="t-headline-s" style={{ padding: '26px 0 12px' }}>Cartelle</h2>}
      <Cards albums={folders} open={(name) => navigate({ tab: 1, folder: name })} />
      {query && !folders.length && !people.length && <div className="t-body-m" style={{ padding: 40, textAlign: 'center' }}>Niente con questo nome</div>}
    </div>
  )
}

/** Where the photos were taken (Grid.kt Places). */
export function Places({ bottom }: { bottom: number }) {
  const places = useStore((s) => s.places)
  const query = useStore((s) => s.query.trim().toLowerCase())
  const shown = places.filter((p) => p.name.toLowerCase().includes(query))
  return (
    <div className="fill scroll" style={{ padding: `4px 20px ${bottom}px` }}>
      <Cards albums={shown} open={(name) => navigate({ tab: 1, folder: placeFolder(name) })} />
      {!shown.length && <div className="t-body-m" style={{ padding: 40, textAlign: 'center' }}>{query ? 'Nessun luogo con questo nome' : 'Le foto e i video con la posizione appariranno qui.'}</div>}
      <div className="t-body-s" style={{ padding: '22px 0 0', textAlign: 'center' }}>Nomi dei luoghi: GeoNames, CC BY 4.0</div>
    </div>
  )
}

let peopleAt = 0 // where the page was, to find it again coming back from a person

/** Everybody at once (Grid.kt People). */
export function People({ bottom }: { bottom: number }) {
  const people = useStore((s) => s.people)
  const query = useStore((s) => s.query.trim().toLowerCase())
  const filter = useStore((s) => s.filter)
  const page = useRef<HTMLDivElement>(null)
  useLayoutEffect(() => { page.current!.scrollTop = peopleAt }, [])
  const both = people.some((p) => p.animal) && people.some((p) => !p.animal)
  const shown = people.filter((p) => (!both || !filter || p.animal === (filter === 2)) && p.name.toLowerCase().includes(query))
  return (
    <div ref={page} className="fill scroll" style={{ padding: `4px 20px ${bottom}px` }} onScroll={(e) => { peopleAt = e.currentTarget.scrollTop }}>
      {both && <div className="row" style={{ gap: 8, paddingBottom: 18 }}>{['Tutti', 'Persone', 'Animali'].map((label, i) => <Chip key={label} text={label} active={filter === i} onClick={() => set({ filter: i })} />)}</div>}
      <div className="people">{shown.map((p, i) => <Appear key={p.id} index={i}><Portrait person={p} /></Appear>)}</div>
      {!shown.length && <div className="t-body-m" style={{ padding: 40, textAlign: 'center' }}>{query ? 'Nessuno con questo nome' : 'Chi compare in almeno due foto apparirà qui.'}</div>}
    </div>
  )
}

function Cards({ albums, open }: { albums: Album[]; open: (name: string) => void }) {
  return (
    <div className="folders">
      {albums.map((album, i) => (
        <Appear key={album.name} index={i}>
          <Bouncy onClick={() => open(album.name)} className="card" style={{ padding: 8 }}>
            <img className="cover" src={thumbUrl(album.items[0])} alt="" draggable={false} style={{ aspectRatio: '1.12', borderRadius: 19, background: 'var(--surface-higher)' }} />
            <div className="t-title-m ellipsis" style={{ padding: '10px 8px 0' }}>{album.name}</div>
            <div className="t-body-s" style={{ padding: '2px 8px 6px' }}>{count(album.items.length, 'elemento', 'elementi')}</div>
          </Bouncy>
        </Appear>
      ))}
    </div>
  )
}

/** The cards reach the edge of the screen; a mouse wheel moves them sideways. */
function Row({ gap, children }: { gap: number; children: React.ReactNode }) {
  const row = useRef<HTMLDivElement>(null)
  return (
    <div ref={row} className="hscroll row" style={{ margin: '14px -20px 0', padding: '0 20px', gap, alignItems: 'flex-start' }}
      onWheel={(e) => { if (!e.deltaX) row.current!.scrollLeft += e.deltaY }}>{children}</div>
  )
}

/** A face, or the whole photo when it can't be cut out (Grid.kt Face). */
export function Portrait({ person, open, detail }: { person: Person; open?: () => void; detail?: string }) {
  const [broken, setBroken] = useState(false)
  return (
    <Bouncy onClick={open ?? (() => navigate({ tab: 1, folder: personFolder(person.id), from: getStore().route.folder }))} label={person.name || (open ? 'Senza nome' : 'Dai un nome')} className="column" style={{ width: 92, alignItems: 'center' }}>
      <img className="cover" src={broken ? thumbUrl(person.items[0]) : portraitUrl(person)} alt="" draggable={false} onError={() => setBroken(true)}
        style={{ width: 88, height: 88, borderRadius: 99, border: '1px solid var(--line-strong)', background: 'var(--surface-higher)' }} />
      <div className="t-label-l ellipsis" style={{ paddingTop: 8, maxWidth: '100%', color: person.name ? undefined : gold }}>{person.name || (open ? 'Senza nome' : 'Dai un nome')}</div>
      <div className="t-body-s">{detail ?? count(person.items.length, 'elemento', 'elementi')}</div>
    </Bouncy>
  )
}

/** A page of the app that is not a folder, two in a row on a phone (Grid.kt Quick). */
function Quick({ icon, title, detail, open }: { icon: IconName; title: string; detail: string; open: () => void }) {
  return (
    <Bouncy onClick={open} press={0.97} className="card" style={{ padding: '13px 14px 12px', borderRadius: 22 }}>
      <div className="row" style={{ gap: 10 }}><Icon name={icon} size={22} color={gold} /><span className="t-title-m ellipsis">{title}</span></div>
      <div className="t-body-s ellipsis" style={{ paddingTop: 4 }}>{detail}</div>
    </Bouncy>
  )
}
