package com.dongruan.uav.airspace;

import com.dongruan.uav.common.BizException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;

/**
 * 只做两件事：解析 GeoJSON 多边形，判断点是否落在多边形内。
 * 用射线法（ray casting），支持外环 + 洞。
 */
public final class GeoJson {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private GeoJson() {
    }

    /**
     * 解析 Polygon / MultiPolygon，返回若干"多边形"，每个多边形是若干环，第 0 个是外环。
     */
    public static List<List<double[][]>> parsePolygons(String geojson) {
        try {
            JsonNode root = MAPPER.readTree(geojson);
            String type = root.path("type").asText();
            JsonNode coords = root.has("coordinates") ? root.get("coordinates")
                    : root.path("geometry").path("coordinates");
            if (coords.isMissingNode()) {
                throw new BizException("GeoJSON 缺少 coordinates");
            }
            List<List<double[][]>> result = new ArrayList<>();
            if ("Polygon".equalsIgnoreCase(type)) {
                result.add(parsePolygon(coords));
            } else if ("MultiPolygon".equalsIgnoreCase(type)) {
                for (JsonNode poly : coords) {
                    result.add(parsePolygon(poly));
                }
            } else {
                throw new BizException("只支持 Polygon / MultiPolygon，收到：" + type);
            }
            return result;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException("GeoJSON 解析失败：" + e.getMessage());
        }
    }

    private static List<double[][]> parsePolygon(JsonNode polyNode) {
        List<double[][]> rings = new ArrayList<>();
        for (JsonNode ringNode : polyNode) {
            double[][] ring = new double[ringNode.size()][2];
            for (int i = 0; i < ringNode.size(); i++) {
                JsonNode p = ringNode.get(i);
                if (p == null || !p.isArray() || p.size() < 2) {
                    throw new BizException("多边形顶点格式错误，应为 [经度,纬度]。"
                            + "常见原因：Polygon 的 coordinates 少包了一层方括号");
                }
                ring[i][0] = p.get(0).asDouble();
                ring[i][1] = p.get(1).asDouble();
            }
            rings.add(ring);
        }
        if (rings.isEmpty()) {
            throw new BizException("多边形没有顶点");
        }
        return rings;
    }

    /**
     * 解析 LineString / MultiLineString，返回所有折线的点序列。
     */
    public static List<double[][]> parseLines(String geojson) {
        try {
            JsonNode root = MAPPER.readTree(geojson);
            String type = root.path("type").asText();
            JsonNode coords = root.has("coordinates") ? root.get("coordinates")
                    : root.path("geometry").path("coordinates");
            List<double[][]> lines = new ArrayList<>();
            if ("LineString".equalsIgnoreCase(type)) {
                lines.add(parseLine(coords));
            } else if ("MultiLineString".equalsIgnoreCase(type)) {
                for (JsonNode line : coords) {
                    lines.add(parseLine(line));
                }
            } else {
                throw new BizException("航线需要 LineString / MultiLineString，收到：" + type);
            }
            return lines;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException("航线解析失败：" + e.getMessage());
        }
    }

    private static double[][] parseLine(JsonNode node) {
        double[][] line = new double[node.size()][2];
        for (int i = 0; i < node.size(); i++) {
            JsonNode p = node.get(i);
            if (p == null || !p.isArray() || p.size() < 2) {
                throw new BizException("航线顶点格式错误，应为 [经度,纬度]");
            }
            line[i][0] = p.get(0).asDouble();
            line[i][1] = p.get(1).asDouble();
        }
        return line;
    }

    /**
     * 点是否在多边形内：在外环内且不在任何洞里。
     */
    public static boolean contains(List<double[][]> polygon, double lng, double lat) {
        if (polygon.isEmpty() || !inRing(polygon.get(0), lng, lat)) {
            return false;
        }
        for (int i = 1; i < polygon.size(); i++) {
            if (inRing(polygon.get(i), lng, lat)) {
                return false;
            }
        }
        return true;
    }

    private static boolean inRing(double[][] ring, double lng, double lat) {
        boolean inside = false;
        for (int i = 0, j = ring.length - 1; i < ring.length; j = i++) {
            double xi = ring[i][0];
            double yi = ring[i][1];
            double xj = ring[j][0];
            double yj = ring[j][1];
            boolean cross = ((yi > lat) != (yj > lat))
                    && (lng < (xj - xi) * (lat - yi) / (yj - yi) + xi);
            if (cross) {
                inside = !inside;
            }
        }
        return inside;
    }

    /**
     * 沿航线按固定段数插值，避免两个航点之间横穿禁飞区被漏判。
     */
    public static List<double[]> sampleLine(double[][] line, int segmentsPerEdge) {
        List<double[]> pts = new ArrayList<>();
        if (line.length == 0) {
            return pts;
        }
        pts.add(new double[]{line[0][0], line[0][1]});
        for (int i = 1; i < line.length; i++) {
            double x0 = line[i - 1][0], y0 = line[i - 1][1];
            double x1 = line[i][0], y1 = line[i][1];
            for (int s = 1; s <= segmentsPerEdge; s++) {
                double t = (double) s / segmentsPerEdge;
                pts.add(new double[]{x0 + (x1 - x0) * t, y0 + (y1 - y0) * t});
            }
        }
        return pts;
    }

    /**
     * 折线的外包矩形：{minLng, minLat, maxLng, maxLat}
     */
    public static double[] bbox(List<double[][]> lines) {
        double minLng = Double.MAX_VALUE, minLat = Double.MAX_VALUE;
        double maxLng = -Double.MAX_VALUE, maxLat = -Double.MAX_VALUE;
        for (double[][] line : lines) {
            for (double[] p : line) {
                minLng = Math.min(minLng, p[0]);
                minLat = Math.min(minLat, p[1]);
                maxLng = Math.max(maxLng, p[0]);
                maxLat = Math.max(maxLat, p[1]);
            }
        }
        return new double[]{minLng, minLat, maxLng, maxLat};
    }

    public static boolean bboxIntersect(double[] a, double[] b) {
        return a[0] <= b[2] && b[0] <= a[2] && a[1] <= b[3] && b[1] <= a[3];
    }
}
