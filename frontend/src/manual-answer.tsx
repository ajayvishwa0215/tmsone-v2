import { useEffect, useRef, useState, type ReactNode } from 'react'
import { api } from './api'
import { appText } from './app-locale'
import type { Locale } from './transport-model'

export function isManualQuestion(text: string) {
  const q = text.normalize('NFKD').replace(/[\p{M}ـ]/gu, '').toLowerCase().replace(/\s+/g, ' ').trim()
  if (/^(where|ou est|اين|comment va).*\b(?:ord|trp)[- ]?\d/.test(q)) return false
  return /\b(?:how (?:to|do|does|can|should|would|could)|where (?:can|do|should)|show me how|guide me|help me|instructions|steps (?:for|to)|what are the steps|comment|etapes|ou puis|mode d.emploi|aidez.moi|explain how)\b|كيف|خطوات|طريقة|اين (?:يمكن|اجد)|ساعدني/.test(q)
}

type Guide = { chapter: string; title: string; heading: string; steps: string[] }

export function ManualAnswer({ base, locale, text, renderReadAloud, onAnswer }: {
  base: string; locale: Locale; text: string
  renderReadAloud?: (answer: string) => ReactNode
  onAnswer: (answer: string) => void
}) {
  const [result, setResult] = useState<Guide | null | 'error'>()
  const speak = useRef(onAnswer)
  useEffect(() => { speak.current = onAnswer })
  useEffect(() => {
    const controller = new AbortController()
    const timer = setTimeout(async () => {
      try {
        const answer = await api<Guide | null>('/api/v1/manual/' + locale + '/guidance', {
          method: 'POST', body: JSON.stringify({ question: text, workspace: base }),
          cache: 'no-store', signal: controller.signal,
        })
        if (controller.signal.aborted) return
        setResult(answer)
        if (answer) speak.current(answer.steps.join(' '))
      } catch {
        if (!controller.signal.aborted) setResult('error')
      }
    }, 0)
    return () => { clearTimeout(timer); controller.abort() }
  }, [base, locale, text])
  const manual = '/help/user-manual/' + (locale === 'en' ? '' : locale + '/') + 'index.html'
  if (result === undefined) return <p role="status">{appText(locale, 'Checking the manual…', 'جارٍ البحث في الدليل…', 'Recherche dans le manuel…')}</p>
  if (result === 'error') return <p role="alert">{appText(locale, 'The manual is unavailable. Please try again.', 'الدليل غير متاح. حاول مرة أخرى.', 'Le manuel est indisponible. Réessayez.')}</p>
  if (!result) return <section data-manual-missing>
    <p>{appText(locale, 'I couldn’t find instructions available to you. Try naming the screen and task.',
      'لم أجد خطوات متاحة لك. جرّب ذكر اسم الشاشة والمهمة.', 'Aucune instruction accessible trouvée. Précisez l’écran et la tâche.')}</p>
    <a href={manual + '?search=1'} target="_blank" rel="noopener noreferrer">{appText(locale, 'Search the manual', 'البحث في الدليل', 'Rechercher dans le manuel')}</a>
  </section>
  return <section className="manual-answer" data-manual-guide={result.chapter}>
    <strong>{result.title}</strong>
    {result.heading && <div>{result.heading}</div>}
    <ol>{result.steps.map((step, i) => <li key={i}>{step}</li>)}</ol>
    <a href={manual + '#' + result.chapter} target="_blank" rel="noopener noreferrer">
      {appText(locale, 'Open in user manual ↗', 'فتح في دليل المستخدم ↗', 'Ouvrir dans le manuel ↗')}
    </a>
    {renderReadAloud?.(result.steps.join(' '))}
  </section>
}
