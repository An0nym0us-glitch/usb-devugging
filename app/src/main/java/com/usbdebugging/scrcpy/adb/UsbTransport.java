package com.usbdebugging.scrcpy.adb;

import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;

import java.io.IOException;

/** ADB over USB, using this phone as USB host (OTG). */
public final class UsbTransport implements AdbTransport {
    private static final int ADB_CLASS = 0xff;
    private static final int ADB_SUBCLASS = 0x42;
    private static final int ADB_PROTOCOL = 0x01;
    private static final int CHUNK = 16384;
    private static final int WRITE_TIMEOUT_MS = 5000;

    private final UsbDevice device;
    private final UsbDeviceConnection connection;
    private final UsbInterface iface;
    private final UsbEndpoint in;
    private final UsbEndpoint out;
    private final Object writeLock = new Object();
    private volatile boolean closed;

    public static UsbInterface findAdbInterface(UsbDevice device) {
        for (int i = 0; i < device.getInterfaceCount(); i++) {
            UsbInterface itf = device.getInterface(i);
            if (itf.getInterfaceClass() == ADB_CLASS && itf.getInterfaceSubclass() == ADB_SUBCLASS
                    && itf.getInterfaceProtocol() == ADB_PROTOCOL) {
                return itf;
            }
        }
        return null;
    }

    public UsbTransport(UsbManager manager, UsbDevice device) throws IOException {
        this.device = device;
        iface = findAdbInterface(device);
        if (iface == null) {
            throw new IOException("No ADB interface on this USB device. Enable USB debugging on it.");
        }
        UsbEndpoint epIn = null, epOut = null;
        for (int i = 0; i < iface.getEndpointCount(); i++) {
            UsbEndpoint ep = iface.getEndpoint(i);
            if (ep.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK) continue;
            if (ep.getDirection() == UsbConstants.USB_DIR_IN) epIn = ep;
            else epOut = ep;
        }
        if (epIn == null || epOut == null) {
            throw new IOException("ADB interface has no bulk endpoints");
        }
        in = epIn;
        out = epOut;
        connection = manager.openDevice(device);
        if (connection == null) {
            throw new IOException("Cannot open USB device (permission denied?)");
        }
        if (!connection.claimInterface(iface, true)) {
            connection.close();
            throw new IOException("Cannot claim the ADB USB interface");
        }
    }

    @Override
    public void readFully(byte[] buf, int len) throws IOException {
        int off = 0;
        while (off < len) {
            if (closed) throw new IOException("USB transport closed");
            int r = connection.bulkTransfer(in, buf, off, Math.min(CHUNK, len - off), 0);
            if (r < 0) {
                throw new IOException("USB read failed (device disconnected?)");
            }
            off += r;
        }
    }

    @Override
    public void writeMessage(byte[] header, byte[] payload, int payloadLen) throws IOException {
        synchronized (writeLock) {
            write(header, header.length);
            if (payloadLen > 0) {
                write(payload, payloadLen);
                // adbd reads in large blocks: terminate transfers that end on a packet boundary
                if (payloadLen % out.getMaxPacketSize() == 0) {
                    connection.bulkTransfer(out, new byte[0], 0, WRITE_TIMEOUT_MS);
                }
            }
        }
    }

    private void write(byte[] data, int len) throws IOException {
        int off = 0;
        while (off < len) {
            if (closed) throw new IOException("USB transport closed");
            int w = connection.bulkTransfer(out, data, off, Math.min(CHUNK, len - off), WRITE_TIMEOUT_MS);
            if (w < 0) {
                throw new IOException("USB write failed (device disconnected?)");
            }
            off += w;
        }
    }

    @Override
    public String describe() {
        String name = device.getProductName();
        return "USB " + (name != null ? name : device.getDeviceName());
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        try {
            connection.releaseInterface(iface);
        } catch (Exception ignored) {
        }
        connection.close();
    }
}
