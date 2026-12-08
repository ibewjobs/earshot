package android.view; import android.content.Context; public class ViewGroup extends View { public ViewGroup(Context c){super(c);}
 public void addView(View v){} public void addView(View v, LayoutParams p){}
 public static class LayoutParams { public static final int WRAP_CONTENT=-2, MATCH_PARENT=-1; public LayoutParams(int w,int h){} public LayoutParams(LayoutParams o){} } }
