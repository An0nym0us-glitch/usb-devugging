package com.usbdebugging.scrcpy.adb;

import java.io.Closeable;
import java.io.IOException;

/** A raw byte pipe to a device's adbd (USB bulk endpoints or a TCP socket). */
public interface AdbTransport extends Closeable {
    /** Reads exactly {@code len} bytes. */
    void readFully(byte[] buf, int len) throws IOException;

    /** Writes one ADB message (header + payload) atomically. */
    void writeMessage(byte[] header, byte[] payload, int payloadLen) throws IOException;

    String describe();
}
