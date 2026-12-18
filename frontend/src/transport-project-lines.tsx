import type { ReactNode } from 'react'
import { GridTable } from './grid-table'
import { MasterPicker } from './master-data-picker'
import { words } from './master-data-catalog'
import { choiceLabel, formattedNumber, label, money, units } from './transport-model'
import type { Locale } from './transport-model'
import { choices, Empty, SelectField, TextField } from './transport-ui'
import { commissionBases, commissionCategories, commissionLabels, costCategories, costRateLabels, detailsText, materialBases } from './transport-project-model'
import type { ProjectCharge, ProjectChoice, ProjectCommission, ProjectContainer, ProjectCostRates, ProjectLookups, ProjectMaterial } from './transport-project-model'

type Row<T> = T & { key: string }
type Amount = number | ''
type DraftCharge = Row<Omit<ProjectCharge, 'quantity' | 'buyUnitPrice' | 'sellUnitPrice'> & {
  quantity: Amount; buyUnitPrice: Amount; sellUnitPrice: Amount
}>
export type DraftMaterial = Row<Omit<ProjectMaterial, 'charges' | 'quantity' | 'buyUnitPrice' | 'sellUnitPrice'> & {
  quantity: Amount; buyUnitPrice: Amount; sellUnitPrice: Amount; charges: DraftCharge[]
}>
export type DraftContainer = Row<Omit<ProjectContainer, 'sizeFt'> & { sizeFt: Amount }>

export function newRow<T>(value: T): Row<T> {
  return { ...value, key: crypto.randomUUID() }
}

export function updateRow<T>(list: T[], index: number, patch: Partial<T>) {
  return list.map((row, position) => index === position ? { ...row, ...patch } : row)
}

export function draftMaterials(materials: ProjectMaterial[], copy = false): DraftMaterial[] {
  return materials.map(({ charges, ...material }) => newRow({
    ...material, id: copy ? undefined : material.id, charges: charges.map(newRow),
  }))
}

export function materialPayload(rows: DraftMaterial[]): ProjectMaterial[] {
  return rows.map(({ key, charges, quantity, buyUnitPrice, sellUnitPrice, ...row }) => ({
    ...row, quantity: Number(quantity), buyUnitPrice: Number(buyUnitPrice), sellUnitPrice: Number(sellUnitPrice),
    charges: charges.map(({ key, quantity, buyUnitPrice, sellUnitPrice, ...charge }) => ({
      ...charge, quantity: Number(quantity), buyUnitPrice: Number(buyUnitPrice), sellUnitPrice: Number(sellUnitPrice),
    })),
  }))
}

export function containerPayload(rows: DraftContainer[]): ProjectContainer[] {
  return rows.map(({ key, sizeFt, assignedJobId, ...row }) => ({ ...row, sizeFt: Number(sizeFt) }))
}

export function ProjectSection({ title, children }: { title: string; children: ReactNode }) {
  return <fieldset className="project-section tr-grid">
    <legend>{title}</legend>
    {children}
  </fieldset>
}

function AmountField({ title, value, onChange, min = 0, max, step = '0.01', required }: {
  title: string; value: Amount; onChange: (value: Amount) => void; min?: number; max?: number; step?: string; required?: boolean
}) {
  return <TextField title={title} type="number" min={min} max={max} step={step} value={value} required={required}
    onChange={event => onChange(event.currentTarget.value === '' ? '' : event.currentTarget.valueAsNumber)} />
}

export function MaterialsEditor({ locale, lookups, rows, onChange }: {
  locale: Locale; lookups: ProjectLookups; rows: DraftMaterial[]; onChange: (rows: DraftMaterial[]) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  function addMaterial() {
    onChange([...rows, newRow({ description: '', priceBasis: 'PER_UNIT', unit: 'LOAD', quantity: 1, buyUnitPrice: 0, sellUnitPrice: 0, charges: [] })])
  }
  return <div className="project-lines tr-wide">
    {rows.length === 0 && <Empty locale={locale}>{l('No material lines added.', 'لم تُضف بنود مواد.')}</Empty>}
    {rows.map((row, index) => {
      const change = (patch: Partial<DraftMaterial>) => onChange(updateRow(rows, index, patch))
      const lNum = formattedNumber(index + 1, locale)
      return <fieldset key={row.key} className="project-line tr-grid">
        <legend>{l('Material', 'المادة')} {lNum}</legend>
        <MasterPicker locale={locale} title={l('Saved lane', 'المسار المحفوظ')} items={lookups.lanes} value={row.laneId ?? ''}
          onChange={laneId => change({ laneId: laneId || null })} />
        <MasterPicker locale={locale} title={l('Commodity', 'البضاعة')} items={lookups.commodities} value={row.materialId ?? ''}
          onChange={materialId => {
            const commodity = lookups.commodities.find(item => item.id === materialId)
            change({ materialId: materialId || null, description: row.description || commodity?.name || '', unit: detailsText(commodity, 'unit') || row.unit })
          }} />
        <TextField title={l('Material description', 'وصف المادة')} required maxLength={240} wide value={row.description}
          onChange={event => change({ description: event.target.value })} />
        <TextField title={l('Material type', 'نوع المادة')} maxLength={120} value={row.materialType ?? ''}
          onChange={event => change({ materialType: event.target.value || null })} />
        <TextField title={l('Material subtype', 'النوع الفرعي للمادة')} maxLength={120} value={row.materialSubtype ?? ''}
          onChange={event => change({ materialSubtype: event.target.value || null })} />
        <SelectField title={l('Price basis', 'أساس السعر')} value={row.priceBasis} onChange={event => change({ priceBasis: event.target.value })}>
          {choices(materialBases, locale, row.priceBasis)}
        </SelectField>
        <SelectField title={l('Unit', 'الوحدة')} value={row.unit} onChange={event => change({ unit: event.target.value })}>
          {choices(units, locale, row.unit)}
        </SelectField>
        <AmountField title={l('Quantity', 'الكمية')} value={row.quantity} onChange={quantity => change({ quantity })}
          min={0.001} step="0.001" required />
        <AmountField title={l('Weight (tonnes)', 'الوزن (طن)')} value={row.weightTonnes ?? ''} step="0.001"
          onChange={value => change({ weightTonnes: value === '' ? null : value })} />
        <AmountField title={l('Buying unit price', 'سعر شراء الوحدة')} value={row.buyUnitPrice} onChange={buyUnitPrice => change({ buyUnitPrice })} required />
        <AmountField title={l('Selling unit price', 'سعر بيع الوحدة')} value={row.sellUnitPrice} onChange={sellUnitPrice => change({ sellUnitPrice })} required />
        <div className="tr-wide project-line-actions">
          <button type="button" className="small-button" onClick={() =>
            change({ charges: [...row.charges, newRow({ chargeCode: '', description: '', quantity: 1, buyUnitPrice: 0, sellUnitPrice: 0 })] })}>
            {l('Add charge', 'إضافة رسم')}
          </button>
          <button type="button" className="small-button" onClick={() => onChange(rows.filter(item => item.key !== row.key))}>
            {l('Remove material', 'إزالة المادة')} {lNum}
          </button>
        </div>
        {row.charges.map((charge, chargeIndex) => {
          const update = (patch: Partial<DraftCharge>) => change({ charges: updateRow(row.charges, chargeIndex, patch) })
          const chargeNumber = formattedNumber(chargeIndex + 1, locale)
          return <fieldset key={charge.key} className="tr-wide project-charge tr-grid">
            <legend>{l('Charge', 'الرسم')} {chargeNumber}</legend>
            <SelectField searchable={locale} title={l('Charge code', 'رمز الرسم')} required value={charge.chargeCode} onChange={event => {
              const option = lookups.chargeCodes.find(item => item.code === event.target.value)
              update({ chargeCode: event.target.value, description: charge.description || option?.name || '' })
            }}>
              <option value="">{l('Choose a charge code', 'اختر رمز الرسم')}</option>
              {charge.chargeCode && !lookups.chargeCodes.some(item => item.code === charge.chargeCode) &&
                <option value={charge.chargeCode}>{charge.chargeCode}</option>}
              {lookups.chargeCodes.map(item => <option key={item.id} value={item.code}>{item.code} · {locale === 'ar' && item.nameAr ? item.nameAr : item.name}</option>)}
            </SelectField>
            <TextField title={l('Charge description', 'وصف الرسم')} maxLength={240} value={charge.description}
              onChange={event => update({ description: event.target.value })} />
            <AmountField title={l('Charge quantity', 'كمية الرسم')} value={charge.quantity} onChange={quantity => update({ quantity })}
              min={0.001} step="0.001" required />
            <AmountField title={l('Buying unit charge', 'رسم شراء الوحدة')} value={charge.buyUnitPrice} onChange={buyUnitPrice => update({ buyUnitPrice })} required />
            <AmountField title={l('Selling unit charge', 'رسم بيع الوحدة')} value={charge.sellUnitPrice} onChange={sellUnitPrice => update({ sellUnitPrice })} required />
            <div className="project-line-actions"><button type="button" className="small-button" onClick={() =>
              change({ charges: row.charges.filter(item => item.key !== charge.key) })}>{l('Remove charge', 'إزالة الرسم')} {chargeNumber}</button></div>
          </fieldset>
        })}
      </fieldset>
    })}
    <div className="project-line-actions"><button type="button" className="secondary" onClick={addMaterial}>{l('Add material', 'إضافة مادة')}</button></div>
  </div>
}

export function ContainersEditor({ locale, lookups, rows, onChange }: {
  locale: Locale; lookups: ProjectLookups; rows: DraftContainer[]; onChange: (rows: DraftContainer[]) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  return <div className="project-lines tr-wide">
    {rows.length === 0 && <Empty locale={locale}>{l('The manifest is empty.', 'بيان الحاويات فارغ.')}</Empty>}
    {rows.map((container, index) => {
      const change = (patch: Partial<DraftContainer>) => onChange(updateRow(rows, index, patch))
      return <fieldset key={container.key} className="project-line tr-grid">
        <legend>{l('Container', 'الحاوية')} {formattedNumber(index + 1, locale)}</legend>
        <MasterPicker locale={locale} title={l('Container master', 'سجل الحاوية')} items={lookups.containerMasters}
          value={container.containerMasterId ?? ''} empty={l('Enter a container manually', 'إدخال حاوية يدوياً')} onChange={containerMasterId => {
            if (!containerMasterId) { change({ containerMasterId: null }); return }
            const item = lookups.containerMasters.find(option => option.id === containerMasterId)
            const size = item?.details?.sizeFt
            change({ containerMasterId, containerNumber: item?.code ?? container.containerNumber,
              sizeFt: typeof size === 'number' ? size : container.sizeFt, containerType: detailsText(item, 'containerType') || container.containerType })
          }} />
        <TextField title={l('Container number', 'رقم الحاوية')} value={container.containerNumber} required dir="ltr" maxLength={60}
          onChange={event => change({ containerNumber: event.target.value })} />
        <TextField title={l('Seal number', 'رقم الختم')} value={container.sealNumber ?? ''} dir="ltr" maxLength={60}
          onChange={event => change({ sealNumber: event.target.value || null })} />
        <AmountField title={l('Size (ft)', 'المقاس (قدم)')} value={container.sizeFt} min={20} max={45} step="1" required
          onChange={sizeFt => change({ sizeFt })} />
        <TextField title={l('Container type', 'نوع الحاوية')} value={container.containerType ?? ''} maxLength={80}
          onChange={event => change({ containerType: event.target.value || null })} />
        <TextField title={l('Commodity', 'البضاعة')} value={container.commodity ?? ''} maxLength={240}
          onChange={event => change({ commodity: event.target.value || null })} />
        <div className="tr-wide project-line-actions">
          {container.assignedJobId
            ? <p className="tr-note">{l('Assigned to a job', 'مخصصة لمهمة')}</p>
            : <button type="button" className="small-button" onClick={() => onChange(rows.filter(item => item.key !== container.key))}>
              {l('Remove container', 'إزالة الحاوية')}
            </button>}
        </div>
      </fieldset>
    })}
    <div className="project-line-actions">
      <button type="button" className="secondary" onClick={() =>
        onChange([...rows, newRow({ containerNumber: '', sizeFt: 20 })])}>{l('Add container', 'إضافة حاوية')}</button>
    </div>
  </div>
}

export function ProjectRateFields({ locale, costRates, commissions, onCostChange, onCommissionChange }: {
  locale: Locale; costRates: ProjectCostRates; commissions: ProjectCommission[]
  onCostChange: (rates: ProjectCostRates) => void; onCommissionChange: (rates: ProjectCommission[]) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  return <>
    <h3 className="entry-section tr-wide">{l('Cost per kilometre', 'التكلفة لكل كيلومتر')}</h3>
    {costCategories.map(key => <AmountField key={key} title={words(locale, costRateLabels[key])}
      value={costRates[key] ?? ''} step="0.001" onChange={value => onCostChange({ ...costRates, [key]: value === '' ? null : value })} />)}
    <h3 className="entry-section tr-wide">{l('Commission rates', 'معدلات العمولة')}</h3>
    {commissionCategories.map(category => {
      const rule = commissions.find(item => item.category === category)
      const update = (next?: ProjectCommission) =>
        onCommissionChange([...commissions.filter(item => item.category !== category), ...(next ? [next] : [])])
      return <fieldset className="project-commission tr-grid tr-wide" key={category}>
        <legend>{words(locale, commissionLabels[category])}</legend>
        <SelectField title={l('Basis', 'الأساس')} value={rule?.basis ?? ''} onChange={event => {
          const basis = event.target.value
          update(basis ? { category, basis, rate: rule?.rate ?? 0 } : undefined)
        }}>
          <option value="">{l('No commission', 'بدون عمولة')}</option>
          {choices(commissionBases, locale)}
        </SelectField>
        {rule && <AmountField title={l('Rate', 'المعدل')} value={rule.rate} step="0.001" required
          onChange={value => update({ ...rule, rate: Number(value) })} />}
      </fieldset>
    })}
  </>
}

export function MaterialRegister({ gridId, materials, lanes, locale, currency }: {
  gridId: string
  materials: ProjectMaterial[]; lanes: ProjectChoice[]; locale: Locale; currency: string
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  if (!materials.length) return <Empty locale={locale}>{l('No material lines added.', 'لم تُضف بنود مواد.')}</Empty>
  return <div className="table-wrap"><GridTable gridId={gridId}>
    <thead><tr>
      <th scope="col">{l('Material / lane', 'المادة / المسار')}</th>
      <th scope="col">{l('Price basis', 'أساس السعر')}</th>
      <th scope="col">{l('Quantity', 'الكمية')}</th>
      <th scope="col">{l('Buying unit price', 'سعر شراء الوحدة')}</th>
      <th scope="col">{l('Selling unit price', 'سعر بيع الوحدة')}</th>
      <th scope="col">{l('Charges', 'الرسوم')}</th>
    </tr></thead>
    <tbody>{materials.map((line, index) => <tr key={line.id ?? index}>
      <td>{line.description}<small className="tr-secondary">{lanes.find(item => item.id === line.laneId)?.name}</small></td>
      <td>{choiceLabel(materialBases, line.priceBasis, locale)}</td>
      <td>{formattedNumber(line.quantity, locale)} {choiceLabel(units, line.unit, locale)}</td>
      <td>{money(line.buyUnitPrice, locale, currency)}</td>
      <td>{money(line.sellUnitPrice, locale, currency)}</td>
      <td>{line.charges.map((charge, chargeIndex) => <div key={chargeIndex}>
        <bdi>{charge.chargeCode}</bdi> · {formattedNumber(charge.quantity, locale)} × {money(charge.sellUnitPrice, locale, currency)}
      </div>)}</td>
    </tr>)}</tbody>
  </GridTable></div>
}
