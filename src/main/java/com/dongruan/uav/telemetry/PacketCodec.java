package com.dongruan.uav.telemetry;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * 报文编解码。布局：seq(8) | ts(8) | nonce(12) | ciphertext+tag
 * AAD = deviceId || seq || ts，把设备身份与序号绑进认证范围，改一个字节就验不过。
 */
public final class PacketCodec {

    public static final int HEADER = 8 + 8 + 12;

    private PacketCodec() {
    }

    public record Parsed(long seq, long ts, byte[] nonce, byte[] cipherText) {
    }

    public static byte[] aad(String deviceId, long seq, long ts) {
        byte[] id = deviceId.getBytes(StandardCharsets.UTF_8);
        ByteBuffer buf = ByteBuffer.allocate(id.length + 16);
        buf.put(id).putLong(seq).putLong(ts);
        return buf.array();
    }

    public static byte[] encode(long seq, long ts, byte[] nonce, byte[] cipherText) {
        ByteBuffer buf = ByteBuffer.allocate(HEADER + cipherText.length);
        buf.putLong(seq).putLong(ts).put(nonce).put(cipherText);
        return buf.array();
    }

    public static Parsed decode(byte[] raw) {
        if (raw == null || raw.length <= HEADER) {
            throw new com.dongruan.uav.common.BizException(4001, "报文长度不足");
        }
        ByteBuffer buf = ByteBuffer.wrap(raw);
        long seq = buf.getLong();
        long ts = buf.getLong();
        byte[] nonce = new byte[12];
        buf.get(nonce);
        byte[] ct = new byte[buf.remaining()];
        buf.get(ct);
        return new Parsed(seq, ts, nonce, ct);
    }
}
