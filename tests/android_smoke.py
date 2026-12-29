"""Run Home's data checks and load a local fixture in Browser on an Android emulator."""

import argparse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import re
import struct
import subprocess
from threading import Event, Thread
from time import monotonic, sleep
from uuid import uuid4
import xml.etree.ElementTree as ET


ROOT = Path(__file__).resolve().parents[1]
HOME = "app.momiji.home"
BROWSER = "app.momiji.tv"


def capture_tv_screens(adb):
    """Capture normal launches before the smoke fixture adds a history entry."""
    directory = ROOT / "build/tv-screens"
    directory.mkdir(parents=True, exist_ok=True)

    def diagnose(package):
        # Only ever run on the fresh test AVD. Report app crashes even if the TV
        # launcher is already back in the foreground when the wait expires.
        crashes = adb("logcat", "-d", "-b", "crash", "-t", "100")
        if f"Process: {package}," in crashes or f">>> {package} <<<" in crashes:
            print(crashes[-3600:])
            raise RuntimeError(f"{package} crashed during a normal TV launch.")
        for line in adb("shell", "dumpsys", "activity", "activities").splitlines():
            if "ResumedActivity" in line or "topResumedActivity" in line:
                print(line.strip()[:240])
        if "ANR in " + package in adb("logcat", "-d", "-s", "ActivityManager:E"):
            raise RuntimeError(f"{package} did not respond during launch.")

    def wait_for_window(package):
        deadline = monotonic() + 14
        last = None
        while monotonic() < deadline:
            windows = adb("shell", "dumpsys", "window", "displays")
            focus = next((line.strip() for line in windows.splitlines() if "mCurrentFocus=" in line), "")
            if focus != last:
                print("TV display:", focus[:240])
                last = focus
            if f"{package}/" in focus:
                return
            sleep(.5)
        (directory / "focus-loss.png").write_bytes(adb("exec-out", "screencap", "-p", binary=True))
        diagnose(package)
        raise RuntimeError(f"{package} did not gain focus on the TV display.")

    def wait_for_browser():
        deadline = monotonic() + 40
        while monotonic() < deadline:
            try:
                # A cold-start retry (or process restart) gets a new PID. Ignore older launches.
                pid = adb("shell", "pidof", "-s", BROWSER)
            except subprocess.CalledProcessError:
                pid = ""
            if pid.isdigit():
                log = adb("logcat", "-d", "-b", "main", f"--pid={pid}", "-v", "raw", "-s", "MomijiStart:D")
                if any(line.startswith("Home ready") for line in log.splitlines()):
                    print(f"Browser rendered its home screen (PID {pid}).")
                    return
            sleep(.5)
        (directory / "browser-not-ready.png").write_bytes(adb("exec-out", "screencap", "-p", binary=True))
        diagnose(BROWSER)
        raise RuntimeError("Browser did not report a rendered home screen within 40 seconds.")

    def launch(package, activity):
        adb("shell", "am", "start", "-S", "-W", "-a", "android.intent.action.MAIN",
            "-c", "android.intent.category.LEANBACK_LAUNCHER", "-n", f"{package}/.{activity}")
        wait_for_window(package)
        if package == BROWSER:
            wait_for_browser()

    def capture(package, name):
        wait_for_window(package)
        png = adb("exec-out", "screencap", "-p", binary=True)
        if not png.startswith(b"\x89PNG\r\n\x1a\n") or not png.endswith(b"IEND\xaeB`\x82"):
            raise RuntimeError(f"Invalid TV screenshot: {name}")
        width, height = struct.unpack_from(">II", png, 16)
        if width <= height:
            raise RuntimeError(f"Expected a landscape TV display, received {width}x{height}.")
        (directory / name).write_bytes(png)
        print(f"Captured {name} ({width}x{height}).")

    # On a fresh AVD the Android immersive-mode tutorial can cover either application.
    adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
    adb("shell", "wm", "dismiss-keyguard")
    adb("shell", "svc", "power", "stayon", "true")
    adb("shell", "settings", "put", "system", "screen_off_timeout", "1800000")
    adb("shell", "settings", "put", "secure", "screensaver_enabled", "0")
    adb("shell", "settings", "put", "secure", "immersive_mode_confirmations", "confirmed")
    def start_and_capture(package, activity, filename, delay):
        try:
            launch(package, activity)
            sleep(delay)
            capture(package, filename)
        except RuntimeError:
            # A one-time setup window can steal focus during a cold emulator boot.
            # Never accept a crash, an ANR or a screenshot from another application.
            diagnose(package)
            print("Reopening the TV activity after a focus interruption.")
            launch(package, activity)
            sleep(delay)
            capture(package, filename)

    start_and_capture(BROWSER, "MainActivity", "browser-search.png", 1.5)
    adb("shell", "input", "keyevent", "KEYCODE_DPAD_DOWN")
    # Search is wider than a single tile. Move to the left edge of the six-column row.
    for _ in range(5):
        sleep(.25)
        adb("shell", "input", "keyevent", "KEYCODE_DPAD_LEFT")
    sleep(.6)
    capture(BROWSER, "browser-first-tile.png")
    adb("shell", "input", "keyevent", "KEYCODE_MENU")
    sleep(1)
    capture(BROWSER, "browser-toolbar.png")
    start_and_capture(HOME, "HomeActivity", "home.png", 5)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, help="An emulator serial from adb devices")
    parser.add_argument("--tv-screens", action="store_true", help="Capture the fresh Android TV UI in GitHub Actions")
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    parser.add_argument("--adb", default=str(Path(sdk) / "platform-tools" / "adb") if sdk else "adb")
    args = parser.parse_args()
    if not re.fullmatch(r"emulator-[0-9]+", args.serial):
        parser.error("Use an emulator serial such as emulator-5554.")
    if args.tv_screens and os.environ.get("GITHUB_ACTIONS") != "true":
        parser.error("TV captures are reserved for fresh CI emulators.")

    def adb(*command, timeout=45, binary=False):
        output = subprocess.check_output([args.adb, "-s", args.serial, *command], timeout=timeout)
        return output if binary else output.decode("utf-8", errors="replace").strip()

    if all(adb("shell", "getprop", name) != "1" for name in ("ro.kernel.qemu", "ro.boot.qemu")):
        raise RuntimeError("ADB did not report an emulator.")
    if adb("shell", "getprop", "sys.boot_completed") != "1":
        raise RuntimeError("Wait until the emulator has completed booting.")
    if args.tv_screens and adb("shell", "pm", "list", "packages", "app.momiji."):
        raise RuntimeError("TV screenshots require an emulator without previous Momiji installs.")

    for project in ("momiji-home", "momiji-browser"):
        apk = ROOT / project / "app/build/outputs/apk/debug/app-debug.apk"
        if not apk.is_file():
            raise RuntimeError(f"Build the debug APK first: {apk}")
        if adb("install", "-r", str(apk), timeout=120).splitlines()[-1:] != ["Success"]:
            raise RuntimeError(f"Could not install {apk}")

    result_path = "files/store-self-check.json"
    adb("shell", "run-as", HOME, "rm", "-f", result_path)
    adb("shell", "am", "start", "-S", "-W", "-n", f"{HOME}/.HomeActivity", "--ez", "self_check", "true")
    result = json.loads(adb("exec-out", "run-as", HOME, "cat", result_path))
    if not result["ok"]:
        raise RuntimeError(f"Home data checks failed: {result['tests']}")
    print(f"Home data checks passed: {result['count']}")

    # Keep the local-page and profile tests running even if Android blocks a capture.
    screen_error = None
    if args.tv_screens:
        try:
            capture_tv_screens(adb)
        except (OSError, RuntimeError, subprocess.SubprocessError) as error:
            screen_error = error
            print(f"Unable to capture all TV screens: {error}")

    received = Event()
    path = "/momiji-smoke-" + uuid4().hex

    class Fixture(BaseHTTPRequestHandler):
        def do_GET(self):
            if self.path != path:
                self.send_error(404)
                return
            body = b"<!doctype html><title>Momiji smoke test</title><h1>Fixture loaded</h1>"
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            received.set()

    with ThreadingHTTPServer(("127.0.0.1", 0), Fixture) as server:
        thread = Thread(target=server.serve_forever, daemon=True)
        thread.start()
        port = server.server_port
        endpoint = f"tcp:{port}"
        try:
            adb("reverse", endpoint, endpoint)
            try:
                adb("shell", "am", "start", "-S", "-W", "-n", f"{BROWSER}/.MainActivity",
                    "-a", "android.intent.action.VIEW", "-d", f"http://127.0.0.1:{port}{path}")
                if not received.wait(30):
                    raise RuntimeError("Browser did not load the local fixture.")
                print("Browser loaded the local fixture.")
                # A request alone is not a rendered page. Wait for onPageFinished and
                # the real signed Home profile binding to persist both scoped records.
                deadline = monotonic() + 25
                while monotonic() < deadline:
                    try:
                        xml = adb("exec-out", "run-as", BROWSER, "cat", "shared_prefs/momiji.xml")
                        prefs = {item.get("name"): item.text for item in ET.fromstring(xml).findall("string")}
                        def stored(key):
                            return any(entry.get("url", "").endswith(path)
                                       for entry in json.loads(prefs.get(key) or "[]"))
                        if any(key.startswith("recent.home.") and stored(key)
                               and stored("tabs." + key[len("recent."):]) for key in prefs):
                            print("Browser saved the page and tab for the same Home profile.")
                            break
                    except (subprocess.CalledProcessError, ET.ParseError, json.JSONDecodeError):
                        pass
                    sleep(.4)
                else:
                    raise RuntimeError("Page did not reach the active Home profile's history and tabs.")
            finally:
                adb("reverse", "--remove", endpoint)
        finally:
            server.shutdown()
            thread.join()

    if screen_error is not None:
        raise screen_error


if __name__ == "__main__":
    main()
