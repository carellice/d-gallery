import { useRef, useState } from 'react'
import { motion, useTransform, type MotionValue } from 'framer-motion'
import { count, type Item, type PhotoFace } from '../../../shared/media.ts'
import { assign, set, useStore } from '../lib/store.ts'
import { Bouncy, Field, Gap, GoldButton, gold, OptionRow, Sheet } from '../components/ui.tsx'
import { enterDefault } from '../components/motion.ts'
import { Portrait } from './Folders.tsx'

/** Who was found in the photo (Viewer.kt Frames). They are inside the picture: they move and grow with it. */
export function Frames({ item, faces, size, scale }: { item: Item; faces: PhotoFace[]; size: { w: number; h: number }; scale: MotionValue<number> }) {
  const fit = Math.min(size.w / Math.max(1, item.width), size.h / Math.max(1, item.height))
  const [w, h] = [item.width * fit, item.height * fit]
  const borderWidth = useTransform(scale, (s) => 2 / s)
  const label = useTransform(scale, (s) => 1 / s)
  return (
    <motion.div className="layer" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={enterDefault}>
      {faces.map((face) => {
        const [x, y, fw, fh] = face.box
        return (
          <Bouncy key={face.subject} onClick={() => set({ assigning: { item, face, faces } })} label={`${face.name || 'Senza nome'}: cambia`} className="face"
            style={{ left: (size.w - w) / 2 + x * w, top: (size.h - h) / 2 + y * h, width: fw * w, height: fh * h, borderWidth, borderColor: face.name ? gold : '#fff' }}>
            {/* Under the face, or at its top when below there is no picture left. */}
            <motion.div className="name t-label-l" style={{ scale: label, x: '-50%', top: y + fh > .9 ? -4 : undefined, color: face.name ? undefined : gold }}>{face.name || (face.animal ? 'Che animale è?' : 'Chi è?')}</motion.div>
          </Bouncy>
        )
      })}
    </motion.div>
  )
}

/** Whose face it really is (Viewer.kt Assign). */
export function Assigning() {
  const assigning = useStore((s) => s.assigning)
  const last = useRef(assigning)
  if (assigning) last.current = assigning // stays written while the sheet leaves
  return (
    <Sheet open={assigning != null} close={() => set({ assigning: null })} label="Chi è">
      {last.current && <Assign key={`${last.current.item.id}/${last.current.face.subject}`} face={last.current.face} faces={last.current.faces} />}
    </Sheet>
  )
}

function Assign({ face, faces }: { face: PhotoFace; faces: PhotoFace[] }) {
  const [name, setName] = useState('')
  const people = useStore((s) => s.people)
  const mine = people.find((p) => p.id === face.subject)
  const query = name.trim().toLowerCase()
  const others = people.filter((p) => p.animal === face.animal && p.id !== face.subject && (!query || p.name.toLowerCase().includes(query)))
  const known = others.some((p) => p.name.toLowerCase() === query)
  return (
    <>
      <h2 className="t-headline-s">{face.name ? `Non è ${face.name}?` : face.animal ? 'Che animale è?' : 'Chi è?'}</h2>
      <div className="t-body-m" style={{ padding: '4px 0 14px' }}>Tocca {face.animal ? 'quello giusto' : 'la persona giusta'} o scrivi un nome nuovo. Cambia solo in questa foto.</div>
      <Field value={name} onChange={setName} placeholder="Nome" icon="search" onDone={() => { if (query) void assign(null, name) }} />
      {query && !known && <><Gap h={12} /><GoldButton text={`È ${name.trim()}`} dense onClick={() => void assign(null, name)} /></>}
      <Gap h={8} />
      {mine && !mine.name && <OptionRow icon="edit" title="Dai un nome a tutto il gruppo" detail={`${count(mine.items.length, 'elemento', 'elementi')} con lo stesso volto`} onClick={() => set({ assigning: null, naming: mine })} />}
      {mine && <OptionRow icon={face.animal ? 'pets' : 'face'} title={face.animal ? 'È un altro animale' : 'È un’altra persona'} detail="Resta senza nome, per ora" onClick={() => void assign(null)} />}
      {others.length > 0 && (
        <div className="people" style={{ paddingTop: 14 }}>
          {others.map((p) => <Portrait key={p.id} person={p} open={() => void assign(p.id)} detail={faces.some((f) => f.subject === p.id) ? 'È qui: scambia' : undefined} />)}
        </div>
      )}
    </>
  )
}
