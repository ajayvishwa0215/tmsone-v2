# tmsOne.ai | Source release 2026.12.17-1

This is the application source for four Linux images. The repository root is the directory containing Jenkinsfile. The frontend runs Nginx over HTTPS. The API owns authentication, document processing, Flyway and access to 180 manual videos. The two private Dyna workers handle recognition and speech synthesis. No images, compiled JARs, model weights, database dumps, private keys or live environment files are required in Git.

| Build context | Image suffix | Listener | Build |
| --- | --- | --- | --- |
| backend | tmsone-api | 8080 | Maven verify with backend/pom.xml and JDK 21, then JRE 21, Tesseract and DejaVu fonts |
| frontend | tmsone-ui | 8443 | Node 26, npm ci, React and Vite, then Nginx |
| voice | tmsone-voice | 8090 | Python 3.12, multilingual faster-whisper small |
| speech-output | tmsone-speech-output | 8091 | Python 3.12, ONNX and eSpeak NG, five voices including French |

## 1. Import the source

Verify the outer SHA-256 file beside the ZIP. Extract the archive into a clean directory. Before changing anything, run the following at the extracted root.

    sha256sum -c SHA256SUMS
    node scripts/test-dyna-questions.mjs
    node scripts/test-dyna-speech-parts.mjs
    node scripts/test-release.mjs
    node deployment/release.mjs render tmsone.env.example

Import the contents into the approved private repository, including dotfiles, the MP4s and all four Dockerfiles. Review the diff before committing. The root tmsone.env supplied in the ZIP is a duplicate of the safe template for local editing. Git ignores it. Commit tmsone.env.example. SHA256SUMS describes the original extraction before configuration. If the repository uses Git LFS, ensure checkout downloads actual video bytes. Render and build validate all 60 chapter indexes per language and reject LFS pointers.

## 2. Jenkins and local builds

Use Pipeline from SCM with the root Jenkinsfile. Use a dedicated Linux x86-64 agent with Git, a shell, Node.js 26 and a Docker Engine with BuildKit. Use a clean disposable workspace. Maven runs inside the backend Docker build. No prebuilt app, local staging tag, staging credentials, database or kubectl is needed to build. Provide enough disk space for four images, their build cache and model downloads.

Allow access to the approved registries and dependency mirrors for Docker Hub, Maven Central, npm, PyPI, Debian and Ubuntu packages, Hugging Face including its model CDN, and the GitHub release asset for CATT. The workers package models during the build. Their inference runs locally. Retain speech-output/VOICE-NOTICES.md and the model notices included in the image.

In Jenkins, set REGISTRY_PATH to your registry host and project. The generated tag uses the build number and the short commit ID. Publishing is off by default. Enable PUBLISH_IMAGES only on a trusted agent already authenticated to the approved registry. Jenkins checks the local image IDs before pushing and archives run/images.txt and run/image-ids.txt. It does not deploy to a cluster or run database jobs.

For the same build outside Jenkins, edit REGISTRY and RELEASE_TAG in a local settings copy. Keep a unique tag per build.

    cp tmsone.env.example tmsone.env
    # Edit tmsone.env locally
    node deployment/release.mjs build tmsone.env

The optional push command must run on the same machine after the build and with the same settings.

    node deployment/release.mjs push tmsone.env

## 3. Configure the target

Use plain KEY=value lines. Do not source the file in a shell. Set NAMESPACE, infrastructure endpoints, TLS options, all service accounts and the image registry and tag from run/images.txt. TMSONE_REGISTRY and TMSONE_RELEASE_TAG override the file when present. The application and migration PostgreSQL roles are fixed as tmsone_app and tmsone_migrator. Set FIRST_ADMIN_USER only for an initial installation. Replace example.com hosts and CHANGE_ME before creating any resources. The only public entry point should be the UI. Keep the API and worker services private and restrict worker access to the API with cluster network policy.

Provide an existing namespace, private PostgreSQL 18 database, Redis, RabbitMQ and vhost, ClamAV, DNS and registry pull access. Set PULL_SECRET if the namespace needs a named registry secret. Use a trusted TLS certificate matching the public DNS name. Route HTTPS to tmsone-ui with TLS passthrough or HTTPS upstream. Nginx uses the tmsone-api Service in the same namespace and protects the manual. A trusted browser HTTPS origin and permission to access the microphone are required for speech input. Configure private CA trust in the API and both jobs where needed. PostgreSQL verify-full requires a matching server name and trusted root certificate. Mount the PostgreSQL root certificate in the JDBC user's .postgresql directory or provide an appropriate sslrootcert setting. Provide Java trust for private Redis and RabbitMQ issuers.

Create these Kubernetes Secrets outside Git in that namespace. tmsone.env carries their resource names. Use independent production credentials and keep them out of ConfigMaps, build arguments and logs.

| Default Secret | Required keys | Use |
| --- | --- | --- |
| tmsone-api | spring.datasource.password, spring.data.redis.password, spring.rabbitmq.password, tmsone.smtp.settings-key | Runtime API. The SMTP encryption key is base64 for exactly 32 random bytes. Preserve it across upgrades and backups. |
| tmsone-tls | tls.crt, tls.key | UI full chain and matching private key |
| tmsone-migration | migration_password | Migration job only |
| tmsone-provision | spring.datasource.password, first_admin_password | Fresh database only. Use the app password and a separate initial password of at least 16 characters and at most 72 UTF-8 bytes. |

The API Secret can also contain TMSONE_SMTP_USERNAME, TMSONE_SMTP_PASSWORD and TMSONE_MAPS_VALHALLA_TOKEN. For optional SSO, set the issuer and redirect URI in the configuration and supply TMSONE_SSO_CLIENT_ID, TMSONE_SSO_CLIENT_SECRET and TMSONE_SSO_SUBJECT_LINKS in the API Secret. Leave SSO off until the provider and subject mappings are provisioned. Configure email in Global Settings or supply the optional relay settings. The ERP simulator is disabled. Logs go to stdout and stderr. Configure collection and retention in the cluster.

## 4. Render, review and deploy

    node deployment/release.mjs render tmsone.env

This writes run/services.json (four Deployments, ClusterIP Services and ConfigMaps), run/migrate.json, run/first-admin.json and run/images.txt. Review the files and verify their image references against the published build. Use an explicitly selected context and namespace. The commands below assume CTX and NS are set to the approved context and NAMESPACE. Do not apply the entire run directory.

**New production database only.** A DBA must create a dedicated empty database and run deployment/database/database-roles.sql once with psql, supplying TMSONE_MIGRATION_PASSWORD and TMSONE_APP_PASSWORD through protected environment injection. The script creates roles, adjusts database privileges, and uses the public schema. Do not run it against a shared, restored or previously provisioned database. The migration SQL is under backend/src/main/resources/db/migration. Use the application job, which handles initial sample exclusion. Never apply migration files by hand.

**Existing production database.** Back up the database and confirm compatibility with the roles, schema and row-level access policies. This release expects V129. Do not use a staging rehearsal dump. A staging database with a renamed schema or demo group needs a separate reviewed migration plan. Do not run first-admin on an existing installation.

Run the migration and validation job and wait for success before rollout.

    job=$(kubectl --context "$CTX" -n "$NS" create -f run/migrate.json -o name)
    kubectl --context "$CTX" -n "$NS" wait --for=condition=complete --timeout=1200s "$job"

For an empty installation without an administrator, run the first-admin job once. Remove the initial provisioning Secret after success.

    job=$(kubectl --context "$CTX" -n "$NS" create -f run/first-admin.json -o name)
    kubectl --context "$CTX" -n "$NS" wait --for=condition=complete --timeout=300s "$job"

Deploy the four applications after database checks succeed.

    kubectl --context "$CTX" -n "$NS" apply -f run/services.json
    for app in tmsone-api tmsone-ui tmsone-voice tmsone-speech-output; do
      kubectl --context "$CTX" -n "$NS" rollout status deployment/"$app" --timeout=600s || exit 1
    done

Check UI /healthz, API /actuator/health/readiness and each private worker /health. Verify sign-in, restricted access to Help, English, Arabic and French manual playback, French dictation and spoken replies, and a printed document. Roll back by reapplying the last known good image references and configuration after confirming database compatibility. Use the DBA-approved recovery plan if a data restore is needed.
