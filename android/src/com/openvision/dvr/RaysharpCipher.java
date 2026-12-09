package com.openvision.dvr;

import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Implementação nativa do algoritmo de permutação de bits Raysharp / E.C.D Mobile (Porta 9000).
 * Permite conexão direta ao DVR (RSNetSetEncription=1) sem depender de biblioteca C++ ou PC.
 */
public final class RaysharpCipher {

    private static final ConcurrentHashMap<Integer, int[]> PERM_CACHE = new ConcurrentHashMap<>();

    static {
        // Pré-calcula os tamanhos padrão do protocolo Raysharp (cabeçalhos, login, preview, resposta)
        getPermutation(12);
        getPermutation(14);
        getPermutation(80);
        getPermutation(1232);
    }

    private RaysharpCipher() {}

    public static int[] getPermutation(int numBytes) {
        int[] cached = PERM_CACHE.get(numBytes);
        if (cached != null) {
            return cached;
        }
        int n = numBytes * 8;
        ArrayList<Integer> ring = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            ring.add(i);
        }
        int esiPos = ((n - 1) + (2 % n)) % n;
        int[] order = new int[n];
        for (int step = 0; step < n; step++) {
            int m = ring.size();
            esiPos = (esiPos + (2 % m)) % m;
            int remPos = (esiPos + 1) % m;
            order[step] = ring.remove(remPos);
            if (remPos < esiPos) {
                esiPos--;
            }
        }
        PERM_CACHE.put(numBytes, order);
        return order;
    }

    public static byte[] encrypt(byte[] plain) {
        if (plain == null || plain.length == 0) {
            return new byte[0];
        }
        int len = plain.length;
        int[] perm = getPermutation(len);
        if (len <= 2048 && RustNativeCore.isLoaded()) {
            byte[] out = new byte[len];
            if (RustNativeCore.permuteBits(plain, 0, len, perm, true, out)) {
                return out;
            }
        }
        return encryptJavaFallback(plain, perm);
    }

    public static byte[] encryptJavaFallback(byte[] plain) {
        return encryptJavaFallback(plain, getPermutation(plain.length));
    }

    private static byte[] encryptJavaFallback(byte[] plain, int[] perm) {
        int len = plain.length;
        int nBits = len * 8;
        byte[] out = new byte[len];

        for (int i = 0; i < nBits; i++) {
            int p = perm[i];
            int bit = (plain[p >> 3] >> (7 - (p & 7))) & 1;
            if (bit != 0) {
                out[i >> 3] |= (byte) (1 << (7 - (i & 7)));
            }
        }
        return out;
    }

    public static byte[] decrypt(byte[] enc) {
        return decrypt(enc, 0, enc != null ? enc.length : 0);
    }

    public static byte[] decrypt(byte[] enc, int offset, int len) {
        if (enc == null || len <= 0) {
            return new byte[0];
        }
        int[] perm = getPermutation(len);
        if (len <= 2048 && RustNativeCore.isLoaded()) {
            byte[] out = new byte[len];
            if (RustNativeCore.permuteBits(enc, offset, len, perm, false, out)) {
                return out;
            }
        }
        int nBits = len * 8;
        byte[] out = new byte[len];

        for (int i = 0; i < nBits; i++) {
            int srcByte = offset + (i >> 3);
            int bit = (enc[srcByte] >> (7 - (i & 7))) & 1;
            if (bit != 0) {
                int p = perm[i];
                out[p >> 3] |= (byte) (1 << (7 - (p & 7)));
            }
        }
        return out;
    }

    public static byte[] buildPacket(int msgType, int seq, byte[] bodyPlain) {
        int bodyLen = bodyPlain != null ? bodyPlain.length : 0;
        byte[] hdrTailPlain = new byte[14];
        // bytes 0..1 of full 16-byte header are 0x02, 0x00; bytes 2..3 of full header are 0x00, 0x00 (hdrTailPlain[0..1])
        writeUint32LE(hdrTailPlain, 2, msgType);
        writeUint32LE(hdrTailPlain, 6, bodyLen);
        writeUint32LE(hdrTailPlain, 10, seq);

        byte[] hdrTailEnc = encrypt(hdrTailPlain);
        byte[] bodyEnc = bodyLen > 0 ? encrypt(bodyPlain) : new byte[0];

        byte[] pkt = new byte[16 + bodyEnc.length];
        pkt[0] = 0x02;
        pkt[1] = 0x00;
        System.arraycopy(hdrTailEnc, 0, pkt, 2, 14);
        if (bodyEnc.length > 0) {
            System.arraycopy(bodyEnc, 0, pkt, 16, bodyEnc.length);
        }
        return pkt;
    }

    public static void writeUint32LE(byte[] buf, int offset, int val) {
        buf[offset] = (byte) (val & 0xFF);
        buf[offset + 1] = (byte) ((val >>> 8) & 0xFF);
        buf[offset + 2] = (byte) ((val >>> 16) & 0xFF);
        buf[offset + 3] = (byte) ((val >>> 24) & 0xFF);
    }

    public static int readUint32LE(byte[] buf, int offset) {
        return (buf[offset] & 0xFF)
                | ((buf[offset + 1] & 0xFF) << 8)
                | ((buf[offset + 2] & 0xFF) << 16)
                | ((buf[offset + 3] & 0xFF) << 24);
    }

    public static int readUint16LE(byte[] buf, int offset) {
        return (buf[offset] & 0xFF)
                | ((buf[offset + 1] & 0xFF) << 8);
    }

    public static long readUint64LE(byte[] buf, int offset) {
        long lo = readUint32LE(buf, offset) & 0xFFFF_FFFFL;
        long hi = readUint32LE(buf, offset + 4) & 0xFFFF_FFFFL;
        return lo | (hi << 32);
    }
}
