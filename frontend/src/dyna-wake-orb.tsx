import { label, type Locale } from './transport-model'
import './dyna-wake-orb.css'

export type DynaWakeOrbState = 'starting' | 'listening' | 'transcribing' | 'checking' | 'speaking' | 'ready'

const stateLabels: Record<DynaWakeOrbState, [english: string, arabic: string]> = {
  starting: ['Getting ready', 'جارٍ الاستعداد'],
  listening: ['Listening', 'جارٍ الاستماع'],
  transcribing: ['Transcribing your voice', 'جارٍ تحويل كلامك إلى نص'],
  checking: ['Working on your question', 'جارٍ معالجة سؤالك'],
  speaking: ['Dyna is speaking', 'داينا تتحدث'],
  ready: ['Ready for your next question', 'جاهزة لسؤالك التالي'],
}

export function DynaWakeOrb({ locale, state }: { locale: Locale; state: DynaWakeOrbState }) {
  return <div className="dyna-wake-orb" data-dyna-wake-orb={state}>
    <div className="dyna-wake-orb__disc" aria-hidden="true">
      <span className="dyna-wake-orb__route" />
      <span className="dyna-wake-orb__signal"><i /><i /><i /><i /><i /></span>
    </div>
    <p className="dyna-wake-orb__status" role="status" aria-atomic="true">{label(locale, ...stateLabels[state])}</p>
  </div>
}
