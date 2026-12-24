# HK9 Watch – custom app for the HK9 Ultra 2 (v2.5)

An Android app that replaces WearFit Pro for the everyday features: no account, no ads, no cloud.

## Features

| Tab | What it does |
| --- | --- |
| Today | Morning report (5–12 h: last night's sleep, yesterday's steps, overnight heart rate, weather, watch battery), activity rings (steps, distance, energy), hourly steps, heart / oxygen / pressure / battery tiles, Trends (this week vs the 4 weeks before), streaks & awards, weather, quick actions. **Edit Today** lets you show, hide and reorder every card |
| Health | Day, week and month charts for activity, heart rate, blood oxygen and blood pressure, day-by-day browsing (all readings stay saved on the phone), measure now, CSV export |
| Faces | Built-in face switcher (experimental) and a face studio: your photo, 3 layouts, 5 colours, real 410 × 494 preview. Experimental: send your design, or install a face or app file made for your watch type |
| Device | Big live watch preview showing your face design, battery with estimated time left, Alerts / Faces / Alarms / Weather shortcuts, quick toggles, Weather on the watch, Display & health, Camera, Contacts, Notifications, Calls & audio (watch or phone, with a Bluetooth shortcut), Alarms, Reminders & quiet hours, Profile & goals, Tools & log |
| Settings | 4 themes (Follow phone, Dark sporty, Clean light, AMOLED) and 5 accents, battery saver, sync interval, units, permissions check, backup and restore, delete history, about |

Battery saver refreshes less often; the Bluetooth link stays at normal speed. A watchdog reconnects if the watch goes silent.
When pairing, tap Connect / ✓ on the watch – the app shows a reminder until the watch answers.

The watch's music buttons (play/pause, next, previous) control music on the phone.

## What's new in 2.5

- **Your history is kept.** Readings and sleep older than 60 days are no longer deleted, and there is no limit on their number.
  The phone also keeps the previous version of each file, so a crash or a damaged file can't wipe your history.
- **Backup and restore** (Settings → Data): one file with all readings, sleep and settings, saved where you choose and
  read back to check it. Restoring only adds what is missing. The file isn't locked with a password.
- **Google's phone backup leaves this app out**, so health data doesn't go to the cloud by itself.
- **Sleep in the Morning report.**
- **Follow Do Not Disturb** (Device → Notifications, on by default): the watch only gets notifications the phone lets through. Calls still show.
- **App icons** for Telegram, Gmail, Snapchat, TikTok and WhatsApp Business. A watch that doesn't know an icon shows nothing,
  so test each one first and then switch it on.
- **Camera** (Device → Camera): a viewfinder with front and back camera and flash; the button on the watch takes the photo.
  Photos go to the gallery, in Pictures/HK9 Watch.
- **Blood pressure from the phone:** start a measurement in Health → Pressure.
- **Contacts on the watch** (Device): send up to 8 people and an SOS contact. This may replace the contacts already on the watch.
- **Drink reminder** (Device → Reminders), and music volume set on the watch now changes the phone's volume.
- These watch commands come from related watches and aren't tried on the HK9 yet: contacts, drink reminder, pressure start, volume.
- **The right time when travelling:** the watch's clock follows time zone and summer time changes by itself, and
  readings taken before the change keep their real time.

## What's new in 2.4

- **Safer "not worn" check.** The 2.3 rule could hide a real, steady sleeping pulse. Now it needs at least 8 identical
  heart readings over 90 minutes with no steps, never counts recorded sleep or unusual values, and never hides
  oxygen or blood pressure. Heart readings it leaves out of charts stay in the readings list, marked "Not worn?".
- **Later readings from the same hour are kept** (before, they were dropped as doubles).
- **Table test** (Device → Table test): a 30-minute test with the watch on a table, with a short result to send.
- **Charging times are remembered**, so charger readings stay marked when they sync after unplugging.
- **Better charts:** tap or slide to read a value, both blood-pressure numbers, and your usual range (after 7 days of readings).
- **Home-screen widget:** steps, heart rate, sleep and watch battery.
- **Health Connect** (Settings → Data, off by default): copies readings so other health apps you allow can use them.
  Write only. Health Connect refuses some extreme values (such as pressure above 200); they always stay in this app.
- Tools & log shows the **watch type**, needed before own watch faces can be tried.

## What's new in 2.3

- **Every oxygen and blood-pressure reading is saved** – also ones measured on the watch itself and ones
  that arrive inside the combined health message (before, some were only shown, never saved).
- **Charger readings are kept, not thrown away.** They're saved with an "on charger" mark, left out of the
  charts, and listed in the CSV export (`on_charger` column). The battery is checked before each sync so
  the app knows if the watch is on the charger.
- **"Waiting for you" when the watch isn't worn.** If the watch reports the same heart value again and
  again with no steps (lying on a table), the Today tiles pause and those readings are left out of the
  charts. First version – it will be tuned with your watch-on-table test log.
- **Real 60-day history.** The old 5,000-reading limit cut history to about two weeks.
- **Colour labels** (Normal / Low / High …) on heart rate, oxygen and pressure, on Today and in the
  readings list. Labels only describe a value – nothing is ever hidden for being unusual.
- **Light theme fix:** the status bar and navigation bar icons are now visible on the light theme.
- **Safer updates:** downloads only from GitHub over HTTPS, size check, and the app checks the file is
  this app, newer, and signed with the same key before the installer opens.
- **Cleaner "Send log":** message texts, caller names, phone numbers, e-mails, Bluetooth addresses and
  your weather city are removed before anything goes to the public GitHub page.

All the "Hide…" filtering can be switched off in Settings → Data to see every raw value.
Nothing is ever deleted by these filters.

## Build the APK (Windows)

1. Install **Android Studio** from https://developer.android.com/studio (defaults are fine).
2. Unzip this folder, start Android Studio → **Open** → choose the `HK9WatchApp` folder.
3. Wait for "Gradle sync" to finish (first time downloads a few hundred MB).
4. **Build → Build App Bundle(s) / APK(s) → Build APK(s)**.
5. Click **locate** when it finishes: `app\build\outputs\apk\debug\app-debug.apk`.

Yellow warnings are normal. Only red errors stop the build – screenshot them and send to Claude.

Tests: `./gradlew testDebugUnitTest`

## Install on the phone

1. Copy `app-debug.apk` to the phone and open it (allow "Install unknown apps").
2. In **WearFit Pro**: unbind the watch and force-stop the app. Remove the watch from the
   phone's Bluetooth list. Only one app can talk to the watch at a time.
3. Open **HK9 Watch**, allow the permissions, tap **Scan**, pick the entry **without "Call"**.
4. On the Watch tab tap **Allow** under "Keep the connection alive".
5. In Alerts, tap **Allow notification access**.

## Troubleshooting

| Problem | Try |
| --- | --- |
| Watch not in the scan list | WearFit Pro still connected – force-stop it; turn Bluetooth off/on |
| Connects, then nothing works | Tools → Pair as "Already bound", Disconnect/Connect. Still nothing: turn the handshake off |
| "Wearfit service not found" | Tools → Services → Share log, send to Claude |
| Wrong year after Set time | Tools → turn off "Send full year", sync again |
| Keeps disconnecting | Watch tab → Allow (battery), and keep the watch near the phone |
| Anything else | Tools → **Share log** and send it to Claude |

## Not included (yet)

The watch has no Wi-Fi, SIM or GPS; online features come from the phone over Bluetooth.
- Weather: exists on WearFit watches (current, forecast, min/max via 0x88, city, pressure/UV),
  but the byte layouts aren't public. Not added, to avoid sending bad data.
- ChatGPT assistant, app market, AI watch faces: proprietary WearFit Pro server traffic.
- Your own layout and digits on SiFli-type watches: your photo goes behind a ready-made face.
- Sport modes, brightness/vibration, now-playing song title: no public commands found.
Unknown messages from the watch are marked ★ UNKNOWN in the log so they can be added later.

## Protocol sources (no code copied)

- github.com/andrewr8712/hk11-custom-watchfaces – WF watch face file and how it is sent (proven on an HK11 PRO-A)
- github.com/VeriBotOfficial/Plum-Watch – research notes: SiFli packages, camera messages
- github.com/milcorix/wearfit-pro-ble – WearFit Pro handshake, heartbeat, device info, health frames
- github.com/fbiego/dt78 – WearFit 2.0 commands (settings, battery, health, music, notification icons)
- Gadgetbridge Makibes HR3 / WearFit documentation – frame format, fitness sync
