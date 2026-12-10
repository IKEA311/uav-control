#!/usr/bin/env python3
"""浏览器兼容性矩阵：用 Chromium / Firefox / WebKit 逐视图跑一遍 Vue 3 控制台。

报告要求做浏览器兼容性测试。三个引擎各自起一个无头浏览器，登录后逐个视图切换，
记录：视图标题是否正确、控制台是否有报错、是否有请求失败、表格/画布是否渲染、
WebSocket 遥测是否连上、越权路由是否被守卫挡住。

用法：
    python3 scripts/browser-compat.py                    # 默认压 http://127.0.0.1:8080
    BASE=http://127.0.0.1:18081 python3 scripts/browser-compat.py
    BROWSERS=firefox,webkit python3 scripts/browser-compat.py

产物：target/browser-compat/<engine>-<view>.png 与 summary.json
"""
import json
import os
import sys
import time

from playwright.sync_api import sync_playwright

BASE = os.environ.get("BASE", "http://127.0.0.1:8080").rstrip("/")
OUT = os.environ.get("OUT", "target/browser-compat")
BROWSERS = [b.strip() for b in os.environ.get("BROWSERS", "chromium,firefox,webkit").split(",") if b.strip()]

VIEWS = [
    ("dashboard", "监控大屏"),
    ("plans", "飞行计划"),
    ("commands", "指令中心"),
    ("alerts", "告警中心"),
    ("devices", "设备管理"),
    ("pilots", "飞手管理"),
    ("audit", "审计中心"),
    ("stats", "统计分析"),
]


def login(page, user, password):
    page.goto(BASE + "/", wait_until="domcontentloaded")
    page.wait_for_selector("#u", timeout=20000)
    page.fill("#u", user)
    page.fill("#p", password)
    page.click("button[type=submit]")
    page.wait_for_selector(".shell", timeout=20000)


def run_engine(p, engine):
    browser = getattr(p, engine).launch()
    page = browser.new_page(viewport={"width": 1600, "height": 900})
    console_errors = []
    page_errors = []
    failed_requests = []
    page.on("console", lambda m: console_errors.append(m.text) if m.type == "error" else None)
    page.on("pageerror", lambda e: page_errors.append(str(e)))
    page.on("requestfailed", lambda r: failed_requests.append(f"{r.method} {r.url}"))

    result = {"engine": engine, "version": browser.version, "views": [], "guard": None}
    login(page, "admin", "admin123")

    for name, title in VIEWS:
        page.evaluate("h => { location.hash = '#/' + h; }", name)
        try:
            page.wait_for_function(
                "t => document.querySelector('.topbar h2') && document.querySelector('.topbar h2').textContent.trim() === t",
                arg=title,
                timeout=15000,
            )
            title_ok = True
        except Exception:
            title_ok = False
        page.wait_for_timeout(1800)  # 等接口返回与图表渲染
        shot = os.path.join(OUT, f"{engine}-{name}.png")
        page.screenshot(path=shot)
        result["views"].append({
            "view": name,
            "titleOk": title_ok,
            "rows": page.locator("table tbody tr").count(),
            "canvas": page.locator("canvas").count(),
            "svg": page.locator("svg").count(),
            "wsConnected": page.locator(".pill.live .dot.on").count() > 0,
            "telemetryMsg": (page.locator(".telemetry-pill b").inner_text() or "").strip(),
            "screenshot": shot,
        })

    # 越权路由守卫：飞手直接改 hash 访问审计中心，应被挡回大屏
    page.click("button.btn.sm.ghost")  # 退出
    page.wait_for_selector("#u", timeout=20000)
    login(page, "pilot", "pilot123")
    page.evaluate("() => { location.hash = '#/audit'; }")
    page.wait_for_timeout(1500)
    audit_nav = page.locator("nav.nav a", has_text="审计中心").count()
    result["guard"] = {
        "hash": page.evaluate("() => location.hash"),
        "title": (page.locator(".topbar h2").inner_text() or "").strip(),
        "auditNavVisible": audit_nav > 0,
        "ok": page.evaluate("() => location.hash") != "#/audit" and audit_nav == 0,
    }

    result["consoleErrors"] = console_errors
    result["pageErrors"] = page_errors
    result["failedRequests"] = failed_requests
    result["ok"] = (
        all(v["titleOk"] for v in result["views"])
        and not console_errors
        and not page_errors
        and not failed_requests
        and result["guard"]["ok"]
    )
    browser.close()
    return result


def main():
    os.makedirs(OUT, exist_ok=True)
    results = []
    with sync_playwright() as p:
        for engine in BROWSERS:
            started = time.time()
            try:
                r = run_engine(p, engine)
            except Exception as e:  # 引擎起不来也要如实记录，不能静默跳过
                r = {"engine": engine, "ok": False, "error": f"{type(e).__name__}: {e}"}
            r["seconds"] = round(time.time() - started, 1)
            results.append(r)
            print(f"[{engine}] ok={r.get('ok')} {r.get('seconds')}s", flush=True)

    summary = {"base": BASE, "at": time.strftime("%Y-%m-%d %H:%M:%S"), "results": results}
    with open(os.path.join(OUT, "summary.json"), "w", encoding="utf-8") as f:
        json.dump(summary, f, ensure_ascii=False, indent=2)

    for r in results:
        if "views" not in r:
            print(f"  {r['engine']}: {r.get('error')}")
            continue
        print(f"  {r['engine']} {r['version']}: "
              f"views={len(r['views'])} consoleErrors={len(r['consoleErrors'])} "
              f"pageErrors={len(r['pageErrors'])} failedRequests={len(r['failedRequests'])} "
              f"guard={r['guard']['ok']}")
    return 0 if all(r.get("ok") for r in results) else 1


if __name__ == "__main__":
    sys.exit(main())
