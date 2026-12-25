import { set } from './store.ts'

// The web app's version of Update.kt: a new build waits in the service worker; tapping "Aggiorna" swaps it in.
// The server itself updates every night (aggiorna.sh), the phones take the new build at the next opening.

let registration: ServiceWorkerRegistration | null = null

function watch(reg: ServiceWorkerRegistration, version: () => string) {
  registration = reg
  const mark = () => { if (reg.waiting) set({ update: version() }) }
  mark()
  reg.addEventListener('updatefound', () => {
    reg.installing?.addEventListener('statechange', mark)
  })
}

export function registerServiceWorker(version: () => string) {
  if (!('serviceWorker' in navigator) || !import.meta.env.PROD) return
  navigator.serviceWorker.register('/sw.js').then((reg) => watch(reg, version)).catch(() => { /* plain HTTP: a normal web page */ })
  // The very first service worker takes over a page that is already up to date.
  let reloading = !navigator.serviceWorker.controller
  navigator.serviceWorker.addEventListener('controllerchange', () => {
    if (reloading) return void (reloading = false)
    reloading = true
    location.reload()
  })
}

/** "Controlla aggiornamenti": true when a new build is ready. */
export async function checkUpdate(): Promise<boolean> {
  if (!registration) return false
  try { await registration.update() } catch { return false }
  await new Promise((r) => setTimeout(r, 1500))
  return registration.waiting != null || registration.installing != null
}

export function applyUpdate() {
  if (registration?.waiting) registration.waiting.postMessage('skipWaiting')
  else location.reload()
}
