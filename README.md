<p align="center"><img src="web/public/keepit-icon.svg" width="72" height="72" alt=""></p>

<div align="center">

# keepIT

**Self-hosted notes and checklists for the web and Android.**

[Run the server](#quick-start) · [Get the Android app](#get-it) · [Use Android offline](#no-server-use-it-standalone)

<picture>
  <source media="(max-width: 600px)" srcset="images/readme/cover-mobile.webp">
  <img src="images/readme/cover-desktop.webp" alt="The same pinned notes on two screens. The browser shows the light notes board, and the Android phone shows the board in dark mode." width="100%">
</picture>

[![Docker](https://img.shields.io/badge/Docker-ready-2496ED?logo=docker&logoColor=white)](https://hub.docker.com/r/richy1989/keepit)
[![Android](https://img.shields.io/badge/Android-app-3DDC84?logo=android&logoColor=white)](#the-android-app)
[![License: MIT](https://img.shields.io/badge/License-MIT-green)](LICENSE)

</div>

Notes, checklists, lists, reminders and sharing in a fast web app and a native Android client,
syncing live across your devices. It all runs on your own server: no cloud account, no
subscription. Just want notes on your phone? The Android app also works on its own, with no server
at all.

## Features

- 📝 **Notes and checklists** with rich text and photos.
- 🎙️ **Voice notes**, recorded on Android (even offline) and played anywhere.
- 🗂️ **Lists, pins, search** and one-time or recurring **reminders**.
- 👥 **Live sharing**: let others view or edit a note.
- 🌐 **Public links** for people without an account, with an optional password and expiry.
- 📱 **Offline Android app** with a home-screen widget, with or without a server.
- 🔒 **Your data** stays on your server or phone. Export and restore it as a ZIP.

[Watch the keepIT demo](docs/video/keepit-promo-readme.mp4)

<p align="center">
  <a href="images/web-editor-light.png"><img src="images/web-editor-light.png" alt="Garden visitors open in light mode, with a hummingbird photo and a voice recording" width="390"></a>
  <a href="images/web-editor-dark.png"><img src="images/web-editor-dark.png" alt="Weekend in Puglia open in dark mode, with photos from the trip" width="390"></a>
</p>
<p align="center">
  <img src="images/readme/android-notes.webp" alt="Pinned notes in dark mode on Android, and a light note with a hummingbird photo and a voice recording" width="390">
  <img src="images/readme/android-checklist-widget.webp" alt="Two Android screens showing the shared Lisbon trip checklist and the keepIT home-screen widget" width="390">
</p>

## Quick start

One command, no database to set up:

```bash
docker run -d \
  --name keepit \
  -p 8080:80 \
  -v keepit-data:/data \
  -e Jwt__Key="your-random-secret-at-least-32-chars" \
  richy1989/keepit:latest
```

Open **http://localhost:8080** and create your account.

- **`Jwt__Key`** keeps sign-ins secure: any random string of 32+ characters, the same across restarts.
- **Your data** lives in the `keepit-data` volume. Back it up ([how](FAQ.md#how-do-i-back-up-the-whole-server)).
- **Close sign-up** once your accounts exist: `-e App__AllowRegistration=false`.

To update, pull the new image and start the container again; your data comes along. What's new is
in the **[CHANGELOG](CHANGELOG.md)**. Reverse proxies, HTTPS, email and anything not working are
in the **[FAQ](FAQ.md)**. On Unraid, use the template in
[`deploy/keepit.unraid.xml`](deploy/keepit.unraid.xml).

<details>
<summary><strong>Docker Compose, with PostgreSQL</strong></summary>

App, web server and PostgreSQL, built from a clone of this repo (which needs an ImageSharp license
key, see **Build the image yourself**):

```bash
cp .env.example .env          # set JWT_KEY (32+ chars), optionally POSTGRES_PASSWORD
docker compose up -d --build
```

</details>

<details>
<summary><strong>PostgreSQL with the single container</strong></summary>

Add `-e POSTGRES_HOST=<host> -e POSTGRES_PASSWORD=<pass>` to the command above (port, database and
user default to `5432`/`keepit`/`keepit`), or give a full connection string with
`-e "ConnectionStrings__Postgres=Host=<host>;Port=5432;Database=keepit;Username=keepit;Password=<pass>"`.

</details>

<details>
<summary><strong>Build the image yourself</strong></summary>

keepIT processes photos with [ImageSharp](https://sixlabors.com/products/imagesharp/), whose build
needs a Six Labors license key, free for hobbyists and open-source projects
([apply here](https://licensing.sixlabors.com)). Save it as `keepIT/keepITCore/sixlabors.lic` and
never publish it. Pulling the ready-made image needs no key.

```bash
docker build -f deploy/Dockerfile --secret id=sixlabors_license,src=keepIT/keepITCore/sixlabors.lic \
  -t keepit:local .
```

</details>

<details>
<summary><strong>All settings</strong></summary>

| Variable | Default | Description |
| --- | --- | --- |
| `Jwt__Key` | *(required)* | Random secret, 32+ chars, that keeps sign-ins secure. |
| `JWT_KEY` | *(none)* | Compose only: the `.env` value passed through as `Jwt__Key`. |
| `ConnectionStrings__Postgres` | *(built-in SQLite)* | Full Postgres connection string. Takes precedence over `POSTGRES_*`. |
| `POSTGRES_HOST` | *(none)* | Setting it switches to Postgres, built from the `POSTGRES_*` variables. |
| `POSTGRES_PORT` / `POSTGRES_DB` / `POSTGRES_USER` | `5432` / `keepit` / `keepit` | Postgres port, database and user. |
| `POSTGRES_PASSWORD` | `keepit` | Postgres password (Compose uses it for the database too). |
| `App__AllowRegistration` | `true` | Whether new accounts may be created. |
| `App__DataRoot` | `./App_Data` | Folder for the database, security keys and media. |
| `App__ForwardedProxyHops` | `1` | Reverse-proxy hops in front of the app: `2` with another proxy (e.g. Traefik) in front. |
| `App__Media__MaxImagePixels` | `100000000` | Largest image a note takes, in pixels. Lower it on a server with little memory. |
| `App__Media__MaxBytesPerUser` | `5368709120` | Space for one account's images and voice notes, in bytes (5 GiB). `0`: no limit. |
| `App__Media__MinFreeDiskBytes` | `536870912` | Uploads must leave this many bytes free on the disk (512 MiB). `0`: off. |
| `App__PublicBaseUrl` | *(none)* | The address users open keepIT at, e.g. `https://notes.example.com`. Needed for reset emails; public links use it too. |
| `App__WelcomeNote` | `true` | Whether a new account starts with a welcome note. |
| `Email__SmtpHost` | *(none)* | SMTP server for password-reset emails (needs `App__PublicBaseUrl`). Without it, reset links go to the server log. |
| `Email__From` | *(none)* | From address, e.g. `keepIT <no-reply@example.com>`. Required with SMTP. |
| `Email__SmtpUsername` / `Email__SmtpPassword` | *(none)* | SMTP login. Leave both empty for an unauthenticated relay. |
| `Email__SmtpPort` | `587` | `587` for STARTTLS, `465` for implicit TLS (with `Email__UseStartTls=false`). |
| `Email__UseStartTls` | `true` | `true` = STARTTLS, `false` = implicit TLS. |
| `Email__AllowUnencrypted` | `false` | Lets mail go out unencrypted when the server offers no STARTTLS. Only for a relay on a network you trust. |
| `Auth__RefreshCookie__Secure` | `true` (Compose) / `false` (single container) | HTTPS-only sign-in cookie even on plain HTTP. `false` lets a LAN address stay signed in. |
| `Jwt__AccessTokenMinutes` / `Jwt__RefreshTokenDays` | `15` / `14` | How long sign-in tokens last. |
| `TZ` | `UTC` | Time zone for reminders from devices that don't name theirs, e.g. `Europe/Vienna`. |
| `ASPNETCORE_ENVIRONMENT` | `Production` | `Development` for verbose logging and the API explorer at `/scalar/v1`. |

Compose reads only `JWT_KEY`, `POSTGRES_PASSWORD`, `REFRESH_COOKIE_SECURE`, `FORWARDED_PROXY_HOPS`,
`ALLOW_REGISTRATION` and `TZ` from `.env`.

</details>

## The Android app

Offline-first, live sync, reminders, sharing and a home-screen widget, with your own server or
without one.

### Get it

<a href="http://apps.obtainium.imranr.dev/redirect.html?r=obtainium://add/https://github.com/Richy1989/keepIT"><img src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png" alt="Get it on Obtainium" height="60"></a>
&nbsp;&nbsp;
<a href="https://f-droid.org/packages/org.hyperstarit.keepitapp/"><img src="https://fdroid.gitlab.io/artwork/badge/get-it-on.png" alt="Get it on F-Droid" height="60"></a>
&nbsp;&nbsp;
<a href="https://play.google.com/store/apps/details?id=org.hyperstarit.keepitapp"><img src="https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png" alt="Get it on Google Play" height="60"></a>

Or download the APK from the [latest release](https://github.com/Richy1989/keepIT/releases/latest).
Every source ships the same signed build, so you can switch between them without uninstalling.

### No server? Use it standalone

Tap **Use without a server** on the sign-in screen and everything stays on your phone. Sharing and
sync are off. Save a copy now and then under **Settings → Your data**. When you set up a server
later, **Settings → This phone only → Connect to a server** uploads it all.

Any 1.x app works with any 1.x server. Something that needs a newer server stays hidden until you
update it.

## Beta releases

Betas (`vX.Y.Z-beta.N`) come only where you ask for them:

- **Obtainium:** turn on **Include prereleases** for keepIT. Leave it on until the release after
  your beta is out, or Android won't install the older release over it.
- **Google Play:** join the [testers group](https://groups.google.com/g/keepit-tester), then tap
  **Become a tester** on the [testing page](https://play.google.com/apps/testing/org.hyperstarit.keepitapp).
- **Server:** `richy1989/keepit:beta`. Go back to `latest` once the release is out, never to an
  older version.

F-Droid never carries betas.

## For developers

The design and the reasoning behind it are in **[`ARCHITECTURE.md`](ARCHITECTURE.md)**: an
ASP.NET Core (.NET 10) API with SignalR, a React 19 web app and a Kotlin/Compose Android app.

With the .NET 10 SDK and Node.js 22+:

```bash
bash deploy/run-dev.sh        # Windows: ./deploy/run-dev.ps1
```

That serves the web app on **http://localhost:5173** and the API on **http://localhost:5025**,
signed in as `test@test.com` / `Test1234#1234`. The Android app: open `app/` in Android Studio, or
`cd app && ./gradlew :app:installDebug`. From the emulator your machine is `http://10.0.2.2:5025`.

## Support

Check the **[FAQ](FAQ.md)** or [open an issue](https://github.com/Richy1989/keepIT/issues).

keepIT is free, with no accounts and no subscriptions. If it's useful to you and you'd like to say
thanks, you can buy me a coffee. Much appreciated, never expected.

<p align="center">
  <a href="https://buymeacoffee.com/spaceelephant"><img src="docs/bymeacoffee.png" alt="Buy Me A Coffee" height="60"></a>
</p>

keepIT collects nothing: no ads, analytics or trackers ([Privacy Policy](PRIVACY.md),
[Terms of Use](TERMS.md)). Released under the [MIT License](LICENSE). © 2026 Richard Leopold.

Google Play and the Google Play logo are trademarks of Google LLC.
