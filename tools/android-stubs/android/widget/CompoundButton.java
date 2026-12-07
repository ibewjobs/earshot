package android.widget; import android.content.Context; public class CompoundButton extends Button { public CompoundButton(Context c){super(c);}
 public interface OnCheckedChangeListener { void onCheckedChanged(CompoundButton b, boolean on); }
 public void setChecked(boolean b){} public void setOnCheckedChangeListener(OnCheckedChangeListener l){} }
