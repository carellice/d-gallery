import { useEffect, useRef, useState } from 'react'
import { motion, type MotionValue } from 'framer-motion'
import { nearestWord, textOf, type Item, type Word } from '../../../shared/media.ts'
import { api } from '../lib/api.ts'
import { toast } from '../lib/store.ts'
import { enterDefault } from '../components/motion.ts'

type Range = [number, number]
type Size = { w: number; h: number }

/** What was read since the page opened: the server takes seconds, and keeps nothing. */
const known = new Map<string, Promise<Word[]>>()

/** The text of the photo on screen. The server looks for it only when asked: a home server is slow at it. */
export function useText(item: Item) {
  const [open, setOpen] = useState<{ id: number; words: Word[] } | null>(null)
  const [busy, setBusy] = useState(0)
  const [chosen, choose] = useState<Range | null>(null)
  const current = useRef(item.id)
  current.current = item.id
  useEffect(() => { setOpen(null); choose(null) }, [item.id])
  const words = open?.id === item.id ? open.words : null
  const toggle = async () => {
    choose(null)
    if (words) return setOpen(null)
    if (busy === item.id) return
    setBusy(item.id)
    toast('Cerco il testo…')
    try {
      let job = known.get(item.hash)
      if (!job) known.set(item.hash, job = api<Word[]>(`/api/media/${item.id}/text`))
      const found = await job
      if (current.current !== item.id) return
      toast(found.length ? 'Tocca una parola o trascina sul testo' : 'In questa foto non c’è testo')
      if (found.length) setOpen({ id: item.id, words: found })
    } catch (e) {
      known.delete(item.hash)
      if (current.current === item.id) toast((e as Error).message)
    } finally { setBusy((id) => (id === item.id ? 0 : id)) }
  }
  return { words, chosen, choose, toggle, busy: busy === item.id, picked: words ? textOf(words, chosen) : '' }
}

/** A finger or the mouse on the words: a tap takes one, dragging goes as far as needed. The points are those of the window. */
export function usePick({ words, chosen, choose }: ReturnType<typeof useText>, item: Item, size: Size, zoom: { scale: MotionValue<number>; x: MotionValue<number>; y: MotionValue<number> }, show: () => void) {
  const from = useRef<{ word: number; before: Range | null }>({ word: 0, before: null })
  if (!words) return null
  const near = (x: number, y: number) => {
    const { w, h } = fitted(item, size)
    const s = zoom.scale.get()
    return nearestWord(words, (x - size.w / 2 - zoom.x.get()) / s + w / 2, (y - size.h / 2 - zoom.y.get()) / s + h / 2, w, h)
  }
  return {
    /** False when there is no word there: the finger is for the photo. */
    start(x: number, y: number) {
      const { word, far } = near(x, y)
      if (far * zoom.scale.get() > 12) return false
      from.current = { word, before: chosen }
      choose([word, word])
      show()
      return true
    },
    move(x: number, y: number) {
      const { word } = near(x, y)
      choose([Math.min(word, from.current.word), Math.max(word, from.current.word)])
    },
    /** A second finger came: it was the beginning of a zoom. */
    undo: () => choose(from.current.before),
    /** A tap outside the text; false when nothing was chosen. */
    clear() {
      choose(null)
      return chosen != null
    },
  }
}
export type Pick = ReturnType<typeof usePick>

const fitted = (item: Item, size: Size) => {
  const fit = Math.min(size.w / Math.max(1, item.width), size.h / Math.max(1, item.height))
  return { w: item.width * fit, h: item.height * fit }
}

/** The words over the photo (Words.kt). They are inside the picture: they move and grow with it. */
export function Words({ item, words, chosen, size }: { item: Item; words: Word[]; chosen: Range | null; size: Size }) {
  const { w, h } = fitted(item, size)
  return (
    <motion.div className="layer" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={enterDefault}>
      <svg role="img" aria-label={textOf(words)} width={w} height={h} style={{ position: 'absolute', left: (size.w - w) / 2, top: (size.h - h) / 2, cursor: 'text' }}>
        {words.map((word, i) => (
          <polygon key={i} points={word.corners.map(([x, y]) => `${x * w},${y * h}`).join(' ')} fill="var(--primary)" fillOpacity={chosen && i >= chosen[0] && i <= chosen[1] ? 0.55 : 0.28} />
        ))}
      </svg>
    </motion.div>
  )
}
