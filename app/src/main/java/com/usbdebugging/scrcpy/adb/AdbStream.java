package com.usbdebugging.scrcpy.adb;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.LinkedBlockingQueue;

/** One ADB stream (like a socket), exposed as Input/OutputStreams. */
public final class AdbStream implements Closeable {
    private static final byte[] EOF = new byte[0];

    private final AdbConnection connection;
    private final int localId;
    private final LinkedBlockingQueue<byte[]> incoming = new LinkedBlockingQueue<>();
    private final Object lock = new Object();

    private volatile int remoteId;
    private volatile boolean remoteClosed;
    private volatile boolean localClosed;
    private boolean writeReady;

    private final InputStream inputStream = new In();
    private final OutputStream outputStream = new Out();

    AdbStream(AdbConnection connection, int localId) {
        this.connection = connection;
        this.localId = localId;
    }

    void awaitOpen(long timeoutMs) throws IOException, InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        synchronized (lock) {
            while (remoteId == 0 && !remoteClosed) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) throw new IOException("timeout");
                lock.wait(left);
            }
            if (remoteId == 0) throw new IOException("refused by device");
        }
    }

    void onOkay(int remote) {
        synchronized (lock) {
            if (remoteId == 0) remoteId = remote;
            writeReady = true;
            lock.notifyAll();
        }
    }

    void onData(byte[] data) {
        if (data.length > 0) incoming.add(data);
    }

    void onRemoteClose() {
        synchronized (lock) {
            remoteClosed = true;
            lock.notifyAll();
        }
        incoming.add(EOF);
    }

    public InputStream getInputStream() {
        return inputStream;
    }

    public OutputStream getOutputStream() {
        return outputStream;
    }

    public boolean isClosed() {
        return remoteClosed || localClosed;
    }

    public void write(byte[] data, int off, int len) throws IOException {
        while (len > 0) {
            int chunk = Math.min(len, connection.getMaxPayload());
            synchronized (lock) {
                while (!writeReady && !remoteClosed && !localClosed) {
                    try {
                        lock.wait();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IOException("interrupted");
                    }
                }
                if (remoteClosed || localClosed) throw new IOException("Stream closed");
                writeReady = false;
            }
            byte[] buf;
            if (off == 0 && chunk == data.length) {
                buf = data;
            } else {
                buf = new byte[chunk];
                System.arraycopy(data, off, buf, 0, chunk);
            }
            connection.send(AdbMessage.A_WRTE, localId, remoteId, buf, chunk);
            off += chunk;
            len -= chunk;
        }
    }

    /** Reads until the remote side closes the stream. */
    public byte[] readAll() throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int r;
        while ((r = inputStream.read(buf)) != -1) {
            bos.write(buf, 0, r);
        }
        return bos.toByteArray();
    }

    @Override
    public void close() {
        if (localClosed) return;
        localClosed = true;
        synchronized (lock) {
            lock.notifyAll();
        }
        connection.forget(localId);
        if (!remoteClosed && remoteId != 0) {
            try {
                connection.send(AdbMessage.A_CLSE, localId, remoteId, null, 0);
            } catch (IOException ignored) {
            }
        }
        incoming.add(EOF);
    }

    private final class In extends InputStream {
        private byte[] current;
        private int pos;

        private boolean fill() throws IOException {
            while (current == null || pos >= current.length) {
                if (current == EOF) return false;
                try {
                    current = incoming.take();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("interrupted");
                }
                pos = 0;
                if (current == EOF) return false;
            }
            return true;
        }

        @Override
        public int read() throws IOException {
            if (!fill()) return -1;
            return current[pos++] & 0xff;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) return 0;
            if (!fill()) return -1;
            int n = Math.min(len, current.length - pos);
            System.arraycopy(current, pos, b, off, n);
            pos += n;
            return n;
        }

        @Override
        public void close() {
            AdbStream.this.close();
        }
    }

    private final class Out extends OutputStream {
        @Override
        public void write(int b) throws IOException {
            AdbStream.this.write(new byte[]{(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            AdbStream.this.write(b, off, len);
        }

        @Override
        public void close() {
            AdbStream.this.close();
        }
    }
}
