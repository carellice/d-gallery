import { useEffect, useRef } from 'react'
import { onFrame, still } from './clock.ts'

const noise = (i: number) => {
  const v = Math.sin(i * 12.9898) * 43758.547
  return v - Math.floor(v)
}
const dust = Array.from({ length: 34 }, (_, i) => ({ x: noise(i * 3 + 1), y: noise(i * 7 + 2), speed: 1 + Math.floor(noise(i * 11 + 3) * 2), r: 0.6 + noise(i * 5 + 4) * 1.8 }))

/** Living background: three golden nebulas that drift slowly, and dust that rises (Ui.kt Aurora). */
export function Aurora() {
  const canvas = useRef<HTMLCanvasElement>(null)
  useEffect(() => {
    const el = canvas.current!
    const ctx = el.getContext('2d')!
    const draw = (now: number) => {
      const dpr = window.devicePixelRatio || 1
      const w = el.clientWidth
      const h = el.clientHeight
      if (!w || !h) return
      if (el.width !== Math.round(w * dpr) || el.height !== Math.round(h * dpr)) {
        el.width = Math.round(w * dpr)
        el.height = Math.round(h * dpr)
      }
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0)
      const phase = (now % 32000) / 32000
      const a = phase * 2 * Math.PI
      ctx.fillStyle = '#050505'
      ctx.fillRect(0, 0, w, h)
      const blob = (rgb: string, alpha: number, x: number, y: number, r: number) => {
        const g = ctx.createRadialGradient(x, y, 0, x, y, r)
        g.addColorStop(0, `rgba(${rgb},${alpha})`)
        g.addColorStop(1, `rgba(${rgb},0)`)
        ctx.fillStyle = g
        ctx.fillRect(x - r, y - r, r * 2, r * 2)
      }
      blob('255,184,0', 0.22, w * (0.18 + 0.14 * Math.cos(a)), h * 0.06 + 18 * Math.sin(a * 2), w * 0.95)
      blob('255,216,77', 0.14, w * (0.95 + 0.08 * Math.sin(a)), h * (0.38 + 0.05 * Math.cos(a)), w * 0.75)
      blob('138,90,0', 0.12, w * (0.35 + 0.2 * Math.sin(a + 1.3)), h * (0.92 + 0.04 * Math.sin(a * 3)), w * 1.05)
      ctx.fillStyle = '#FFF0AD'
      for (const d of dust) {
        const y = (d.y - phase * d.speed + 2) % 1
        const twinkle = 0.5 + 0.5 * Math.sin(a * 6 * d.speed + d.x * 20)
        ctx.globalAlpha = 0.08 + 0.28 * twinkle * (1 - y * 0.6)
        ctx.beginPath()
        ctx.arc(w * d.x + 5 * Math.sin(a * 2 + d.y * 9), h * y, d.r, 0, Math.PI * 2)
        ctx.fill()
      }
      ctx.globalAlpha = 1
    }
    if (!still) return onFrame(draw)
    const ro = new ResizeObserver(() => draw(0))
    ro.observe(el)
    return () => ro.disconnect()
  }, [])
  return <canvas ref={canvas} className="fill" style={{ display: 'block', width: '100%', height: '100%' }} aria-hidden />
}
