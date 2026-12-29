import { useMemo, useRef } from 'react'
import { count, monthLabel, type Item } from '../../../shared/media.ts'
import { navigate, SCREENSHOTS, set, thumbUrl, TRASH, useStore } from '../lib/store.ts'
import { Appear, Bouncy, Gap, gold, Icon, Pill, type IconName } from '../components/ui.tsx'

/** Trash, memories, folders (Grid.kt Folders). People and animals are recognized on the phone and stay there. */
export function Folders({ bottom }: { bottom: number }) {
  const all = useStore((s) => s.all)
  const albums = useStore((s) => s.albums)
  const trash = useStore((s) => s.trash)
  const screenshots = useStore((s) => s.screenshots)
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
  const row = useRef<HTMLDivElement>(null)
  return (
    <div className="fill scroll" style={{ padding: `4px 20px ${bottom}px` }}>
      {!query && (
        <div className="folders quick">
          <Quick icon="delete_outline" title="Cestino" detail={trash.length ? count(trash.length, 'elemento', 'elementi') : 'Vuoto'} open={() => navigate({ tab: 1, folder: TRASH })} />
          {screenshots.length > 0 && <Quick icon="screenshot" title="Screenshot" detail={count(screenshots.length, 'elemento', 'elementi')} open={() => navigate({ tab: 1, folder: SCREENSHOTS })} />}
        </div>
      )}
      {!query && memories.length > 0 && (
        <section style={{ paddingTop: 20 }}>
          <h2 className="t-headline-s">Ricordi</h2>
          <div className="t-body-m">Un mese alla volta</div>
          <div ref={row} className="hscroll row" style={{ margin: '14px -20px 0', padding: '0 20px', gap: 12 }}
            onWheel={(e) => { if (!e.deltaX) row.current!.scrollLeft += e.deltaY }}>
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
          </div>
        </section>
      )}
      {folders.length > 0 && <h2 className="t-headline-s" style={{ padding: '26px 0 12px' }}>Cartelle</h2>}
      <div className="folders">
        {folders.map((album, i) => (
          <Appear key={album.name} index={i}>
            <Bouncy onClick={() => navigate({ tab: 1, folder: album.name })} className="card" style={{ padding: 8 }}>
              <img className="cover" src={thumbUrl(album.items[0])} alt="" draggable={false} style={{ aspectRatio: '1.12', borderRadius: 19, background: 'var(--surface-higher)' }} />
              <div className="t-title-m ellipsis" style={{ padding: '10px 8px 0' }}>{album.name}</div>
              <div className="t-body-s" style={{ padding: '2px 8px 6px' }}>{count(album.items.length, 'elemento', 'elementi')}</div>
            </Bouncy>
          </Appear>
        ))}
      </div>
      {query && !folders.length && <div className="t-body-m" style={{ padding: 40, textAlign: 'center' }}>Nessuna cartella con questo nome</div>}
    </div>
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
