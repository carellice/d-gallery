import { useEffect, useRef, useState, type CSSProperties, type ReactNode } from 'react'
import { AnimatePresence, motion, useDragControls, type MotionStyle } from 'framer-motion'
import { uiIcons } from '../lib/icons.gen.ts'
import { still } from './clock.ts'
import { ease, enterDefault, spring, tween } from './motion.ts'

export type IconName = keyof typeof uiIcons
export const muted = 'var(--muted)', gold = 'var(--primary)', danger = 'var(--error)'

export function Icon({ name, size = 24, color, style }: { name: IconName; size?: number; color?: string; style?: CSSProperties }) {
  return (
    <svg width={size} height={size} viewBox="0 0 24 24" fill={color ?? 'currentColor'} style={{ display: 'block', flexShrink: 0, ...style }}
      aria-hidden dangerouslySetInnerHTML={{ __html: uiIcons[name] }} />
  )
}

/** Compose's default long press timeout. */
const LONG_PRESS_MS = 400

/** Modifier.press (Ui.kt): shrinks to [press] under the finger and comes back with a bounce. Optional long press. */
export function Bouncy({ onClick, onLongPress, children, className, style, label, disabled, press = 0.94 }: {
  onClick: () => void
  onLongPress?: () => void
  children?: ReactNode
  className?: string
  style?: MotionStyle
  label?: string
  disabled?: boolean
  press?: number
}) {
  const [pressed, setPressed] = useState(false)
  const timer = useRef<ReturnType<typeof setTimeout> | null>(null)
  const longFired = useRef(false)
  const start = useRef({ x: 0, y: 0 })
  const stop = () => {
    if (timer.current) clearTimeout(timer.current)
    timer.current = null
    setPressed(false)
  }
  return (
    <motion.div
      role="button"
      tabIndex={disabled ? -1 : 0}
      aria-label={label}
      className={className}
      style={{ cursor: 'pointer', ...style }}
      animate={{ scale: pressed ? press : 1 }}
      transition={pressed ? spring(1, 900) : spring(0.42, 380)}
      onPointerDown={(e) => {
        // The innermost pressable takes the touch, like Compose consumes it.
        e.stopPropagation()
        if (e.button !== 0 || disabled) return
        start.current = { x: e.clientX, y: e.clientY }
        longFired.current = false
        setPressed(true)
        if (onLongPress) {
          timer.current = setTimeout(() => {
            longFired.current = true
            try { navigator.vibrate?.(25) } catch { /* not supported */ }
            onLongPress()
          }, LONG_PRESS_MS)
        }
      }}
      onPointerMove={(e) => {
        if (pressed && Math.hypot(e.clientX - start.current.x, e.clientY - start.current.y) > 8) stop()
      }}
      onPointerUp={(e) => {
        e.stopPropagation()
        const fire = pressed && !longFired.current
        stop()
        if (fire) onClick()
      }}
      onPointerCancel={stop}
      onPointerLeave={stop}
      onContextMenu={(e) => { if (onLongPress) e.preventDefault() }}
      onKeyDown={(e) => {
        if (e.key === 'Enter' || e.key === ' ') {
          e.preventDefault()
          onClick()
        }
      }}
    >
      {children}
    </motion.div>
  )
}

/** Tasto tondo da 48dp con cerchio visibile da 42 (Ui.kt Tool). */
export function Tool({ icon, label, color, onClick }: { icon: IconName; label: string; color?: string; onClick: () => void }) {
  return (
    <Bouncy onClick={onClick} label={label} press={0.88} className="tool center" style={{ width: 48, height: 48, flexShrink: 0 }}>
      <div className="center"><Icon name={icon} size={21} color={color} /></div>
    </Bouncy>
  )
}

/** Icon with its name under it, for the bars at the bottom (Ui.kt Action). */
export function Action({ icon, label, color, scale = 1, onClick }: { icon: IconName; label: string; color?: string; scale?: number; onClick: () => void }) {
  return (
    <Bouncy onClick={onClick} press={0.9} label={label} className="action" style={{ color }}>
      <motion.div animate={{ scale }} transition={spring(0.32, 360)}><Icon name={icon} /></motion.div>
      <span className="t-label-s">{label}</span>
    </Bouncy>
  )
}

export function Chip({ text, active, style, onClick }: { text: string; active: boolean; style?: MotionStyle; onClick: () => void }) {
  return <Bouncy onClick={onClick} press={0.92} className={`chip t-label-l ${active ? 'on' : ''}`} style={style}>{text}</Bouncy>
}

export function GoldButton({ text, icon, filled = true, dense, danger, disabled, style, onClick }: {
  text: string; icon?: IconName; filled?: boolean; dense?: boolean; danger?: boolean; disabled?: boolean; style?: MotionStyle; onClick: () => void
}) {
  return (
    <Bouncy onClick={onClick} press={0.95} disabled={disabled} className={`btn ${filled ? '' : 'ghost'} ${dense ? 'small' : ''} ${danger ? 'danger' : ''}`}
      style={{ ...style, opacity: disabled ? 0.4 : 1 }}>
      {icon && <Icon name={icon} size={20} />}
      <span className="ellipsis">{text}</span>
    </Bouncy>
  )
}

export const Pill = ({ text }: { text: string }) => <div className="pill t-label-s">{text}</div>

export function ProgressLine({ value, accent = gold, style }: { value: number; accent?: string; style?: CSSProperties }) {
  return (
    <div style={{ width: '100%', height: 4, borderRadius: 2, background: 'var(--surface-higher)', overflow: 'hidden', ...style }}>
      <div style={{ width: `${Math.min(Math.max(value, 0), 1) * 100}%`, height: 4, borderRadius: 2, background: accent }} />
    </div>
  )
}

const seen = new WeakSet<Element>()
let observer: IntersectionObserver | null = null

function appearObserver() {
  observer ??= new IntersectionObserver((entries) => {
    for (const e of entries) {
      if (!e.isIntersecting) continue
      const el = e.target as HTMLElement
      observer!.unobserve(el)
      seen.add(el)
      el.style.animation = `appear 620ms var(--ease-letter) ${el.dataset.delay ?? 0}ms both`
    }
  })
  return observer
}

/** Modifier.reveal: the first rows come in one after the other from below, when they first reach the screen. */
export function Appear({ index, children, className, style }: { index: number; children: ReactNode; className?: string; style?: CSSProperties }) {
  const ref = useRef<HTMLDivElement>(null)
  const animated = index <= 14 && !still
  useEffect(() => {
    const el = ref.current!
    if (!animated || seen.has(el)) return
    const o = appearObserver()
    o.observe(el)
    return () => o.unobserve(el)
  }, [animated])
  return (
    <div ref={ref} data-delay={Math.min(index, 10) * 55} className={`${animated ? 'appear' : ''} ${className ?? ''}`} style={style}>
      {children}
    </div>
  )
}

const drawn = new Set<string>()

/** Title with [word] underlined by hand; golden when the title has other words (Ui.kt Headline). */
export function Headline({ text, word, className, center }: { text: string; word: string; className: string; center?: boolean }) {
  const [known] = useState(() => drawn.has(text))
  useEffect(() => { drawn.add(text) }, [text])
  const at = text.indexOf(word)
  return (
    <h1 className={className} style={{ textAlign: center ? 'center' : undefined, paddingBottom: 4 }}>
      {text.slice(0, at)}
      <span style={{ position: 'relative', display: 'inline-block', color: word === text ? undefined : gold }}>
        {word}
        <motion.svg viewBox="0 0 100 10" preserveAspectRatio="none" aria-hidden
          initial={known ? false : { clipPath: 'inset(-6px 102% -6px -2%)' }}
          animate={{ clipPath: 'inset(-6px -2% -6px -2%)' }}
          transition={tween(720, ease.reveal, 320)}
          style={{ position: 'absolute', left: 0, bottom: -4, width: '100%', height: 10, overflow: 'visible' }}>
          <path d="M0 9 C 30 5, 70 7, 100 6" fill="none" stroke="var(--primary-strong)" strokeWidth={3} strokeLinecap="round" vectorEffect="non-scaling-stroke" />
        </motion.svg>
      </span>
      {text.slice(at + word.length)}
    </h1>
  )
}

export const Logo = ({ size }: { size: number }) =>
  <img src="/icon-192.png" alt="" width={size} height={size} style={{ display: 'block', borderRadius: size * 0.27, flexShrink: 0 }} />

/** Wide card with an icon, a title and a line under it (Grid.kt Shelf). */
export function Shelf({ icon, title, detail, open }: { icon: IconName; title: string; detail: string; open?: () => void }) {
  const inside = (
    <>
      <Icon name={icon} size={26} color={gold} />
      <div className="grow" style={{ paddingLeft: 14 }}>
        <div className="t-title-m">{title}</div>
        <div className="t-body-s" style={{ paddingTop: 2 }}>{detail}</div>
      </div>
      {open && <Icon name="chevron_right" size={20} color={muted} />}
    </>
  )
  const style = { padding: '14px 16px', borderRadius: 22 }
  return open ? <Bouncy onClick={open} press={0.97} className="card row" style={style}>{inside}</Bouncy> : <div className="card row" style={style}>{inside}</div>
}

/** Row of the options: icon, name, detail (Ui.kt OptionRow). */
export function OptionRow({ icon, title, detail, onClick }: { icon: IconName; title: string; detail?: string; onClick?: () => void }) {
  const inside = (
    <>
      <Icon name={icon} size={22} color={gold} />
      <div className="grow">
        <div className="t-label-l">{title}</div>
        {detail && <div className="t-body-s" style={{ overflowWrap: 'anywhere' }}>{detail}</div>}
      </div>
      {onClick && <Icon name="chevron_right" size={20} color={muted} />}
    </>
  )
  return onClick ? <Bouncy onClick={onClick} press={0.97} className="option">{inside}</Bouncy> : <div className="option">{inside}</div>
}

/** ModalBottomSheet: rises from the bottom, closes with a tap outside or dragging the handle down. */
export function Sheet({ open, close, label, children }: { open: boolean; close: () => void; label: string; children: ReactNode }) {
  const drag = useDragControls()
  return (
    <AnimatePresence>
      {open && (
        <div className="fill" style={{ zIndex: 30 }} role="dialog" aria-modal aria-label={label} key="sheet">
          <motion.div className="scrim" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={tween(260)} onClick={close} />
          <motion.div
            className="column"
            initial={{ y: '100%' }} animate={{ y: 0 }} exit={{ y: '100%' }} transition={tween(380, ease.reveal)}
            drag="y" dragListener={false} dragControls={drag} dragConstraints={{ top: 0, bottom: 0 }} dragElastic={{ top: 0, bottom: 1 }}
            onDragEnd={(_, i) => { if (i.offset.y > 120 || i.velocity.y > 500) close() }}
            style={{ position: 'absolute', bottom: 0, left: 0, right: 0, margin: '0 auto', maxWidth: 640, maxHeight: '92%', background: 'var(--bg-elevated)', borderRadius: '28px 28px 0 0' }}
          >
            <div className="center" style={{ height: 36, flexShrink: 0, touchAction: 'none', cursor: 'grab' }} onPointerDown={(e) => drag.start(e)}>
              <div style={{ width: 32, height: 4, borderRadius: 2, background: 'var(--line-strong)' }} />
            </div>
            <div className="scroll" style={{ padding: '0 20px calc(env(safe-area-inset-bottom) + 22px)' }}>{children}</div>
          </motion.div>
        </div>
      )}
    </AnimatePresence>
  )
}

/** Question in the middle of the screen. */
export function Dialog({ open, close, label, children }: { open: boolean; close: () => void; label: string; children: ReactNode }) {
  return (
    <AnimatePresence>
      {open && (
        <div className="fill center" style={{ zIndex: 40, padding: 24 }} role="alertdialog" aria-modal aria-label={label} key="dialog">
          <motion.div className="scrim" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={tween(200)} onClick={close} />
          <motion.div className="card" initial={{ opacity: 0, scale: 0.92 }} animate={{ opacity: 1, scale: 1 }} exit={{ opacity: 0, scale: 0.96 }} transition={enterDefault}
            style={{ position: 'relative', width: '100%', maxWidth: 420, padding: 22 }}>
            {children}
          </motion.div>
        </div>
      )}
    </AnimatePresence>
  )
}

/** [Store.toast] clears itself, see App.tsx. */
export function Toast({ text, bottom }: { text: string | null; bottom: number }) {
  const last = useRef('')
  if (text != null) last.current = text
  return (
    <div className="toast-anchor" role="status" style={{ padding: `0 20px calc(env(safe-area-inset-bottom) + ${bottom}px)` }}>
      <AnimatePresence>
        {text != null && (
          <motion.div
            className="t-label-l"
            initial={{ y: 60, opacity: 0 }}
            animate={{ y: 0, opacity: 1, transition: { y: spring(0.7, 400), opacity: enterDefault } }}
            exit={{ y: 60, opacity: 0, transition: enterDefault }}
            style={{ background: 'var(--surface-higher)', border: '1px solid var(--line-strong)', borderRadius: 18, padding: '12px 18px', textAlign: 'center' }}
          >
            {last.current}
          </motion.div>
        )}
      </AnimatePresence>
    </div>
  )
}

/** Text field: golden border on focus; with [icon] it is a search field and the X empties it. */
export function Field({ value, onChange, placeholder, type = 'text', autoComplete = 'off', icon, autoFocus, numeric, onDone }: {
  value: string; onChange: (v: string) => void; placeholder: string; type?: string; autoComplete?: string; icon?: IconName; autoFocus?: boolean; numeric?: boolean; onDone?: () => void
}) {
  return (
    <div className="field">
      {icon && <Icon name={icon} size={22} />}
      <input
        value={value}
        onChange={(e) => onChange(e.target.value)}
        onKeyDown={(e) => {
          if (e.key !== 'Enter' || !onDone) return
          e.preventDefault()
          onDone()
        }}
        placeholder={placeholder}
        aria-label={placeholder}
        type={type}
        inputMode={numeric ? 'numeric' : undefined}
        autoFocus={autoFocus}
        autoComplete={autoComplete}
        autoCapitalize="none"
        spellCheck={false}
        enterKeyHint={icon ? 'search' : 'done'}
      />
      <AnimatePresence>
        {icon && value !== '' && (
          <motion.div initial={{ scale: 0, opacity: 0 }} animate={{ scale: 1, opacity: 1 }} exit={{ scale: 0, opacity: 0 }} transition={enterDefault} style={{ marginRight: -8 }}>
            <Bouncy onClick={() => onChange('')} label="Cancella" className="center" style={{ width: 40, height: 40 }}><Icon name="close" size={20} color={muted} /></Bouncy>
          </motion.div>
        )}
      </AnimatePresence>
    </div>
  )
}

export const Gap = ({ h }: { h: number }) => <div style={{ height: h, flexShrink: 0 }} />
