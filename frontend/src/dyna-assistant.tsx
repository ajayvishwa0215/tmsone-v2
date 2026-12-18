import { useEffect, useState } from 'react'
import { appText } from './app-locale'
import { AskTmsOne } from './ask-tmsone'
import type { DynaChatActivity } from './ask-tmsone'
import { useVoiceAutoSearch } from './assistant-voice-preferences'
import { ControlDrilldown } from './control-tower-detail'
import type { ControlNavigate } from './control-tower-detail'
import type { DrillSelection } from './control-tower-model'
import { DynaCompanion } from './dyna-companion'
import { DynaVoiceSettings, useDynaVoice } from './dyna-voice'
import { useDynaWake } from './dyna-wake'
import { DynaWakeOrb } from './dyna-wake-orb'
import { EntryDrawer } from './entry-drawer'
import { label } from './transport-model'
import type { Locale } from './transport-model'
import { ShellGlyph } from './workspace-shell'
import './dyna-assistant.css'

export type DynaSurface = 'chat' | 'settings'

const greetingPreference = 'tmsone.dyna.greetedSignIn'
let greetedSignIn: string | undefined

function greetingSeen(signInKey: string) {
  if (greetedSignIn === signInKey) return true
  try { return localStorage.getItem(greetingPreference) === signInKey } catch { return false }
}

function DynaMark() {
  return <span className="dyna-mark" aria-hidden="true"><span /></span>
}

function DispatchBot() {
  return <span className="dyna-bot" aria-hidden="true">
    <span className="dyna-bot__headset"><span className="dyna-bot__face" /></span>
    <span className="dyna-bot__route" />
  </span>
}

export function DynaAssistant({ base, locale, permissionScope, signInKey, branchName, permissions, canDraft, canNavigate, onNavigate,
  openOrder, surface, onSurfaceChange, onWakeArmedChange }: {
  base: string; locale: Locale; permissionScope: string; signInKey?: string; branchName: string; permissions: string[]; canDraft: boolean
  canNavigate: (target: string) => boolean; onNavigate: ControlNavigate; openOrder?: (id: string) => void
  surface?: DynaSurface; onSurfaceChange: (surface?: DynaSurface) => void
  onWakeArmedChange: (armed: boolean) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const settingsLabel = appText(locale, 'Dyna settings', 'إعدادات داينا', 'Paramètres de Dyna')
  const [autoSearch, setAutoSearch] = useVoiceAutoSearch(permissionScope)
  const voice = useDynaVoice(base, permissionScope, locale)
  const [chatSettings, setChatSettings] = useState(false)
  const [trip, setTrip] = useState<DrillSelection>()
  const [wakeSignal, setWakeSignal] = useState(0)
  const [chatActivity, setChatActivity] = useState<DynaChatActivity>('idle')
  const companionKey = `tmsone.dyna-companion:${permissionScope}`
  const [showCompanion, setShowCompanion] = useState(() => {
    try { return localStorage.getItem(companionKey) !== 'hidden' } catch { return true }
  })
  const [dismissedGreeting, setDismissedGreeting] = useState(() => signInKey && greetingSeen(signInKey) ? signInKey : undefined)
  const greetingVisible = Boolean(signInKey && dismissedGreeting !== signInKey && !surface)
  const openSettings = surface === 'settings' || chatSettings
  const wake = useDynaWake({ base, locale, enabled: true, suspended: surface === 'chat' || !!trip || voice.preparing || voice.speaking, onWake: () => {
    if (document.querySelector('dialog[open]:not(.dyna-settings-drawer)')) return
    dismissGreeting()
    voice.stop()
    setChatActivity('starting')
    setWakeSignal(value => value + 1)
    onSurfaceChange('chat')
  } })
  const armed = wake.state === 'listening' || wake.state === 'starting'
  const phrase = appText(locale, 'Hey Dyna', 'يا داينا', 'Bonjour Dyna')

  useEffect(() => { onWakeArmedChange(armed) }, [armed, onWakeArmedChange])

  useEffect(() => {
    if (!greetingVisible || !signInKey) return
    greetedSignIn = signInKey
    try { localStorage.setItem(greetingPreference, signInKey) } catch { /* Keep the marker for this workspace visit. */ }
    const timer = window.setTimeout(() => setDismissedGreeting(signInKey), 9000)
    return () => window.clearTimeout(timer)
  }, [greetingVisible, signInKey])

  function dismissGreeting() {
    setDismissedGreeting(signInKey)
  }

  function changeCompanionVisibility(visible: boolean) {
    setShowCompanion(visible)
    if (!visible) dismissGreeting()
    try { localStorage.setItem(companionKey, visible ? 'shown' : 'hidden') } catch { /* This visit only. */ }
  }

  function closeChat() {
    voice.stop()
    setChatSettings(false)
    setTrip(undefined)
    setWakeSignal(0)
    setChatActivity('idle')
    onSurfaceChange(undefined)
  }

  function openChat() {
    dismissGreeting()
    wake.disable()
    setWakeSignal(0)
    onSurfaceChange('chat')
  }

  function navigate(target: string) {
    if (!canNavigate(target)) return
    closeChat()
    onNavigate(target)
  }

  function tracking(id: string) {
    if (!openOrder) return
    closeChat()
    openOrder(id)
  }

  function showTrip(id: string) {
    voice.stop()
    setTrip({ type: 'trip', id })
  }

  const chatLabel = l('Ask Dyna', 'اسأل داينا')
  const wokeByVoice = wakeSignal > 0
  const wakeOrbState = voice.speaking ? 'speaking' : voice.preparing ? 'checking' : chatActivity === 'idle' ? 'ready' : chatActivity
  const activityLabel = chatActivity === 'listening' ? l('Listening', 'جارٍ الاستماع')
    : chatActivity === 'transcribing' ? l('Transcribing', 'جارٍ تحويل الكلام إلى نص')
    : chatActivity === 'checking' ? l('Checking branch records', 'جارٍ التحقق من سجلات الفرع') : undefined
  const launcherLabel = armed ? l('Ask Dyna (wake phrase listening)', 'اسأل داينا (جارٍ الاستماع لعبارة التنشيط)') : chatLabel
  const dismissLabel = appText(locale, 'Dismiss greeting', 'إخفاء رسالة الترحيب', 'Fermer le message de bienvenue')
  const welcome = greetingVisible && <div className="dyna-companion__note" data-dyna-greeting>
    <span role="status">{appText(locale, 'Welcome back! Need a trip update? Ask me.',
      'مرحبًا بعودتك! هل تحتاج إلى تحديث عن رحلة؟ اسألني.',
      'Heureux de vous revoir ! Besoin d’un suivi de trajet ? Demandez-moi.')}</span>
    <button className="dyna-companion__minimise" type="button" aria-label={dismissLabel}
      title={dismissLabel} onClick={dismissGreeting}>−</button>
  </div>
  const wakeStatus = {
    off: l('Wake phrase is off.', 'ميزة عبارة التنشيط متوقفة.'),
    checking: l('Checking the local voice service…', 'جارٍ التحقق من خدمة الصوت المحلية…'),
    starting: l('Waiting for microphone access…', 'في انتظار إذن الميكروفون…'),
    listening: appText(locale, `Listening for “${phrase}”.`, `جارٍ الاستماع لعبارة «${phrase}».`, `En attente de « ${phrase} ».`),
    unsupported: wake.loopback ? l('This browser cannot access a microphone for wake listening.', 'لا يمكن لهذا المتصفح الوصول إلى الميكروفون للاستماع لعبارة التنشيط.')
      : l('Wake listening is available on the local installation.', 'يتوفر الاستماع لعبارة التنشيط في التثبيت المحلي.'),
    permission: l('Allow microphone access in your browser to try the wake phrase.', 'اسمح بالوصول إلى الميكروفون في متصفحك لعبارة التنشيط.'),
    unavailable: l('The local wake detector is unavailable. You can open Dyna from the header.', 'كاشف عبارة التنشيط المحلي غير متاح. يمكنك فتح داينا من الشريط العلوي.'),
  }[wake.state]
  return <>
    <div className="dyna-launcher-anchor">
      <button className="shell-tool dyna-launcher" type="button" data-dyna-launcher data-dyna-wake-armed={armed}
        aria-label={launcherLabel} title={launcherLabel} aria-haspopup="dialog" onClick={openChat}>
        <DynaMark /><span className="dyna-launcher__label">{chatLabel}</span>
      </button>
      {!showCompanion && welcome}
    </div>
    {showCompanion && !surface && <DynaCompanion preferenceKey={companionKey} locale={locale} label={launcherLabel}
      onOpen={openChat} onTuck={dismissGreeting} showNoteWhenTucked={greetingVisible}
      note={welcome || (armed && <span className="dyna-companion__note" role="status">
        {l('Listening for the wake phrase', 'جارٍ الاستماع لعبارة التنشيط')}
      </span>)}>
      <DispatchBot />
    </DynaCompanion>}
    {surface === 'chat' && <EntryDrawer title={chatLabel} description={branchName} onClose={closeChat} wide
      className="dyna-drawer" closeLabel={l('Close Dyna', 'إغلاق داينا')}>
      <AskTmsOne variant="drawer" base={base} version={0} locale={locale} preferenceScope={permissionScope}
        suspendVoice={openSettings || !!trip}
        wakeSignal={wakeSignal}
        onActivity={setChatActivity}
        drawerNotice={wokeByVoice && <DynaWakeOrb locale={locale} state={wakeOrbState} />}
        drawerTools={<>
          {showCompanion && !wokeByVoice && <div className="dyna-chat-status" data-dyna-companion-state={chatActivity}>
            <DispatchBot />{activityLabel && <span>{activityLabel}</span>}
          </div>}
          {(voice.preparing || voice.speaking) && <button type="button" className="small-button" onClick={voice.stop}>
            {voice.preparing ? l('Cancel spoken reply', 'إلغاء الرد الصوتي') : l('Stop speaking', 'إيقاف القراءة')}
          </button>}
          {voice.playbackError && !openSettings && <span className="tr-error" role="alert">
            {l('The reply could not play. Select Read aloud to try again.', 'تعذّر تشغيل الرد. اختر القراءة بصوت عالٍ للمحاولة مرة أخرى.')}
          </span>}
        </>}
        drawerSettings={<button type="button" className="small-button dyna-chat__settings" data-dyna-settings
          aria-label={settingsLabel} title={settingsLabel} aria-haspopup="dialog" onClick={() => {
            voice.stop()
            setChatSettings(true)
          }}><ShellGlyph name="settings" /></button>}
        canBill={permissions.includes('finance.view')} canDraft={canDraft} topics={[]}
        openOrder={openOrder ? tracking : undefined} openTrip={showTrip}
        openBilling={canNavigate('Customer Billing') ? () => navigate('Customer Billing') : undefined}
        openOrders={canNavigate('Orders') ? () => navigate('Orders') : undefined}
        navigateAction={(target, id) => {
          if (target === 'orders' && id) tracking(id)
          else if (target === 'Route Optimization' && id) showTrip(id)
          else navigate(target)
        }} onSpokenAnswer={text => {
          if (!openSettings && !trip && !document.hidden && voice.mode === 'VOICE_QUESTIONS') voice.speak(text)
        }} beforeVoiceInput={() => {
          voice.stop()
          if (voice.mode === 'VOICE_QUESTIONS') voice.preparePlayback()
        }} renderReadAloud={text => voice.canSpeak &&
          <button type="button" className="small-button" onClick={() => voice.speak(text)}>{l('Read aloud', 'قراءة بصوت عالٍ')}</button>} />
    </EntryDrawer>}
    {trip && <ControlDrilldown selection={trip} base={base} locale={locale} permissions={permissions}
      onNavigate={navigate} onDrill={setTrip} onClose={() => setTrip(undefined)} />}
    {openSettings && <EntryDrawer title={settingsLabel} className="dyna-settings-drawer"
      closeLabel={appText(locale, 'Close Dyna settings', 'إغلاق إعدادات داينا', 'Fermer les paramètres de Dyna')} onClose={() => {
        voice.stop()
        if (chatSettings) setChatSettings(false)
        else onSurfaceChange(undefined)
      }}>
      <label className="dyna-settings__option dyna-settings__auto-search">
        <input type="checkbox" data-voice-auto-search checked={autoSearch} onChange={event => setAutoSearch(event.target.checked)} />
        <span>{appText(locale, 'Search automatically when I stop speaking', 'ابحث تلقائيًا عند توقفي عن الكلام',
          'Lancer la recherche dès que je cesse de parler')}</span>
      </label>
      <DynaVoiceSettings voice={voice} locale={locale} />
      <label className="dyna-settings__option dyna-settings__companion">
        <input type="checkbox" checked={showCompanion} onChange={event => changeCompanionVisibility(event.target.checked)} />
        {l('Show the Dyna companion', 'إظهار مساعد داينا المصغّر')}
      </label>
      <fieldset className="dyna-wake">
        <legend>{l('Wake phrase', 'عبارة التنشيط')}</legend>
        <p>{appText(locale, `Say “${phrase}”, then wait for the listening indicator before asking. Short speech clips are checked on this computer. Listening stops after one wake or when this tab is hidden.`,
          `قل «${phrase}» ثم انتظر ظهور مؤشر الاستماع قبل طرح السؤال. يتم فحص مقاطع الكلام القصيرة على هذا الكمبيوتر. يتوقف الاستماع بعد تنشيط واحد أو عند إخفاء علامة التبويب.`,
          `Dites « ${phrase} », puis attendez le signal d’écoute avant de poser votre question. Le service local analyse de courts extraits audio. L’écoute s’arrête après une activation ou si vous quittez cet onglet.`)}</p>
        <p role="status" className="dyna-wake__status" data-dyna-wake-state={wake.state}>{wakeStatus}</p>
        {chatSettings && <p>{l('To arm the wake phrase, close the chat and open Dyna settings from your account menu.',
          'لتفعيل عبارة التنشيط، أغلق المحادثة وافتح إعدادات داينا من قائمة الحساب.')}</p>}
        <div className="dyna-wake__controls">
          {armed ? <button type="button" className="small-button" data-dyna-wake-stop onClick={wake.disable}>
            {l('Stop wake listening', 'إيقاف الاستماع لعبارة التنشيط')}</button>
            : wake.canEnable && <button type="button" className="secondary" data-dyna-wake-start onClick={() => {
              if (voice.mode === 'VOICE_QUESTIONS') voice.preparePlayback()
              wake.enable()
            }}>
              {l('Enable wake phrase', 'تفعيل عبارة التنشيط')}</button>}
        </div>
      </fieldset>
    </EntryDrawer>}
  </>
}
