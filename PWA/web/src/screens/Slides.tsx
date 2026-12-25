import { useEffect, useState } from 'react'
import { fileUrl, getStore, previewUrl, set } from '../lib/store.ts'

/** The slideshow of the Android app: the same player (public/slides), in a page inside the page. */
export function Slides() {
  const [slides] = useState(() => getStore().slides!) // kept while the page fades out
  const [ready, setReady] = useState(false)
  useEffect(() => {
    Object.assign(window, {
      closeSlides: () => set({ slides: null }),
      playlist: {
        name: slides.name,
        items: slides.items.map((i, n) => ({ id: n + 1, name: i.name, rel: i.name, mtime: i.date, type: i.video ? 'video' : 'image', url: new URL(i.video ? fileUrl(i) : previewUrl(i), location.href).href })),
      },
    })
    setReady(true)
    return () => {
      Object.assign(window, { playlist: undefined })
      if (document.fullscreenElement) void document.exitFullscreen()
    }
  }, [slides])
  return (
    <div className="fill" style={{ zIndex: 25, background: '#000' }}>
      {ready && <iframe className="slides" title="Presentazione" src="/slides/index.html" allow="fullscreen; screen-wake-lock; autoplay" style={{ width: '100%', height: '100%', border: 'none', display: 'block' }}
        onLoad={(e) => e.currentTarget.contentWindow?.focus()} />}
    </div>
  )
}
