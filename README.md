# HK9 Watch – custom app for the HK9 Ultra 2 (v2.0)

An Android app that replaces WearFit Pro for the everyday features: no account, no ads, no cloud.

## Features

| Tab | What it does |
| --- | --- |
| Today | Morning report (5–12 h: yesterday's steps, overnight heart rate, weather, watch battery), activity rings (steps, distance, energy), hourly steps, heart / oxygen / pressure / battery tiles, Trends (this week vs the 4 weeks before), streaks & awards, weather, quick actions. **Edit Today** lets you show, hide and reorder every card |
| Health | Day, week and month charts for activity, heart rate, blood oxygen and blood pressure, day-by-day browsing (60 days saved on the phone), measure now, CSV export |
| Faces | Built-in face switcher (experimental) and a face studio: your photo, 3 layouts, 5 colours, real 410 × 494 preview |
| Device | Big live watch preview showing your face design, battery with estimated time left, Alerts / Faces / Alarms / Weather shortcuts, quick toggles, Weather on the watch, Display & health, Camera remote, Notifications, Calls & audio (watch or phone, with a Bluetooth shortcut), Alarms, Reminders & quiet hours, Profile & goals, Tools & log |
| Settings | 4 themes (Follow phone, Dark sporty, Clean light, AMOLED) and 5 accents, battery saver, sync interval, units, permissions check, delete history, about |

Battery saver refreshes less often; the Bluetooth link stays at normal speed. A watchdog reconnects if the watch goes silent.
When pairing, tap Connect / ✓ on the watch – the app shows a reminder until the watch answers.

The watch's music buttons (play/pause, next, previous) control music on the phone.

## Build the APK (Windows)

1. Install **Android Studio** from https://developer.android.com/studio (defaults are fine).
2. Unzip this folder, start Android Studio → **Open** → choose the `HK9WatchApp` folder.
3. Wait for "Gradle sync" to finish (first time downloads a few hundred MB).
4. **Build → Build App Bundle(s) / APK(s) → Build APK(s)**.
5. Click **locate** when it finishes: `app\build\outputs\apk\debug\app-debug.apk`.

Yellow warnings are normal. Only red errors stop the build – screenshot them and send to Claude.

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
- Custom watch-face upload: only proven on the HK11 PRO-A; the app reads your screen size first.
- Contacts sync, sport modes, sleep details, brightness/vibration: commands not public.
Unknown messages from the watch are marked ★ UNKNOWN in the log so they can be added later.

## Protocol sources (no code copied)

- github.com/milcorix/wearfit-pro-ble – WearFit Pro handshake, heartbeat, device info, health frames
- github.com/fbiego/dt78 – WearFit 2.0 commands (settings, battery, health, music, notification icons)
- Gadgetbridge Makibes HR3 / WearFit documentation – frame format, fitness sync
