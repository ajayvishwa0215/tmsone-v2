import assert from 'node:assert/strict'
import { speechParts } from '../frontend/src/dyna-speech-parts.ts'

for (const line of ['Vérifiez l’agence. ', 'Check the order number. ', 'هل الموعد صحيح؟ ']) {
  const text = line.repeat(75).trim()
  const parts = speechParts(text)
  assert(parts.length > 1)
  assert(parts.every(part => part.length <= 500 && part.endsWith(line.trim())))
  assert.equal(parts.join(' '), text)
}
const identifier = 'a'.repeat(179) + '🚛'.repeat(500)
assert.equal(speechParts(identifier).join(''), identifier)
assert(speechParts(identifier).every(part => part.length <= 500 && !/[\uD800-\uDBFF]$/.test(part)))
assert.deepEqual(speechParts(''), [])
assert.deepEqual(speechParts('b'.repeat(500)), ['b'.repeat(500)])
console.log('Dyna speech requests preserve French, English and Arabic guides and long identifiers.')
