# syntax=docker/dockerfile:1
#
# Single-container build of keepIT for simple, self-contained deployments (e.g. Unraid testing).
# It bundles three things into one image:
#   1. the built React SPA, served by nginx
#   2. the .NET API (keepITCore), listening on loopback:8080
#   3. nginx as the public face on :80, serving the SPA and reverse-proxying /api to the API
# React is NOT hosted by ASP.NET — nginx and the API are separate processes talking over HTTP, just
# co-located. With no Postgres configured the API uses its SQLite fallback, and ALL writable state
# (SQLite db, Data Protection keys, uploaded images) lives under /data — mount that to persist it.
#
# Build context is the repo root:  docker build -f deploy/Dockerfile -t richy1989/keepit:latest .

# ---- 1. Build the React SPA (the committed OpenAPI client means no backend is needed here) ----
FROM node:22-alpine AS web
WORKDIR /web
COPY web/package*.json ./
RUN npm ci
COPY web/ ./
# The note backgrounds, which live beside web/ (web/src/features/notes/backgroundImages.ts).
COPY backgrounds/ /backgrounds/
RUN npm run build

# ---- 2. Publish the .NET API ----
FROM mcr.microsoft.com/dotnet/sdk:10.0 AS api
# The release version (git tag, e.g. 0.2.0) and commit sha, injected by the release workflow. The
# SDK's automatic sha-stamping needs a .git folder, which the build context doesn't have — so the
# sha comes in as an arg. Local `docker build` without args produces an honest "0.0.0-dev".
ARG VERSION=0.0.0-dev
ARG COMMIT=
WORKDIR /src
COPY keepIT/keepITCore/keepITCore.csproj keepITCore/
RUN dotnet restore keepITCore/keepITCore.csproj
COPY keepIT/ ./
WORKDIR /src/keepITCore
# ImageSharp's build refuses a Release build without a Six Labors license key, which must never be
# published. It comes in as a BuildKit secret, so no layer holds it:
#   docker build --secret id=sixlabors_license,src=keepIT/keepITCore/sixlabors.lic -f deploy/Dockerfile .
RUN --mount=type=secret,id=sixlabors_license,target=/run/secrets/sixlabors.lic \
    if [ ! -s /run/secrets/sixlabors.lic ]; then \
      echo "No Six Labors license key: pass one with --secret id=sixlabors_license (README → Build the image yourself)." >&2; \
      exit 1; \
    fi; \
    INFOVERSION="$VERSION"; [ -n "$COMMIT" ] && INFOVERSION="$VERSION+$COMMIT"; \
    dotnet publish keepITCore.csproj -c Release -o /app/publish /p:UseAppHost=false \
      /p:Version="$VERSION" /p:InformationalVersion="$INFOVERSION" \
      /p:SixLaborsLicenseFile=/run/secrets/sixlabors.lic

# ---- 3. Runtime: API + nginx in one image ----
FROM mcr.microsoft.com/dotnet/aspnet:10.0 AS final
RUN apt-get update \
 && apt-get install -y --no-install-recommends nginx \
 && rm -rf /var/lib/apt/lists/* /etc/nginx/sites-enabled/default

WORKDIR /app
COPY --from=api /app/publish ./
COPY --from=web /web/dist /usr/share/nginx/html
COPY deploy/nginx.conf /etc/nginx/conf.d/default.conf
COPY web/security-headers.conf /etc/nginx/keepit-security-headers.conf
COPY deploy/entrypoint.sh /entrypoint.sh
COPY deploy/healthcheck.sh /healthcheck.sh
RUN chmod +x /entrypoint.sh /healthcheck.sh \
 && mkdir -p /data && chown app:app /data

# The API listens on loopback:8080 only, so nothing but this container's nginx can reach it:
# not the host, and not other containers on the same Docker network, which could otherwise skip
# nginx and send it any X-Forwarded-For they like. The base image's ASPNETCORE_HTTP_PORTS would
# bind every interface, so it's cleared. nginx is the public face on :80. All writable data is
# under /data, owned by the unprivileged `app` user the API runs as (see entrypoint.sh).
# The refresh cookie's Secure default is set in entrypoint.sh instead of here: BuildKit's
# SecretsUsedInArgOrEnv lint flags any ENV whose name starts with "Auth__", however un-secret the
# value, and silencing that rule file-wide would also stop it catching a genuinely baked-in key.
ENV ASPNETCORE_HTTP_PORTS= \
    ASPNETCORE_URLS=http://127.0.0.1:8080 \
    App__DataRoot=/data \
    ASPNETCORE_ENVIRONMENT=Production

EXPOSE 80
VOLUME ["/data"]
# Running isn't working: asks /api/health through nginx every 30 seconds, and every 5 while it
# starts, so `docker ps` (and anything watching it) can tell the difference.
HEALTHCHECK --interval=30s --timeout=10s --start-period=1m --start-interval=5s --retries=3 \
  CMD ["/healthcheck.sh"]
ENTRYPOINT ["/entrypoint.sh"]
