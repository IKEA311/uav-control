package com.dongruan.uav.airspace;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * GeoJSON 解析与射线法点面判定。
 */
class GeoJsonTest {

    /** 经度 103.90~104.00，纬度 30.70~30.80 的方块 */
    private static final String SQUARE = "{\"type\":\"Polygon\",\"coordinates\":["
            + "[[103.90,30.70],[104.00,30.70],[104.00,30.80],[103.90,30.80],[103.90,30.70]]]}";

    /** 上面那个方块挖掉中间一个小方块 */
    private static final String WITH_HOLE = "{\"type\":\"Polygon\",\"coordinates\":["
            + "[[103.90,30.70],[104.00,30.70],[104.00,30.80],[103.90,30.80],[103.90,30.70]],"
            + "[[103.94,30.74],[103.96,30.74],[103.96,30.76],[103.94,30.76],[103.94,30.74]]]}";

    @Test
    @DisplayName("点在多边形内 / 外")
    void pointInsideAndOutside() {
        List<List<double[][]>> polys = GeoJson.parsePolygons(SQUARE);
        assertEquals(1, polys.size());

        assertTrue(GeoJson.contains(polys.get(0), 103.95, 30.75), "中心点应判定在内");
        assertFalse(GeoJson.contains(polys.get(0), 104.05, 30.75), "东侧外部点应判定在外");
        assertFalse(GeoJson.contains(polys.get(0), 103.95, 30.85), "北侧外部点应判定在外");
        assertFalse(GeoJson.contains(polys.get(0), 103.85, 30.65), "西南外部点应判定在外");
    }

    @Test
    @DisplayName("带洞多边形：洞内的点不算命中")
    void holeIsExcluded() {
        List<List<double[][]>> polys = GeoJson.parsePolygons(WITH_HOLE);
        List<double[][]> poly = polys.get(0);
        assertEquals(2, poly.size(), "应该有两个环：外环 + 洞");

        assertTrue(GeoJson.contains(poly, 103.92, 30.72), "外环内、洞外应命中");
        assertFalse(GeoJson.contains(poly, 103.95, 30.75), "洞内不应命中");
    }

    @Test
    @DisplayName("MultiPolygon 解析出多个多边形")
    void multiPolygon() {
        String multi = "{\"type\":\"MultiPolygon\",\"coordinates\":["
                + "[[[103.90,30.70],[103.92,30.70],[103.92,30.72],[103.90,30.72],[103.90,30.70]]],"
                + "[[[104.00,30.80],[104.02,30.80],[104.02,30.82],[104.00,30.82],[104.00,30.80]]]]}";
        List<List<double[][]>> polys = GeoJson.parsePolygons(multi);
        assertEquals(2, polys.size());
        assertTrue(GeoJson.contains(polys.get(0), 103.91, 30.71));
        assertTrue(GeoJson.contains(polys.get(1), 104.01, 30.81));
        assertFalse(GeoJson.contains(polys.get(0), 104.01, 30.81));
    }

    @Test
    @DisplayName("航线插值：N 段边应产生 N+1 个采样点")
    void sampleLine() {
        double[][] line = {{103.90, 30.70}, {103.92, 30.72}};
        List<double[]> pts = GeoJson.sampleLine(line, 12);
        assertEquals(13, pts.size(), "起点 + 12 段插值");

        assertEquals(103.90, pts.get(0)[0], 1e-9);
        assertEquals(103.92, pts.get(12)[0], 1e-9);
        assertEquals(103.91, pts.get(6)[0], 1e-6, "中点应落在中间");
    }

    @Test
    @DisplayName("包围盒与相交判断")
    void bbox() {
        List<double[][]> lines = GeoJson.parseLines(
                "{\"type\":\"LineString\",\"coordinates\":[[103.90,30.70],[103.95,30.75]]}");
        double[] box = GeoJson.bbox(lines);
        assertArrayEquals(new double[]{103.90, 30.70, 103.95, 30.75}, box, 1e-9);

        double[] a = {0, 0, 10, 10};
        double[] b = {5, 5, 15, 15};
        double[] c = {20, 20, 30, 30};
        assertTrue(GeoJson.bboxIntersect(a, b));
        assertFalse(GeoJson.bboxIntersect(a, c));
    }

    @Test
    @DisplayName("Polygon 少包一层方括号时应给出明确报错")
    void badPolygonShape() {
        String bad = "{\"type\":\"Polygon\",\"coordinates\":[[103.90,30.70],[104.00,30.70]]}";
        Exception e = assertThrows(Exception.class, () -> GeoJson.parsePolygons(bad));
        assertTrue(e.getMessage().contains("少包了一层") || e.getMessage().contains("顶点格式错误"),
                "报错信息应能指向括号层级问题，实际：" + e.getMessage());
    }
}
