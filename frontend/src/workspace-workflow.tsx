import type { Locale } from './transport-model'
import { label } from './transport-model'
import './workspace-workflow.css'

const stages = [
  { screen: 'Orders', group: 'intake', label: ['Book order', 'حجز الطلب'],
    detail: ['Check the customer, pickup and delivery windows, cargo and rate, then book the order.',
      'راجع العميل ومواعيد الاستلام والتسليم والحمولة والسعر، ثم احجز الطلب.'] },
  { screen: 'Loads & Planning', group: 'transport', label: ['Plan load', 'تخطيط الحمولة'],
    detail: ['Group compatible orders as needed and check vehicle or carrier capacity.',
      'اجمع الطلبات المتوافقة عند الحاجة وتحقق من سعة المركبة أو الناقل.'] },
  { screen: 'Route Optimization', group: 'transport', label: ['Compare routes', 'مقارنة المسارات'],
    detail: ['Compare distance, travel time, tolls and delivery windows when the route needs review.',
      'قارن المسافة ووقت الرحلة والرسوم ومواعيد التسليم عند مراجعة المسار.'] },
  { screen: 'Dispatch & Trips', group: 'transport', label: ['Dispatch trip', 'إرسال الرحلة'],
    detail: ['Confirm the stops, vehicle, driver or carrier, and clear any dispatch holds.',
      'أكّد المحطات والمركبة والسائق أو الناقل وعالج أي قيود تمنع الإرسال.'] },
  { screen: 'Tracking & POD', group: 'transport', label: ['Track & deliver', 'التتبع والتسليم'],
    detail: ['Update milestones and record proof of delivery for each order.',
      'حدّث مراحل الرحلة وسجّل إثبات التسليم لكل طلب.'] },
  { screen: 'Customer Billing', group: 'billing', label: ['Invoice customer', 'فوترة العميل'],
    detail: ['Review completed deliveries and their charges. Create an invoice or a proforma if needed.',
      'راجع عمليات التسليم المكتملة ورسومها. أنشئ فاتورة أو فاتورة مبدئية عند الحاجة.'] },
  { screen: 'Driver & Carrier Settlements', group: 'billing', label: ['Settle payouts', 'تسوية المستحقات'],
    detail: ['Review payable trips and prepare driver or carrier settlements for approval.',
      'راجع الرحلات المستحقة وجهّز تسويات السائقين أو الناقلين للاعتماد.'] },
  { screen: 'Job Costing & Allocation', group: 'billing', label: ['Review costs', 'مراجعة التكاليف'],
    detail: ['Reconcile trip and vehicle expenses, then check the effect of cost allocation on profitability.',
      'طابق مصروفات الرحلات والمركبات، ثم تحقّق من أثر توزيع التكلفة على الربحية.'] },
  { screen: 'Reports & Analytics', group: 'reporting', label: ['Run reports', 'تشغيل التقارير'],
    detail: ['Review service, fleet and financial performance for the selected branch.',
      'راجع أداء الخدمة والأسطول والنتائج المالية للفرع المحدد.'] },
] as const

export const workflowScreens = (group: typeof stages[number]['group']) =>
  stages.filter(stage => stage.group === group).map(stage => stage.screen)

export function WorkspaceWorkflow({ locale, active, canOpen, onNavigate }: {
  locale: Locale
  active: string
  canOpen: (screen: string) => boolean
  onNavigate: (screen: string) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const caption = l('Transport workflow', 'سير عمل النقل')
  const current = stages.find(step => step.screen === active && canOpen(step.screen))
  const showProjects = active === 'Command Center' || active === 'Orders'
  if (!current && active !== 'Command Center' && active !== 'Projects & Jobs') return null

  const canOpenProjects = canOpen('Projects & Jobs')
  const unavailable = l('Your role does not have access to this workspace.', 'دورك لا يتيح الوصول إلى مساحة العمل هذه.')

  const guidance = current?.detail ?? (active === 'Projects & Jobs'
    ? ['Set up the project and its jobs, then link each job to the relevant transport order.',
       'أنشئ المشروع ومهامه، ثم اربط كل مهمة بطلب النقل المرتبط بها.']
    : ['Start at the step you need. Your role determines which workspaces you can open.',
       'ابدأ من الخطوة المطلوبة. يحدد دورك مساحات العمل التي يمكنك فتحها.'])
  return <nav className="panel workspace-workflow" aria-label={caption}>
    <div className="workspace-workflow-heading">
      <h2>{caption}</h2>
      {showProjects && <button className="small-button" type="button" data-workflow-screen="Projects & Jobs"
        disabled={!canOpenProjects} title={canOpenProjects ? undefined : unavailable}
        onClick={canOpenProjects ? () => onNavigate('Projects & Jobs') : undefined}>
        {l('Projects & Jobs', 'المشاريع والمهام')}
      </button>}
    </div>
    <ol className="workspace-workflow-stages">
      {stages.map((step, index) => {
        const allowed = canOpen(step.screen)
        const label = <><span className="workspace-workflow-number" aria-hidden="true">
          {(index + 1).toLocaleString(locale)}
        </span>{l(step.label[0], step.label[1])}</>
        return <li key={step.screen}>
          {step === current
            ? <span className="workspace-workflow-stage" data-workflow-screen={step.screen} aria-current="step">{label}</span>
            : <button className="workspace-workflow-stage" type="button" data-workflow-screen={step.screen}
                disabled={!allowed} title={allowed ? undefined : unavailable}
                onClick={allowed ? () => onNavigate(step.screen) : undefined}>{label}</button>}
        </li>
      })}
    </ol>
    <p className="workspace-workflow-guidance">{l(guidance[0], guidance[1])}</p>
  </nav>
}
