package com.dongruan.uav.crypto;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

/**
 * 字段级加解密的实际执行者：反射遍历 {@link EncryptedField}，加密时顺带填盲索引。
 * 密文格式 enc:v1:base64(nonce || ciphertext || tag)，前缀让解密幂等。
 */
@Component
public class FieldCipher {

    private static final String PREFIX = "enc:v1:";
    private static final String MAC = "HmacSHA256";

    private static final Logger log = LoggerFactory.getLogger(FieldCipher.class);

    private final KeyService keys;
    private final CryptoProperties props;
    private final SecureRandom random = new SecureRandom();

    public FieldCipher(KeyService keys, CryptoProperties props) {
        this.keys = keys;
        this.props = props;
    }

    public void apply(Object target, boolean encrypt) {
        if (target == null) {
            return;
        }
        for (Field f : fieldsOf(target.getClass())) {
            EncryptedField ann = f.getAnnotation(EncryptedField.class);
            if (ann == null) {
                continue;
            }
            f.setAccessible(true);
            try {
                Object v = f.get(target);
                if (!(v instanceof String s) || s.isEmpty()) {
                    continue;
                }
                if (encrypt) {
                    if (s.startsWith(PREFIX)) {
                        continue;
                    }
                    f.set(target, PREFIX + seal(s, aad(target, f)));
                    if (!ann.indexField().isEmpty()) {
                        Field idx = findField(target.getClass(), ann.indexField());
                        if (idx != null) {
                            idx.setAccessible(true);
                            idx.set(target, blindIndex(s));
                        }
                    }
                } else {
                    if (!s.startsWith(PREFIX)) {
                        continue;
                    }
                    f.set(target, open(s.substring(PREFIX.length()), aad(target, f)));
                    log.debug("[crypto] decrypted {}.{}", target.getClass().getSimpleName(), f.getName());
                }
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    public String blindIndex(String plain) {
        try {
            Mac mac = Mac.getInstance(MAC);
            mac.init(new SecretKeySpec(props.hmacKeyBytes(), MAC));
            byte[] d = mac.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String seal(String plain, byte[] aad) {
        byte[] nonce = new byte[props.getNonceBytes()];
        random.nextBytes(nonce);
        byte[] ct = AesGcm.encrypt(keys.fieldKey(), nonce, aad,
                plain.getBytes(StandardCharsets.UTF_8));
        byte[] out = new byte[nonce.length + ct.length];
        System.arraycopy(nonce, 0, out, 0, nonce.length);
        System.arraycopy(ct, 0, out, nonce.length, ct.length);
        return Base64.getEncoder().encodeToString(out);
    }

    private String open(String b64, byte[] aad) {
        byte[] all = Base64.getDecoder().decode(b64);
        int n = props.getNonceBytes();
        byte[] nonce = Arrays.copyOfRange(all, 0, n);
        byte[] ct = Arrays.copyOfRange(all, n, all.length);
        return new String(AesGcm.decrypt(keys.fieldKey(), nonce, aad, ct),
                StandardCharsets.UTF_8);
    }

    private byte[] aad(Object target, Field f) {
        String s = target.getClass().getSimpleName() + "#" + f.getName();
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static List<Field> fieldsOf(Class<?> type) {
        List<Field> list = new ArrayList<>();
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            list.addAll(Arrays.asList(c.getDeclaredFields()));
        }
        return list;
    }

    private static Field findField(Class<?> type, String name) {
        for (Field f : fieldsOf(type)) {
            if (f.getName().equals(name)) {
                return f;
            }
        }
        return null;
    }
}
