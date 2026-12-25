package android.app; import android.content.Context;
public class Notification { public static final int FOREGROUND_SERVICE_IMMEDIATE=1;
 public abstract static class Style {}
 public static class BigTextStyle extends Style { public BigTextStyle bigText(CharSequence c){return this;} }
 public static class Builder { public Builder(Context c,String ch){}
  public Builder setSmallIcon(int i){return this;} public Builder setContentTitle(CharSequence t){return this;}
  public Builder setContentText(CharSequence t){return this;} public Builder setOngoing(boolean b){return this;}
  public Builder setOnlyAlertOnce(boolean b){return this;} public Builder setContentIntent(PendingIntent p){return this;}
  public Builder setForegroundServiceBehavior(int b){return this;} public Builder setStyle(Style s){return this;}
  public Builder setAutoCancel(boolean b){return this;} public Builder setGroup(String g){return this;} public Notification build(){return null;} } }
