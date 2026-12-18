import { useEffect, useId, useState, type FormEvent } from 'react'
import { api } from './api'
import { applicationBrandingPath, type ApplicationBranding } from './application-branding'
import { body, label, type Locale } from './transport-model'
import { Block } from './transport-ui'

export function ApplicationCopyrightSettings({ locale, onBrandingChange }: {
  locale: Locale
  onBrandingChange?: (branding: ApplicationBranding, field: keyof ApplicationBranding) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const inputId = useId()
  const [saved, setSaved] = useState<string>()
  const [draft, setDraft] = useState('')
  const [loadingFailed, setLoadingFailed] = useState(false)
  const [attempt, setAttempt] = useState(0)
  const [saving, setSaving] = useState(false)
  const [feedback, setFeedback] = useState<'saved' | 'failed'>()

  useEffect(() => {
    const request = new AbortController()
    setLoadingFailed(false)
    void api<ApplicationBranding>(applicationBrandingPath, { signal: request.signal }).then(result => {
      if (request.signal.aborted) return
      setSaved(result.copyrightText)
      setDraft(result.copyrightText)
    }).catch(() => {
      if (!request.signal.aborted) setLoadingFailed(true)
    })
    return () => request.abort()
  }, [attempt])

  const text = draft.trim()
  const canSave = saved !== undefined && saved !== text && !saving

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!canSave) return
    setSaving(true)
    setFeedback(undefined)
    try {
      const result = await api<ApplicationBranding>(applicationBrandingPath, body('PUT', { copyrightText: text }))
      setSaved(result.copyrightText)
      setDraft(result.copyrightText)
      setFeedback('saved')
      onBrandingChange?.(result, 'copyrightText')
    } catch {
      setFeedback('failed')
    } finally {
      setSaving(false)
    }
  }

  return <Block title={l('Sign-in copyright', 'حقوق النشر في صفحة تسجيل الدخول')}
    text={l('Shown at the bottom of the sign-in page for all users. Leave the text blank to hide it.',
      'يظهر النص أسفل صفحة تسجيل الدخول لجميع المستخدمين. اتركه فارغاً لإخفائه.')}>
    {loadingFailed ? <div className="tr-actions">
      <p role="alert" className="tr-error">{l('Could not load the copyright setting.', 'تعذّر تحميل إعداد حقوق النشر.')}</p>
      <button className="secondary" type="button" onClick={() => setAttempt(value => value + 1)}>{l('Retry', 'إعادة المحاولة')}</button>
    </div> : saved === undefined ? <p role="status">{l('Loading copyright setting…', 'جارٍ تحميل إعداد حقوق النشر…')}</p>
      : <form className="settings-copyright" onSubmit={save} aria-busy={saving}>
        <label className="tr-field" htmlFor={inputId}>
          <span>{l('Copyright text', 'نص حقوق النشر')}</span>
          <input className="field" id={inputId} data-copyright-text value={draft} maxLength={160} dir="auto" disabled={saving}
            onChange={event => { setDraft(event.target.value); setFeedback(undefined) }} />
        </label>
        {feedback === 'saved' && <p className="tr-success" role="status">{l('Copyright setting saved.', 'تم حفظ إعداد حقوق النشر.')}</p>}
        {feedback === 'failed' && <p className="tr-error" role="alert">{l('Could not save the copyright setting. Try again.', 'تعذّر حفظ إعداد حقوق النشر. حاول مرة أخرى.')}</p>}
        <div className="tr-actions"><button type="submit" className="primary" disabled={!canSave}>
          {saving ? l('Saving…', 'جارٍ الحفظ…') : l('Save copyright', 'حفظ حقوق النشر')}</button></div>
      </form>}
  </Block>
}
