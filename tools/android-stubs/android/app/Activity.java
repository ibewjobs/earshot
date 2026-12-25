package android.app; import android.content.*; import android.os.Bundle; import android.view.View;
public class Activity extends ContextWrapper {
 protected void onCreate(Bundle b){} protected void onResume(){} protected void onPause(){} protected void onNewIntent(Intent i){}
 public void setIntent(Intent i){} public void finish(){} public boolean isFinishing(){return false;} public boolean isDestroyed(){return false;} public void onBackPressed(){} public void setContentView(View v){}
 public final void requestPermissions(String[] p,int c){} public void onRequestPermissionsResult(int c,String[] p,int[] r){} }
