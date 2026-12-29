// Makes shared/luoghi/luoghi.bin, the list of places that names where a photo was taken without asking anyone
// on the internet: every town and hamlet of Italy, the rest of the world from 2000 inhabitants, in Italian.
// Both the server (src/places.ts) and the Android app (Places.kt) read it.
//
//   node tools/luoghi.mjs <IT.txt> <cities1000.txt> <alternate names IT.txt>
//
// The three files come from https://download.geonames.org/export/dump/ (IT.zip, cities1000.zip and
// alternatenames/IT.zip). GeoNames data, Creative Commons Attribution 4.0.
import { readFileSync, writeFileSync } from 'node:fs'
import { gzipSync } from 'node:zlib'

const [italy, world, names] = process.argv.slice(2).map((f) => readFileSync(f, 'utf8').split('\n').filter(Boolean).map((l) => l.split('\t')))

// GeoNames writes most foreign cities in English.
const italian = {
  AM: 'Yerevan=Erevan', AT: 'Salzburg=Salisburgo', BD: 'Dhaka=Dacca', BE: 'Antwerp=Anversa,Brussels=Bruxelles,Brugge=Bruges,Leuven=Lovanio,Liège=Liegi,Oostende=Ostenda',
  BR: 'São Paulo=San Paolo', CH: 'Basel=Basilea,Bern=Berna,Geneva=Ginevra,Lausanne=Losanna,Zürich=Zurigo,Luzern=Lucerna,Sankt Gallen=San Gallo,Schaffhausen=Sciaffusa,Chur=Coira',
  CN: 'Beijing=Pechino,Guangzhou=Canton,Nanjing=Nanchino', CU: 'Havana=L’Avana', CZ: 'Prague=Praga',
  DE: 'Aachen=Aquisgrana,Augsburg=Augusta,Berlin=Berlino,Bremen=Brema,Dresden=Dresda,Frankfurt am Main=Francoforte sul Meno,Freiburg=Friburgo in Brisgovia,Hamburg=Amburgo,Köln=Colonia,Cologne=Colonia,Leipzig=Lipsia,Lübeck=Lubecca,Mainz=Magonza,Munich=Monaco di Baviera,Nuremberg=Norimberga,Regensburg=Ratisbona,Stuttgart=Stoccarda,Trier=Treviri,Tübingen=Tubinga,Konstanz=Costanza,Koblenz=Coblenza,Göttingen=Gottinga',
  DK: 'Copenhagen=Copenaghen,Århus=Aarhus', DZ: 'Algiers=Algeri', EG: 'Alexandria=Alessandria d’Egitto,Cairo=Il Cairo',
  ES: 'Barcelona=Barcellona,Cadiz=Cadice,Córdoba=Cordova,Sevilla=Siviglia,Zaragoza=Saragozza,Palma=Palma di Maiorca,Donostia / San Sebastián=San Sebastián,Gasteiz / Vitoria=Vitoria,Eivissa=Ibiza',
  ET: 'Addis Ababa=Addis Abeba', FR: 'Paris=Parigi,Nice=Nizza,Marseille=Marsiglia,Lyon=Lione,Toulouse=Tolosa,Strasbourg=Strasburgo,Menton=Mentone,Avignon=Avignone', GB: 'London=Londra,Edinburgh=Edimburgo',
  GR: 'Athens=Atene,Thessaloníki=Salonicco,Pátra=Patrasso,Irákleion=Heraklion,Piraeus=Il Pireo,Corfu=Corfù,Ródos=Rodi,Rhodes=Rodi,Chaniá=La Canea,Mýkonos=Mykonos,Delfoí=Delfi,Spárti=Sparta,Zákynthos=Zante,Lárisa=Larissa,Kórinthos=Corinto,Náxos=Naxos,Kárpathos=Karpathos',
  HR: 'Split=Spalato,Zagreb=Zagabria,Zadar=Zara,Pula=Pola,Rijeka=Fiume,Rovinj=Rovigno,Poreč=Parenzo,Šibenik=Sebenico,Opatija=Abbazia,Umag=Umago', IE: 'Dublin=Dublino',
  IL: 'Jerusalem=Gerusalemme,Bethlehem=Betlemme', IN: 'New Delhi=Nuova Delhi,Kolkata=Calcutta', IS: 'Reykjavík=Reykjavik', KR: 'Seoul=Seul', LU: 'Luxembourg=Lussemburgo',
  MA: 'Marrakesh=Marrakech,Tangier=Tangeri', ME: 'Kotor=Cattaro', MT: 'Valletta=La Valletta', MX: 'Mexico City=Città del Messico', NL: 'The Hague=L’Aia', PA: 'Panama City=Panama',
  PL: 'Kraków=Cracovia,Warsaw=Varsavia,Gdańsk=Danzica,Wrocław=Breslavia', PS: 'Bethlehem=Betlemme', PT: 'Lisbon=Lisbona', RO: 'Bucharest=Bucarest,Timişoara=Timisoara,Constanţa=Costanza', RS: 'Belgrade=Belgrado',
  RU: 'Moscow=Mosca,Saint Petersburg=San Pietroburgo', SA: 'Mecca=La Mecca,Riyadh=Riad', SE: 'Stockholm=Stoccolma,Gothenburg=Göteborg', SI: 'Ljubljana=Lubiana,Koper=Capodistria,Piran=Pirano,Izola=Isola,Portorož=Portorose',
  SY: 'Damascus=Damasco', TN: 'Tunis=Tunisi', TR: 'İzmir=Smirne', UA: 'Kyiv=Kiev,Odesa=Odessa,Lviv=Leopoli', US: 'New York City=New York', VA: 'Vatican City=Città del Vaticano', VN: 'Ho Chi Minh City=Ho Chi Minh',
  ZA: 'Cape Town=Città del Capo',
}
const exonyms = new Map(Object.entries(italian).flatMap(([country, list]) => list.split(',').map((pair) => { const [a, b] = pair.split('='); return [`${country}:${a}`, b] })))

// geonameid, isolanguage, name, preferred, short, colloquial, historic
const local = new Map()
const known = new Set()
for (const [, id, language, name, preferred, , colloquial, historic] of names) {
  if (language === 'link' && name.includes('wikipedia')) known.add(id)
  if (language !== 'it' || colloquial === '1' || historic === '1' || /^(provincia|comune|via|città metropolitana) /i.test(name)) continue
  if (preferred === '1' || !local.has(id)) local.set(id, name)
}

const old = new Set(['PPLX', 'PPLH', 'PPLQ', 'PPLW', 'PPLCH', 'STLMT']) // districts, and places that are no more
const place = (r) => ({ id: r[0], name: r[1], lat: Number(r[4]), lon: Number(r[5]), kind: r[7], country: r[8], province: r[11], people: Number(r[14]) })
const chosen = [
  // Towns always; hamlets when somebody lives there, or somebody wrote about them.
  ...italy.filter((r) => r[6] === 'P' && !old.has(r[7]) && !/^(via|viale|strada|corso|piazza|provinciale) /i.test(r[1])).map(place).filter((p) => /^PPL[AC]/.test(p.kind) || p.people >= 200 || known.has(p.id))
    .map((p) => ({ ...p, name: local.get(p.id) ?? p.name, region: /^PPL(C|A|A2)$/.test(p.kind) ? 'IT' : /^[A-Z]{2}$/.test(p.province) ? `IT-${p.province}` : 'IT' })),
  ...world.filter((r) => r[8] !== 'IT' && !old.has(r[7])).map(place).filter((p) => p.people >= 2000 || p.kind === 'PPLC')
    .map((p) => ({ ...p, name: exonyms.get(`${p.country}:${p.name}`) ?? p.name, region: p.country })),
].sort((a, b) => a.lat - b.lat)

// The boroughs in the heart of a big city are that city.
const km = (a, b) => Math.hypot(a.lat - b.lat, (a.lon - b.lon) * Math.cos(a.lat * Math.PI / 180)) * 111.2
const cities = chosen.filter((p) => p.people >= 200_000)
const kept = chosen.filter((p) => !cities.some((c) => c !== p && c.country === p.country && c.people >= p.people * 10 && km(p, c) < Math.sqrt(c.people / (Math.PI * 4000)) / 2))

const text = kept.map((p) => [p.name, p.region, p.lat.toFixed(3), p.lon.toFixed(3), p.people].join('\t')).join('\n')
const file = new URL('../shared/luoghi/luoghi.bin', import.meta.url)
writeFileSync(file, gzipSync(text, { level: 9 }))
console.log(`${kept.length} luoghi, ${readFileSync(file).length} byte`)
