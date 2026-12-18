import { appText } from './app-locale'
import { optionalNumber, optionalText, type Locale } from './transport-model'
import { TextArea, TextField } from './transport-ui'

export type CustomerBillingValues = {
  billingAddress?: string | null
  trn?: string | null
  creditTermsDays?: number | null
}

export const taxRegistrationPattern = (countryCode?: string) => countryCode === 'AE'
  ? '[0-9]{15}' : '[A-Za-z0-9][A-Za-z0-9 \\-]{0,39}'

export function customerBillingValues(form: FormData): CustomerBillingValues {
  return {
    billingAddress: optionalText(form, 'billingAddress'),
    trn: optionalText(form, 'trn'),
    creditTermsDays: optionalNumber(form, 'creditTermsDays'),
  }
}

export function CustomerTaxRegistrationField({ locale, countryCode, defaultValue, disabled }: {
  locale: Locale; countryCode?: string; defaultValue?: string | null; disabled?: boolean
}) {
  const uae = countryCode === 'AE'
  return <TextField title={uae
    ? appText(locale, 'Tax registration number (15 digits)', 'رقم التسجيل الضريبي (١٥ رقمًا)', 'Numéro fiscal (15 chiffres)')
    : appText(locale, 'Tax registration number', 'رقم التسجيل الضريبي', 'Numéro d’immatriculation fiscale')}
    name="trn" inputMode={uae ? 'numeric' : undefined} dir="ltr" maxLength={uae ? 15 : 40}
    pattern={taxRegistrationPattern(countryCode)}
    defaultValue={defaultValue ?? ''} disabled={disabled} />
}

export function CustomerBillingFields({ locale, countryCode, record }: {
  locale: Locale; countryCode?: string; record?: CustomerBillingValues
}) {
  return <>
    <TextArea title={appText(locale, 'Billing address', 'عنوان الفوترة', 'Adresse de facturation')}
      name="billingAddress" maxLength={500} defaultValue={record?.billingAddress ?? ''} />
    <CustomerTaxRegistrationField locale={locale} countryCode={countryCode} defaultValue={record?.trn} />
    <TextField title={appText(locale, 'Payment terms in days', 'شروط الدفع بالأيام', 'Délai de paiement en jours')}
      name="creditTermsDays" type="number" min={0} max={365} step={1} defaultValue={record?.creditTermsDays ?? ''} />
  </>
}
