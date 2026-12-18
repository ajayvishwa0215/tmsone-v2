import { useRef, useState } from 'react'
import type { DragEvent } from 'react'
import type { Tyre } from './fleet-tyre-model'
import type { Locale } from './transport-model'
import { label } from './transport-model'
import './fleet-tyre-drag.css'

export type TyreDropTarget =
  | { kind: 'wheel'; vehicleId: string; position: string }
  | { kind: 'stock' | 'retread' | 'scrap' }

const tyreDragType = 'application/x-tmsone-tyre'

export function useTyreDrag(
  choose: (tyre: Tyre, target: TyreDropTarget) => void,
  canDrop: (tyre: Tyre, target: TyreDropTarget) => boolean,
) {
  const dragged = useRef<Tyre | null>(null)
  const [activeTyre, setActiveTyre] = useState<Tyre | null>(null)

  function finish() {
    dragged.current = null
    setActiveTyre(null)
  }

  function dragProps(tyre: Tyre) {
    return {
      draggable: true,
      onDragStart(event: DragEvent<HTMLElement>) {
        event.dataTransfer.setData(tyreDragType, tyre.id)
        event.dataTransfer.effectAllowed = 'move'
        dragged.current = tyre
        setActiveTyre(tyre)
      },
      onDragEnd: finish,
    }
  }

  function dropProps(target: TyreDropTarget) {
    return {
      'data-tyre-drop': activeTyre ? (canDrop(activeTyre, target) ? 'ready' : 'blocked') : undefined,
      onDragOver(event: DragEvent<HTMLElement>) {
        if (!dragged.current || !event.dataTransfer.types.includes(tyreDragType)) return
        const allowed = canDrop(dragged.current, target)
        event.dataTransfer.dropEffect = allowed ? 'move' : 'none'
        if (allowed) event.preventDefault()
      },
      onDrop(event: DragEvent<HTMLElement>) {
        const tyre = dragged.current
        if (!tyre || event.dataTransfer.getData(tyreDragType) !== tyre.id) return
        event.preventDefault()
        event.stopPropagation()
        finish()
        if (canDrop(tyre, target)) choose(tyre, target)
      },
    }
  }

  return { activeTyre, canDrop, dragProps, dropProps }
}

export type TyreDrag = ReturnType<typeof useTyreDrag>

type MovementToolsProps = {
  locale: Locale
  stock: Tyre[]
  drag: TyreDrag
  selectedTyre?: Tyre | null
  onSelect(tyre?: Tyre): void
  onDestination(target: TyreDropTarget): void
  onReturnToStock?: () => void
  allowActions: boolean
}

export function TyreMovementTools({ locale, stock, drag, selectedTyre, onSelect, onDestination, onReturnToStock, allowActions }: MovementToolsProps) {
  const [search, setSearch] = useState('')
  const l = (en: string, ar: string) => label(locale, en, ar)
  const query = search.toLocaleLowerCase(locale).trim()
  const matches = stock.filter(tyre => [tyre.serial, tyre.brandModel, tyre.tyreSize, tyre.storeLocation]
    .some(value => value?.toLocaleLowerCase(locale).includes(query)))
  const heading = l('Warehouse tyre stock', 'مخزون الإطارات في المستودع')
  const destinations = [
    { target: { kind: 'stock' } as const, title: l('Return to stock', 'إرجاع إلى المخزون'),
      help: l('Drop a fitted tyre here or select one to remove.', 'أسقط إطاراً مركباً هنا أو اختر إطاراً لإزالته.') },
    { target: { kind: 'retread' } as const, title: l('Retread', 'التجديد'), help: l('Send to a retreader', 'إرسال إلى جهة التجديد') },
    { target: { kind: 'scrap' } as const, title: l('Scrap', 'الإتلاف'), help: l('Record disposal', 'تسجيل التخلص من الإطار') },
  ]

  return <aside className="tyre-movement-tools" aria-label={l('Fitment and tyre destinations', 'تركيب الإطارات ووجهاتها')}>
    <section className="tyre-movement-stock" aria-label={heading}>
      <h3>{heading}</h3>
      {allowActions && stock.length > 0 && <>
        <p>{l('Drag a tyre to a wheel, or select a tyre and then choose a position.',
          'اسحب إطاراً إلى عجلة، أو حدد الإطار ثم اختر موضعه.')}</p>
        <input type="search" value={search} onChange={event => setSearch(event.currentTarget.value)}
          aria-label={l('Find a stock tyre', 'البحث عن إطار في المخزون')}
          placeholder={l('Find a stock tyre', 'البحث عن إطار في المخزون')} />
      </>}
      {matches.length > 0 ? <ul className="tyre-movement-stock-list">
        {matches.map(tyre => <li key={tyre.id}>
          {allowActions ? <button type="button" className="tyre-movement-stock-item"
            aria-pressed={selectedTyre?.id === tyre.id} {...drag.dragProps(tyre)}
            onClick={() => onSelect(selectedTyre?.id === tyre.id ? undefined : tyre)}>
            <strong><bdi>{tyre.serial}</bdi></strong>
            <small>{tyre.brandModel} · <bdi>{tyre.tyreSize}</bdi></small>
            {tyre.storeLocation && <small>{tyre.storeLocation}</small>}
          </button> : <div className="tyre-movement-stock-item">
            <strong><bdi>{tyre.serial}</bdi></strong>
            <small>{tyre.brandModel} · <bdi>{tyre.tyreSize}</bdi></small>
            {tyre.storeLocation && <small>{tyre.storeLocation}</small>}
          </div>}
        </li>)}
      </ul> : <p role="status">{query
        ? l('No stock tyres match your search.', 'لا توجد إطارات في المخزون تطابق البحث.')
        : l('No tyres are in stock.', 'لا توجد إطارات في المخزون.')}</p>}
    </section>
    {allowActions && <div className="tyre-movement-destinations" aria-label={l('Tyre destinations', 'وجهات الإطارات')}>
      {destinations.map(({ target, title, help }) => {
        const activate = target.kind === 'stock' ? onReturnToStock
          : selectedTyre != null && drag.canDrop(selectedTyre, target) ? () => onDestination(target) : undefined
        return <button type="button" key={target.kind} className="tyre-movement-bin" data-destination={target.kind} aria-disabled={!activate}
          {...drag.dropProps(target)} onClick={activate}>
          <strong>{title}</strong>
          <small>{help}</small>
        </button>
      })}
    </div>}
  </aside>
}
