import assert from 'node:assert/strict'
import { understandAction as action, understandQuestion as query } from '../frontend/src/dyna-question.ts'

// Include transcriptions with punctuation, spaced references and number words.
for (const text of [
  'Quelles sont les expéditions en retard de plus de 30 minutes ?',
  'Combien d’expéditions ont plus de trente minutes de retard ?',
  'Afficher les expéditions en retard de plus de 30 minutes',
  'Show shipments more than 30 minutes late',
  'اعرض الشحنات المتأخرة أكثر من ٣٠ دقيقة',
]) assert.deepEqual(query(text), { kind: 'LATE' }, text)

assert.equal(query('Expéditions en retard de quarante-cinq minutes'), 'DELAY_THRESHOLD')
assert.equal(query('Expéditions en retard de deux heures'), 'DELAY_THRESHOLD')
assert.equal(query('Expéditions en retard de plus de 20 min'), 'DELAY_THRESHOLD')
assert.deepEqual(query('Où est la commande ORD 2422 ?'), { kind: 'TRACKING', reference: 'ORD-2422' })
assert.deepEqual(query('Où en est le trajet T R P 8 8 2 5 ?'), { kind: 'TRACKING', reference: 'TRP-8825' })
assert.deepEqual(query('Suivi de la référence AB-123 ?'), { kind: 'TRACKING', reference: 'AB-123' })
assert.deepEqual(query('Where is TRP-1234?'), { kind: 'TRACKING', reference: 'TRP-1234' })
assert.deepEqual(query('تتبع الطلب ORD-٢٤٢٢'), { kind: 'TRACKING', reference: 'ORD-2422' })
assert.equal(query('Suivre une commande ou un trajet'), 'REFERENCE_REQUIRED')
assert.equal(query('Pourquoi ?'), undefined)
assert.equal(query('Annule la commande ORD-1234'), undefined)

for (const text of [
  'Montrez les livraisons signées non facturées de la semaine dernière.',
  'Quelles livraisons signées restent à facturer pour la semaine passée ?',
  'Show signed PODs not yet invoiced from last week',
]) assert.deepEqual(query(text), { kind: 'UNBILLED', days: undefined, period: 'LAST_WEEK' }, text)
assert.equal(query('Livraisons à facturer cette semaine'), undefined)
assert.deepEqual(query('Livraisons à facturer aujourd’hui'), {kind: 'UNBILLED', days: 1, period: undefined})
assert.deepEqual(query('Quelles sont les cinq liaisons les plus demandées le mois dernier ?'),
  {kind: 'LANES', days: undefined, period: 'LAST_MONTH', limit: 5})
assert.deepEqual(query('Les dix liaisons les plus demandées au cours des trente derniers jours'),
  {kind: 'LANES', days: 30, period: undefined, limit: 10})
assert.deepEqual(query('Top 5 lanes last month'), {kind: 'LANES', days: undefined, period: 'LAST_MONTH', limit: 5})
assert.equal(query('Quelles sont les routes les plus chères ?'), undefined)

for (const [text, kind] of [
  ['Prépare une ébauche de commande.', 'ORDER_DRAFT'],
  ['Préparer un brouillon de commande', 'ORDER_DRAFT'],
  ['Regrouper les chargements', 'LOAD_CONSOLIDATION'],
  ['Afficher un aperçu de l’itinéraire', 'ROUTE_PREVIEW'],
  ['Rédiger un message de retard', 'DELAY_MESSAGE'],
  ['Draft a delay message', 'DELAY_MESSAGE'],
]) assert.equal(action(text)?.kind, kind, text)
console.log('PASS Dyna questions, time ranges, references and action recognition')
