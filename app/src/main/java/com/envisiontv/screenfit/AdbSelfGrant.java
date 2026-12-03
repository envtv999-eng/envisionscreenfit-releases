package com.envisiontv.screenfit;

import android.content.Context;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import javax.crypto.Cipher;

/**
 * A tiny built-in ADB client. It connects to the box's own network ADB (port 5555), so the
 * box can grant this app its permission with no PC. The first time, the box shows an
 * "Allow network debugging?" prompt that the user accepts with the remote.
 */
final class AdbSelfGrant {
    private AdbSelfGrant() {}

    interface Progress {
        void onStatus(int stringRes);
    }

    private static final int CNXN = 0x4e584e43, AUTH = 0x48545541, OPEN = 0x4e45504f,
            OKAY = 0x59414b4f, CLSE = 0x45534c43, WRTE = 0x45545257;
    private static final int AUTH_TOKEN = 1, AUTH_SIGNATURE = 2, AUTH_RSAPUBLICKEY = 3;
    private static final int PORT = 5555;

    /** Returns true when the permission was granted. */
    static boolean grant(Context c, Progress p) {
        String cmd = "pm grant " + c.getPackageName() + " android.permission.WRITE_SECURE_SETTINGS";
        KeyPair kp;
        try {
            kp = loadOrCreateKey(c);
        } catch (Exception e) {
            return false;
        }
        for (String host : hosts()) {
            try {
                p.onStatus(R.string.adb_connecting);
                shell(host, PORT, kp, cmd, p);
                if (Overscan.hasPermission(c)) return true;
            } catch (Exception ignored) {
                // try the next address
            }
        }
        return Overscan.hasPermission(c);
    }

    private static List<String> hosts() {
        List<String> list = new ArrayList<>();
        list.add("127.0.0.1");
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address) list.add(a.getHostAddress());
                }
            }
        } catch (Throwable ignored) { }
        return list;
    }

    private static String shell(String host, int port, KeyPair kp, String cmd, Progress p) throws Exception {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), 2500);
            s.setSoTimeout(8000);
            DataInputStream in = new DataInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();

            send(out, CNXN, 0x01000000, 4096, "host::\0".getBytes("UTF-8"));
            boolean sentSig = false, sentKey = false;
            while (true) {
                int[] h = new int[3];
                byte[] data = read(in, h);
                if (h[0] == CNXN) break;
                if (h[0] != AUTH || h[1] != AUTH_TOKEN) continue;
                if (!sentSig) {
                    send(out, AUTH, AUTH_SIGNATURE, 0, sign(kp.getPrivate(), data));
                    sentSig = true;
                } else if (!sentKey) {
                    send(out, AUTH, AUTH_RSAPUBLICKEY, 0, publicKeyPayload((RSAPublicKey) kp.getPublic()));
                    sentKey = true;
                    p.onStatus(R.string.adb_prompt);
                    s.setSoTimeout(120000); // wait for the user to press Allow
                } else {
                    throw new IOException("not allowed");
                }
            }

            p.onStatus(R.string.adb_granting);
            s.setSoTimeout(15000);
            send(out, OPEN, 1, 0, ("shell:" + cmd + "\0").getBytes("UTF-8"));
            ByteArrayOutputStream result = new ByteArrayOutputStream();
            int remote = 0;
            while (true) {
                int[] h = new int[3];
                byte[] data = read(in, h);
                if (h[0] == OKAY) {
                    remote = h[1];
                } else if (h[0] == WRTE) {
                    result.write(data);
                    send(out, OKAY, 1, h[1], null);
                } else if (h[0] == CLSE) {
                    send(out, CLSE, 1, h[1] != 0 ? h[1] : remote, null);
                    break;
                }
            }
            return result.toString("UTF-8");
        }
    }

    private static void send(OutputStream out, int cmd, int a0, int a1, byte[] data) throws IOException {
        int len = data == null ? 0 : data.length;
        int sum = 0;
        for (int i = 0; i < len; i++) sum += data[i] & 0xff;
        ByteBuffer b = ByteBuffer.allocate(24 + len).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(cmd).putInt(a0).putInt(a1).putInt(len).putInt(sum).putInt(~cmd);
        if (len > 0) b.put(data);
        out.write(b.array());
        out.flush();
    }

    private static byte[] read(DataInputStream in, int[] head) throws IOException {
        byte[] h = new byte[24];
        in.readFully(h);
        ByteBuffer b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN);
        head[0] = b.getInt(0);
        head[1] = b.getInt(4);
        head[2] = b.getInt(8);
        int len = b.getInt(12);
        if (len < 0 || len > 1024 * 1024) throw new IOException("bad length");
        byte[] data = new byte[len];
        in.readFully(data);
        return data;
    }

    /** ADB signs the 20-byte token as if it were a SHA-1 digest (PKCS#1 v1.5, 2048-bit key). */
    private static byte[] sign(PrivateKey key, byte[] token) throws Exception {
        byte[] digestInfo = {0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14};
        byte[] block = new byte[256];
        block[0] = 0x00;
        block[1] = 0x01;
        int ffEnd = 256 - 20 - digestInfo.length - 1;
        for (int i = 2; i < ffEnd; i++) block[i] = (byte) 0xff;
        block[ffEnd] = 0x00;
        System.arraycopy(digestInfo, 0, block, ffEnd + 1, digestInfo.length);
        System.arraycopy(token, 0, block, 256 - 20, Math.min(20, token.length));
        Cipher c = Cipher.getInstance("RSA/ECB/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key);
        return c.doFinal(block);
    }

    /** Android's adb public-key format: base64(mincrypt RSAPublicKey) + " name\0". */
    private static byte[] publicKeyPayload(RSAPublicKey pub) throws Exception {
        final int words = 64;
        BigInteger r32 = BigInteger.ZERO.setBit(32);
        BigInteger n = pub.getModulus();
        BigInteger r = BigInteger.ZERO.setBit(words * 32);
        BigInteger rr = r.modPow(BigInteger.valueOf(2), n);
        BigInteger n0inv = n.remainder(r32).modInverse(r32);

        ByteBuffer b = ByteBuffer.allocate(4 + 4 + words * 4 * 2 + 4).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(words);
        b.putInt(n0inv.negate().intValue());
        BigInteger nn = n;
        for (int i = 0; i < words; i++) {
            BigInteger[] qr = nn.divideAndRemainder(r32);
            nn = qr[0];
            b.putInt(qr[1].intValue());
        }
        for (int i = 0; i < words; i++) {
            BigInteger[] qr = rr.divideAndRemainder(r32);
            rr = qr[0];
            b.putInt(qr[1].intValue());
        }
        b.putInt(pub.getPublicExponent().intValue());
        String text = Base64.encodeToString(b.array(), Base64.NO_WRAP) + " envision@screenfit\0";
        return text.getBytes("UTF-8");
    }

    private static KeyPair loadOrCreateKey(Context c) throws Exception {
        File priv = new File(c.getFilesDir(), "adbkey");
        File pub = new File(c.getFilesDir(), "adbkey.pub");
        KeyFactory kf = KeyFactory.getInstance("RSA");
        if (priv.exists() && pub.exists()) {
            try {
                PrivateKey pk = kf.generatePrivate(new PKCS8EncodedKeySpec(readAll(priv)));
                PublicKey pu = kf.generatePublic(new X509EncodedKeySpec(readAll(pub)));
                return new KeyPair(pu, pk);
            } catch (Exception ignored) { }
        }
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        KeyPair kp = g.generateKeyPair();
        writeAll(priv, kp.getPrivate().getEncoded());
        writeAll(pub, kp.getPublic().getEncoded());
        return kp;
    }

    private static byte[] readAll(File f) throws IOException {
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            return o.toByteArray();
        }
    }

    private static void writeAll(File f, byte[] d) throws IOException {
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(d);
        }
    }
}
