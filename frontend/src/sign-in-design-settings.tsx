import { useId, useState } from 'react'
import { defaultSignInDesign, readSignInDesign, saveSignInDesign, signInDesignChoices, signInDesigns } from './sign-in-design'
import type { SignInDesign } from './sign-in-design'
import { label } from './transport-model'
import type { Locale } from './transport-model'
import { Block } from './transport-ui'

export function SignInDesignSettings({ locale }: { locale: Locale }) {
  const [selected, setSelected] = useState(readSignInDesign)
  const [result, setResult] = useState<'saved' | 'failed'>()
  const group = useId()
  const l = (en: string, ar: string) => label(locale, en, ar)
  const title = l('Sign-in design', 'تصميم تسجيل الدخول')

  function choose(design: SignInDesign) {
    try {
      saveSignInDesign(design)
      setSelected(design)
      setResult('saved')
    } catch {
      setResult('failed')
    }
  }

  return <Block title={title} text={l('Choose the screen shown when you sign in on this browser.', 'اختر شاشة تسجيل الدخول التي تظهر في هذا المتصفح.')}
    className="settings-sign-in">
    <div className="settings-sign-in__choices" role="radiogroup" aria-label={title}>
      {signInDesignChoices.map(design => <label key={design} className="settings-sign-in__choice">
        <img src={`/sign-in/${design}.jpg`} alt="" loading="lazy" width="320" height="180" />
        <span className="settings-sign-in__label">
          <input type="radio" name={group} value={design} checked={selected === design}
            aria-label={signInDesigns[design].name[locale]} onChange={() => choose(design)} />
          <strong>{signInDesigns[design].name[locale]}</strong>
          {design === defaultSignInDesign && <small>{l('Default', 'الافتراضي')}</small>}
        </span>
        <span className="settings-sign-in__tagline">{signInDesigns[design].tagline[locale].join(' ')}</span>
      </label>)}
    </div>
    {result === 'saved' && <p className="tr-success" role="status">{l('Sign-in design saved for this browser.', 'تم حفظ تصميم تسجيل الدخول لهذا المتصفح.')}</p>}
    {result === 'failed' && <p className="tr-error" role="alert">{l('This browser could not save your selection.', 'تعذّر حفظ اختيارك في هذا المتصفح.')}</p>}
  </Block>
}
