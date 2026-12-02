package com.dongruan.uav.crypto;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.security.GeneralSecurityException;

/**
 * RFC 5869 HKDF-SHA256。JDK 17 没有内置 KDF，这里手写 extract / expand。
 */
public final class Hkdf {

    private static final String MAC = "HmacSHA256";

    private Hkdf() {
    }

    public static byte[] extract(byte[] salt, byte[] ikm) throws GeneralSecurityException {
        Mac mac = Mac.getInstance(MAC);
        byte[] realSalt = (salt == null || salt.length == 0) ? new byte[32] : salt;
        mac.init(new SecretKeySpec(realSalt, MAC));
        return mac.doFinal(ikm);
    }

    public static byte[] expand(byte[] prk, byte[] info, int length) throws GeneralSecurityException {
        Mac mac = Mac.getInstance(MAC);
        mac.init(new SecretKeySpec(prk, MAC));
        byte[] out = new byte[length];
        byte[] block = new byte[0];
        int pos = 0;
        int counter = 1;
        while (pos < length) {
            mac.update(block);
            if (info != null && info.length > 0) {
                mac.update(info);
            }
            mac.update((byte) counter);
            block = mac.doFinal();
            int n = Math.min(block.length, length - pos);
            System.arraycopy(block, 0, out, pos, n);
            pos += n;
            counter++;
        }
        return out;
    }

    public static byte[] derive(byte[] ikm, byte[] salt, byte[] info, int length)
            throws GeneralSecurityException {
        return expand(extract(salt, ikm), info, length);
    }
}
