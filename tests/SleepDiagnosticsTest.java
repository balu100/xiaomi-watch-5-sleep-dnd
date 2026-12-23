package com.lindepuu.mibridge.sleep;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.SystemClock;
import android.util.Log;
import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;

/** Host-JVM tests of production logging code; fake Android storage/logcat only. */
public final class SleepDiagnosticsTest {
    private static void expect(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static final class FakeContext extends Context {
        final File dir;
        final ApplicationInfo info = new ApplicationInfo();
        final Map<String, Boolean> preferences = new HashMap<>();
        boolean persist = true;
        FakeContext(File dir) {
            this.dir = dir;
            info.flags = ApplicationInfo.FLAG_DEBUGGABLE;
        }
        @Override public File getNoBackupFilesDir() { return dir; }
        @Override public ApplicationInfo getApplicationInfo() { return info; }
        @Override public PackageManager getPackageManager() { return new PackageManager(); }
        @Override public SharedPreferences getSharedPreferences(String name, int mode) {
            expect(name.equals("sleep_diagnostics"), "Logging must use separate preferences");
            return new SharedPreferences() {
                @Override public boolean getBoolean(String key, boolean fallback) {
                    return preferences.getOrDefault(key, fallback);
                }
                @Override public Editor edit() {
                    return new Editor() {
                        String key;
                        boolean value;
                        @Override public Editor putBoolean(String key, boolean value) {
                            this.key = key; this.value = value; return this;
                        }
                        @Override public boolean commit() {
                            if (persist) preferences.put(key, value);
                            return persist;
                        }
                    };
                }
            };
        }
    }

    private static void reloadSetting() throws Exception {
        Field field = SleepDiagnostics.class.getDeclaredField("enabled");
        field.setAccessible(true);
        field.set(null, null);
    }

    private static String read(Path root, String name) throws Exception {
        Path file = root.resolve(name);
        return Files.exists(file) ? Files.readString(file) : "";
    }

    private static Map<String, String> contents(Path root) throws Exception {
        Map<String, String> result = new HashMap<>();
        try (var files = Files.list(root)) {
            for (Path file : files.collect(Collectors.toList())) {
                result.put(file.getFileName().toString(), Files.readString(file));
            }
        }
        return result;
    }

    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("sleep-diag-test");
        try {
            FakeContext context = new FakeContext(dir.toFile());
            expect(SleepDiagnostics.isAvailable(context), "Debug control is available");
            expect(!SleepDiagnostics.isEnabled(context), "Default off");
            SleepDiagnostics.raw(context, "state3");
            SleepDiagnostics.critical(context, "ON readback ACTIVE");
            expect(contents(dir).isEmpty() && Log.entries.isEmpty(), "OFF must create no file or logcat records");
            expect(SleepDiagnostics.setEnabled(context, true), "Enable saved");
            reloadSetting();
            expect(SleepDiagnostics.isEnabled(context), "Enabled survives preference reload");
            SleepDiagnostics.critical(context, "ON readback ACTIVE");
            // Recreate the 146-report, ~72-second burst without any health payload.
            for (int i = 0; i < 146; i++) {
                SystemClock.now = 500L * i;
                SleepDiagnostics.raw(context, "Topic 5 state3 generation=1");
            }
            SleepDiagnostics.critical(context, "OFF readback INACTIVE");
            String raw = read(dir, "sleep-events.log");
            expect(raw.lines().count() <= 4, "Repeated 3 should be coalesced");
            int count = 1;
            var matcher = java.util.regex.Pattern.compile("Repeated ([0-9]+) additional").matcher(raw);
            while (matcher.find()) count += Integer.parseInt(matcher.group(1));
            expect(count == 146, "All repeated events accounted for");
            // Force real raw-file rotation with many distinct payloads.
            for (int i = 0; i < 5000; i++) {
                SystemClock.now++;
                SleepDiagnostics.raw(context, "distinct3=" + i + " generation=1");
            }
            expect(Files.size(dir.resolve("sleep-events.log")) <= 16 * 1024, "Raw current bounded");
            expect(Files.size(dir.resolve("sleep-events.previous.log")) <= 16 * 1024, "Raw previous bounded");
            String important = read(dir, "sleep-transitions.log");
            expect(important.contains("ON readback ACTIVE") && important.contains("OFF readback INACTIVE"),
                    "Raw rotation cannot evict transition proof");
            // Critical rotation also bounded and retains an independently rotated previous file.
            for (int i = 0; i < 6000; i++) SleepDiagnostics.critical(context, "lifecycle test " + i);
            expect(Files.size(dir.resolve("sleep-transitions.log")) <= 64 * 1024, "Critical current bounded");
            expect(Files.size(dir.resolve("sleep-transitions.previous.log")) <= 64 * 1024, "Critical previous bounded");

            expect(SleepDiagnostics.setEnabled(context, false), "Disable saved");
            reloadSetting();
            expect(!SleepDiagnostics.isEnabled(context), "Disabled survives preference reload");
            Map<String, String> saved = contents(dir);
            int logCount = Log.entries.size();
            for (int i = 0; i < 1000; i++) {
                SleepDiagnostics.raw(context, "different " + i);
                SleepDiagnostics.critical(context, "important " + i);
            }
            expect(saved.equals(contents(dir)) && Log.entries.size() == logCount,
                    "OFF neither updates files nor emits optional logcat records");
            context.persist = false;
            expect(!SleepDiagnostics.setEnabled(context, true) && SleepDiagnostics.isEnabled(context),
                    "A failed save is reported, not silently confirmed");
            context.info.flags = 0; // Release variant must never expose or run capture.
            saved = contents(dir);
            logCount = Log.entries.size();
            expect(!SleepDiagnostics.isAvailable(context) && !SleepDiagnostics.isEnabled(context),
                    "Release build forcibly disabled regardless of stored setting");
            SleepDiagnostics.raw(context, "release raw");
            SleepDiagnostics.critical(context, "release critical");
            expect(saved.equals(contents(dir)) && Log.entries.size() == logCount,
                    "Release build produces no optional records");
            System.out.println("SleepDiagnostics: default-off, persistence, release gating, burst counts, "
                    + "independent rotation, toggle-off and failed-save tests passed");
        } finally {
            try (var files = Files.list(dir)) {
                for (Path file : files.collect(Collectors.toList())) Files.delete(file);
            }
            Files.delete(dir);
        }
    }
}
