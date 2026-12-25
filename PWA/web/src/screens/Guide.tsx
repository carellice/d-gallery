import { useEffect, useState } from 'react'
import { animate, AnimatePresence, motion } from 'framer-motion'
import { finishIntro } from '../lib/store.ts'
import { Gap, GoldButton, Headline, Icon, Logo, Tool } from '../components/ui.tsx'
import { Aurora } from '../components/Aurora.tsx'
import { ease, easeFastOutSlowIn, tween } from '../components/motion.ts'

const lessons: [title: string, gold: string, copy: string][] = [
  ['Ogni giorno, una storia', 'storia', 'In Galleria trovi foto e video in ordine di scatto, quelli del telefono e quelli rimasti solo sul server. Scegli Foto o Video per filtrarli. Allarga due dita sulla griglia per ingrandire le miniature.'],
  ['Un tocco per aprire', 'tocco', 'Scorri di lato per sfogliare. Tocca due volte una foto per ingrandirla e trascinala in basso per chiuderla. Per un video premi Play.'],
  ['I ricordi da tenere', 'ricordi', 'In Album trovi cartelle e ricordi. Tocca il cuore per aggiungere una foto ai Preferiti. Tieni premuta una miniatura per selezionare e condividere più elementi.'],
]

/** First opening, and "Rivedi la guida" (Guide.kt). */
export function Guide() {
  const [[page, dir], setPage] = useState([0, 1])
  const last = page === lessons.length - 1
  const go = (to: number) => setPage([to, to > page ? 1 : -1])
  const [title, gold, copy] = lessons[page]
  return (
    <div className="fill" style={{ zIndex: 35, background: 'var(--bg)' }} role="dialog" aria-modal aria-label="Guida">
      <Aurora />
      <div className="fill column status-pad nav-pad" style={{ maxWidth: 940, margin: '0 auto', paddingLeft: 20, paddingRight: 20 }}>
        <div className="row" style={{ height: 64, flexShrink: 0 }}>
          <Logo size={36} />
          <div className="grow t-title-l" style={{ paddingLeft: 12 }}>D Gallery</div>
          {!last && <GoldButton text="Salta" filled={false} dense onClick={finishIntro} />}
        </div>
        <div className="grow" style={{ position: 'relative', overflow: 'clip' }}>
          <AnimatePresence initial={false} custom={dir}>
            <motion.div key={page} className="fill scroll guide" custom={dir} initial="enter" animate="center" exit="exit"
              variants={{ enter: (d: number) => ({ x: `${d * 100}%` }), center: { x: 0 }, exit: (d: number) => ({ x: `${d * -100}%` }) }} transition={tween(420, ease.reveal)}
              drag="x" dragDirectionLock dragConstraints={{ left: 0, right: 0 }} dragElastic={0.6}
              onDragEnd={(_, i) => {
                if (i.offset.x < -60 && !last) go(page + 1)
                if (i.offset.x > 60 && page > 0) go(page - 1)
              }}>
              <Illustration page={page} />
              <div style={{ maxWidth: 430, padding: '0 6px', textAlign: 'center' }}>
                <Headline text={title} word={gold} className="t-display-m" center />
                <Gap h={18} />
                <div className="t-body-l">{copy}</div>
              </div>
            </motion.div>
          </AnimatePresence>
        </div>
        <div className="row" style={{ padding: '14px 0' }}>
          {page > 0 && <Tool icon="arrow_back" label="Indietro" onClick={() => go(page - 1)} />}
          <div className="row grow" style={{ gap: 6, paddingLeft: page > 0 ? 12 : 0 }} role="img" aria-label={`Passaggio ${page + 1} di 3`}>
            {lessons.map((_, i) => <div key={i} style={{ width: i === page ? 26 : 8, height: 8, borderRadius: 4, background: i === page ? 'var(--primary)' : 'var(--surface-higher)', transition: 'width 300ms var(--ease-reveal), background-color 300ms' }} />)}
          </div>
          <GoldButton text={last ? 'Inizia' : 'Avanti'} icon={last ? 'check' : undefined} style={{ minWidth: 132 }} onClick={() => (last ? finishIntro() : go(page + 1))} />
        </div>
      </div>
    </div>
  )
}

const skies = [['#6B4E1C', '#FFD98A', '#7A4A12', '#2A1A08'], ['#8A3E1E', '#FFB45C', '#6E2C14', '#26100A'], ['#2B2417', '#B98A3A', '#3B2E17', '#120E07'], ['#B8862B', '#FFF0AD', '#8C6420', '#3A290C']]

/** Four small landscapes that open like a hand of cards (Guide.kt Illustration). */
function Illustration({ page }: { page: number }) {
  const [clock, setClock] = useState(0)
  useEffect(() => {
    const c = animate(0, 1, { ...tween(1700, 'linear'), onUpdate: setClock })
    return () => c.stop()
  }, [])
  const phase = (start: number, span: number) => easeFastOutSlowIn(Math.min(1, Math.max(0, (clock - start) / span)))
  const spread = phase(0.19, 0.64)
  const pop = phase(0.53, 0.44)
  return (
    <div className="center" style={{ position: 'relative', width: '100%', maxWidth: 390, aspectRatio: '1.28', flexShrink: 0 }} aria-hidden>
      {Array.from({ length: page === 0 ? 4 : 3 }, (_, i) => {
        const sky = skies[(i + page) % skies.length]
        const enter = phase(i * 0.08, 0.52)
        const fan = page === 1 ? 1 - spread : spread
        const x = page === 0 ? (i % 2 ? 1 : -1) * 52 * spread : (i - 1) * 21 * fan
        const y = page === 0 ? (i < 2 ? -1 : 1) * 52 * spread : 0
        const turn = page === 0 ? (i - 1.5) * 12 * (1 - spread) : (i - 1) * 14 * fan
        const scale = 0.74 + enter * 0.26 + (page === 1 && i === 2 ? spread * 0.32 : 0)
        const hill = (layer: number) => {
          const top = 80 * (0.55 + layer * 0.2)
          const wave = 80 * ((layer + i) % 2 === 0 ? 0.25 : -0.28)
          return `M0 ${top} C35 ${top + wave} 60 ${top - wave} 100 ${top} V80 H0 Z`
        }
        return (
          <div key={i} className="card" style={{ position: 'absolute', width: page === 0 ? '36%' : '64%', aspectRatio: page === 0 ? '1.1' : '1.25', padding: 5, borderRadius: 20, opacity: enter, transform: `translate(${x}%, ${y}%) rotate(${turn}deg) scale(${scale})` }}>
            <svg viewBox="0 0 100 80" preserveAspectRatio="none" style={{ width: '100%', height: '100%', borderRadius: 15, display: 'block' }}>
              <defs><linearGradient id={`sky${page}${i}`} x2="0" y2=".72"><stop stopColor={sky[0]} /><stop offset="1" stopColor={sky[1]} /></linearGradient></defs>
              <rect width="100" height="80" fill={`url(#sky${page}${i})`} />
              <circle r="11.2" cx={100 * (0.25 + i * 0.15)} cy={80 * (0.52 - 0.24 * phase(0.18, 0.8))} fill="#FFF1C0" />
              <path d={hill(0)} fill={sky[2]} /><path d={hill(1)} fill={sky[3]} />
            </svg>
          </div>
        )
      })}
      {page !== 0 && (
        <div className="center" style={{ position: 'absolute', bottom: page === 2 ? 0 : undefined, width: 66, height: 66, borderRadius: '50%', color: 'var(--on-primary)', background: 'linear-gradient(135deg, var(--primary), #ffcd32)', opacity: pop, transform: `scale(${pop + 0.19 * Math.sin(pop * Math.PI)})` }}>
          <Icon name={page === 2 ? 'favorite' : 'play_arrow'} size={36} />
        </div>
      )}
    </div>
  )
}
