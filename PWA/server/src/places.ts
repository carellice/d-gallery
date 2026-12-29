import { readFileSync } from 'node:fs'
import { gunzipSync } from 'node:zlib'

// The name of the place where a photo was taken, from a list that ships with the server (tools/luoghi.mjs):
// nobody on the internet is told where the photos are from. Same rules in Places.kt of the Android app.

type Places = { rows: string[]; lat: Float32Array; lon: Float32Array; reach: Float32Array }
let places: Places | undefined

function load(): Places {
  const rows = gunzipSync(readFileSync(new URL('../../shared/luoghi/luoghi.bin', import.meta.url))).toString().split('\n')
  const out = { rows, lat: new Float32Array(rows.length), lon: new Float32Array(rows.length), reach: new Float32Array(rows.length) }
  rows.forEach((row, i) => {
    const [, , lat, lon, people] = row.split('\t')
    out.lat[i] = Number(lat)
    out.lon[i] = Number(lon)
    out.reach[i] = Math.max(1, Math.sqrt(Number(people) / (Math.PI * 4000))) // km: a city is as large as its people need
  })
  return out
}

/** Farther than this from everything there is no name to give: at sea, in a desert. */
const FAR = 60
const KM = 111.2
const countries = new Intl.DisplayNames(['it'], { type: 'region' })

/** "Roma", "Saturnia (GR)", "Parigi (Francia)", or "" when there is nothing around. */
export function placeAt(lat: number, lon: number): string {
  if (!(Math.abs(lat) <= 90 && Math.abs(lon) <= 180) || (lat === 0 && lon === 0)) return '' // cameras without a fix write zeros
  const p = places ??= load()
  let from = 0
  let end = p.lat.length // sorted by latitude
  while (from < end) {
    const mid = (from + end) >> 1
    if (p.lat[mid] < lat - FAR / KM) from = mid + 1
    else end = mid
  }
  const narrow = Math.cos(lat * Math.PI / 180)
  let best = -1
  let score = Infinity
  for (let i = from; i < p.lat.length && p.lat[i] <= lat + FAR / KM; i++) {
    let east = Math.abs(p.lon[i] - lon)
    if (east > 180) east = 360 - east
    const km = Math.hypot(p.lat[i] - lat, east * narrow) * KM
    if (km <= FAR && km / p.reach[i] < score) {
      score = km / p.reach[i]
      best = i
    }
  }
  if (best < 0) return ''
  const [name, region] = p.rows[best].split('\t')
  const around = region.startsWith('IT-') ? region.slice(3) : countries.of(region)
  return region === 'IT' || around === name ? name : `${name} (${around})`
}
