import { useDeferredValue, useEffect, useLayoutEffect, useMemo, useRef, useState, type CSSProperties } from 'react'
import { dayLabel, daysLeft, count, duration, type Item } from '../../../shared/media.ts'
import { getStore, navigate, SCREENSHOTS, searchable, set, setColumns, thumbUrl, timeline, toggleSelect, TRASH, useStore, VAULT, type Page, type Route } from '../lib/store.ts'
import { pickFiles } from '../lib/upload.ts'
import { Appear, Chip, Gap, GoldButton, gold, Headline, Icon, Pill, Tool, type IconName } from '../components/ui.tsx'

const GAP = 4, EDGE = 14, HEADER = 52
/** Where each page was, to find it again coming back (rememberSaveableStateHolder). */
const places = new Map<string, number>()

export const pageKey = (r: Route) => `${r.tab}/${r.folder}`

/** Photos by day (Grid.kt Timeline). Only the rows on screen exist: libraries have tens of thousands of photos. */
export function Timeline({ route, source, bottom }: { route: Route; source: Item[]; bottom: number }) {
  const query = useDeferredValue(useStore((s) => s.query))
  const filter = useStore((s) => s.filter)
  const selecting = useStore((s) => s.selection.size > 0)
  const library = useStore((s) => s.library)
  const everywhere = route.tab === 0 && route.folder == null && query.trim() !== ''
  const page = useMemo(() => timeline(everywhere ? searchable(library, query) : source, route.tab === 2, query, filter), [everywhere, library, source, route.tab, query, filter])
  return (
    <div className="fill column">
      <div className="row" style={{ padding: '0 14px 0 20px', gap: 8, opacity: selecting ? 0.4 : 1, pointerEvents: selecting ? 'none' : undefined }}>
        {['Tutto', 'Foto', 'Video'].map((label, i) => <Chip key={label} text={label} active={filter === i} onClick={() => set({ filter: i })} />)}
        <div className="grow" />
        <Tool icon="grid_view" label="Dimensione miniature" onClick={() => setColumns(({ 2: 3, 3: 5 } as Record<number, number>)[getStore().columns] ?? 2)} />
      </div>
      <div className="grow" style={{ position: 'relative' }}>
        {page.list.length ? <Grid page={page} id={pageKey(route)} filtered={query !== '' || filter !== 0} bottom={bottom} /> : <Empty route={route} bottom={bottom} />}
      </div>
    </div>
  )
}

type Rows = { cols: number; size: number; height: number; tops: Float64Array }

function measure(page: Page, width: number, columns: number, bottom: number): Rows {
  const cols = Math.min(12, Math.max(2, Math.floor(width / (375 / columns) + 0.5)))
  const size = (width - EDGE * 2 - GAP * (cols - 1)) / cols
  const tops = new Float64Array(page.sections.length)
  let y = 0
  page.sections.forEach((s, i) => {
    tops[i] = y
    y += HEADER + Math.ceil(s.count / cols) * (size + GAP)
  })
  return { cols, size, height: y + bottom, tops }
}

/** Last section that starts at or before [y]. */
function sectionAt(tops: Float64Array, y: number): number {
  let lo = 0
  let hi = tops.length - 1
  while (lo < hi) {
    const mid = (lo + hi + 1) >> 1
    if (tops[mid] <= y) lo = mid
    else hi = mid - 1
  }
  return lo
}

function Grid({ page, id, filtered, bottom }: { page: Page; id: string; filtered: boolean; bottom: number }) {
  const box = useRef<HTMLDivElement>(null)
  const columns = useStore((s) => s.columns)
  const selection = useStore((s) => s.selection)
  const [view, setView] = useState({ width: 0, height: 0 })
  const [top, setTop] = useState(0)
  useLayoutEffect(() => {
    const el = box.current!
    const ro = new ResizeObserver(() => setView({ width: el.clientWidth, height: el.clientHeight }))
    ro.observe(el)
    setView({ width: el.clientWidth, height: el.clientHeight })
    return () => ro.disconnect()
  }, [])
  const rows = useMemo(() => measure(page, view.width, columns, bottom), [page, view.width, columns, bottom])

  // Same photo on top when the size of the tiles changes; same place when the page comes back.
  const anchor = useRef<{ index: number; dy: number } | null>(null)
  const restored = useRef(false)
  const last = useRef(rows)
  useLayoutEffect(() => {
    const el = box.current!
    if (!view.width) return
    if (!restored.current) {
      restored.current = true
      el.scrollTop = filtered ? 0 : places.get(id) ?? 0
    } else if (last.current.cols !== rows.cols && anchor.current) {
      el.scrollTop = offsetOf(page, rows, anchor.current.index) + anchor.current.dy
    }
    last.current = rows
    setTop(el.scrollTop)
  }, [rows, view.width]) // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { if (filtered && restored.current) box.current!.scrollTop = 0 }, [page, filtered])

  const onScroll = () => {
    const y = box.current!.scrollTop
    if (!filtered) places.set(id, y)
    const s = sectionAt(rows.tops, y)
    const row = Math.max(0, Math.floor((y - rows.tops[s] - HEADER) / (rows.size + GAP)))
    const index = Math.min(page.list.length - 1, page.sections[s].start + row * rows.cols)
    anchor.current = { index, dy: y - offsetOf(page, rows, index) }
    setTop(y)
  }

  const nodes = []
  const from = top - view.height * 0.6
  const to = top + view.height * 1.6
  if (view.width) {
    for (let s = sectionAt(rows.tops, from); s < page.sections.length && rows.tops[s] < to; s++) {
      const { label, start, count: n } = page.sections[s]
      const y = rows.tops[s]
      nodes.push(
        <div key={`d${page.list[start].id}`} className="row" style={{ position: 'absolute', top: y, left: EDGE, right: EDGE, height: HEADER, padding: '18px 6px 10px', gap: 10 }}>
          <h2 className="t-title-l">{label}</h2><Pill text={String(n)} />
        </div>,
      )
      const step = rows.size + GAP
      const first = Math.max(0, Math.floor((from - y - HEADER) / step)) * rows.cols
      const end = Math.min(n, Math.ceil((to - y - HEADER) / step) * rows.cols)
      for (let i = first; i < end; i++) {
        const item = page.list[start + i]
        nodes.push(
          <Tile key={item.id} item={item} index={start + i} selected={selection.has(item.id)}
            style={{ top: y + HEADER + Math.floor(i / rows.cols) * step, left: EDGE + (i % rows.cols) * step, width: rows.size, height: rows.size }} />,
        )
      }
    }
  }
  const touch = useTouch(box, page)
  return (
    <>
      <div ref={box} className="fill scroll" onScroll={onScroll} {...touch}>
        <div style={{ position: 'relative', height: rows.height }}>{nodes}</div>
      </div>
      {page.sections.length > 1 && rows.height > view.height && <DateHandle page={page} rows={rows} top={top} view={view.height} bottom={bottom} box={box} />}
    </>
  )
}

function offsetOf(page: Page, rows: Rows, index: number): number {
  let lo = 0
  let hi = page.sections.length - 1
  while (lo < hi) {
    const mid = (lo + hi + 1) >> 1
    if (page.sections[mid].start <= index) lo = mid
    else hi = mid - 1
  }
  return rows.tops[lo] + HEADER + Math.floor((index - page.sections[lo].start) / rows.cols) * (rows.size + GAP)
}

/** Tap opens, long press selects, two fingers change the size. One set of listeners for all the tiles. */
function useTouch(box: React.RefObject<HTMLDivElement>, page: Page) {
  const press = useRef<{ timer: number; x: number; y: number; long: boolean } | null>(null)
  useEffect(() => {
    const el = box.current!
    let start = 0
    let changed = false
    const distance = (t: TouchList) => Math.hypot(t[0].clientX - t[1].clientX, t[0].clientY - t[1].clientY)
    const down = (e: TouchEvent) => { if (e.touches.length === 2) { start = distance(e.touches); changed = false } }
    const move = (e: TouchEvent) => {
      if (e.touches.length < 2 || !start) return
      e.preventDefault()
      const factor = distance(e.touches) / start
      if (changed || (factor <= 1.24 && factor >= 0.8)) return
      changed = true
      setColumns(Math.min(6, Math.max(2, getStore().columns + (factor > 1 ? -1 : 1))))
    }
    el.addEventListener('touchstart', down, { passive: true })
    el.addEventListener('touchmove', move, { passive: false })
    return () => {
      el.removeEventListener('touchstart', down)
      el.removeEventListener('touchmove', move)
    }
  }, [box])
  const indexOf = (e: { target: EventTarget }) => {
    const tile = (e.target as Element).closest<HTMLElement>('[data-index]')
    return tile ? Number(tile.dataset.index) : null
  }
  const stop = () => { if (press.current) clearTimeout(press.current.timer) }
  return {
    onPointerDown: (e: React.PointerEvent) => {
      stop()
      const index = indexOf(e)
      if (index == null || e.button !== 0) return
      const now = { x: e.clientX, y: e.clientY, long: false, timer: 0 }
      now.timer = window.setTimeout(() => {
        now.long = true
        try { navigator.vibrate?.(25) } catch { /* not supported */ }
        toggleSelect(page.list[index].id)
      }, 400)
      press.current = now
    },
    onPointerMove: (e: React.PointerEvent) => { if (press.current && Math.hypot(e.clientX - press.current.x, e.clientY - press.current.y) > 8) stop() },
    onPointerUp: stop,
    onPointerCancel: stop,
    onContextMenu: (e: React.MouseEvent) => { if (indexOf(e) != null) e.preventDefault() },
    onClick: (e: React.MouseEvent) => {
      const index = indexOf(e)
      if (index == null) return
      const wasLong = press.current?.long
      press.current = null
      if (wasLong) return
      if (getStore().selection.size) toggleSelect(page.list[index].id)
      else set({ viewer: { items: page.list, index }, closing: false })
    },
    onKeyDown: (e: React.KeyboardEvent) => {
      const index = indexOf(e)
      if (index == null || (e.key !== 'Enter' && e.key !== ' ')) return
      e.preventDefault()
      if (e.key === ' ' || getStore().selection.size) toggleSelect(page.list[index].id)
      else set({ viewer: { items: page.list, index }, closing: false })
    },
  }
}

function Tile({ item, index, selected, style }: { item: Item; index: number; selected: boolean; style: CSSProperties }) {
  const [broken, setBroken] = useState(false)
  return (
    <div className={`tile press ${selected ? 'on' : ''}`} style={style} data-index={index} data-tile={item.id} role="button" tabIndex={0} aria-label={item.name} aria-pressed={selected}>
      <div className="picture">{!broken && <img src={thumbUrl(item)} alt="" draggable={false} decoding="async" onError={() => setBroken(true)} />}</div>
      {item.video && (
        <div className="badge t-label-s" style={{ left: 6, bottom: 6, padding: '2px 8px 2px 5px' }}>
          <Icon name="play_arrow" size={14} color={gold} />{duration(item.duration)}
        </div>
      )}
      {item.trashedAt > 0
        ? <div className="badge" style={{ left: 6, top: 6 }}><Pill text={count(daysLeft(item.trashedAt), 'giorno', 'giorni')} /></div>
        : item.favorite && <div className="badge" style={{ left: 6, top: 6, width: 22, height: 22 }}><Icon name="favorite" size={14} color={gold} /></div>}
      {selected && <div className="check center"><Icon name="check" size={16} /></div>}
    </div>
  )
}

/** The handle on the right: drag it to run through the days (Grid.kt DateHandle). */
function DateHandle({ page, rows, top, view, bottom, box }: { page: Page; rows: Rows; top: number; view: number; bottom: number; box: React.RefObject<HTMLDivElement> }) {
  const [drag, setDrag] = useState<number | null>(null)
  const travel = Math.max(1, view - bottom - 52)
  const lastSection = page.sections.length - 1
  const atEnd = top + view >= rows.height - 1
  const fraction = drag ?? (atEnd ? 1 : sectionAt(rows.tops, top) / lastSection)
  const y = travel * fraction
  const grab = useRef(0)
  return (
    <div
      className={`handle ${drag != null ? 'drag' : ''}`}
      style={{ top: 0, height: 52, transform: `translateY(${y}px)`, transition: drag == null ? 'transform 220ms ease-out' : undefined }}
      role="scrollbar" aria-label="Scorri per data" aria-controls="" aria-valuenow={Math.round(fraction * 100)} aria-orientation="vertical"
      onPointerDown={(e) => {
        e.currentTarget.setPointerCapture(e.pointerId)
        grab.current = e.clientY - y
        setDrag(fraction)
      }}
      onPointerMove={(e) => {
        if (drag == null) return
        const f = Math.min(1, Math.max(0, (e.clientY - grab.current) / travel))
        setDrag(f)
        box.current!.scrollTop = rows.tops[Math.round(f * lastSection)]
      }}
      onPointerUp={() => setDrag(null)}
      onPointerCancel={() => setDrag(null)}
    >
      {drag != null && (
        <div className="t-label-l" style={{ padding: '10px 16px', marginRight: 6, borderRadius: 99, background: 'linear-gradient(135deg, var(--primary), #ffcd32)', color: 'var(--on-primary)', whiteSpace: 'nowrap' }}>
          {dayLabel(page.list[page.sections[Math.round(drag * lastSection)].start].date, true)}
        </div>
      )}
      <div className="grip"><Icon name="unfold_more" size={24} /></div>
    </div>
  )
}

function Empty({ route, bottom }: { route: Route; bottom: number }) {
  const filtered = useStore((s) => s.query !== '' || s.filter !== 0)
  const favorites = route.tab === 2
  const bin = route.folder === TRASH
  const screenshots = route.folder === SCREENSHOTS
  const vault = route.folder === VAULT
  const [icon, title, word, text]: [IconName, string, string, string] = filtered ? ['photo_library', 'Nessun elemento', 'elemento', '']
    : favorites ? ['favorite_border', 'Le tue preferite', 'preferite', 'Tocca il cuore nel visore per ritrovarle qui.']
      : bin ? ['delete_outline', 'Il cestino è vuoto', 'vuoto', 'Quello che elimini resta qui per 30 giorni.']
        : screenshots ? ['screenshot', 'Nessuno screenshot', 'screenshot', 'Le schermate catturate finiscono qui da sole, fuori dalla galleria.']
          : vault ? ['lock', 'Niente da nascondere', 'nascondere', 'Carica qui foto e video, oppure selezionali in galleria e tocca Proteggi.']
          : ['photo_library', 'Ancora nessuna foto', 'foto', 'Attiva il backup nell’app Android D Gallery, da Opzioni, oppure carica qui foto e video.']
  return (
    <div className="fill scroll column" style={{ alignItems: 'center', justifyContent: 'safe center', padding: `24px 24px ${bottom}px`, textAlign: 'center' }}>
      <Appear index={0}><div className="card center" style={{ width: 104, height: 104, borderRadius: 28 }}><Icon name={icon} size={46} color={gold} /></div></Appear>
      <Gap h={26} />
      <Headline text={title} word={word} className="t-headline-m" center />
      <Gap h={16} />
      {text && <div className="t-body-m" style={{ maxWidth: 360 }}>{text}</div>}
      {filtered && <GoldButton text="Mostra tutto" filled={false} dense onClick={() => set({ filter: 0, query: '' })} />}
      {!filtered && !favorites && !bin && !screenshots && <><Gap h={18} /><GoldButton text="Carica foto e video" icon="cloud_upload" onClick={pickFiles} /></>}
      {!filtered && favorites && <><Gap h={18} /><GoldButton text="Vai alla galleria" filled={false} dense onClick={() => navigate({ tab: 0, folder: null })} /></>}
    </div>
  )
}
