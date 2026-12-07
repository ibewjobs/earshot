package android.content; import java.io.File;
public class ContextWrapper extends Context {
 public Context getApplicationContext(){return null;} public <T> T getSystemService(Class<T> c){return null;}
 public SharedPreferences getSharedPreferences(String n,int m){return null;} public int checkSelfPermission(String p){return 0;}
 public File getFilesDir(){return null;} public ComponentName startForegroundService(Intent i){return null;}
 public void startActivity(Intent i){} public String getPackageName(){return null;} public android.content.res.Resources getResources(){return null;} }
