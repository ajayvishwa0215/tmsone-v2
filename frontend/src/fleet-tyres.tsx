import { GridTable } from './grid-table'
import { useEffect, useState } from 'react'
import type { ReactNode } from 'react'
import { api } from './api'
import { BulkExcelImport } from './bulk-excel-import'
import { choiceLabel, errorText, formattedNumber, label, money } from './transport-model'
import type { Locale } from './transport-model'
import { Block, choices, Empty, Facts, Metrics, SelectField, TextField } from './transport-ui'
import { disposalReasons, mayHandleTyre, movementReasons, positionText, removalReasons, tyreActions, tyreConditions,
  tyreCostPerKm, tyreDate, tyreModeTitle, tyreStatuses, wheelFitments } from './fleet-tyre-model'
import type { Tyre, TyreDetail, TyreInventory, TyreMode, Vehicle, WheelSelection } from './fleet-tyre-model'
import { TyreEditor, TyreMasterEditor } from './fleet-tyre-forms'
import { WheelLayout } from './fleet-wheel-layout'
import { TyreMovementTools, useTyreDrag } from './fleet-tyre-drag'
import type { TyreDropTarget } from './fleet-tyre-drag'
import { EntryDrawer } from './entry-drawer'
import { RecordHistoryButton } from './record-history'
import { FleetFilters, FleetWorkflow } from './fleet-workbench'
import './fleet-tyres.css'

type Props = { tenantId: string; branchId: string; locale: Locale; permissions: string[] }
type EditorOptions = { wheel?: WheelSelection; lockTyre?: boolean }
type Editor = { mode: TyreMode; tyreId: string } & EditorOptions
type Tab = 'fitment' | 'inspections' | 'retreads' | 'events'

const destinationModes = { stock: 'remove', retread: 'send', scrap: 'dispose' } as const

export function TyresWorkspace(props: Props) {
  return <ScopedTyres key={`${props.tenantId}:${props.branchId}`} {...props} />
}

function ScopedTyres({ tenantId, branchId, locale, permissions }: Props) {
  const l = (english: string, arabic: string) => label(locale, english, arabic)
  const base = `/api/v1/tenants/${tenantId}/branches/${branchId}/fleet-care/tyres`
  const [inventory, setInventory] = useState<TyreInventory | null>(null)
  const [selected, setSelected] = useState('')
  const [detail, setDetail] = useState<TyreDetail | null>(null)
  const [revision, setRevision] = useState(0)
  const [error, setError] = useState('')
  const [detailError, setDetailError] = useState('')
  const [savingNotice, setSavingNotice] = useState(false)
  const [search, setSearch] = useState('')
  const [status, setStatus] = useState('')
  const [dueOnly, setDueOnly] = useState(false)
  const [vehicleId, setVehicleId] = useState('')
  const [trailerId, setTrailerId] = useState('')
  const [stockId, setStockId] = useState('')
  const [editor, setEditor] = useState<Editor | null>(null)
  const [excelOpen, setExcelOpen] = useState(false)
  const canCreate = permissions.includes('fleet_care.create')
  const canUpdate = permissions.includes('fleet_care.update')
  const drag = useTyreDrag(onDrop, canDrop)

  useEffect(() => {
    const controller = new AbortController()
    void api<TyreInventory>(base, { signal: controller.signal }).then(result => {
      setInventory(result); setError('')
    }).catch(failure => { if (!controller.signal.aborted) setError(errorText(failure, locale)) })
    return () => controller.abort()
  }, [base, locale, revision])

  useEffect(() => {
    if (!selected) return
    const controller = new AbortController()
    void api<TyreDetail>(`${base}/${selected}`, { signal: controller.signal }).then(result => {
      setDetail(result); setDetailError('')
    }).catch(failure => { if (!controller.signal.aborted) setDetailError(errorText(failure, locale)) })
    return () => controller.abort()
  }, [base, locale, revision, selected])

  function openRecord(tyreId: string) {
    if (tyreId !== selected) { setDetail(null); setDetailError('') }
    setSelected(tyreId)
  }

  function openEditor(mode: TyreMode, tyreId?: string, options: EditorOptions = {}) {
    if (!inventory) return
    const eligible = inventory.tyres.filter(tyre => mayEditTyre(mode, tyre, options.wheel))
    const requested = eligible.find(tyre => tyre.id === (tyreId || selected))
    if (options.lockTyre && !requested) return
    const initial = requested ?? eligible[0]
    setEditor({ mode, tyreId: initial?.id ?? '', ...options })
    setSavingNotice(false)
  }

  function canDrop(tyre: Tyre, target: TyreDropTarget) {
    if (!canUpdate || !inventory) return false
    const source = inventory.vehicles.find(vehicle => vehicle.id === tyre.vehicleId)
    if (tyre.status === 'FITTED' && (!source || source.onTrip || !tyre.currentFitmentId)) return false
    if (target.kind !== 'wheel') return mayHandleTyre(destinationModes[target.kind], tyre)
    if (!mayHandleTyre('move', tyre) || (tyre.vehicleId === target.vehicleId && tyre.position === target.position)) return false
    const destination = inventory.vehicles.find(vehicle => vehicle.id === target.vehicleId)
    if (!destination || destination.onTrip || !(destination.positions ?? inventory.positions).includes(target.position)) return false
    const occupant = inventory.tyres.find(item => item.vehicleId === target.vehicleId && item.position === target.position)
    return !occupant || (Boolean(source && tyre.currentFitmentId && occupant.currentFitmentId) && mayHandleTyre('move', occupant))
  }

  function onDrop(tyre: Tyre, target: TyreDropTarget) {
    const current = inventory?.tyres.find(item => item.id === tyre.id)
    if (!inventory || !current || !canDrop(current, target)) return
    if (target.kind !== 'wheel') {
      const wheel: WheelSelection | undefined = target.kind === 'stock' && current.vehicleId && current.position
        ? { action: 'remove', vehicleId: current.vehicleId, position: current.position }
        : undefined
      openEditor(destinationModes[target.kind], current.id, { lockTyre: true, wheel })
      return
    }
    const occupant = inventory.tyres.find(item => item.vehicleId === target.vehicleId && item.position === target.position)
    openEditor('move', current.id, { lockTyre: true, wheel: {
      action: current.status === 'IN_STOCK' ? 'fit' : occupant ? 'swap' : 'move',
      vehicleId: target.vehicleId,
      position: target.position,
      swapWithFitmentId: occupant?.currentFitmentId ?? undefined,
    } })
  }

  function saved(updated: TyreDetail) {
    if (!editor?.wheel && !editor?.lockTyre) {
      setDetail(updated)
      setSelected(updated.tyre.id)
    }
    setStockId('')
    setEditor(null)
    setSavingNotice(true)
    setRevision(value => value + 1)
  }

  function masterSaved(updated: TyreDetail) {
    setDetail(updated)
    setRevision(value => value + 1)
  }

  if (!inventory) return <div className="tr-workspace"><Block title={l('Tyre Management', 'إدارة الإطارات')}>
    {error ? <><p className="tr-error" role="alert">{error}</p><button className="secondary" type="button" onClick={() => setRevision(value => value + 1)}>{l('Retry', 'إعادة المحاولة')}</button></>
      : <p role="status">{l('Loading tyre records…', 'جارٍ تحميل سجلات الإطارات…')}</p>}
  </Block></div>

  const matches = inventory.tyres.filter(tyre => {
    const searchFields = [tyre.serial, tyre.brandModel, tyre.tyreSize, tyre.vehicleCode, tyre.vehicleName, tyre.storeLocation].join(' ').toLowerCase()
    return (!status || tyre.status === status) && (!dueOnly || tyre.inspectionDue) && searchFields.includes(search.trim().toLowerCase())
  })
  const selectedVehicle = inventory.vehicles.find(vehicle => vehicle.id === vehicleId)
    ?? inventory.vehicles.find(vehicle => vehicle.tyreCount != null && vehicle.kind === 'VEHICLE')
    ?? inventory.vehicles.find(vehicle => vehicle.tyreCount != null)
    ?? inventory.vehicles[0]
  const trailers = inventory.vehicles.filter(vehicle => vehicle.kind === 'TRAILER')
  const selectedTrailer = selectedVehicle?.kind === 'VEHICLE' ? trailers.find(vehicle => vehicle.id === trailerId) : undefined
  const formTyres = editor ? inventory.tyres.filter(tyre => mayEditTyre(editor.mode, tyre, editor.wheel)) : []
  const formTyre = formTyres.find(tyre => tyre.id === editor?.tyreId)
  const stock = inventory.tyres.filter(tyre => tyre.status === 'IN_STOCK')
  const selectedStock = stock.find(tyre => tyre.id === stockId)
  const hasStock = stock.some(tyre => mayHandleTyre('move', tyre))
  const removableTyre = inventory.tyres.find(tyre =>
    (tyre.vehicleId === selectedVehicle?.id || tyre.vehicleId === selectedTrailer?.id) && canDrop(tyre, { kind: 'stock' }))
  const scopeKm = (value: number) => `${formattedNumber(value, locale)} ${l('km', 'كم')}`
  const modes: TyreMode[] = ['inspect', 'move', 'send', 'receive', 'remove', 'dispose']
  const eligible = (mode: TyreMode) => inventory.tyres.some(tyre => mayHandleTyre(mode, tyre))
  const title = l('Tyre Management workbench', 'لوحة إدارة الإطارات')

  function selectWheel(vehicle: Vehicle, position: string, tyre: Tyre | undefined) {
    if (tyre) {
      if (!canUpdate || vehicle.onTrip) openRecord(tyre.id)
      else openEditor('remove', tyre.id, { lockTyre: true, wheel: { action: 'remove', vehicleId: vehicle.id, position } })
      return
    }
    if (selectedStock) {
      onDrop(selectedStock, { kind: 'wheel', vehicleId: vehicle.id, position })
      return
    }
    openEditor('move', undefined, { wheel: { action: 'fit', vehicleId: vehicle.id, position } })
  }

  return <div className="tr-workspace tyre-workspace" lang={locale} dir={locale === 'ar' ? 'rtl' : 'ltr'}>
    <Metrics entries={[
      { label: l('Tyres fitted', 'الإطارات المركبة'), value: formattedNumber(inventory.metrics.fitted, locale) },
      { label: l('Inspection due', 'الفحوص المستحقة'), value: formattedNumber(inventory.metrics.inspectionDue, locale) },
      { label: l('Retreads in service', 'إطارات مجددة في الخدمة'), value: formattedNumber(inventory.metrics.retreadsInService, locale) },
      { label: l('Fleet tyre cost / km', 'تكلفة إطارات الأسطول / كم'), value: tyreCostPerKm(inventory.metrics.costPerKm, locale, inventory.currency) },
    ]} />
    {error && <p className="tr-error" role="alert">{error}</p>}
    {savingNotice && <p className="tr-success" role="status">{l('Tyre activity saved.', 'تم حفظ نشاط الإطار.')}</p>}
    <Block title={l('Vehicle wheel layout', 'تخطيط عجلات المركبة')}>
      <div className="tyre-fitment-board" data-tools={canUpdate}>
        <div className="tyre-fitment-assets">
          {selectedVehicle ? <>
        <div className="tyre-layout-selectors">
          <SelectField searchable={locale} title={l('Vehicle / trailer', 'المركبة / المقطورة')} value={selectedVehicle.id}
            onChange={event => { setVehicleId(event.target.value); setTrailerId(''); setSavingNotice(false) }}>
            {inventory.vehicles.map(vehicle => <option key={vehicle.id} value={vehicle.id}>{vehicle.code} · {vehicle.name}</option>)}
          </SelectField>
          {selectedVehicle.kind === 'VEHICLE' && trailers.length > 0 && <SelectField searchable={locale} title={l('Trailer to display', 'المقطورة المعروضة')} value={trailerId}
            onChange={event => setTrailerId(event.target.value)}>
            <option value="">{l('No trailer selected', 'لم يتم اختيار مقطورة')}</option>
            {trailers.map(trailer => <option key={trailer.id} value={trailer.id}>{trailer.code} · {trailer.name}</option>)}
          </SelectField>}
        </div>
        {canUpdate && <p className="tr-note">{l('Select an empty position to fit a tyre or a fitted position to remove it.', 'اختر موضعاً فارغاً لتركيب إطار أو موضعاً مشغولاً لإزالته.')}</p>}
        <div className="tyre-layout-assembly">
          {(selectedTrailer ? [selectedVehicle, selectedTrailer] : [selectedVehicle]).map(vehicle => <div key={vehicle.id} data-wheel-vehicle={vehicle.id}>
            <h3>{vehicle.kind === 'TRAILER' ? l('Trailer', 'المقطورة') : l('Vehicle', 'المركبة')} · <bdi>{vehicle.code}</bdi></h3>
            {canUpdate && vehicle.onTrip && <p className="tr-note">{l('Complete the active trip before changing these wheels.', 'أكمل الرحلة النشطة قبل تغيير هذه العجلات.')}</p>}
            <WheelLayout locale={locale} vehicle={vehicle} positions={vehicle.positions ?? inventory.positions}
              occupants={wheelFitments(inventory.tyres, vehicle.id)} drag={canUpdate ? drag : undefined}
              canSelect={(position, tyre) => Boolean(tyre) || (canUpdate && !vehicle.onTrip && (selectedStock
                ? canDrop(selectedStock, { kind: 'wheel', vehicleId: vehicle.id, position })
                : hasStock))}
              onSelect={(position, tyre) => selectWheel(vehicle, position, tyre)} />
          </div>)}
        </div>
          </> : <Empty locale={locale}>{l('No vehicles or trailers registered in this branch.', 'لا توجد مركبات أو مقطورات مسجلة في هذا الفرع.')}</Empty>}
        </div>
        {canUpdate && <TyreMovementTools locale={locale} stock={stock} drag={drag} selectedTyre={selectedStock}
          onSelect={tyre => setStockId(tyre?.id ?? '')} onDestination={target => { if (selectedStock) onDrop(selectedStock, target) }}
          onReturnToStock={removableTyre ? () => openEditor('remove', removableTyre.id) : undefined}
          allowActions={canUpdate} />}
      </div>
    </Block>

    <Block title={title} className="fleet-workbench-register fleet-workbench-register--action-row"
      actions={<>
        {canCreate && <button className="primary" type="button" onClick={() => openEditor('register')}>{tyreModeTitle('register', locale)}</button>}
        {canCreate && <button className="small-button" type="button" onClick={() => { setSavingNotice(false); setExcelOpen(true) }}>
          {l('Excel Upload', 'رفع Excel')}
        </button>}
        {canUpdate && modes.map(mode => <button className="small-button" type="button" key={mode} disabled={!eligible(mode)} onClick={() => openEditor(mode)}>{tyreModeTitle(mode, locale)}</button>)}
      </>}>
      <FleetFilters locale={locale} active={Boolean(search.trim() || status || dueOnly)}>
        <div className="tr-filters">
          <TextField title={l('Search serial, vehicle, or location', 'البحث بالتسلسل أو المركبة أو الموقع')} type="search" value={search} onChange={event => setSearch(event.target.value)} />
          <SelectField title={l('Status', 'الحالة')} value={status} onChange={event => setStatus(event.target.value)}>
            <option value="">{l('All statuses', 'كل الحالات')}</option>{choices(tyreStatuses, locale)}
          </SelectField>
          <label className="tyre-checkbox"><input type="checkbox" checked={dueOnly} onChange={event => setDueOnly(event.target.checked)} />{l('Inspection due only', 'الفحوص المستحقة فقط')}</label>
          <button className="small-button" type="button" onClick={() => setRevision(value => value + 1)}>{l('↻ Refresh', '↻ تحديث')}</button>
        </div>
      </FleetFilters>
      {matches.length > 0 ? <TyreTable gridId="tyre-register" headings={[
        l('Serial / brand', 'التسلسل / العلامة'), l('Vehicle position / store', 'موضع المركبة / المخزن'),
        l('Fitment history', 'سجل التركيب'), l('Tread / mileage', 'النقشة / المسافة'), l('Lifecycle', 'دورة الحياة'), l('Status', 'الحالة'), l('Action', 'الإجراء'),
      ]} rows={matches.map(tyre => ({ id: tyre.id, cells: [
        <><strong>{tyre.serial}</strong><small className="tr-secondary">{tyre.brandModel} · {tyre.tyreSize}</small></>,
        tyre.vehicleCode ? <>{tyre.vehicleCode} · {positionText(tyre.position, locale)}</> : (tyre.storeLocation ?? '—'),
        tyre.mountedOn ? l(`Fitted ${tyreDate(tyre.mountedOn, locale)}`, `مركب منذ ${tyreDate(tyre.mountedOn, locale)}`) : l('See serial history', 'راجع سجل التسلسل'),
        <>{formattedNumber(tyre.treadMm, locale)} {l('mm', 'مم')}<small className="tr-secondary">{scopeKm(tyre.mileageKm)}</small></>,
        <>{formattedNumber(tyre.retreadCount, locale)} {l('retreads', 'تجديد')}<small className="tr-secondary">{tyreCostPerKm(tyre.costPerKm, locale, inventory.currency)}{tyre.costPerKm == null ? '' : ` / ${l('km', 'كم')}`}</small></>,
        <><TyreBadge value={tyre.status} text={choiceLabel(tyreStatuses, tyre.status, locale)} />{tyre.inspectionDue && <small className="tyre-due">{l('Inspection due', 'فحص مستحق')}</small>}</>,
        <button className="small-button" type="button" aria-label={`${l('Open tyre', 'فتح الإطار')} ${tyre.serial}`} onClick={() => openRecord(tyre.id)}>{l('Open record', 'فتح السجل')}</button>,
      ] }))} /> : <Empty locale={locale}>{l('No tyre records match the filters.', 'لا توجد إطارات مطابقة للمرشحات.')}</Empty>}
    </Block>

    {canCreate && excelOpen && <BulkExcelImport base={`${base}/import/excel`} locale={locale}
      title={l('Upload tyres from Excel', 'رفع الإطارات من Excel')}
      description={l('Enter one tyre per serial number. Review the size, initial tread depth, purchase details and storage location before adding tyres to stock.',
        'أدخل إطارًا واحدًا لكل رقم تسلسلي. راجع المقاس وعمق النقشة الأولي وبيانات الشراء وموقع التخزين قبل إضافة الإطارات إلى المخزون.')}
      commitLabel={l('Import tyres', 'استيراد الإطارات')} onClose={() => setExcelOpen(false)}
      onImported={() => setRevision(value => value + 1)} />}

    {editor && <TyreEditor base={base} locale={locale} inventory={inventory} mode={editor.mode} tyre={formTyre} wheel={editor.wheel}
        key={`${editor.mode}:${editor.tyreId}`} onSaved={saved} onCancel={() => setEditor(null)}
        onChooseRemoval={editor.wheel ? undefined : tyre => setEditor({ ...editor, tyreId: tyre.id })}
        selector={editor.mode !== 'register' && !editor.lockTyre && <SelectField searchable={locale} title={l('Tyre serial', 'الرقم التسلسلي للإطار')} value={editor.tyreId} onChange={event => setEditor({ ...editor, tyreId: event.target.value })} required>
          <option value="" disabled>{l('Select a tyre', 'اختر إطاراً')}</option>
          {formTyres.map(tyre => <option key={tyre.id} value={tyre.id}>{tyre.serial} · {tyre.brandModel} · {tyre.vehicleCode ?? tyre.storeLocation ?? choiceLabel(tyreStatuses, tyre.status, locale)}</option>)}
        </SelectField>} />}

    {selected && <EntryDrawer wide
      title={detail?.tyre.id === selected ? `${detail.tyre.serial} · ${detail.tyre.brandModel}` : l('Tyre serial history', 'سجل الإطار التسلسلي')}
      onClose={() => { setSelected(''); setDetail(null) }}>
      {detail?.tyre.id === selected ? <TyreRecord key={selected} detail={detail} locale={locale} currency={inventory.currency} asOf={inventory.asOf}
        base={base} canHistory={permissions.includes('audit.history')}
        onMasterSaved={canUpdate ? masterSaved : undefined}
        openEditor={canUpdate ? openEditor : undefined} />
        : detailError ? <p className="tr-error" role="alert">{detailError}</p>
        : <p role="status">{l('Loading tyre history…', 'جارٍ تحميل سجل الإطار…')}</p>}
    </EntryDrawer>}
    <FleetWorkflow title={l('Connected tyre lifecycle', 'دورة حياة الإطار المتكاملة')}
      description={l('Register a serial, fit it to a wheel position, record inspections and rotations, and capture retread and disposal history.',
        'سجّل الرقم التسلسلي وركّب الإطار في موضع العجلة وسجّل الفحوص والتدوير وتتبع التجديد والتخلص.')}
      insight={<Block title={l('Tyre inspection watch', 'مراقبة فحص الإطارات')}>
        <p>{formattedNumber(inventory.metrics.inspectionDue, locale)} {l('tyres are due for inspection.', 'إطارات تستحق الفحص.')}</p>
        <button type="button" className="secondary" onClick={() => { setDueOnly(true); setStatus(''); setSearch(''); window.scrollTo(0, 0) }}>
          {l('Review due inspections', 'مراجعة الفحوص المستحقة')}
        </button>
        <p className="tr-note">{l('Cost per kilometre uses recorded purchase and completed retread costs and measured rolling distance. Spare positions add no rolling kilometres. Tyres need an opening cost and recorded distance to show a rate.', 'تعتمد تكلفة الكيلومتر على تكلفة الشراء وتكلفة التجديد المكتملة والمسافة المقاسة. لا يحتسب موضع الإطار الاحتياطي. يلزم تسجيل التكلفة الافتتاحية والمسافة لعرض المعدل.')}</p>
      </Block>} />
  </div>
}

function mayEditTyre(mode: TyreMode, tyre: Tyre, wheel?: WheelSelection) {
  return mayHandleTyre(mode, tyre) && (wheel?.action !== 'fit' || tyre.status === 'IN_STOCK')
}

function TyreBadge({ value, text }: { value: string; text: string }) {
  return <span className="tr-status tyre-badge" data-status={value}>{text}</span>
}

function TyreTable({ gridId, headings, rows }: { gridId: string; headings: string[]; rows: { id: string; cells: ReactNode[] }[] }) {
  return <div className="table-wrap"><GridTable gridId={gridId} className="tyre-table">
    <thead><tr>{headings.map((heading, index) => <th scope="col" key={index}>{heading}</th>)}</tr></thead>
    <tbody>{rows.map(row => <tr key={row.id}>{row.cells.map((value, index) => <td key={index}>{value ?? '—'}</td>)}</tr>)}</tbody>
  </GridTable></div>
}

function TyreRecord({ detail, locale, currency, asOf, openEditor, onMasterSaved, base, canHistory }: {
  detail: TyreDetail; locale: Locale; currency: string; asOf: string
  openEditor?: (mode: TyreMode, id: string) => void; onMasterSaved?: (detail: TyreDetail) => void
  base: string; canHistory: boolean
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const date = (value: string | null | undefined) => tyreDate(value, locale)
  const amount = (value: number | null) => money(value, locale, currency)
  const integer = (value: number | null) => formattedNumber(value, locale)
  const [tab, setTab] = useState<Tab>('fitment')
  const [masterEditorOpen, setMasterEditorOpen] = useState(false)
  const [masterUpdated, setMasterUpdated] = useState(false)
  const { tyre, fitments, inspections, retreads, events } = detail
  const tabs: { id: Tab; title: string; count: number }[] = [
    { id: 'fitment', title: l('Fitments', 'التركيبات'), count: fitments.length }, { id: 'inspections', title: l('Inspections', 'الفحوص'), count: inspections.length },
    { id: 'retreads', title: l('Retreads', 'التجديد'), count: retreads.length }, { id: 'events', title: l('History', 'السجل'), count: events.length },
  ]
  const actions: TyreMode[] = ['inspect', 'move', 'remove', 'send', 'receive', 'dispose']
  return <Block title={l('Tyre serial history, work and costs', 'سجل الإطار والأعمال والتكاليف')}
    actions={<>
      <TyreBadge value={tyre.status} text={choiceLabel(tyreStatuses, tyre.status, locale)} />
      {onMasterSaved && <button type="button" className="small-button" onClick={() => { setMasterUpdated(false); setMasterEditorOpen(true) }}>
        {l('Edit tyre master', 'تعديل البيانات الأساسية للإطار')}
      </button>}
      <RecordHistoryButton base={base} kind="TYRE" id={tyre.id} locale={locale} enabled={canHistory} title={tyre.serial} />
    </>}>
    {masterUpdated && <p className="tr-success" role="status">{l('Tyre master updated.', 'تم تحديث البيانات الأساسية للإطار.')}</p>}
    <Facts entries={[
      { label: l('Size', 'المقاس'), value: tyre.tyreSize }, { label: l('Purchased on', 'تاريخ الشراء'), value: date(tyre.purchasedOn) },
      { label: l('Purchase cost', 'تكلفة الشراء'), value: amount(tyre.purchaseCost) }, { label: l('Supplier', 'المورد'), value: tyre.supplier },
      { label: l('Store location', 'موقع التخزين'), value: tyre.storeLocation }, { label: l('Initial / current tread (mm)', 'النقشة الأولية / الحالية (مم)'), value: `${integer(tyre.initialTreadMm)} / ${integer(tyre.treadMm)}` },
      { label: l('Condition', 'الحالة الفنية'), value: choiceLabel(tyreConditions, tyre.condition, locale) },
      { label: l('Next inspection', 'الفحص التالي'), value: date(tyre.nextInspectionOn) },
      { label: l('Measured distance (km)', 'المسافة المقاسة (كم)'), value: integer(tyre.mileageKm) },
      { label: l('Actual retread cost', 'تكلفة التجديد الفعلية'), value: amount(tyre.retreadActualCost) },
      { label: l('Total recorded tyre cost', 'إجمالي التكلفة المسجلة'), value: amount(tyre.totalCost) },
      { label: l('Cost / km', 'التكلفة / كم'), value: tyreCostPerKm(tyre.costPerKm, locale, currency) },
    ]} />
    {openEditor && <div className="tr-actions tyre-record-actions">{actions.filter(mode => mayHandleTyre(mode, tyre)).map(mode =>
      <button className="small-button" type="button" key={mode} onClick={() => openEditor(mode, tyre.id)}>{tyreModeTitle(mode, locale)}</button>)}</div>}
    <nav className="tr-steps" aria-label={l('Tyre detail sections', 'أقسام تفاصيل الإطار')}>{tabs.map(item =>
      <button className="small-button" type="button" key={item.id} aria-current={tab === item.id ? 'page' : undefined} onClick={() => setTab(item.id)}>
        {item.title} ({item.count})
      </button>)}</nav>
    {tab === 'fitment' && (fitments.length ? <TyreTable gridId="tyre-fitments" headings={[
      l('Vehicle', 'المركبة'), l('Wheel', 'العجلة'), l('Mounted', 'التركيب'), l('Mount odometer', 'عداد التركيب'), l('Removed', 'الإزالة'),
      l('Removal odometer', 'عداد الإزالة'), l('Rolling kilometres', 'الكيلومترات التشغيلية'),
    ]} rows={fitments.map(record => ({ id: record.id, cells: [
      `${record.vehicleCode} · ${record.vehicleName}`, positionText(record.position, locale), date(record.mountedOn),
      integer(record.mountedOdometerKm), record.removedOn ? date(record.removedOn) : l('Current', 'حالي'), integer(record.removedOdometerKm), integer(record.mileageKm),
    ] }))} /> : <Empty locale={locale}>{l('This tyre has no recorded fitments.', 'لا توجد تركيبات مسجلة لهذا الإطار.')}</Empty>)}
    {tab === 'inspections' && (inspections.length ? <TyreTable gridId="tyre-inspections" headings={[
      l('Inspected on', 'تاريخ الفحص'), l('Vehicle / position', 'المركبة / الموضع'), l('Tread (mm)', 'النقشة (مم)'), l('Pressure (psi)', 'الضغط'),
      l('Condition', 'الحالة'), l('Inspector / notes', 'الفاحص / الملاحظات'), l('Next inspection', 'الفحص التالي'),
    ]} rows={inspections.map(record => ({ id: record.id, cells: [date(record.inspectedOn),
      record.vehicleCode ? `${record.vehicleCode} · ${positionText(record.position, locale)}` : l('In store', 'في المخزن'),
      integer(record.treadMm), integer(record.pressurePsi), choiceLabel(tyreConditions, record.condition, locale),
      <>{record.inspector}{record.notes && <small className="tr-secondary">{record.notes}</small>}</>, date(record.nextInspectionOn),
    ] }))} /> : <Empty locale={locale}>{l('No inspections recorded.', 'لا توجد فحوص مسجلة.')}</Empty>)}
    {tab === 'retreads' && (retreads.length ? <TyreTable gridId="tyre-retreads" headings={[
      l('Supplier / pattern', 'المورد / النمط'), l('Sent / expected', 'الإرسال / الموعد المتوقع'), l('Removed from', 'أزيل من'), l('Quote', 'السعر المقدر'),
      l('Received / new tread', 'الاستلام / النقشة الجديدة'), l('Actual cost / reference', 'التكلفة الفعلية / المرجع'),
    ]} rows={retreads.map(record => ({ id: record.id, cells: [
      <>{record.supplier} · {record.pattern}{record.notes && <small className="tr-secondary">{record.notes}</small>}</>, `${date(record.sentOn)} / ${date(record.expectedOn)}`,
      record.vehicleCode && record.removedPosition ? `${record.vehicleCode} · ${positionText(record.removedPosition, locale)} (${integer(record.removedOdometerKm)} ${l('km', 'كم')})` : l('In store', 'في المخزن'),
      amount(record.quotedCost), record.returnedOn ? `${date(record.returnedOn)} / ${integer(record.returnedTreadMm)} ${l('mm', 'مم')}` : l('Open', 'مفتوح'),
      <>{amount(record.actualCost)}<small className="tr-secondary">{record.receiptReference}</small></>,
    ] }))} /> : <Empty locale={locale}>{l('No retread requests recorded.', 'لا توجد طلبات تجديد مسجلة.')}</Empty>)}
    {tab === 'events' && (events.length ? <TyreTable gridId="tyre-events" headings={[
      l('Date', 'التاريخ'), l('Activity', 'النشاط'), l('Vehicle / position', 'المركبة / الموضع'), l('Reason / notes', 'السبب / الملاحظات'), l('Recorded by', 'سجّله'),
    ]} rows={events.map(record => ({ id: record.id, cells: [date(record.eventOn), choiceLabel(tyreActions, record.action, locale),
      record.vehicleCode ? `${record.vehicleCode}${record.position ? ` · ${positionText(record.position, locale)}` : ''}` : '—',
      <>{choiceLabel([...movementReasons, ...removalReasons, ...disposalReasons, ...tyreConditions], record.reason, locale)}{record.notes && <small className="tr-secondary">{record.notes}</small>}</>, record.actor || '—',
    ] }))} /> : <Empty locale={locale}>{l('Recent activity will appear here. Opening fleet data appears in the fitment and inspection history.', 'سيظهر النشاط الحديث هنا. تظهر بيانات الأسطول الافتتاحية في سجل التركيب والفحص.')}</Empty>)}
    {masterEditorOpen && onMasterSaved && <TyreMasterEditor base={base} locale={locale} tyre={tyre} currency={currency} asOf={asOf}
      onCancel={() => setMasterEditorOpen(false)} onSaved={updated => {
        onMasterSaved(updated)
        setMasterEditorOpen(false)
        setMasterUpdated(true)
      }} />}
  </Block>
}
