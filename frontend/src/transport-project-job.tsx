import { useState } from 'react'
import type { FormEvent } from 'react'
import { api } from './api'
import { EntryDrawer } from './entry-drawer'
import { words } from './master-data-catalog'
import { MasterPicker } from './master-data-picker'
import { ProjectSaveActions } from './transport-project-editor'
import { draftMaterials, MaterialRegister, MaterialsEditor, materialPayload, newRow, ProjectRateFields, ProjectSection, updateRow } from './transport-project-lines'
import { choiceText, costCategories, costRateLabels, detailsText, executionModes, projectNow, routeSources } from './transport-project-model'
import type { ProjectJob, ProjectLookups, ProjectRecord } from './transport-project-model'
import { body, equipmentOptions, errorText, formattedNumber, label, money, numberOf, optionalNumber, optionalText, textOf } from './transport-model'
import type { Locale, Order, Trip } from './transport-model'
import { choices, Empty, Facts, SelectField, TextArea, TextField } from './transport-ui'

const expenseFields = [
  ['allowance', 'Allowance', 'البدل'],
  ['fuelQuantity', 'Fuel quantity (litres)', 'كمية الوقود (لتر)'],
  ['fuelCash', 'Fuel cash', 'النقد المخصص للوقود'],
  ['overtime', 'Overtime', 'العمل الإضافي'],
  ['extraCommission', 'Extra commission', 'عمولة إضافية'],
  ['extraHelperCommission', 'Extra helper commission', 'عمولة مساعد إضافية'],
  ['serviceAmount', 'Service amount', 'مبلغ الخدمة'],
  ['advanceAmount', 'Advance amount', 'الدفعة المقدمة'],
  ['externalCost', 'External cost', 'التكلفة الخارجية'],
] as const

type Props = {
  base: string; locale: Locale; timeZone: string; lookups: ProjectLookups; project: ProjectRecord; job?: ProjectJob
  orders: Order[]; trips: Trip[]; onSaved: (job: ProjectJob) => void; onCancel: () => void
}

export function ProjectJobEditor({ base, locale, timeZone, lookups, project, job, orders, trips, onSaved, onCancel }: Props) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const projectLanes = lookups.lanes.filter(lane => project.materials.some(line => line.laneId === lane.id))
  const initialLane = job ? lookups.lanes.find(lane => lane.id === job.laneId) : projectLanes[0]
  const [laneId, setLaneId] = useState(initialLane?.id ?? '')
  const [routeSource, setRouteSource] = useState(job?.routeSource ?? (initialLane ? 'PROJECT' : 'ALL'))
  const [originId, setOriginId] = useState(job?.originId ?? detailsText(initialLane, 'originId'))
  const [destinationId, setDestinationId] = useState(job?.destinationId ?? detailsText(initialLane, 'destinationId'))
  const [distance, setDistance] = useState(() => String(job?.distanceKm ?? initialLane?.details?.distanceKm ?? ''))
  const [costDistance, setCostDistance] = useState(() => String(job?.costDistanceKm ?? ''))
  const [consigneeId, setConsignee] = useState(job?.consigneeId ?? '')
  const [orderId, setOrderId] = useState(job?.orderId ?? '')
  const [tripId, setTripId] = useState(job?.tripId ?? '')
  const [stopovers, setStopovers] = useState(() => (job?.stopovers ?? []).map(newRow))
  const [materials, setMaterials] = useState(() => draftMaterials(job?.materials ?? project.materials, !job))
  const [useMaterialDefaults, setUseMaterialDefaults] = useState(!job)
  const [useCostDefaults, setUseCostDefaults] = useState(!job)
  const [costRates, setCostRates] = useState(job?.costRates ?? project.costRates)
  const [commissionRates, setCommissionRates] = useState(job?.commissionRates ?? project.commissionRates)
  const [busy, setBusy] = useState(false)
  const [failure, setFailure] = useState('')
  const containerOptions = project.containers.filter(container => !container.assignedJobId || container.assignedJobId === job?.id)
  const consignees = lookups.consignees.filter(item => detailsText(item, 'customerId') === project.customerId
    && (!destinationId || detailsText(item, 'locationId') === destinationId))
  const linkOrders = orders.filter(order => order.id === job?.orderId || (
    order.customerId === project.customerId && order.status !== 'CANCELLED'
    && !project.jobs.some(item => item.id !== job?.id && item.status !== 'CANCELLED' && item.orderId === order.id)))
  const selectedOrder = linkOrders.find(order => order.id === orderId)
  const linkTrips = orderId ? trips.filter(trip => trip.status !== 'CANCELLED' && trip.orderIds.includes(orderId)) : []
  const selectedTrip = linkTrips.find(trip => trip.id === (tripId || selectedOrder?.tripId))

  function changeOrder(id: string) {
    setOrderId(id)
    setTripId(value => trips.find(trip => trip.id === value)?.orderIds.includes(id) ? value : '')
  }

  function changeLane(value: string) {
    setLaneId(value)
    const lane = lookups.lanes.find(item => item.id === value)
    if (lane) {
      setOriginId(detailsText(lane, 'originId'))
      setDestinationId(detailsText(lane, 'destinationId'))
      setDistance(String(lane.details?.distanceKm ?? ''))
      setConsignee('')
    }
  }

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy) return
    const values = new FormData(event.currentTarget)
    const startAt = textOf(values, 'startAt')
    const endAt = optionalText(values, 'endAt')
    if (endAt && endAt < startAt) {
      setFailure(l('End time must be at or after the start time.', 'يجب أن يكون وقت الانتهاء في وقت البدء أو بعده.'))
      return
    }
    const payload = {
      version: job?.version, deliveryOrderReference: optionalText(values, 'deliveryOrderReference'), startAt, endAt,
      containerId: optionalText(values, 'containerId'), consigneeId: consigneeId || null,
      executionMode: textOf(values, 'executionMode'), equipment: textOf(values, 'equipment'),
      vehicleId: optionalText(values, 'vehicleId'), trailerId: optionalText(values, 'trailerId'),
      driverId: optionalText(values, 'driverId'), helperId: optionalText(values, 'helperId'),
      routeSource, laneId: laneId || null, originId: originId || null, destinationId: destinationId || null,
      stopovers: stopovers.map(({ locationId, notes }) => ({ locationId, notes: notes?.trim() || null })),
      orderId: orderId || null, tripId: tripId || null,
      distanceKm: optionalNumber(values, 'distanceKm'), costDistanceKm: optionalNumber(values, 'costDistanceKm'),
      costStartLocationId: optionalText(values, 'costStartLocationId'), costEndLocationId: optionalText(values, 'costEndLocationId'),
      days: optionalNumber(values, 'days'), trips: numberOf(values, 'trips'), remarks: optionalText(values, 'remarks'),
      ...Object.fromEntries(expenseFields.map(([key]) => [key, optionalNumber(values, key)])),
      materials: useMaterialDefaults ? undefined : materialPayload(materials),
      costRates: useCostDefaults ? undefined : costRates, commissionRates: useCostDefaults ? undefined : commissionRates,
    }
    setBusy(true)
    setFailure('')
    try {
      const saved = await api<ProjectJob>(`${base}/${project.id}/jobs${job ? '/' + job.id : ''}`, body(job ? 'PUT' : 'POST', payload))
      onSaved(saved)
    } catch (error) {
      setFailure(errorText(error, locale))
    } finally { setBusy(false) }
  }

  const plannedCostDistance = Number(costDistance || distance || 0)
  const selectedLocation = (id: string) => choiceText(lookups.locations.find(location => location.id === id), locale) ?? ''
  return <EntryDrawer title={job ? l('Edit job', 'تعديل المهمة') : l('New job', 'مهمة جديدة')}
    description={job?.reference ?? project.reference} onClose={onCancel} busy={busy} wide>
    <form className="project-editor" onSubmit={save}>
      <fieldset className="project-form-body" disabled={busy}>
        <ProjectSection title={l('Project, order and dispatch', 'المشروع والطلب والإرسال')}>
          <TextField title={l('Project', 'المشروع')} value={project.reference + ' · ' + project.name} readOnly />
          <TextField title={l('Customer', 'العميل')} value={project.customerName} readOnly />
          <p className="tr-note tr-wide">{l('Book the shipment in Orders, then select that order here. You can save the job before dispatch and link the trip later.',
            'احجز الشحنة في الطلبات، ثم اختر طلبها هنا. يمكنك حفظ المهمة قبل الإرسال وربط الرحلة لاحقاً.')}</p>
          <MasterPicker title={l('Customer transport order', 'طلب نقل العميل')} locale={locale} items={linkOrders.map(order => ({
            id: order.id, code: order.reference, name: order.pickupLocation + ' → ' + order.deliveryLocation,
          }))} value={orderId} onChange={changeOrder}
            empty={l('Link an order later', 'ربط طلب لاحقاً')} />
          {selectedOrder && (linkTrips.length ? <MasterPicker title={l('Dispatch trip', 'رحلة الإرسال')} locale={locale} items={linkTrips.map(trip => ({
            id: trip.id, code: trip.reference, name: trip.cargoDescription,
          }))} value={tripId} onChange={setTripId}
            empty={selectedOrder.tripReference
              ? l('Use order’s trip', 'استخدام رحلة الطلب') + ' · ' + selectedOrder.tripReference
              : l('Choose a trip or link it later', 'اختر رحلة أو اربطها لاحقاً')} />
            : <p className="tr-note">{l('Create the trip in Dispatch & Trips when the order is ready.', 'أنشئ الرحلة من الإرسال والرحلات عند جاهزية الطلب.')}</p>)}
        </ProjectSection>
        <ProjectSection title={l('Job details', 'تفاصيل المهمة')}>
          <TextField title={l('Delivery order reference', 'مرجع أمر التسليم')} name="deliveryOrderReference"
            defaultValue={job?.deliveryOrderReference ?? ''} maxLength={80} />
          <SelectField searchable={locale} title={l('Manifest container', 'حاوية البيان')} name="containerId" required={project.containerRequired}
            defaultValue={job?.containerId ?? ''}>
            <option value="">{project.containerRequired ? l('Choose an available container', 'اختر حاوية متاحة') : l('No container', 'بدون حاوية')}</option>
            {containerOptions.map(container => <option key={container.id} value={container.id}>
              {container.containerNumber} · {formattedNumber(container.sizeFt, locale)} {l('ft', 'قدم')}
            </option>)}
          </SelectField>
          {project.containerRequired && !containerOptions.length && <p className="tr-note tr-wide">
            {l('Add an available container to the project manifest before creating a job.', 'أضف حاوية متاحة إلى بيان المشروع قبل إنشاء مهمة.')}
          </p>}
          <TextField title={l('Start time', 'وقت البدء')} name="startAt" type="datetime-local" defaultValue={job?.startAt.slice(0, 16) ?? projectNow(timeZone)} required />
          <TextField title={l('End time', 'وقت الانتهاء')} name="endAt" type="datetime-local" defaultValue={job?.endAt?.slice(0, 16) ?? ''} />
          <MasterPicker title={l('Consignee', 'المرسل إليه')} locale={locale} items={consignees} value={consigneeId} onChange={setConsignee} />
          <TextArea title={l('Remarks', 'ملاحظات')} name="remarks" defaultValue={job?.remarks ?? ''} maxLength={2000} />
        </ProjectSection>
        <ProjectSection title={l('Route and ordered stops', 'المسار والمحطات بالترتيب')}>
          <SelectField title={l('Route source', 'مصدر المسار')} value={routeSource} onChange={event => {
            const next = event.target.value
            setRouteSource(next)
            if (next === 'PROJECT' && !projectLanes.some(lane => lane.id === laneId)) changeLane(projectLanes[0]?.id ?? '')
          }}>
            {choices(routeSources, locale)}
          </SelectField>
          <MasterPicker title={l('Saved lane', 'المسار المحفوظ')} locale={locale} items={routeSource === 'PROJECT' ? projectLanes : lookups.lanes}
            value={laneId} onChange={changeLane} required={routeSource === 'PROJECT'}
            empty={routeSource === 'PROJECT' ? l('Choose a project lane', 'اختر مساراً من المشروع') : l('Enter endpoints below', 'أدخل نقاط المسار أدناه')} />
          {laneId ? <>
            <TextField title={l('Origin', 'المنشأ')} value={selectedLocation(originId)} readOnly />
            <TextField title={l('Destination', 'الوجهة')} value={selectedLocation(destinationId)} readOnly />
          </> : <>
            <MasterPicker title={l('Origin', 'المنشأ')} locale={locale} items={lookups.locations} value={originId} onChange={setOriginId}
              required={!selectedOrder} empty={selectedOrder?.pickupLocation} />
            <MasterPicker title={l('Destination', 'الوجهة')} locale={locale} items={lookups.locations} value={destinationId}
              onChange={value => { setDestinationId(value); setConsignee('') }} required={!selectedOrder} empty={selectedOrder?.deliveryLocation} />
          </>}
          <TextField title={l('Route distance (km)', 'مسافة المسار (كم)')} name="distanceKm" type="number" min="0" step="0.001" value={distance}
            onChange={event => setDistance(event.target.value)} />
          <div className="project-lines tr-wide">
            {!stopovers.length && <Empty locale={locale}>{l('No intermediate stops.', 'لا توجد محطات وسيطة.')}</Empty>}
            {stopovers.map((stop, index) => {
              const position = formattedNumber(index + 1, locale)
              function move(direction: number) {
                const target = index + direction
                if (target < 0 || target >= stopovers.length) return
                const next = [...stopovers]
                ;[next[index], next[target]] = [next[target], next[index]]
                setStopovers(next)
              }
              return <fieldset className="project-line tr-grid" key={stop.key}>
                <legend>{l('Stop', 'المحطة')} {position}</legend>
                <MasterPicker locale={locale} title={l('Location', 'الموقع')} items={lookups.locations} value={stop.locationId} required
                  onChange={locationId => setStopovers(updateRow(stopovers, index, { locationId }))} />
                <TextField title={l('Stop notes', 'ملاحظات المحطة')} value={stop.notes ?? ''} maxLength={240}
                  onChange={event => setStopovers(updateRow(stopovers, index, { notes: event.target.value }))} />
                <div className="tr-wide project-line-actions">
                  <button type="button" className="small-button" disabled={index === 0} onClick={() => move(-1)}>{l('Move earlier', 'نقل للأمام')}</button>
                  <button type="button" className="small-button" disabled={index === stopovers.length - 1} onClick={() => move(1)}>{l('Move later', 'نقل للخلف')}</button>
                  <button type="button" className="small-button" onClick={() => setStopovers(stopovers.filter(item => item.key !== stop.key))}>
                    {l('Remove stop', 'إزالة المحطة')} {position}
                  </button>
                </div>
              </fieldset>
            })}
            <div className="project-line-actions"><button type="button" className="secondary" onClick={() =>
              setStopovers([...stopovers, newRow({ locationId: '', notes: '' })])}>{l('Add stop', 'إضافة محطة')}</button></div>
          </div>
        </ProjectSection>
        <ProjectSection title={l('Fleet resources', 'موارد الأسطول')}>
          <SelectField title={l('Execution mode', 'طريقة التنفيذ')} name="executionMode" defaultValue={job?.executionMode ?? 'INTERNAL'}>
            {choices(executionModes, locale)}
          </SelectField>
          <SelectField title={l('Equipment type', 'نوع المعدات')} name="equipment" defaultValue={job?.equipment ?? 'ANY'}>
            {choices(equipmentOptions, locale, job?.equipment)}
          </SelectField>
          {selectedTrip && <p className="tr-note tr-wide">{l('Assigned resources come from the dispatch trip.', 'تأتي الموارد المعيّنة من رحلة الإرسال.')}</p>}
          {([
            ['vehicleId', l('Vehicle', 'المركبة'), lookups.vehicles], ['trailerId', l('Trailer', 'المقطورة'), lookups.trailers],
            ['driverId', l('Driver', 'السائق'), lookups.drivers], ['helperId', l('Helper', 'المساعد'), lookups.drivers],
          ] as const).map(([key, title, items]) => selectedTrip?.[key]
            ? <TextField key={key} title={title} readOnly value={choiceText(items.find(item => item.id === selectedTrip[key]), locale) ?? ''} />
            : <MasterPicker key={key} title={title} locale={locale} items={items} name={key} defaultValue={job?.[key] ?? ''} />)}
        </ProjectSection>
        <ProjectSection title={l('Materials and charges', 'المواد والرسوم')}>
          {!job && <label className="project-check tr-wide"><input type="checkbox" checked={useMaterialDefaults}
            onChange={event => setUseMaterialDefaults(event.target.checked)} />
            {l('Use project materials and charges', 'استخدام مواد المشروع ورسومه')}
          </label>}
          {job && <button type="button" className="small-button" onClick={() => setMaterials(draftMaterials(project.materials, true))}>
            {l('Copy current project materials', 'نسخ مواد المشروع الحالية')}
          </button>}
          {useMaterialDefaults ? <div className="tr-wide">
            <MaterialRegister gridId="job-setup-project-materials" materials={project.materials} lanes={lookups.lanes} locale={locale} currency={lookups.currency} />
          </div> : <MaterialsEditor locale={locale} lookups={lookups} rows={materials} onChange={setMaterials} />}
        </ProjectSection>
        <ProjectSection title={l('Cost inputs', 'مدخلات التكلفة')}>
          <MasterPicker title={l('Costing start location', 'موقع بداية احتساب التكلفة')} locale={locale}
            items={lookups.locations} name="costStartLocationId" defaultValue={job?.costStartLocationId ?? ''} />
          <MasterPicker title={l('Costing end location', 'موقع نهاية احتساب التكلفة')} locale={locale}
            items={lookups.locations} name="costEndLocationId" defaultValue={job?.costEndLocationId ?? ''} />
          <TextField title={l('Costing distance (km)', 'مسافة احتساب التكلفة (كم)')} name="costDistanceKm" type="number" min="0" step="0.001" value={costDistance}
            placeholder={distance || undefined} onChange={event => setCostDistance(event.target.value)} />
          <TextField title={l('Days', 'الأيام')} name="days" type="number" min="0" step="0.001" defaultValue={job?.days ?? ''} />
          <TextField title={l('Number of trips', 'عدد الرحلات')} name="trips" type="number" min="1" step="1" defaultValue={job?.trips ?? 1} required />
          {expenseFields.map(([key, english, arabic]) => <TextField key={key} title={l(english, arabic)} name={key} type="number" min="0"
            step="0.01" defaultValue={job?.[key] ?? ''} />)}
        </ProjectSection>
        <ProjectSection title={l('Cost rates and commissions', 'معدلات التكلفة والعمولات')}>
          {!job && <label className="project-check tr-wide"><input type="checkbox" checked={useCostDefaults}
            onChange={event => setUseCostDefaults(event.target.checked)} />
            {l('Use project cost and commission rates', 'استخدام معدلات تكلفة المشروع وعمولاته')}
          </label>}
          {job && <button type="button" className="small-button" onClick={() => {
            setCostRates(project.costRates); setCommissionRates(project.commissionRates)
          }}>{l('Copy current project rates', 'نسخ معدلات المشروع الحالية')}</button>}
          {!useCostDefaults && <ProjectRateFields locale={locale} costRates={costRates} commissions={commissionRates}
            onCostChange={setCostRates} onCommissionChange={setCommissionRates} />}
          <div className="tr-wide project-distance-preview">
            <h3>{l('Distance cost estimate', 'تقدير تكلفة المسافة')}</h3>
            <Facts entries={costCategories.map(key => ({
              label: words(locale, costRateLabels[key]),
              value: money((useCostDefaults ? project.costRates : costRates)[key]! * plannedCostDistance || 0, locale, lookups.currency),
            }))} />
          </div>
        </ProjectSection>
      </fieldset>
      {failure && <p className="tr-error project-error" role="alert">{failure}</p>}
      <ProjectSaveActions locale={locale} busy={busy} onCancel={onCancel} />
    </form>
  </EntryDrawer>
}
