package android.bluetooth; public final class BluetoothGatt { public static final int GATT_SUCCESS=0, CONNECTION_PRIORITY_HIGH=1;
 public void disconnect(){} public void close(){} public boolean requestMtu(int m){return true;} public boolean discoverServices(){return true;}
 public BluetoothGattService getService(java.util.UUID u){return null;} public boolean requestConnectionPriority(int p){return true;}
 public boolean readCharacteristic(BluetoothGattCharacteristic c){return true;}
 public boolean setCharacteristicNotification(BluetoothGattCharacteristic c, boolean e){return true;}
 public int writeCharacteristic(BluetoothGattCharacteristic c, byte[] v, int t){return 0;}
 public int writeDescriptor(BluetoothGattDescriptor d, byte[] v){return 0;} }
