package com.dongruan.uav.crypto;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Base64;

@Data
@ConfigurationProperties(prefix = "uav.crypto")
public class CryptoProperties {
    private String rootKey;
    private String hmacKey;
    private int nonceBytes = 12;
    private int tagBits = 128;

    public byte[] rootKeyBytes() {
        return Base64.getDecoder().decode(rootKey);
    }

    public byte[] hmacKeyBytes() {
        return Base64.getDecoder().decode(hmacKey);
    }
}
