"""Capture the build APK in a disposable, offline, rootable AOSP emulator."""

import hashlib
import html
import os
from pathlib import Path
import struct
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
import zlib

PACKAGE = "dev.watchhealth.sync"
CHOOSE = "Choose private test sheet"
SYNC = "Sync now"
DELAY = "Test sync in 1 minute"
FIRST = "Waiting for sheet selection"


def adb(*args, data=None):
    return subprocess.run(
        ["adb", *args], input=data, stdout=subprocess.PIPE, check=True, timeout=30
    ).stdout


def shell(*args):
    return adb("shell", *args).decode().strip()


def isolate():
    adb("root")
    adb("wait-for-device")
    if shell("id", "-u") != "0":
        raise RuntimeError("A rootable emulator is required to block egress")
    for firewall in ("iptables", "ip6tables"):
        shell(firewall, "-w", "-I", "OUTPUT", "1", "-j", "DROP")
        shell(firewall, "-w", "-C", "OUTPUT", "-j", "DROP")


def seed(preferences):
    shell("am", "force-stop", PACKAGE)
    if shell("pm", "clear", PACKAGE) != "Success":
        raise RuntimeError("Failed to reset app data")
    root = ET.Element("map")
    for name, value in preferences.items():
        if isinstance(value, bool):
            ET.SubElement(root, "boolean", name=name, value=str(value).lower())
        elif isinstance(value, int):
            ET.SubElement(root, "long", name=name, value=str(value))
        else:
            ET.SubElement(root, "string", name=name).text = value
    shell("run-as", PACKAGE, "mkdir", "-p", "shared_prefs")
    fixture = ET.tostring(root, encoding="utf-8", xml_declaration=True)
    adb(
        "shell", "-T", f"run-as {PACKAGE} sh -c 'cat > shared_prefs/sync.xml'",
        data=fixture,
    )
    if adb("exec-out", "run-as", PACKAGE, "cat", "shared_prefs/sync.xml") != fixture:
        raise RuntimeError("Emulator did not persist the synthetic preferences")


def verify_ui(expected_status, date_text, controls):
    deadline = time.monotonic() + 30
    while time.monotonic() < deadline:
        shell("uiautomator", "dump", "/sdcard/watch-gallery.xml")
        xml = adb("exec-out", "cat", "/sdcard/watch-gallery.xml")
        hierarchy = [node.attrib for node in ET.fromstring(xml).iter("node")]
        nodes = [node for node in hierarchy if node.get("package") == PACKAGE]
        labels = {node.get("text"): node.get("enabled") for node in nodes}
        texts = {text.replace("\u202f", " ").replace("\xa0", " ") for text in labels}
        required = {
            "Watch Health Sync", "Synthetic data test", "Sample preview",
            f"{expected_status}\nLast verified sync: {date_text}"
        }
        steps = [node for node in nodes if " steps · 72 bpm" in node.get("text", "")]
        sleep = [node for node in nodes if node.get("text", "").endswith("480 min sleep")]
        if (
            required.issubset(texts)
            and len(steps) == len(sleep) == 3
            and sum("252 steps" in node["text"] for node in steps) == 2
            and sum("240 steps" in node["text"] for node in steps) == 1
            and all(labels.get(label) == str(enabled).lower()
                    for label, enabled in zip((CHOOSE, SYNC, DELAY), controls))
        ):
            return
        time.sleep(1)
    windows = [(node.get("package"), node.get("text")) for node in hierarchy if node.get("text")]
    print(shell("logcat", "-b", "crash", "-d", "-t", "30"), flush=True)
    raise RuntimeError(f"Expected {expected_status!r}, verified date and controls {controls}; "
                       f"saw app labels {labels} and visible text {windows}")


def validate_png(data):
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise RuntimeError("Screenshot is missing the PNG signature")
    offset = 8
    while offset + 12 <= len(data):
        size = struct.unpack_from(">I", data, offset)[0]
        chunk = data[offset + 4:offset + 8 + size]
        checksum = struct.unpack_from(">I", data, offset + 8 + size)[0]
        if zlib.crc32(chunk) != checksum:
            break
        offset += 12 + size
        if chunk == b"IEND" and offset == len(data):
            return
    raise RuntimeError("Screenshot PNG is damaged or incomplete")


def main(apk, output):
    if shell("getprop", "ro.kernel.qemu") != "1" or shell("getprop", "ro.build.version.sdk") != "35":
        raise RuntimeError("Expected an API 35 Android emulator")
    # System launcher errors must not cover the foreground app during capture.
    shell("settings", "put", "global", "hide_error_dialogs", "1")
    isolate()
    shell("svc", "power", "stayon", "true")
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    adb("install", str(apk.resolve()))
    installed = shell("pm", "path", PACKAGE).removeprefix("package:")
    digest = hashlib.sha256(apk.read_bytes()).hexdigest()
    if hashlib.sha256(adb("exec-out", "cat", installed)).hexdigest() != digest:
        raise RuntimeError("Installed APK differs from the build artifact")

    linked = {"file": "watch_gallery_synthetic_only"}
    paused = {**linked, "paused": True}
    picker_error = "Google 授權未完成，沒有收到錯誤碼。"
    picker_closed = "Google 選表流程已結束，未提供原因（Android result 0）。尚未連結試算表。"
    reauth = "Google authorization required. Select your sheet again."
    queued = "Queued · waiting for network or scheduler"
    delayed = "Queued · close the app for the background test"
    retry = "Connection or verification failed · retry scheduled"
    verified = "Verified 6 sample rows through 2000-01-01"
    # Fixed synthetic history, displayed in the emulator's en-US locale and UTC.
    cases = [
        ("first-launch", "First launch · no sheet selected", {}, FIRST, "Never", (True, False, False)),
        ("picker-error", "Google authorization error", {"status": picker_error},
         picker_error, "Never", (True, False, False)),
        ("picker-closed", "Google Picker closed · no sheet confirmed", {"status": picker_closed},
         picker_closed, "Never", (True, False, False)),
        ("queued", "Manual sync queued", {**linked, "status": queued}, queued, "Never", (False, True, True)),
        ("delayed", "Background test queued", {**linked, "status": delayed},
         delayed, "Never", (False, True, True)),
        ("retry", "Verification failed · retry pending", {**linked, "status": retry},
         retry, "Never", (False, True, True)),
        ("reconnect", "Sync paused · authorization required", {**paused, "status": reauth},
         reauth, "Never", (True, False, False)),
        ("verified", "Verified sync · sample metrics", {**linked, "status": verified, "verified": 946771200000},
         verified, "Jan 2, 2000, 12:00:00 AM", (False, True, True)),
    ]
    output.mkdir()
    for slug, _, state, status, date, buttons in cases:
        if state:
            seed(state)
        launch = shell("am", "start", "-W", "-a", "android.intent.action.MAIN",
                       "-c", "android.intent.category.LAUNCHER", "-n", f"{PACKAGE}/.MainActivity")
        if "Status: ok" not in launch:
            raise RuntimeError(f"Could not launch {slug}: {launch}")
        print(f"Launched {slug}: {launch}", flush=True)
        verify_ui(status, date, buttons)
        screenshot = adb("exec-out", "screencap", "-p")
        validate_png(screenshot)
        (output / f"{slug}.png").write_bytes(screenshot)
        print(f"Verified and captured {slug}", flush=True)

    sha = os.environ["GITHUB_SHA"]
    model = shell("getprop", "ro.product.model")
    device = f"{model} (Pixel 6 profile), Android API 35"
    description = "Offline emulator captures. All metrics and seeded sync outcomes are synthetic."
    details = f"{device} · commit {sha} · APK SHA-256 {digest}"
    print(details, flush=True)
    cards = "\n".join(
        f'<figure><a href="{slug}.png"><img src="{slug}.png" alt="{html.escape(title)}" '
        f'loading="lazy"></a><figcaption>{html.escape(title)}</figcaption></figure>'
        for slug, title, *_ in cases
    )
    (output / "index.html").write_text(f"""<!doctype html>
<html lang="en">
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Watch Health Sync screenshots</title>
<style>
body {{font: 1rem system-ui,sans-serif; background:#f4f9f8; color:#1a3032; margin:1rem auto;
       padding:0 1rem; max-width:80rem}}
p {{overflow-wrap:anywhere}}
main {{display:grid; grid-template-columns:repeat(auto-fit,minmax(min(100%,16rem),1fr)); gap:1.25rem}}
figure {{margin:0}}
img {{display:block; width:100%; height:auto; border-radius:.5rem}}
figcaption {{margin:.5rem 0 1rem; font-weight:600}}
</style>
<h1>Watch Health Sync screenshots</h1>
<p>{html.escape(description)}</p>
<p>{html.escape(details)}</p>
<main>{cards}</main>
</html>
""", encoding="utf-8")
    (output / "summary.md").write_text(
        f"## Watch Health Sync screenshots\n\n{description}\n\n"
        f"- Emulator: {model}, Pixel 6 profile, Android API 35\n"
        f"- Commit: `{sha}`\n- Build APK SHA-256: `{digest}`\n\n"
        + "\n".join(f"- {title}" for _, title, *_ in cases) + "\n",
        encoding="utf-8",
    )


if __name__ == "__main__":
    main(*(Path(arg) for arg in sys.argv[1:]))
