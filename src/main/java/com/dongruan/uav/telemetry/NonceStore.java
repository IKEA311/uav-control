package com.dongruan.uav.telemetry;

/**
 * Nonce 复用检测存储后端。通过返回 null，拒绝返回原因。
 *
 * <p>为什么需要它：AES-GCM 的安全性依赖 Nonce 不重复。同一密钥下 Nonce 复用会同时泄露
 * 两份明文的异或和认证子密钥，攻击者可据此伪造认证标签。接收方本身无法从密码学上发现
 * 复用，只能靠登记已用 Nonce 并拒绝重复——这是应用层的兜底检查。
 *
 * <p>与防重放的区别：重放是同一份报文再来一次，Nonce 复用是两份不同报文共用一个 Nonce，
 * 序号与时间戳都合法，防重放挡不住。
 */
public interface NonceStore {

    /**
     * 登记并校验一个 Nonce。
     *
     * @return null 表示通过；非 null 是拒绝原因
     */
    String check(String deviceId, byte[] nonce);

    /** 后端名称，用于状态展示。 */
    String backend();

    /** Nonce 的十六进制形式，作存储键用。 */
    static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) {
            sb.append(Character.forDigit((x >> 4) & 0xF, 16));
            sb.append(Character.forDigit(x & 0xF, 16));
        }
        return sb.toString();
    }
}
