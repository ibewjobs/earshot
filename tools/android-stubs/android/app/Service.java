package android.app; import android.content.*; import android.os.IBinder;
public abstract class Service extends ContextWrapper {
 public static final int START_STICKY=1,START_NOT_STICKY=2,STOP_FOREGROUND_REMOVE=1;
 public void onCreate(){} public int onStartCommand(Intent i,int f,int id){return 0;} public void onDestroy(){}
 public abstract IBinder onBind(Intent i);
 public final void startForeground(int id, Notification n, int type){} public final void stopForeground(int flags){} public final void stopSelf(){} }
