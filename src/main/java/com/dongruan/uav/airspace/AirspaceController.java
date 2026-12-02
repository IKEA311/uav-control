package com.dongruan.uav.airspace;

import com.dongruan.uav.common.R;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/airspaces")
public class AirspaceController {

    private final AirspaceService service;

    public AirspaceController(AirspaceService service) {
        this.service = service;
    }

    @GetMapping
    public R<List<AirspaceZone>> list() {
        return R.ok(service.list());
    }

    @PostMapping
    public R<AirspaceZone> create(@RequestBody AirspaceZone zone) {
        return R.ok(service.create(zone));
    }

    @GetMapping("/hit")
    public R<List<ZoneHit>> hit(@RequestParam double lng, @RequestParam double lat) {
        return R.ok(service.hitTest(lng, lat));
    }
}
