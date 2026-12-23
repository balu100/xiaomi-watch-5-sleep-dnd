"""Static architecture guardrails; not an Android build or device test."""
import unittest
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "app/src/main"
SRC = APP / "java/com/lindepuu/mibridge"
NS = "{http://schemas.android.com/apk/res/android}"


class IntegrationBoundaries(unittest.TestCase):
    def setUp(self):
        self.sleep = (SRC / "service/KeepAliveService.kt").read_text(encoding="utf-8")
        self.bridge = (SRC / "service/ComplicationBridgeService.kt").read_text(encoding="utf-8")
        self.sleep_manager = (SRC / "manager/BridgeManager.kt").read_text(encoding="utf-8")
        self.bridge_manager = (SRC / "manager/ComplicationBridgeManager.kt").read_text(encoding="utf-8")
        self.ui = (SRC / "presentation/MiBridgeScreen.kt").read_text(encoding="utf-8")
        self.cleanup_receiver = (SRC / "receiver/PostBudgetCleanupReceiver.kt").read_text(encoding="utf-8")

    def test_upstream_111_ui_preserves_sleep_controls(self):
        self.assertIn("top = 26.dp, bottom = 24.dp", self.ui)
        self.assertIn("Modifier.padding(horizontal = 24.dp).clickable", self.ui)
        self.assertIn("title = bridgeSummary", self.ui)
        self.assertIn("text = title,", self.ui)
        self.assertIn("secondaryLabel = { Text(sleepSummary) }", self.ui)
        self.assertIn("BridgeManager.setAutoDndEnabled(context, enabled)", self.ui)
        self.assertIn("titleTaps >= 7", self.ui)
        self.assertIn("if (developerTools)", self.ui)
        self.assertNotIn("StatusLine(", self.ui)
        self.assertNotIn("R.string.status_inactive", self.ui)

    def test_components_and_dnd_permission(self):
        root = ET.parse(APP / "AndroidManifest.xml").getroot()
        services = {el.get(NS + "name"): el for el in root.findall("application/service")}
        sleep = services[".service.KeepAliveService"]
        bridge = services[".service.ComplicationBridgeService"]
        self.assertIsNone(sleep.get(NS + "process"))
        self.assertEqual(bridge.get(NS + "process"), ":keepalive")
        for service in (sleep, bridge):
            self.assertEqual(service.get(NS + "exported"), "false")
            self.assertEqual(service.get(NS + "directBootAware"), "true")
            self.assertEqual(service.get(NS + "foregroundServiceType"), "specialUse")
        expiry = next((el for el in root.findall("application/receiver")
                       if el.get(NS + "name") == ".receiver.SleepDndExpiryReceiver"), None)
        self.assertIsNotNone(expiry)
        self.assertIsNone(expiry.get(NS + "process"))
        self.assertEqual(expiry.get(NS + "exported"), "false")
        cleanup = next(el for el in root.findall("application/receiver")
                       if el.get(NS + "name") == ".receiver.PostBudgetCleanupReceiver")
        self.assertIsNone(cleanup.get(NS + "process"))
        self.assertEqual(cleanup.get(NS + "exported"), "false")
        self.assertEqual(cleanup.get(NS + "directBootAware"), "true")
        self.assertIn("android.permission.ACCESS_NOTIFICATION_POLICY",
                      [el.get(NS + "name") for el in root.findall("uses-permission")])

    def test_independent_lifecycle_and_notification_ids(self):
        self.assertIn("NOTIFICATION_ID = 1001", self.sleep)
        self.assertIn("NOTIFICATION_ID = 1002", self.bridge)
        self.assertIn("mi_bridge_keepalive", self.sleep)
        self.assertIn("mi_complication_bridge_keepalive", self.bridge)
        for word in ("SleepMonitor", "AutoSleepDnd", "ACTION_REQUEST_UPDATE_ALL"):
            self.assertNotIn(word, self.bridge)
        self.assertNotIn("ComplicationBridge", self.sleep)
        self.assertNotIn("ComplicationBridge", self.sleep_manager)
        self.assertNotIn("KeepAliveService::class.java", self.bridge_manager)
        self.assertIn("ComplicationBridgeService.stop(context)", self.bridge_manager)
        self.assertIn("KeepAliveService.stop(context)", self.sleep_manager)
        self.assertIn('AutoSleepDnd.retryPending(this@KeepAliveService, "screen on")', self.sleep)
        self.assertIn("AutoSleepDnd.hasAutomaticCleanupPending(context)", self.sleep_manager)

    def test_bridge_only_forwards_due_screen_signal(self):
        self.assertIn("Intent.ACTION_SCREEN_ON", self.bridge)
        self.assertIn("PostBudgetCleanupReceiver.forwardIfDue", self.bridge)
        self.assertIn("hint.isDue", self.cleanup_receiver)
        self.assertIn("AutoSleepDnd.hasAutomaticCleanupPending(context)", self.cleanup_receiver)
        self.assertIn("AutoSleepDnd.retryPending", self.cleanup_receiver)
        self.assertNotIn("forceCleanup", self.cleanup_receiver)
        for word in ("AlarmManager", "startForegroundService", "postDelayed"):
            self.assertNotIn(word, self.cleanup_receiver)

    def test_exhausted_cleanup_hint_is_recovered_after_same_boot_update(self):
        auto_sleep = (SRC / "sleep/AutoSleepDnd.kt").read_text(encoding="utf-8")
        recovery = auto_sleep.split("fun recoverSession(", 1)[1].split("fun retryPending(", 1)[0]
        self.assertIn("currentBoot < 0 || currentBoot != savedBoot", recovery)
        self.assertIn("SystemClock.elapsedRealtime() >= at", recovery)
        self.assertIn("schedule(context, at)", recovery)
        self.assertIn("publishPostBudgetHint(context, currentBoot, at)", recovery)
        helper = auto_sleep.split("private fun publishPostBudgetHint(", 1)[1].split("fun prepare(", 1)[0]
        self.assertIn("hasAutomaticCleanupPending(context)", helper)
        self.assertIn("BridgeManager.isSleepMonitorEnabled(context)", helper)
        self.assertIn(".publish(boot, at)", helper)
        self.assertNotIn(".commit()", recovery)

    def test_provider_loss_uses_backoff(self):
        self.assertIn('retryBinding("Disconnected; rebinding")', self.bridge)
        self.assertIn('retryBinding("Binding died; rebinding")', self.bridge)
        self.assertIn("reconnectBackoff.failed(SystemClock.elapsedRealtime())", self.bridge)
        self.assertIn("scheduleRebind(delayMs, freshUri = true)", self.bridge)
        self.assertIn("bindingInFlight || rebindJob?.isActive == true", self.bridge)
        self.assertEqual(self.bridge.count("bindService(intent, conn,"), 1)

    def test_failed_promotions_do_not_start_work_or_return_sticky(self):
        # Structural regression check only: platform foreground restrictions need a device.
        for source, failed, first_setup, first_start_work in (
                (self.sleep, "!foregroundReady", "registerScreenReceiver()", "sleepMonitor.setEnabled("),
                (self.bridge, "promotionError != null", "registerReceiver(", "scheduleRebind(")):
            create = source.split("override fun onCreate() {", 1)[1].split("override fun onStartCommand", 1)[0]
            start = source.split("override fun onStartCommand", 1)[1].split("override fun onDestroy()", 1)[0]
            self.assertEqual(source.count("startAsForeground()"), 2)  # definition and single call
            self.assertLess(create.index("startAsForeground()"), create.index("if (" + failed + ")"))
            self.assertLess(create.index("stopSelf()"), create.index(first_setup))
            self.assertLess(start.index("if (" + failed + ")"), start.index("stopSelfResult(startId)"))
            self.assertLess(start.index("return START_NOT_STICKY"), start.index(first_start_work))

    def test_failed_foreground_status_survives_teardown(self):
        destroy_sleep = self.sleep.split("override fun onDestroy()", 1)[1].split("override fun onBind", 1)[0]
        self.assertIn("if (foregroundReady) updateForegroundStatus(ForegroundStatus.NOT_RUNNING)", destroy_sleep)
        self.assertIn('AutoSleepDnd.recoverSession(this, "foreground startup rejected")', destroy_sleep)
        self.assertIn("error = promotionError ?: error", self.bridge)
        self.assertIn("running = false, connected = false, binding = false", self.bridge)

    def test_foreground_status_is_displayed_per_component(self):
        self.assertIn("ForegroundStatus.PROMOTION_FAILED", self.sleep)
        self.assertIn("running = running && promotionError == null", self.bridge)
        self.assertIn("persistedRunning && pid != null && isKeepAliveProcessRunning(context, pid)", self.bridge_manager)
        self.assertIn("it.processName == target && it.pid == expectedPid", self.bridge_manager)
        self.assertIn("when (sleepForegroundStatus)", self.ui)
        self.assertIn("snapshot.foregroundPromotionFailed", self.ui)

    def test_logging_is_optional_and_separate_from_sleep_automation(self):
        monitor = (SRC / "sleep/SleepMonitor.java").read_text(encoding="utf-8")
        logs = (SRC / "sleep/SleepDiagnostics.java").read_text(encoding="utf-8")
        self.assertIn("getBoolean(ENABLED, false)", logs)
        self.assertIn("ApplicationInfo.FLAG_DEBUGGABLE", logs)
        self.assertEqual(logs.count("if (!isEnabled(context)) return;"), 2)
        self.assertIn('RAW = "sleep-events"', logs)
        self.assertIn('IMPORTANT = "sleep-transitions"', logs)
        self.assertIn("if (SleepDiagnostics.isAvailable(context))", self.ui)
        self.assertGreater(self.ui.index("if (SleepDiagnostics.isAvailable(context))"),
                           self.ui.index("if (developerTools)"))
        control = self.ui.split("if (SleepDiagnostics.isAvailable(context))", 1)[1]
        control = control.split("Spacer(modifier = Modifier.height(12.dp))", 1)[0]
        self.assertIn("SleepDiagnostics.setEnabled(context, enabled)", control)
        for word in ("setAutoDndEnabled", "setSleepMonitorEnabled", "setBridgeEnabled",
                     "setInterruptionFilter", "startForegroundService", "AutoSleepDnd.release"):
            self.assertNotIn(word, control)
        self.assertNotIn("appendEvent", monitor)
        self.assertIn("int accepted = filter.accept(report.state, first || !subscribed);", monitor)
        self.assertIn("AutoSleepDnd.INSTANCE.onState(context, report.state, accepted != 0);", monitor)
        self.assertIn('AutoSleepDnd.INSTANCE.endSession(context, "subscription ended");', monitor)
        for word in ("Handler", "AlarmManager", "WakeLock", "postDelayed", "scheduleAtFixedRate"):
            self.assertNotIn(word, logs)


if __name__ == "__main__":
    unittest.main()
