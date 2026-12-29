import { useState } from 'react'
import { bytes, count, dayLabel, type Item } from '../../../shared/media.ts'
import { keepAll, set, similarOf, thumbUrl, toast, trash, useStore } from '../lib/store.ts'
import { Bouncy, Gap, gold, GoldButton, Icon } from '../components/ui.tsx'

const keyOf = (g: Item[]) => g.map((i) => i.id).sort((a, b) => a - b).join()

/** Photos almost the same, with the best one already chosen (Cleanup.kt). What leaves goes to the trash. */
export function Cleanup({ bottom }: { bottom: number }) {
  const groups = useStore(similarOf)
  const waiting = useStore((s) => s.all.reduce((n, i) => n + Number(!i.video && !i.look), 0))
  const total = useStore((s) => s.all.length)
  /** The choices that differ from the advice: for each group, what to keep. */
  const [choices, setChoices] = useState<Record<string, ReadonlySet<number>>>({})
  const keptOf = (g: Item[]) => choices[keyOf(g)] ?? new Set(g.filter((i, n) => n === 0 || i.favorite).map((i) => i.id))
  const leaving = groups.flatMap((g) => { const kept = keptOf(g); return g.filter((i) => !kept.has(i.id)) })
  const toggle = (g: Item[], i: Item) => {
    const kept = new Set(keptOf(g))
    if (!kept.delete(i.id)) kept.add(i.id)
    if (!kept.size) return toast('Tienine almeno una')
    setChoices({ ...choices, [keyOf(g)]: kept })
  }
  return (
    <div className="fill scroll" style={{ padding: `4px 20px ${bottom}px` }}>
      <div className="t-body-m" style={{ paddingBottom: 14 }}>
        {groups.length ? 'Scatti quasi uguali. Tengo la foto più nitida e grande, o le tue preferite: tocca una foto per cambiare idea.' : ''}
        {waiting > total / 50 && ` Sto ancora guardando ${count(waiting, 'foto', 'foto')}.`}
      </div>
      {groups.length > 1 && leaving.length > 0 && (
        <GoldButton icon="cleaning_services" text={`Tieni solo le migliori · libera ${bytes(leaving.reduce((n, i) => n + i.size, 0))}`} style={{ width: '100%', marginBottom: 14 }}
          onClick={() => set({ confirm: {
            title: 'Pulire tutti i gruppi?', button: 'Pulisci',
            text: `${count(leaving.length, 'foto va', 'foto vanno')} nel cestino, da ${count(groups.length, 'gruppo', 'gruppi')}. Per 30 giorni puoi ripensarci.`,
            run: () => trash(leaving),
          } })} />
      )}
      <div className="column" style={{ gap: 14 }}>
        {groups.map((g) => {
          const kept = keptOf(g)
          const out = g.filter((i) => !kept.has(i.id))
          return (
            <section key={keyOf(g)} className="card" style={{ padding: 14, contentVisibility: 'auto', containIntrinsicSize: 'auto 260px' }} aria-label={`${g.length} foto simili`}>
              <div className="row">
                <div className="grow">
                  <div className="t-title-m">{count(g.length, 'foto simile', 'foto simili')}</div>
                  <div className="t-body-s">{dayLabel(g[0].date)}</div>
                </div>
                <Bouncy onClick={() => set({ viewer: { items: g, index: 0 }, closing: false })} label="Confronta a schermo intero" className="row" style={{ gap: 6, padding: 8, color: gold }}>
                  <Icon name="aspect_ratio" size={20} /><span className="t-label-l">Confronta</span>
                </Bouncy>
              </div>
              <div className="similar">
                {g.map((i, n) => {
                  const stays = kept.has(i.id)
                  return (
                    <Bouncy key={i.id} onClick={() => toggle(g, i)} press={0.95} label={`${i.name}: ${stays ? 'da tenere' : 'da eliminare'}${n === 0 ? ', la migliore' : ''}`} className={stays ? 'on' : ''}>
                      <img className="cover" data-tile={i.id} src={thumbUrl(i)} alt="" loading="lazy" draggable={false} />
                      <span className="mark"><Icon name={stays ? 'check' : 'delete_outline'} size={16} /></span>
                      {n === 0 && <span className="best t-label-s"><Icon name="star" size={13} />Migliore</span>}
                    </Bouncy>
                  )
                })}
              </div>
              <div className="row" style={{ gap: 10 }}>
                <GoldButton text="Tieni tutte" filled={false} dense style={{ flex: 1 }} onClick={() => keepAll(g)} />
                <GoldButton text={out.length ? `Elimina ${out.length}` : 'Elimina'} danger dense disabled={!out.length} style={{ flex: 1 }} onClick={() => trash(out)} />
              </div>
            </section>
          )
        })}
      </div>
      {!groups.length && (
        <div className="column" style={{ alignItems: 'center', padding: '60px 20px', textAlign: 'center' }}>
          <Icon name="cleaning_services" size={46} color={gold} />
          <Gap h={18} />
          <div className="t-headline-s">Niente da pulire</div>
          <Gap h={8} />
          <div className="t-body-m">Quando fai più scatti della stessa cosa, o salvi due volte la stessa foto, li trovi qui insieme.</div>
        </div>
      )}
    </div>
  )
}
