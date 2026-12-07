package de.fabio.hg6puls;

import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import java.util.Locale;
import java.util.UUID;

/** Captured AS20 BLE profile; packet semantics remain experimental. */
final class As20Profile {
    static UUID uuid(String s) {return UUID.fromString("0000"+s+"-0000-1000-8000-00805f9b34fb");}
    static final UUID INFO=uuid("180A"), SERVICE=uuid("FFF0"), WRITE=uuid("FFF8"), STATUS=uuid("FFF9"),
        AE_SERVICE=uuid("AE00"), AE_WRITE=uuid("AE01"), AE_NOTIFY=uuid("AE02"), ADVERTISING=uuid("AF30");
    static final byte[] LAUFEN={(byte)0xB1,0x0C,0x07,0,0,0,0,0,0,0,(byte)0xBA};
    static final byte[] GEHEN={(byte)0xB1,0x0C,0x07,0,0,0,0x03,0,0,0,(byte)0xB9};
    static String shortId(UUID id) {return id.toString().substring(4,8).toUpperCase(Locale.ROOT);}
    static String hex(byte[] data) {
        if(data==null) return "";
        StringBuilder b=new StringBuilder();
        for(byte v:data) b.append(String.format(Locale.ROOT,"%02X ",v&255));
        return b.toString().trim();
    }
    static byte[] information(UUID id) {
            switch(shortId(id)) {
                case "2A29": return new byte[]{0x26};
                case "2A24": return new byte[]{(byte)0xFE};
                case "2A25": return ascii("REMOTE");
                case "2A27": return ascii("AS20_Rev07");
                case "2A26":
                case "2A28": return ascii("3.00.52");
                case "2A23": return new byte[]{0x31,0x43,0x3A,0x31,0x43,0x3A,0x45,0x43,0x3A,0x39,0x34,0x3A,0x36,0x32,0x3A,0x30,0x46,0x00};
                default: return null;
            }
        }
    static byte[] ascii(String value) { return value.getBytes(java.nio.charset.StandardCharsets.US_ASCII); }
    static BluetoothGattService deviceInformation() {
            BluetoothGattService s=new BluetoothGattService(uuid("180A"),BluetoothGattService.SERVICE_TYPE_PRIMARY);
            for(String id:new String[]{"2A29","2A24","2A25","2A27","2A26","2A28","2A23"}) {
                s.addCharacteristic(new BluetoothGattCharacteristic(uuid(id),BluetoothGattCharacteristic.PROPERTY_READ,BluetoothGattCharacteristic.PERMISSION_READ));
            }
            return s;
        }

    static BluetoothGattCharacteristic notifyCharacteristic(UUID id) {
        BluetoothGattCharacteristic c=new BluetoothGattCharacteristic(id,BluetoothGattCharacteristic.PROPERTY_NOTIFY,0);
        c.addDescriptor(new BluetoothGattDescriptor(uuid("2902"),BluetoothGattDescriptor.PERMISSION_READ|BluetoothGattDescriptor.PERMISSION_WRITE));
        return c;
    }
    static BluetoothGattService channel(UUID service,UUID write,UUID notify) {
        BluetoothGattService s=new BluetoothGattService(service,BluetoothGattService.SERVICE_TYPE_PRIMARY);
        s.addCharacteristic(new BluetoothGattCharacteristic(write,BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,BluetoothGattCharacteristic.PERMISSION_WRITE));
        s.addCharacteristic(notifyCharacteristic(notify));
        return s;
    }
}
