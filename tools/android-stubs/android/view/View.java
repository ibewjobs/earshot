package android.view; import android.content.Context; public class View { public View(Context c){}
 public interface OnClickListener { void onClick(View v); } public void setOnClickListener(OnClickListener l){} public void setPadding(int a,int b,int c,int d){}
 public static final int VISIBLE=0,GONE=8; public void setVisibility(int v){} public void setEnabled(boolean b){} public void setId(int i){}
 public void setLayoutParams(ViewGroup.LayoutParams p){}
 public interface OnApplyWindowInsetsListener { WindowInsets onApplyWindowInsets(View v, WindowInsets i); } public void setOnApplyWindowInsetsListener(OnApplyWindowInsetsListener l){} }
