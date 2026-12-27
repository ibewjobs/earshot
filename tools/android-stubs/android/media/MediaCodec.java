package android.media;
public class MediaCodec { public static final int INFO_TRY_AGAIN_LATER=-1,INFO_OUTPUT_FORMAT_CHANGED=-2;
 public static class BufferInfo { public int offset,size,flags; public long presentationTimeUs; }
 public static MediaCodec createDecoderByType(String t) throws java.io.IOException {return null;}
 public void configure(MediaFormat f,android.view.Surface s,MediaCrypto c,int fl){} public void start(){} public void stop(){} public void release(){}
 public int dequeueInputBuffer(long us){return 0;} public java.nio.ByteBuffer getInputBuffer(int i){return null;} public void queueInputBuffer(int i,int o,int s,long p,int f){}
 public int dequeueOutputBuffer(BufferInfo b,long us){return 0;} public java.nio.ByteBuffer getOutputBuffer(int i){return null;} public MediaFormat getOutputFormat(){return null;} public void releaseOutputBuffer(int i,boolean r){} }
