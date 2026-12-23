# Mi Watch Bridge — Xiaomi Watch 5 Automatic Sleep DND

> **Ultimate Edition preview branch:** Upstream Complication Bridge v1.1.0 runs in its own process; v1.1.1 UI fixes are integrated. The previous overnight test below predates this split. See the [integration notes and watch test matrix](docs/upstream-v1.1.0-integration.md) before considering installation.

Automatically enable **Do Not Disturb (DND) when you fall asleep and turn it off when you wake up**, using Xiaomi Watch 5's native sleep detection. Mi Watch Bridge also helps keep Xiaomi health and weather complications updating on custom Wear OS watch faces.

![Source version](https://img.shields.io/badge/source-0.1.0-blue)
![Platform](https://img.shields.io/badge/platform-Wear%20OS-blue)
![Root](https://img.shields.io/badge/root-not%20required-brightgreen)

[![Download APK](https://img.shields.io/badge/Download-APK-brightgreen?style=for-the-badge)](https://github.com/balu100/xiaomi-watch-5-sleep-dnd/releases)

[Releases](../../releases) · [Installation guide](docs/installation.md) · [Research findings](findings.md) · [Report an issue](../../issues)

> [!NOTE]
> **First overnight automation test passed (December 16, 2026):** four sleep/wake cycles, with all four ON and all four OFF requests confirmed by app-rule readback. Long-term reliability and battery impact remain under evaluation.

## Features

| Feature | Description |
| --- | --- |
| **Automatic Sleep DND** | Sleep detection-based DND automation instead of a fixed bedtime schedule. |
| **Complication Bridge** | Keeps Xiaomi's watch-face provider bound to help prevent frozen complications on custom Watch Face Format (WFF) faces. Supports 35 data sources, including steps, heart rate and weather. |

- Two independent switches: enable either feature or both.
- Runs directly on the watch without root, a continuously connected phone or an external automation app.
- Event-driven sleep monitoring, with no periodic sleep polling or additional sensor sampling.
- App-specific DND control designed to preserve separate manual and scheduled DND rules.

## Compatibility

| | Tested configuration |
| --- | --- |
| Device | Xiaomi Watch 5 (blenny) |
| Firmware | Global `OS3.0.3.70.WO61WMIXM` |
| OS | Android 16 (API 36), Wear OS |

Automatic DND requires Android 15 (API 35) or newer and notification policy access. Other Xiaomi Watch models, Redmi watches and firmware versions have not been validated.

## Installation

1. [Download the stable APK](https://github.com/balu100/xiaomi-watch-5-sleep-dnd/releases/latest) (want to try the latest development build? [Open the Ultimate alpha prerelease](https://github.com/balu100/xiaomi-watch-5-sleep-dnd/releases/tag/ultimate-alpha.2)).
2. Enable developer options and wireless debugging on your watch, then pair and connect with ADB.
3. Install the APK:

```bash
adb -s <watch-serial> install -r <downloaded-apk>
```

See the [installation guide](docs/installation.md) for pairing, permissions, signing, checksum verification and building from source.

If you already use the original Mi Complication Bridge, disable its bridge before enabling this one.

## Getting started

### Automatic Sleep DND

1. Open Mi Watch Bridge and grant DND access.
2. Enable **Auto Sleep DND**.
3. Use your watch normally. The app waits for a new native sleep event.

Turning the feature off stops sleep monitoring and requests deactivation of the app's own DND rule. If you only need automatic DND, leave Complication Bridge disabled.

### Complication Bridge

1. Enable **Complication Bridge**.
2. Select your custom WFF watch face with Xiaomi complications.
3. If updates remain frozen after enabling the Bridge or upgrading, switch to another watch face and back once.

Wireless debugging can be turned off after setup.

## How it works

The app subscribes to Xiaomi's native sleep events (MiHealthService, Topic 5). State `5` requests DND ON; state `4` requests OFF. Ambiguous state `3`, initial subscription snapshots and duplicate transitions do not trigger additional DND activation.

The features run in separate foreground services. Sleep monitoring stays in the app process and does not acquire a wakelock or schedule wakeup alarms. Recovery includes bounded cleanup retries and a best-effort 12-hour non-wakeup expiry, not a guaranteed shutdown deadline. Local diagnostic logs may contain health information; redact them before sharing.

## FAQ

**Can I automatically enable sleep mode or Bedtime Mode on Xiaomi Watch 5 without a schedule?**

If your goal is to silence notifications automatically based on detected sleep, Automatic Sleep DND is intended for that use case. It does not replace the entire Wear OS Bedtime Mode or change display settings and wrist gestures.

**Will DND turn off when I wake up?**

The app requests OFF for its own Zen rule when a native wake event is accepted. Other DND rules remain independent. Missed events, force-stop, permission revocation or unavailable rule readback can interfere with cleanup.

**How do I access diagnostics?**

In the debug build, scroll to **Developer: Sleep logs** and enable capture only when investigating a problem. It is off by default and changes neither monitoring nor DND. Tap the app title seven times to reveal the separate Developer tools, including standalone sleep monitoring, manual DND tests and rule status. See the [testing guide](SLEEP_DND_TEST.md) for exports and troubleshooting.

## Project status

| Component | Status |
| --- | --- |
| Native sleep/wake events | Observed across two overnight captures |
| Automatic Sleep DND | 4/4 ON and 4/4 OFF app-rule readbacks in one natural overnight automation test |
| Complication Bridge | Observed working; intermittent refresh issue remains under investigation |
| Battery impact | Not yet measured |
| Distribution | Debug-signed APKs; see [Releases](../../releases) for published builds |

The overnight callback-to-readback interval was approximately 18–105 ms, not the physiological sleep-detection latency. Effective notification suppression throughout sleep and detector accuracy have not been independently measured. Do not rely on this app for critical notifications.

## Documentation

- [Installation and build guide](docs/installation.md)
- [Technical findings and validation evidence](findings.md)
- [Sleep/DND testing and troubleshooting](SLEEP_DND_TEST.md)
- [Ultimate Edition test branch and acceptance plan](docs/ultimate-edition.md)
- [Complication bridge internals](docs/complication-bridge.md)
- [Changelog](CHANGELOG.md)

## Credits

Based on [Mi Complication Bridge](https://github.com/lindepuu/wearos-mi-complication-bridge) by [lindepuu](https://github.com/lindepuu). Mi Watch Bridge is an independent community project, not affiliated with Xiaomi or Google.
