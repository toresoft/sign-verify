# 1b. Docker and configuration

← [1. Build](01-build-configuration.md) · [Index](README.md) · → [3. Authentication](03-authentication.md)

The service ships as the Docker image
**[`toresoft/sign-verify`](https://hub.docker.com/r/toresoft/sign-verify)**
(registry: Docker Hub). The image is built with a multi-stage `Dockerfile` and a
hardened, non-root **Alpine** runtime.

> **Want a walkthrough?** See [Docker operational guide](02b-docker-operational-guide.md) for a guided path from first run to production.

```bash
docker pull toresoft/sign-verify:latest
```

## 2.1 Image anatomy

```mermaid
flowchart TB
    subgraph build[Stage 1: build]
        M[maven:3.9-eclipse-temurin-21] --> GO[dependency:go-offline\ncache layer]
        GO --> PKG[mvn package -DskipTests]
        PKG --> EX[jarmode=tools extract --layers]
    end
    subgraph jre[Stage 2: jre-build]
        J[eclipse-temurin:21-jdk-alpine] --> JL[jlink: curated modules\nlocales en, it]
        JL --> CA[extra intermediate CAs\nimported into cacerts]
    end
    subgraph runtime[Stage 3: runtime]
        R[alpine:3.25] --> PK[apk upgrade + version floors\nfontconfig, freetype, DejaVu]
        PK --> U[non-root user\nuid:gid 10001]
        U --> L[jlink runtime + layers\ncopied most-stable-first]
        L --> HC[HEALTHCHECK BusyBox wget]
    end
    EX -->|exploded layers| L
    CA -->|/javaruntime| L

    classDef build fill:#ede7f6,stroke:#6c4f9c,color:#2c1f47
    classDef jre fill:#dbeeff,stroke:#2f6fbb,color:#0b2e4f
    classDef runtime fill:#e1f5e9,stroke:#2f8a4e,color:#0d3a1d
    class M,GO,PKG,EX build
    class J,JL,CA jre
    class R,PK,U,L,HC runtime
```

`Dockerfile` security features:

- **Bare Alpine runtime** (`alpine:3.25`): no package manager extras, no full
  JDK/JRE, far smaller attack surface and CVE count than an Ubuntu/glibc base.
  Only the native libraries the runtime needs are installed: `fontconfig`,
  `freetype` and the DejaVu fonts back the `java.desktop` (AWT) module used by
  PDFBox for PAdES.
- **Custom jlink runtime**: built on the Temurin Alpine JDK, so it links against
  musl and runs natively on Alpine. It contains a hand-curated module list
  (reflection-heavy stacks such as Spring, Hibernate and DSS defeat `jdeps`)
  and only the `en` and `it` locales.
- **Security patches applied at build time**: `apk upgrade` plus version floors
  on the packages with recent CVE fixes (OpenSSL, expat, libpng, zlib, musl,
  BusyBox). The floors are not pins: a newer revision satisfies them, and a
  stale cached layer that does not meet them fails the build instead of
  shipping a vulnerable package. Everything comes from the stable 3.25 branch;
  no package is taken from `edge`.
- **Extra intermediate CAs**: some national Trusted List endpoints omit the
  intermediate certificate from their TLS chain. The certificates in
  [`docker/tls-certs/`](../../docker/tls-certs/README.md) are imported into the
  runtime truststore so DSS can download those lists.
- **Non-root user** `uid:gid = 10001:10001`, declared numerically so
  orchestrators can enforce `runAsNonRoot`.
- **HEALTHCHECK** via BusyBox `wget` → no extra package installed.
- **Layered jar** (extracted with `-Djarmode=tools extract --layers`): the most
  stable layers (dependencies) come first, optimising cache.
- **Exec-form** entrypoint → the app is PID 1 and receives `SIGTERM` for
  graceful shutdown (`server.shutdown: graceful`).
- `JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=75.0 -XX:+ExitOnOutOfMemoryError`;
  JDK 21 honours cgroup limits (`UseContainerSupport`).

The image exposes port **8080** and creates/owns the only writable directory
`/var/lib/sign-verify` (subdirs `dss-cache`, `jobs`, `extract-tmp`).

## 2.2 Local development: `docker-compose.yml`

Development stack: service (built from source) + PostgreSQL 16.

```bash
docker compose up --build

# First boot writes the bootstrap API key into the svdata volume:
docker compose exec app cat /var/lib/sign-verify/bootstrap-api-key.txt
```

Applied configuration (`docker` profile):

| Variable | Value |
|----------|-------|
| `SPRING_PROFILES_ACTIVE` | `docker` |
| `SPRING_DATASOURCE_URL` | `jdbc:postgresql://postgres:5432/signverify` |
| `SPRING_DATASOURCE_USERNAME` / `PASSWORD` | `signverify` / `signverify` |

> In the `docker` profile OAuth is disabled and TSL refresh is **skipped**
> (`startup-mode: SKIP`) to allow offline development. The master-key is a test
> value: **do not use it in production**.

Volumes: `pgdata` (Postgres data) and `svdata` (`/var/lib/sign-verify`).

## 2.3 Production: `docker-compose.prod.yml`

Runs the published image and expects an **external managed PostgreSQL**.

```bash
# Set variables in a .env file (see .env.example), then:
docker compose -f docker-compose.prod.yml up -d
```

Container hardening:

| Directive | Value | Effect |
|-----------|-------|--------|
| `read_only` | `true` | immutable root filesystem |
| `tmpfs` | `/tmp:size=128m,mode=1777` | scratch space for multipart |
| `security_opt` | `no-new-privileges:true` | blocks privilege escalation |
| `cap_drop` | `ALL` | drops all Linux capabilities |
| `volumes` | `svdata:/var/lib/sign-verify` | the only writable persistent path |
| `deploy.resources.limits` | `memory 1g`, `cpus 2.0` | resource limits |
| `logging` | `json-file`, `max-size 10m`, `max-file 3` | container log rotation |

Required production environment variables:

```bash
# Database (external/managed)
SPRING_DATASOURCE_URL=jdbc:postgresql://db.example.org:5432/signverify
SPRING_DATASOURCE_USERNAME=signverify
SPRING_DATASOURCE_PASSWORD=********
# Secrets / auth
APP_SECRET_MASTER_KEY=<base64 32 bytes>
APP_SECURITY_OAUTH_ISSUER_URI=https://idp.example.org/...   # if OAuth enabled
APP_OJ_KEYSTORE_PASSWORD=<OJ keystore password>
```

> Note: `compose.prod` does not set `SPRING_PROFILES_ACTIVE`, so the **default**
> profile applies (OAuth enabled, TSL refresh in `BACKGROUND`).

## 2.4 Document storage: local volume, MinIO or managed S3

Job documents can be stored in three ways:

1. **Local `svdata` volume** (default): suitable only for single-replica deployments;
   files live under `/var/lib/sign-verify/jobs`.
2. **S3-compatible object store**: for multi-replica deployments; documents are
   accessible from every instance. Requires `APP_STORAGE_TYPE=s3` and the connection
   variables (see [1.4](01-build-configuration.md#storage-and-dss)).
3. **MinIO as a Docker container**: when a managed S3 is not available (local
   development of the S3 code path, CI/demo environments, on-prem/edge deployments
   without a cloud object store, air-gapped installs). Do not use at production
   scale: prefer a managed S3 service (durability, operations, HA) or a properly
   operated MinIO cluster, not a single compose container.

Example MinIO service added to `docker-compose.yml`:

```yaml
  minio:
    image: pgsty/minio:RELEASE.2026-06-18T00-00-00Z
    ports:
      - "9000:9000"
      - "9001:9001"
    environment:
      MINIO_ROOT_USER: minioadmin
      MINIO_ROOT_PASSWORD: minioadmin
    volumes:
      - miniodata:/data
    command: server /data --console-address ":9001"

volumes:
  miniodata:
```

App-side wiring (add to the `environment` of the `app` service):

```yaml
      APP_STORAGE_TYPE: s3
      APP_STORAGE_S3_ENDPOINT: http://minio:9000
      APP_STORAGE_S3_REGION: us-east-1
      APP_STORAGE_S3_BUCKET: sign-verify-jobs
      APP_STORAGE_S3_PATH_STYLE: "true"
      # Credentials via the SDK default chain (no app.storage.s3.* property holds secrets)
      AWS_ACCESS_KEY_ID: minioadmin
      AWS_SECRET_ACCESS_KEY: minioadmin
```

> The `sign-verify-jobs` bucket must be created once (for example with the `mc`
> client or a one-off `create-bucket` job) because the application performs a
> `headBucket` check at startup and refuses to start if the bucket is missing.

## 2.5 Health and readiness

```mermaid
sequenceDiagram
    autonumber
    participant O as Orchestrator
    participant A as App (8080)
    O->>A: GET /actuator/health/liveness
    A-->>O: 200 UP (process alive)
    O->>A: GET /actuator/health/readiness
    A-->>O: 200 UP only if TSL ready
```

- **Liveness** `/actuator/health/liveness`: used by the dev image HEALTHCHECK.
- **Readiness** `/actuator/health/readiness`: used by `compose.prod`; accounts
  for Trusted Lists readiness (`TslReadinessIndicator`).

Exposed `actuator` endpoints: `health`, `info`, `metrics`, `prometheus`.
Only `health/**`, `info`, `prometheus` are public (no authentication).

## 2.6 First boot

```mermaid
flowchart TD
    S[Container start] --> F[Flyway: apply migrations]
    F --> P[ProfileSeeder: default STANDARD profile]
    P --> B{An enabled\nPRIVILEGED key exists?}
    B -- no --> G[Generate bootstrap key\n→ writes 0600 file]
    B -- yes --> R[Ready]
    G --> R
    R --> T{TSL startup-mode}
    T -- BACKGROUND --> TL[Load LOTL/TSL in background]
    T -- SKIP --> R

    classDef step fill:#eef1f5,stroke:#5b6b7c,color:#1f2733
    classDef decision fill:#fff1d6,stroke:#b9842a,color:#4a3203
    classDef ready fill:#e1f5e9,stroke:#2f8a4e,color:#0d3a1d
    classDef external fill:#dbeeff,stroke:#2f6fbb,color:#0b2e4f
    class S,F,P,G step
    class B,T decision
    class R ready
    class TL external
```

On first boot, if no enabled `PRIVILEGED` key exists, the service generates a
**bootstrap API key** and writes it to the file pointed by
`APP_SECURITY_BOOTSTRAP_KEY_FILE` (`0600` permissions). Retrieve it, use it to
create your own keys, then **delete the file**. Details in
[3. Authentication](03-authentication.md).
