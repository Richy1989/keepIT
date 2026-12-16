# Screenshots

Every screenshot in the repo shows the same demo account: Anna Berger's, with a profile picture,
five lists and ten notes chosen to show photos, a voice note, checklists, a reminder, note
backgrounds and sharing.
The account is not kept anywhere. `seed-demo.sh` builds it on a fresh server, and the rest of this
folder takes the screenshots from it.

Retake them when notes, the menu, Settings or the About page look different from the pictures.
F-Droid reads `fastlane/metadata` from the release tag, so new ones must be on `main` before the tag.

| File | What it does |
|---|---|
| `seed-demo.sh` | Builds the demo account over the REST API. |
| `web-shots.cjs` | Takes the four web screenshots, dark and light (Playwright). |
| `readme-shots.cjs` | Frames the web and phone captures for the README and optionally exports three social graphics. |
| `adb-ui.py` | Taps, waits and captures on the emulator by the text on screen. |
| `finish.py` | Checks the new files and writes them where the repo keeps them. |

The web half is one command. Take the phone half with `adb-ui.py`, following the table in step 3.
The required swipes and launcher widget placement depend on the emulator's layout.

## The screenshots

| File | Shows | Used by |
|---|---|---|
| `images/web-notes-dark.png` | Web, dark: the notes | README dark mode panel |
| `images/web-notes-light.png` | Web, light: the notes | README opening image |
| `images/web-editor-dark.png` | Web, dark: "Weekend in Puglia" open | README |
| `images/web-editor-light.png` | Web, light: "Garden visitors" open | README |
| `images/screenshot_1.png` | A copy of `web-notes-dark.png` | Unraid template |
| `images/screenshot_phone.png` | A copy of phone `1.png` | Unraid template |
| `fastlane/…/phoneScreenshots/1.png` to `9.png` | The Android app, see below | F-Droid and Google Play; README shows 1, 3, 4, 7 |
| `fastlane/…/featureGraphic.png` | The banner | F-Droid (`docs/brand/README.md` has how) |

Web screenshots are 2880×1800 (a 1440×900 window at twice the density), phone ones are taken at
1080×2400. `finish.py` checks the input dimensions, exports opaque RGB images, and adds solid
margins to make the phone screenshots 1350×2400 (9:16). The README artwork removes the margins
before adding a phone frame. Play takes at most eight, so `9.png`
(About) is the one it goes without.

## 1. A server with the demo account

Build the single-container image **as the version the screenshots will ship with**: the web
footer and both About pages print it. From the repo root:

```bash
docker build --secret id=sixlabors_license,src=keepIT/keepITCore/sixlabors.lic \
    --build-arg VERSION=1.0.0 --build-arg COMMIT="$(git rev-parse --short HEAD)" \
    -f deploy/Dockerfile -t keepit-shots:local .
docker run -d --name keepit-shots -p 127.0.0.1:18080:80 \
    -e Jwt__Key="$(openssl rand -hex 32)" -e App__WelcomeNote=false keepit-shots:local
./scripts/screenshots/seed-demo.sh http://localhost:18080
```

The seed needs `curl`, `jq`, ImageMagick 7, `ffmpeg` and GNU `date` (on Windows: Git Bash or WSL),
and a server nobody has signed up on. `App__WelcomeNote=false` keeps the welcome note a new account
gets out of the screenshots. It ends by printing the notes in the order the grid shows
them. Sign in as `anna@example.com` / `Demo1234#demo`.

A card prints when its note was last changed (the time of day, while it is still that day), so
take the web and the phone screenshots from one run of the seed, on the day it ran.

## 2. Web

```bash
SHOTS="$(mktemp -d)"
node scripts/screenshots/web-shots.cjs http://localhost:18080 "$SHOTS/web"
```

It needs `npm ci` in `web/` and `npx playwright install chromium` there, as the browser smoke
test does.

## 3. Android

Build the `minified` variant, which is the release's R8 build with debug signing: it is what users
get, it installs without the release key, and it sits beside a released keepIT as its own app
(`org.hyperstarit.keepitapp.minified`). Give it the same version as the image:

```bash
(cd app && VERSION_NAME=1.0.0 VERSION_CODE=1000099 ./gradlew :app:assembleMinified)
```

Check `adb devices -l` first. Reuse a running 1080×2400 emulator if one is available, or start a
single instance of the Pixel 7a profile. The existing keepIT widget can be reused if its provider
is the minified app. Then:

```bash
P=org.hyperstarit.keepitapp.minified
adb install -r app/app/build/outputs/apk/minified/app-minified.apk
adb shell pm clear $P                                   # a signed-out app with no notes
adb shell pm grant $P android.permission.POST_NOTIFICATIONS
adb shell appops set $P SCHEDULE_EXACT_ALARM allow      # or Settings says reminders may arrive late
./scripts/screenshots/adb-ui.py demo on                 # 9:41, full Wi-Fi and battery
adb shell monkey -p $P -c android.intent.category.LAUNCHER 1
```

Sign in with the server URL `http://10.0.2.2:18080` (the emulator's name for the host's
localhost) and the demo account. Then take each screen with `adb-ui.py shot "$SHOTS/phone/N.png"`.
`adb-ui.py ls` lists what can be tapped by name; scroll with `adb shell input swipe`.

| File | Theme | Screen |
|---|---|---|
| `1.png` | Dark | The notes board with the four pinned notes. Tap Refresh first and wait for media to load. |
| `2.png` | Light | "Weekend in Puglia" open in the editor with both photos visible. |
| `3.png` | Dark | "Lisbon trip" open in the editor with its checklist and share indicator. |
| `4.png` | Light | "Garden visitors" open in the editor with its photo and voice recording. |
| `5.png` | Dark | Reminders with the upcoming Book club entry. |
| `6.png` | Dark | The drawer, with the list icons and the Settings gear next to the account. |
| `7.png` | Light | The launcher with the keepIT widget tall enough to show three notes. |
| `8.png` | Light | Settings with the Text size row visible. |
| `9.png` | Dark | Settings → About, showing the app icon and release version. |

Capture the dark screens together and then switch to Light. The app starts in Dim. Open the
drawer's footer gear to reach Settings → Theme.

What went wrong the last time:

- **A shield in the status bar** in spite of demo mode: the emulator's own notifications ("Set a
  screen lock"). Open the shade (`adb shell cmd statusbar expand-notifications`), tap "Clear all".
- **"Reminders may arrive late"** in Settings: the `appops` line above, then leave Settings and
  open it again.
- **The menu remembers where it was scrolled to**, so after opening Settings from it, scroll it
  back up before `6.png`.
- **Two "keepIT" entries in the widget picker** when a released keepIT is installed too, and the
  first is the other app's. After placing the widget, `adb shell dumpsys appwidget | grep provider=`
  must name `.minified`.
- **Dragging a widget** from the picker works with `adb shell input draganddrop`. Dragging one off
  the home screen again does not: hold it with `adb shell input motionevent DOWN x y`, wait a
  second, send a few `MOVE`s up to the "Remove" target at the top, then `UP` there.
- **Text far too large:** the emulator's font size had been left at 200 %. Check
  `adb shell settings get system font_scale` says 1.0 (`settings put system font_scale 1.0`).
- **Two Wi-Fi icons** in the status bar: run `adb-ui.py demo off`, then `demo on` again.
- **The widget picker's search** finds keepIT faster than scrolling: Browse → Search → "keep".
- **zsh does not split a variable into a command and its arguments**: call `adb-ui.py` by its path,
  not through `U="python3 …/adb-ui.py"`.
- **A portrait photo first in a note** fills the phone's whole first screen, because a card shows a
  photo at its own shape. The seed crops the Puglia note's first photo to 3:2 for that reason.

## 4. Into the repo

```bash
python scripts/screenshots/finish.py "$SHOTS"       # needs Pillow
node scripts/screenshots/readme-shots.cjs "$SHOTS/social"
python docs/brand/render_feature_graphic.py         # only if note cards or their colours changed
```

`finish.py` writes the web and phone files and the two Unraid copies, and takes one half alone
when `$SHOTS` holds only `web/` or only `phone/`. The README renderer checks that both screens
fit on the desktop and compact covers. The optional output path receives three social PNGs.
Check the README alt text against the new pictures and add a changelog entry under Deployment & Docs.

## 5. Clean up

```bash
./scripts/screenshots/adb-ui.py demo off
adb shell pm clear org.hyperstarit.keepitapp.minified
docker rm -fv keepit-shots && docker rmi keepit-shots:local
```

Remove the widget if you added it for this run. Shut down the capture emulator when it is no longer
in use.
