import { useEffect, useLayoutEffect, useMemo, useRef, useState, type RefObject } from 'react'
import { animate, AnimatePresence, motion, useMotionValue, useTransform, type MotionValue } from 'framer-motion'
import { bytes, dayLabel, duration, type Item, type PhotoFace, type Word } from '../../../shared/media.ts'
import { api } from '../lib/api.ts'
import { albumOf, back, copy, download, favorite, fileUrl, getStore, previewUrl, set, share, thumbUrl, trash, useStore } from '../lib/store.ts'
import { Action, Bouncy, danger, gold, Gap, Icon, Sheet, Tool, type IconName } from '../components/ui.tsx'
import { enterDefault, spring, tween } from '../components/motion.ts'
import { Frames } from './Faces.tsx'
import { TrashActions } from './Library.tsx'
import { ProtectedActions } from './Protected.tsx'
import { usePick, useText, Words, type Pick } from './Words.tsx'

const SPACING = 10
const SLOP = 8
const mix = (a: number, b: number, t: number) => a + (b - a) * t
const clamp = (v: number, min: number, max: number) => Math.min(max, Math.max(min, v))

/** One photo or video at a time (Viewer.kt): it opens from its tile and goes back into it. */
export function Viewer() {
  const { items, index } = useStore((s) => s.viewer)!
  const closing = useStore((s) => s.closing)
  const item = items[index]
  const protection = useStore((s) => s.protection)
  const root = useRef<HTMLDivElement>(null)
  const frame = useRef<HTMLDivElement>(null)
  const [chrome, setChrome] = useState(true)
  const [pulling, setPulling] = useState(false)
  const [settled, setSettled] = useState(false)
  const [details, setDetails] = useState(false)
  const [framed, setFramed] = useState(false)
  const faces = useFaces(item)
  const text = useText(item)
  const [size, setSize] = useState({ w: innerWidth, h: innerHeight })
  /** Which photo is on screen, with decimals while the finger moves. */
  const position = useMotionValue(index)
  const progress = useMotionValue(0)
  const pull = useMotionValue(0)
  const backdrop = useTransform(() => progress.get() * clamp(1 - pull.get() / size.h, 0.35, 1))
  const tile = useRef<DOMRect | null>(null)

  const go = (i: number, velocity = 0) => {
    const to = clamp(i, 0, getStore().viewer!.items.length - 1)
    animate(position, to, { ...spring(1, 260), velocity })
    if (to !== getStore().viewer!.index) set({ viewer: { ...getStore().viewer!, index: to } })
  }
  // After a delete the next photo takes the place of the one that left.
  useEffect(() => { if (Math.abs(position.get() - index) >= 1 && !position.isAnimating()) position.jump(index) }, [index, items, position])

  useLayoutEffect(() => {
    const el = root.current!
    const ro = new ResizeObserver(() => setSize({ w: el.clientWidth, h: el.clientHeight }))
    ro.observe(el)
    el.focus({ preventScroll: true })
    return () => ro.disconnect()
  }, [])

  // The flight: the fitted picture is mapped onto the cropped thumbnail without stretching it.
  useLayoutEffect(() => {
    const paint = () => {
      const el = frame.current
      if (!el) return
      const t = progress.get()
      const y = pull.get()
      const { w: W, h: H } = size
      const full = 1 - clamp(y / H, 0, 0.25)
      const from = tile.current
      const w = Math.max(1, item.width)
      const h = Math.max(1, item.height)
      const fit = Math.min(W / w, H / h)
      const start = from ? Math.max(from.width / (w * fit), from.height / (h * fit)) : 0.88
      const s = mix(start, full, t)
      const px = mix(from ? from.x + from.width / 2 : W / 2, W / 2, t)
      const py = mix(from ? from.y + from.height / 2 : H / 2, H / 2 + y, t)
      el.style.transform = `translate(${px - W / 2}px, ${py - H / 2}px) scale(${s})`
      el.style.opacity = from ? '1' : String(t)
      if (from && t < 1) {
        const left = mix(from.x, W / 2 - (W / 2) * full, t)
        const top = mix(from.y, H / 2 + y - (H / 2) * full, t)
        const right = mix(from.right, W / 2 + (W / 2) * full, t)
        const bottom = mix(from.bottom, H / 2 + y + (H / 2) * full, t)
        const x0 = (left - px) / s + W / 2
        const y0 = (top - py) / s + H / 2
        const x1 = W / 2 - (right - px) / s
        const y1 = H / 2 - (bottom - py) / s
        el.style.clipPath = `inset(${y0}px ${x1}px ${y1}px ${x0}px round ${(14 * (1 - t)) / s}px)`
      } else el.style.clipPath = 'none'
    }
    paint()
    const stops = [progress.on('change', paint), pull.on('change', paint)]
    return () => stops.forEach((f) => f())
  }, [size, item, progress, pull])

  const locate = () => {
    const el = document.querySelector(`[data-tile="${getStore().viewer!.items[getStore().viewer!.index].id}"]`)
    const r = el?.getBoundingClientRect()
    return r && r.width && r.bottom > 0 && r.top < innerHeight && r.right > 0 && r.left < innerWidth ? r : null
  }
  useLayoutEffect(() => {
    tile.current = locate()
    let live = true
    const run = closing
      ? animate(progress, 0, { ...tween(340, [0.35, 0, 0.18, 1]), onComplete: () => { if (live) set({ viewer: null, closing: false }) } })
      : animate(progress, 1, { ...tween(430, [0.2, 0.7, 0.15, 1]), onComplete: () => { if (live) setSettled(true) } })
    if (closing) setSettled(false)
    return () => { live = false; run.stop() }
  }, [closing, progress])

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (getStore().confirm || getStore().protecting || getStore().assigning || getStore().naming || details) return
      if (e.key === 'ArrowRight') go(getStore().viewer!.index + 1)
      if (e.key === 'ArrowLeft') go(getStore().viewer!.index - 1)
    }
    addEventListener('keydown', onKey)
    return () => removeEventListener('keydown', onKey)
  }) // go() reads the store: always the last one

  const zoom = useZoom(item, size)
  const pick = usePick(text, item, size, zoom, () => setChrome(true))
  const gestures = useGestures({ root, size, position, pull, go, zoom, pick, setPulling, count: items.length, enabled: settled, video: item.video, toggle: () => setChrome((c) => !c) })
  const tools = chrome && !pulling && !closing && settled
  const near = [index - 1, index, index + 1].filter((i) => i >= 0 && i < items.length)
  const strip = size.w > 640 ? 11 : 7
  const first = clamp(index - (strip >> 1), 0, Math.max(0, items.length - strip))
  return (
    <div ref={root} className="viewer" tabIndex={-1} role="dialog" aria-modal aria-label={item.name} style={{ outline: 'none' }}>
      <style>{`[data-tile="${item.id}"] { visibility: hidden }`}</style>
      <motion.div className="fill" style={{ background: 'var(--bg)', overflow: 'hidden', opacity: backdrop }}>
        <AnimatePresence>
          <motion.img key={item.id} src={thumbUrl(item)} alt="" className="fill" initial={{ opacity: 0 }} animate={{ opacity: 0.5 }} exit={{ opacity: 0 }} transition={tween(520)}
            style={{ width: '100%', height: '100%', objectFit: 'cover', filter: 'blur(60px)', scale: 1.2 }} />
        </AnimatePresence>
        <div className="fill" style={{ background: 'linear-gradient(180deg, #05050540, #050505e6)' }} />
      </motion.div>
      <div ref={frame} className="fill" {...gestures}>
        {near.map((i) => (
          <Slide key={items[i].id} at={i} position={position} width={size.w}>
            {items[i].video
              ? <Movie item={items[i]} active={i === index && settled && !pulling} chrome={tools} />
              : <Photo item={items[i]} zoom={i === index ? zoom : null} faces={i === index && framed && settled && !pulling ? faces : []}
                words={i === index && settled && !pulling ? text.words : null} chosen={text.chosen} size={size} />}
          </Slide>
        ))}
      </div>
      <div className="layer status-pad nav-pad">
        <AnimatePresence>
          {tools && (
            <motion.div key="top" className="row" initial={{ opacity: 0, y: -30 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0, y: -30 }} transition={enterDefault}
              style={{ position: 'absolute', top: 'env(safe-area-inset-top)', left: 0, right: 0, padding: '8px 14px', pointerEvents: 'none' }}>
              <div style={{ pointerEvents: 'auto' }}><Tool icon="close" label="Chiudi" onClick={back} /></div>
              <div className="grow center">
                <div className="column" style={{ alignItems: 'center', padding: '6px 16px', borderRadius: 18, background: '#12100cf0', border: '1px solid var(--line)' }}>
                  <div className="t-title-m">{dayLabel(item.date, true)}</div>
                  <div className="t-label-s" style={{ color: 'var(--muted)' }}>{index + 1} di {items.length}</div>
                </div>
              </div>
              {faces.length > 0 && <div style={{ pointerEvents: 'auto' }}><Tool icon="face" label={framed ? 'Nascondi i volti' : 'Volti'} color={framed ? gold : undefined} onClick={() => { setFramed(!framed); if (text.words) void text.toggle() }} /></div>}
              {!item.video && item.id > 0 && !item.trashedAt && (
                <motion.div style={{ pointerEvents: 'auto' }} animate={{ opacity: text.busy ? [1, 0.35, 1] : 1 }} transition={text.busy ? { duration: 1.2, repeat: Infinity } : enterDefault}>
                  <Tool icon="text_fields" label={text.words ? 'Nascondi il testo' : 'Testo'} color={text.words || text.busy ? gold : undefined} onClick={() => { setFramed(false); void text.toggle() }} />
                </motion.div>
              )}
              <div style={{ pointerEvents: 'auto' }}><Tool icon="info" label="Dettagli" onClick={() => setDetails(true)} /></div>
            </motion.div>
          )}
          {tools && matchMedia('(hover: hover)').matches && items.length > 1 && (
            <motion.div key="sides" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={enterDefault}
              style={{ position: 'absolute', top: 'calc(50% - 24px)', left: 14, right: 14, display: 'flex', justifyContent: 'space-between', pointerEvents: 'none' }}>
              <div style={{ pointerEvents: 'auto', rotate: '180deg', visibility: index ? undefined : 'hidden' }}><Tool icon="chevron_right" label="Precedente" onClick={() => go(index - 1)} /></div>
              <div style={{ pointerEvents: 'auto', visibility: index < items.length - 1 ? undefined : 'hidden' }}><Tool icon="chevron_right" label="Successivo" onClick={() => go(index + 1)} /></div>
            </motion.div>
          )}
          {tools && (
            <motion.div key="bottom" className="column" initial={{ opacity: 0, y: 40 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0, y: 40 }} transition={enterDefault}
              style={{ position: 'absolute', bottom: 'env(safe-area-inset-bottom)', left: 0, right: 0, alignItems: 'center', pointerEvents: 'none' }}>
              {size.h >= 500 && !item.video && !text.words && items.length > 1 && (
                <div className="row" style={{ gap: 4, margin: '10px 0', pointerEvents: 'auto' }}>
                  {items.slice(first, first + strip).map((m, n) => (
                    <Bouncy key={m.id} onClick={() => go(first + n)} label={m.name}
                      style={{ width: first + n === index ? 46 : 29, height: 46, borderRadius: 10, overflow: 'hidden', background: 'var(--surface-high)', boxShadow: first + n === index ? '0 0 0 2px var(--primary)' : undefined, transition: 'width 320ms var(--ease-reveal)' }}>
                      <img className="cover" src={thumbUrl(m)} alt="" draggable={false} />
                    </Bouncy>
                  ))}
                </div>
              )}
              <div style={{ width: '100%', padding: '0 20px 12px', maxWidth: 460, pointerEvents: 'auto' }}>
                <div className="bar row" style={{ height: 68, padding: 6 }}>
                  {text.words ? (
                    <>
                      <Action icon="content_copy" label={text.chosen ? 'Copia' : 'Copia tutto'} onClick={() => void copy(text.picked)} />
                      {'share' in navigator && <Action icon="share" label={text.chosen ? 'Condividi' : 'Condividi tutto'} onClick={() => void navigator.share({ text: text.picked }).catch(() => { /* closed without choosing */ })} />}
                    </>
                  ) : item.id < 0 ? <><Action icon="download" label="Scarica" onClick={() => download([item])} /><ProtectedActions items={() => [item]} /></> : item.trashedAt ? <TrashActions items={() => [item]} /> : (
                    <>
                      <Action icon="share" label="Condividi" onClick={() => void share([item])} />
                      <Action icon="download" label="Scarica" onClick={() => download([item])} />
                      <Action icon={item.favorite ? 'favorite' : 'favorite_border'} label="Preferiti" color={item.favorite ? gold : undefined} scale={item.favorite ? 1.2 : 1} onClick={() => favorite([item])} />
                      {protection && <Action icon="lock" label="Proteggi" onClick={() => set({ protecting: [item] })} />}
                      <Action icon="delete_outline" label="Elimina" color={danger} onClick={() => trash([item])} />
                    </>
                  )}
                </div>
              </div>
            </motion.div>
          )}
        </AnimatePresence>
      </div>
      <Sheet open={details} close={() => setDetails(false)} label="Dettagli"><Details item={item} /></Sheet>
    </div>
  )
}

/** Who was found in this photo; asked again when the groups change. */
function useFaces(item: Item): PhotoFace[] {
  const people = useStore((s) => s.people)
  const [found, setFound] = useState<{ id: number; faces: PhotoFace[] }>({ id: 0, faces: [] })
  const has = !item.video && item.id > 0 && !item.trashedAt
  useEffect(() => {
    if (!has) return
    let live = true
    api<PhotoFace[]>(`/api/media/${item.id}/faces`).then((faces) => { if (live) setFound({ id: item.id, faces }) }, () => { /* no connection: no button */ })
    return () => { live = false }
  }, [item.id, has, people])
  return has && found.id === item.id ? found.faces : NOBODY
}
const NOBODY: PhotoFace[] = []

function Slide({ at, position, width, children }: { at: number; position: MotionValue<number>; width: number; children: React.ReactNode }) {
  const away = (p: number) => Math.min(1, Math.abs(at - p))
  const x = useTransform(position, (p) => (at - p) * (width + SPACING))
  const opacity = useTransform(position, (p) => 1 - away(p) * 0.5)
  const scale = useTransform(position, (p) => 1 - away(p) * 0.08)
  return <motion.div className="slide" style={{ x, opacity, scale }}>{children}</motion.div>
}

type Zoom = { scale: MotionValue<number>; x: MotionValue<number>; y: MotionValue<number>; close: boolean; to: (scale: number, x: number, y: number, animated: boolean) => void }

/** Up to 6 times; past 1 the picture is loaded larger. */
function useZoom(item: Item, size: { w: number; h: number }): Zoom {
  const scale = useMotionValue(1)
  const x = useMotionValue(0)
  const y = useMotionValue(0)
  const [close, setClose] = useState(false)
  useLayoutEffect(() => {
    scale.jump(1)
    x.jump(0)
    y.jump(0)
    setClose(false)
  }, [item.id, scale, x, y])
  return {
    scale, x, y, close,
    to: (s, px, py, animated) => {
      s = clamp(s, 1, 6)
      const fit = Math.min(size.w / Math.max(1, item.width), size.h / Math.max(1, item.height))
      const mx = Math.max(0, (item.width * fit * s - size.w) / 2)
      const my = Math.max(0, (item.height * fit * s - size.h) / 2)
      px = clamp(px, -mx, mx)
      py = clamp(py, -my, my)
      if (animated) {
        animate(scale, s, spring(0.82, 1500))
        animate(x, px, spring(0.82, 1500))
        animate(y, py, spring(0.82, 1500))
      } else {
        scale.set(s)
        x.set(px)
        y.set(py)
      }
      setClose(s > 1.01)
    },
  }
}

function useGestures({ root, size, position, pull, go, zoom, pick, setPulling, count, enabled, video, toggle }: {
  root: RefObject<HTMLDivElement>; size: { w: number; h: number }; position: MotionValue<number>; pull: MotionValue<number>; go: (i: number, velocity?: number) => void
  zoom: Zoom; pick: Pick; setPulling: (on: boolean) => void; count: number; enabled: boolean; video: boolean; toggle: () => void
}) {
  const g = useRef({ points: new Map<number, { x: number; y: number }>(), mode: '' as '' | 'swipe' | 'pull' | 'zoom' | 'text' | 'none', x: 0, y: 0, from: 0, pan: { x: 0, y: 0 }, track: [] as { x: number; t: number }[], tap: 0, tapAt: { x: 0, y: 0 }, timer: 0 }).current
  useEffect(() => () => clearTimeout(g.timer), [g])
  // The wheel zooms towards the pointer.
  const latest = useRef(zoom)
  latest.current = zoom
  useEffect(() => {
    const el = root.current!
    const wheel = (e: WheelEvent) => {
      if (video || (e.target as Element).closest('[role="dialog"] [role="dialog"]')) return
      e.preventDefault()
      const z = latest.current
      const before = z.scale.get()
      const s = clamp(before * Math.exp(-e.deltaY * 0.0022), 1, 6)
      const ax = e.clientX - size.w / 2
      const ay = e.clientY - size.h / 2
      z.to(s, (z.x.get() - ax) * (s / before) + ax, (z.y.get() - ay) * (s / before) + ay, false)
    }
    el.addEventListener('wheel', wheel, { passive: false })
    return () => el.removeEventListener('wheel', wheel)
  }, [root, size, video])
  const middle = () => {
    const p = [...g.points.values()]
    return { x: p.reduce((s, q) => s + q.x, 0) / p.length, y: p.reduce((s, q) => s + q.y, 0) / p.length, d: p.length > 1 ? Math.hypot(p[0].x - p[1].x, p[0].y - p[1].y) : 0 }
  }
  const end = (e: React.PointerEvent) => {
    if (!g.points.delete(e.pointerId)) return
    if (g.points.size) return
    const { mode } = g
    g.mode = ''
    if (mode === 'swipe') {
      const first = g.track[0]
      const dt = Math.max(1, e.timeStamp - first.t)
      const v = -(e.clientX - first.x) / dt // px/ms, positive towards the next
      const moved = position.get() - g.from
      const to = Math.abs(v) > 0.35 ? g.from + Math.sign(v) : g.from + Math.round(moved)
      go(to, (v * 1000) / size.w)
    } else if (mode === 'pull') {
      if (e.type === 'pointerup' && pull.get() > size.h * 0.17) back()
      else {
        animate(pull, 0, spring(0.74, 1500))
        setPulling(false)
      }
    } else if (mode === 'zoom') {
      if (zoom.scale.get() < 1.02) zoom.to(1, 0, 0, true)
    } else if (mode === '' && e.type === 'pointerup') {
      if (pick?.clear()) return
      const x = e.clientX - size.w / 2
      const y = e.clientY - size.h / 2
      if (!video && e.timeStamp - g.tap < 280 && Math.hypot(x - g.tapAt.x, y - g.tapAt.y) < 40) {
        clearTimeout(g.timer)
        g.tap = 0
        if (zoom.scale.get() > 1) zoom.to(1, 0, 0, true)
        else zoom.to(2.5, -x * 1.5, -y * 1.5, true)
      } else {
        g.tap = e.timeStamp
        g.tapAt = { x, y }
        clearTimeout(g.timer)
        g.timer = window.setTimeout(toggle, video ? 0 : 280)
      }
    }
  }
  return {
    onPointerDown: (e: React.PointerEvent) => {
      if (!enabled || (e.pointerType === 'mouse' && e.button !== 0)) return
      e.currentTarget.setPointerCapture(e.pointerId)
      g.points.set(e.pointerId, { x: e.clientX, y: e.clientY })
      if (g.points.size === 1) {
        g.mode = pick?.start(e.clientX, e.clientY) ? 'text' : ''
        g.x = e.clientX
        g.y = e.clientY
        position.stop()
        g.from = getStore().viewer!.index
        g.track = [{ x: e.clientX, t: e.timeStamp }]
      } else if (g.mode !== 'pull' && g.mode !== 'swipe' && !video) {
        if (g.mode === 'text') pick?.undo()
        g.mode = 'zoom'
      }
    },
    onPointerMove: (e: React.PointerEvent) => {
      const point = g.points.get(e.pointerId)
      if (!point) return
      const before = middle()
      g.points.set(e.pointerId, { x: e.clientX, y: e.clientY })
      const now = middle()
      const dx = e.clientX - g.x
      const dy = e.clientY - g.y
      if (g.mode === '' && Math.hypot(dx, dy) > SLOP) {
        if (zoom.scale.get() > 1) g.mode = 'zoom'
        else if (Math.abs(dx) > Math.abs(dy)) g.mode = count > 1 ? 'swipe' : 'none'
        else if (dy > 0) {
          g.mode = 'pull'
          setPulling(true)
        } else g.mode = 'none'
      }
      if (g.mode === 'text') pick?.move(e.clientX, e.clientY)
      else if (g.mode === 'zoom') {
        const old = zoom.scale.get()
        const s = clamp(old * (before.d && now.d ? now.d / before.d : 1), 1, 6)
        const ax = now.x - size.w / 2
        const ay = now.y - size.h / 2
        zoom.to(s, (zoom.x.get() - (ax - (now.x - before.x))) * (s / old) + ax, (zoom.y.get() - (ay - (now.y - before.y))) * (s / old) + ay, false)
      } else if (g.mode === 'swipe') {
        g.track.push({ x: e.clientX, t: e.timeStamp })
        while (g.track.length > 2 && e.timeStamp - g.track[0].t > 100) g.track.shift()
        const p = g.from - dx / (size.w + SPACING)
        const max = count - 1
        // Past the first and the last it resists.
        position.set(p < 0 ? p * 0.3 : p > max ? max + (p - max) * 0.3 : clamp(p, g.from - 1, g.from + 1))
      } else if (g.mode === 'pull') pull.set(Math.max(0, dy))
    },
    onPointerUp: end,
    onPointerCancel: end,
  }
}

function Photo({ item, zoom, faces, words, chosen, size }: { item: Item; zoom: Zoom | null; faces: PhotoFace[]; words: Word[] | null; chosen: [number, number] | null; size: { w: number; h: number } }) {
  const [state, setState] = useState<'loading' | 'ready' | 'failed'>('loading')
  const [thumb, setThumb] = useState(true)
  const large = zoom?.close ?? false
  const [wide, setWide] = useState(false)
  useEffect(() => { if (large) setWide(true) }, [large])
  const still = useMotionValue(0)
  const one = useMotionValue(1)
  return (
    <motion.div className="slide" style={{ scale: zoom?.scale ?? one, x: zoom?.x ?? still, y: zoom?.y ?? still }}>
      {thumb && <img src={thumbUrl(item)} alt="" draggable={false} onError={() => setThumb(false)} />}
      <img src={previewUrl(item)} alt={item.name} draggable={false} onLoad={() => setState('ready')} onError={() => setState('failed')} style={{ opacity: state === 'ready' ? 1 : 0 }} />
      {wide && item.mime !== 'image/gif' && <img src={previewUrl(item, true)} alt="" draggable={false} />}
      {state === 'failed' && !thumb && <Broken item={item} />}
      <AnimatePresence>{faces.length > 0 && <Frames item={item} faces={faces} size={size} scale={zoom?.scale ?? one} />}</AnimatePresence>
      <AnimatePresence>{words && <Words item={item} words={words} chosen={chosen} size={size} />}</AnimatePresence>
    </motion.div>
  )
}

/** The browser can't read every format a phone or a camera writes: the original is always there to download. */
function Broken({ item }: { item: Item }) {
  return (
    <div className="column" style={{ alignItems: 'center', padding: 24, textAlign: 'center', position: 'relative' }}>
      <div className="t-title-m">{item.video ? 'Questo browser non riproduce il video' : 'Anteprima non disponibile'}</div>
      <Gap h={8} />
      <div className="t-body-m">Il file originale è al sicuro: scaricalo per aprirlo.</div>
    </div>
  )
}

function Movie({ item, active, chrome }: { item: Item; active: boolean; chrome: boolean }) {
  const video = useRef<HTMLVideoElement>(null)
  const [playing, setPlaying] = useState(false)
  const [position, setPosition] = useState(0)
  const [length, setLength] = useState(Math.max(1, item.duration))
  const [failed, setFailed] = useState(false)
  useEffect(() => { if (!active) video.current?.pause() }, [active])
  useEffect(() => {
    // Leaving the page or the app stops it; the source is released, or iPhone keeps downloading it.
    const el = video.current
    const pause = () => { if (document.hidden) el?.pause() }
    document.addEventListener('visibilitychange', pause)
    return () => {
      document.removeEventListener('visibilitychange', pause)
      el?.pause()
    }
  }, [])
  const play = () => {
    const el = video.current!
    if (el.paused) void el.play().catch(() => { /* onError tells it */ })
    else el.pause()
  }
  useEffect(() => {
    if (!active) return
    const onKey = (e: KeyboardEvent) => {
      if (e.key !== ' ' || (e.target as Element).closest('[role="button"], input')) return
      e.preventDefault()
      play()
    }
    addEventListener('keydown', onKey)
    return () => removeEventListener('keydown', onKey)
  }, [active])
  return (
    <>
      <video ref={video} src={active || playing ? fileUrl(item) : undefined} poster={thumbUrl(item)} playsInline preload="metadata"
        onPlay={() => setPlaying(true)} onPause={() => setPlaying(false)} onError={() => { if (video.current?.error) setFailed(true) }}
        onLoadedMetadata={(e) => { if (Number.isFinite(e.currentTarget.duration)) setLength(Math.max(1, e.currentTarget.duration * 1000)) }}
        onTimeUpdate={(e) => setPosition(e.currentTarget.currentTime * 1000)} />
      {failed ? <Broken item={item} /> : active && (chrome || !playing) && (
        <>
          <Bouncy onClick={play} press={0.9} label={playing ? 'Pausa' : 'Riproduci'} className="center"
            style={{ position: 'relative', width: 72, height: 72, borderRadius: '50%', background: 'linear-gradient(135deg, var(--primary), #ffcd32)', color: 'var(--on-primary)' }}>
            <Icon name={playing ? 'pause' : 'play_arrow'} size={38} />
          </Bouncy>
          {chrome && (
            <div className="row t-label-s" onPointerDown={(e) => e.stopPropagation()}
              style={{ position: 'absolute', bottom: 'calc(env(safe-area-inset-bottom) + 92px)', left: 20, right: 20, maxWidth: 620, margin: '0 auto', height: 48, padding: '0 16px', borderRadius: 99, background: '#12100cf0', border: '1px solid var(--line)' }}>
              {duration(position)}
              <input type="range" aria-label="Posizione" className="grow" min={0} max={length} step={100} value={Math.min(position, length)}
                style={{ margin: '0 12px', ['--at' as string]: `${(Math.min(position, length) / length) * 100}%` }}
                onChange={(e) => {
                  setPosition(Number(e.target.value))
                  video.current!.currentTime = Number(e.target.value) / 1000
                }} />
              {duration(length)}
            </div>
          )}
        </>
      )}
    </>
  )
}

function Details({ item }: { item: Item }) {
  const rows = useMemo<[IconName, string, string][]>(() => {
    const d = new Date(item.date)
    const day = d.toLocaleDateString('it-IT', { day: 'numeric', month: 'long', year: 'numeric' })
    const time = d.toLocaleTimeString('it-IT', { hour: '2-digit', minute: '2-digit' })
    return [
      ['badge', 'Nome', item.name],
      ...(item.place ? [['place', 'Luogo', item.place] as [IconName, string, string]] : []),
      ['folder', 'Album', albumOf(item)],
      ['event', 'Data', `${day} · ${time}`],
      ['aspect_ratio', 'Dimensioni', `${item.width ? `${item.width} × ${item.height}  ·  ` : ''}${bytes(item.size)}`],
      ['code', 'Formato', item.mime + (item.video ? ` · ${duration(item.duration)}` : '')],
    ]
  }, [item])
  return (
    <>
      <h2 className="t-headline-m">Dettagli</h2>
      <Gap h={16} />
      <div className="card column" style={{ padding: 18, gap: 16 }}>
        {rows.map(([icon, label, value]) => (
          <div key={label} className="row">
            <Icon name={icon} size={22} color={gold} />
            <div className="grow" style={{ paddingLeft: 14 }}>
              <div className="t-body-s">{label}</div>
              <div className="t-label-l" style={{ overflowWrap: 'anywhere', userSelect: 'text' }}>{value}</div>
            </div>
          </div>
        ))}
      </div>
    </>
  )
}
