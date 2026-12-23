# Changelog

## Ultimate alpha.3 — 2026-12-23

- Add an explicit debug-build **Developer: Sleep logs** opt-in, off by default and independent of monitoring and DND.
- Retain state transitions, own-rule requests/readbacks and lifecycle diagnostics in a separate bounded log so repeated raw reports cannot erase them. Coalesce identical raw reports with counts and elapsed-time ranges.
- Include process, version, elapsed-time and subscription generation diagnostics for investigating a missed or stale first report after reconnect. The native sleep state filter, DND fail-open policy, ownership, permissions and retry behavior remain unchanged. No new polling or wake locks.
- Version code 11. Host tests and Android build do not establish on-watch behavior.

## Ultimate alpha.2 — 2026-12-23

- Port upstream [Mi Complication Bridge v1.1.1](https://github.com/lindepuu/wearos-mi-complication-bridge/releases/tag/v1.1.1) UI layout and status fixes: round-screen title sizing and margins; display the specific connection state in the developer status card rather than an ambiguous inactive label.
- Retain the independent Bridge and Auto Sleep DND switches, their live status summaries, the seven-tap developer menu, and the watch-face switching hint.
- Sleep detection, DND ownership and cleanup, service isolation, retry policies, package ID and signing configuration are unchanged from Ultimate alpha.1. Version code increased to 10. On-watch layout, sleep/wake and battery validation remain pending.

## 0.1.0 — 2026-12-16

- Shorten the main sleep switch to **Auto Sleep DND** and explain activation during sleep and deactivation on wake, while retaining live status.
- Clarify the complication switch and capitalize sleep diagnostics and DND access labels.
- Update documentation for the renamed repository and normal release distribution.
- No changes to native sleep detection, DND ownership, Binder connections, complication refresh or background scheduling. Package ID remains unchanged.
- Prior overnight validation: 4/4 ON and 4/4 OFF app-rule readbacks. Battery, longer-term complication stability and full round-screen UI verification remain pending.

## 0.1.0-alpha.7 — 2026-12-15

**Validation update (2026-12-16):** first overnight automatic DND test passed four sleep/wake cycles with matching app-rule readbacks (4/4 ON, 4/4 OFF). No cleanup failure or reconnect recorded in the overnight trace. Longer-term stability, notification behavior and battery measurement remain open. See [findings](findings.md#11-overnight-automatic-dnd-validation-2026-12-16). Documentation only; no APK or version change.

- Two primary switches: Complication Bridge and Automatic Sleep DND. The latter enables/disables monitoring and automation together; standalone diagnostics remain available in developer tools.
- Reveal or hide developer tools by tapping the title seven times in succession. Manual DND tests and raw monitor status remain available there.
- Show DND access settings only when access is missing, and require explicit opt-in after returning from settings. Show app-rule readback status and cleanup recovery separately from global DND; update on existing monitor events, activity resume and visible-only system broadcasts.
- Keep the complication Unfreeze button only while the bridge is enabled. Preserve existing diagnostic-only opt-ins on update, with a visible stop action.
- No changes to native detection, rule ownership/retry behavior, or background polling.

## 0.1.0-alpha.6 — 2026-12-15

- Distinguish an unavailable rule state from a successful owned-rule listing with the implicit ID absent. Accept absence for cleanup only if this ownership session previously observed that rule as ACTIVE or INACTIVE. Retain ownership for unverified absence, unavailable policy access, and query failures. No changes to unrelated rules.
- Persist Android BOOT_COUNT with ownership and retry deadlines. Startup recovery immediately attempts cleanup rather than rearming a deadline from a different or unknown boot, including legacy markers and missed boot broadcasts.
- No new polling, sensors, wakeup alarms or acquired wakelocks. Implicit-rule visibility still needs device validation.

## 0.1.0-alpha.5 — 2026-12-15

- Keep ownership and bounded OFF retries when the implicit ZenRule readback is UNKNOWN, not only when it is ACTIVE. Only INACTIVE confirms cleanup. On firmware with permanently unavailable readback, automation can remain cleanup-pending and skip future sleep activation until confirmation becomes possible.
- Restore a missing pending cleanup alarm on startup/app update/app-open recovery at its original monotonic deadline. Recover overdue cleanup immediately; do not renew an exhausted retry budget. Boot recovery retains the immediate cleanup path because elapsedRealtime resets across reboot.
- No new polling, wakeup alarms, or sensor requests.

## 0.1.0-alpha.4 — 2026-12-15

- Read back the app-owned implicit ZenRule after each automatic ON/OFF request using the public API. Log ACTIVE, INACTIVE or UNKNOWN; never reassert ON because of a readback mismatch. A known ACTIVE after OFF uses the existing bounded cleanup path.
- Release attempted health-service bindings even if bindService returns false or throws.
- Respect pending OFF backoff on session teardown and service restarts. On a new sleep event, try due cleanup before requesting ON; if cleanup is still pending, fail open for that cycle.
- Stop complication refresh batches on disable, coroutine cancellation or generation change.
- Show own rule state separately from global DND in the manual status check.
- No new polling, wakeup alarms or sensor requests. Device validation of implicit rule readback remains pending.

## 0.1.0-alpha.3 — 2026-12-15

- Keep failed DND OFF cleanup separate from detected state; retry once on a duplicate wake, then use bounded non-wakeup backoff (1/5/30 minutes, failure-only).
- Retain the ownership marker on cleanup/persistence failure; retry on existing screen-on/app resume events. Retry ON on a duplicate only after a known pre-request failure, not after a submitted request.
- Detect subscription IPC timeout and wait for the serialized Binder worker instead of queuing repeated attempts behind a blocked call. A truly hung Binder call may still require process restart.
- Give complication bridge bindings unique connection identities, cancel obsolete timeout/rebind tasks, and coalesce refresh batches within 5 seconds for the same binding generation. Existing 60-second screen throttle and both destinations are retained.
- No new regular polling, sensor requests, wakeup alarms or acquired wakelocks. Actual power impact and Android integration still need device tests.

## 0.1.0-alpha.2 — 2026-12-15

- First opt-in automatic sleep DND implementation, based on the verified overnight 5/4 delivery.
- Keep the last accepted 4/5 state; ignore ambiguous 3, initial snapshots, pre-ack reports and duplicate events.
- Preserve the existing app-specific DND API; keep manual testing separate from automatic control.
- Release owned DND on wake, disable, disconnect and startup recovery; add a best-effort 12-hour one-shot non-wakeup expiry.
- Add a standalone state-filter regression test.
- Default automation OFF. Android build and end-to-end watch tests remain pending.

## 0.1.0-alpha.1 — 2026-12-14

First combined-project preview of **Mi Watch Bridge**.

- Preserve upstream WFF complication keep-alive, refresh and boot behavior.
- Add an independently enabled, read-only native sleep monitor using Xiaomi Topic 5.
- Record state, duration, score, evaluation, connection status and observed DailyRemind flags in bounded local logs.
- Add manual app-owned DND testing, separate from the user's manual DND.
- Include a debug-only Wear OS Health Services activity-capability probe.
- Rebrand the launcher, UI, notification and Gradle project; preserve the installed diagnostic application ID.
- Publish research findings and reproducible test instructions.

**Known limitations:** automatic sleep-triggered DND is not enabled. Daytime state 3 is ambiguous; genuine state 5/4 delivery remains unverified. Native CPC access is not demonstrated for ordinary apps. Battery impact and combined-build regression testing are pending. Preview builds may use different debug signing keys; preserve the existing installation and export logs before any uninstall.
