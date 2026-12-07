package android.content; public class Intent {
 public static final String ACTION_MAIN="",ACTION_BOOT_COMPLETED="",ACTION_MY_PACKAGE_REPLACED="";
 public static final int FLAG_ACTIVITY_NEW_TASK=1,FLAG_ACTIVITY_SINGLE_TOP=2;
 public Intent(Context c, Class<?> k){} public Intent(String a, android.net.Uri u){}
 public Intent setAction(String a){return this;} public String getAction(){return null;} public Intent addFlags(int f){return this;} }
