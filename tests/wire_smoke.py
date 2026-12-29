"""Exercise both Browser routes on a disposable GitHub-hosted TV emulator."""

import argparse
from contextlib import ExitStack, suppress
from http.server import BaseHTTPRequestHandler, HTTPServer
import json
import os
from pathlib import Path
import re
import select
import signal
import subprocess
import sys
from tempfile import TemporaryDirectory
from threading import Event, Thread


ROOT = Path(__file__).resolve().parents[1]
APKS = ROOT / "momiji-browser/app/build/outputs/apk"
APP = "app.momiji.tv"
TEST = APP + ".test"
PROFILE = "files/wire-test.conf"
FAILURE = re.compile(
    rb"(?:INSTRUMENTATION_RESULT: result=)?(MOMIJI_WIRE_FAILED "
    rb"stage=(?:start|import|routes|remote|consent|connect|handshake|tunnel|direct|webview|status|disconnect|cleanup) "
    rb"state=(?:OFF|STARTING|UP|STOPPING|FAILED) error=[A-Za-z][A-Za-z0-9_]{0,79})"
)


def peer_message(peer):
    if not select.select([peer.stdout], [], [], 10)[0]:
        raise TimeoutError
    return json.loads(peer.stdout.readline(4096))


def stop_peer(peer):
    peer.stdin.close()  # EOF tells the peer to discard the tunnel and its keys.
    try:
        peer.wait(timeout=5)
    except subprocess.TimeoutExpired:
        peer.kill()
        peer.wait(timeout=5)
    finally:
        peer.stdout.close()


def capture_screens(adb):
    directory = ROOT / "build/vpn-screens"
    directory.mkdir(parents=True, exist_ok=True)
    for name in ("routes.png", "vpn.png", "split.png"):
        png = adb("exec-out", "run-as", APP, "cat", "files/" + name, timeout=10)
        if not png.startswith(b"\x89PNG\r\n\x1a\n") or not png.endswith(b"IEND\xae\x42\x60\x82"):
            raise ValueError
        (directory / name).write_bytes(png)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    args = parser.parse_args()
    if (sys.platform != "linux" or os.environ.get("GITHUB_ACTIONS") != "true"
            or os.environ.get("RUNNER_ENVIRONMENT") != "github-hosted"
            or os.environ.get("MOMIJI_WIRE_SMOKE") != "1"
            or not re.fullmatch(r"emulator-[0-9]+", args.serial)):
        raise SystemExit("Wire smoke requires an opted-in GitHub-hosted Linux emulator.")

    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    adb_path = str(Path(sdk) / "platform-tools/adb") if sdk else "adb"

    def adb(*command, timeout=30, data=None):
        # Never echo the profile, tee output, instrumentation bundle or ADB errors.
        return subprocess.run(
            [adb_path, "-s", args.serial, *command], check=True, input=data, timeout=timeout,
            stdout=subprocess.PIPE if data is None else subprocess.DEVNULL, stderr=subprocess.DEVNULL,
        ).stdout

    received = Event()
    webview = Event()

    class Direct(BaseHTTPRequestHandler):
        timeout = 5

        def log_message(self, *args):
            pass

        def do_GET(self):
            if self.path not in ("/direct", "/web"):
                self.send_error(404)
                return
            web = self.path == "/web"
            body = b"<title>MOMIJI_WEB_DIRECT</title><p>Direct</p>" if web else b"MOMIJI_DIRECT_OK"
            self.send_response(200)
            self.send_header("Content-Type", "text/html" if web else "text/plain")
            self.send_header("Cache-Control", "no-store")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            (webview if web else received).set()

    stage = "fresh emulator check"
    try:
        if (all(adb("shell", "getprop", name).strip() != b"1" for name in ("ro.kernel.qemu", "ro.boot.qemu"))
                or adb("shell", "getprop", "sys.boot_completed").strip() != b"1"
                or adb("shell", "pm", "list", "packages", "app.momiji.").strip()):
            raise RuntimeError

        with ExitStack() as cleanup:
            stage = "debug APK installation"
            for package, apk in ((APP, "debug/app-debug.apk"), (TEST, "androidTest/debug/app-debug-androidTest.apk")):
                if adb("install", str(APKS / apk), timeout=120).splitlines()[-1:] != [b"Success"]:
                    raise RuntimeError
                cleanup.callback(adb, "uninstall", package)

            stage = "emulator VPN permission"
            adb("shell", "appops", "set", APP, "ACTIVATE_VPN", "allow")
            cleanup.callback(adb, "shell", "appops", "set", APP, "ACTIVATE_VPN", "default")
            adb("shell", "run-as", APP, "mkdir", "-p", "files")

            stage = "local fixtures"
            server = cleanup.enter_context(HTTPServer(("127.0.0.1", 0), Direct))
            thread = Thread(target=server.serve_forever, daemon=True)
            thread.start()
            cleanup.callback(thread.join)
            cleanup.callback(server.shutdown)
            temp = Path(cleanup.enter_context(TemporaryDirectory(dir=os.environ["RUNNER_TEMP"])))
            peer = subprocess.Popen(
                [str(temp.parent / "momiji-wire-peer")], env={**os.environ, "TMPDIR": str(temp)},
                stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
            )
            cleanup.callback(stop_peer, peer)
            ready = peer_message(peer)
            url = ready["url"]
            profile = Path(ready["profile"])
            if (not re.fullmatch(r"http://10\.89\.1\.1:8080/watch-[0-9a-f]{32}", url)
                    or profile.resolve().parent != temp.resolve() or not profile.match("momiji-wire-*.conf")):
                raise ValueError

            stage = "temporary profile transfer"
            cleanup.callback(adb, "shell", "run-as", APP, "rm", "-f", PROFILE)
            cleanup.callback(adb, "shell", "am", "force-stop", APP)
            adb("exec-in", "run-as", APP, "tee", PROFILE, data=profile.read_bytes())
            profile.unlink()

            stage = "Android instrumentation"
            result = adb("shell", "am", "instrument", "-w", "-e", "url", url, "-e", "directPort",
                         str(server.server_port), f"{TEST}/{APP}.VpnRouteCheck", timeout=180)
            passed = False
            for line in result.splitlines():
                failure = FAILURE.fullmatch(line)
                if failure:
                    stage = failure[1].decode("ascii")
                    passed = False
                    break
                if line in (b"INSTRUMENTATION_RESULT: result=MOMIJI_WIRE_PASSED", b"MOMIJI_WIRE_PASSED"):
                    passed = True
            if not passed:
                with suppress(Exception):
                    capture_screens(adb)
                raise RuntimeError

            stage = "tunnel and direct request verification"
            if peer_message(peer) != {"event": "success"} or not received.is_set() or not webview.is_set():
                raise RuntimeError
            stage = "TV screenshots"
            capture_screens(adb)
            stage = "cleanup"
    except (Exception, KeyboardInterrupt):
        if stage.startswith("MOMIJI_WIRE_FAILED "):
            raise SystemExit(stage) from None
        raise SystemExit(f"Wire smoke failed during {stage}") from None
    print("MOMIJI_WIRE_PASSED")


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, signal.default_int_handler)
    main()
