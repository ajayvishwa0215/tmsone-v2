import { regionalDate } from './regional'
import { useState } from 'react'
import type { ReactNode } from 'react'
import type { Locale } from './transport-model'
import { formatLocale, label } from './transport-model'
import './prototype-workspace.css'

type Copy = [en: string, ar: string]
type Header = { context: Copy; description: Copy; title?: Copy }
const transport: Copy=['Transport management','إدارة النقل']
const fleet: Copy=['Fleet management','إدارة الأسطول']
const fleetCare: Copy=['Fleet lifecycle management','إدارة دورة حياة الأسطول']
const commercial: Copy=['Transport commercials','العمليات التجارية للنقل']
const ecosystem: Copy=['Digital ecosystem','المنظومة الرقمية']
const connected: Copy=['Connected operations','العمليات المتصلة']
const administration: Copy=['Identity & access management','إدارة الهوية والوصول']

const prototypeHeaders: Record<string, Header> = {
  'Command Center': { title:['Executive Dashboard','لوحة القيادة التنفيذية'], context:['Command Center','مركز القيادة'],
    description:['Branch performance across transport and fleet operations.','أداء الفرع في عمليات النقل والأسطول.'] },
  'Role Dashboard': { context:['tmsOne.ai Control Tower','برج مراقبة tmsOne.ai'],
    description:['Choose a role to focus on its KPIs, exceptions and actions.','اختر دوراً لعرض المؤشرات والاستثناءات والإجراءات ذات الصلة.'] },
  'Live Operations': { context:['Live Control Tower','برج المراقبة المباشرة'],
    description:['Monitor trucks, trip milestones and operational exceptions.','راقب الشاحنات ومحطات الرحلات والاستثناءات التشغيلية.'] },
  'AI & Forecasting': { context:['tmsOne.ai intelligence','ذكاء tmsOne.ai'], title:['AI & Optimization','الذكاء الاصطناعي والتحسين'],
    description:['Decision support for dispatch, maintenance, fuel and service.','دعم قرارات الإرسال والصيانة والوقود والخدمة.'] },
  'Projects & Jobs': { context:transport, description:['Set up transport projects, assign jobs and review charges before billing.','أنشئ مشاريع النقل وعيّن المهام وراجع الرسوم قبل الفوترة.'] },
  'Orders': { title:['Transport Orders','طلبات النقل'], context:transport, description:['Book customer orders and review them before planning.','احجز طلبات العملاء وراجعها قبل التخطيط.'] },
  'Loads & Planning': { title:['Load Planning & Load Builder','تخطيط الحمولات وبناؤها'], context:['Plan & consolidate','التخطيط والتجميع'],
    description:['Consolidate customer orders into executable loads and assign available capacity.','اجمع طلبات العملاء في حمولات قابلة للتنفيذ وخصص السعة المتاحة.'] },
  'Route Optimization': { context:['Route & network optimization','تحسين المسارات والشبكة'],
    description:['Compare routes using distance, time, tolls and delivery windows.','قارن المسارات بحسب المسافة والوقت والرسوم ومواعيد التسليم.'] },
  'Dispatch & Trips': { context:['Trip operations','عمليات الرحلات'], description:['Plan, assign, execute and close trips with a detailed multi-leg trip sheet.','خطّط الرحلات وكلفها ونفذها وأغلقها باستخدام ورقة رحلات متعددة المراحل.'] },
  'Tracking & POD': { title:['Order Tracking','تتبع الطلبات'], context:['Shipment visibility','رؤية الشحنات'],
    description:['Track shipment milestones, exceptions, and proof of delivery.','تتبّع محطات الشحنات والاستثناءات وإثبات التسليم.'] },
  'Vehicles & Availability': { title:['Fleet Lifecycle & Availability','دورة حياة الأسطول والتوافر'], context:fleet,
    description:['Review ownership, availability, utilization and vehicle readiness.','راجع الملكية والتوافر والاستخدام وجاهزية المركبات.'] },
  'Drivers': { title:['Driver Management','إدارة السائقين'], context:fleet, description:['Manage driver credentials, duty status and assignments.','أدر اعتمادات السائقين وحالة الدوام والتكليفات.'] },
  'Compliance & Safety': { context:connected,
    description:['Driver credentials, vehicle permits, inspections, duty status and safety events.','اعتمادات السائقين وتصاريح المركبات والفحوصات وحالة الدوام وحوادث السلامة.'] },
  'Lifecycle Costs': { context:fleetCare, description:['Review ownership and operating costs over each vehicle’s life.','راجع تكاليف الملكية والتشغيل طوال عمر المركبة.'] },
  'Workshop & Maintenance': { context:fleetCare, description:['Control job cards, work orders, preventive schedules, breakdowns and downtime.','أدر بطاقات العمل وأوامر العمل والصيانة الوقائية والأعطال والتوقفات.'] },
  'Spare Parts': { title:['Spare Parts & Stores','قطع الغيار والمخازن'], context:fleetCare, description:['Manage inventory, job card issues and returns, and supplier replenishment.','أدر المخزون وصرف القطع وإرجاعها وإعادة التوريد.'] },
  'Tyres': { title:['Tyre Management','إدارة الإطارات'], context:fleetCare, description:['Track tyre history, wheel positions, inspections, rotation and retreading.','تتبّع تاريخ الإطارات ومواضعها وفحوصاتها وتدويرها وتجديدها.'] },
  'Fuel': { title:['Fuel Control & Efficiency','مراقبة الوقود والكفاءة'], context:fleetCare, description:['Reconcile fuel transactions with mileage, consumption and variance.','طابق معاملات الوقود مع المسافة والاستهلاك والانحرافات.'] },
  'Rates & Contracts': { context:commercial, description:['Manage customer contracts, lane pricing, fuel surcharges and other charges.','أدر عقود العملاء وأسعار المسارات ورسوم الوقود والرسوم الأخرى.'] },
  'Customer Billing': { context:commercial, description:['Review charges, delivery proof, invoices and credits.','راجع الرسوم وإثبات التسليم والفواتير والإشعارات الدائنة.'] },
  'Driver & Carrier Settlements': { context:commercial, description:['Prepare, approve and track payouts for drivers and carriers.','جهز دفعات السائقين والناقلين واعتمدها وتتبعها.'] },
  'Job Costing & Allocation': { context:commercial, description:['Review actual and estimated costs and configure how they flow to trip and truck profitability.','راجع التكاليف الفعلية والتقديرية واضبط توزيعها على ربحية الرحلات والشاحنات.'] },
  'Profitability': { context:commercial, description:['Review profitability by shipment, trip, vehicle, customer, route and contract.','راجع الربحية حسب الشحنة والرحلة والمركبة والعميل والمسار والعقد.'] },
  'Revenue Leakage': { context:commercial, description:['Investigate unbilled deliveries and missing or mismatched charges.','تحقق من عمليات التسليم غير المفوترة والرسوم الناقصة أو غير المطابقة.'] },
  'Customer Portal': { context:ecosystem, description:['Submit transport requests, track shipments and review delivery proof.','قدّم طلبات النقل وتتبّع الشحنات وراجع إثبات التسليم.'] },
  'Carrier Network': { title:['Carrier Management','إدارة الناقلين'], context:ecosystem, description:['Manage carrier profiles, tenders, responses and awards.','أدر ملفات الناقلين والعطاءات والردود والترسيات.'] },
  'Driver Workspace': { context:ecosystem, description:['Review assignments, update trip milestones and submit delivery proof.','راجع التكليفات وحدّث محطات الرحلات وأرسل إثبات التسليم.'] },
  'Document Center': { context:['Document control','ضبط المستندات'], description:['Find operational documents, revisions and delivery evidence.','اعثر على المستندات التشغيلية ومراجعاتها وأدلة التسليم.'] },
  'Document Intake': { context:['Document control','ضبط المستندات'], description:['Read source documents, verify extracted fields and approve draft records.','اقرأ المستندات المصدر وتحقق من الحقول المستخرجة واعتمد سجلات المسودات.'] },
  'Document Designer': { context:['Document control','ضبط المستندات'], description:['Design print templates and preview them with transaction data.','صمّم قوالب الطباعة وعاينها باستخدام بيانات المعاملات.'] },
  'Partner Access': { context:ecosystem, description:['Manage branch access for customers, carriers and drivers.','أدر وصول العملاء والناقلين والسائقين إلى الفرع.'] },
  'Reports & Analytics': { context:['Business intelligence','ذكاء الأعمال'],
    description:['Run operational and management reports, save views and export results.','شغّل التقارير التشغيلية والإدارية واحفظ العروض وصدّر النتائج.'] },
  'Integration Center': { context:connected,
    description:['Manage connector settings for GPS, fuel cards, accounting, EDI, maps and driver apps.','أدر إعدادات الربط للتتبع وبطاقات الوقود والمحاسبة وتبادل البيانات والخرائط وتطبيق السائق.'] },
  'Master Data': { context:['Shared records','السجلات المشتركة'],
    description:['Manage the reusable records and defaults used in branch transactions.','أدر السجلات والقيم الافتراضية المستخدمة في معاملات الفرع.'] },
  'Accounting Mappings': { context:connected,
    description:['Validate how charges, expenses, and transaction references map to accounting systems.','تحقق من ربط الرسوم والمصروفات ومراجع المعاملات بالأنظمة المحاسبية.'] },
  'Setup & Configuration': { context:['Business rules','قواعد العمل'],
    description:['Configure company defaults, operating workflows and cost allocation for trip and truck profitability.','اضبط إعدادات الشركة وسير العمل وتوزيع التكلفة لربحية الرحلات والشاحنات.'] },
  'Tenants': { context:administration, description:['Create and switch between isolated customer workspaces.','أنشئ مساحات عمل العملاء المعزولة وانتقل بينها.'] },
  'Roles & Permissions': { context:administration,
    description:['Configure module access, grants and approval roles.','اضبط الوصول إلى الوحدات والمنح وأدوار الاعتماد.'] },
  'Tenant Users': { context:administration, description:['Manage user accounts, roles and recovery codes.','أدر حسابات المستخدمين والأدوار ورموز الاستعادة.'] },
  'Branches & Access': { context:administration, description:['Create branches and assign authorized locations to users.','أنشئ الفروع وعيّن المواقع المصرح بها للمستخدمين.'] },
  'Audit Trail': { context:administration, description:['Review recorded changes and actions in the selected workspace.','راجع التغييرات والإجراءات المسجلة في مساحة العمل المحددة.'] },
  'System Health': { context:['Settings & operations','الإعدادات والعمليات'],
    description:['Review service health, queues and background workers.','راجع صحة الخدمات وقوائم الانتظار والعمليات الخلفية.'] },
}

export function PrototypeHero({ screen,title,locale,children,pageClockZone }: {
  screen:string; title:string; locale:Locale; children?:ReactNode; pageClockZone?:string
}) {
  const header=prototypeHeaders[screen]
  const localize = (copy: Copy) => label(locale, ...copy)
  const [opened]=useState(()=>new Date())
  return <header className="hero prototype-hero prototype-reference-hero">
    <div>
      {header && <span className="eyebrow"><span aria-hidden="true">✦ </span>{localize(header.context)}</span>}
      <h1>{header?.title ? localize(header.title) : title}</h1>
      {header && <p>{localize(header.description)}</p>}
    </div>
    {children && <div className="prototype-hero-actions">
      {pageClockZone && <p className="ct-freshness">
        {label(locale, 'Page opened', 'وقت فتح الصفحة')}
        <time dateTime={opened.toISOString()}>{regionalDate(formatLocale(locale),{
          dateStyle:'medium',timeStyle:'short',timeZone:pageClockZone,
        }).format(opened)}</time>
      </p>}
      {children}
    </div>}
  </header>
}
