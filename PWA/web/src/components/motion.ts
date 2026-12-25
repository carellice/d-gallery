import { still } from './clock.ts'

type Spring = { type: 'spring'; stiffness: number; damping: number; mass: number }
type Tween = { type: 'tween'; duration: number; ease: [number, number, number, number] | 'linear'; delay?: number }

/** Compose FastOutSlowInEasing. First: with reduced motion spring() needs it while this file loads. */
export const fastOutSlowIn: [number, number, number, number] = [0.4, 0, 0.2, 1]

/** Compose spring(dampingRatio, stiffness) as a framer-motion transition (mass 1). */
export function spring(dampingRatio = 1, stiffness = 1500): Spring | Tween {
  if (still) return tween(0)
  return { type: 'spring', stiffness, damping: 2 * dampingRatio * Math.sqrt(stiffness), mass: 1 }
}

/** Compose constants. */
export const Stiffness = { High: 10000, Medium: 1500, MediumLow: 400, Low: 200, VeryLow: 50 }
export const Damping = { NoBouncy: 1, LowBouncy: 0.75, MediumBouncy: 0.5, HighBouncy: 0.2 }

/** fadeIn(), slideIn(), scaleIn(), expandVertically() without a spec: spring(stiffness = MediumLow). */
export const enterDefault = spring(1, Stiffness.MediumLow)

export function tween(durationMs: number, ease: [number, number, number, number] | 'linear' = fastOutSlowIn, delayMs = 0): Tween {
  return { type: 'tween', duration: still ? 0 : durationMs / 1000, ease, ...(delayMs && !still ? { delay: delayMs / 1000 } : {}) }
}

/** Curves of the design system. */
export const ease = {
  reveal: [0.22, 0.78, 0.16, 1] as [number, number, number, number],
  letter: [0.16, 0.86, 0.24, 1] as [number, number, number, number],
}

/** Raw pixels in the Compose code (graphicsLayer, Canvas, drag) are device pixels: 2.75 per dp on the reference phone. */
export const PX = 1 / 2.75

/** Cubic bezier easing as a function, for animations driven by hand (canvas, shared clocks). */
export function bezier([x1, y1, x2, y2]: [number, number, number, number]): (t: number) => number {
  const at = (a: number, b: number, t: number) => 3 * a * t * (1 - t) ** 2 + 3 * b * t * t * (1 - t) + t ** 3
  return (x) => {
    if (x <= 0) return 0
    if (x >= 1) return 1
    let lo = 0
    let hi = 1
    for (let i = 0; i < 30; i++) {
      const mid = (lo + hi) / 2
      if (at(x1, x2, mid) < x) lo = mid
      else hi = mid
    }
    return at(y1, y2, (lo + hi) / 2)
  }
}

export const easeFastOutSlowIn = bezier(fastOutSlowIn)

/** infiniteRepeatable(tween(d), RepeatMode.Reverse) between [from] and [to], at time [ms]. */
export function pingPong(ms: number, durationMs: number, from: number, to: number, ease = easeFastOutSlowIn): number {
  const cycle = ms / durationMs
  const forward = Math.floor(cycle) % 2 === 0
  const f = ease(cycle % 1)
  return from + (to - from) * (forward ? f : 1 - f)
}
