// Read the file as data. No environment file is ever evaluated by a shell.
import fs from 'node:fs'
import {fileURLToPath} from 'node:url'
import {spawnSync} from 'node:child_process'
import {render} from './kubernetes/render.mjs'
process.chdir(fileURLToPath(new URL('../', import.meta.url)))
const [command='render', config='tmsone.env.example'] = process.argv.slice(2)
if (!['render','build','push'].includes(command)) throw Error('Expected render, build or push and an optional settings path')
function settings(file) {
  const data = Object.create(null)
  for (const line of fs.readFileSync(file,'utf8').split(/\r?\n/)) {
    if (!line.trim() || line.trim().startsWith('#')) continue
    const pair = line.match(/^([A-Z][A-Z0-9_]*)=(.*)$/)
    if (!pair || Object.hasOwn(data,pair[1])) throw Error('Invalid or duplicate entry in '+file)
    data[pair[1]] = pair[2].trim()
  }
  return data
}
const env = settings(config)
const keys = Object.keys(settings('tmsone.env.example')).sort()
if (JSON.stringify(keys) !== JSON.stringify(Object.keys(env).sort())) throw Error('Use the complete non-secret key set in tmsone.env.example')
const registry = process.env.TMSONE_REGISTRY || env.REGISTRY
const tag = process.env.TMSONE_RELEASE_TAG || env.RELEASE_TAG
if (!/^[a-z0-9][a-z0-9.-]*(?::[0-9]+)?(?:\/[a-z0-9]+(?:[._-][a-z0-9]+)*)*$/.test(registry) ||
    !/[.:]/.test(registry.split('/')[0]) || !/^[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}$/.test(tag) || tag === 'latest')
  throw Error('Set REGISTRY to a registry host and optional project, and RELEASE_TAG to a version')
const parts = {backend:'api',frontend:'ui',voice:'voice','speech-output':'speech-output'}
const images = Object.fromEntries(Object.values(parts).map(id=>[id,registry+'/tmsone-'+id+':'+tag]))
const folder = 'backend/src/main/resources/manual/videos/'
const chapters = ['en','ar','fr'].map(lang=>{
  const dir=folder+lang+'/'
  const index=JSON.parse(fs.readFileSync(dir+'index.json','utf8'))
  for (const item of index) {
    if (!/^[a-z0-9-]+$/.test(item.id) || !item.transcript.length || !(item.seconds>0)) throw Error('Invalid manual entry '+lang)
    const file=dir+item.id+'.mp4'
    const bytes=fs.readFileSync(file)
    if (bytes.length<1024 || bytes.toString('ascii',4,8)!=='ftyp') throw Error('Missing video or Git LFS pointer in '+file)
  }
  return [...new Set(index.map(item=>item.id))].sort().join(',')
})
if (new Set(chapters).size!==1 || chapters[0].split(',').length!==60) throw Error('Expected 60 matching manual chapters per language')
console.log('Verified 180 manual video files and chapter indexes.')
fs.mkdirSync('run',{recursive:true})
const refs=Object.values(images)
const lines=refs.join('\n')+'\n'
function docker(args, capture=false) {
  const result=spawnSync('docker',args,{encoding:'utf8',stdio:capture?['ignore','pipe','inherit']:'inherit'})
  if (result.error) throw result.error
  if (result.status!==0) throw Error('Docker '+args[0]+' failed')
  return result.stdout?.trim()
}
function imageIds() {
  return refs.map(ref=>ref+' '+docker(['image','inspect','--format','{{.Id}}',ref],true)).join('\n')+'\n'
}
if (command==='push') {
  if (registry.includes('example.com') || fs.readFileSync('run/image-ids.txt','utf8')!==imageIds())
    throw Error('Set an approved registry and build all images on this agent before publishing.')
  for (const ref of refs) docker(['push',ref])
} else {
  const manifests=render(env,images)
  if (command==='build') {
    fs.writeFileSync('run/image-ids.txt','')
    for (const [directory,id] of Object.entries(parts)) {
      console.log('Building '+images[id]+' from '+directory+'/Dockerfile')
      docker(['build','--progress=plain','-t',images[id],directory])
    }
    fs.writeFileSync('run/image-ids.txt',imageIds())
  }
  fs.writeFileSync('run/images.txt',lines)
  for (const [name,obj] of Object.entries(manifests))
    fs.writeFileSync('run/'+name+'.json',JSON.stringify(obj,null,2)+'\n')
  console.log('Wrote image list, service manifests and separate database jobs to run/. No cluster changes.')
}
