package android.util;
import java.util.ArrayList;
import java.util.List;
public final class Log {
    public static final List<String> entries = new ArrayList<>();
    public static int i(String tag, String message) { entries.add(tag + ": " + message); return 0; }
    public static int w(String tag, String message) { return i(tag, message); }
    public static int w(String tag, String message, Throwable cause) { return w(tag, message); }
}
