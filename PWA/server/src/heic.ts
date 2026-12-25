// Child process of media.ts: decodes one HEIC photo and writes width, height and RGBA pixels to stdout.
// sharp has no HEVC decoder. On its own because decoding keeps the CPU busy for seconds and takes a lot
// of memory: the server goes on answering, and the memory goes back when the process ends.
import { readFileSync, writeSync } from 'node:fs'
import decode from 'heic-decode'

const { width, height, data } = await decode({ buffer: readFileSync(process.argv[2]) })
const head = Buffer.alloc(8)
head.writeUInt32LE(width, 0)
head.writeUInt32LE(height, 4)
const pixels = Buffer.from(data.buffer, data.byteOffset, data.byteLength)
for (const part of [head, pixels]) {
  for (let at = 0; at < part.length;) {
    try {
      at += writeSync(1, part, at)
    } catch (e) {
      if ((e as NodeJS.ErrnoException).code !== 'EAGAIN') throw e
    }
  }
}
