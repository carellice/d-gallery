import { useState } from 'react'
import { AnimatePresence, motion } from 'framer-motion'
import { api } from '../lib/api.ts'
import { refresh, setSession, useStore } from '../lib/store.ts'
import { Aurora } from '../components/Aurora.tsx'
import { danger, Field, Gap, GoldButton, Headline, Logo } from '../components/ui.tsx'
import { enterDefault, spring } from '../components/motion.ts'

/** The way in: login, or a new account with the invite code when the server asks for one. */
export function Login() {
  const invite = useStore((s) => s.invite)
  const [register, setRegister] = useState(false)
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [repeat, setRepeat] = useState('')
  const [code, setCode] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const submit = async () => {
    if (busy) return
    if (register && password !== repeat) return setError('Le due password non coincidono.')
    setBusy(true)
    setError(null)
    try {
      const r = await api<{ username: string }>(register ? '/api/register' : '/api/login', { method: 'POST', json: { username, password, invite: code } })
      setSession(r.username)
      void refresh()
    } catch (e) {
      setError((e as Error).message)
      setBusy(false)
    }
  }
  return (
    <div className="fill">
      <Aurora />
      <form className="fill scroll column" onSubmit={(e) => { e.preventDefault(); void submit() }}
        style={{ alignItems: 'center', justifyContent: 'safe center', padding: 'calc(env(safe-area-inset-top) + 32px) 20px calc(env(safe-area-inset-bottom) + 24px)' }}>
        <div className="column" style={{ width: '100%', maxWidth: 420 }}>
          <motion.div initial={{ scale: 0.6, opacity: 0 }} animate={{ scale: 1, opacity: 1 }} transition={spring(0.5, 220)} style={{ alignSelf: 'flex-start' }}><Logo size={92} /></motion.div>
          <Gap h={24} />
          <Headline key={String(register)} text={register ? 'I tuoi ricordi, a casa tua' : 'Bentornato in D Gallery'} word={register ? 'a casa tua' : 'D Gallery'} className="t-display-m" />
          <Gap h={18} />
          <div className="t-body-l">
            {register ? 'Crea il tuo account: avrai una cartella tutta tua sul server, che gli altri non vedono.' : 'Le tue foto e i tuoi video sono sul server di casa. Entra per ritrovarli.'}
          </div>
          <Gap h={28} />
          <div className="column" style={{ gap: 10 }}>
            <Field value={username} onChange={setUsername} placeholder="Nome utente" autoComplete="username" />
            <Field value={password} onChange={setPassword} placeholder="Password" type="password" autoComplete={register ? 'new-password' : 'current-password'} />
            <AnimatePresence initial={false}>
              {register && (
                <motion.div className="column" style={{ gap: 10, overflow: 'hidden' }} transition={enterDefault}
                  initial={{ height: 0, opacity: 0 }} animate={{ height: 'auto', opacity: 1 }} exit={{ height: 0, opacity: 0 }}>
                  <Field value={repeat} onChange={setRepeat} placeholder="Ripeti la password" type="password" autoComplete="new-password" />
                  {invite && <Field value={code} onChange={setCode} placeholder="Codice di invito" />}
                </motion.div>
              )}
            </AnimatePresence>
            {error && <div className="t-body-m" role="alert" style={{ color: danger }}>{error}</div>}
          </div>
          <Gap h={24} />
          <GoldButton text={register ? 'Crea l’account' : 'Entra'} disabled={busy} onClick={() => void submit()} />
          <button type="submit" hidden />
          <Gap h={10} />
          <GoldButton filled={false} text={register ? 'Hai già un account? Entra' : 'Non hai un account? Creane uno'} onClick={() => { setRegister(!register); setError(null) }} />
        </div>
      </form>
    </div>
  )
}
