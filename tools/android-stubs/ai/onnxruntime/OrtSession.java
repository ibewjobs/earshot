package ai.onnxruntime;
public class OrtSession implements AutoCloseable { public java.util.Set<String> getInputNames(){return null;}
 public Result run(java.util.Map<String, ? extends OnnxTensor> m) throws OrtException {return null;} public void close() throws OrtException {}
 public static class Result implements AutoCloseable { public OnnxValue get(int i){return null;} public void close(){} }
 public static class SessionOptions { public void setIntraOpNumThreads(int n) throws OrtException {} public void setInterOpNumThreads(int n) throws OrtException {} } }
