import { GridTable } from './grid-table'
import { useState } from 'react'
import { label } from './transport-model'
import { Block, Empty, Facts, Metrics, SelectField, TextArea, TextField } from './transport-ui'
import { EntryDrawer } from './entry-drawer'
import { BulkExcelImport } from './bulk-excel-import'
import { FleetFilters, FleetWorkflow } from './fleet-workbench'
import { RecordHistoryButton } from './record-history'
import { TransactionPrintButton } from './transaction-print'
import type { PageProps, Part, PartsData, Purchase, Reservation, Stock } from './fleet-workshop-model'
import {
  displayWhen, moneyNumber, movementTypes, nameOf, numeric, optional, purchaseStates, quantity, ref, returnConditions, stringField, submit,
} from './fleet-workshop-model'
import { ChoiceField, Editor, PageLoading, State, useBranchData } from './fleet-workshop-ui'

type Tab = 'inventory' | 'catalog' | 'movements' | 'reservations' | 'purchase'
type PartForm =
  | { kind: 'store' }
  | { kind: 'part'; part?: Part }
  | { kind: 'receipt'; request?: Purchase }
  | { kind: 'reserve'; stock?: Stock }
  | { kind: 'issue'; stock?: Stock; reservation?: Reservation }
  | { kind: 'return' }
  | { kind: 'supplier-return' }
  | { kind: 'purchase'; part?: Part }
  | { kind: 'order'; request: Purchase }
  | { kind: 'decision'; request: Purchase; action: 'APPROVE' | 'REJECT' | 'CANCEL' }
  | { kind: 'release'; reservation: Reservation }

export function SparePartsWorkspace({ base, locale, canCreate, canUpdate, canApprove, canHistory }: PageProps) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [tab, setTab] = useState<Tab>('inventory')
  const [query, setQuery] = useState('')
  const [filter, setFilter] = useState('')
  const [form, setForm] = useState<PartForm>()
  const [openingStock, setOpeningStock] = useState(false)
  const [notice, setNotice] = useState('')
  const [movementId, setMovementId] = useState<string>()
  const [purchaseId, setPurchaseId] = useState<string>()
  const view = useBranchData<PartsData>(base + '/parts', locale)

  if (!view.data) return <PageLoading label={l('Spare Parts & Stores', 'قطع الغيار والمخازن')} error={view.error} locale={locale} onRefresh={view.refresh} />

  const data = view.data
  const money = (amount?: number | null) => moneyNumber(amount, data.currency, locale)
  const unitCost = (amount?: number | null) => moneyNumber(amount, data.currency, locale, 4)
  const search = query.trim().toLowerCase()
  const matches = (...fields: (string | undefined)[]) => !search || fields.some(value => value?.toLowerCase().includes(search))
  const catalog = data.parts.filter(row => (filter !== 'REORDER' || row.belowReorder) && matches(row.sku, row.description, row.specification, row.partTypeName))
  const inventory = data.stock.filter(row => (!filter || row.storeId === filter) && matches(row.sku, row.description, row.storeName, row.bin))
  const movements = data.movements.filter(row => (!filter || row.movementType === filter) && matches(row.sku, row.partDescription, row.storeName,
    row.bin, row.jobCode, row.vehicleCode, row.supplier, row.purchaseOrder, row.receiptNumber ?? undefined, row.originReceiptNumber, row.batchSerial, row.notes))
  const reservations = data.reservations.filter(row => matches(row.sku, row.description, row.storeName, row.bin, row.jobCode))
  const purchases = data.purchaseRequests.filter(row => (!filter || row.status === filter) && matches(row.code, row.sku, row.description,
    row.storeName, row.jobCode, row.orderedSupplier, row.suggestedSupplier, row.requester, row.purchaseOrderNo))
  const movement = data.movements.find(row => row.id === movementId)
  const purchase = data.purchaseRequests.find(row => row.id === purchaseId)
  const availableStock = data.stock.filter(row => row.available > 0)
  const belowReorder = new Set(data.parts.filter(part => part.belowReorder).map(part => part.id))

  function openTab(next: Tab, status = '') {
    setTab(next)
    setQuery('')
    setFilter(status)
    setMovementId(undefined)
    setPurchaseId(undefined)
  }

  function afterSave(completed: PartForm, result?: { id: string }) {
    setForm(undefined)
    setNotice(l('Stores record saved.', 'تم حفظ سجل المخازن.'))
    if (completed.kind === 'purchase' || completed.kind === 'decision' || completed.kind === 'order') {
      openTab('purchase')
      setPurchaseId(result?.id)
    } else if (completed.kind === 'part') {
      openTab('catalog')
    } else if (completed.kind === 'reserve' || completed.kind === 'release') {
      openTab('reservations')
    } else if (completed.kind !== 'store') {
      openTab('movements')
      setMovementId(result?.id)
    }
    view.refresh()
  }

  return <div className="tr-workspace wp-workspace">
    <Metrics entries={[
      { label: l('Active SKUs', 'الأصناف النشطة'), value: quantity(data.parts.length, locale) },
      { label: l('Usable stock value', 'قيمة المخزون الصالح'), value: money(data.parts.reduce((sum, row) => sum + row.stockValue, 0)) },
      { label: l('Below reorder level', 'دون حد إعادة الطلب'), value: quantity(belowReorder.size, locale) },
      { label: l('Issues this month', 'حركات الصرف هذا الشهر'), value: quantity(data.issuesThisMonth, locale) },
    ]} />
    {view.error && <p className="tr-error" role="alert">{view.error}</p>}
    {notice && <p className="tr-success" role="status">{notice}</p>}
    <Block title={l('Spare Parts & Stores workbench', 'لوحة قطع الغيار والمخازن')}
      className="fleet-workbench-register fleet-workbench-register--action-row" actions={canCreate && <>
      <button type="button" className="primary" disabled={!data.stores.length} onClick={() => setForm({ kind: 'receipt' })}>{l('+ Receive stock', '+ استلام المخزون')}</button>
      <button type="button" className="small-button" onClick={() => { setNotice(''); setOpeningStock(true) }}>
        {l('Excel Upload', 'رفع Excel')}
      </button>
      <button type="button" className="secondary" disabled={!data.jobs.length || (!availableStock.length && !data.reservations.length)}
        onClick={() => setForm({ kind: 'issue' })}>{l('+ Issue to job card', '+ صرف لبطاقة عمل')}</button>
      <button type="button" className="secondary" disabled={!data.returnableIssues.length} onClick={() => setForm({ kind: 'return' })}>{l('+ Return part', '+ إرجاع قطعة')}</button>
      <button type="button" className="secondary" disabled={!data.returnableReceipts.length}
        onClick={() => setForm({ kind: 'supplier-return' })}>{l('+ Return to supplier', '+ إرجاع إلى المورّد')}</button>
      <button type="button" className="secondary" disabled={!data.stores.length} onClick={() => setForm({ kind: 'purchase' })}>{l('+ Create purchase request', '+ إنشاء طلب شراء')}</button>
    </>}>
      <nav className="wp-tabs" aria-label={l('Stores worklists', 'قوائم عمل المخازن')}>
        {([
          ['inventory', l('Stock by bin', 'المخزون حسب الحاوية')],
          ['catalog', l('Part catalog', 'كتالوج القطع')],
          ['movements', l('Stock movements', 'حركات المخزون')],
          ['reservations', l('Reservations', 'الحجوزات')],
          ['purchase', l('Purchase requests', 'طلبات الشراء')],
        ] as const).map(([value, caption]) => <button type="button" key={value} className={tab === value ? 'primary' : 'secondary'} aria-pressed={tab === value}
          onClick={() => openTab(value)}>{caption}</button>)}
      </nav>
      <div className="fleet-register-controls">
        <FleetFilters locale={locale} active={Boolean(query.trim() || filter)}>
          <div className="tr-filters">
            <TextField title={l('Search store records', 'البحث في سجلات المخزن')} type="search" value={query} onChange={event => setQuery(event.target.value)} />
            {tab === 'inventory' && <SelectField searchable={locale} title={l('Store', 'المخزن')} value={filter} onChange={event => setFilter(event.target.value)}>
              <option value="">{l('All branch stores', 'كل مخازن الفرع')}</option>
              {data.stores.map(store => <option key={store.id} value={store.id}>{store.name}</option>)}
            </SelectField>}
            {tab === 'catalog' && <SelectField title={l('Stock status', 'حالة المخزون')} value={filter} onChange={event => setFilter(event.target.value)}>
              <option value="">{l('All items', 'كل الأصناف')}</option><option value="REORDER">{l('Below reorder level', 'دون حد إعادة الطلب')}</option>
            </SelectField>}
            {(tab === 'movements' || tab === 'purchase') && <SelectField title={tab === 'movements' ? l('Movement', 'الحركة') : l('Status', 'الحالة')}
              value={filter} onChange={event => setFilter(event.target.value)}>
              <option value="">{l('All', 'الكل')}</option>
              {(tab === 'movements' ? movementTypes : purchaseStates).map(row => <option key={row.value} value={row.value}>{label(locale, row.en, row.ar)}</option>)}
            </SelectField>}
            <button type="button" className="small-button" disabled={view.loading} onClick={view.refresh}>{l('Refresh', 'تحديث')}</button>
          </div>
        </FleetFilters>
        {canCreate && tab === 'inventory' && <button type="button" className="small-button" onClick={() => setForm({ kind: 'store' })}>
          {l('Add store', 'إضافة مخزن')}
        </button>}
        {canCreate && tab === 'catalog' && <button type="button" className="small-button" onClick={() => setForm({ kind: 'part' })}>{l('Add part', 'إضافة قطعة')}</button>}
        {canCreate && tab === 'reservations' && <button type="button" className="small-button" disabled={!data.jobs.length || !availableStock.length}
          onClick={() => setForm({ kind: 'reserve' })}>{l('Reserve stock', 'حجز مخزون')}</button>}
      </div>
      {canCreate && !data.stores.length && <p className="tr-note">{l('Add a store to receive parts in this branch.', 'أضف مخزنًا لاستلام قطع الغيار في هذا الفرع.')}</p>}
      {tab === 'inventory' && (inventory.length ? <div className="table-wrap">
        <GridTable gridId="parts-inventory" className="wp-table"><thead><tr>
          <th>{l('SKU / part', 'الرمز والقطعة')}</th><th>{l('Store / bin', 'المخزن والحاوية')}</th>
          <th>{l('On hand', 'في المخزون')}</th><th>{l('Reserved', 'محجوز')}</th><th>{l('Available', 'متاح')}</th>
          <th>{l('Quarantine', 'الحجر')}</th><th>{l('Reorder at', 'حد إعادة الطلب')}</th><th>{l('Average unit cost', 'متوسط تكلفة الوحدة')}</th>
          <th>{l('Stock status', 'حالة المخزون')}</th><th>{l('Actions', 'الإجراءات')}</th>
        </tr></thead><tbody>{inventory.map(row => <tr key={row.id}>
          <td><strong>{row.sku}</strong><small>{row.description}</small></td><td>{row.storeName}<small>{row.bin}</small></td>
          <td>{quantity(row.onHand, locale)}</td><td>{quantity(row.reserved, locale)}</td><td>{quantity(row.available, locale)}</td>
          <td>{quantity(row.quarantined, locale)}</td><td>{quantity(row.reorderLevel, locale)}</td><td>{unitCost(row.unitCost)}</td>
          <td><span className="wp-state tr-status" data-wp-state={belowReorder.has(row.partId) ? 'WAITING_PARTS' : row.available > 0 ? 'APPROVED' : 'OPEN'}>
            {belowReorder.has(row.partId) ? l('Reorder', 'إعادة الطلب') : row.available > 0 ? l('In stock', 'في المخزون') : l('Unavailable in bin', 'غير متاح في الحاوية')}
          </span></td>
          <td><div className="tr-actions">
            {canCreate && row.available > 0 && data.jobs.length > 0 && <>
              <button type="button" className="small-button" onClick={() => setForm({ kind: 'reserve', stock: row })}>{l('Reserve', 'حجز')}</button>
              <button type="button" className="small-button" onClick={() => setForm({ kind: 'issue', stock: row })}>{l('Issue', 'صرف')}</button>
            </>}
          </div></td>
        </tr>)}</tbody></GridTable>
      </div> : <Empty locale={locale} />)}
      {tab === 'catalog' && (catalog.length ? <div className="table-wrap">
        <GridTable gridId="parts-catalog" className="wp-table"><thead><tr>
          <th>{l('SKU / part', 'الرمز والقطعة')}</th><th>{l('Specification', 'المواصفة')}</th>
          <th>{l('Part type', 'نوع القطعة')}</th><th>{l('Unit', 'الوحدة')}</th><th>{l('Available', 'متاح')}</th><th>{l('Reorder at', 'حد إعادة الطلب')}</th><th></th>
        </tr></thead><tbody>{catalog.map(row => <tr key={row.id}>
          <td><strong>{row.sku}</strong><small>{row.description}</small></td><td>{row.specification ?? '—'}</td>
          <td>{row.partTypeName ?? '—'}</td><td>{row.unit}</td><td>{quantity(row.available, locale)}
            {row.belowReorder && <small className="wp-alert">{l('Reorder', 'إعادة طلب')}</small>}</td><td>{quantity(row.reorderLevel, locale)}</td>
          <td><div className="tr-actions">
            {canUpdate && <button type="button" className="small-button" onClick={() => setForm({ kind: 'part', part: row })}>{l('Edit', 'تعديل')}</button>}
            <RecordHistoryButton base={base} kind="SPARE_PART" id={row.id} locale={locale} enabled={canHistory} title={row.sku} />
            {canCreate && data.stores.length > 0 && <button type="button" className="small-button" onClick={() => setForm({ kind: 'purchase', part: row })}>{l('Request stock', 'طلب مخزون')}</button>}
          </div></td>
        </tr>)}</tbody></GridTable>
      </div> : <Empty locale={locale} />)}
      {tab === 'movements' && (movements.length ? <>
        <p className="tr-note">{l('Showing up to 300 most recent branch movements.', 'عرض أحدث ٣٠٠ حركة في الفرع.')}</p>
        <div className="table-wrap"><GridTable gridId="parts-stock-movements" className="wp-table"><thead><tr>
          <th>{l('Date', 'التاريخ')}</th><th>{l('Movement', 'الحركة')}</th><th>{l('SKU / part', 'الرمز والقطعة')}</th>
          <th>{l('Store / bin', 'المخزن والحاوية')}</th><th>{l('Quantity', 'الكمية')}</th><th>{l('Amount', 'القيمة')}</th>
          <th>{l('Job card', 'بطاقة العمل')}</th><th></th>
        </tr></thead><tbody>{movements.map(row => <tr key={row.id}>
          <td>{displayWhen(row.postedDate, locale)}</td><td>{nameOf(movementTypes, row.movementType, locale)}
            {row.receiptNumber && <small dir="ltr">{row.receiptNumber}</small>}</td>
          <td><strong>{row.sku}</strong><small>{row.partDescription}</small></td><td>{row.storeName} · {row.bin}</td>
          <td>{quantity(row.quantity, locale)}</td><td>{money(['RETURN', 'PURCHASE_RETURN'].includes(row.movementType) ? -row.valueAmount : row.valueAmount)}</td><td>{row.jobCode ?? '—'}</td>
          <td><button type="button" className="small-button" onClick={() => setMovementId(row.id)}>{l('Details', 'التفاصيل')}</button></td>
        </tr>)}</tbody></GridTable></div>
      </> : <Empty locale={locale} />)}
      {tab === 'reservations' && (reservations.length ? <div className="table-wrap">
        <GridTable gridId="parts-reservations" className="wp-table"><thead><tr>
          <th>{l('Job card', 'بطاقة العمل')}</th><th>{l('Part', 'القطعة')}</th><th>{l('Store / bin', 'المخزن والحاوية')}</th>
          <th>{l('Reserved', 'محجوز')}</th><th>{l('Remaining', 'المتبقي')}</th><th></th>
        </tr></thead><tbody>{reservations.map(row => <tr key={row.id}>
          <td>{row.jobCode}</td><td>{row.sku} · {row.description}</td><td>{row.storeName} · {row.bin}</td><td>{quantity(row.quantity, locale)}</td><td>{quantity(row.remaining, locale)}</td>
          <td><div className="tr-actions">
            {canCreate && <button type="button" className="small-button" onClick={() => setForm({ kind: 'issue', reservation: row })}>{l('Issue', 'صرف')}</button>}
            {canUpdate && <button type="button" className="small-button" onClick={() => setForm({ kind: 'release', reservation: row })}>{l('Release', 'إلغاء الحجز')}</button>}
          </div></td>
        </tr>)}</tbody></GridTable>
      </div> : <Empty locale={locale} />)}
      {tab === 'purchase' && (purchases.length ? <div className="table-wrap">
        <GridTable gridId="parts-purchase-requests" className="wp-table"><thead><tr>
          <th>{l('Request', 'الطلب')}</th><th>{l('SKU / part', 'الرمز والقطعة')}</th><th>{l('Deliver to', 'التسليم إلى')}</th>
          <th>{l('Requested / received', 'المطلوب والمستلم')}</th><th>{l('Required by', 'مطلوب بحلول')}</th><th>{l('Status', 'الحالة')}</th><th></th>
        </tr></thead><tbody>{purchases.map(row => <tr key={row.id}>
          <td><strong>{row.code}</strong></td><td>{row.sku}<small>{row.description}</small></td><td>{row.storeName}</td>
          <td>{quantity(row.quantity, locale)} / {quantity(row.received, locale)}</td><td>{displayWhen(row.requiredDate, locale)}</td>
          <td><State states={purchaseStates} value={row.status} locale={locale} /></td>
          <td><button type="button" className="small-button" onClick={() => setPurchaseId(row.id)}>{l('Open', 'فتح')}</button></td>
        </tr>)}</tbody></GridTable>
      </div> : <Empty locale={locale} />)}
    </Block>
    {movement && <EntryDrawer title={nameOf(movementTypes, movement.movementType, locale) + ' · ' + movement.sku}
      description={movement.partDescription} onClose={() => setMovementId(undefined)} wide>
    <Block title={l('Movement details', 'تفاصيل الحركة')}
      actions={<>
        <RecordHistoryButton base={base} kind="STOCK_MOVEMENT" id={movement.id} locale={locale} enabled={canHistory}
          title={nameOf(movementTypes, movement.movementType, locale) + ' · ' + movement.sku} />
        {movement.movementType === 'RECEIPT' && <TransactionPrintButton base={base} type="GOODS_RECEIPT" id={movement.id}
          locale={locale} caption={l('Print GRN', 'طباعة إشعار الاستلام')} reference={movement.receiptNumber ?? movement.sku} />}
      </>}>
      <Facts entries={[
        ...(movement.receiptNumber ? [{ label: l('Goods receipt number', 'رقم إشعار الاستلام'), value: movement.receiptNumber }] : []),
        ...(movement.originReceiptNumber ? [{ label: l('Original goods receipt', 'إشعار الاستلام الأصلي'), value: movement.originReceiptNumber }] : []),
        { label: l('Posted date', 'تاريخ التسجيل'), value: displayWhen(movement.postedDate, locale) },
        { label: l('Store / bin', 'المخزن والحاوية'), value: movement.storeName + ' · ' + movement.bin },
        { label: l('Job card / vehicle', 'بطاقة العمل والمركبة'), value: [movement.jobCode, movement.vehicleCode].filter(Boolean).join(' · ') || undefined },
        { label: l('Quantity', 'الكمية'), value: quantity(movement.quantity, locale) },
        { label: l('Unit cost at posting', 'تكلفة الوحدة عند التسجيل'), value: unitCost(movement.unitCost) },
        { label: l('Value / credit', 'القيمة أو الخصم'), value: money(['RETURN', 'PURCHASE_RETURN'].includes(movement.movementType) ? -movement.valueAmount : movement.valueAmount) },
        { label: l('Supplier', 'المورّد'), value: movement.supplier },
        { label: l('Purchase order', 'أمر الشراء'), value: movement.purchaseOrder },
        { label: l('Batch / serial', 'الدفعة والرقم التسلسلي'), value: movement.batchSerial },
        { label: l('Issued to mechanic', 'صُرفت للفني'), value: movement.mechanic },
        { label: l('Return condition', 'حالة القطعة المرتجعة'), value: nameOf(returnConditions, movement.returnCondition, locale) },
        { label: l('Notes / reason', 'الملاحظات والسبب'), value: movement.notes },
      ]} />
    </Block>
    </EntryDrawer>}
    {purchase && <EntryDrawer title={purchase.code + ' · ' + purchase.sku} description={purchase.description}
      onClose={() => setPurchaseId(undefined)} wide>
    <Block title={l('Purchase details', 'تفاصيل الشراء')} actions={<>
      <RecordHistoryButton base={base} kind="PURCHASE_REQUEST" id={purchase.id} locale={locale} enabled={canHistory} title={purchase.purchaseOrderNo ?? purchase.code} />
      <TransactionPrintButton base={base} type="PURCHASE_REQUEST" id={purchase.id} locale={locale}
        caption={l('Print purchase request', 'طباعة طلب الشراء')} reference={purchase.code} />
      {purchase.purchaseOrderNo && <TransactionPrintButton base={base} type="PURCHASE_ORDER" id={purchase.id} locale={locale}
        caption={l('Print purchase order', 'طباعة أمر الشراء')} reference={purchase.purchaseOrderNo} />}
      {canApprove && purchase.status === 'APPROVED' && !purchase.purchaseOrderNo &&
        <button type="button" className="primary" onClick={() => setForm({ kind: 'order', request: purchase })}>{l('Issue purchase order', 'إصدار أمر شراء')}</button>}
      {canApprove && purchase.status === 'PENDING' && <>
        <button type="button" className="primary" onClick={() => setForm({ kind: 'decision', request: purchase, action: 'APPROVE' })}>{l('Approve', 'موافقة')}</button>
        <button type="button" className="secondary" onClick={() => setForm({ kind: 'decision', request: purchase, action: 'REJECT' })}>{l('Reject', 'رفض')}</button>
      </>}
      {canApprove && ['PENDING', 'APPROVED'].includes(purchase.status) &&
        <button type="button" className="secondary" onClick={() => setForm({ kind: 'decision', request: purchase, action: 'CANCEL' })}>{purchase.purchaseOrderNo
          ? l('Cancel purchase order','إلغاء أمر الشراء') : l('Cancel request', 'إلغاء الطلب')}</button>}
      {canCreate && ['APPROVED', 'PART_RECEIVED'].includes(purchase.status) &&
        <button type="button" className="primary" onClick={() => setForm({ kind: 'receipt', request: purchase })}>{purchase.purchaseOrderNo
          ? l('Receive against PO', 'استلام مقابل أمر الشراء') : l('Receive against request', 'استلام مقابل الطلب')}</button>}
    </>}>
      <Facts entries={[
        { label: l('Supplier', 'المورّد'), value: purchase.orderedSupplier ?? purchase.suggestedSupplier },
        ...(purchase.purchaseOrderNo ? [
          { label: l('Purchase order', 'أمر الشراء'), value: purchase.purchaseOrderNo },
          { label: l('Issued on', 'تاريخ الإصدار'), value: displayWhen(purchase.orderedOn, locale) },
          { label: l('Ordered unit price', 'سعر الوحدة'), value: moneyNumber(purchase.orderedUnitPrice, purchase.orderedCurrency || data.currency, locale) },
        ] : []),
        { label: l('Status', 'الحالة'), value: nameOf(purchaseStates, purchase.status, locale) },
        { label: l('Specification', 'المواصفة'), value: purchase.specification },
        { label: l('Quantity requested', 'الكمية المطلوبة'), value: quantity(purchase.quantity, locale) },
        { label: l('Received', 'المستلمة'), value: quantity(purchase.received, locale) },
        { label: l('Deliver to', 'التسليم إلى'), value: purchase.storeName },
        { label: l('Required by', 'مطلوب بحلول'), value: displayWhen(purchase.requiredDate, locale) },
        { label: l('Related job', 'العمل المرتبط'), value: purchase.jobCode },
        { label: l('Requested by', 'مقدم الطلب'), value: purchase.requester },
        { label: l('Reason', 'السبب'), value: purchase.reason },
        { label: l('Last decision', 'آخر قرار'), value: [purchase.decider, purchase.decisionNote].filter(Boolean).join(' · ') || undefined },
      ]} />
    </Block>
    </EntryDrawer>}
    {form && <PartsEditor key={form.kind} base={base} locale={locale} data={data} form={form}
      close={() => setForm(undefined)} saved={result => afterSave(form, result)} />}
    {canCreate && openingStock && <BulkExcelImport base={base + '/parts/opening-stock/import/excel'} locale={locale}
      title={l('Upload opening stock from Excel', 'رفع المخزون الافتتاحي من Excel')}
      description={l('Use existing part and store codes. Review quantities and unit costs in the branch currency by store and bin before posting.',
        'استخدم رموز الأصناف والمخازن الموجودة. راجع الكميات وتكاليف الوحدات بعملة الفرع لكل مخزن وخانة قبل الترحيل.')}
      commitLabel={l('Post opening stock', 'ترحيل المخزون الافتتاحي')} onClose={() => setOpeningStock(false)}
      onImported={() => {
        openTab('inventory')
        setNotice(l('Opening stock posted. Check the quantities and average unit costs in Stock by bin.',
          'تم ترحيل المخزون الافتتاحي. تحقّق من الكميات ومتوسط تكاليف الوحدات في المخزون حسب الحاوية.'))
        view.refresh()
      }} />}
    <FleetWorkflow title={l('Connected stock workflow', 'سير عمل المخزون المتكامل')}
      description={l('Receive goods by branch and bin, reserve parts for a job card, issue them to the workshop and record unused returns. Damaged and warranty returns remain in quarantine.',
        'استلم الأصناف حسب الفرع والحاوية، واحجز القطع لبطاقة عمل واصرفها للورشة وسجّل الإرجاعات غير المستخدمة. تبقى القطع التالفة والمرتجعة تحت الضمان في الحجر.')}
      insight={<Block title={l('Replenishment watch', 'مراقبة إعادة التزويد')}>
        <p>{quantity(belowReorder.size, locale)} {l('items are below their reorder level based on usable, unreserved stock.',
          'أصناف دون حد إعادة الطلب وفق المخزون الصالح غير المحجوز.')}</p>
        <button type="button" className="secondary" onClick={() => { openTab('catalog', 'REORDER'); window.scrollTo(0, 0) }}>
          {l('Review reorder alerts', 'مراجعة تنبيهات إعادة الطلب')}
        </button>
      </Block>} />
  </div>
}

function PartsEditor({ base, locale, data, form, close, saved }: {
  base: string; locale: PageProps['locale']; data: PartsData; form: PartForm; close: () => void; saved: (value?: { id: string }) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const receipt = form.kind === 'receipt' ? form.request : undefined
  const asPurchase = form.kind === 'purchase' ? form : undefined
  const asIssue = form.kind === 'issue' ? form : undefined
  const initialStock = form.kind === 'reserve' ? form.stock : asIssue?.stock
  const [requestId, setRequestId] = useState(receipt?.id ?? '')
  const [storeId, setStoreId] = useState(receipt?.storeId ?? '')
  const [partId, setPartId] = useState(receipt?.partId ?? asPurchase?.part?.id ?? '')
  const [jobId, setJobId] = useState(asIssue?.reservation?.jobId ?? '')
  const [balanceId, setBalanceId] = useState(initialStock?.id ?? '')
  const [reservationId, setReservationId] = useState(asIssue?.reservation?.id ?? '')
  const [issueId, setIssueId] = useState('')
  const [returnReceiptId, setReturnReceiptId] = useState('')
  const [returnKey] = useState(() => form.kind === 'supplier-return' ? crypto.randomUUID() : '')
  const returnReceipt = data.returnableReceipts.find(row => row.id === returnReceiptId)
  const request = data.purchaseRequests.find(row => row.id === requestId)
  const part = data.parts.find(row => row.id === partId)
  const activeReservations = data.reservations.filter(row => row.jobId === jobId)
  const reservation = activeReservations.find(row => row.id === reservationId)
  const issue = data.returnableIssues.find(row => row.id === issueId)
  const stock = data.stock.find(row => row.id === balanceId)
  const suggestedMax = form.kind === 'receipt' && request ? request.quantity - request.received
    : form.kind === 'return' ? issue?.remaining
    : form.kind === 'issue' || form.kind === 'reserve' ? reservation?.remaining ?? stock?.available : undefined
  const job = data.jobs.find(row => row.id === jobId)

  function changeRequest(id: string) {
    setRequestId(id)
    const current = data.purchaseRequests.find(row => row.id === id)
    if (current) {
      setStoreId(current.storeId)
      setPartId(current.partId)
    }
  }

  function changeIssue(id: string) {
    setIssueId(id)
    const current = data.returnableIssues.find(row => row.id === id)
    if (current) setStoreId(current.storeId)
  }

  async function save(fields: FormData) {
    let endpoint = ''
    let method = 'POST'
    let payload: object
    switch (form.kind) {
      case 'store':
        endpoint = '/stores'
        payload = { code: stringField(fields, 'code'), name: stringField(fields, 'name') }
        break
      case 'part':
        endpoint = '/catalog' + (form.part ? '/' + form.part.id : '')
        method = form.part ? 'PUT' : 'POST'
        payload = { sku: stringField(fields, 'sku'), description: stringField(fields, 'description'), specification: optional(fields, 'specification'),
          unit: stringField(fields, 'unit'), reorderLevel: numeric(fields, 'reorder'),
          partTypeId: optional(fields, 'partType'), clearPartType: !optional(fields, 'partType') }
        break
      case 'receipt':
        endpoint = '/receipts'
        payload = { partId: part?.id ?? null, sku: optional(fields, 'sku'), description: optional(fields, 'description'), specification: optional(fields, 'specification'),
          reorderLevel: numeric(fields, 'reorder'), storeId, bin: stringField(fields, 'bin'), supplier: optional(fields, 'supplier'),
          purchaseOrder: optional(fields, 'purchaseOrder'), quantity: numeric(fields, 'quantity'), unitCost: numeric(fields, 'unitCost'),
          batchSerial: optional(fields, 'batch'), receivedDate: stringField(fields, 'date'), requestId: request?.id ?? null, notes: optional(fields, 'notes') }
        break
      case 'reserve':
        endpoint = '/reservations'
        payload = { jobId, balanceId, quantity: numeric(fields, 'quantity'), notes: optional(fields, 'notes') }
        break
      case 'issue':
        endpoint = '/issues'
        payload = { jobId, balanceId: reservation ? null : balanceId, reservationId: reservation?.id ?? null,
          quantity: numeric(fields, 'quantity'), mechanic: stringField(fields, 'mechanic'), issueDate: stringField(fields, 'date'), notes: optional(fields, 'notes') }
        break
      case 'return':
        endpoint = '/returns'
        payload = { issueId, quantity: numeric(fields, 'quantity'), condition: stringField(fields, 'condition'),
          storeId, bin: stringField(fields, 'bin'), reason: stringField(fields, 'reason'), returnDate: stringField(fields, 'date') }
        break
      case 'supplier-return':
        endpoint = '/supplier-returns'
        payload = { receiptId: returnReceiptId, requestKey: returnKey, quantity: numeric(fields, 'quantity'),
          reason: stringField(fields, 'reason'), returnDate: stringField(fields, 'date') }
        break
      case 'purchase':
        endpoint = '/purchase-requests'
        payload = { partId: part?.id ?? null, sku: optional(fields, 'sku'), description: optional(fields, 'description'),
          specification: optional(fields, 'specification'), storeId, supplier: optional(fields, 'supplier'), quantity: numeric(fields, 'quantity'),
          requiredDate: stringField(fields, 'date'), jobId: jobId || null, reason: optional(fields, 'reason') }
        break
      case 'order':
        endpoint = '/purchase-requests/' + form.request.id + '/po'
        payload = { supplier: stringField(fields, 'supplier'), unitPrice: numeric(fields, 'unitCost') }
        break
      case 'release':
        endpoint = '/reservations/' + form.reservation.id + '/release'
        payload = { note: optional(fields, 'note') }
        break
      case 'decision':
        endpoint = '/purchase-requests/' + form.request.id + '/actions'
        payload = { action: form.action, note: optional(fields, 'note') }
        break
    }
    saved(await submit<{ id: string }>(base + '/parts' + endpoint, payload, method))
  }

  const partSelect = <SelectField searchable={locale} title={l('Part / SKU', 'القطعة ورمز الصنف')} name="part" value={partId} disabled={!!request} required
    onChange={event => setPartId(event.currentTarget.value)}>
    <option value="">{l('Select a part…', 'اختر قطعة…')}</option>
    {data.parts.map(row => <option key={row.id} value={row.id}>{row.sku} · {row.description}</option>)}
    <option value="new">{l('Register new SKU', 'تسجيل صنف جديد')}</option>
  </SelectField>
  const newPart = partId === 'new' && <>
    <TextField title={l('New SKU', 'رمز الصنف الجديد')} name="sku" maxLength={60} required />
    <TextField title={l('Description', 'الوصف')} name="description" maxLength={180} required />
    <TextArea title={l('Specification', 'المواصفة')} name="specification" maxLength={500} />
  </>
  const storeSelect = <SelectField searchable={locale} title={form.kind === 'return' ? l('Return to store', 'إرجاع إلى المخزن')
    : form.kind === 'purchase' ? l('Deliver to branch store', 'التسليم إلى مخزن الفرع') : l('Receiving store', 'مخزن الاستلام')}
    name="storeId" value={storeId} disabled={!!request} onChange={event => setStoreId(event.currentTarget.value)} required>
    <option value="">{l('Select branch store…', 'اختر مخزن الفرع…')}</option>
    {data.stores.map(row => <option key={row.id} value={row.id}>{ref(row)}</option>)}
  </SelectField>
  const binSelect = <>
    <TextField key={issueId + storeId} title={form.kind === 'return' ? l('Return bin', 'خانة الإرجاع') : l('Bin location', 'موقع الحاوية')} name="bin" list="workshop-store-bin-values" maxLength={60}
      defaultValue={issue?.storeId === storeId ? issue?.bin : undefined} required />
    <datalist id="workshop-store-bin-values">
      {[...new Set(data.stock.filter(row => row.storeId === storeId).map(row => row.bin))]
        .map(value => <option key={value} value={value} />)}
    </datalist>
  </>
  const jobSelect = <SelectField searchable={locale} title={l('Job card', 'بطاقة العمل')} name="job" value={jobId} onChange={event => {
    setJobId(event.currentTarget.value); setReservationId('')
  }} required={form.kind !== 'purchase'}>
    <option value="">{l('Select open job card…', 'اختر بطاقة عمل مفتوحة…')}</option>
    {data.jobs.map(row => <option key={row.id} value={row.id}>{row.code} · {row.vehicleCode} · {row.description}</option>)}
  </SelectField>
  const balanceSelect = <SelectField searchable={locale} title={l('Part / store / bin', 'القطعة والمخزن والحاوية')} name="balance" value={balanceId}
    onChange={event => setBalanceId(event.currentTarget.value)} required>
    <option value="">{l('Select an available stock bin…', 'اختر حاوية مخزون متاحة…')}</option>
    {data.stock.filter(row => row.available > 0).map(row => <option key={row.id} value={row.id}>
      {row.sku} · {row.description} · {row.storeName} / {row.bin} · {quantity(row.available, locale)}
    </option>)}
  </SelectField>
  const quantityTitle = form.kind === 'receipt' ? l('Quantity received', 'الكمية المستلمة')
    : form.kind === 'issue' ? l('Quantity issued', 'الكمية المصروفة')
    : form.kind === 'return' ? l('Quantity returned', 'الكمية المرتجعة')
    : form.kind === 'purchase' ? l('Quantity requested', 'الكمية المطلوبة') : l('Quantity', 'الكمية')
  const qty = <TextField key={reservationId + balanceId + issueId + requestId} title={quantityTitle} name="quantity" type="number" min="0.001"
    max={suggestedMax} step="0.001" required defaultValue={form.kind === 'issue' && reservation ? suggestedMax : undefined} />
  const posted = <TextField title={form.kind === 'receipt' ? l('Received date', 'تاريخ الاستلام') : form.kind === 'return' ? l('Return date', 'تاريخ الإرجاع')
    : l('Issue date', 'تاريخ الصرف')} name="date" type="date" defaultValue={data.businessDate} min={issue?.postedDate} max={data.businessDate} required />
  const notes = <TextArea title={l('Reference / notes', 'المرجع والملاحظات')} name="notes" maxLength={2000} />
  const props = { locale, cancel: close, save }

  if (form.kind === 'store') return <Editor {...props} title={l('Add branch store', 'إضافة مخزن فرع')}>
    <TextField title={l('Store code', 'رمز المخزن')} name="code" maxLength={40} required />
    <TextField title={l('Store name', 'اسم المخزن')} name="name" maxLength={180} required />
  </Editor>
  if (form.kind === 'part') return <Editor {...props} title={form.part ? l('Edit part / reorder level', 'تعديل القطعة وحد إعادة الطلب') : l('Register spare part', 'تسجيل قطعة غيار')}>
    <TextField title={l('Part SKU', 'رمز الصنف')} name="sku" maxLength={60} defaultValue={form.part?.sku} readOnly={!!form.part} required />
    <TextField title={l('Description', 'الوصف')} name="description" maxLength={180} required defaultValue={form.part?.description} />
    <TextArea title={l('Specification', 'المواصفة')} name="specification" maxLength={500} defaultValue={form.part?.specification} />
    <SelectField searchable={locale} title={l('Part type', 'نوع القطعة')} name="partType" defaultValue={form.part?.partTypeId ?? ''}>
      <option value="">{l('Unclassified', 'غير مصنف')}</option>
      {data.partTypes.filter(row => row.active || row.id === form.part?.partTypeId)
        .map(row => <option key={row.id} value={row.id}>{ref(row)}</option>)}
    </SelectField>
    <TextField title={l('Unit of measure', 'وحدة القياس')} name="unit" maxLength={20} defaultValue={form.part?.unit ?? 'EA'} required />
    <TextField title={l('Reorder level', 'حد إعادة الطلب')} name="reorder" type="number" min="0" step="0.001" defaultValue={form.part?.reorderLevel ?? 0} required />
  </Editor>
  if (form.kind === 'receipt') return <Editor {...props} title={l('Receive stock', 'استلام مخزون')}>
    {partSelect}
    <SelectField searchable={locale} title={l('Purchase order / approved request', 'أمر الشراء / الطلب المعتمد')} value={requestId} onChange={event => changeRequest(event.currentTarget.value)}>
      <option value="">{l('Standalone receipt', 'استلام مستقل')}</option>
      {data.purchaseRequests.filter(row => ['APPROVED','PART_RECEIVED'].includes(row.status)).map(row =>
        <option key={row.id} value={row.id}>{row.purchaseOrderNo ?? row.code} · {row.sku} · {quantity(row.quantity - row.received, locale)}</option>)}
    </SelectField>
    {newPart}
    {partId === 'new' && <TextField title={l('Reorder level', 'حد إعادة الطلب')} name="reorder" type="number" min="0" step="0.001" defaultValue="0" />}
    {storeSelect}
    <TextField key={'supplier-' + requestId} title={l('Supplier', 'المورّد')} name="supplier" maxLength={180}
      defaultValue={request?.orderedSupplier ?? request?.suggestedSupplier} readOnly={!!request?.purchaseOrderNo} />
    <TextField key={'po-' + requestId} title={l('Purchase order', 'أمر الشراء')} name="purchaseOrder" maxLength={120}
      defaultValue={request?.purchaseOrderNo} readOnly={!!request?.purchaseOrderNo} />
    {qty}
    <TextField key={'cost-' + requestId} title={l('Unit cost', 'تكلفة الوحدة')} name="unitCost" type="number" min="0" step="0.0001"
      defaultValue={request?.orderedUnitPrice} readOnly={!!request?.purchaseOrderNo} required />
    <TextField title={l('Batch / serial', 'الدفعة والرقم التسلسلي')} name="batch" maxLength={120} />
    {binSelect}{posted}{notes}
  </Editor>
  if (form.kind === 'reserve') return <Editor {...props} title={l('Reserve stock for job', 'حجز مخزون للعمل')}>
    {jobSelect}{balanceSelect}{qty}
    <TextField title={l('Vehicle', 'المركبة')} value={job?.vehicleCode ?? ''} readOnly />
    {notes}
  </Editor>
  if (form.kind === 'issue') {
    const chosen = reservation ?? stock
    return <Editor {...props} title={l('Issue to job card', 'صرف لبطاقة عمل')}>
      {jobSelect}
      <SelectField searchable={locale} title={l('Part / SKU', 'القطعة ورمز الصنف')} value={reservation ? 'reserved:' + reservation.id : balanceId ? 'stock:' + balanceId : ''}
        onChange={event => {
          const [source, id = ''] = event.currentTarget.value.split(':')
          setReservationId(source === 'reserved' ? id : '')
          if (source !== 'reserved') setBalanceId(id)
        }} required>
        <option value="">{l('Select a part to issue…', 'اختر قطعة للصرف…')}</option>
        {activeReservations.length > 0 && <optgroup label={l('Reserved for this job', 'محجوز لبطاقة العمل الحالية')}>
          {activeReservations.map(row => <option key={row.id} value={'reserved:' + row.id}>
            {row.sku} · {row.description} · {row.storeName} / {row.bin} · {quantity(row.remaining, locale)}
          </option>)}
        </optgroup>}
        <optgroup label={l('Available stock', 'المخزون المتاح')}>
          {data.stock.filter(row => row.available > 0).map(row => <option key={row.id} value={'stock:' + row.id}>
            {row.sku} · {row.description} · {row.storeName} / {row.bin} · {quantity(row.available, locale)}
          </option>)}
        </optgroup>
      </SelectField>
      <TextField title={l('Store / bin', 'المخزن والخانة')} value={chosen ? chosen.storeName + ' / ' + chosen.bin : ''} readOnly />
      {qty}
      <TextField title={l('Issued to mechanic', 'صُرفت للفني')} name="mechanic" maxLength={180} required />
      <TextField title={l('Vehicle', 'المركبة')} value={job?.vehicleCode ?? ''} readOnly />
      {posted}
      {notes}
    </Editor>
  }
  if (form.kind === 'return') return <Editor {...props} title={l('Return part', 'إرجاع قطعة')}>
    <SelectField searchable={locale} title={l('Original issue / job card', 'عملية الصرف الأصلية وبطاقة العمل')} name="issue" value={issueId} required
      onChange={event => changeIssue(event.currentTarget.value)}>
      <option value="">{l('Select a returnable issue…', 'اختر قطعة قابلة للإرجاع…')}</option>
      {data.returnableIssues.map(row => <option key={row.id} value={row.id}>{row.jobCode} · {row.sku} · {row.postedDate} · {quantity(row.remaining, locale)}</option>)}
    </SelectField>
    <TextField title={l('Part / SKU', 'القطعة ورمز الصنف')} value={issue ? issue.sku + ' · ' + issue.description : ''} readOnly />
    {qty}
    <ChoiceField title={l('Return condition', 'حالة المرتجع')} name="condition" options={returnConditions} locale={locale} required value="UNUSED" />
    {storeSelect}{binSelect}{posted}
    <TextField title={l('Vehicle', 'المركبة')} value={issue?.vehicleCode ?? ''} readOnly />
    <TextArea title={l('Reason', 'السبب')} name="reason" maxLength={2000} required />
    <p className="tr-note tr-wide">{l('Unused and sealed parts return to stock. Damaged and warranty returns stay in quarantine without crediting the job.',
      'تعود القطع غير المستخدمة والمختومة إلى المخزون. تبقى القطع التالفة ومرتجعات الضمان في الحجر دون خصم تكلفة العمل.')}</p>
  </Editor>
  if (form.kind === 'supplier-return') return <Editor {...props} title={l('Return to supplier', 'إرجاع إلى المورّد')}>
    <SelectField searchable={locale} title={l('Original goods receipt', 'إشعار الاستلام الأصلي')} name="receipt" value={returnReceiptId}
      onChange={event => setReturnReceiptId(event.currentTarget.value)} required wide>
      <option value="">{l('Select a supplier receipt…', 'اختر إشعار استلام من مورّد…')}</option>
      {data.returnableReceipts.map(row => <option key={row.id} value={row.id}>
        {row.receiptNumber} · {row.sku} · {row.supplier} · {quantity(row.remaining, locale)}
      </option>)}
    </SelectField>
    {returnReceipt && <>
      <TextField title={l('Store / bin', 'المخزن والحاوية')} value={returnReceipt.storeName + ' / ' + returnReceipt.bin} readOnly />
      <TextField title={l('Batch / serial', 'الدفعة والرقم التسلسلي')} value={returnReceipt.batchSerial ?? ''} readOnly />
    </>}
    <TextField key={returnReceiptId} title={l('Quantity returned', 'الكمية المرتجعة')} name="quantity" type="number"
      min="0.001" step="0.001" max={returnReceipt?.remaining} required />
    <TextField title={l('Return date', 'تاريخ الإرجاع')} name="date" type="date" min={returnReceipt?.postedDate}
      max={data.businessDate} defaultValue={data.businessDate} required />
    <TextArea title={l('Reason', 'السبب')} name="reason" maxLength={2000} required />
    <p className="tr-note tr-wide">{l('Confirm the physical batch before posting. The return reduces available stock in the original bin.',
      'تحقق من الدفعة الفعلية قبل التسجيل. يخصم المرتجع من المخزون المتاح في الخانة الأصلية.')}</p>
  </Editor>
  if (form.kind === 'purchase') return <Editor {...props} title={l('Create purchase request', 'إنشاء طلب شراء')}>
    {partSelect}{newPart}{qty}
    <TextField title={l('Required by', 'مطلوب بحلول')} name="date" type="date" required defaultValue={data.businessDate} />
    {storeSelect}
    <TextField title={l('Suggested supplier', 'المورّد المقترح')} name="supplier" maxLength={180} />
    {jobSelect}
    <TextArea title={l('Reason / purchasing instructions', 'السبب وتعليمات الشراء')} name="reason" maxLength={2000} />
  </Editor>
  if (form.kind === 'order') return <Editor {...props} title={l('Issue purchase order', 'إصدار أمر شراء') + ' · ' + form.request.code}>
    <TextField title={l('Part / SKU', 'القطعة ورمز الصنف')} value={form.request.sku + ' · ' + form.request.description} readOnly wide />
    <TextField title={l('Quantity ordered', 'الكمية المطلوبة')} value={quantity(form.request.quantity, locale)} readOnly />
    <TextField title={l('Deliver to', 'التسليم إلى')} value={form.request.storeName} readOnly />
    <TextField title={l('Supplier', 'المورّد')} name="supplier" maxLength={180} defaultValue={form.request.suggestedSupplier} required />
    <TextField title={l('Unit price', 'سعر الوحدة') + ' · ' + data.currency} name="unitCost" type="number" min="0.0001" step="0.0001" required />
  </Editor>
  if (form.kind === 'release') return <Editor {...props} title={l('Release stock reservation', 'إلغاء حجز المخزون') + ' · ' + form.reservation.jobCode}>
    <p className="tr-note tr-wide">{quantity(form.reservation.remaining, locale)} {l('units return to available stock.', 'وحدات تعود إلى المخزون المتاح.')}</p>
    <TextArea title={l('Release reason', 'سبب إلغاء الحجز')} name="note" maxLength={2000} />
  </Editor>
  const decisionLabels = { APPROVE: l('Approve request', 'اعتماد الطلب'), REJECT: l('Reject request', 'رفض الطلب'), CANCEL: l('Cancel request', 'إلغاء الطلب') }
  return <Editor {...props} title={decisionLabels[form.action] + ' · ' + form.request.code}>
    <TextArea title={l('Decision note', 'ملاحظة القرار')} name="note" maxLength={2000} required={form.action === 'CANCEL'} />
  </Editor>
}
