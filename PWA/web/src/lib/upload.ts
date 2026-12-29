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
function openAlbum() {
  const { folder } = getStore().route
  return folder && folder !== TRASH && folder !== NO_ALBUM ? folder : 'Caricamenti'
}

export const addFiles = (files: File[]) => enqueue(files.map((file) => ({ file, album: openAlbum() })))

function enqueue(files: { file: File; album: string }[]) {
  if (!files.length) return
  const idle = queue.length === 0
  for (const f of files) queue.push(f) // push(...files) overflows the stack with a very large folder
  if (idle) void run()
}

/** What a dropped folder may hold next to the photos (Thumbs.db, documents) is left out; the server has the last word. */
const isMedia = (f: File) => /^(image|video)\//.test(f.type) || /\.(heic|heif|avif|dng|tiff?|mkv|avi|mts|m2ts|mpe?g|wmv|3gp|3g2|m4v|mov)$/i.test(f.name)

/** Files and folders dropped on the page. Every folder becomes an album with its name, as in the folder of the server. */
export async function addDropped(data: DataTransfer) {
  const album = openAlbum()
  // The list empties as soon as the drop event ends: the entries must be taken before the first await.
  const entries = [...data.items].map((i) => i.webkitGetAsEntry()).filter((e) => e != null)
  if (!entries.some((e) => e.isDirectory)) return addFiles([...data.files])
  const found: { file: File; album: string }[] = []
  let unread = 0
  const walk = async (entry: FileSystemEntry, into: string) => {
    if (entry.name.startsWith('.')) return
    try {
      if (entry.isFile) {
        const file = await new Promise<File>((ok, no) => (entry as FileSystemFileEntry).file(ok, no))
        if (isMedia(file)) found.push({ file, album: into })
        return
      }
      const reader = (entry as FileSystemDirectoryEntry).createReader()
      // It hands over about a hundred names at a time, until an empty list.
      for (;;) {
        const part = await new Promise<FileSystemEntry[]>((ok, no) => reader.readEntries(ok, no))
        if (!part.length) break
        for (const child of part) await walk(child, entry.name)
      }
    } catch { unread++ }
  }
  toast('Leggo la cartella…')
  for (const entry of entries) await walk(entry, album)
  if (unread) toast(count(unread, 'elemento non si legge', 'elementi non si leggono'))
  else if (!found.length) toast('Nessuna foto e nessun video in questa cartella')
  enqueue(found)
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
