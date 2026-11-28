package com.usbdebugging.scrcpy.adb;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** One message of the ADB wire protocol (see adb's protocol.txt). */
public final class AdbMessage {
    public static final int A_SYNC = 0x434e5953;
    public static final int A_CNXN = 0x4e584e43;
    public static final int A_OPEN = 0x4e45504f;
    public static final int A_OKAY = 0x59414b4f;
    public static final int A_CLSE = 0x45534c43;
    public static final int A_WRTE = 0x45545257;
    public static final int A_AUTH = 0x48545541;
    public static final int A_STLS = 0x534c5453;

    public static final int AUTH_TOKEN = 1;
    public static final int AUTH_SIGNATURE = 2;
    public static final int AUTH_RSAPUBLICKEY = 3;

    public static final int VERSION = 0x01000001;
    public static final int MAX_PAYLOAD = 1024 * 1024;
    public static final int HEADER_SIZE = 24;

    public final int command;
    public final int arg0;
    public final int arg1;
    public final byte[] payload;

    public AdbMessage(int command, int arg0, int arg1, byte[] payload) {
        this.command = command;
        this.arg0 = arg0;
        this.arg1 = arg1;
        this.payload = payload == null ? new byte[0] : payload;
    }

    public static byte[] header(int command, int arg0, int arg1, byte[] payload, int len) {
        int checksum = 0;
        for (int i = 0; i < len; i++) {
            checksum += payload[i] & 0xff;
        }
        ByteBuffer bb = ByteBuffer.allocate(HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN);
        bb.putInt(command);
        bb.putInt(arg0);
        bb.putInt(arg1);
        bb.putInt(len);
        bb.putInt(checksum);
        bb.putInt(~command);
        return bb.array();
    }

    public static String name(int cmd) {
        switch (cmd) {
            case A_SYNC: return "SYNC";
            case A_CNXN: return "CNXN";
            case A_OPEN: return "OPEN";
            case A_OKAY: return "OKAY";
            case A_CLSE: return "CLSE";
            case A_WRTE: return "WRTE";
            case A_AUTH: return "AUTH";
            case A_STLS: return "STLS";
            default: return String.format("0x%08x", cmd);
        }
    }
}
