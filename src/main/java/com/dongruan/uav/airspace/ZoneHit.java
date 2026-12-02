package com.dongruan.uav.airspace;

/**
 * 一个采样点命中的空域。
 */
public record ZoneHit(String zoneCode, String name, String zoneType, Double maxAlt) {
}
