package com.usbdebugging.scrcpy.adb;

import android.util.Base64;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;

import javax.crypto.Cipher;

/** The RSA key this app uses to authenticate to adbd, like ~/.android/adbkey on a PC. */
public final class AdbKey {
    private static final int KEY_BITS = 2048;
    private static final int KEY_WORDS = KEY_BITS / 32;

    // ASN.1 DigestInfo prefix for SHA-1: adbd verifies RSA_sign(NID_sha1, token)
    private static final byte[] SHA1_DIGEST_INFO = {
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
    };

    private final PrivateKey privateKey;
    private final RSAPublicKey publicKey;

    private AdbKey(PrivateKey privateKey, RSAPublicKey publicKey) {
        this.privateKey = privateKey;
        this.publicKey = publicKey;
    }

    public static synchronized AdbKey loadOrCreate(File dir) throws IOException {
        File priv = new File(dir, "adbkey");
        File pub = new File(dir, "adbkey.pub.der");
        try {
            KeyFactory kf = KeyFactory.getInstance("RSA");
            if (priv.exists() && pub.exists()) {
                PrivateKey pk = kf.generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(priv.toPath())));
                RSAPublicKey pubk = (RSAPublicKey) kf.generatePublic(new X509EncodedKeySpec(Files.readAllBytes(pub.toPath())));
                return new AdbKey(pk, pubk);
            }
            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(KEY_BITS);
            KeyPair kp = gen.generateKeyPair();
            write(priv, kp.getPrivate().getEncoded());
            write(pub, kp.getPublic().getEncoded());
            return new AdbKey(kp.getPrivate(), (RSAPublicKey) kp.getPublic());
        } catch (GeneralSecurityException e) {
            throw new IOException("Cannot load/create ADB key", e);
        }
    }

    private static void write(File f, byte[] data) throws IOException {
        try (OutputStream os = new FileOutputStream(f)) {
            os.write(data);
        }
    }

    public byte[] sign(byte[] token) throws IOException {
        try {
            Cipher c = Cipher.getInstance("RSA/ECB/PKCS1Padding");
            c.init(Cipher.ENCRYPT_MODE, privateKey);
            c.update(SHA1_DIGEST_INFO);
            return c.doFinal(token);
        } catch (GeneralSecurityException e) {
            throw new IOException("Cannot sign ADB token", e);
        }
    }

    /** Public key in adb's format: base64(android RSAPublicKey struct) + " name" + NUL. */
    public byte[] adbPublicKey(String name) {
        BigInteger n = publicKey.getModulus();
        BigInteger r32 = BigInteger.ONE.shiftLeft(32);
        BigInteger n0inv = r32.subtract(n.mod(r32).modInverse(r32)); // -1 / n[0] mod 2^32
        BigInteger rr = BigInteger.ONE.shiftLeft(KEY_BITS).modPow(BigInteger.valueOf(2), n);

        ByteBuffer bb = ByteBuffer.allocate(4 + 4 + KEY_WORDS * 4 * 2 + 4).order(ByteOrder.LITTLE_ENDIAN);
        bb.putInt(KEY_WORDS);
        bb.putInt(n0inv.intValue());
        putWords(bb, n);
        putWords(bb, rr);
        bb.putInt(publicKey.getPublicExponent().intValue());

        String b64 = Base64.encodeToString(bb.array(), Base64.NO_WRAP);
        byte[] s = (b64 + " " + name).getBytes(StandardCharsets.UTF_8);
        byte[] out = new byte[s.length + 1];
        System.arraycopy(s, 0, out, 0, s.length);
        return out;
    }

    private static void putWords(ByteBuffer bb, BigInteger v) {
        BigInteger mask = BigInteger.ONE.shiftLeft(32).subtract(BigInteger.ONE);
        for (int i = 0; i < KEY_WORDS; i++) {
            bb.putInt(v.and(mask).intValue());
            v = v.shiftRight(32);
        }
    }
}
