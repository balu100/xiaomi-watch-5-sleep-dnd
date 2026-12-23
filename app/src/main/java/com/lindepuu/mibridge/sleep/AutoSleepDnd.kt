package com.lindepuu.mibridge.sleep

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import com.lindepuu.mibridge.manager.BridgeManager
import com.lindepuu.mibridge.receiver.PostBudgetCleanupReceiver
import com.lindepuu.mibridge.receiver.SleepDndExpiryReceiver

/**
 * Main-thread coordinator for the app-associated implicit Zen rule.
 * Detected state, requested rule ownership and failed cleanup are distinct.
 * No global DND changes, periodic polling or wakeup alarms.
 */
object AutoSleepDnd {
    private const val KEY_DEADLINE = "auto_dnd_owned_until_elapsed"
    private const val KEY_CLEANUP = "auto_dnd_cleanup_pending"
    private const val KEY_FAILURES = "auto_dnd_cleanup_failures"
    private const val KEY_RETRY_AT = "auto_dnd_cleanup_retry_elapsed"
    private const val KEY_BOOT_COUNT = "auto_dnd_boot_count"
    private const val KEY_RULE_SEEN = "auto_dnd_rule_seen"

    private fun bootCount(context: Context): Int = try {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
    } catch (_: Exception) {
        -1
    }
    private const val MAX_DURATION_MS = 12L * 60 * 60 * 1000
    private const val FALLBACK_DELAY_MS = 30L * 60 * 1000
    private const val MAX_CLEANUP_FAILURES = 4

    // In-memory only: at most one duplicate 5 can retry a known pre-request
    // failure. Never reassert after ON was submitted or after manual override.
    private var retryActivation = false

    private fun prefs(context: Context) = BridgeManager.getDevicePrefs(context)
    private fun deadline(context: Context) = prefs(context).getLong(KEY_DEADLINE, 0L)
    fun hasPendingOwnership(context: Context): Boolean = deadline(context) != 0L
    fun isCleanupPending(context: Context): Boolean =
        hasPendingOwnership(context) && prefs(context).getBoolean(KEY_CLEANUP, false)

    // Keep an opted-out Sleep service only while its existing bounded OFF
    // retries can still benefit from screen-on recovery. No added alarm or poll.
    fun hasAutomaticCleanupPending(context: Context): Boolean =
        isCleanupPending(context) && prefs(context).getInt(KEY_FAILURES, 0) < MAX_CLEANUP_FAILURES

    private fun alarm(context: Context): AlarmManager =
        requireNotNull(context.getSystemService(AlarmManager::class.java)) { "AlarmManager unavailable" }
    private fun expiryIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 171, Intent(context, SleepDndExpiryReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun schedule(context: Context, at: Long) =
        alarm(context).set(AlarmManager.ELAPSED_REALTIME, at, expiryIntent(context))

    private fun log(context: Context, event: String) {
        SleepDiagnostics.critical(context, "Auto DND: " + event)
        BridgeManager.notifyStatusChanged()
    }

    /** Republish an exhausted same-boot deadline without extending its backoff. */
    private fun publishPostBudgetHint(context: Context, boot: Int, at: Long) {
        if (boot < 0 || !isCleanupPending(context) || hasAutomaticCleanupPending(context) ||
            BridgeManager.isSleepMonitorEnabled(context)
        ) return
        if (!PostBudgetCleanupReceiver.deadline(context).publish(boot, at)) {
            log(context, "Could not publish screen-on cleanup hint")
        }
    }

    fun prepare(context: Context) {
        retryActivation = false
        if (hasPendingOwnership(context)) {
            check(release(context, "enable cleanup")) { "Previous app DND cleanup failed" }
        } else {
            SleepDndController.setEnabled(context, false)
        }
    }

    // Only called for valid post-subscribe 4/5 reports. The filter keeps
    // duplicates from changing detected state; failures can still be handled.
    fun onState(context: Context, state: Int, transition: Boolean) {
        if (state == 4) {
            retryActivation = false
            if (transition && !isCleanupPending(context) ||
                (!transition && isCleanupPending(context) &&
                    DndRetryPolicy.retryDuplicateWake(prefs(context).getInt(KEY_FAILURES, 0)))) {
                release(context, "state 4")
            } else {
                retryPending(context, "wake cleanup")
            }
            return
        }
        if (state != 5 || !BridgeManager.isAutoDndEnabled(context) ||
            !BridgeManager.isSleepMonitorEnabled(context)) return
        if (!transition && !retryActivation) return
        // Consume any one-shot retry before attempting it.
        retryActivation = false
        if (hasPendingOwnership(context) && isCleanupPending(context)) {
            retryPending(context, "new sleep before activation")
        }
        if (hasPendingOwnership(context)) {
            log(context, "ON skipped; previous ownership/cleanup still pending")
            return
        }

        val until = SystemClock.elapsedRealtime() + MAX_DURATION_MS
        var requestInvoked = false
        try {
            if (!SleepDndController.hasAccess(context)) {
                log(context, "ON skipped; notification policy access missing")
                retryActivation = transition
                return
            }
            // Arm expiry and durably record ownership BEFORE requesting ON.
            schedule(context, until)
            check(prefs(context).edit().putLong(KEY_DEADLINE, until)
                .putInt(KEY_BOOT_COUNT, bootCount(context)).remove(KEY_RULE_SEEN)
                .remove(KEY_CLEANUP).remove(KEY_FAILURES).remove(KEY_RETRY_AT).commit()) {
                "Cannot persist DND ownership"
            }
            requestInvoked = true
            SleepDndController.setEnabled(context, true)
            log(context, "ON requested (state 5; best-effort 12h non-wakeup expiry)")
            val observed = SleepDndController.ownRuleState(context)
            log(context, "ON readback: $observed")
            if (observed == "ACTIVE" || observed == "INACTIVE") {
                if (!prefs(context).edit().putBoolean(KEY_RULE_SEEN, true).commit()) {
                    log(context, "Could not persist rule visibility")
                }
            }
            // INACTIVE may mean the user disabled the rule or the platform
            // has not applied it yet. Do not reassert ON from readback.
            if (observed != "ACTIVE") log(context, "ON not confirmed; no automatic reassertion")
        } catch (e: Exception) {
            log(context, "ON failed: ${e.message}")
            val clean = if (hasPendingOwnership(context)) {
                release(context, "activation failure")
            } else {
                runCatching { alarm(context).cancel(expiryIntent(context)) }
                true
            }
            // A thrown platform request may have been applied remotely.
            // Do not retry ON in that ambiguous case.
            retryActivation = transition && !requestInvoked && clean
        }
    }

    // Only release our own pending rule. Failed cleanup keeps ownership.
    fun release(context: Context, reason: String): Boolean {
        retryActivation = false
        val until = deadline(context)
        if (until == 0L) {
            PostBudgetCleanupReceiver.deadline(context).clear()
            return true
        }
        val p = prefs(context)
        val failures = p.getInt(KEY_FAILURES, 0)
        var seen = p.getBoolean(KEY_RULE_SEEN, false)
        // Do not abort an OFF request just because recording cleanup failed.
        if (!p.edit().putBoolean(KEY_CLEANUP, true).commit()) {
            log(context, "Could not persist cleanup flag; attempting OFF anyway")
        }
        return try {
            SleepDndController.setEnabled(context, false)
            val observed = SleepDndController.ownRuleState(context)
            log(context, "OFF readback: $observed")
            if (observed == "ACTIVE" || observed == "INACTIVE") seen = true
            // Only a positively observed implicit rule may later be treated
            // as removed when the owned-rule listing no longer contains it.
            // Never clear ownership for an unobservable rule or IPC error.
            val confirmed = observed == "INACTIVE" ||
                (observed == "ABSENT_OR_HIDDEN" && seen)
            check(confirmed) { "App ZenRule OFF not confirmed ($observed)" }
            if (observed == "ABSENT_OR_HIDDEN") log(context, "Previously visible app rule now absent")
            check(p.edit().remove(KEY_DEADLINE).remove(KEY_CLEANUP)
                .remove(KEY_FAILURES).remove(KEY_RETRY_AT).remove(KEY_BOOT_COUNT)
                .remove(KEY_RULE_SEEN).commit()) {
                "Cannot clear DND ownership marker"
            }
            PostBudgetCleanupReceiver.deadline(context).clear()
            runCatching { alarm(context).cancel(expiryIntent(context)) }
            log(context, "OFF requested ($reason)")
            true
        } catch (e: Exception) {
            // SharedPreferences can change in-memory state even on a failed
            // commit. Restore the marker and keep a conservative cleanup state.
            val nextFailure = (failures + 1).coerceAtMost(MAX_CLEANUP_FAILURES)
            val delay = DndRetryPolicy.alarmDelayMs(nextFailure)
            val next = SystemClock.elapsedRealtime() + if (delay > 0) delay else FALLBACK_DELAY_MS
            val boot = bootCount(context)
            val persisted = p.edit().putLong(KEY_DEADLINE, until).putBoolean(KEY_CLEANUP, true)
                .putInt(KEY_BOOT_COUNT, boot).putBoolean(KEY_RULE_SEEN, seen)
                .putInt(KEY_FAILURES, nextFailure).putLong(KEY_RETRY_AT, next).commit()
            if (delay <= 0L) publishPostBudgetHint(context, boot, next)
            if (!persisted) log(context, "Cleanup marker persistence failed")
            log(context, "OFF failed ($reason): ${e.message}; cleanup pending")
            if (delay > 0) {
                try {
                    schedule(context, next)
                    log(context, "Cleanup retry scheduled in ${delay / 1000}s (non-wakeup)")
                } catch (alarmError: Exception) {
                    log(context, "Cleanup retry alarm unavailable: ${alarmError.message}")
                }
            } else {
                // Three failure-only alarms maximum. Later screen/app/boot
                // events can retry; no repeating alarm or background loop.
                runCatching { alarm(context).cancel(expiryIntent(context)) }
                log(context, "Automatic retry budget exhausted; awaiting existing events or manual OFF")
            }
            false
        }
    }

    // End the current detection session. A disconnect must not repeatedly
    // bypass a cleanup backoff that was already started by a wake/disable.
    fun endSession(context: Context, reason: String) {
        if (SleepDiagnostics.isEnabled(context)) {
            runCatching {
                SleepDiagnostics.critical(context, "Auto DND: Ending detection session ($reason), " +
                    "owned=" + hasPendingOwnership(context) + " cleanupPending=" + isCleanupPending(context))
            }
        }
        retryActivation = false
        if (isCleanupPending(context)) retryPending(context, reason)
        else release(context, reason)
    }

    // Startup/update recovery: the system may have dropped our pending alarm.
    // Restore the existing deadline, not a fresh backoff or retry budget.
    // Called only when recovering an ended session, never on a live sleep rule.
    fun recoverSession(context: Context, reason: String) {
        if (SleepDiagnostics.isEnabled(context)) {
            runCatching {
                SleepDiagnostics.critical(context, "Auto DND: Recovering detection session ($reason), " +
                    "owned=" + hasPendingOwnership(context) + " cleanupPending=" + isCleanupPending(context))
            }
        }
        retryActivation = false
        if (!isCleanupPending(context)) {
            release(context, reason)
            return
        }
        val p = prefs(context)
        val at = p.getLong(KEY_RETRY_AT, 0L)
        val currentBoot = bootCount(context)
        val savedBoot = p.getInt(KEY_BOOT_COUNT, -1)
        if (currentBoot < 0 || currentBoot != savedBoot) {
            // Legacy markers, unavailable boot count or a missed boot
            // broadcast must not restore a deadline from another boot.
            release(context, "$reason (boot changed or unknown)")
        } else if (SystemClock.elapsedRealtime() >= at) {
            release(context, reason)
        } else if (DndRetryPolicy.alarmDelayMs(p.getInt(KEY_FAILURES, 0)) > 0) {
            try {
                schedule(context, at)
                log(context, "Restored pending cleanup alarm ($reason)")
            } catch (e: Exception) {
                log(context, "Cleanup alarm restore failed ($reason): ${e.message}")
            }
        } else {
            // The previous installed version may not have written a screen hint.
            publishPostBudgetHint(context, currentBoot, at)
        }
    }

    // Called on the existing screen-on path and app resume, or duplicate 4.
    // Never clears an unexpired, normally active sleep rule.
    fun retryPending(context: Context, reason: String, forceCleanup: Boolean = false) {
        val until = deadline(context)
        if (until == 0L) return
        val now = SystemClock.elapsedRealtime()
        if (isCleanupPending(context)) {
            if (forceCleanup || now >= prefs(context).getLong(KEY_RETRY_AT, 0L)) {
                release(context, reason)
            }
        } else if (now >= until) {
            release(context, "maximum duration elapsed ($reason)")
        }
    }

    fun expire(context: Context) {
        // A canceled alarm's queued delivery must not release a newer session.
        retryPending(context, "expiry/retry alarm")
    }
}
