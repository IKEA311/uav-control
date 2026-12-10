package com.dongruan.uav.crypto;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Base64;

@Data
@ConfigurationProperties(prefix = "uav.crypto")
public class CryptoProperties {
    /** 根密钥，仅在 KeyStore 首次建库时写入，之后不再读取。 */
    private String rootKey;
    /** 盲索引 HMAC 密钥，仅在 KeyStore 首次建库时写入。 */
    private String hmacKey;
    private int nonceBytes = 12;
    private int tagBits = 128;

    /** KeyStore 文件路径。 */
    private String keystorePath = "./data/uav-keystore.jceks";
    /** KeyStore 口令，生产环境由环境变量注入。 */
    private String keystorePassword = "uav-control-keystore";
    /** JCEKS 是 Java KeyStore 家族里能存对称密钥条目的一档。 */
    private String keystoreType = "JCEKS";

    public byte[] rootKeyBytes() {
        return Base64.getDecoder().decode(rootKey);
    }

    public byte[] hmacKeyBytes() {
        return Base64.getDecoder().decode(hmacKey);
    }
}
