package android.app; import android.content.Context;
public class AlertDialog { public void dismiss(){}
 public interface OnClick { void onClick(Object d, int which); }
 public static class Builder { public Builder(Context c){}
  public Builder setMessage(CharSequence m){return this;} public Builder setTitle(CharSequence t){return this;}
  public Builder setCancelable(boolean b){return this;} public Builder setNegativeButton(CharSequence t, OnClick l){return this;} public Builder setPositiveButton(CharSequence t, OnClick l){return this;}
  public Builder setItems(CharSequence[] items, OnClick l){return this;} public AlertDialog show(){return null;} } }
