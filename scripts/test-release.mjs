import fs from 'node:fs'
import assert from 'node:assert/strict'
import {render} from '../deployment/kubernetes/render.mjs'

const env = Object.fromEntries(fs.readFileSync(new URL('../tmsone.env.example',import.meta.url),'utf8')
  .split(/\r?\n/).filter(s=>s && !s.startsWith('#')).map(s=>s.split('=')))
const images=Object.fromEntries(['api','ui','voice','speech-output'].map(id=>[id,'registry.example.com/test/'+id+':1']))
const config=render(env,images)
const items=config.services.items
const group=kind=>items.filter(item=>item.kind===kind)
assert.equal(items.length,12)
for (const kind of ['Deployment','Service','ConfigMap']) assert.equal(group(kind).length,4)
for (const deployment of group('Deployment')) {
  const service=group('Service').find(s=>s.metadata.name===deployment.metadata.name)
  const container=deployment.spec.template.spec.containers[0]
  assert.equal(service.spec.type,'ClusterIP')
  assert.deepEqual(service.spec.selector,deployment.spec.template.metadata.labels)
  assert.equal(service.spec.ports[0].targetPort,container.ports[0].containerPort)
  assert.equal(container.readinessProbe.httpGet.port,container.ports[0].containerPort)
  assert(Object.values(images).includes(container.image))
  assert(group('ConfigMap').some(s=>s.metadata.name===container.envFrom[0].configMapRef.name))
}
const api=group('ConfigMap').find(m=>m.metadata.name==='tmsone-api').data
assert.equal(api.SPRING_PROFILES_ACTIVE,'production')
assert.equal(api.TMSONE_ASSISTANT_VOICE_URL,'http://tmsone-voice:8090')
assert.equal(api.TMSONE_ASSISTANT_SYNTHESIS_URL,'http://tmsone-speech-output:8091')
assert(!Object.keys(api).some(key=>/PASSWORD|TOKEN|SECRET/.test(key)))
assert.equal(config.migrate.spec.template.spec.containers[0].args[0],'--release-migrate')
assert.equal(config['first-admin'].spec.template.spec.containers[0].args[0],'--release-first-admin')
assert.throws(()=>render({...env,API_PORT:'90000'},images))
assert.throws(()=>render({...env,DB_SSLMODE:'disable'},images))
assert.throws(()=>render({...env,VOICE_SERVICE_URL:'http://user@example.com'},images))
console.log('PASS Kubernetes service wiring, probes, private endpoints, release jobs and invalid input checks')
