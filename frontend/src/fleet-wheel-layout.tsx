import { formattedNumber, label } from './transport-model'
import type { Locale } from './transport-model'
import { positionText } from './fleet-tyre-model'
import type { Tyre, Vehicle } from './fleet-tyre-model'
import type { TyreDrag } from './fleet-tyre-drag'

type Props = {
  locale: Locale
  vehicle: Vehicle
  positions: string[]
  occupants: ReadonlyMap<string, Tyre>
  drag?: TyreDrag
  selected?: string
  canSelect: (position: string, tyre: Tyre | undefined) => boolean
  onSelect: (position: string, tyre: Tyre | undefined) => void
}

type Wheel = { position: string; column: number; side: 'L' | 'R'; inner: boolean }

export function WheelLayout({ locale, vehicle, positions, occupants, drag, selected, canSelect, onSelect }: Props) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const configured = vehicle.tyreCount != null
  const fitted = positions.filter(position => position !== 'SPARE' && occupants.has(position)).length
  const axles = new Map<string, Wheel[]>()
  const other: string[] = []

  for (const position of positions) {
    const wheel = configured && position.match(/^(FRONT|REAR|AXLE_(\d+))_(LH|RH)(?:_(INNER|OUTER))?$/)
    if (!wheel) {
      other.push(position)
      continue
    }
    const row = wheel[2] ?? wheel[1]!
    const inner = wheel[4] === 'INNER'
    const side = wheel[3] === 'LH' ? 'L' : 'R'
    const column = side === 'L' ? (inner ? 2 : 1) : (inner ? 4 : 5)
    const slot: Wheel = { position, column, side, inner }
    const current = axles.get(row)
    if (current) current.push(slot)
    else axles.set(row, [slot])
  }

  function renderWheel(position: string, code?: string, column?: number) {
    const tyre = occupants.get(position)
    const status = tyre ? l('Fitted', 'مركب') : l('Empty', 'فارغ')
    const positionName = positionText(position, locale)
    const title = [code, positionName, status, tyre?.serial].filter(Boolean).join(' · ')
    const contents = <>
      <span className="tyre-wheel-label" dir={code ? 'ltr' : 'auto'}>{code ?? positionName}</span>
      <span className="tyre-wheel-status" dir="auto">{status}</span>
      {tyre && <bdi className="tyre-wheel-serial">{tyre.serial}</bdi>}
    </>
    const props = {
      ...drag?.dropProps({ kind: 'wheel', vehicleId: vehicle.id, position }),
      ...(tyre && !vehicle.onTrip ? drag?.dragProps(tyre) : undefined),
      className: 'tyre-wheel',
      'data-position': position,
      'data-fitted': Boolean(tyre),
      'data-selected': selected === position,
      style: column ? { gridColumn: column } : undefined,
      title,
    }
    if (!canSelect(position, tyre)) return <div key={position} {...props}>{contents}</div>
    return <button key={position} {...props} type="button" aria-label={title}
      aria-pressed={selected == null ? undefined : selected === position} onClick={() => onSelect(position, tyre)}>{contents}</button>
  }

  return <figure className="tyre-layout">
    <figcaption>
      {vehicle.tyreCount != null
        ? l(`${formattedNumber(fitted, locale)} of ${formattedNumber(vehicle.tyreCount, locale)} road tyres fitted`,
          `تم تركيب ${formattedNumber(fitted, locale)} من ${formattedNumber(vehicle.tyreCount, locale)} إطارات سير`)
        : l('Set Number of tyres in the vehicle master to see the axle layout. Existing wheel positions are shown below.',
          'حدد عدد الإطارات في سجل المركبة لعرض تخطيط المحاور. تظهر مواضع العجلات الحالية أدناه.')}
    </figcaption>
    {axles.size > 0 && <div className="tyre-chassis" dir="ltr" data-kind={vehicle.kind}>
      <div className="tyre-chassis-front">
        <span dir="auto">{l('Left side', 'الجانب الأيسر')}</span>
        <span className="tyre-cab" dir="auto">{vehicle.kind === 'TRAILER' ? l('Tow end', 'جهة السحب') : l('Front', 'الأمام')}</span>
        <span dir="auto">{l('Right side', 'الجانب الأيمن')}</span>
      </div>
      {[...axles.entries()].map(([row, wheels], index) => {
        const n = formattedNumber(index + 1, locale)
        const axleLabel = l(`Axle ${n}`, `المحور ${n}`)
        return <div key={row} className="tyre-axle" role="group" aria-label={axleLabel}>
          <span className="tyre-axle-label" dir="auto" aria-hidden="true">{axleLabel}</span>
          {wheels.sort((first, second) => first.column - second.column).map(wheel => {
            const paired = wheels.some(other => other.side === wheel.side && other.inner !== wheel.inner)
            const code = `${index + 1}${wheel.side}${paired ? (wheel.inner ? 'I' : 'O') : ''}`
            return renderWheel(wheel.position, code, wheel.column)
          })}
        </div>
      })}
    </div>}
    {other.length > 0 && <div className="tyre-other-wheels">{other.map(position => renderWheel(position))}</div>}
  </figure>
}
