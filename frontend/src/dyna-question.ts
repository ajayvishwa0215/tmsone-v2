import type { AssistantAction } from './ask-tmsone-actions'

export type Kind = 'TRACKING' | 'LATE' | 'UNBILLED' | 'LANES'
export type Selection = { kind: Kind; reference?: string; days?: number; limit?: number; period?: 'LAST_WEEK' | 'LAST_MONTH' }

function normalized(question: string) {
  return question.normalize('NFKC').replace(/[\u064b-\u065f\u0670]/g, '').replace(/[أإآ]/g, 'ا')
    .replace(/[٠-٩۰-۹]/g, digit => String(digit.charCodeAt(0) & 15)).replace(/[‐‑‒–—−]/g, '-').trim()
}

function transportReference(text: string) {
  const standard = text.match(/\b(T[\s.]*R[\s.]*P|O[\s.]*R[\s.]*D\s*R?|T\s*O)\.?\s*[- ]?\s*(\d+(?:-\d+|\s+\d+)*)\b/i)
  if (standard) return standard[1].replace(/[\s.]+/g, '').toUpperCase() + '-' + standard[2].replace(/\s+/g, '')
  const spokenTrip = text.match(/(?:تي\s*ار\s*بي|ت\s*ر\s*ب)\s*-?\s*(\d+(?:\s+\d)*)/)
  if (spokenTrip) return 'TRP-' + spokenTrip[1].replace(/\s+/g, '')
  const spokenOrder = text.match(/(?:او\s*ار\s*دي|اورد|ا\s*ر\s*د)\s*-?\s*(\d+(?:\s+\d+)*)/)
  if (spokenOrder) return 'ORD-' + spokenOrder[1].replace(/\s+/g, '')
  const quoted = text.match(/["“«]([A-Z0-9][A-Z0-9._ /-]{0,119})["”»]/i)
  if (quoted) return quoted[1]
  const reference = text.match(/(?:\b(?:r[eé]f(?:[eé]rence)?|po)(?=\b|\d)\s*[:#]?\s*|(?:مرجع|المرجع)\s*[:#]?\s*)([A-Z0-9][A-Z0-9._/-]{0,119})\b/i)
  if (reference) return reference[1]
  return /^[a-z0-9][a-z0-9._/-]{1,119}$/i.test(text) && /\d/.test(text) ? text : undefined
}

function frenchWords(text: string) {
  // Match both digits and number words returned by the speech recognizer.
  const numbers: Record<string, string> = {
    deux: '2', trois: '3', quatre: '4', cinq: '5', six: '6', sept: '7', huit: '8', neuf: '9',
    dix: '10', onze: '11', douze: '12', treize: '13', quatorze: '14', quinze: '15', seize: '16',
    'dix-sept': '17', 'dix-huit': '18', 'dix-neuf': '19', vingt: '20', 'vingt-cinq': '25',
    trente: '30', quarante: '40', cinquante: '50', soixante: '60',
    'quarante-cinq': '45', 'quatre-vingt-dix': '90',
  }
  return text.toLowerCase().normalize('NFD').replace(/\p{M}/gu, '').replace(/’/g, "'")
    .replace(/\b[a-z]+(?:-[a-z]+)*\b/g, word => Object.hasOwn(numbers, word) ? numbers[word] : word)
}

export function understandAction(question: string): AssistantAction | undefined {
  const text = normalized(question).toLowerCase()
  const fr = frenchWords(text)
  if (/\b(?:brouillon|ebauche|redige[rz]?|prepare[rz]?)\b.*\b(?:message|avis|notification)\b.*\bretard\b/.test(fr)) {
    return { kind: 'DELAY_MESSAGE', reference: transportReference(text) }
  }
  if (/\b(?:apercu|previsualise[rz]?)\b.*\b(?:itineraire|trajet)\b/.test(fr)) {
    return { kind: 'ROUTE_PREVIEW', reference: transportReference(text) }
  }
  if (/\b(?:regroupe[rz]?|consolide[rz]?)\b.*\b(?:chargements|commandes|expeditions)\b/.test(fr)) return { kind: 'LOAD_CONSOLIDATION' }
  if (/\b(?:brouillon|ebauche)\b.*\bcommande\b/.test(fr)) return { kind: 'ORDER_DRAFT' }
  if (/\bdraft\b.*\b(?:delay(?:ed)?|late)\b.*\b(?:message|notice|update)\b|\b(?:delay|late) (?:message|notification) draft\b|مسود[ةه]\s+(?:رس.ل[ةه]|اشعار)\s+(?:ال)?(?:تاخير|تاخر)/.test(text)) {
    return { kind: 'DELAY_MESSAGE', reference: transportReference(text) }
  }
  if (/\b(?:route|linehaul) preview\b|\bpreview\b.*\b(?:route|linehaul)\b|معاين[ةه].{0,24}(?:مسار|خط السير)/.test(text)) {
    return { kind: 'ROUTE_PREVIEW', reference: transportReference(text) }
  }
  if (/\b(?:load consolidation|consolidate (?:the )?(?:loads?|orders?|shipments?)|combine (?:the )?(?:loads?|orders?|shipments?))\b|(?:تجميع|دمج|توحيد)\s+(?:ال)?(?:حمولات|شحنات|طلبات)/.test(text)) {
    return { kind: 'LOAD_CONSOLIDATION' }
  }
  if (/\b(?:order draft|draft (?:a |an |new |transport )*order)\b|مسود[ةه]\s+(?:طلب|الطلب)/.test(text)) {
    return { kind: 'ORDER_DRAFT' }
  }
}

export function understandQuestion(question: string): Selection | 'REFERENCE_REQUIRED' | 'DELAY_THRESHOLD' | undefined {
  const text = normalized(question)
  const lower = text.toLowerCase()
  const fr = frenchWords(text)
  const lastMonth = /\bmois (?:dernier|passe|precedent)\b/.test(fr) || /\b(?:last|previous)\s+month\b|الشهر\s+(?:الماضي|السابق)/.test(lower)
  const lastWeek = /\bsemaine (?:derniere|passee|precedente)\b/.test(fr) || /\b(?:last|previous)\s+week\b|الاسبوع\s+(?:الماضي|السابق)/.test(lower)
  const period = lastMonth ? 'LAST_MONTH' : lastWeek ? 'LAST_WEEK' : undefined
  const days = Number(lower.match(/(?:\b(?:last|past)\s+|اخر\s+)(\d+)\s*(?:days?\b|يوما?|ايام)/)?.[1]
    ?? fr.match(/\b(\d+)\s+(?:derniers\s+)?jours?\b/)?.[1]) || (/\baujourd'hui\b/.test(fr) ? 1 : undefined)
  if (/\b(?:annule|cree|envoie|supprime|approuve|affecte|valide|modifie)(?:r|z)?\b/.test(fr)) return
  // Never substitute the server's rolling window for a different calendar period.
  if (/\b(?:cette semaine|ce mois|cette annee|hier|demain|semaine en cours|mois en cours)\b/.test(fr)) return
  if (/\b(?:liaisons?|axes?|itineraires?|trajets?|lignes?|routes?)\b/.test(fr) &&
      /\b(?:top|plus|classement|volume|nombre|principales?)\b/.test(fr)) {
    if (/\b(?:revenus?|chiffre|marges?|couts?|distance|benefices?|retards?|cheres?|longues?|rapides?)\b/.test(fr)) return
    const limit = Number(fr.match(/\b(?:top\s+(\d+)|(\d+)\s+(?:premier\w* |principal\w* )?(?:liaisons?|axes?|itineraires?|trajets?|lignes?|routes?))\b/)?.slice(1).find(Boolean)) || 10
    return { kind: 'LANES', days, period, limit }
  }
  if (/\b(?:(?:non|pas|jamais) (?:encore )?facturees?|(?:restent? |sont )?a facturer|sans facture|en attente de facturation)\b/.test(fr)) {
    return { kind: 'UNBILLED', days, period }
  }
  if (/\b(?:retards?|retarde[es]*|en retard)\b/.test(fr) && !transportReference(text)) {
    const threshold = fr.match(/\b([\w-]+)\s*min(?:ute)?s?\b/)
    if ((threshold && threshold[1] !== '30') || /\b(?:une|\d+) heures?\b/.test(fr)) return 'DELAY_THRESHOLD'
    return { kind: 'LATE' }
  }
  if (/^(?:please\s+)?(?:create|dispatch|assign|send|delete|approve|issue|cancel)\b|^(?:انشئ|احذف|ارسل|اعتمد|الغ)\s/.test(lower)) return
  if (/\blanes?\b|مسار/.test(lower) && /\b(?:top|busiest|most|rank|volume|count)\b|اعلى|اكبر|افضل|اكثر|ترتيب/.test(lower)) {
    if (/\b(?:revenue|profit|cost|distance)\b|ربح|ايراد|تكلفة|مسافة/.test(lower)) return
    const limit = Number(lower.match(/(?:\btop|اعلى|اكبر|افضل)\s+(\d+)/)?.[1]) || 10
    return { kind: 'LANES', days, period, limit }
  }
  if (/\b(?:uninvoiced|unbilled|not (?:yet )?(?:been )?(?:invoiced|billed)|awaiting (?:an? )?(?:billing|invoicing|invoice)|pending invoicing)\b|بدون فاتورة|دون فاتورة|غير\s+(?:ال)?مفوتر|لم (?:تصدر|تفوتر|تفو?تر)|بانتظار (?:اصدار الفاتورة|الفوترة)/.test(lower)) {
    return { kind: 'UNBILLED', days, period }
  }
  if (/\b(?:late|delays?|delayed|overdue)\b|تاخير|تاخر|متاخر/.test(lower) && !transportReference(text)) {
    const threshold = lower.match(/(\d+)\s*(?:min(?:utes?)?\b|دقيق[ةه])/)
    return threshold && Number(threshold[1]) !== 30 ? 'DELAY_THRESHOLD' : { kind: 'LATE' }
  }
  const reference = transportReference(text)
  if (reference || /\b(?:ou (?:est|se trouve|en est)|suivi|suivre|statut|heure d'arrivee)\b/.test(fr) ||
      /\b(?:track|tracking|where|shipment status|order status|eta)\b|تتبع|اين|موقع الشحنة|حالة (?:الشحنة|الطلب|الرحلة)|وقت الوصول/.test(lower)) {
    return reference ? { kind: 'TRACKING', reference } : 'REFERENCE_REQUIRED'
  }
}
