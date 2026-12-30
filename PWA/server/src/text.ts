// Child process of media.ts: reads the text in the picture it gets on stdin and writes the words, as Word[], to stdout.
// The models are PP-OCRv5 mobile by PaddleOCR (Apache 2.0): one finds the lines, the other reads them, in the Latin
// alphabet. On its own like heic.ts: it keeps the CPU busy for seconds, and the memory goes back when it ends.
import { readFileSync } from 'node:fs'
import { availableParallelism, constants, setPriority } from 'node:os'
import { join } from 'node:path'
import { buffer } from 'node:stream/consumers'
import * as ort from 'onnxruntime-web'
import sharp from 'sharp'
import type { Word } from '../../shared/media.ts'

type Point = [number, number]
/** A line of text: its centre, which way it is read (length 1), how long and how tall it is. */
type Line = { at: Point; way: Point; long: number; tall: number }
type Letter = { text: string; at: number; sure: number }

// Nobody is waiting: everything else on the server comes first.
if (process.argv[2] === 'calm') setPriority(constants.priority.PRIORITY_LOW)

const models = join(import.meta.dirname, 'models')
// Half of the processors: the server and the rest of the house go on.
ort.env.wasm.numThreads = Math.min(4, Math.ceil(availableParallelism() / 2))
const load = (name: string) => ort.InferenceSession.create(readFileSync(join(models, `${name}.onnx`)))
async function run(session: ort.InferenceSession, input: Float32Array, height: number, width: number) {
  const out = await session.run({ [session.inputNames[0]]: new ort.Tensor('float32', input, [1, 3, height, width]) })
  const { data, dims } = out[session.outputNames[0]]
  return { data: data as Float32Array, dims }
}

const dot = (a: Point, b: Point) => a[0] * b[0] + a[1] * b[1]
/** A quarter turn clockwise: from the way a line is read to the line below. */
const below = ([x, y]: Point): Point => [-y, x]
const flip = (l: Line): Line => ({ ...l, way: [-l.way[0], -l.way[1]] })

const { data: photo, info: { width, height } } = await sharp(await buffer(process.stdin)).removeAlpha().toColourspace('srgb').raw().toBuffer({ resolveWithObject: true })

// --- where the lines are ---------------------------------------------------------------------------

/** The smallest rectangle around some points, whichever way it is turned. */
function rectangle(points: Point[]): Line {
  const half = (list: Point[]) => list.reduce<Point[]>((hull, p) => {
    for (let a, b; (a = hull.at(-2)) && (b = hull.at(-1)) && (b[0] - a[0]) * (p[1] - a[1]) <= (b[1] - a[1]) * (p[0] - a[0]);) hull.pop()
    hull.push(p)
    return hull
  }, []).slice(0, -1)
  points.sort((a, b) => a[0] - b[0] || a[1] - b[1])
  const hull = [...half(points), ...half(points.toReversed())]
  let best: Line | null = null
  hull.forEach((p, i) => {
    const q = hull[(i + 1) % hull.length]
    const length = Math.hypot(q[0] - p[0], q[1] - p[1])
    const way: Point = [(q[0] - p[0]) / length, (q[1] - p[1]) / length]
    const down = below(way)
    let [x0, x1, y0, y1] = [Infinity, -Infinity, Infinity, -Infinity]
    for (const r of hull) {
      const [x, y] = [dot(r, way), dot(r, down)]
      x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = Math.max(y1, y)
    }
    const [long, tall, x, y] = [x1 - x0, y1 - y0, (x0 + x1) / 2, (y0 + y1) / 2]
    if (!best || long * tall < best.long * best.tall) best = { at: [way[0] * x + down[0] * y, way[1] * x + down[1] * y], way, long, tall }
  })
  return best!
}

async function find(): Promise<Line[]> {
  const scale = 960 / Math.max(width, height)
  const [w, h] = [width, height].map((side) => Math.max(32, Math.round((side * scale) / 32) * 32))
  const small = await sharp(photo, { raw: { width, height, channels: 3 } }).resize(w, h, { fit: 'fill' }).raw().toBuffer()
  const input = new Float32Array(3 * w * h)
  const mean = [0.485, 0.456, 0.406], deviation = [0.229, 0.224, 0.225]
  // Blue first: that's how it learned.
  for (let i = 0; i < w * h; i++) for (let c = 0; c < 3; c++) input[c * w * h + i] = (small[i * 3 + 2 - c] / 255 - mean[c]) / deviation[c]
  const session = await load('text-find')
  const { data: heat } = await run(session, input, h, w)
  await session.release()

  const lines: Line[] = []
  const seen = new Uint8Array(w * h)
  for (let start = 0; start < w * h; start++) {
    if (seen[start] || heat[start] <= 0.3) continue
    const stain = [start]
    seen[start] = 1
    let sum = 0
    for (let n = 0; n < stain.length; n++) {
      const i = stain[n]
      sum += heat[i]
      for (let y = Math.max(0, ((i / w) | 0) - 1); y <= Math.min(h - 1, ((i / w) | 0) + 1); y++) {
        for (let x = Math.max(0, (i % w) - 1); x <= Math.min(w - 1, (i % w) + 1); x++) {
          const j = y * w + x
          if (!seen[j] && heat[j] > 0.3) { seen[j] = 1; stain.push(j) }
        }
      }
    }
    if (stain.length < 12 || sum / stain.length < 0.6) continue
    const { at, way, long, tall } = rectangle(stain.flatMap((i): Point[] => [[i % w, (i / w) | 0], [(i % w) + 1, ((i / w) | 0) + 1]]))
    // The model marks the heart of a line: the letters go a little beyond.
    const more = (1.5 * long * tall) / (long + tall)
    lines.push({ at: [(at[0] * width) / w, (at[1] * height) / h], way, long: (long + more) / scale, tall: (tall + more) / scale })
  }
  return lines
}

/** Every line along the way most of the text goes: which of its two ends comes first is still to be seen. */
function straighten(lines: Line[]): Line[] {
  let x = 0, y = 0
  // Doubling the angles, the two ways of the same line count as one.
  for (const { way: [a, b], long, tall } of lines) { x += (long - tall) * (a * a - b * b); y += (long - tall) * 2 * a * b }
  const page: Point = [Math.cos(Math.atan2(y, x) / 2), Math.sin(Math.atan2(y, x) / 2)]
  return lines.map((l) => {
    const across = Math.abs(dot(l.way, page)) < Math.SQRT1_2
    // A number alone may be taller than it is long.
    const line = across ? { at: l.at, way: below(l.way), long: l.tall, tall: l.long } : l
    return dot(line.way, page) < 0 ? flip(line) : line
  })
}

// --- what they say ---------------------------------------------------------------------------------

const alphabet = ['', ...readFileSync(join(models, 'text-read.txt'), 'utf8').split(/\r?\n/), ' ']

async function read(session: ort.InferenceSession, { at, way, long, tall }: Line): Promise<Letter[]> {
  const h = 48
  const w = Math.min(3200, Math.max(16, Math.round((long / tall) * h)))
  const down = below(way)
  const input = new Float32Array(3 * h * w)
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    const a = ((x + 0.5) / w - 0.5) * long, b = ((y + 0.5) / h - 0.5) * tall
    const px = Math.min(width - 1.001, Math.max(0, at[0] + way[0] * a + down[0] * b - 0.5))
    const py = Math.min(height - 1.001, Math.max(0, at[1] + way[1] * a + down[1] * b - 0.5))
    const i = ((py | 0) * width + (px | 0)) * 3, fx = px % 1, fy = py % 1
    for (let c = 0; c < 3; c++) {
      const j = i + 2 - c, k = j + width * 3
      const value = (photo[j] * (1 - fx) + photo[j + 3] * fx) * (1 - fy) + (photo[k] * (1 - fx) + photo[k + 3] * fx) * fy
      input[(c * h + y) * w + x] = value / 127.5 - 1
    }
  }
  const { data, dims: [, steps, size] } = await run(session, input, h, w)
  const letters: Letter[] = []
  let last = 0
  for (let t = 0; t < steps; t++) {
    let best = 0
    for (let k = 1; k < size; k++) if (data[t * size + k] > data[t * size + best]) best = k
    if (best && best !== last) letters.push({ text: alphabet[best], at: (t + 0.5) / steps, sure: data[t * size + best] })
    last = best
  }
  return letters
}

const sure = (letters: Letter[]) => letters.reduce((sum, l) => sum + l.sure, 0) / Math.max(1, letters.length)

/** The words of a line, each with its corners from 0 to 1 of the photo. */
function split(line: Line, letters: Letter[], after: string): Word[] {
  const gap = letters.length > 1 ? (letters.at(-1)!.at - letters[0].at) / (letters.length - 1) : 1
  // A word goes from a space to the next, the first and the last also to the ends of the line.
  const words = [{ text: '', from: 0, to: 1 }]
  for (const l of letters) {
    if (l.text !== ' ') { words.at(-1)!.text += l.text; continue }
    words.at(-1)!.to = l.at - gap * 0.2
    words.push({ text: '', from: l.at + gap * 0.2, to: 1 })
  }
  const down = below(line.way)
  return words.filter((w) => w.text).map(({ text, from, to }, i, all) => {
    const corners = [[from, -1], [to, -1], [to, 1], [from, 1]].map(([x, y]): Point => {
      const a = (x - 0.5) * line.long, b = y * line.tall * 0.42
      return [(line.at[0] + line.way[0] * a + down[0] * b) / width, (line.at[1] + line.way[1] * a + down[1] * b) / height]
    })
    return { text, after: i < all.length - 1 ? ' ' : after, corners }
  })
}

let lines = straighten(await find())
const found: { line: Line; letters: Letter[] }[] = []
if (lines.length) {
  const session = await load('text-read')
  // A sheet may be upside down: the longest lines tell, read both ways.
  let up = 0
  for (const l of lines.toSorted((a, b) => b.long / b.tall - a.long / a.tall).slice(0, 3)) up += sure(await read(session, l)) - sure(await read(session, flip(l)))
  if (up < 0) lines = lines.map(flip)
  for (const line of lines) {
    const letters = await read(session, line)
    // Leaves, fabrics and gratings sometimes look like letters: the model itself is not sure.
    if (sure(letters) >= 0.7 && letters.filter((l) => /[\p{L}\p{N}]/u.test(l.text)).length > 1) found.push({ line, letters })
  }
}

// From the top, and from the left on the same row, whichever way the sheet is turned.
// shortcut: the columns of a newspaper are read across; group the lines by column if that is ever needed.
const page = found.reduce<Point>((sum, { line }) => [sum[0] + line.way[0] * line.long, sum[1] + line.way[1] * line.long], [0, 0])
const norm = Math.hypot(...page) || 1
const way: Point = [page[0] / norm, page[1] / norm]
const rows: (typeof found)[] = []
for (const f of found.sort((a, b) => dot(a.line.at, below(way)) - dot(b.line.at, below(way)))) {
  const first = rows.at(-1)?.[0].line
  if (first && dot(f.line.at, below(way)) - dot(first.at, below(way)) < Math.min(first.tall, f.line.tall) / 2) rows.at(-1)!.push(f)
  else rows.push([f])
}
const words = rows.flatMap((row) => row.sort((a, b) => dot(a.line.at, way) - dot(b.line.at, way))
  .flatMap(({ line, letters }, i) => split(line, letters, i < row.length - 1 ? ' ' : '\n')))
process.stdout.write(JSON.stringify(words), () => process.exit())
