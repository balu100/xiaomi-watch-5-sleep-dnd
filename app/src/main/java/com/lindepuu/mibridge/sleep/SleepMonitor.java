package com.lindepuu.mibridge.sleep;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Native diagnostic subscriber with opt-in automation. Owned by the existing foreground service.
 * Wire format verified against Watch 5 firmware OS3.0.3.68.WO61WMIXM and the
 * independently signed SleepDND probe. No sensor polling; only filtered transitions reach automation.
 * Lifecycle and UI state live on main; synchronous Binder calls are serialized
 * off main, including cleanup across stop/start and service recreation.
 */
public final class SleepMonitor {
    private static final String TAG = "SleepDND";
    private static final String PKG = "com.xiaomi.miwear.healthservices";
    private static final String SERVICE = PKG + ".IMiHealthService";
    private static final String CALLBACK = PKG + ".IMiHealthServiceCallback";
    private static final int TOPIC = 5, SET_CALLBACK = 8, SUBSCRIBE = 4,
            UNSUBSCRIBE = 5, DAILY_REMIND = 5, TOPIC_REPORT = 7;
    // Process-local attempt generation; PID and elapsed time are logged separately.
    private static long nextGeneration;
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    // Main-thread-owned count includes queued unsubscribe and in-flight IPC.
    // Never enqueue a new subscription behind a permanently stuck Binder call.
    private static final Handler BINDER_MAIN = new Handler(Looper.getMainLooper());
    private static int pendingBinderOperations;
    private static SleepMonitor waitingForBinder;
    private static void submitBinder(Runnable task) {
        pendingBinderOperations++;
        WORKER.execute(() -> {
            try { task.run(); }
            finally {
                BINDER_MAIN.post(() -> {
                    pendingBinderOperations--;
                    if (pendingBinderOperations == 0 && waitingForBinder != null) {
                        SleepMonitor next = waitingForBinder;
                        waitingForBinder = null;
                        next.connect();
                    }
                });
            }
        });
    }

    private static volatile String status = "Not running";
    private static volatile String lastReport = "";
    private final Context context;
    private final Runnable changed;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SleepStateFilter filter = new SleepStateFilter();
    private final SleepReconnectBackoff reconnectBackoff = new SleepReconnectBackoff();
    private boolean enabled;
    private Attempt attempt;

    public SleepMonitor(Context context, Runnable changed) {
        this.context = context.getApplicationContext();
        this.changed = changed;
    }

    public static String getStatus() {
        return lastReport.isEmpty() ? status : status + " • " + lastReport;
    }

    // Called only on the service's main thread.
    public void setEnabled(boolean value) {
        if (enabled == value) return;
        enabled = value;
        if (enabled) {
            reconnectBackoff.reset();
            filter.reset();
            lastReport = "Waiting for live 4/5";
            record("Monitoring started (raw diagnostics; automation opt-in)", "Connecting");
            connect();
        } else {
            main.removeCallbacksAndMessages(null);
            if (waitingForBinder == this) waitingForBinder = null;
            closeAttempt();
            lastReport = "";
            record("Monitoring stopped", "Off");
        }
    }

    private void connect() {
        if (!enabled || attempt != null) return;
        if (pendingBinderOperations != 0) {
            if (waitingForBinder != this) {
                waitingForBinder = this;
                record("Previous Binder operation still pending; no additional IPC queued",
                        "Waiting for Binder worker");
            }
            return;
        }
        Attempt a = new Attempt();
        attempt = a;
        SleepDiagnostics.critical(context, "Binding health service generation=" + a.generation);
        Intent intent = new Intent(PKG + ".action.BIND_MI_HEALTH_SERVICE");
        intent.setComponent(new ComponentName(PKG, PKG + ".MiHealthService"));
        try {
            // Android requires unbind even if bindService returns false.
            a.bindAttempted = true;
            if (!context.bindService(intent, a, Context.BIND_AUTO_CREATE)) {
                retry(a, "bindService returned false");
                return;
            }
            main.postDelayed(a.timeout, 30000);
        } catch (RuntimeException e) {
            retry(a, "Bind failed: " + e);
        }
    }

    private boolean current(Attempt a) {
        return enabled && attempt == a && a.active;
    }

    private void retry(Attempt a, String reason) {
        if (!current(a)) return;
        long delay = reconnectBackoff.failed(SystemClock.elapsedRealtime());
        SleepDiagnostics.critical(context, "Health connection lost generation=" + a.generation
                + " reason=" + reason + " lastAccepted=" + filter.getState()
                + " retryDelayMs=" + delay);
        closeAttempt();
        record(reason + "; retry in " + delay / 1000 + "s", "Retrying");
        main.postDelayed(this::connect, delay);
    }

    private void closeAttempt() {
        Attempt a = attempt;
        attempt = null;
        if (a != null) SleepDiagnostics.critical(context, "Closing health generation="
                + a.generation + " lastAccepted=" + filter.getState());
        filter.reset();
        lastReport = enabled ? "Waiting for live 4/5" : "";
        AutoSleepDnd.INSTANCE.endSession(context, "subscription ended");
        if (a == null) return;
        a.active = false;
        main.removeCallbacks(a.timeout);
        // At most one cleanup is queued for this attempt. A later connect
        // waits for the worker to become idle (no periodic retry storm).
        if (a.remote != null) submitBinder(() -> {
            IBinder binder = a.remote;
            if (binder != null && a.subscribeAttempted) {
                try {
                    int result = transact(binder, UNSUBSCRIBE, a);
                    BINDER_MAIN.post(() -> SleepDiagnostics.critical(context,
                            "unsubscribeTopic(5) generation=" + a.generation + " result=" + result));
                } catch (Exception e) {
                    Log.w(TAG, "Unsubscribe failed", e);
                    BINDER_MAIN.post(() -> SleepDiagnostics.critical(context,
                            "Unsubscribe failed generation=" + a.generation + ": " + e));
                }
            }
        });
        if (a.bindAttempted) {
            try { context.unbindService(a); }
            catch (IllegalArgumentException e) {
                SleepDiagnostics.critical(context, "Connection was not registered generation=" + a.generation);
            } catch (RuntimeException e) {
                Log.w(TAG, "Unbind failed", e);
                SleepDiagnostics.critical(context, "Unbind failed generation=" + a.generation + ": " + e);
            }
            a.bindAttempted = false;
        }
    }

    private final class Attempt implements ServiceConnection {
        final long generation = ++nextGeneration;
        volatile boolean active = true;
        volatile IBinder remote;
        boolean bindAttempted;
        boolean subscribeAttempted; // accessed only on WORKER
        boolean firstReport = true; // accessed only on main
        boolean subscribed; // accessed only on main; require successful subscribe before actuation
        final Runnable timeout = () -> {
            if (current(this) && !subscribed) {
                retry(this, remote == null ? "Connection timeout" : "Subscription Binder timeout");
            }
        };

        final Binder callback = new Binder() {
            { attachInterface(null, CALLBACK); }
            @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                    throws RemoteException {
                if (code == INTERFACE_TRANSACTION) {
                    if (reply != null) reply.writeString(CALLBACK);
                    return true;
                }
                if (code < 1 || code > 7) return super.onTransact(code, data, reply, flags);
                data.enforceInterface(CALLBACK);
                if (active && code == TOPIC_REPORT) {
                    try {
                        SleepReport report = decodeReport(data);
                        if (report != null) main.post(() -> {
                            if (!current(Attempt.this)) return;
                            boolean first = firstReport;
                            firstReport = false;
                            if (SleepDiagnostics.isEnabled(context)) {
                                SleepDiagnostics.raw(context, "Topic 5: sleepState=" + report.state
                                        + " generation=" + generation
                                        + (first ? " FIRST_CALLBACK (possibly cached)"
                                                 : " SUBSEQUENT (freshness unverified)")
                                        + " subscribed=" + subscribed
                                        + " sleepTime=" + report.time
                                        + " sleepQualityScore=" + report.score
                                        + " evaluation=" + report.evaluation);
                                if (first) SleepDiagnostics.critical(context,
                                        "First Topic 5 report ignored: generation=" + generation
                                        + " state=" + report.state + " subscribed=" + subscribed);
                            }
                            int accepted = filter.accept(report.state, first || !subscribed);
                            if (accepted != 0) {
                                lastReport = accepted == 5 ? "ASLEEP (5)" : "AWAKE (4)";
                                record("Accepted sleep transition: " + lastReport + " generation=" + generation, null);
                            }
                            if (!first && subscribed && (report.state == 4 || report.state == 5)) {
                                // Duplicates may retry explicit actuation failures,
                                // but must never change the detected sleep state.
                                AutoSleepDnd.INSTANCE.onState(context, report.state, accepted != 0);
                            }
                        });
                    } catch (RuntimeException e) {
                        main.post(() -> {
                            if (current(Attempt.this)) SleepDiagnostics.raw(context, "Callback decode failed generation=" + generation + ": " + e);
                        });
                    }
                }
                if (active && code == DAILY_REMIND) {
                    try {
                        String event = decodeDailyRemind(data);
                        if (event != null) main.post(() -> {
                            if (current(Attempt.this)) SleepDiagnostics.raw(context, event + " generation=" + generation);
                        });
                    } catch (RuntimeException e) {
                        main.post(() -> {
                            if (current(Attempt.this)) SleepDiagnostics.raw(context, "DailyRemind decode failed generation=" + generation + ": " + e);
                        });
                    }
                }
                if (reply != null) reply.writeNoException();
                return true;
            }
        };

        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            if (!current(this) || remote != null) return;
            remote = binder;
            main.removeCallbacks(timeout);
            main.postDelayed(timeout, 30000);
            record("Connected: " + name.flattenToShortString() + " generation=" + generation, "Subscribing");
            submitBinder(() -> {
                if (!active) return;
                try {
                    if (!SERVICE.equals(binder.getInterfaceDescriptor()))
                        throw new IllegalStateException("Unexpected Binder descriptor");
                    transact(binder, SET_CALLBACK, this);
                    if (!active) return;
                    subscribeAttempted = true;
                    int result = transact(binder, SUBSCRIBE, this);
                    if (result != 0) throw new IllegalStateException("Subscription result=" + result);
                    main.post(() -> {
                        if (!current(this)) return;
                        reconnectBackoff.subscribed(SystemClock.elapsedRealtime());
                        subscribed = true;
                        main.removeCallbacks(timeout);
                        record("subscribeTopic(5) result=0 generation=" + generation, "Subscribed");
                    });
                } catch (Exception e) {
                    main.post(() -> retry(this, "Binder operation failed: " + e));
                }
            });
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            retry(this, "Disconnected");
        }
        @Override public void onBindingDied(ComponentName name) {
            retry(this, "Binding died");
        }
        @Override public void onNullBinding(ComponentName name) {
            retry(this, "Null binding");
        }
    }

    private static int transact(IBinder binder, int code, Attempt a) throws RemoteException {
        Parcel req = Parcel.obtain(), res = Parcel.obtain();
        try {
            req.writeInterfaceToken(SERVICE);
            if (code == SET_CALLBACK) req.writeStrongBinder(a.callback);
            else req.writeInt(TOPIC);
            if (!binder.transact(code, req, res, 0))
                throw new RemoteException("Unsupported transaction " + code);
            res.readException();
            return code == SET_CALLBACK ? 0 : res.readInt();
        } finally {
            req.recycle();
            res.recycle();
        }
    }

    // Xiaomi's typed-object presence flags and size-prefixed AIDL parcelables.
    private static void need(Parcel p, int end, int n) {
        if (p.dataPosition() > end - n) throw new IllegalArgumentException("Truncated parcel");
    }
    private static int endOfObject(Parcel p, int limit) {
        int start = p.dataPosition();
        need(p, limit, 4);
        int size = p.readInt();
        if (size < 4 || size > limit - start) throw new IllegalArgumentException("Invalid object size");
        return start + size;
    }
    private static boolean present(Parcel p, int end) {
        need(p, end, 4);
        int value = p.readInt();
        if (value != 0 && value != 1) throw new IllegalArgumentException("Invalid presence flag");
        return value == 1;
    }
    private static final class SleepReport {
        final int state, score, evaluation;
        final float time;
        SleepReport(int state, float time, int score, int evaluation) {
            this.state = state; this.time = time; this.score = score; this.evaluation = evaluation;
        }
    }

    private static SleepReport decodeReport(Parcel p) {
        if (!present(p, p.dataSize())) return null;
        int end = endOfObject(p, p.dataSize());
        need(p, end, 4);
        if (p.readInt() != TOPIC) return null;
        // Vigor, HR, SpO2 and stress precede the sleep field.
        for (int i = 0; i < 4; i++) {
            if (present(p, end)) p.setDataPosition(endOfObject(p, end));
        }
        if (!present(p, end)) return null;
        int sleepEnd = endOfObject(p, end);
        need(p, sleepEnd, 16);
        return new SleepReport(p.readInt(), p.readFloat(), p.readInt(), p.readInt());
    }

    // DailyRemind includes type and a sleeping boolean before reminder details.
    // Observe those two fields only; do not request measurements or reminders.
    private static String decodeDailyRemind(Parcel p) {
        if (!present(p, p.dataSize())) return null;
        int end = endOfObject(p, p.dataSize());
        need(p, end, 8);
        int type = p.readInt();
        int sleeping = p.readInt();
        if (sleeping != 0 && sleeping != 1)
            throw new IllegalArgumentException("Invalid sleeping flag");
        return "DailyRemind: type=" + type + " sleeping=" + (sleeping == 1);
    }

    private void record(String event, String newStatus) {
        if (newStatus != null) status = newStatus;
        SleepDiagnostics.critical(context, event);
        changed.run();
    }

}
