import { useId, useState } from 'react'
import type { FormEvent, ReactNode } from 'react'
import { api, ApiError } from './api'
import { EntryDrawer } from './entry-drawer'
import { body, errorText, formattedNumber, label, numberOf, optionalNumber, optionalText, textOf } from './transport-model'
import type { Locale } from './transport-model'
import { choices, SelectField, TextArea, TextField } from './transport-ui'
import { disposalReasons, movementReasons, plusDays, positionText, removalReasons, tyreConditions, tyreModeTitle, wheelFitments } from './fleet-tyre-model'
import type { Tyre, TyreDetail, TyreInventory, TyreMode, WheelSelection } from './fleet-tyre-model'
import { WheelLayout } from './fleet-wheel-layout'

type FormProps = {
  base: string; locale: Locale; inventory: TyreInventory; mode: TyreMode; tyre: Tyre | undefined
  wheel?: WheelSelection; onChooseRemoval?: (tyre: Tyre) => void
  selector?: ReactNode; onCancel: () => void; onSaved: (detail: TyreDetail) => void
}

export function TyreMasterEditor({ base, locale, tyre, currency, asOf, onCancel, onSaved }: {
  base: string; locale: Locale; tyre: Tyre; currency: string; asOf: string
  onCancel: () => void; onSaved: (detail: TyreDetail) => void
}) {
  const l = (english: string, arabic: string) => label(locale, english, arabic)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy) return
    const values = new FormData(event.currentTarget)
    const payload = {
      brandModel: textOf(values, 'brandModel'),
      tyreSize: textOf(values, 'tyreSize'),
      supplier: optionalText(values, 'supplier'),
      purchasedOn: textOf(values, 'purchasedOn'),
      purchaseCost: optionalNumber(values, 'purchaseCost'),
    }
    if (!payload.brandModel || !payload.tyreSize) {
      setError(l('Enter a brand / model and tyre size.', 'أدخل العلامة التجارية / الطراز ومقاس الإطار.'))
      return
    }
    setError('')
    setBusy(true)
    try {
      onSaved(await api<TyreDetail>(`${base}/${tyre.id}/master`, body('PUT', payload)))
    } catch (failure) {
      const code = failure instanceof ApiError ? failure.code : undefined
      if (code === 'TYRE_PURCHASE_DATE_IN_FUTURE') {
        setError(l('Purchase date cannot be in the future.', 'لا يمكن أن يكون تاريخ الشراء في المستقبل.'))
      } else if (code === 'TYRE_PURCHASE_DATE_AFTER_LIFECYCLE') {
        setError(l('Purchase date cannot be after the tyre’s first recorded activity.',
          'لا يمكن أن يكون تاريخ الشراء بعد أول نشاط مسجل للإطار.'))
      } else {
        setError(errorText(failure, locale))
      }
    } finally {
      setBusy(false)
    }
  }

  return <EntryDrawer title={l('Edit tyre master', 'تعديل البيانات الأساسية للإطار')} busy={busy} onClose={onCancel}>
    <form onSubmit={submit} className="tyre-editor tyre-master-editor">
      <fieldset className="tr-grid" disabled={busy}>
        <TextField title={l('Tyre serial number', 'الرقم التسلسلي للإطار')} name="serial" value={tyre.serial} readOnly dir="ltr" />
        <TextField title={l('Brand / model', 'العلامة التجارية / الطراز')} name="brandModel" maxLength={180} required defaultValue={tyre.brandModel} />
        <TextField title={l('Tyre size', 'مقاس الإطار')} name="tyreSize" maxLength={90} required defaultValue={tyre.tyreSize} />
        <TextField title={l('Supplier', 'المورد')} name="supplier" maxLength={180} defaultValue={tyre.supplier ?? ''} />
        <TextField title={l('Purchase date', 'تاريخ الشراء')} name="purchasedOn" type="date" max={asOf} required defaultValue={tyre.purchasedOn} />
        <TextField title={`${l('Unit cost', 'سعر الوحدة')} (${currency})`} name="purchaseCost" type="number"
          min="0" max="999999999999.99" step="0.01" defaultValue={tyre.purchaseCost ?? ''} />
      </fieldset>
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="entry-actions">
        <button className="secondary" type="button" onClick={onCancel} disabled={busy}>{l('Cancel', 'إلغاء')}</button>
        <button className="primary" type="submit" disabled={busy}>{busy ? l('Saving…', 'جارٍ الحفظ…') : l('Save changes', 'حفظ التغييرات')}</button>
      </div>
    </form>
  </EntryDrawer>
}

export function TyreEditor({ base, locale, inventory, mode, tyre, wheel, onChooseRemoval, selector, onCancel, onSaved }: FormProps) {
  const l = (english: string, arabic: string) => label(locale, english, arabic)
  const storeOptions = useId()
  const source = inventory.vehicles.find(vehicle => vehicle.id === tyre?.vehicleId)
  const directMove = mode === 'move' ? wheel : undefined
  const directSwap = directMove?.action === 'swap'
  const [vehicleId, setVehicleId] = useState(directMove?.vehicleId ?? (source?.onTrip ? '' : source?.id ?? ''))
  const [position, setPosition] = useState(directMove?.position ?? '')
  const [swap, setSwap] = useState(directSwap)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const destination = inventory.vehicles.find(vehicle => vehicle.id === vehicleId)
  const currentVehicle = source ? `${source.code} · ${source.name}` : l('Store', 'المخزن')
  const sourcePosition = tyre?.position ? `${currentVehicle} · ${positionText(tyre.position, locale)}` : (tyre?.storeLocation ?? currentVehicle)
  const available = inventory.vehicles.filter(vehicle => !vehicle.onTrip)
  const occupants = wheelFitments(inventory.tyres, mode === 'remove' ? source?.id ?? '' : vehicleId)
  const destinationPositions = destination?.positions ?? inventory.positions
  const targetTyre = occupants.get(position)
  const title = directMove ? {
    fit: l('Fit tyre', 'تركيب إطار'), move: l('Move tyre', 'نقل إطار'),
    swap: l('Confirm tyre swap', 'تأكيد تبديل الإطارات'), remove: tyreModeTitle(mode, locale),
  }[directMove.action] : tyreModeTitle(mode, locale)
  const blockingSource = source?.onTrip && ['remove', 'move', 'send', 'dispose'].includes(mode)
  const tyreMissing = mode !== 'register' && !tyre
  const noChoices = mode === 'move' && available.length === 0
  const targetChanged = directSwap ? targetTyre?.currentFitmentId !== directMove.swapWithFitmentId : Boolean(targetTyre)
  const unavailableSlot = Boolean(directMove && (!destination || destination.onTrip || !destinationPositions.includes(position) || targetChanged))
  const blocked = busy || !!blockingSource || noChoices || unavailableSlot

  const canMoveTo = (position: string, parked: Tyre | undefined) =>
    !(tyre?.vehicleId === vehicleId && tyre.position === position) && (!parked || (!!source && swap))

  const day = (title: string, name: string, value = inventory.asOf) => <TextField title={title} name={name} type="date" required
    defaultValue={value} max={inventory.asOf} />
  const store = (title: string) => <TextField title={title} name="storeLocation" maxLength={120} required list={storeOptions}
    defaultValue={tyre?.storeLocation ?? ''} />
  const price = (title: string, name: string) => <TextField title={`${title} (${inventory.currency})`} name={name}
    type="number" min="0" step="0.01" max="999999999999.99" required />
  const tread = (title: string, name: string, defaultValue?: number) => <TextField title={`${title} (${l('mm', 'مم')})`} name={name}
    type="number" min="0" max="60" step="0.01" required defaultValue={defaultValue} />
  const odometer = (title: string, name: string, min: number, required: boolean, defaultValue?: number) =>
    <TextField title={`${title} (${l('km', 'كم')})`} name={name} type="number" min={min} max={99999999} step="1" required={required}
      defaultValue={defaultValue} />

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (blocked || tyreMissing || (mode === 'move' && (!vehicleId || !destinationPositions.includes(position) || !canMoveTo(position, occupants.get(position))))) return
    setError('')
    const values = new FormData(event.currentTarget)
    const text = (key: string) => textOf(values, key)
    const number = (key: string) => numberOf(values, key)
    const optional = (key: string) => optionalText(values, key)
    const notes = optional('notes')
    const fitmentId = tyre?.currentFitmentId ?? null
    const ref = tyre?.id ?? ''
    let path: string
    let payload: unknown
    switch (mode) {
      case 'register':
        path = base
        payload = { serial: text('serial'), brandModel: text('brandModel'), tyreSize: text('tyreSize'), purchasedOn: text('purchasedOn'),
          purchaseCost: number('purchaseCost'), initialTreadMm: number('initialTreadMm'), supplier: optional('supplier'), storeLocation: text('storeLocation'), notes }
        break
      case 'inspect':
        path = `${base}/${ref}/inspections`
        payload = { fitmentId, inspectedOn: text('inspectedOn'), treadMm: number('treadMm'), pressurePsi: number('pressurePsi'), condition: text('condition'),
          inspector: text('inspector'), observedOdometerKm: optionalNumber(values, 'observedOdometerKm'), nextInspectionOn: optional('nextInspectionOn'), notes }
        break
      case 'move':
        path = `${base}/${ref}/movements`
        payload = { fitmentId, vehicleId, position, fromOdometerKm: optionalNumber(values, 'fromOdometerKm'), toOdometerKm: number('toOdometerKm'),
          movedOn: text('movedOn'), reason: text('reason'), swap, swapWithFitmentId: directMove?.swapWithFitmentId, notes }
        break
      case 'remove':
        path = `${base}/${ref}/remove`
        payload = { fitmentId, odometerKm: number('odometerKm'), removedOn: text('removedOn'), storeLocation: text('storeLocation'), reason: text('reason'), notes }
        break
      case 'send':
        path = `${base}/${ref}/retreads`
        payload = { fitmentId, removedOdometerKm: optionalNumber(values, 'removedOdometerKm'), sentOn: text('sentOn'), treadMm: number('treadMm'),
          supplier: text('supplier'), pattern: text('pattern'), expectedOn: text('expectedOn'), quotedCost: number('quotedCost'), notes }
        break
      case 'receive':
        if (!tyre?.pendingRetreadId) {
          setError(l('Refresh the tyre record to find its open retread request.', 'حدّث سجل الإطار للعثور على طلب التجديد المفتوح.'))
          return
        }
        path = `${base}/${ref}/retreads/${tyre.pendingRetreadId}/receive`
        payload = { returnedOn: text('returnedOn'), actualCost: number('actualCost'), returnedTreadMm: number('returnedTreadMm'),
          storeLocation: text('storeLocation'), receiptReference: optional('receiptReference'), notes }
        break
      case 'dispose':
        path = `${base}/${ref}/dispose`
        payload = { fitmentId, removedOdometerKm: optionalNumber(values, 'removedOdometerKm'), disposedOn: text('disposedOn'), reason: text('reason'), notes }
        break
    }
    setBusy(true)
    try {
      const result = await api<TyreDetail>(path, body('POST', payload))
      onSaved(result)
    } catch (failure) {
      setError(errorText(failure, locale))
    } finally {
      setBusy(false)
    }
  }

  return <EntryDrawer title={title} busy={busy} onClose={onCancel}>
    <form onSubmit={submit} className="tyre-editor">
      <datalist id={storeOptions}>{inventory.storeLocations.map(item => <option key={item} value={item} />)}</datalist>
      {selector && <div className="tyre-selector">{selector}</div>}
      {tyre && <p className="tr-note"><strong>{tyre.serial}</strong> · {tyre.brandModel} · {sourcePosition}</p>}
      {blockingSource && <p className="tr-error" role="alert">{l('The source vehicle is on an active trip. Complete the trip before changing its wheels.', 'المركبة المصدر في رحلة نشطة. أكمل الرحلة قبل تغيير الإطارات.')}</p>}
      {noChoices && <p className="tr-note">{l('Add a vehicle or trailer in Fleet Management, or close its active trip before fitting a tyre.', 'أضف مركبة أو مقطورة في إدارة الأسطول، أو أغلق رحلتها النشطة قبل تركيب الإطار.')}</p>}
      {unavailableSlot && <p className="tr-error" role="alert">{l('This wheel position is no longer available. Reopen the layout and choose a position.', 'موضع العجلة هذا لم يعد متاحاً. أعد فتح التخطيط واختر موضعاً.')}</p>}
      {!tyreMissing && <fieldset className="tr-grid" disabled={blocked}>
        {mode === 'register' && <>
          <TextField title={l('Tyre serial number', 'الرقم التسلسلي للإطار')} name="serial" maxLength={60} required />
          <TextField title={l('Brand / model', 'العلامة التجارية / الطراز')} name="brandModel" maxLength={180} required />
          <TextField title={l('Tyre size', 'مقاس الإطار')} name="tyreSize" maxLength={90} required />
          {day(l('Purchase date', 'تاريخ الشراء'), 'purchasedOn')}
          {price(l('Unit cost', 'سعر الوحدة'), 'purchaseCost')}
          {tread(l('Initial tread depth', 'عمق النقشة الأولي'), 'initialTreadMm')}
          <TextField title={l('Supplier', 'المورد')} name="supplier" maxLength={180} />
          {store(l('Store location', 'موقع التخزين'))}
        </>}
        {mode === 'inspect' && <>
          <TextField title={l('Vehicle / wheel position', 'المركبة / موضع العجلة')} value={sourcePosition} readOnly />
          {day(l('Inspection date', 'تاريخ الفحص'), 'inspectedOn')}
          {tread(l('Tread depth', 'عمق النقشة'), 'treadMm', tyre?.treadMm)}
          <TextField title={l('Pressure (psi)', 'الضغط (رطل/بوصة²)')} name="pressurePsi" type="number" min="0" max="400" step="0.01" required />
          <SelectField title={l('Condition', 'الحالة الفنية')} name="condition" defaultValue={tyre?.condition ?? 'GOOD'}>{choices(tyreConditions, locale)}</SelectField>
          <TextField title={l('Inspector', 'الفاحص')} name="inspector" maxLength={180} required />
          {source && odometer(l('Observed odometer', 'قراءة العداد المسجلة'), 'observedOdometerKm', source.odometerKm, false)}
          <TextField title={l('Next inspection date', 'موعد الفحص التالي')} name="nextInspectionOn" type="date" />
        </>}
        {mode === 'move' && <>
          <TextField title={l('From vehicle / position', 'من المركبة / الموضع')} value={sourcePosition} readOnly />
          {directMove ? <>
            <TextField title={l('To vehicle / trailer', 'إلى المركبة / المقطورة')} value={destination ? `${destination.code} · ${destination.name}` : ''} readOnly />
            <TextField title={l('To wheel position', 'موضع العجلة الجديد')} value={positionText(position, locale)} readOnly />
            {directSwap && targetTyre && <TextField title={l('Swap with tyre', 'الإطار المقابل للتبديل')} value={targetTyre.serial} readOnly />}
          </> : <>
            <SelectField searchable={locale} title={l('To vehicle / trailer', 'إلى المركبة / المقطورة')} value={vehicleId} required onChange={event => {
              setVehicleId(event.target.value); setPosition('')
            }}>
              <option value="">{l('Select a vehicle', 'اختر مركبة')}</option>
              {available.map(vehicle => <option key={vehicle.id} value={vehicle.id}>{vehicle.code} · {vehicle.name} · {formattedNumber(vehicle.odometerKm, locale)} {l('km', 'كم')}</option>)}
            </SelectField>
            <SelectField title={l('To wheel position', 'موضع العجلة الجديد')} value={position} required disabled={!destination}
              onChange={event => setPosition(event.target.value)}>
              <option value="">{l('Select a wheel position', 'اختر موضع العجلة')}</option>
              {destination && destinationPositions.map(wheel => {
                const parked = occupants.get(wheel)
                return <option key={wheel} value={wheel} disabled={!canMoveTo(wheel, parked)}>{positionText(wheel, locale)}{parked ? ` · ${parked.serial}` : ''}</option>
              })}
            </SelectField>
            {destination && <div className="tr-wide">
              <WheelLayout locale={locale} vehicle={destination} positions={destinationPositions} occupants={occupants}
                selected={position} canSelect={canMoveTo} onSelect={setPosition} />
            </div>}
          </>}
          {source && source.id !== vehicleId && odometer(l('Source odometer', 'عداد المركبة المصدر'), 'fromOdometerKm', source.odometerKm, true, source.odometerKm)}
          {destination && <div key={destination.id}>{odometer(l('Destination odometer', 'عداد مركبة الوجهة'), 'toOdometerKm', destination.odometerKm, true, destination.odometerKm)}</div>}
          {day(l('Movement date', 'تاريخ النقل'), 'movedOn')}
          <SelectField title={l('Reason', 'السبب')} name="reason" defaultValue={source
            ? (directMove && source.id !== vehicleId ? 'VEHICLE_TRANSFER' : 'ROTATION')
            : (tyre?.retreadCount ? 'RETREAD_RETURN' : 'INITIAL_FIT')}>{choices(movementReasons, locale)}</SelectField>
          {source && !directMove && <label className="tyre-checkbox"><input type="checkbox" checked={swap} onChange={event => {
            setSwap(event.target.checked); if (!event.target.checked && occupants.has(position)) setPosition('')
          }} />{l('Swap with tyre already fitted', 'التبديل مع الإطار المركب')}
          </label>}
        </>}
        {mode === 'remove' && <>
          {source && !wheel && <div className="tr-wide">
            <WheelLayout locale={locale} vehicle={source} positions={source.positions ?? inventory.positions} occupants={occupants}
              selected={tyre?.position ?? ''} canSelect={(_position, fitted) => Boolean(fitted && onChooseRemoval)}
              onSelect={(_position, fitted) => { if (fitted) onChooseRemoval?.(fitted) }} />
          </div>}
          {odometer(l('Odometer at removal', 'العداد عند الإزالة'), 'odometerKm', source?.odometerKm ?? 0, true, source?.odometerKm)}
          {day(l('Removed on', 'تاريخ الإزالة'), 'removedOn')}
          {store(l('Return to store', 'إرجاع إلى المخزن'))}
          <SelectField title={l('Removal reason', 'سبب الإزالة')} name="reason" required>
            <option value="">{l('Select a reason', 'اختر سبباً')}</option>{choices(removalReasons, locale)}
          </SelectField>
        </>}
        {mode === 'send' && <>
          <TextField title={l('Removed from vehicle / position', 'أزيل من المركبة / الموضع')} value={sourcePosition} readOnly />
          {source && odometer(l('Odometer at removal', 'العداد عند الإزالة'), 'removedOdometerKm', source.odometerKm, true, source.odometerKm)}
          {tread(l('Tread depth', 'عمق النقشة'), 'treadMm', tyre?.treadMm)}
          {day(l('Sent on', 'تاريخ الإرسال'), 'sentOn')}
          <TextField title={l('Retread supplier', 'مورد التجديد')} name="supplier" required maxLength={180} />
          <TextField title={l('Retread pattern', 'نمط التجديد')} name="pattern" required maxLength={120} />
          <TextField title={l('Estimated return', 'موعد العودة المتوقع')} name="expectedOn" type="date" defaultValue={plusDays(inventory.asOf, 7)} required />
          {price(l('Quoted cost', 'التكلفة المقدرة'), 'quotedCost')}
          <p className="tr-note tr-wide">{l('Quoted cost is an estimate. Actual cost is recorded when the tyre is received.', 'التكلفة المقدرة تقدير فقط. تسجّل التكلفة الفعلية عند استلام الإطار.')}</p>
        </>}
        {mode === 'receive' && <>
          {day(l('Received on', 'تاريخ الاستلام'), 'returnedOn')}
          {price(l('Actual cost', 'التكلفة الفعلية'), 'actualCost')}
          {tread(l('Tread depth after retread', 'عمق النقشة بعد التجديد'), 'returnedTreadMm')}
          {store(l('Return to store', 'إرجاع إلى المخزن'))}
          <TextField title={l('Receipt / supplier invoice reference', 'مرجع الإيصال / فاتورة المورد')} name="receiptReference" maxLength={120} />
        </>}
        {mode === 'dispose' && <>
          {source && <TextField title={l('Vehicle / wheel position', 'المركبة / موضع العجلة')} value={sourcePosition} readOnly />}
          {source && odometer(l('Odometer at removal', 'العداد عند الإزالة'), 'removedOdometerKm', source.odometerKm, true, source.odometerKm)}
          {day(l('Disposal date', 'تاريخ التخلص'), 'disposedOn')}
          <SelectField title={l('Disposal reason', 'سبب التخلص')} name="reason" required>
            <option value="">{l('Select a reason', 'اختر سبباً')}</option>{choices(disposalReasons, locale)}
          </SelectField>
          <p className="tr-note tr-wide">{l('Disposal removes the tyre from available stock and retains its full serial history.', 'يزيل التخلص الإطار من المخزون المتاح مع الاحتفاظ بسجله الكامل.')}</p>
          <label className="tyre-checkbox tr-wide"><input type="checkbox" required />{l('Confirm disposal of this tyre', 'تأكيد التخلص من هذا الإطار')}</label>
        </>}
        <TextArea title={l('Notes / reference', 'ملاحظات / مرجع')} name="notes" maxLength={2000} />
      </fieldset>}
      {error && <p className="tr-error" role="alert">{error}</p>}
      {!tyreMissing && <div className="entry-actions">
        <button className="secondary" type="button" onClick={onCancel} disabled={busy}>{l('Cancel', 'إلغاء')}</button>
        <button className="primary" type="submit" disabled={blocked}>{busy ? l('Saving…', 'جارٍ الحفظ…') : directSwap ? l('Swap tyres', 'تبديل الإطارات') : title}</button>
      </div>}
    </form>
  </EntryDrawer>
}
