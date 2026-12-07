package android.content; import java.io.File;
public abstract class Context {
 public static final int MODE_PRIVATE=0;
 public abstract Context getApplicationContext();
 public abstract <T> T getSystemService(Class<T> c);
 public abstract SharedPreferences getSharedPreferences(String n,int m);
 public abstract int checkSelfPermission(String p);
 public abstract File getFilesDir();
 public abstract ComponentName startForegroundService(Intent i);
 public abstract void startActivity(Intent i);
 public abstract String getPackageName();
 public abstract android.content.res.Resources getResources();
}
