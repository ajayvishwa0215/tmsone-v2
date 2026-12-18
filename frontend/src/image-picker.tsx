import { useRef, useState, type DragEvent } from 'react'
import { label as translate, type Locale } from './transport-model'
import './image-picker.css'

export function ImagePicker({ locale, onChoose, disabled, label, hint }: {
  locale: Locale; onChoose: (file: File) => void; disabled?: boolean; label: string; hint: string
}) {
  const input = useRef<HTMLInputElement>(null)
  const [over, setOver] = useState(false)

  function drop(event: DragEvent<HTMLDivElement>) {
    event.preventDefault()
    setOver(false)
    const file = event.dataTransfer.files.item(0)
    if (!disabled && file) onChoose(file)
  }

  return <div className="image-picker" data-dragging={over && !disabled}
    onDragOver={event => {
      event.preventDefault()
      event.dataTransfer.dropEffect = disabled ? 'none' : 'copy'
      if (!disabled) setOver(true)
    }}
    onDragLeave={event => {
      if (!(event.relatedTarget instanceof Node) || !event.currentTarget.contains(event.relatedTarget)) setOver(false)
    }} onDrop={drop}>
    <p className="image-picker__instructions">{translate(locale, 'Drop an image here or choose a file', 'أفلت صورة هنا أو اختر ملفًا')}</p>
    <p className="image-picker__hint">{hint}</p>
    <input ref={input} type="file" aria-label={label} accept="image/png,image/jpeg,image/webp,.png,.jpg,.jpeg,.webp"
      disabled={disabled} hidden onChange={event => {
        const file = event.currentTarget.files?.item(0)
        event.currentTarget.value = ''
        if (file && !disabled) onChoose(file)
      }} />
    <button type="button" className="small-button" disabled={disabled} onClick={() => input.current?.click()}>{label}</button>
  </div>
}
