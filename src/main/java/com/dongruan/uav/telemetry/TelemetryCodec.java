package com.dongruan.uav.telemetry;

import com.dongruan.uav.common.BizException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 遥测明文编解码（报告难点三：弱网低带宽下的加密开销）。
 *
 * <p>机载端算力有限、带宽窄，明文再走 JSON 既占带宽又要在加解密前后多做一次序列化。
 * 这里给明文加一档定长二进制编码：字段顺序固定、类型固定、只保留判定与展示真正用到的
 * 九个字段（字段裁剪），一条报文 43 字节，比同内容的 JSON 短一半以上。
 *
 * <p>布局：ver(1)=0x02 | lat(double) | lng(double) | alt(float) | spd(float)
 *        | hdg(float) | batt(float) | sats(short) | pitch(float) | roll(float)
 *
 * <p>兼容历史数据：库里已有的密文解出来是 JSON，首字节是 '{'，
 * {@link #decode(byte[])} 按首字节分派，两种格式都能解。
 */
public final class TelemetryCodec {

    /** 二进制明文版本号。 */
    public static final byte BINARY = 0x02;
    /** 二进制明文长度：1 + 8 + 8 + 4 + 4 + 4 + 4 + 2 + 4 + 4。 */
    public static final int BINARY_LENGTH = 43;

    private static final ObjectMapper JSON = new ObjectMapper();

    private TelemetryCodec() {
    }

    /** 设备侧：把遥测字段编码成二进制明文，未知字段直接裁掉。 */
    public static byte[] encode(Map<String, Object> body) {
        ByteBuffer buf = ByteBuffer.allocate(BINARY_LENGTH);
        buf.put(BINARY);
        buf.putDouble(num(body, "lat"));
        buf.putDouble(num(body, "lng"));
        buf.putFloat((float) num(body, "alt"));
        buf.putFloat((float) num(body, "spd"));
        buf.putFloat((float) num(body, "hdg"));
        buf.putFloat((float) num(body, "batt"));
        buf.putShort((short) num(body, "sats"));
        buf.putFloat((float) num(body, "pitch"));
        buf.putFloat((float) num(body, "roll"));
        return buf.array();
    }

    public static boolean isBinary(byte[] plain) {
        return plain != null && plain.length > 0 && plain[0] == BINARY;
    }

    /** 服务端：二进制与 JSON 两种明文统一解成字段表。 */
    public static Map<String, Object> decode(byte[] plain) {
        if (isBinary(plain)) {
            return decodeBinary(plain);
        }
        try {
            return JSON.readValue(new String(plain, StandardCharsets.UTF_8),
                    new TypeReference<LinkedHashMap<String, Object>>() {
                    });
        } catch (Exception e) {
            throw new BizException(4002, "明文不是合法 JSON：" + e.getMessage());
        }
    }

    private static Map<String, Object> decodeBinary(byte[] plain) {
        if (plain.length != BINARY_LENGTH) {
            throw new BizException(4002, "二进制明文长度应为 " + BINARY_LENGTH
                    + " 字节，实际 " + plain.length);
        }
        ByteBuffer buf = ByteBuffer.wrap(plain);
        buf.get();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("lat", buf.getDouble());
        m.put("lng", buf.getDouble());
        m.put("alt", (double) buf.getFloat());
        m.put("spd", (double) buf.getFloat());
        m.put("hdg", (double) buf.getFloat());
        m.put("batt", (double) buf.getFloat());
        m.put("sats", (int) buf.getShort());
        m.put("pitch", (double) buf.getFloat());
        m.put("roll", (double) buf.getFloat());
        return m;
    }

    private static double num(Map<String, Object> body, String key) {
        Object v = body.get(key);
        return v instanceof Number n ? n.doubleValue() : 0d;
    }
}
