package android.os; public final class PowerManager { public static final int PARTIAL_WAKE_LOCK=1;
 public boolean isIgnoringBatteryOptimizations(String p){return false;} public WakeLock newWakeLock(int f,String t){return null;}
 public final class WakeLock { public void setReferenceCounted(boolean b){} public void acquire(){} public void release(){} public boolean isHeld(){return false;} } }
