import { useEffect, useState } from 'react'
import { count, type Item } from '../../../shared/media.ts'
import { VAULT, set, toast, useStore } from '../lib/store.ts'
import { addBody, bodyKey, canUseBody, changePin, destroy, eraseProtected, guard, hasBody, lock, open, protect, removeBody, setUp, unprotect, type Key } from '../lib/vault.ts'
import { Action, Appear, danger, Dialog, Field, Gap, gold, GoldButton, Icon, OptionRow, ProgressLine, Sheet } from '../components/ui.tsx'
import { Timeline } from './Timeline.tsx'

const NOTHING: Item[] = []
const message = (e: unknown) => ((e as Error).name === 'NotAllowedError' ? 'Impronta o volto non confermati' : (e as Error).message)

/** The protected section (Vault.kt): closed until the PIN, the fingerprint or the face. */
export function Protected({ bottom }: { bottom: number }) {
  const items = useStore((s) => s.vault)
  const exists = useStore((s) => s.protection)
  useEffect(guard, [])
  if (items) return <Timeline route={{ tab: 1, folder: VAULT }} source={items} bottom={bottom} />
  return (
    <div className="fill scroll column" style={{ alignItems: 'center', justifyContent: 'safe center', padding: `24px 24px ${bottom}px` }}>
      <Appear index={0}><div className="card center" style={{ width: 104, height: 104, borderRadius: 28 }}><Icon name="lock" size={46} color={gold} /></div></Appear>
      <Gap h={22} />
      <div style={{ width: '100%', maxWidth: 360 }}>{exists ? <Unlock title="Sezione protetta" enter={open} /> : <SetUp />}</div>
    </div>
  )
}

function useForm() {
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const run = async (work: () => Promise<unknown>) => {
    if (busy) return
    setBusy(true)
    setError(null)
    try { await work() } catch (e) { setError(message(e)) }
    setBusy(false)
  }
  return { error: error && <div className="t-body-m" role="alert" style={{ color: danger, textAlign: 'center' }}>{error}</div>, busy, run, setError }
}

const Pin = ({ value, onChange, label, autoFocus, onDone }: { value: string; onChange: (v: string) => void; label: string; autoFocus?: boolean; onDone?: () => void }) =>
  <Field value={value} onChange={(v) => onChange(v.replace(/\D/g, '').slice(0, 12))} placeholder={label} type="password" numeric autoFocus={autoFocus} onDone={onDone} />

/** The way in: PIN, or the fingerprint or face of this device. */
export function Unlock({ title, enter, detail, button = 'Apri' }: { title: string; detail?: string; button?: string; enter: (key: Key) => Promise<void> }) {
  const [pin, setPin] = useState('')
  const [body, setBody] = useState(false)
  const [lost, setLost] = useState(false)
  const { error, busy, run } = useForm()
  useEffect(() => { hasBody().then(setBody, () => setBody(false)) }, [])
  const submit = () => void run(async () => { const typed = pin; setPin(''); await enter({ pin: typed }) })
  return (
    <div className="column" style={{ gap: 12 }}>
      <h2 className="t-headline-s" style={{ textAlign: 'center' }}>{title}</h2>
      {detail && <div className="t-body-m" style={{ textAlign: 'center' }}>{detail}</div>}
      <Pin value={pin} onChange={setPin} label="PIN" autoFocus={!body} onDone={submit} />
      {error}
      <GoldButton text={busy ? 'Un momento…' : button} icon="lock_open" disabled={busy || pin.length < 6} onClick={submit} />
      {body && <GoldButton text="Usa impronta o volto" icon="fingerprint" filled={false} disabled={busy} onClick={() => void run(async () => enter(await bodyKey()))} />}
      <Plain />
      <GoldButton text="PIN dimenticato?" filled={false} dense onClick={() => setLost(true)} />
      <Dialog open={lost} close={() => setLost(false)} label="PIN dimenticato"><Destroy close={() => setLost(false)}
        text="Il PIN non si può recuperare: senza, le foto protette non le apre nessuno, nemmeno chi gestisce il server. Puoi solo ricominciare: la sezione e tutto quello che contiene vengono eliminati per sempre." /></Dialog>
    </div>
  )
}

/** Over plain HTTP the PIN and the photos cross the network as they are. */
const Plain = () => (isSecureContext ? null : <div className="t-body-s" style={{ textAlign: 'center' }}>Questa pagina non è in HTTPS: chi controlla la tua rete può leggere il PIN. Meglio aprirla dall’indirizzo sicuro.</div>)

function NewPin({ button, save, before }: { button: string; save: (pin: string) => Promise<unknown>; before?: React.ReactNode }) {
  const [pin, setPin] = useState('')
  const [again, setAgain] = useState('')
  const { error, busy, run, setError } = useForm()
  const submit = () => (pin !== again ? setError('I due PIN non coincidono') : void run(() => save(pin)))
  return (
    <div className="column" style={{ gap: 12 }}>
      {before}
      <Pin value={pin} onChange={setPin} label="Nuovo PIN, da 6 a 12 cifre" />
      <Pin value={again} onChange={setAgain} label="Ripeti il PIN" onDone={submit} />
      {error}
      <GoldButton text={busy ? 'Un momento…' : button} icon="lock" disabled={busy || pin.length < 6} onClick={submit} />
    </div>
  )
}

function SetUp() {
  return (
    <NewPin button="Attiva la sezione protetta" save={async (pin) => { await setUp(pin); toast('Sezione protetta attiva') }} before={(
      <>
        <h2 className="t-headline-s" style={{ textAlign: 'center' }}>Sezione protetta</h2>
        <div className="t-body-m" style={{ textAlign: 'center' }}>Le foto e i video che metti qui spariscono dalla galleria e vengono cifrati sul server. Si aprono solo con il PIN, o con l’impronta e il volto dei dispositivi che scegli tu.</div>
        <div className="t-body-m" style={{ textAlign: 'center', color: gold }}>Se dimentichi il PIN non c’è modo di recuperarle.</div>
        <Plain />
      </>
    )} />
  )
}

/** Everything inside goes away: it takes the password of the account. */
function Destroy({ text, close }: { text: string; close: () => void }) {
  const [password, setPassword] = useState('')
  const { error, busy, run } = useForm()
  return (
    <div className="column" style={{ gap: 12 }}>
      <h2 className="t-headline-s">Eliminare la sezione protetta?</h2>
      <div className="t-body-m">{text}</div>
      <Field value={password} onChange={setPassword} placeholder="Password del tuo account" type="password" autoComplete="current-password" />
      {error}
      <div className="row" style={{ gap: 10 }}>
        <GoldButton text="Annulla" filled={false} dense style={{ flex: 1 }} onClick={close} />
        <GoldButton text="Elimina tutto" danger dense disabled={busy || !password} style={{ flex: 1 }} onClick={() => void run(async () => { await destroy(password); close(); toast('Sezione protetta eliminata') })} />
      </div>
    </div>
  )
}

/** Over the whole window, like the options of the app. */
export function ProtectedOptions() {
  const shown = useStore((s) => s.vaultOptions)
  const [page, setPage] = useState<'pin' | 'destroy' | null>(null)
  const [current, setCurrent] = useState('')
  const [body, setBody] = useState<boolean | null>(null)
  const close = () => { set({ vaultOptions: false }); setPage(null); setCurrent('') }
  useEffect(() => { if (shown) void canUseBody().then(async (can) => setBody(can ? await hasBody() : null)).catch(() => setBody(null)) }, [shown])
  const toggle = async () => {
    try {
      await (body ? removeBody() : addBody())
      setBody(!body)
      toast(body ? 'Ora serve sempre il PIN' : 'Impronta o volto attivi su questo dispositivo')
    } catch (e) { toast(message(e)) }
  }
  return (
    <>
      <Sheet open={shown} close={close} label="Opzioni della sezione protetta">
        <h2 className="t-headline-m">Sezione protetta</h2>
        <Gap h={16} />
        <div className="card">
          {body != null && <><OptionRow icon="fingerprint" title={body ? 'Togli impronta o volto' : 'Apri con impronta o volto'} detail={body ? 'Attivi su questo dispositivo' : 'Solo su questo dispositivo. Il PIN continua a valere.'} onClick={() => void toggle()} /><div className="line" /></>}
          <OptionRow icon="edit" title="Cambia PIN" detail="Chiude la sezione su tutti gli altri dispositivi" onClick={() => setPage('pin')} />
          <div className="line" />
          <OptionRow icon="delete_forever" title="Elimina la sezione protetta" detail="Prima riporta in galleria quello che vuoi tenere" onClick={() => setPage('destroy')} />
        </div>
      </Sheet>
      <Dialog open={page === 'pin'} close={() => setPage(null)} label="Cambia PIN">
        <NewPin button="Cambia PIN" save={async (pin) => { await changePin(current, pin); close(); toast('PIN cambiato') }}
          before={<><h2 className="t-headline-s">Cambia PIN</h2><Pin value={current} onChange={setCurrent} label="PIN attuale" /></>} />
      </Dialog>
      <Dialog open={page === 'destroy'} close={() => setPage(null)} label="Elimina la sezione protetta"><Destroy close={close} text="La sezione e tutto quello che contiene vengono eliminati per sempre, su ogni dispositivo." /></Dialog>
    </>
  )
}

export function ProtectedActions({ items }: { items: () => Item[] }) {
  return (
    <>
      <Action icon="lock_open" label="Togli da qui" color={gold} onClick={() => unprotect(items())} />
      <Action icon="delete_forever" label="Elimina per sempre" color={danger} onClick={() => eraseProtected(items())} />
    </>
  )
}

/** Photos of the gallery on their way in: the section opens only for the time it takes. */
export function Protecting() {
  const list = useStore((s) => s.protecting)
  const [last, setLast] = useState(NOTHING)
  const [done, setDone] = useState<number | null>(null)
  if (list && list !== last) setLast(list)
  const close = () => { if (done == null) set({ protecting: null }) }
  const enter = async (key: Key) => {
    await open(key, false)
    try {
      await protect(last, setDone)
      toast(count(last.length, 'elemento protetto', 'elementi protetti'))
      set({ protecting: null, selection: new Set() })
    } finally {
      setDone(null)
      await lock()
    }
  }
  return (
    <Dialog open={list != null} close={close} label="Proteggi">
      {done != null && <><h2 className="t-headline-s">Metto al sicuro {done + 1} di {last.length}</h2><Gap h={16} /><ProgressLine value={done / last.length} /></>}
      <div style={{ display: done == null ? undefined : 'none' }}>
        <Unlock title={`Proteggere ${count(last.length, 'elemento', 'elementi')}?`} enter={enter}
          button="Proteggi" detail="Quello che proteggi sparisce dalla galleria, dagli album e dai file del server, e si ritrova solo nella sezione protetta. Le copie sul telefono o altrove restano dove sono." />
      </div>
    </Dialog>
  )
}
