package com.usbdebugging.scrcpy.adb;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

/** ADB over TCP (target enabled with "adb tcpip 5555"). */
public final class TcpTransport implements AdbTransport {
    private final Socket socket;
    private final DataInputStream in;
    private final OutputStream out;
    private final String desc;

    public TcpTransport(String host, int port) throws IOException {
        socket = new Socket();
        socket.connect(new InetSocketAddress(host, port), 5000);
        socket.setTcpNoDelay(true);
        in = new DataInputStream(socket.getInputStream());
        out = socket.getOutputStream();
        desc = "TCP " + host + ":" + port;
    }

    @Override
    public void readFully(byte[] buf, int len) throws IOException {
        in.readFully(buf, 0, len);
    }

    @Override
    public synchronized void writeMessage(byte[] header, byte[] payload, int payloadLen) throws IOException {
        out.write(header);
        if (payloadLen > 0) {
            out.write(payload, 0, payloadLen);
        }
        out.flush();
    }

    @Override
    public String describe() {
        return desc;
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }
}
