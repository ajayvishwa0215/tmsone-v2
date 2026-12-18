import {createHash} from 'node:crypto'

export function render(e,images) {
  function check(key,pattern=/^.+$/) {
    if (!Object.hasOwn(e,key) || !pattern.test(e[key])) throw Error('Invalid '+key)
    return e[key]
  }
  function port(key,min=1) {
    const number=Number(check(key,/^[1-9][0-9]{0,4}$/))
    if (number<min || number>65535) throw Error('Invalid '+key)
    return number
  }
  const namePattern=/^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/
  const host=/^[a-zA-Z0-9][a-zA-Z0-9.-]*$/
  const bool=/^(true|false)$/
  const level=/^(TRACE|DEBUG|INFO|WARN|ERROR|OFF)$/
  const count=/^[1-9][0-9]{0,2}$/
  const namespace=check('NAMESPACE',namePattern)
  const meta=name=>({name,namespace,labels:{'app.kubernetes.io/part-of':'tmsone'}})
  const pod={automountServiceAccountToken:false,enableServiceLinks:false}
  if (e.PULL_SECRET) pod.imagePullSecrets=[{name:check('PULL_SECRET',namePattern)}]
  const security={allowPrivilegeEscalation:false,runAsNonRoot:true,runAsUser:10001,capabilities:{drop:['ALL']},seccompProfile:{type:'RuntimeDefault'}}
  const apiPort=port('API_PORT',1024),uiPort=port('FRONTEND_PORT',1024)
  const db='jdbc:postgresql://'+check('DB_HOST',host)+':'+port('DB_PORT')+'/'+check('DB_NAME',/^[A-Za-z0-9_]+$/)+'?sslmode='+check('DB_SSLMODE',/^(verify-full|verify-ca|require)$/)
  const apiSecret=check('API_SECRET',namePattern)
  const data={
    api:{
      SPRING_PROFILES_ACTIVE:'production',SERVER_PORT:String(apiPort),SPRING_SESSION_TIMEOUT:check('SESSION_TIMEOUT',/^[1-9]\d*[smhd]$/),
      SPRING_DATASOURCE_URL:db, SPRING_DATASOURCE_USERNAME:'tmsone_app',
      SPRING_DATA_REDIS_HOST:check('REDIS_HOST',host),SPRING_DATA_REDIS_PORT:String(port('REDIS_PORT')),
      SPRING_DATA_REDIS_USERNAME:check('REDIS_USER'),SPRING_DATA_REDIS_SSL_ENABLED:check('REDIS_TLS',bool),
      SPRING_RABBITMQ_HOST:check('RABBITMQ_HOST',host),SPRING_RABBITMQ_PORT:String(port('RABBITMQ_PORT')),
      SPRING_RABBITMQ_USERNAME:check('RABBITMQ_USER'),SPRING_RABBITMQ_VIRTUAL_HOST:check('RABBITMQ_VHOST'),
      SPRING_RABBITMQ_SSL_ENABLED:check('RABBITMQ_TLS',bool),
      TMSONE_UPLOADS_SCAN_HOST:check('SCAN_HOST',host),TMSONE_UPLOADS_SCAN_PORT:String(port('SCAN_PORT')),
      LOGGING_LEVEL_ROOT:check('LOG_LEVEL',level),LOGGING_LEVEL_COM_TMSONE:check('APP_LOG_LEVEL',level),
      TMSONE_ASSISTANT_VOICE_URL:check('VOICE_SERVICE_URL',/^http:\/\/[a-z0-9.-]+(:[0-9]+)?\/?$/i),
      TMSONE_ASSISTANT_SYNTHESIS_URL:check('SPEECH_SERVICE_URL',/^http:\/\/[a-z0-9.-]+(:[0-9]+)?\/?$/i),
      TMSONE_PDF_FONT_DIRECTORY:check('TMSONE_PDF_FONT_DIRECTORY',/^\/[a-z0-9_./-]+$/i),
      TMSONE_SSO_ENABLED:check('TMSONE_SSO_ENABLED',bool),
      TMSONE_ERP_SIMULATOR_ENABLED:'false'
    },
    ui:{FRONTEND_PORT:String(uiPort),API_PORT:String(apiPort),NGINX_LOG_LEVEL:check('NGINX_LOG_LEVEL',/^(debug|info|notice|warn|error|crit|alert|emerg)$/)},
    voice:{TMSONE_VOICE_THREADS:check('TMSONE_VOICE_THREADS',count)},
    'speech-output':{CATT_THREADS:check('CATT_THREADS',count)}
  }
  for (const key of ['VALHALLA_URL','PHOTON_URL']) if (e[key]) data.api['TMSONE_MAPS_'+key]=check(key,/^https?:\/\/[^@\s?#]+$/)
  if (e.TMSONE_SMTP_HOST) Object.assign(data.api,{
    TMSONE_SMTP_HOST:check('TMSONE_SMTP_HOST',host),TMSONE_SMTP_PORT:String(port('TMSONE_SMTP_PORT')),
    TMSONE_SMTP_FROM:check('TMSONE_SMTP_FROM'),TMSONE_SMTP_SECURITY:check('TMSONE_SMTP_SECURITY',/^(STARTTLS|TLS)$/)
  })
  if (e.TMSONE_SSO_ENABLED==='true') Object.assign(data.api,{
    TMSONE_SSO_ISSUER_URI:check('TMSONE_SSO_ISSUER_URI',/^https:\/\/[^@\s]+$/),
    TMSONE_SSO_REDIRECT_URI:check('TMSONE_SSO_REDIRECT_URI',/^https:\/\/[^@\s]+$/),
    TMSONE_SSO_PROVIDER_NAME:check('TMSONE_SSO_PROVIDER_NAME'),
    TMSONE_SSO_CLIENT_AUTHENTICATION_METHOD:check('TMSONE_SSO_CLIENT_AUTHENTICATION_METHOD')
  })
  function secretEnv(name,key,optional=false) {
    return {name,valueFrom:{secretKeyRef:{name:apiSecret,key,optional}}}
  }
  const sensitive=[
    secretEnv('SPRING_DATASOURCE_PASSWORD','spring.datasource.password'),
    secretEnv('SPRING_DATA_REDIS_PASSWORD','spring.data.redis.password'),
    secretEnv('SPRING_RABBITMQ_PASSWORD','spring.rabbitmq.password'),
    secretEnv('TMSONE_SMTP_SETTINGS_KEY','tmsone.smtp.settings-key'),
    ...['TMSONE_SMTP_USERNAME','TMSONE_SMTP_PASSWORD','TMSONE_MAPS_VALHALLA_TOKEN'].map(key=>secretEnv(key,key,true))
  ]
  if (e.TMSONE_SSO_ENABLED==='true') for (const key of ['TMSONE_SSO_CLIENT_ID','TMSONE_SSO_CLIENT_SECRET','TMSONE_SSO_SUBJECT_LINKS'])
    sensitive.push(secretEnv(key,key))

  function service(id,port,replicas,cpu,memory,limit) {
    const name='tmsone-'+id
    const labels={app:name}
    const isApi=id==='api',isUI=id==='ui'
    const probe=kind=>({httpGet:{port,scheme:isUI?'HTTPS':'HTTP',
      path:isApi?'/actuator/health/'+kind:isUI?'/healthz':'/health'},timeoutSeconds:5,periodSeconds:10})
    const volumes=[]
    const container={name,image:images[id],ports:[{containerPort:port}],envFrom:[{configMapRef:{name}}],
      startupProbe:{...probe('liveness'),failureThreshold:36},readinessProbe:probe('readiness'),livenessProbe:probe('liveness'),
      resources:{requests:{cpu,memory},limits:{memory:limit}},volumeMounts:[]}
    if (isApi) container.env=sensitive
    if (isUI) {
      volumes.push({name:'tls',secret:{secretName:check('TLS_SECRET',namePattern)}})
      container.volumeMounts.push({name:'tls',mountPath:'/run/tmsone-tls',readOnly:true})
      container.securityContext={allowPrivilegeEscalation:false,seccompProfile:{type:'RuntimeDefault'}}
    } else {
      volumes.push({name:'tmp',emptyDir:{}})
      container.volumeMounts.push({name:'tmp',mountPath:'/tmp'})
      container.securityContext={...security,readOnlyRootFilesystem:true}
    }
    const hash=createHash('sha256').update(JSON.stringify(data[id])).digest('hex')
    return [
      {apiVersion:'v1',kind:'ConfigMap',metadata:meta(name),data:data[id]},
      {apiVersion:'v1',kind:'Service',metadata:meta(name),spec:{type:'ClusterIP',selector:labels,ports:[{name:isUI?'https':'http',port,targetPort:port}]}},
      {apiVersion:'apps/v1',kind:'Deployment',metadata:meta(name),spec:{
        replicas:Number(check(replicas,count)),selector:{matchLabels:labels},
        template:{metadata:{labels,annotations:{'tmsone.ai/config':hash}},spec:{...pod,containers:[container],volumes}}
      }}
    ]
  }
  function job(first) {
    const name=first?'tmsone-first-admin':'tmsone-migrate'
    const secretName=check(first?'PROVISION_SECRET':'MIGRATION_SECRET',namePattern)
    const keys=first?['spring.datasource.password','first_admin_password']:['migration_password']
    const env=[{name:'SPRING_DATASOURCE_URL',value:db}]
    if (first) env.push({name:'TMSONE_FIRST_ADMIN_USER',value:check('FIRST_ADMIN_USER',/^[A-Za-z0-9][A-Za-z0-9._@-]{2,119}$/)})
    const container={name:'release',image:images.api,args:[first?'--release-first-admin':'--release-migrate'],env,securityContext:security,
      volumeMounts:[{name:'config',mountPath:'/run/secrets',readOnly:true}]}
    return {apiVersion:'batch/v1',kind:'Job',metadata:{namespace,generateName:name+'-'},spec:{
      activeDeadlineSeconds:1200,backoffLimit:0,ttlSecondsAfterFinished:86400,
      template:{spec:{...pod,restartPolicy:'Never',containers:[container],
        volumes:[{name:'config',secret:{secretName,items:keys.map(key=>({key,path:key}))}}]}}
    }}
  }
  const items=[
    ...service('voice',8090,'VOICE_REPLICAS','500m','768Mi','2Gi'),
    ...service('speech-output',8091,'SPEECH_REPLICAS','500m','512Mi','1536Mi'),
    ...service('api',apiPort,'API_REPLICAS','250m','512Mi','2Gi'),
    ...service('ui',uiPort,'UI_REPLICAS','50m','64Mi','256Mi')
  ]
  return {services:{apiVersion:'v1',kind:'List',items},migrate:job(false),'first-admin':job(true)}
}
