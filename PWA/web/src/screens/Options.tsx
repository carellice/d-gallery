import { useState, type ReactNode } from 'react'
import { AnimatePresence, motion } from 'framer-motion'
import { bytes, count } from '../../../shared/media.ts'
import { api } from '../lib/api.ts'
import { forgetCache, forgetFaces, navigate, refresh, set, setColumns, setSession, toast, useStore, VAULT } from '../lib/store.ts'
import { lock } from '../lib/vault.ts'
import { pickFiles } from '../lib/upload.ts'
import { applyUpdate, checkUpdate } from '../lib/update.ts'
import { Bouncy, Chip, danger, Field, Gap, GoldButton, Icon, Logo, OptionRow, Sheet } from '../components/ui.tsx'
import { enterDefault } from '../components/motion.ts'

const RELEASES = 'https://github.com/carellice/d-gallery/releases/latest'
const Line = () => <div className="line" />

/** Options (Ui.kt Options), plus what only the web app has: the folder on the server and the account. */
export function Options() {
  const open = useStore((s) => s.options)
  const close = () => set({ options: false })
  return <Sheet open={open} close={close} label="Opzioni"><Content close={close} /></Sheet>
}

function Content({ close }: { close: () => void }) {
  const s = useStore((x) => x)
  const [form, setForm] = useState<'password' | 'delete' | null>(null)
  const [check, setCheck] = useState<'idle' | 'checking' | 'done'>('idle')
  const [scanning, setScanning] = useState(false)
  const scan = async () => {
    if (scanning) return
    setScanning(true)
    try {
      await api('/api/scan', { method: 'POST' })
      await refresh()
      toast('Cartella riletta')
    } catch (e) { toast((e as Error).message) }
    setScanning(false)
  }
  const logout = async () => {
    await lock()
    await api('/api/logout', { method: 'POST' }).catch(() => { /* the session ends here anyway */ })
    await forgetCache()
    setSession(null)
  }
  const total = s.library.reduce((sum, i) => sum + i.size, 0)
  return (
    <>
      <div className="row">
        <Logo size={46} />
        <div style={{ paddingLeft: 14 }}><div className="t-headline-s">D Gallery</div><div className="t-body-m">Versione {s.version}</div></div>
      </div>
      <Gap h={18} />
      {s.update ? (
        <Bouncy onClick={applyUpdate} press={0.97} className="banner row" style={{ padding: '14px 18px' }}>
          <div className="grow"><div className="t-title-m">Installa aggiornamento</div><div className="t-body-s" style={{ color: 'var(--on-primary)' }}>Versione {s.update} pronta</div></div>
          <Icon name="download" />
        </Bouncy>
      ) : (
        <div className="card" style={{ borderRadius: 22 }}>
          {check === 'done' ? <OptionRow icon="check_circle" title="Hai la versione più recente" /> : (
            <OptionRow icon="system_update" title={check === 'checking' ? 'Controllo aggiornamenti…' : 'Controlla aggiornamenti'} onClick={() => {
              if (check === 'checking') return
              setCheck('checking')
              void checkUpdate().then((found) => setCheck(found ? 'idle' : 'done'))
            }} />
          )}
        </div>
      )}
      <Gap h={14} />
      <div className="card" style={{ padding: 18 }}>
        <div className="t-title-m">Dimensione delle miniature</div>
        <div className="row" style={{ gap: 8, padding: '12px 0' }}>
          {([[2, 'Grandi'], [3, 'Medie'], [5, 'Piccole']] as const).map(([n, name]) => (
            <Chip key={n} text={name} active={s.columns === n || (n === 5 && s.columns > 3)} style={{ flex: 1 }} onClick={() => setColumns(n)} />
          ))}
        </div>
        <div className="t-body-s">Tieni premuta una miniatura per selezionare più elementi. Allarga due dita sulla griglia per ingrandirla.</div>
      </div>
      <Gap h={14} />
      <div className="card">
        <OptionRow icon="folder" title="La tua cartella sul server" detail={`${s.folder || '…'} · ${count(s.library.length, 'elemento', 'elementi')}, ${bytes(total)} · ${bytes(s.free)} liberi`} />
        <Line />
        <OptionRow icon="cloud_upload" title="Carica foto e video" detail="Da questo dispositivo, nell’album aperto oppure in Caricamenti" onClick={() => { close(); pickFiles() }} />
        <Line />
        <OptionRow icon="refresh" title={scanning ? 'Rileggo la cartella…' : 'Rileggi la cartella'} detail="Dopo aver copiato file a mano dalla rete o da CasaOS" onClick={() => void scan()} />
        {s.people.length > 0 && <><Line /><OptionRow icon="face" title="Cancella volti e nomi" detail="Li riconosce l’app Android, il server li tiene uguali per tutti i tuoi dispositivi" onClick={forgetFaces} /></>}
      </div>
      <Gap h={14} />
      <div className="card">
        <OptionRow icon="download" title="App Android con backup automatico" detail={`Installala sul telefono, poi in Opzioni › Backup sul tuo NAS scrivi ${location.origin}`} onClick={() => window.open(RELEASES, '_blank', 'noopener')} />
        <Line />
        <OptionRow icon="auto_awesome" title="Rivedi la guida" onClick={() => set({ options: false, intro: true })} />
      </div>
      <Gap h={14} />
      <div className="card">
        <OptionRow icon="fingerprint" title="Sezione protetta" detail={s.protection ? 'Attiva: si apre solo con il PIN, l’impronta o il volto' : 'Attivala per nascondere foto e video dietro a un PIN'} onClick={() => { close(); navigate({ tab: 1, folder: VAULT }) }} />
        <Line />
        <OptionRow icon="lock" title="Cambia password" detail={`Sei entrato come ${s.session?.username}`} onClick={() => setForm(form === 'password' ? null : 'password')} />
        <Fold open={form === 'password'}><PasswordForm done={() => setForm(null)} /></Fold>
        <Line />
        <OptionRow icon="logout" title="Esci" onClick={() => void logout()} />
        <Line />
        <OptionRow icon="person_remove" title="Elimina account" onClick={() => setForm(form === 'delete' ? null : 'delete')} />
        <Fold open={form === 'delete'}><DeleteForm /></Fold>
      </div>
    </>
  )
}

function Fold({ open, children }: { open: boolean; children: ReactNode }) {
  return (
    <AnimatePresence initial={false}>
      {open && (
        <motion.div initial={{ height: 0, opacity: 0 }} animate={{ height: 'auto', opacity: 1 }} exit={{ height: 0, opacity: 0 }} transition={enterDefault} style={{ overflow: 'hidden' }}>
          <div style={{ padding: '4px 16px 16px' }}>{children}</div>
        </motion.div>
      )}
    </AnimatePresence>
  )
}

function Form({ children, error, submit }: { children: ReactNode; error: string | null; submit: () => void }) {
  return (
    <form className="column" style={{ gap: 10 }} onSubmit={(e) => { e.preventDefault(); submit() }}>
      {children}
      {error && <div className="t-body-m" role="alert" style={{ color: danger }}>{error}</div>}
      <button type="submit" hidden />
    </form>
  )
}

function PasswordForm({ done }: { done: () => void }) {
  const [current, setCurrent] = useState('')
  const [password, setPassword] = useState('')
  const [repeat, setRepeat] = useState('')
  const [error, setError] = useState<string | null>(null)
  const submit = async () => {
    if (password !== repeat) return setError('Le due password non coincidono.')
    try {
      await api('/api/account/password', { method: 'POST', json: { current, password } })
      toast('Password cambiata')
      done()
    } catch (e) { setError((e as Error).message) }
  }
  return (
    <Form error={error} submit={() => void submit()}>
      <Field value={current} onChange={setCurrent} placeholder="Password attuale" type="password" autoComplete="current-password" />
      <Field value={password} onChange={setPassword} placeholder="Nuova password" type="password" autoComplete="new-password" />
      <Field value={repeat} onChange={setRepeat} placeholder="Ripeti la nuova password" type="password" autoComplete="new-password" />
      <GoldButton text="Salva la password" dense onClick={() => void submit()} />
    </Form>
  )
}

function DeleteForm() {
  const [password, setPassword] = useState('')
  const [error, setError] = useState<string | null>(null)
  const submit = async () => {
    try {
      await api('/api/account/delete', { method: 'POST', json: { password } })
      await forgetCache()
      setSession(null)
    } catch (e) { setError((e as Error).message) }
  }
  return (
    <Form error={error} submit={() => void submit()}>
      <div className="t-body-m">L’account, i preferiti e il cestino spariscono. Le foto e i video restano sul server, in una cartella con il tuo nome e la scritta “eliminato”. Quello che è nella sezione protetta si perde per sempre.</div>
      <Field value={password} onChange={setPassword} placeholder="Password" type="password" autoComplete="current-password" />
      <GoldButton text="Elimina account" dense danger onClick={() => void submit()} />
    </Form>
  )
}
