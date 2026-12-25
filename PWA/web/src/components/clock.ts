import { useEffect, useState } from 'react'

// One requestAnimationFrame loop for every infinite animation on screen (rememberInfiniteTransition),
// instead of one per element.

/** The system asks for less motion: what moves forever stays still, the rest is instant (motion.ts, styles.css). */
export const still = matchMedia('(prefers-reduced-motion: reduce)').matches

const subscribers = new Set<(now: number) => void>()
let frame = 0

function loop(now: number) {
  subscribers.forEach((s) => s(now))
  frame = subscribers.size ? requestAnimationFrame(loop) : 0
}

export function onFrame(callback: (now: number) => void): () => void {
  subscribers.add(callback)
  if (!frame) frame = requestAnimationFrame(loop)
  return () => {
    subscribers.delete(callback)
  }
}

/** Milliseconds since this component appeared, updated every frame while [running]. */
export function useClock(running = true): number {
  const [t, setT] = useState(0)
  useEffect(() => {
    if (!running || still) return
    let start = -1
    return onFrame((now) => {
      if (start < 0) start = now - t
      setT(now - start)
    })
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [running])
  return t
}
