package com.usbdebugging.scrcpy.adb;

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** A minimal ADB host implementation: connection handshake, RSA auth and multiplexed streams. */
public final class AdbConnection implements Closeable {

    public interface Listener {
        /** Called when the target must show "Allow USB debugging?". */
        void onAuthorizationRequired();
    }

    private final AdbTransport transport;
    private final AdbKey key;
    private final String keyName;
    private final Map<Integer, AdbStream> streams = new ConcurrentHashMap<>();
    private final AtomicInteger nextLocalId = new AtomicInteger(1);
    private final Object stateLock = new Object();

    private volatile int maxPayload = 4096;
    private volatile boolean connected;
    private volatile boolean closed;
    private volatile IOException failure;
    private String deviceBanner = "";
    private Thread reader;

    public AdbConnection(AdbTransport transport, AdbKey key, String keyName) {
        this.transport = transport;
        this.key = key;
        this.keyName = keyName;
    }

    public void connect(Listener listener, long timeoutMs) throws IOException, InterruptedException {
        reader = new Thread(() -> readLoop(listener), "adb-reader");
        reader.setDaemon(true);
        reader.start();

        byte[] banner = "host::\0".getBytes(StandardCharsets.UTF_8);
        send(AdbMessage.A_CNXN, AdbMessage.VERSION, AdbMessage.MAX_PAYLOAD, banner, banner.length);

        long deadline = System.currentTimeMillis() + timeoutMs;
        synchronized (stateLock) {
            while (!connected && failure == null && !closed) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) {
                    throw new IOException("Timed out waiting for the device to accept the connection. "
                            + "Check the \"Allow USB debugging\" prompt on the other phone.");
                }
                stateLock.wait(left);
            }
        }
        if (failure != null) throw failure;
        if (closed) throw new IOException("Connection closed");
    }

    public String getDeviceBanner() {
        return deviceBanner;
    }

    int getMaxPayload() {
        return maxPayload;
    }

    private void readLoop(Listener listener) {
        boolean sentSignature = false;
        boolean sentPublicKey = false;
        byte[] header = new byte[AdbMessage.HEADER_SIZE];
        try {
            while (!closed) {
                transport.readFully(header, header.length);
                ByteBuffer bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
                int cmd = bb.getInt();
                int arg0 = bb.getInt();
                int arg1 = bb.getInt();
                int len = bb.getInt();
                bb.getInt(); // checksum
                int magic = bb.getInt();
                if (magic != ~cmd) {
                    throw new IOException("Corrupted ADB message header");
                }
                byte[] payload = new byte[len];
                if (len > 0) {
                    transport.readFully(payload, len);
                }

                switch (cmd) {
                    case AdbMessage.A_AUTH:
                        if (arg0 != AdbMessage.AUTH_TOKEN) break;
                        if (!sentSignature) {
                            sentSignature = true;
                            byte[] sig = key.sign(payload);
                            send(AdbMessage.A_AUTH, AdbMessage.AUTH_SIGNATURE, 0, sig, sig.length);
                        } else if (!sentPublicKey) {
                            sentPublicKey = true;
                            byte[] pub = key.adbPublicKey(keyName);
                            send(AdbMessage.A_AUTH, AdbMessage.AUTH_RSAPUBLICKEY, 0, pub, pub.length);
                            if (listener != null) listener.onAuthorizationRequired();
                        }
                        break;
                    case AdbMessage.A_CNXN:
                        maxPayload = Math.max(256, Math.min(arg1, AdbMessage.MAX_PAYLOAD));
                        deviceBanner = new String(payload, StandardCharsets.UTF_8).trim();
                        synchronized (stateLock) {
                            connected = true;
                            stateLock.notifyAll();
                        }
                        break;
                    case AdbMessage.A_STLS:
                        throw new IOException("The device requires TLS (Android 11+ wireless debugging pairing), "
                                + "which is not supported. Use USB, or run \"adb tcpip 5555\" on the target.");
                    case AdbMessage.A_OKAY: {
                        AdbStream s = streams.get(arg1);
                        if (s != null) s.onOkay(arg0);
                        break;
                    }
                    case AdbMessage.A_WRTE: {
                        AdbStream s = streams.get(arg1);
                        if (s == null) {
                            send(AdbMessage.A_CLSE, 0, arg0, null, 0);
                        } else {
                            s.onData(payload);
                            send(AdbMessage.A_OKAY, arg1, arg0, null, 0);
                        }
                        break;
                    }
                    case AdbMessage.A_CLSE: {
                        AdbStream s = streams.remove(arg1);
                        if (s != null) s.onRemoteClose();
                        break;
                    }
                    default:
                        break;
                }
            }
        } catch (IOException e) {
            fail(e);
        } catch (RuntimeException e) {
            fail(new IOException(e));
        }
    }

    private void fail(IOException e) {
        synchronized (stateLock) {
            if (failure == null && !closed) failure = e;
            stateLock.notifyAll();
        }
        for (AdbStream s : streams.values()) {
            s.onRemoteClose();
        }
        streams.clear();
    }

    void send(int cmd, int arg0, int arg1, byte[] payload, int len) throws IOException {
        if (failure != null) throw failure;
        transport.writeMessage(AdbMessage.header(cmd, arg0, arg1, payload, len), payload, len);
    }

    /** Opens a stream to an adbd service, e.g. "shell:ls" or "localabstract:name". */
    public AdbStream open(String destination) throws IOException, InterruptedException {
        if (!connected) throw new IOException("Not connected");
        int localId = nextLocalId.getAndIncrement();
        AdbStream stream = new AdbStream(this, localId);
        streams.put(localId, stream);
        byte[] dest = (destination + "\0").getBytes(StandardCharsets.UTF_8);
        send(AdbMessage.A_OPEN, localId, 0, dest, dest.length);
        try {
            stream.awaitOpen(10000);
        } catch (IOException e) {
            streams.remove(localId);
            throw new IOException("Cannot open \"" + destination + "\": " + e.getMessage());
        }
        return stream;
    }

    void forget(int localId) {
        streams.remove(localId);
    }

    /** Runs a shell command and returns its output. */
    public String shell(String command) throws IOException, InterruptedException {
        try (AdbStream s = open("shell:" + command)) {
            return new String(s.readAll(), StandardCharsets.UTF_8);
        }
    }

    public boolean isAlive() {
        return connected && failure == null && !closed;
    }

    @Override
    public void close() {
        closed = true;
        for (AdbStream s : streams.values()) {
            s.onRemoteClose();
        }
        streams.clear();
        try {
            transport.close();
        } catch (IOException ignored) {
        }
        synchronized (stateLock) {
            stateLock.notifyAll();
        }
    }
}
