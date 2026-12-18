import { useEffect, useState } from 'react'
import type { FormEvent, ReactNode } from 'react'
import { api } from './api'
import { EntryDrawer } from './entry-drawer'
import type { Choice, Locale } from './transport-model'
import { label } from './transport-model'
import { Block, Empty, SelectField, choices } from './transport-ui'
import { nameOf, problem } from './fleet-workshop-model'

export function useBranchData<T>(url: string | null, locale: Locale) {
  const [result, setResult] = useState<{ url: string; value: T }>()
  const [failed, setFailed] = useState<{ url: string; message: string }>()
  const [revision, setRevision] = useState(0)
  const [loading, setLoading] = useState(false)

  useEffect(() => {
    if (!url) return
    const request = new AbortController()
    setLoading(true)
    setFailed(undefined)
    void api<T>(url, { signal: request.signal }).then(
      value => { if (!request.signal.aborted) setResult({ url, value }) },
      error => { if (!request.signal.aborted) setFailed({ url, message: problem(error, locale) }) },
    ).finally(() => {
      if (!request.signal.aborted) setLoading(false)
    })
    return () => request.abort()
  }, [url, locale, revision])

  return {
    data: result?.url === url ? result.value : undefined,
    error: failed?.url === url ? failed.message : '',
    loading,
    refresh: () => setRevision(value => value + 1),
  }
}

export function PageLoading({ label: title, error, locale, onRefresh }: { label: string; error: string; locale: Locale; onRefresh: () => void }) {
  return <Block title={title}>
    {error ? <div className="wp-error-row">
      <p role="alert" className="tr-error">{error}</p>
      <button type="button" className="secondary" onClick={onRefresh}>{label(locale, 'Try again', 'إعادة المحاولة')}</button>
    </div> : <Empty locale={locale}>{label(locale, 'Loading branch records…', 'جارٍ تحميل سجلات الفرع…')}</Empty>}
  </Block>
}

export function ChoiceField({ title, name, locale, options, value, placeholder, required }: {
  title: string; name: string; locale: Locale; options: Choice[]; value?: string; placeholder?: string; required?: boolean
}) {
  return <SelectField title={title} name={name} required={required} defaultValue={value ?? ''}>
    <option value="">{placeholder ?? label(locale, 'Select…', 'اختر…')}</option>
    {choices(options, locale, value)}
  </SelectField>
}

export function State({ states, value, locale }: { states: Choice[]; value: string; locale: Locale }) {
  return <span className="tr-status wp-state" data-wp-state={value}>{nameOf(states, value, locale)}</span>
}

export function Editor({ title, text, locale, cancel, save, children, submitText }: {
  title: string; text?: string; locale: Locale; cancel: () => void; save: (form: FormData) => Promise<void>;
  children: ReactNode; submitText?: string
}) {
  const [pending, setPending] = useState(false)
  const [error, setError] = useState('')

  async function saveForm(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (pending) return
    setPending(true)
    setError('')
    try {
      await save(new FormData(event.currentTarget))
    } catch (failure) {
      setError(problem(failure, locale))
    } finally {
      setPending(false)
    }
  }

  return <EntryDrawer title={title} description={text} onClose={cancel} busy={pending}>
    <form onSubmit={saveForm}>
      <fieldset disabled={pending} className="tr-grid wp-fieldset">
        {children}
      </fieldset>
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="entry-actions">
        <button type="button" className="secondary" disabled={pending} onClick={cancel}>{label(locale, 'Cancel', 'إلغاء')}</button>
        <button type="submit" className="primary" disabled={pending}>{pending
          ? label(locale, 'Saving…', 'جارٍ الحفظ…') : submitText ?? label(locale, 'Save record', 'حفظ السجل')}</button>
      </div>
    </form>
  </EntryDrawer>
}

export function Checkbox({ name, title, checked, onChange, defaultChecked, disabled }: {
  name: string; title: string; checked?: boolean; onChange?: (checked: boolean) => void; defaultChecked?: boolean; disabled?: boolean
}) {
  return <label className="wp-checkbox">
    <input type="checkbox" name={name} checked={checked} defaultChecked={defaultChecked} disabled={disabled}
      onChange={event => onChange?.(event.currentTarget.checked)} />
    <span>{title}</span>
  </label>
}
