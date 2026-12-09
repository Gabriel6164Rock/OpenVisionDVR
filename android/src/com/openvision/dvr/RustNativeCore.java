package com.openvision.dvr;

/**
 * Ponte JNI para o motor nativo em Rust (`libopenvision_rust.so` arm64-v8a / armeabi-v7a).
 * Executa permutação de bits Raysharp, busca de quadros RSFm e pontuação de movimento em código nativo,
 * com fallback automático em Java puro se o dispositivo estiver em emulador sem biblioteca nativa.
 */
public final class RustNativeCore {

    private static volatile boolean rustLoaded = false;

    static {
        try {
            System.loadLibrary("openvision_rust");
            if (nativeVerifyJni() == 1 && verifyRoundtripSelfTest()) {
                rustLoaded = true;
            }
        } catch (Throwable ignored) {
            rustLoaded = false;
        }
    }

    private RustNativeCore() {}

    public static boolean isLoaded() {
        return rustLoaded;
    }

    /**
     * Permite testes em JVM desktop apontando para uma DLL compilada em host Windows.
     */
    public static boolean tryLoadAbsoluteForTest(String absPath) {
        try {
            System.load(absPath);
            if (nativeVerifyJni() == 1 && verifyRoundtripSelfTest()) {
                rustLoaded = true;
                return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static boolean verifyRoundtripSelfTest() {
        int[] perm14 = RaysharpCipher.getPermutation(14);
        byte[] sample = new byte[]{0x00, 0x00, 0x1F, 0x00, 0x00, 0x00, 0x50, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00};
        byte[] rustEnc = new byte[14];
        byte[] rustDec = new byte[14];

        if (nativePermuteBits(sample, 0, 14, perm14, 1, rustEnc) != 1) {
            return false;
        }
        byte[] javaRefEnc = RaysharpCipher.encryptJavaFallback(sample);
        for (int i = 0; i < 14; i++) {
            if (rustEnc[i] != javaRefEnc[i]) {
                return false;
            }
        }
        if (nativePermuteBits(rustEnc, 0, 14, perm14, 0, rustDec) != 1) {
            return false;
        }
        for (int i = 0; i < 14; i++) {
            if (rustDec[i] != sample[i]) {
                return false;
            }
        }
        return true;
    }

    public static boolean permuteBits(byte[] input, int offset, int len, int[] perm, boolean encryptMode, byte[] output) {
        if (!rustLoaded || len <= 0 || len > 2048 || output == null || output.length < len) {
            return false;
        }
        try {
            return nativePermuteBits(input, offset, len, perm, encryptMode ? 1 : 0, output) == 1;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static int findRsfm(byte[] buf, int start, int end) {
        if (rustLoaded) {
            try {
                return nativeFindRsfm(buf, start, end);
            } catch (Throwable ignored) {}
        }
        int limit = Math.min(end, buf.length) - 4;
        for (int p = Math.max(0, start); p <= limit; p++) {
            if (buf[p] == 'R' && buf[p + 1] == 'S' && buf[p + 2] == 'F' && buf[p + 3] == 'm') {
                return p;
            }
        }
        return -1;
    }

    public static int motionPermille(byte[] currLuma, byte[] prevLuma, int count) {
        if (currLuma == null || prevLuma == null || count <= 0) {
            return 0;
        }
        if (rustLoaded && count <= 1024) {
            try {
                return nativeMotionPermille(currLuma, prevLuma, count);
            } catch (Throwable ignored) {}
        }
        int diffSum = 0;
        for (int i = 0; i < count; i++) {
            int c = currLuma[i] & 0xFF;
            int p = prevLuma[i] & 0xFF;
            diffSum += Math.abs(c - p);
            prevLuma[i] = (byte) ((p * 3 + c) >> 2);
        }
        int permille = (diffSum * 1000) / (count * 255);
        return Math.min(1000, Math.max(0, permille));
    }

    private static native int nativeVerifyJni();

    private static native int nativePermuteBits(
            byte[] input, int offset, int len, int[] perm, int encryptMode, byte[] output);

    private static native int nativeFindRsfm(byte[] buf, int start, int end);

    private static native int nativeMotionPermille(byte[] currLuma, byte[] prevLuma, int count);
}
