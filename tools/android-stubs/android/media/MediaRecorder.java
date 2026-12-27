package android.media; import android.content.Context; import java.io.*;
public class MediaRecorder { public MediaRecorder(Context c){}
 public static final class AudioSource { public static final int VOICE_RECOGNITION=6; }
 public static final class OutputFormat { public static final int OGG=11; }
 public static final class AudioEncoder { public static final int OPUS=7; }
 public interface OnErrorListener { void onError(MediaRecorder mr,int what,int extra); }
 public void setAudioSource(int s){} public void setOutputFormat(int f){} public void setAudioEncoder(int e){}
 public void setAudioSamplingRate(int r){} public void setAudioChannels(int c){} public void setAudioEncodingBitRate(int b){}
 public void setOutputFile(File f){} public void setOnErrorListener(OnErrorListener l){} public void prepare() throws IOException {}
 public void start(){} public void stop(){} public void release(){} public int getMaxAmplitude(){return 0;} }
