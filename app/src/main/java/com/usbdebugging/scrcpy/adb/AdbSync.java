package com.usbdebugging.scrcpy.adb;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** "adb push" through the sync: service. */
public final class AdbSync {
    private static final int CHUNK = 64 * 1024;

    private AdbSync() {
    }

    public static void push(AdbConnection conn, InputStream data, String remotePath, int mode)
            throws IOException, InterruptedException {
        try (AdbStream s = conn.open("sync:")) {
            byte[] spec = (remotePath + "," + mode).getBytes(StandardCharsets.UTF_8);
            s.write(request("SEND", spec.length, spec, spec.length), 0, 8 + spec.length);

            byte[] buf = new byte[CHUNK];
            int r;
            while ((r = readUpTo(data, buf)) > 0) {
                byte[] req = request("DATA", r, buf, r);
                s.write(req, 0, req.length);
            }
            byte[] done = request("DONE", (int) (System.currentTimeMillis() / 1000), null, 0);
            s.write(done, 0, done.length);

            DataInputStream in = new DataInputStream(s.getInputStream());
            byte[] resp = new byte[8];
            in.readFully(resp);
            String id = new String(resp, 0, 4, StandardCharsets.US_ASCII);
            int len = ByteBuffer.wrap(resp, 4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
            if (!"OKAY".equals(id)) {
                String msg = "";
                if ("FAIL".equals(id) && len > 0 && len < 65536) {
                    byte[] m = new byte[len];
                    in.readFully(m);
                    msg = new String(m, StandardCharsets.UTF_8);
                }
                throw new IOException("push failed: " + id + " " + msg);
            }
            byte[] quit = request("QUIT", 0, null, 0);
            s.write(quit, 0, quit.length);
        }
    }

    private static int readUpTo(InputStream in, byte[] buf) throws IOException {
        int off = 0;
        while (off < buf.length) {
            int r = in.read(buf, off, buf.length - off);
            if (r < 0) break;
            off += r;
        }
        return off;
    }

    private static byte[] request(String id, int value, byte[] payload, int len) {
        ByteBuffer bb = ByteBuffer.allocate(8 + len).order(ByteOrder.LITTLE_ENDIAN);
        bb.put(id.getBytes(StandardCharsets.US_ASCII));
        bb.putInt(value);
        if (len > 0) bb.put(payload, 0, len);
        return bb.array();
    }
}
