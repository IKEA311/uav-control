package com.dongruan.uav.device;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.dongruan.uav.common.BizException;
import com.dongruan.uav.crypto.FieldCipher;
import com.dongruan.uav.crypto.KeyLifecycleService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class DeviceService {

    private final UavDeviceMapper deviceMapper;
    private final KeyRegistryMapper keyMapper;
    private final FieldCipher cipher;
    private final KeyLifecycleService keyLifecycle;

    public DeviceService(UavDeviceMapper deviceMapper, KeyRegistryMapper keyMapper,
                         FieldCipher cipher, KeyLifecycleService keyLifecycle) {
        this.deviceMapper = deviceMapper;
        this.keyMapper = keyMapper;
        this.cipher = cipher;
        this.keyLifecycle = keyLifecycle;
    }

    public Page<UavDevice> page(long page, long size, String keyword) {
        LambdaQueryWrapper<UavDevice> qw = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            qw.like(UavDevice::getDeviceId, keyword).or().like(UavDevice::getOwnerName, keyword);
        }
        qw.orderByAsc(UavDevice::getDeviceId);
        return deviceMapper.selectPage(new Page<>(page, size), qw);
    }

    @Transactional
    public UavDevice save(UavDevice d) {
        if (d.getDeviceId() == null || d.getDeviceId().isBlank()) {
            throw new BizException("设备识别码不能为空");
        }
        Long exists = deviceMapper.selectCount(
                new LambdaQueryWrapper<UavDevice>().eq(UavDevice::getDeviceId, d.getDeviceId()));
        if (exists != null && exists > 0) {
            throw new BizException("设备已存在：" + d.getDeviceId());
        }
        d.setCreatedAt(LocalDateTime.now());
        if (d.getStatus() == null) {
            d.setStatus("IN_STORE");
        }
        deviceMapper.insert(d);

        // 一机一密：设备入库的同时建立 v1 密钥档案，否则接入时无法校验版本
        KeyRegistry k = new KeyRegistry();
        k.setDeviceId(d.getDeviceId());
        k.setKeyVersion(1);
        k.setStatus("ACTIVE");
        k.setRemark("新增设备初始密钥");
        k.setCreatedAt(LocalDateTime.now());
        keyMapper.insert(k);
        return d;
    }

    /**
     * 按手机号精确查询。走 HMAC 盲索引列，不比对明文。
     */
    public List<UavDevice> byPhone(String phone) {
        String idx = cipher.blindIndex(phone);
        return deviceMapper.selectList(
                new LambdaQueryWrapper<UavDevice>().eq(UavDevice::getOwnerPhoneIdx, idx));
    }

    public List<KeyRegistry> keyHistory(String deviceId) {
        return keyMapper.selectList(new LambdaQueryWrapper<KeyRegistry>()
                .eq(KeyRegistry::getDeviceId, deviceId)
                .orderByDesc(KeyRegistry::getKeyVersion));
    }

    public int activeKeyVersion(String deviceId) {
        List<KeyRegistry> list = keyMapper.selectList(new LambdaQueryWrapper<KeyRegistry>()
                .eq(KeyRegistry::getDeviceId, deviceId)
                .eq(KeyRegistry::getStatus, "ACTIVE"));
        if (list.isEmpty()) {
            return 1;
        }
        return list.get(0).getKeyVersion();
    }

    /**
     * 密钥轮换：新版本置 ACTIVE，旧版本置 RETIRING（过渡期仍可解密历史数据）。
     */
    @Transactional
    public KeyRegistry rotate(String deviceId) {
        // 轮换逻辑统一放在 KeyLifecycleService，这里只做转发，避免两套实现走偏
        return keyLifecycle.rotate(deviceId);
    }
}
