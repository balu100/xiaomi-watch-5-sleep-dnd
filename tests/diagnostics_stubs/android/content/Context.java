package android.content;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import java.io.File;
public abstract class Context {
    public static final int MODE_PRIVATE = 0;
    public Context getApplicationContext() { return this; }
    public Context createDeviceProtectedStorageContext() { return this; }
    public abstract SharedPreferences getSharedPreferences(String name, int mode);
    public abstract File getNoBackupFilesDir();
    public abstract ApplicationInfo getApplicationInfo();
    public abstract PackageManager getPackageManager();
    public String getPackageName() { return "test.sleep"; }
}
