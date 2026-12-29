"""Run Home's data checks and load a local fixture in Browser on an Android emulator."""

import argparse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import re
import subprocess
from threading import Event, Thread
from time import monotonic, sleep
from uuid import uuid4
import xml.etree.ElementTree as ET


ROOT = Path(__file__).resolve().parents[1]
HOME = "app.momiji.home"
BROWSER = "app.momiji.tv"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, help="An emulator serial from adb devices")
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    parser.add_argument("--adb", default=str(Path(sdk) / "platform-tools" / "adb") if sdk else "adb")
    args = parser.parse_args()
    if not re.fullmatch(r"emulator-[0-9]+", args.serial):
        parser.error("Use an emulator serial such as emulator-5554.")

    def adb(*command, timeout=45):
        return subprocess.check_output(
            [args.adb, "-s", args.serial, *command], encoding="utf-8", errors="replace", timeout=timeout
        ).strip()

    if all(adb("shell", "getprop", name) != "1" for name in ("ro.kernel.qemu", "ro.boot.qemu")):
        raise RuntimeError("ADB did not report an emulator.")
    if adb("shell", "getprop", "sys.boot_completed") != "1":
        raise RuntimeError("Wait until the emulator has completed booting.")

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


if __name__ == "__main__":
    main()
