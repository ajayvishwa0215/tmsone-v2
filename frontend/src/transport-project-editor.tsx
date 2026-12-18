import { useState } from 'react'
import type { FormEvent } from 'react'
import { api } from './api'
import { EntryDrawer } from './entry-drawer'
import { words } from './master-data-catalog'
import { MasterPicker } from './master-data-picker'
import { body, errorText, label, optionalNumber, optionalText, textOf, units } from './transport-model'
import type { Locale } from './transport-model'
import { choices, SelectField, TextField } from './transport-ui'
import { containerPayload, ContainersEditor, draftMaterials, MaterialsEditor, materialPayload, newRow, ProjectRateFields, ProjectSection } from './transport-project-lines'
import type { DraftContainer } from './transport-project-lines'
import { consignorFields, consignorKeys, projectNow, projectStatuses, projectTypes } from './transport-project-model'
import type { ProjectLookups, ProjectRecord } from './transport-project-model'

export function ProjectSaveActions({ locale, busy, onCancel }: { locale: Locale; busy: boolean; onCancel: () => void }) {
  return <div className="entry-actions">
    <button type="button" className="secondary" disabled={busy} onClick={onCancel}>{label(locale, 'Cancel', 'إلغاء')}</button>
    <button type="submit" className="primary" disabled={busy}>{busy
      ? label(locale, 'Saving…', 'جارٍ الحفظ…')
      : label(locale, 'Save record', 'حفظ السجل')}</button>
  </div>
}

type Props = {
  base: string
  locale: Locale
  branchName: string
  timeZone: string
  lookups: ProjectLookups
  project?: ProjectRecord
  onSaved: (record: ProjectRecord) => void
  onCancel: () => void
}

export function ProjectEditor({ base, locale, branchName, timeZone, lookups, project, onSaved, onCancel }: Props) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const today = projectNow(timeZone).slice(0, 10)
  const [customerId, setCustomer] = useState(project?.customerId ?? '')
  const [contractId, setContract] = useState(project?.contractId ?? '')
  const [materials, setMaterials] = useState(() => draftMaterials(project?.materials ?? []))
  const [containers, setContainers] = useState<DraftContainer[]>(() => (project?.containers ?? []).map(newRow))
  const [costRates, setCostRates] = useState(project?.costRates ?? {})
  const [commissionRates, setCommissionRates] = useState(project?.commissionRates ?? [])
  const [busy, setBusy] = useState(false)
  const [failure, setFailure] = useState('')
  const scopeContracts = lookups.contracts.filter(item => (item.customerId ?? item.details?.customerId) === customerId)
  const projectJobs = project?.jobs ?? []
  const hasOutstandingJobs = projectJobs.some(job => job.status === 'SCHEDULED' || job.status === 'IN_PROGRESS')
  const hasCompletedJob = projectJobs.some(job => job.status === 'COMPLETED')
  const statusOptions = projectStatuses.filter(status => {
    if (status.value === 'COMPLETED') return !!project && hasCompletedJob && !hasOutstandingJobs
    if (status.value === 'CANCELLED') return !!project && !hasCompletedJob && !hasOutstandingJobs
    return status.value !== 'SCHEDULED' || project?.status !== 'IN_PROGRESS'
  })

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy) return
    const values = new FormData(event.currentTarget)
    const startDate = textOf(values, 'startDate')
    const endDate = optionalText(values, 'endDate')
    if (endDate && endDate < startDate) {
      setFailure(l('End date must be on or after the project start date.', 'يجب أن يكون تاريخ الانتهاء في تاريخ بدء المشروع أو بعده.'))
      return
    }
    const consignor = Object.fromEntries(consignorKeys.map(key => [key, optionalText(values, 'consignor.' + key)]))
    const payload = {
      version: project?.version, name: textOf(values, 'name'), customerId, contractId: contractId || null,
      quotationReference: optionalText(values, 'quotationReference'),
      projectType: textOf(values, 'projectType'), status: textOf(values, 'status'),
      bookingDate: textOf(values, 'bookingDate'), startDate, endDate,
      department: optionalText(values, 'department'), salesperson: optionalText(values, 'salesperson'),
      consignor: Object.values(consignor).some(Boolean) ? consignor : null,
      beCode: optionalText(values, 'beCode'), blCode: optionalText(values, 'blCode'),
      voyage: optionalText(values, 'voyage'), vessel: optionalText(values, 'vessel'),
      berthingDate: optionalText(values, 'berthingDate'), demurrageFreeDays: optionalNumber(values, 'demurrageFreeDays'),
      quantity: optionalNumber(values, 'quantity'), unit: textOf(values, 'unit'), weightTonnes: optionalNumber(values, 'weightTonnes'),
      mobileSync: project?.mobileSync ?? false, containerRequired: values.has('containerRequired'),
      materials: materialPayload(materials), containers: containerPayload(containers), costRates, commissionRates,
    }
    setBusy(true)
    setFailure('')
    try {
      const saved = await api<ProjectRecord>(project ? `${base}/${project.id}` : base, body(project ? 'PUT' : 'POST', payload))
      onSaved(saved)
    } catch (error) {
      setFailure(errorText(error, locale))
    } finally { setBusy(false) }
  }

  return <EntryDrawer wide busy={busy} onClose={onCancel}
    title={project ? l('Edit project', 'تعديل المشروع') : l('New project', 'مشروع جديد')}
    description={project?.reference}>
    <form onSubmit={save} className="project-editor">
      <fieldset disabled={busy} className="project-form-body">
        <ProjectSection title={l('General details', 'التفاصيل العامة')}>
          <TextField title={l('Project name', 'اسم المشروع')} name="name" defaultValue={project?.name} maxLength={180} required wide />
          {project && project.jobCount > 0 ? <TextField title={l('Customer', 'العميل')} value={project.customerName} readOnly />
            : <MasterPicker title={l('Customer', 'العميل')} locale={locale} items={lookups.customers} value={customerId} required
              onChange={id => { setCustomer(id); setContract('') }} />}
          <TextField title={l('Branch', 'الفرع')} value={branchName} readOnly />
          <TextField title={l('Quotation reference', 'مرجع عرض السعر')} name="quotationReference" defaultValue={project?.quotationReference ?? ''} maxLength={80} />
          <MasterPicker title={l('Customer contract', 'عقد العميل')} locale={locale} items={scopeContracts} value={contractId} onChange={setContract}
            empty={customerId ? l('No contract', 'بدون عقد') : l('Choose a customer first', 'اختر العميل أولاً')} />
          <SelectField title={l('Project type', 'نوع المشروع')} name="projectType" defaultValue={project?.projectType ?? 'STANDARD'} required>
            {choices(projectTypes, locale)}
          </SelectField>
          <SelectField title={l('Status', 'الحالة')} name="status" defaultValue={project?.status ?? 'SCHEDULED'} required>
            {choices(statusOptions, locale)}
          </SelectField>
          {project && !statusOptions.some(status => status.value === 'COMPLETED') && <p className="tr-note tr-wide">
            {l('To complete this project, complete at least one job and clear all scheduled or in-progress jobs.',
              'لإكمال المشروع، أكمل مهمة واحدة على الأقل وأنهِ جميع المهام المجدولة أو قيد التنفيذ.')}
          </p>}
          <TextField title={l('Department', 'القسم')} name="department" defaultValue={project?.department ?? ''} maxLength={120} />
          <TextField title={l('Salesperson', 'مسؤول المبيعات')} name="salesperson" defaultValue={project?.salesperson ?? ''} maxLength={120} />
          <TextField title={l('Booking date', 'تاريخ الحجز')} name="bookingDate" type="date" defaultValue={project?.bookingDate ?? today} required />
          <TextField title={l('Start date', 'تاريخ البدء')} name="startDate" type="date" defaultValue={project?.startDate ?? today} required />
          <TextField title={l('End date', 'تاريخ الانتهاء')} name="endDate" type="date" defaultValue={project?.endDate ?? ''} />
          <TextField title={l('Currency', 'العملة')} value={lookups.currency} readOnly />
          <TextField title={l('Quantity', 'الكمية')} type="number" name="quantity" min="0" step="0.001" defaultValue={project?.quantity ?? ''} />
          <SelectField title={l('Unit', 'الوحدة')} name="unit" defaultValue={project?.unit ?? 'LOAD'} required>
            {choices(units, locale, project?.unit)}
          </SelectField>
          <TextField title={l('Weight (tonnes)', 'الوزن (طن)')} type="number" name="weightTonnes" min="0" step="0.001" defaultValue={project?.weightTonnes ?? ''} />
        </ProjectSection>
        <ProjectSection title={l('Consignor', 'المرسل')}>
          {consignorKeys.map(key => <TextField key={key} title={words(locale, consignorFields[key])} name={'consignor.' + key}
            maxLength={key === 'streetAddress' || key === 'webAddress' ? 240 : 120} defaultValue={project?.consignor?.[key] ?? ''} />)}
        </ProjectSection>
        <ProjectSection title={l('Port and shipment references', 'مراجع الميناء والشحنة')}>
          <TextField title={l('Bill of entry (B/E)', 'بيان الدخول')} name="beCode" defaultValue={project?.beCode ?? ''} maxLength={80} />
          <TextField title={l('Bill of lading (B/L)', 'بوليصة الشحن')} name="blCode" defaultValue={project?.blCode ?? ''} maxLength={80} />
          <TextField title={l('Vessel', 'السفينة')} name="vessel" defaultValue={project?.vessel ?? ''} maxLength={120} />
          <TextField title={l('Voyage', 'الرحلة البحرية')} name="voyage" defaultValue={project?.voyage ?? ''} maxLength={80} />
          <TextField title={l('Vessel berthing date', 'تاريخ رسو السفينة')} name="berthingDate" type="date" defaultValue={project?.berthingDate ?? ''} />
          <TextField title={l('Demurrage-free days', 'الأيام المعفاة من رسوم التأخير')} name="demurrageFreeDays" type="number" min="0" step="1"
            defaultValue={project?.demurrageFreeDays ?? ''} />
        </ProjectSection>
        <ProjectSection title={l('Materials, routes and charges', 'المواد والمسارات والرسوم')}>
          <MaterialsEditor locale={locale} lookups={lookups} rows={materials} onChange={setMaterials} />
        </ProjectSection>
        <ProjectSection title={l('Container manifest', 'بيان الحاويات')}>
          <label className="project-check tr-wide"><input type="checkbox" name="containerRequired" defaultChecked={project?.containerRequired} />
            {l('Require a manifest container for every job', 'اشتراط تخصيص حاوية من البيان لكل مهمة')}
          </label>
          <ContainersEditor locale={locale} lookups={lookups} rows={containers} onChange={setContainers} />
        </ProjectSection>
        <ProjectSection title={l('Default job cost rates', 'معدلات التكلفة الافتراضية للمهام')}>
          <ProjectRateFields locale={locale} costRates={costRates} commissions={commissionRates}
            onCostChange={setCostRates} onCommissionChange={setCommissionRates} />
        </ProjectSection>
      </fieldset>
      {failure && <p className="tr-error project-error" role="alert">{failure}</p>}
      <ProjectSaveActions locale={locale} busy={busy} onCancel={onCancel} />
    </form>
  </EntryDrawer>
}
