#!/usr/bin/env python3
"""长稳观测：定时采样 JVM 堆、GC、CPU、请求量与端到端时延，输出 CSV。

报告遗留问题 R-07 要求长时间连续运行观测有没有内存泄漏。脚本只读 Actuator 与
/api/metrics/summary，不改任何状态；采样间隔与总时长由环境变量控制。

用法：
    BASE=http://127.0.0.1:8080 MINUTES=60 INTERVAL=60 python3 scripts/soak.py
    OUT=target/soak/soak.csv python3 scripts/soak.py

判读：堆使用量在 GC 之后应回到同一水位并保持平稳；若单调上升且 GC 次数同步增长，
说明有泄漏或缓存没有上界。
"""
import csv
import json
import os
import sys
import time
import urllib.request

BASE = os.environ.get("BASE", "http://127.0.0.1:8080").rstrip("/")
MINUTES = float(os.environ.get("MINUTES", "60"))
INTERVAL = float(os.environ.get("INTERVAL", "60"))
OUT = os.environ.get("OUT", "target/soak/soak.csv")
USER = os.environ.get("USER_NAME", "admin")
PASSWORD = os.environ.get("PASSWORD", "admin123")

FIELDS = ["ts", "uptime_s", "heap_mb", "nonheap_mb", "gc_count", "gc_total_ms",
          "process_cpu", "http_count", "http_max_ms", "e2e_count", "e2e_mean_ms",
          "e2e_p99_ms", "e2e_max_ms", "decrypt_mean_ms"]


def post_json(path, body, token=None):
    req = urllib.request.Request(BASE + path, data=json.dumps(body).encode(),
                                 headers={"Content-Type": "application/json"})
    if token:
        req.add_header("Authorization", "Bearer " + token)
    with urllib.request.urlopen(req, timeout=10) as r:
        return json.loads(r.read().decode("utf-8"))


def get_json(path, token):
    req = urllib.request.Request(BASE + path, headers={"Authorization": "Bearer " + token})
    with urllib.request.urlopen(req, timeout=10) as r:
        return json.loads(r.read().decode("utf-8"))


def metric(token, name, tags=""):
    d = get_json(f"/actuator/metrics/{name}{tags}", token)
    out = {m["statistic"]: m["value"] for m in d.get("measurements", [])}
    return out


def sample(token):
    heap = metric(token, "jvm.memory.used", "?tag=area:heap").get("VALUE", 0.0)
    nonheap = metric(token, "jvm.memory.used", "?tag=area:nonheap").get("VALUE", 0.0)
    gc = metric(token, "jvm.gc.pause")
    cpu = metric(token, "process.cpu.usage").get("VALUE", 0.0)
    http = metric(token, "http.server.requests")
    uptime = metric(token, "process.uptime").get("VALUE", 0.0)
    summary = get_json("/api/metrics/summary", token)
    data = summary.get("data", {}) or {}
    e2e = data.get("e2e") or {}
    dec = data.get("decrypt") or {}
    return {
        "ts": time.strftime("%Y-%m-%d %H:%M:%S"),
        "uptime_s": round(uptime, 1),
        "heap_mb": round(heap / 1048576, 1),
        "nonheap_mb": round(nonheap / 1048576, 1),
        "gc_count": int(gc.get("COUNT", 0)),
        "gc_total_ms": round(gc.get("TOTAL_TIME", 0.0), 1),
        "process_cpu": round(cpu, 3),
        "http_count": int(http.get("COUNT", 0)),
        "http_max_ms": round(http.get("MAX", 0.0) * 1000, 1),
        "e2e_count": int(e2e.get("count", 0)),
        "e2e_mean_ms": round(e2e.get("meanMs", 0.0), 3),
        "e2e_p99_ms": round(e2e.get("p99", 0.0), 3),
        "e2e_max_ms": round(e2e.get("maxMs", 0.0), 1),
        "decrypt_mean_ms": round(dec.get("meanMs", 0.0), 3),
    }


def main():
    token = post_json("/api/auth/login", {"username": USER, "password": PASSWORD})["data"]["token"]
    os.makedirs(os.path.dirname(OUT) or ".", exist_ok=True)
    deadline = time.time() + MINUTES * 60
    with open(OUT, "w", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, fieldnames=FIELDS)
        w.writeheader()
        while True:
            try:
                row = sample(token)
                w.writerow(row)
                f.flush()
                print(json.dumps(row, ensure_ascii=False), flush=True)
            except Exception as e:  # 采样失败要留痕，不能让 CSV 悄悄少一段
                print(f"sample failed: {type(e).__name__}: {e}", flush=True)
            if time.time() >= deadline:
                break
            time.sleep(INTERVAL)
    print(f"CSV: {OUT}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
