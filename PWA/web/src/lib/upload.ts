import { count } from '../../../shared/media.ts'
import { getStore, NO_ALBUM, refresh, set, toast, TRASH } from './store.ts'

// Photos and videos sent from the browser: from an iPhone or a computer, where there is no D Gallery app.

let queue: { file: File; album: string }[] = []

export function pickFiles() {
  const input = document.createElement('input')
  input.type = 'file'
  input.multiple = true
  input.accept = 'image/*,video/*,.heic,.heif,.dng,.mkv'
  input.onchange = () => addFiles([...(input.files ?? [])])
  input.click()
}

/** Into the open album, or into "Caricamenti". */
export function addFiles(files: File[]) {
  if (!files.length) return
  const { folder } = getStore().route
  const album = folder && folder !== TRASH && folder !== NO_ALBUM ? folder : 'Caricamenti'
  const idle = queue.length === 0
  queue.push(...files.map((file) => ({ file, album })))
  if (idle) void run()
}

async function run() {
  let done = 0
  let failed = 0
  let sent = 0
  let message = ''
  // The length is read again each time: more files may be added meanwhile.
  for (let n = 0; n < queue.length; n++) {
    const { file, album } = queue[n]
    const show = (loaded: number) => {
      const bytes = queue.reduce((s, q) => s + q.file.size, 0) || 1
      set({ uploading: { done: n, total: queue.length, part: Math.min(1, (sent + loaded) / bytes) } })
    }
    show(0)
    try {
      await send(file, album, show)
      done++
    } catch (e) {
      failed++
      message = (e as Error).message
    }
    sent += file.size
    if (done % 10 === 9) void refresh()
  }
  queue = []
  set({ uploading: null })
  toast(failed ? `${count(failed, 'file non caricato', 'file non caricati')}: ${message}` : count(done, 'elemento caricato', 'elementi caricati'))
  void refresh()
}

function send(file: File, album: string, progress: (loaded: number) => void): Promise<void> {
  return new Promise((resolve, reject) => {
    // XMLHttpRequest: fetch does not tell how much has been sent.
    const xhr = new XMLHttpRequest()
    xhr.open('POST', `/api/upload?${new URLSearchParams({ name: file.name, album, size: String(file.size), modified: String(file.lastModified) })}`)
    xhr.upload.onprogress = (e) => progress(e.loaded)
    xhr.onload = () => {
      if (xhr.status === 200) return resolve()
      let message = `Errore ${xhr.status}`
      try { message = JSON.parse(xhr.responseText).error ?? message } catch { /* not ours */ }
      reject(new Error(message))
    }
    xhr.onerror = () => reject(new Error('server non raggiungibile'))
    xhr.send(file)
  })
}

addEventListener('beforeunload', (e) => { if (queue.length) e.preventDefault() })
