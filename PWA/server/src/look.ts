import type { Sharp } from 'sharp'

// What a photo looks like, in a few characters, to find the ones that are almost the same, and how sharp it is.
// Same steps in Cleanup.kt of the Android app, so that a photo gives the same answer in both; the groups are made
// by similar() in shared/media.ts.

const SIDE = 1024
const N = 9

/** [look]: which parts are lighter than their neighbours (128 bits), then the average color. [quality]: only good to compare similar photos. */
export async function lookAt(photo: Sharp, megapixels: number): Promise<{ look: string; quality: number }> {
  const { data, info } = await photo.resize({ width: SIDE, height: SIDE, fit: 'inside', withoutEnlargement: true })
    .flatten({ background: '#000' }).toColourspace('srgb').raw().toBuffer({ resolveWithObject: true })
  return measure(data, info.width, info.height, info.channels, megapixels)
}

export function measure(data: Uint8Array, w: number, h: number, channels: number, megapixels: number) {
  const grey = new Float32Array(w * h)
  const cells = new Float64Array(N * N)
  const sizes = new Float64Array(N * N)
  const color = [0, 0, 0]
  for (let y = 0, i = 0, p = 0; y < h; y++) {
    const row = Math.floor(y * N / h) * N
    for (let x = 0; x < w; x++, i++, p += channels) {
      const r = data[p], g = data[p + 1], b = data[p + 2]
      color[0] += r; color[1] += g; color[2] += b
      const light = grey[i] = (r * 299 + g * 587 + b * 114) / 1000
      const cell = row + Math.floor(x * N / w)
      cells[cell] += light
      sizes[cell]++
    }
  }
  const at = (y: number, x: number) => cells[y * N + x] / (sizes[y * N + x] || 1)
  let look = ''
  for (const down of [0, 1]) for (let y = 0; y < N - 1; y++) {
    let bits = 0
    // One level of difference is noise: a flat sky must give the same bits every time.
    for (let x = 0; x < N - 1; x++) bits = bits << 1 | (at(y, x) - at(y + down, x + 1 - down) > 1 ? 1 : 0)
    look += bits.toString(16).padStart(2, '0')
  }
  for (const c of color) look += Math.round(c / (w * h)).toString(16).padStart(2, '0')
  // Edges are strong where the photo is in focus: how much the Laplacian varies says how sharp it is.
  let sum = 0, squares = 0
  for (let y = 1; y < h - 1; y++) for (let x = 1, i = y * w + 1; x < w - 1; x++, i++) {
    const edge = 4 * grey[i] - grey[i - 1] - grey[i + 1] - grey[i - w] - grey[i + w]
    sum += edge
    squares += edge * edge
  }
  const n = Math.max(1, (w - 2) * (h - 2))
  const sharpness = Math.sqrt(Math.max(0, squares / n - (sum / n) ** 2))
  return { look, quality: Math.round(sharpness * Math.sqrt(megapixels) * 100) / 100 }
}
