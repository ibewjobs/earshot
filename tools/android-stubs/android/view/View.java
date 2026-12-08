package android.view; import android.content.Context; public class View { public View(Context c){}
 public interface OnClickListener { void onClick(View v); } public void setOnClickListener(OnClickListener l){} public void setPadding(int a,int b,int c,int d){}
 public void setLayoutParams(ViewGroup.LayoutParams p){}
 public interface OnApplyWindowInsetsListener { WindowInsets onApplyWindowInsets(View v, WindowInsets i); } public void setOnApplyWindowInsetsListener(OnApplyWindowInsetsListener l){} }
