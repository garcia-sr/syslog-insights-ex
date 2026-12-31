#!/usr/bin/env python3
"""
Regenerate the README screenshots in docs/images with a headless browser.

Run on a test OpenNMS server with the plugin installed and some syslog data (see send-test-syslog.py):

    python3 -m venv /tmp/si-shots && /tmp/si-shots/bin/pip install playwright
    /tmp/si-shots/bin/playwright install chromium
    OPENNMS_URL=http://localhost:8980/opennms OPENNMS_USER=admin OPENNMS_PASSWORD=admin \
        /tmp/si-shots/bin/python tools/take-screenshots.py docs/images

Then copy the PNG files into docs/images in the repository.
"""
import re
import os
import sys, time
from playwright.sync_api import sync_playwright

BASE = os.environ.get("OPENNMS_URL", "http://localhost:8980/opennms").rstrip("/")
OUT = sys.argv[1]
PLUGIN = BASE + "/ui/#/plugins/syslogInsightsEx/ui-ext/syslog-insights-ex.es.js"


def choose(menu, label):
    """Pick an option in one of the plugin's page-drawn dropdowns (.sx-select) by its exact label."""
    menu.locator(".trigger").click()
    menu.locator("li[role=option]").filter(has_text=re.compile(f"^{re.escape(label)}$")).click()

def union(boxes, pad=0):
    x0 = min(b["x"] for b in boxes) - pad; y0 = min(b["y"] for b in boxes) - pad
    x1 = max(b["x"] + b["width"] for b in boxes) + pad; y1 = max(b["y"] + b["height"] for b in boxes) + pad
    return {"x": x0, "y": y0, "width": x1 - x0, "height": y1 - y0}

def settle(page, t=0.8):
    page.wait_for_load_state("networkidle"); time.sleep(t)

with sync_playwright() as p:
    b = p.chromium.launch(args=["--disable-gpu", "--disable-dev-shm-usage"])
    ctx = b.new_context(viewport={"width": 1440, "height": 900}, device_scale_factor=1.5, timezone_id="America/New_York", locale="en-US")
    page = ctx.new_page()
    errors = []
    page.on("pageerror", lambda e: errors.append(str(e)))
    page.goto(BASE + "/login.jsp")
    page.fill("input[name=j_username]", os.environ.get("OPENNMS_USER", "admin"))
    page.fill("input[name=j_password]", os.environ.get("OPENNMS_PASSWORD", "admin"))
    page.keyboard.press("Enter"); settle(page)
    page.goto(PLUGIN); page.wait_for_selector(".sx-table tr.row", timeout=60000); settle(page, 1.5)
    si = page.locator(".sx")

    # 1. Overview: the page inside OpenNMS
    page.screenshot(path=f"{OUT}/overview.png"); print("overview")

    # 2. Expanded row: a rare but serious message buried in the noise
    page.set_viewport_size({"width": 1440, "height": 1400})
    row = page.locator(".sx-table tr.row", has_text="Out of memory").first
    row.scroll_into_view_if_needed(); row.click(); time.sleep(0.5)
    details = page.locator(".sx-details")
    header = page.locator(".sx-table thead")
    details.scroll_into_view_if_needed(); time.sleep(0.3)
    page.screenshot(path=f"{OUT}/row-details.png", clip=union([row.bounding_box(), details.bounding_box()], 6))
    row.click(); print("row-details")

    # Heatmaps read best with fewer rows
    choose(page.locator(".sx-select.top"), "10"); settle(page)
    results = page.locator("section.sx-card[aria-live]")

    # 3. Over time, with a tooltip on the busiest cell
    page.locator(".sx-toolbar [role=tablist] button", has_text="Over time").click(); time.sleep(0.6)
    results.scroll_into_view_if_needed()
    cells = page.locator(".hm-cell")
    vals = page.evaluate("() => [...document.querySelectorAll('.hm-cell')].map(c => parseInt((c.getAttribute('aria-label')||'0').replace(/[^0-9].*$/,'').replace(/,/g,''))||0)")
    best = max(range(len(vals)), key=lambda i: vals[i])
    cells.nth(best).hover(); time.sleep(0.4)
    results.screenshot(path=f"{OUT}/over-time.png"); print("over-time")
    page.mouse.move(0, 0)

    # 4. By node
    page.locator(".sx-toolbar [role=tablist] button", has_text="By node").click(); time.sleep(0.6)
    results.screenshot(path=f"{OUT}/by-node.png"); print("by-node")

    # 5. Exact-match mode (grouping off)
    page.locator(".sx-toolbar [role=tablist] button", has_text="Top messages").click()
    page.locator(".sx-switch").click(); settle(page, 1)
    page.screenshot(path=f"{OUT}/exact-mode.png", clip=union([page.locator(".sx-summary").bounding_box(), page.locator(".sx-table tr.row").nth(4).bounding_box()], 8))
    page.locator(".sx-switch").click(); settle(page, 1); print("exact-mode")

    # 6. "Everything" confirmation
    page.set_viewport_size({"width": 1440, "height": 900}); page.evaluate("window.scrollTo(0,0)")
    page.locator(".sx-segmented button", has_text="Everything").click(); time.sleep(0.5)
    page.screenshot(path=f"{OUT}/everything-warning.png"); print("everything-warning")
    page.locator(".sx-dialog button", has_text="Cancel").click()

    # 7. Search, opened from the report header in a new window
    with ctx.expect_page() as popup:
        page.locator(".sx-header-actions a", has_text="Search").click()
    sp = popup.value
    sp.on("pageerror", lambda e: errors.append(str(e)))
    sp.set_viewport_size({"width": 1440, "height": 1000})
    sp.wait_for_selector(".sx-search textarea", timeout=60000); settle(sp, 1)
    sp.locator(".sx-search textarea").fill(os.environ.get("SEARCH_TEXT", "changed state to down"))
    sp.keyboard.press("Enter"); sp.wait_for_selector(".sx-search-summary", timeout=60000); settle(sp, 1)
    sp.screenshot(path=f"{OUT}/search.png"); print("search")
    sp.close()

    # 8. Dark mode, if the header has a theme toggle
    toggle = None
    for sel in ["[aria-label*='theme' i]", "[aria-label*='dark' i]", "[title*='theme' i]", "[title*='dark' i]", "button:has(.pi-moon)", "button:has(.pi-sun)"]:
        if page.locator(sel).count():
            toggle = page.locator(sel).first; break
    if toggle:
        toggle.click(); time.sleep(1)
        choose(page.locator(".sx-select.top"), "25"); settle(page, 1)
        page.screenshot(path=f"{OUT}/dark-mode.png")
        print("dark-mode via", toggle.evaluate("e => e.outerHTML.slice(0,120)"))
        toggle.click(); time.sleep(0.5)  # restore light theme
    else:
        print("no theme toggle found; header buttons:", page.evaluate("() => [...document.querySelectorAll('header button, .header button, button')].slice(0,12).map(b => (b.getAttribute('aria-label')||b.title||b.className||'').slice(0,60))"))
    print("errors:", errors[:5])
    b.close()
