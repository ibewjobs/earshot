package android.widget; import android.content.Context; public class LinearLayout extends android.view.ViewGroup { public static final int VERTICAL=1,HORIZONTAL=0;
 public LinearLayout(Context c){super(c);} public void setOrientation(int o){}
 public static class LayoutParams extends android.view.ViewGroup.LayoutParams { public int topMargin; public LayoutParams(int w,int h){super(w,h);} public LayoutParams(int w,int h,float wt){super(w,h);} public LayoutParams(LayoutParams o){super(o);} } }
