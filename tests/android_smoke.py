"""Check Home's data and Browser on Android, including movie handoff on a fresh CI TV."""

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


def focused_window(adb):
    windows = adb("shell", "dumpsys", "window", "displays")
    return next((line.strip() for line in windows.splitlines() if "mCurrentFocus=" in line), "")


def capture_screen(adb, name, size=None):
    png = adb("exec-out", "screencap", "-p", binary=True)
    if not png.startswith(b"\x89PNG\r\n\x1a\n") or not png.endswith(b"IEND\xae\x42\x60\x82"):
        raise RuntimeError(f"Invalid TV screenshot: {name}")
    width, height = struct.unpack_from(">II", png, 16)
    if width <= height or (size and (width, height) != size):
        raise RuntimeError(f"Unexpected TV display size for {name}: {width}x{height}.")
    directory = ROOT / "build/tv-screens"
    directory.mkdir(parents=True, exist_ok=True)
    (directory / name).write_bytes(png)
    print(f"Captured {name} ({width}x{height}).")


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
            focus = focused_window(adb)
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
        capture_screen(adb, name)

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
    def press(*keys):
        for key in keys:
            adb("shell", "input", "keyevent", "KEYCODE_" + key)
            sleep(.3)

    press("DPAD_UP", *(["DPAD_RIGHT"] * 4), "DPAD_CENTER")
    sleep(.7)
    capture(HOME, "profile-picker.png")
    press("BACK", *(["DPAD_LEFT"] * 4), "DPAD_DOWN")


def player_events(adb):
    # On the fresh test AVD, keep the timestamp so two identical events differ
    # even if Android reclaimed Browser while the viewer was in Home.
    return set(adb("logcat", "-d", "-v", "epoch", "-s", "MomijiPlayer:D").splitlines())


def check_home_movie(adb, movie_loaded):
    """Verify the viewer's card in Home, navigate to Cinema and reopen its page."""
    adb("shell", "am", "start", "-W", "-a", "android.intent.action.MAIN",
        "-c", "android.intent.category.LEANBACK_LAUNCHER", "-n", f"{HOME}/.HomeActivity")
    pid = adb("shell", "pidof", "-s", HOME)

    def capture_library_screen(library):
        ready = "Library ready" if library else "Home ready"
        name = "movie-library.png" if library else "home-watching.png"
        problem = f"Missing MomijiCinema event {ready!r} or Home window focus"
        deadline = monotonic() + 30
        while monotonic() < deadline:
            events = adb("logcat", "-d", "--pid=" + pid, "-v", "raw", "-s", "MomijiCinema:D")
            if ready not in events.splitlines() or f"{HOME}/" not in focused_window(adb):
                sleep(.4)
                continue
            # Read the real accessibility tree on this fresh AVD only. A nonempty
            # database alone cannot tell us whether the viewer can see the card.
            dump = f"/data/local/tmp/momiji-{uuid4().hex}.xml"
            try:
                adb("shell", "uiautomator", "dump", dump, timeout=15)
                tree = ET.fromstring(adb("exec-out", "cat", dump))
            except (subprocess.SubprocessError, ET.ParseError):
                problem = "Could not read Home's accessibility tree"
                sleep(.4)
                continue
            finally:
                adb("shell", "rm", "-f", dump)
            nodes = [n for n in tree.iter("node") if n.get("package") == HOME]
            cinema = next((n for n in nodes if n.get("content-desc") == "Кино"), None)
            cards = [n for n in nodes if "Летний залив" in n.get("content-desc", "") and
                     "Серия 2" in n.get("content-desc", "")]
            heading = any(n.get("text") == "Моя коллекция" for n in nodes)
            selected = cinema is not None and cinema.get("selected") == "true"
            focused = any(n.get("focused") == "true" for n in cards)
            if (cinema is not None and selected == library and heading == library
                    and cards and (not library or focused)
                    and f"{HOME}/" in focused_window(adb)):
                capture_screen(adb, name, size=(1920, 1080))
                return
            problem = (f"Cinema tab={cinema is not None}, selected={selected}, library heading={heading}, "
                       f"Episode cards={len(cards)}, card focused={focused}")
            sleep(.4)
        capture_screen(adb, "movie-home-failure.png")
        raise RuntimeError(f"Unexpected Home state for {name}. {problem}.")

    capture_library_screen(False)
    # From the first app, UP reaches Home and RIGHT selects Cinema in the header.
    for key in ("UP", "RIGHT", "CENTER"):
        adb("shell", "input", "keyevent", "KEYCODE_DPAD_" + key)
        sleep(.35)
    capture_library_screen(True)
    # A request to /play or the looping thumbnail cannot satisfy this event.
    previous_events = player_events(adb)
    movie_loaded.clear()
    adb("shell", "input", "keyevent", "KEYCODE_DPAD_CENTER")
    if not movie_loaded.wait(30):
        raise RuntimeError("Opening the cinema card did not reload its original page.")
    deadline = monotonic() + 10
    while monotonic() < deadline:
        window = focused_window(adb)
        if f"{BROWSER}/" in window and (".MainActivity" in window or ".PlayerActivity" in window):
            print("Verified Home and Cinema cards, remote navigation and the original movie page in Browser.")
            return previous_events
        sleep(.4)
    raise RuntimeError("Browser did not regain focus after opening the cinema card.")


def check_movie(adb, page, movie_loaded):
    """Follow the same Menu → OK path a viewer takes. Both files are local, silent VP8."""
    previous = player_events(adb)
    adb("shell", "am", "start", "-S", "-W", "-n", f"{BROWSER}/.MainActivity",
        "-a", "android.intent.action.VIEW", "-d", page)

    def wait_for(message):
        deadline = monotonic() + 45
        while monotonic() < deadline:
            events = player_events(adb).difference(previous)
            if any(line.rpartition(":")[2].strip() == message for line in events):
                return
            sleep(.4)
        capture_screen(adb, "movie-failure.png")
        for line in sorted(events):
            if any(label in line for label in ("Home ticket approved=", "Cinema handoff requested", "Movie offered")):
                print(line.rpartition(":")[2].strip())
        raise RuntimeError("Missing movie playback event: " + message)

    wait_for("Movie offered")
    print("Browser offered the main video on a page with a looping clip.")
    sleep(.4)
    capture_screen(adb, "movie-offer.png")
    adb("shell", "input", "keyevent", "KEYCODE_MENU")
    sleep(.8)
    capture_screen(adb, "movie-menu.png")
    adb("shell", "input", "keyevent", "KEYCODE_DPAD_CENTER")
    wait_for("First frame rendered")
    # WatchHistory creates a card at 10 s. BACK checkpoints in onPause without
    # invoking the Android Home chooser or killing the asynchronous IPC writer.
    sleep(14)
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    deadline = monotonic() + 12
    while monotonic() < deadline:
        try:
            report = json.loads(adb("exec-out", "run-as", BROWSER, "cat", "files/native-playback-check.json"))
            if (report["firstFrameMs"] < 0 or abs(report["duration"] - 360000) > 1000
                    or not report["profileCaptured"] or report["position"] < 10000
                    or report["position"] <= report["resumeTarget"]):
                raise RuntimeError("Native playback did not advance to a resumable, profile-bound movie.")
            print("Verified native first frame and profile-bound progress for the 360-second feature.")
            break
        except (subprocess.CalledProcessError, json.JSONDecodeError):
            sleep(.3)
    else:
        raise RuntimeError("No native playback report after leaving the TV player.")
    previous = check_home_movie(adb, movie_loaded)
    # After choosing the exact episode in Home, do not press any further keys.
    wait_for("First frame rendered")
    print("Verified one-press playback from Home without reopening the toolbar.")
    # Remove the first report only after the second player has rendered a frame.
    # Its next onPause must report the same profile and the stored playback target.
    adb("shell", "run-as", BROWSER, "rm", "-f", "files/native-playback-check.json")
    sleep(4)
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    deadline = monotonic() + 12
    while monotonic() < deadline:
        try:
            resumed = json.loads(adb("exec-out", "run-as", BROWSER, "cat", "files/native-playback-check.json"))
        except (subprocess.CalledProcessError, json.JSONDecodeError):
            sleep(.3)
            continue
        if (not resumed["profileCaptured"] or resumed.get("profile") != report.get("profile")
                or resumed["firstFrameMs"] < 0 or resumed["duration"] != report["duration"]
                or abs(resumed["resumeTarget"] - report["position"]) > 1000
                or resumed["position"] <= resumed["resumeTarget"]):
            raise RuntimeError("Playback did not resume at the saved position for this profile.")
        print("Verified native playback resumed and advanced from the profile's saved position.")
        return
    raise RuntimeError("No playback report after resuming from Cinema.")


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
    movie_loaded = Event()
    path = "/momiji-smoke-" + uuid4().hex
    movie = path + "/watch"
    files = {path + "/play": "feature.webm", path + "/clip.webm": "clip.webm"}

    class Fixture(BaseHTTPRequestHandler):
        def do_GET(self):
            if self.path in files:
                data = (ROOT / "tests/fixtures" / files[self.path]).read_bytes()
                match = re.fullmatch(r"bytes=(\d+)-(\d*)", self.headers.get("Range", ""))
                start = int(match[1]) if match else 0
                end = min(int(match[2]), len(data) - 1) if match and match[2] else len(data) - 1
                if start > end:
                    self.send_error(416)
                    return
                self.send_response(206 if match else 200)
                self.send_header("Content-Type", "video/webm")
                self.send_header("Cache-Control", "no-store")
                self.send_header("Accept-Ranges", "bytes")
                if match:
                    self.send_header("Content-Range", f"bytes {start}-{end}/{len(data)}")
                self.send_header("Content-Length", str(end - start + 1))
                self.end_headers()
                self.wfile.write(data[start:end + 1])
                return
            if self.path == movie:
                body = """<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width">
                    <title>Летний залив · Сезон 1 Серия 2</title>
                    <script type="application/ld+json">{"@type":"TVEpisode","name":"Свет вдали",
                        "partOfSeries":{"name":"Летний залив"},"partOfSeason":{"seasonNumber":1},"episodeNumber":2,
                        "datePublished":"2026-01-01","genre":"Приключения","image":"./cover.webp",
                        "description":"На дальнем берегу залива снова загорается свет. Пора спускать лодку на воду."}</script>
                    <style>body{margin:0;background:#061124}
                    video{display:block;width:80vw;height:80vh}video:first-of-type{width:14vw;height:14vh}</style>
                    <img src="cover.webp" hidden>
                    <video src="clip.webm" muted autoplay loop playsinline></video>
                    <video src="play" autoplay muted playsinline controls></video>""".encode("utf-8")
                self.send_response(200)
                self.send_header("Content-Type", "text/html; charset=utf-8")
                self.send_header("Cache-Control", "no-store")
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)
                movie_loaded.set()
                return
            if self.path == path + "/cover.webp":
                data = (ROOT / "momiji-home/app/src/main/res/drawable-nodpi/momiji_summer.webp").read_bytes()
                self.send_response(200)
                self.send_header("Content-Type", "image/webp")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)
                return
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
                if args.tv_screens:
                    check_movie(adb, f"http://127.0.0.1:{port}{movie}", movie_loaded)
            finally:
                adb("reverse", "--remove", endpoint)
        finally:
            server.shutdown()
            thread.join()

    if screen_error is not None:
        raise screen_error


if __name__ == "__main__":
    main()
