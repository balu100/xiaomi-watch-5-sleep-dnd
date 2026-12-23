# Mi Watch Bridge — sleep/DND diagnostic integration

Auto Sleep DND enables monitoring and automation together. Standalone diagnostic-only monitoring and manual DND tests are available in Developer tools (tap the title seven times in succession).
On the upstream integration branch the two foreground services start independently. The Sleep service stays in the app process, and can briefly continue without monitoring while its existing failure-only cleanup budget is active. See [integration notes and watch test matrix](docs/upstream-v1.1.0-integration.md).
Sleep monitoring is opt-in; the existing complication toggle retains its default.

## Build and test

On Windows, with JDK/Android SDK configured for the existing Gradle project:

    .\gradlew.bat :app:assembleDebug
    adb -s <watch-serial> install -r app\build\outputs\apk\debug\app-debug.apk
    adb -s <watch-serial> shell am start -n com.lindepuu.mibridge.sleepdnd/com.lindepuu.mibridge.presentation.MainActivity

Both build variants use application ID `com.lindepuu.mibridge.sleepdnd` to avoid overwriting the upstream signed APK.
Disable the upstream bridge (using its toggle) before testing the combined app, and stop the standalone probe.
Grant notifications if desired. For a read-only test, reveal Developer tools and enable **Sleep diagnostics** with automation off. For an automation test, use **Auto Sleep DND**. In the debug build, scroll to the separate **Developer: Sleep logs** switch at the bottom, enable capture, and return to the watch face. This persisted opt-in defaults to off. The release (non-debuggable) build cannot enable it.

With ADB connected to the watch, collect the existing files using read-only commands. For PowerShell, omit the `-s <watch-serial>` option if only the watch is connected:

    adb -s <watch-serial> logcat -d -s SleepDND:I
    adb -s <watch-serial> shell dumpsys activity services com.lindepuu.mibridge.sleepdnd
    adb -s <watch-serial> shell dumpsys activity exit-info com.lindepuu.mibridge.sleepdnd

    $pkg = "com.lindepuu.mibridge.sleepdnd"
    $dir = "/data/user_de/0/$pkg/no_backup"
    foreach ($name in @("sleep-transitions.previous.log", "sleep-transitions.log", "sleep-events.previous.log", "sleep-events.log")) {
        adb shell run-as $pkg cat "$dir/$name" | Set-Content -Encoding utf8 -Path $name
    }

If a file does not exist yet, no rotation or capture in that category has created it. A zero-byte export of that file is expected; it does not show that the service is broken.

- `sleep-transitions.log` and `sleep-transitions.previous.log`: independent 64 KiB each timeline for accepted transitions, DND requests/readbacks, service lifecycle, subscription acknowledgements and recovery decisions.
- `sleep-events.log` and `sleep-events.previous.log`: 16 KiB each raw diagnostic buffer. Existing files from earlier releases may still contain their old mixed-format records. Repeated identical raw reports are represented by a first report and additional-count summaries with monotonic first/last timestamps. Summaries flush on a different payload, a critical event, turning logging off, or a further callback after the count/time threshold. There is no timer, and an abrupt kill can lose the final in-memory count.
- New records include UTC wall time, elapsed realtime, app version and PID. Subscription generations tie initial versus subsequent reports and disconnects to their attempts. Durations/scores are diagnostic payload only; no extra measurements or reminders are requested.
- Disable capture after exporting. Previously recorded files remain on the device until rotation or app-data removal. While off the Sleep subsystem writes neither its optional local logs nor optional `SleepDND` logcat entries; rare operational service/IPC warnings and independent Bridge logs may still appear. Monitoring, DND and ownership persistence are unaffected. No new polling, timer, sensor request, wakeup alarm or acquired wakelock is introduced.
- Treat logs as private health data. Wireless debugging can be turned off overnight.

The initial callback after every subscription may be cached; subsequent events are not assumed fresh without testing.

Check that the service remains foreground with either feature enabled, that the complication bridge still works,
and that disabling sleep monitoring unsubscribes topic 5 without interrupting the bridge.
After collecting real sleep/wake transitions, automated DND behavior can be validated separately.

## Manual DND test (Android 15+)

Open the app, disable automation, grant notification policy access, tap the title seven times, and scroll to **DND test (manual)**. Test ON and OFF.
If the watch has no DND access settings activity, the ADB test setup is:

    adb -s <watch-serial> shell cmd notification allow_dnd com.lindepuu.mibridge.sleepdnd

With other DND rules inactive, verify the global effective state after pressing each button:

    adb -s <watch-serial> shell settings get global zen_mode

ON should yield 1 (priority), OFF should yield 0 (all). Check actual notification vibration and the native icon.
Also test manual/native DND already active: press app ON then app OFF; the manual rule should remain active.
The app uses the modern implicit automatic Zen rule API, inherits the existing priority policy,
and does not change global policy. Always press Test DND OFF after testing.
To revoke the test permission after turning the test off:

    adb -s <watch-serial> shell cmd notification disallow_dnd com.lindepuu.mibridge.sleepdnd

With automation disabled, neither sleep events nor service startup activate DND. Startup may release a previously owned automatic rule.

Rollback: disable the test app's toggles or uninstall only com.lindepuu.mibridge.sleepdnd, then re-enable the upstream bridge.
Both build variants now retain the separate fork package ID; do not replace the upstream installation. A differently signed APK cannot update an existing installation. Preserve the local keystore and export logs before uninstalling.

## Expanded diagnostics

Topic 5 records include `sleepTime`, `sleepQualityScore`, and `evaluation` in addition to `sleepState`. Values are raw firmware fields; a subsequent callback is not proof of a new physiological sleep transition. The existing callback registration also observes `DailyRemind: type=... sleeping=...` when delivered, without any extra subscription or configuration change. DailyRemind is a health reminder, not a proven sleep transition stream. Monitoring without the automation toggle remains read-only. Compare payloads during awake use and actual sleep/wake transitions.

## Independent Wear OS Health Services probe (debug only)

The AndroidX Health Services client is a debug-only dependency. The probe does not alter DND or the existing Xiaomi subscriber. It queries advertised user activity capabilities first, and registers an activity-state-only PassiveListenerService only with explicit start, ASLEEP support, and activity-recognition permission. No sensor data types or goals are requested. Whether the firmware supports this state and whether it uses Xiaomi's same detector must be tested on-device.

    adb -s <watch-serial> shell am start -n com.lindepuu.mibridge.sleepdnd/com.lindepuu.mibridge.debug.WhsProbeActivity
    adb -s <watch-serial> shell run-as com.lindepuu.mibridge.sleepdnd cat /data/user_de/0/com.lindepuu.mibridge.sleepdnd/no_backup/whs-sleep-events.log

If ASLEEP_SUPPORTED=true, grant permission and explicitly start:

    adb -s <watch-serial> shell pm grant com.lindepuu.mibridge.sleepdnd android.permission.ACTIVITY_RECOGNITION
    adb -s <watch-serial> shell am start -n com.lindepuu.mibridge.sleepdnd/com.lindepuu.mibridge.debug.WhsProbeActivity --es command start

Wait for the registration result, return to watch face, then compare the two persistent logs. Each WHS state event includes the platform state-change timestamp as well as receipt timestamp. Stop after testing:

    adb -s <watch-serial> shell am start -n com.lindepuu.mibridge.sleepdnd/com.lindepuu.mibridge.debug.WhsProbeActivity --es command stop

The probe intentionally does not auto-register at boot. Release manifest and runtime dependency set remain unchanged.

## Current milestone

First overnight test (2026-12-15): state 5 and 4 both reached the subscriber, interleaved with ambiguous 3 and duplicate 4. The transition times matched the user's actual sleep/wake times. Alpha.2 implements opt-in automation; validate it on-device, including missing events and reconnects. Check the Xiaomi-side binding with `adb shell dumpsys activity services com.xiaomi.miwear.healthservices`. Enable Developer: Sleep logs before the test; compare the current and rotated raw and transition logs after waking. Never use state 3 or statistics validity alone as a transition trigger.

## Alpha.2 automation test

With native manual/scheduled DND off for isolation, grant notification policy access, then enable **Auto Sleep DND**. The monitor is enabled automatically. Verify the initial cached callback does not turn DND on. Leave the watch connected to its native health service, disconnect ADB, and sleep normally. Check the actual vibration and effective Zen mode on waking. Export the log; expect Accepted sleep transition: ASLEEP (5), Auto DND: ON requested, then AWAKE (4) and OFF requested. Interleaved 3 and duplicate 4/5 should not change automation. Test native DND already active as a separate case, and disable automation while its rule is active. No global Zen policy is changed. The 12h non-wakeup expiry is best effort, not a hard deadline; force-stop or denied policy access can prevent cleanup. Turn off the app rule manually if needed. Do not rely on this alpha for critical notifications.

Standalone filter regression test (JDK only, from repository root):

    javac -d build/fsm-test app/src/main/java/com/lindepuu/mibridge/sleep/SleepStateFilter.java tests/SleepStateFilterTest.java
    java -cp build/fsm-test com.lindepuu.mibridge.sleep.SleepStateFilterTest

This test does not execute Android Binder, AlarmManager or Zen APIs.

## Alpha.3 failure and battery validation

- Failed app-rule OFF remains marked as cleanup pending. One duplicate wake can retry immediately; failure-only non-wakeup alarms use 1/5/30-minute backoff. After the budget, screen events can retry while the Sleep service remains enabled or, on the upstream integration branch, while Bridge is enabled and the cleanup deadline is due. App/boot events or manual cleanup remain available. A revoked permission or force-stop can still block cleanup.
- An initial 5 or a pre-acknowledgment callback is still ignored. A duplicate 5 retries only a known pre-request failure once; never after a submitted ON, a timeout or manual override.
- The subscription watchdog marks an IPC stall after 30 seconds of awake time; it does not cancel a synchronous Binder call. No more subscription operations are queued while the worker is blocked.
- The Alpha.3 test used forced complication refreshes. The v1.1.0 integration deliberately removes the per-source broadcasts; see [integration acceptance checks](docs/upstream-v1.1.0-integration.md) for stale complications and reconnect cases.

Run the pure Java tests (from repository root):

    javac -d build/fsm-test app/src/main/java/com/lindepuu/mibridge/sleep/SleepStateFilter.java app/src/main/java/com/lindepuu/mibridge/sleep/DndRetryPolicy.java tests/SleepStateFilterTest.java tests/DndRetryPolicyTest.java
    java -cp build/fsm-test com.lindepuu.mibridge.sleep.SleepStateFilterTest
    java -cp build/fsm-test com.lindepuu.mibridge.sleep.DndRetryPolicyTest

For battery comparison, unplug the charger, record time/level and full batterystats without resetting them. Repeat matched unplugged intervals with both modules enabled, complication-only, and both disabled. Compare percentage-point loss per hour, UID CPU/wakelock data, and system/Xiaomi process attribution. Do not equate app UID estimates with total incremental drain. Charging, screen usage, wireless debugging and health settings must be comparable. Charge counter may be unavailable on this firmware.

## Alpha.4 readback validation

Use Check DND status to compare App rule (ACTIVE/INACTIVE/UNKNOWN) with Global DND. Expect INACTIVE before sleep, then ON requested and ON readback: ACTIVE at state 5; OFF requested and OFF readback: INACTIVE at state 4. The readback is immediate and does not guarantee effective notification behavior or eventual platform state. UNKNOWN is not a confirmed OFF or ON. If the readback is ACTIVE after OFF, the existing bounded cleanup retry is used. ON mismatch is logged, not reasserted, to preserve user control. Verify both transitions independently using dumpsys notification and actual vibration behavior. A missing source timestamp still limits freshness; a permanently stuck Binder transaction is not forcibly canceled. If an earlier cleanup is still pending at a fresh sleep event, automation intentionally skips ON rather than reassert after delayed cleanup.

## Alpha.5 cleanup confirmation and lost alarm recovery

- Before overnight automation, check the app rule readback while OFF. It should report INACTIVE, not UNKNOWN. For a stronger device check, disable automation, use Test DND ON/OFF and Check DND status, and compare with dumpsys notification. Re-enable automation only after OFF.
- UNKNOWN and ACTIVE after an OFF request both retain ownership and enter the bounded cleanup path; only INACTIVE clears ownership. A persistently unavailable API may prevent future automatic ON even when the rule is actually inactive. Do not equate global DND OFF with app-rule confirmation.
- Simulate cancellation of a pending cleanup alarm during process restart/update: startup recovery must re-arm at the original deadline, not increment the failure count. If overdue, attempt OFF now. If the automatic retry budget was exhausted, do not schedule another automatic retry; screen events (when the Sleep or Bridge screen listener is active), app/boot events and explicit cleanup remain recovery opportunities.
- Reboot still attempts immediate cleanup rather than trusting a previous boot's elapsedRealtime deadline.

## Alpha.6 rule deletion and reboot recovery

- If a previously observed implicit rule is deleted while automatically active, a successful owned-rule listing without that ID (ABSENT_OR_HIDDEN) allows cleanup to finish. A visible rule with UNKNOWN state, a failed query, or absence without prior visibility must retain the marker. This relies on the firmware implementing the public owned-rule listing consistently; verify on device before treating it as definitive.
- Startup recovery compares the stored BOOT_COUNT to the current count. Different/missing counts immediately attempt OFF; a same-boot pending retry restores its original deadline. A failure records the current boot and keeps the existing bounded retry count. No new periodic work.

## Alpha.7 UI regression checklist

- Fresh install: two primary switches on supported Android; missing DND access shows grant action, enabling without permission opens settings without silently enabling automation. Grant access, return, explicitly enable; both monitor and automation are enabled. Disabling turns both off, leaves complication preference unchanged and releases only the app rule.
- Complication-only and sleep-only configurations: independent switches; Unfreeze only visible for the enabled bridge. With both off, no foreground service should be required.
- Seven title taps reveal raw sleep diagnostics and manual DND tests; hide again by title or button. Monitor-only switch is disabled while automation is enabled. Existing diagnostic-only preference stays visible and can be stopped from the main screen.
- Check permission changes and rule status when returning to the app or while it is visible; no UI readback polling. Recovery pending is visible even with automatic mode off and Retry cleanup is available when access is granted.
- Verify rotation/activity recreation, permission settings cancellation, and on-device rendering on the round screen. The first overnight trace now verifies successful app-rule readback in normal operation (see result below). Full UI and actual notification behavior remain separate device checks.

## First overnight automation result (2026-12-16)

The persistent device log recorded four complete sleep/wake cycles, with four ACTIVE ON readbacks and four INACTIVE OFF readbacks. No cleanup failure or reconnect was recorded during the observed overnight interval. Ambiguous state 3 and duplicate state 4 did not cause additional accepted transitions. Callback-to-readback timing was approximately 18–105 ms.

**Pass:** native callback delivery, state filtering, automatic app-rule ON/OFF, repeated sleep/wake cycles and readable implicit-rule state on this watch.

**Still to verify:** multiple additional nights, exact detector timing against a reference, actual notification/vibration behavior, manual override and failure-path recovery on-device, full round-screen UI regression, and matched battery drain comparisons. The intermittent complication refresh report remains unresolved; collect binding and callback evidence before toggling features or using Unfreeze if it recurs.

See [the public-safe evidence summary](findings.md#11-overnight-automatic-dnd-validation-2026-12-16). Keep raw personal logs private.
