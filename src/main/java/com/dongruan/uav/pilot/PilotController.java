package com.dongruan.uav.pilot;

import com.dongruan.uav.common.R;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/pilots")
public class PilotController {

    private final PilotService service;

    public PilotController(PilotService service) {
        this.service = service;
    }

    @GetMapping
    public R<List<Pilot>> list() {
        return R.ok(service.list());
    }

    @PostMapping
    public R<Pilot> create(@RequestBody Pilot pilot) {
        return R.ok(service.create(pilot));
    }

    @GetMapping("/expiring")
    public R<List<Map<String, Object>>> expiring(@RequestParam(defaultValue = "90") int days) {
        return R.ok(service.expiring(days));
    }
}
