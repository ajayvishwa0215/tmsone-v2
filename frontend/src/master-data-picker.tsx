import { useEffect, useState } from 'react'
import { optionName, readMasters, words } from './master-data-catalog'
import type { MasterChoice, MasterKind, MasterRecord } from './master-data-catalog'
import type { Locale } from './transport-model'
import { SelectField } from './transport-ui'
import './master-data.css'

export function useMasterChoices(url: string, kind?: MasterKind | readonly MasterKind[]) {
  const [records, setRecords] = useState<MasterRecord[]>([])
  useEffect(() => {
    const connection = new AbortController()
    const request = typeof kind === 'object'
      ? Promise.all(kind.map(entry => readMasters(url, entry, connection.signal).catch(() => []))).then(results => results.flat())
      : readMasters(url, kind, connection.signal)
    request
      .then(rows => { if (!connection.signal.aborted) setRecords(rows) })
      .catch(() => { if (!connection.signal.aborted) setRecords([]) })
    return () => connection.abort()
  }, [url, kind])
  return records
}

export function MasterPicker({ locale, title, items, value, onChange, empty, name, required, defaultValue, wide }: {
  locale: Locale
  title: string
  items: MasterChoice[]
  value?: string
  onChange?: (value: string) => void
  empty?: string
  name?: string
  required?: boolean
  defaultValue?: string
  wide?: boolean
}) {
  const [localValue, setLocalValue] = useState(defaultValue ?? '')
  const selected = value ?? localValue
  const options = items.filter(item => item.id === selected || item.active !== false)
  return <SelectField searchable={locale} title={title} wide={wide} name={name} required={required} value={selected} onChange={event => {
    setLocalValue(event.target.value)
    onChange?.(event.target.value)
  }}>
    <option value="">{empty ?? words(locale, ['Choose a record', 'اختر سجلاً'])}</option>
    {selected && !options.some(item => item.id === selected) &&
      <option value={selected}>{words(locale, ['Saved selection', 'الاختيار المحفوظ'])}</option>}
    {options.map(item => <option key={item.id} value={item.id} data-search={[item.code, item.name, item.nameAr].filter(Boolean).join(' ')}>
      {item.code} · {optionName(item, locale)}{item.active === false ? words(locale, [' (inactive)', ' (غير نشط)']) : ''}
    </option>)}
  </SelectField>
}
