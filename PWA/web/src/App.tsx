import { useEffect, useRef, useState } from 'react'
import { AnimatePresence, motion } from 'framer-motion'
import { api, authEvents } from './lib/api.ts'
import { back, canGoBack, getStore, loadCache, read, refresh, rename, set, setSession, toast, useStore, watchHistory, type Person } from './lib/store.ts'
import { registerServiceWorker } from './lib/update.ts'
import { Aurora } from './components/Aurora.tsx'
import { Dialog, Field, Gap, GoldButton, Toast } from './components/ui.tsx'
import { tween } from './components/motion.ts'
import { Library } from './screens/Library.tsx'
import { Viewer } from './screens/Viewer.tsx'
import { Options } from './screens/Options.tsx'
import { Slides } from './screens/Slides.tsx'
import { Guide } from './screens/Guide.tsx'
import { Assigning } from './screens/Faces.tsx'
import { ProtectedOptions, Protecting } from './screens/Protected.tsx'
import { Login } from './screens/Login.tsx'

registerServiceWorker(() => getStore().version)

// Manifest shortcut "Preferiti": /?tab=2
if (new URLSearchParams(location.search).get('tab') === '2') {
  set({ route: { tab: 2, folder: null } })
  history.replaceState(null, '', '/')
}

export function App() {
  const session = useStore((s) => s.session)
  useEffect(() => {
    // Who is logged in; without connection the last account opens with what it saw last time.
    const enter = (username: string) => {
      const { route } = getStore()
      setSession(username)
      set({ route })
      void loadCache().then(refresh)
    }
    api<{ loggedIn: boolean; username: string | null; version: string; invite: boolean }>('/api/session')
      .then((s) => {
        set({ invite: s.invite, version: s.version })
        if (s.loggedIn && s.username) enter(s.username)
        else set({ session: null })
      })
      .catch(() => {
        const user = read('user')
        if (user) enter(user)
        else set({ session: null })
      })
    const logout = () => setSession(null)
    authEvents.addEventListener('logout', logout)
    return () => authEvents.removeEventListener('logout', logout)
  }, [])
  return <div className="app">{session === null ? <Login /> : session ? <Main /> : null}</div>
}

function Main() {
  const viewer = useStore((s) => s.viewer != null)
  const slides = useStore((s) => s.slides != null)
  const intro = useStore((s) => s.intro)
  const toast = useStore((s) => s.toast)
  const question = useStore((s) => s.confirm)
  const naming = useStore((s) => s.naming)
  const lastNaming = useRef(naming)
  if (naming) lastNaming.current = naming
  const lastQuestion = useRef(question)
  if (question) lastQuestion.current = question
  const confirm = lastQuestion.current // stays written while the dialog leaves
  useEffect(watchHistory, [])
  useEffect(() => {
    // New photos from the phone show up by themselves.
    const update = () => { if (!document.hidden) void refresh() }
    const id = setInterval(update, 30_000)
    document.addEventListener('visibilitychange', update)
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape' && canGoBack(getStore())) back() }
    addEventListener('keydown', onKey)
    return () => {
      clearInterval(id)
      document.removeEventListener('visibilitychange', update)
      removeEventListener('keydown', onKey)
    }
  }, [])
  useEffect(() => {
    if (!toast) return
    const id = setTimeout(() => set({ toast: null }), 2600)
    return () => clearTimeout(id)
  }, [toast])
  return (
    <div className="fill">
      <Aurora />
      <Library />
      {viewer && <Viewer />}
      <AnimatePresence>
        {slides && <motion.div key="slides" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={tween(300)} style={{ position: 'absolute', inset: 0, zIndex: 25 }}><Slides /></motion.div>}
        {intro && <motion.div key="intro" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={tween(300)} style={{ position: 'absolute', inset: 0, zIndex: 35 }}><Guide /></motion.div>}
      </AnimatePresence>
      <Options />
      <Dialog open={question != null} close={() => set({ confirm: null })} label={confirm?.title ?? ''}>
        {confirm && (
          <>
            <h2 className="t-headline-s">{confirm.title}</h2>
            <Gap h={10} />
            <div className="t-body-m">{confirm.text}</div>
            <Gap h={20} />
            <div className="row" style={{ gap: 10 }}>
              <GoldButton text="Annulla" filled={false} dense style={{ flex: 1 }} onClick={() => set({ confirm: null })} />
              <GoldButton text={confirm.button} danger dense style={{ flex: 1 }} onClick={() => { set({ confirm: null }); confirm.run() }} />
            </div>
          </>
        )}
      </Dialog>
      <Dialog open={naming != null} close={() => set({ naming: null })} label="Nome">{lastNaming.current && <NameForm key={lastNaming.current.id} person={lastNaming.current} />}</Dialog>
      <Assigning />
      <ProtectedOptions />
      <Protecting />
      <Toast text={toast} bottom={104} />
    </div>
  )
}

/** The phone's own contact picker, where the browser has one (Chrome on Android, over https). */
const contacts = (navigator as { contacts?: { select(fields: ['name']): Promise<{ name?: string[] }[]> } }).contacts

/** The name of a person or an animal, typed or taken from a contact (Screens.kt NameDialog). */
function NameForm({ person }: { person: Person }) {
  const [name, setName] = useState(person.name)
  const save = () => void rename(person, name)
  const pick = async () => {
    const [chosen] = await contacts!.select(['name']).catch(() => [])
    if (!chosen) return
    const full = chosen.name?.find((n) => n.trim())
    if (full) setName(full)
    else toast('Questo contatto non ha un nome')
  }
  return (
    <>
      <h2 className="t-headline-s">{person.animal ? 'Come si chiama questo animale?' : 'Chi è?'}</h2>
      <Gap h={16} />
      <Field value={name} onChange={setName} placeholder="Nome" autoFocus onDone={save} />
      <Gap h={10} />
      <div className="t-body-s">Due gruppi con lo stesso nome diventano uno solo.</div>
      {contacts && !person.animal && <><Gap h={14} /><GoldButton text="Scegli dai contatti" icon="contacts" filled={false} dense style={{ width: '100%' }} onClick={() => void pick()} /></>}
      <Gap h={20} />
      <div className="row" style={{ gap: 10 }}>
        <GoldButton text="Annulla" filled={false} dense style={{ flex: 1 }} onClick={() => set({ naming: null })} />
        <GoldButton text="Salva" dense style={{ flex: 1 }} onClick={save} />
      </div>
    </>
  )
}
