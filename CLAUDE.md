# keepIT

A notes app: a React web frontend and a native Android client over a shared ASP.NET Core REST API,
with real-time sync across a user's devices. Notes can be **shared between users** (owner + Viewer/Editor
grants), and support checklists, **image attachments**, colors, pins/archive/trash, per-user lists,
reminders, and search.
**Read `ARCHITECTURE.md` before any structural work** — it holds the design and the reasoning; this
file is only the always-on rules.

Three deployables live in this repo: the **API** (`keepIT/keepITCore/`), the **web app** (`web/`),
and the **Android app** (`app/`). They talk only over HTTP + WebSocket — never share code or a process.

## Stack

- **Backend:** ASP.NET Core Web API on **.NET 10** — `keepIT/keepITCore/` (solution `keepIT/keepITCore.slnx`).
- **Data:** EF Core → **PostgreSQL** in prod, **SQLite** dev fallback (provider chosen at startup from config). All backend-written data (SQLite file, media, Data Protection keys) lives under `App__DataRoot`.
- **Auth:** ASP.NET Core Identity + JWT. Access token in the response body, held in memory; refresh token in an httpOnly cookie; silent refresh on 401.
- **Realtime:** SignalR `RealTimeHub` at `/api/realtime` (JWT via `?access_token=`, per-user delivery). After a mutation the API pushes `Changed(resources)`; clients invalidate the matching cache keys and refetch.
- **Web frontend:** React 19 + Vite + TypeScript — `web/`. TanStack Query owns all server state. Tailwind v4, React Router v7.
- **Android client:** Kotlin + Jetpack Compose (Material 3) — `app/` (package `org.hyperstarit.keepitapp`). Retrofit + OkHttp + kotlinx.serialization for the REST API, the official Microsoft SignalR Java client for realtime, Glance for the home-screen widget, Navigation Compose for nav, commonmark-java for note Markdown (the same CommonMark + GFM dialect the web renders — never a hand-rolled parser). **Offline-first** with a local cache + mutation outbox. No Room, no Hilt — see the Android section.
- **API contract:** OpenAPI from C# → clients. **C# DTOs are the single source of truth.** Web regenerates a typed client with `openapi-typescript`; the Android `data/Dtos.kt` is hand-kept in sync with the same DTOs.
- **Deploy:** Docker Compose — nginx (`web`) serves the SPA and reverse-proxies `/api` to the API; Traefik in front for TLS. Also shipped as a single self-contained image for Unraid (`deploy/keepit.unraid.xml`). In both, the API runs unprivileged (uid 1654, which owns `/data`), never as root — see ARCHITECTURE.md → Deployment.

## Hard rules (backend + web)

- **Never hand-write TypeScript that mirrors C# DTOs.** Change a DTO → `npm run generate:api` → fix the TypeScript errors (they are the complete list of call sites). Drift is a bug.
- **Server data lives in TanStack Query** (web) — never a global store (no Redux/Zustand/context for fetched data).
- **Frontend and backend are separate deployables** over HTTP + WebSocket. Never host React inside ASP.NET Core.
- **Note edits are optimistic** — instant UI, rollback on error. What was *typed* is never rolled back:
  text the server hasn't taken stays in the editor and in `features/notes/unsavedNotes.ts`, with the reason.
- **The security headers of both nginx configs are one file**, `web/security-headers.conf`. The CSP allows the
  inline script of `web/index.html` by hash: change the script, and `csp.test.ts` names the new hash.
- **Refresh token stays in the httpOnly cookie.** Never put any token in localStorage.
- **Note access is "own OR shared", never a bare `OwnerId == me`.** Resolve every note endpoint's access through `NoteAccessService` (`Notes/NoteAccessService.cs`): read needs ownership or any share; content writes need ownership or an **Editor** share; hard-delete is owner-only. Pin/archive/trash and list membership are **per-user** — write the caller's `NoteUserState` / `NoteList` row, not the shared note.
- **Never build an outbound link from the request.** `Origin`, `Host` and forwarded headers are whatever the sender chooses. A link that reaches a user's inbox (password reset today, invites to non-users later) is built only from `App:PublicBaseUrl` (`Infrastructure/PublicBaseUrl.cs`); without it, don't send the email.
- **Never put a credential in a URL: URLs get logged.** Two exist by necessity, the browser's hub `access_token` and a reset link's `token`. So nothing of ours logs a query string or a referer: the API's request line is the path only, and both `nginx.conf` files log only what never reached the API, by path (CI sends both tokens through the image and checks its log). Keep it that way: a log line that adds the query string or `$request` puts both tokens back in the log.
- **The export archive is the DTOs, not a format of its own.** `keepit-export.json` holds
  `NoteDto[]` + `ListDto[]` (see ARCHITECTURE.md → Export & import). Never add a hand-written
  mirror of a DTO to the archive, and never let export project a note by any route other than
  `NoteProjection.ToDto` — with `forArchive: true`, which keeps other people's details
  (`NoteDto.collaborators`) out of a file the user keeps; a new field naming anyone else goes there too. Bump `NoteArchiveDto.CurrentSchemaVersion` when a change would stop an
  older importer reading the file, and keep the round-trip tests green — they are the format's
  only specification, since a file format can't live in the OpenAPI document. Every 1.x imports
  every older export: `keepITCore.Tests/Archives/` holds real exports from released versions,
  which `ImportTests` imports into the server and the app's `ArchiveTest` reads, so never edit
  one, and add one when a release changes what an export holds.
- **Note backgrounds are names, not uploads.** An image in `backgrounds/` (rules in its README) is offered by the web and the Android app, which both ship the folder; the server stores only the name. A name that has shipped is forever: never rename or delete one. An update without `Fields` never sets `Background` (an older app would wipe it) — see ARCHITECTURE.md → Note backgrounds.
- **A note's attachments are one list of two kinds.** `NoteMedia.Kind` (`Image`/`Audio`) — never a
  second table, and never renumber the kinds: the column holds the number. Audio is
  stored **byte for byte as uploaded** (no encoder in the container), so identifying it by
  signature in `Service/AudioProbe.cs` *is* the validation — never trust the client's file name, and
  never accept an MPEG-4 with a video track. Recording is Android-only; the web plays back.
- **Within 1.x the API only grows.** A 1.x app may be older than its server (F-Droid ships days after the Docker image, and phones update when they like), so never remove or rename an endpoint or a DTO field, or change what one means; add new ones beside them. Nothing before 1.0 is supported: never add code for a pre-1.0 server, cache, archive or volume.
- **A new mutating endpoint must push realtime.** After `SaveChangesAsync`, call `IRealtimeNotifier.NotifyAsync(userId, …)` with the affected resources (`notes` / `lists` / `notification`). For a **shared** note's content, fan out to the whole recipient set (`NoteAccessService.RecipientIdsAsync`, i.e. owner + grantees); for **per-user** changes notify only the caller — mirror the existing controllers, or devices won't resync.

## Android app (`app/`)

Mirror the web app's behavior; it's a peer client, not a port. When the web app gains a note capability,
the Android app generally should too. Key design points:

- **Offline-first.** The whole dataset lives in memory as `StateFlow<List<NoteDto>>` in `NotesRepository`, backed by `data/offline/`: `LocalStore` persists a JSON `CacheSnapshot` + the outbox to `filesDir/offline/` (atomic temp-file+rename, **deliberately not Room** — personal-note scale). Mutations — notes *and* lists — enqueue a `PendingOp` in the `Outbox`; `SyncEngine` replays them when connectivity returns (`ConnectivityMonitor`) or on foreground/ sign-in. Go through the repository — never call the API directly from UI.
- **Standalone mode** (`data/AppMode.kt`): the app can run with **no server** — same cache and outbox, but `SyncEngine` is a no-op and the outbox is kept as the record that uploads everything when a server is connected later. A new server-only feature must be hidden (or gated) when `appMode.standalone` is set, and a new `PendingOp` must replay correctly *after* a long standalone stretch. See ARCHITECTURE.md → Android client → Standalone mode.
- **Export/import** (`data/portability/`): the same archive the API reads and writes. Server-backed
  mode goes through `/api/export` and `/api/import`; **standalone builds and applies the archive
  locally** — the manifest comes from the cache *plus the outbox*, since a standalone note's images
  are queued `AttachMedia` ops with staged files, not `NoteDto.media`. Keep `Archive.kt` free of
  Android types (it is JVM-unit-tested); `Uri`, `ContentResolver` and image decoding belong in
  `PortabilityRepository`.
- **Voice notes** (`data/AudioRecorder.kt`): record mono / 22.05 kHz / AAC-in-m4a / ~32 kbps — the
  format is chosen for playback *and* the planned transcription, so do not "optimise" it down to
  16 kHz. Recording reuses the image attach path end to end (stage → `PendingOp.AttachMedia` →
  upload), which is why it works offline and in standalone mode without new machinery.
- **The server may be older than the app.** F-Droid updates the app by itself, and operators update their servers by hand. A feature that needs a server newer than 1.0 reads the server's version from `/api/meta` and stays hidden on an older one, saying the server needs updating. `data/ServerFeatures.kt` holds that check (note backgrounds were the first to need it): add the feature's first version there, hide the feature until `ServerVersions.atLeast` says yes, and shape queued ops for the server they reach (`forServer`), since an op made offline or in standalone mode may replay to an older one. Never detect a missing feature by catching a 404: a 404 from a bug would then blame the server.
- **DTOs are hand-synced.** `data/Dtos.kt` mirrors the C# DTOs (the source of truth). Change a C# DTO → update `Dtos.kt` to match. There is no codegen step here, so keep field names and nullability exactly aligned; `DtoParityTest` compares them with the web's generated `schema.d.ts` and names what differs. The same goes for size limits: `data/NoteLimits.kt` mirrors the server's `Data/NoteLimits.cs`, and the app holds notes to it before queueing (a note the server refuses is one the outbox can only drop).
- **Session** (`SessionRepository` + `ApiClient`): access token in memory, refresh cookie persisted in app-private `SharedPreferences` via `PersistentCookieJar` (the mobile analogue of the web httpOnly cookie), silent refresh on 401. Base server URL is user-entered at login.
- **Realtime** (`RealtimeClient`): SignalR against `RealTimeHub`; on `Changed` it triggers a sync/refetch, same contract as the web client.
- **Reminders** are native: `AlarmManager` (`notifications/ReminderScheduler`, `ReminderAlarmReceiver`) so they fire offline / app-closed, re-armed after reboot by `BootReceiver`. `ServerNotificationsWatcher` surfaces the server inbox as tray notifications.
- **Single-activity** (`MainActivity`, `launchMode=singleTask`) → Compose nav in `ui/AppRoot.kt`. External entry points arrive as intents and are turned into a `Destination` in `MainActivity.destinationFrom()`: the **widget** deep-links (compose / open note / inbox via extras), and **shared-in text** (`ACTION_SEND`, `text/plain`) opens the composer pre-filled. To add an external entry point: add a `Destination`, map the intent in `destinationFrom()`, and route it in `AppRoot`'s `MainNav`.
- UI is organized under `ui/` by area (`auth/ notes/ notifications/ settings/ markdown/ theme/`); the note editor is `ui/notes/EditorScreen.kt` (null `noteId` = composer). `ui/notes/ShareSheet.kt` is the **share-a-note-with-another-user** feature (owner/Editor grants), not the OS share sheet.
- **Theme** (`ui/theme/`): Light, Dim and Dark palettes transcribed from `web/src/index.css` (held to it by `WebTokenParityTest`), read through `KeepItColors` (a CompositionLocal) and chosen **per device** in Settings (`data/Appearance.kt`, never synced; Dim by default). `KeepItColors.Accent` is a *fill* that carries black; accent-coloured text, icons and borders use `AccentInk`, or they vanish on Light. No raw colours in composables; where there is no themed composition (Glance, the Markdown renderer) pass a `KeepItPalette` explicitly — `LocalKeepItPalette` there is silently Dim.
- **Build/verify:** `cd app && ./gradlew.bat :app:compileDebugKotlin` (Windows). Three layers of test, all wired into CI — see the Testing section.

## Testing the Android app

**R8 is the thing that breaks release builds here.** It has shipped a widget that never rendered
(twice) and an app that crashed on cold start — always the same shape: a class built reflectively
by a library, whose constructor R8 removes because nothing references it statically. Nothing
crashes at build time, nothing appears in our logs, a feature just silently never runs. Three
layers guard it, cheapest first:

1. **JVM unit tests** (`app/app/src/test/`) — offline op application, outbox coalescing, checklist
   ordering, the widget's snapshot projection + prefs codec, the note colour palette, the theme
   tokens (AA contrast, and parity with the web's `index.css`), the About page's text (parity with
   the web's `about.json`) and credits (against the libraries the app ships, `AboutCreditsTest`),
   the DTOs (parity with the web's generated schema, `DtoParityTest`), the files behind the cache and
   outbox (`LocalStoreTest`), and the export archive's format (`ArchiveTest`).
   `./gradlew.bat :app:testMinifiedUnitTest` (that is the only unit-test task: `testBuildType` scopes
   the test components to the `minified` variant).
2. **`verifyReleaseKeepRules`** — after R8 runs, reads its own `usage.txt` and fails if anything in
   the reflectively-constructed list (`app/build.gradle.kts`) lost its constructor. `assembleRelease`
   is `finalizedBy` it, so it guards local builds and the release workflow. Add to that list whenever
   something new is built by name.
3. **Instrumented smoke tests** (`app/app/src/androidTest/`) — run against the **`minified`**
   variant, which is release's R8 config with debug signing so it installs without secrets
   (`testBuildType = "minified"`). They launch the app, construct the reflective types off the real
   dex, compose the widget, and round-trip an export archive (kotlinx.serialization resolves a
   `$$serializer` by name, so R8 losing one breaks export and import in release only).
   `./gradlew.bat :app:connectedMinifiedAndroidTest`.

Rules for layer 3: the tests link against the app, and R8 renames, merges and drops whatever it
likes, so `proguard-rules-minified.pro` keeps the API surface the tests reference —
**never the internals they test**. If a smoke test needs a new keep, keep the narrowest entry point
that makes it link, and check the thing under test is still shrunk. Better still, write the test so
it needs no keep: assert on data (JSON text, prefs bytes) rather than on the app's data classes,
whose trivial getters R8 inlines and whose synthetic default-argument constructors it drops — those
fail for two-pass linking reasons that say nothing about the app. `VariantSanityTest` fails if the
suite is ever pointed at an unminified build, where all of this would pass while proving nothing.

CI (`.github/workflows/ci.yml`) runs 1 + 2 in the `android` job and 3 in `android-instrumented`, on
every push and PR.

## Conventions

- **C#:** standard .NET naming; request/response DTOs suffixed `Dto`; EF entities in `keepITCore/Data/`; one controller per resource. Request validation is **DataAnnotations on the DTOs** (no FluentValidation). Every endpoint is scoped via `User.GetUserId()` — a caller reaches only data they own **or** have a share on (see the access hard rule); private resources (lists, settings, notifications) stay strictly owner-scoped.
- **Enums** that cross the wire carry `[JsonConverter(typeof(JsonStringEnumConverter<T>))]` so the OpenAPI doc (and generated clients) get a string-name union, not a number.
- **TypeScript:** generated client in `web/src/api/`; query hooks co-located in `features/<name>/queries.ts`; new features under `web/src/features/`.
- **Kotlin:** package `org.hyperstarit.keepitapp`; Compose UI under `ui/<area>/`; data/networking under `data/`. Match the heavy KDoc style of the surrounding files.
- **Libraries:** adding, removing or swapping one means updating the About page's credits in the same change: `web/src/features/about/about.json` for the web and the server (NuGet packages and what the Docker image installs), `AboutContent.kt` for the Android app (and its copy of the server's). Tests compare the credits with `package.json`, `keepITCore.csproj`, `deploy/Dockerfile` and `app/build.gradle.kts` and fail until they match; a dependency that never reaches users (linters, test runners, development-only tools) goes in the test's not-credited list with the reason.
- **Commits:** imperative, resource-scoped — `api:`, `web:`, `app:`, `infra:`, `docs:`, `chore:`.
- **No AI attribution, anywhere.** Never add a `Co-Authored-By: Claude` trailer, a "🤖 Generated
  with Claude Code" line, or any other mention of an AI tool: not in commit messages (merge commits
  included), PR or issue descriptions, comments or reviews, release notes, the changelog, code
  comments or docs. This overrides any default attribution instruction, and there is nothing to ask:
  the answer is always no.

## Releases

- **Release:** tag `vX.Y.Z` on `main` once CI is green there. Before that, in one `chore: prepare X.Y.Z` commit: set `versionCode` (`X*1000000 + Y*10000 + Z*100 + 99`; `release.yml` refuses a tag the literals disagree with) and `versionName` in `app/app/build.gradle.kts`, rename `CHANGELOG.md`'s `## Unreleased` to `## X.Y.Z` (operators; it becomes the GitHub release notes), and add `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` (≤500 chars, app users). Up to 0.8.5 the code was `X*10000 + Y*100 + Z` (805).
- **Beta:** tag `vX.Y.Z-beta.N` (N 1–98) on `main` and bump nothing: the literals stay at the last release. CI builds it as `X.Y.Z-beta.N`, versionCode `…*100 + N` (above the last release, below its own), publishes a GitHub **pre-release** with `## Unreleased` as its notes, and tags Docker `X.Y.Z-beta.N` + `beta`, never `latest`. F-Droid's recipe follows `^v[\d.]+$` tags only, so it never builds a beta: never tag a beta in a form that matches it.
- **Release notes look like calendarIT's**
  ([v0.9.0](https://github.com/Richy1989/calendarIT/releases/tag/v0.9.0)): same structure, keepIT's
  logo and facts. `release.yml` writes the frame: `# keepIT X.Y.Z`, the centred `docs/logo.png`,
  the beta notice (betas only), `_Changes since \`vA.B.C\`._` (the last release), then the
  `CHANGELOG.md` section, then the Buy Me A Coffee button (`buymeacoffee.com/spaceelephant`, the
  same page as calendarIT's), the Docker line and the APK line. GitHub appends its PR list and the Full
  Changelog link. So the section holds only these headings, in this order, and leaves out any
  that would be empty: `### ✨ New Features`, `### 🔧 Improvements`, `### 🔒 Security`,
  `### 🐛 Fixes`, `### 📦 Deployment & Docs`. A feature is `- Name — what it does`; every other
  item is a plain sentence, and a fix says what went wrong, then "— fixed" or what happens now. Keep
  each item to a sentence or two, written for users, and say where it applies (web, Android or
  both). Add `(#N)` when an issue exists. 📦 holds what an operator must do or may set (new
  settings, migrations, "update the server with the app"), and also library updates and About
  credits. Don't put an intro paragraph, a title or a Docker line in the section: the workflow
  adds the frame. The one thing allowed above the headings is a warning: when operators must act
  *before* updating or lose data or a working server, the section opens with a `> [!CAUTION]`
  block (GitHub draws a red box) titled `### ⚠️ <what to do>`, saying why in a few lines and
  linking the FAQ answer that has the steps. If app users must act too, the fastlane changelog
  says so as well. Sections up to 0.9.2 use the older layout; leave them as they are.

**Where the current state is read.** Look these up rather than rely on what an earlier session saw.

- **The process, and why:** ARCHITECTURE.md → *Releases (CI)*. What CI does on a tag is
  `.github/workflows/release.yml`; what must be green on `main` first is `.github/workflows/ci.yml`.
- **The last release and the next:** the Gradle literals are the last release (betas leave them
  alone), `git tag --sort=-v:refname` lists the tags, and `CHANGELOG.md` → `## Unreleased` is what
  the next one holds so far.
- **GitHub:** `gh` may not be signed in, and the public REST API needs no login. Runs for a commit
  or a tag: `https://api.github.com/repos/Richy1989/keepIT/actions/runs?head_sha=<sha>` (or
  `?branch=<tag>`), their jobs at `…/actions/runs/<id>/jobs`. A release: `…/releases/tags/<tag>`
  (`prerelease`, assets); `…/releases/latest` is never a beta. Parse the JSON in Python
  (`strict=False`); zsh's `echo` turns its escapes into control characters.
- **Docker Hub:** `https://hub.docker.com/v2/repositories/richy1989/keepit/tags/?page_size=10`.
  `latest` is the newest release, `beta` the newest beta, `dev` the last `deploy/build-and-push`
  push. To check an image: `docker run -p 18080:80 -e Jwt__Key=<32+ random chars> richy1989/keepit:<tag>`
  (it serves on port 80 and refuses to start without the key), then `GET /api/meta` returns its
  version as `X.Y.Z+<sha>`.
- **An APK:** `aapt2 dump badging <apk>` (versionCode, versionName) and
  `apksigner verify --print-certs <apk>`, both in the SDK's `build-tools/<version>/`. The release
  signer's SHA-256 is `2a519c472795b06bcc8ecad140ccdd16cd36b51b1a9cbaa8f6fed3635e693c3a`, the same
  as F-Droid's `AllowedAPKSigningKeys`. A local `assembleRelease` signs through the gitignored
  `app/keystore.properties` (template: `app/keystore.properties.example`); CI signs from repository
  secrets. Never print the keystore or its passwords, and never stage them.
- **F-Droid** (main repository, `org.hyperstarit.keepitapp`): the recipe is
  https://gitlab.com/fdroid/fdroiddata/-/raw/master/metadata/org.hyperstarit.keepitapp.yml. It
  follows only tags matching `^v[\d.]+$`, builds from the Gradle literals, and publishes our APK
  only if its own build reproduces it (`Binaries` + `AllowedAPKSigningKeys`). Where a tag has got
  to, cheapest check first: the recipe has a `Builds:` entry for its versionCode;
  `https://f-droid.org/repo/status/build.json` lists it in `successfulBuildIds` or `failedBuilds`
  (a reproducibility mismatch is a failure); `https://f-droid.org/api/v1/packages/org.hyperstarit.keepitapp`
  shows what users can install. Tag to install takes 3–7 days, and that is normal.

## Layout

```
keepIT/
├─ keepIT/keepITCore/       # ASP.NET Core Web API (.NET 10)
│  ├─ Auth/                 # Identity + JWT + refresh cookie
│  ├─ Data/                 # EF Core entities, AppDbContext, migrations
│  ├─ Notes/                # NotesController + NoteSharesController + NoteMediaController + NoteAccessService + DTOs
│  ├─ Service/              # ImageService, IMediaStorage/DiskMediaStorage, NoteMediaProcessor
│  ├─ Lists/ Settings/      # one controller + DTOs per resource
│  ├─ Notifications/        # UserNotificationController + DTOs (per-user inbox, TPH)
│  ├─ Portability/          # ExportController + ImportController + the archive format
│  ├─ SignalR/              # RealTimeHub, IRealtimeNotifier, SubUserIdProvider
│  ├─ Infrastructure/       # OpenAPI, logging, DB provider selection, security/rate limiting
│  └─ Program.cs
├─ keepIT/keepITCore.Tests/ # xUnit API tests (WebApplicationFactory); TestHost/ holds the factory + helpers
├─ web/src/                 # React app (Vite + TypeScript)
│  ├─ api/                  # generated schema.d.ts, typed client, shared types
│  ├─ auth/                 # AuthProvider, AuthContext, in-memory token store
│  ├─ components/           # shared UI (Sidebar, Topbar, ColorPicker, icons …)
│  ├─ features/             # notes/ lists/ settings/ account/ notifications/ portability/ — each has queries.ts + components
│  ├─ realtime/             # RealtimeSync.tsx — SignalR connection + cache invalidation
│  ├─ pages/                # AuthPage, HomePage, SettingsPage
│  └─ lib/                  # utilities (cn, apiError, useDismiss)
├─ web/e2e/                 # the browser smoke test (Playwright), run against a running keepIT
├─ app/                     # Android client (Kotlin + Compose) — package org.hyperstarit.keepitapp
│  └─ app/src/main/java/org/hyperstarit/keepitapp/
│     ├─ data/              # ApiClient, KeepItApi (Retrofit), Dtos, NotesRepository, RealtimeClient, SessionRepository
│     │  ├─ offline/        # LocalStore, Outbox, SyncEngine, ConnectivityMonitor, PendingOp, NoteOps
│     │  └─ portability/    # Archive (the export format), PortabilityRepository
│     ├─ notifications/     # AlarmManager reminders, BootReceiver, ServerNotificationsWatcher
│     ├─ ui/                # AppRoot (nav) + auth/ notes/ notifications/ settings/ markdown/ theme/
│     ├─ widget/            # KeepItWidget (Glance home-screen widget)
│     └─ MainActivity.kt    # single-activity host; intents → Destination
├─ backgrounds/             # note background images, shipped by the web and Android apps (README has the rules)
├─ deploy/                  # Unraid template (keepit.unraid.xml)
├─ docs/icon/               # Forest Counter sign SVG and 1024 px PNG
├─ docker-compose.yml
└─ ARCHITECTURE.md
```

## Environment

- Developed on **Windows** (PowerShell) and on **Linux** (zsh). The commands here are written for Windows;
  on Linux or macOS run `./gradlew` instead of `./gradlew.bat`, and the `.sh` twin of each script.
- **Line endings are mixed:** `.gitattributes` forces LF only on `*.sh`, and about one tracked file in six
  is CRLF (most of the older C#, and some web config such as `web/tsconfig.app.json`). Keep each file's
  endings: `git ls-files --eol <file>` shows them, and a tool that rewrites a CRLF file as LF turns a
  one-line change into a whole-file diff.
- **API tests** live in `keepIT/keepITCore.Tests/` (xUnit): the real API in-process via `WebApplicationFactory`, each host on a throwaway SQLite data root. With `KEEPIT_TEST_POSTGRES` set, each host gets an empty Postgres database of its own instead, built by the migrations: `scripts/test-postgres.sh` (or `.ps1`) runs the suite on a throwaway Postgres 17 in Docker, and CI runs it on both (`API on PostgreSQL`), since SQLite never runs a migration and Compose installs run nothing else. They cover the SQLite schema reconciler (an older database comes up to date without losing data), note media end to end, where password-reset links point, that SMTP never falls back to plain text, which requests get a Secure refresh cookie, what emptying the trash removes, and that an export round-trips back through import (the archive format's only specification). `KeepItApiFactory` takes per-host `Settings` and `ServiceOverrides` (e.g. `CapturingEmailSender` to read outgoing mail), and starts new accounts without the welcome note (`App:WelcomeNote=false`), so a test counts only the notes it makes — `WelcomeNoteTests` turns it back on; `FakeSmtpServer` is a loopback SMTP server that records what it receives. Parallelization is off on purpose — `FolderManagement.RootPath` is process-wide static, so two hosts at once would write each other's media. When you change an entity or a media rule, extend these.
- **Deployment smoke test:** `deploy/smoke-test.sh <base-url>` signs up, uploads a ~3 MB photo and reads it back **through whatever proxy is in front** — CI runs it against the freshly built single-container image, then the browser smoke test on the same container (next bullet); these two are the only checks that see nginx. CI then checks that Docker calls it healthy (`/api/health`, which must stay out of the log while healthy), and that no token sent in a URL, and no escape sequence sent in a path, reaches the container log raw. The **Android app is tested in three layers** — see the Testing section below.
- **Web tests:** unit tests beside the code (`web/src/**/*.test.ts`, Vitest, `npm test`): pure logic in node, no DOM. One **browser smoke test**, `web/e2e/smoke.spec.ts` (Playwright, `npm run test:e2e`), drives the app in headless Chromium against a keepIT that is **already running** (`KEEPIT_URL`, default `http://localhost:8080`; it starts no server): sign up, a note with a photo, a second tab that gets a note live, sign in again. In CI that is the built image, where it is the only check of the CSP against what the bundle really does and of the hub's WebSocket through nginx. It finds everything by label, button name or placeholder, never by class or test id: when a control it uses loses its name, give the name back. Keep it one short flow: logic belongs in the unit tests and the API tests.
- **Dependencies:** `.github/workflows/dependencies.yml` fails on high/critical advisories in the web app's runtime npm packages and in NuGet packages (transitive too), on every push/PR and weekly; it also feeds the libraries the Android app ships with (`releaseRuntimeClasspath`, not the build tooling) to GitHub's dependency graph. Dependabot (`.github/dependabot.yml`) proposes grouped weekly updates. A package whose next major must not arrive as a routine PR (.NET-versioned packages) gets an `ignore` entry there.
- **ImageSharp needs a Six Labors license key to build in Release.** Six Labors forbids publishing it: never commit `sixlabors.lic` or the key, never pass it as a Docker build arg, and never copy it into a build context. Locally it is the gitignored `keepIT/keepITCore/sixlabors.lic`; CI reads the `SIXLABORS_LICENSE_KEY` secret (Actions *and* Dependabot); Docker builds take it as the BuildKit secret `sixlabors_license`. See ARCHITECTURE.md → Processing (ImageSharp).
- **Migrations are Postgres-authoritative** (design-time factory targets Npgsql). After changing an EF entity, add a migration (`DatabaseTests` fails until you do). Never edit, fold or delete a migration that has shipped: every 1.x server must upgrade any 1.x database. They were folded once, before 1.0, which is why a database from before 1.0 needs a clean start (see ARCHITECTURE.md → Database initialization). The **SQLite DB uses `EnsureCreated`, not migrations** — which does nothing to an existing file, so `Infrastructure/SqliteSchemaReconciler.cs` adds the tables, columns and indexes an older file is missing at startup (see ARCHITECTURE.md). Entity changes therefore land on an existing `App_Data/keepit.db` without deleting it. `App_Data/` is user data (gitignored) — never commit it.

## Common commands

```bash
dotnet run --project keepIT/keepITCore             # API on http://localhost:5025 (Scalar UI at /scalar/v1 in Development)
dotnet ef migrations add <Name> --project keepIT/keepITCore
dotnet ef database update --project keepIT/keepITCore
dotnet test keepIT/keepITCore.slnx                 # API tests (in-process, throwaway SQLite data roots)
bash scripts/test-postgres.sh                      # the same tests on Postgres 17 in Docker (needs Docker)
bash deploy/smoke-test.sh http://localhost:8080    # end to end through the proxy (SMOKE_SKIP_SPA=1 for a bare API)
cd web && npm run dev                              # Vite on :5173, proxies /api to :5025
cd web && npm run generate:api                     # regenerate typed client (backend must be running on :5025)
cd web && npm test                                 # web unit tests (Vitest, no browser)
cd web && npm run test:e2e                         # browser smoke test on a running keepIT (KEEPIT_URL, default :8080; once: npx playwright install chromium)
# Android: ./gradlew.bat on Windows, ./gradlew on Linux/macOS
cd app && ./gradlew.bat :app:compileDebugKotlin    # compile-check the Android app
cd app && ./gradlew.bat :app:assembleDebug         # build a debug APK
cd app && ./gradlew.bat :app:testMinifiedUnitTest  # JVM unit tests (only unit-test task; see Testing)
cd app && ./gradlew.bat :app:assembleRelease       # release APK + verifyReleaseKeepRules
cd app && ./gradlew.bat :app:connectedMinifiedAndroidTest   # smoke tests on a device/emulator
docker compose up --build                          # full stack
```
