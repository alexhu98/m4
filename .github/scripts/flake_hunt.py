#!/usr/bin/env python3
import argparse
import json
import os
import re
import shlex
import shutil
import signal
import subprocess
import sys
import threading
import time
from pathlib import Path

MODULES = {
    "app": ("com.prettygoodcomputing.m4", "app/build/outputs/apk/debug/app-debug.apk",
            "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk", "com.prettygoodcomputing.m4.M4TestRunner"),
    "remote": ("com.prettygoodcomputing.m4.remote", "remote/build/outputs/apk/debug/remote-debug.apk",
               "remote/build/outputs/apk/androidTest/debug/remote-debug-androidTest.apk",
               "androidx.test.runner.AndroidJUnitRunner"),
}
TEST_NAME = re.compile(r"^[A-Za-z_][\w.$]*#[A-Za-z_]\w*$")
STATUS_START, STATUS_OK = 1, 0
STATUS_KINDS = {-1: "error", -2: "failure", -3: "ignored", -4: "assumption-failure"}
ADB_TIMEOUT = 120
DEADLINE_GRACE = 10 * 60
MIN_CALL_TIMEOUT = 60
BOOT_TIMEOUT = 600
KILL_TIMEOUT = 60
CAPPED = Path(__file__).resolve().parents[2] / "scripts" / "capped"
ANIMATION_SCALES = ("window_animation_scale", "transition_animation_scale", "animator_duration_scale")
FULL_SCREEN_HINT = "immersive_mode_confirmations"
KEPT_LINES = re.compile(r"TestRunner: (?:started|finished|failed): |Async rotation timeout|rotation changed to|"
                        r"wm_on_create_called: .*\.(?:Main|Remote)Activity,|wm_enter_pip|to take a touch|"
                        r"ScreenBrightnessTest: swipe injected|input_focus: .*ImmersiveModeConfirmation|"
                        r"UiDevice: (?:Turning|Searching .*\[PKG=)|"
                        r"KeyguardTransitionRepository: (?:\(Internal\)|CANCELED|FINISHED) ")
KEPT_LINE_LENGTH = 1000
TRACE_PATH = "/data/misc/perfetto-traces/flake-hunt.pftrace"
TRACE_CONFIG = """
buffers { size_kb: 65536 fill_policy: RING_BUFFER }
data_sources { config { name: "android.surfaceflinger.transactions"
  surfaceflinger_transactions_config { mode: MODE_ACTIVE } } }
data_sources { config { name: "android.protolog" protolog_config {
  group_overrides { group_name: "WM_DEBUG_WINDOW_INSETS" log_from: PROTOLOG_LEVEL_DEBUG }
  group_overrides { group_name: "WM_DEBUG_ORIENTATION" log_from: PROTOLOG_LEVEL_DEBUG }
  group_overrides { group_name: "WM_DEBUG_ANIM" log_from: PROTOLOG_LEVEL_DEBUG }
  group_overrides { group_name: "WM_SHOW_TRANSACTIONS" log_from: PROTOLOG_LEVEL_DEBUG } } } }
"""
TRACE_SOURCES = re.findall(r'config \{ name: "([^"]+)"', TRACE_CONFIG)


class HarnessError(Exception):
    pass


def parse_tests(text, package):
    names = [t for t in re.split(r"[\s,]+", text.strip()) if t]
    names = [package + t if t.startswith(".") else t for t in names]
    if not names:
        raise HarnessError("no tests given")
    for name in names:
        if not TEST_NAME.match(name):
            raise HarnessError(f"not a class#method: {name}")
    if len(set(names)) != len(names):
        raise HarnessError("a test is listed twice")
    return names


def parse_instrumentation(output):
    output = output.replace("\r", "")
    tests = []
    current = {}
    key = None
    result = {}
    code = None
    problems = []
    target = current
    for line in output.split("\n"):
        if line.startswith("INSTRUMENTATION_STATUS: "):
            key, _, value = line[len("INSTRUMENTATION_STATUS: "):].partition("=")
            current[key] = value
            target = current
        elif line.startswith("INSTRUMENTATION_STATUS_CODE: "):
            status = read_code(line)
            name = f"{current.get('class', '')}#{current.get('test', '')}"
            if status is None:
                problems.append(f"unreadable line: {line.strip()}")
            elif status == STATUS_START:
                tests.append({"name": name, "codes": [status], "stack": ""})
            elif tests and tests[-1]["name"] == name:
                tests[-1]["codes"].append(status)
                tests[-1]["stack"] = current.get("stack", "")
            else:
                tests.append({"name": name, "codes": [status], "stack": current.get("stack", "")})
            current = {}
            target = current
            key = None
        elif line.startswith("INSTRUMENTATION_RESULT: "):
            key, _, value = line[len("INSTRUMENTATION_RESULT: "):].partition("=")
            result[key] = value
            target = result
        elif line.startswith("INSTRUMENTATION_CODE: "):
            code = read_code(line)
            if code is None:
                problems.append(f"unreadable line: {line.strip()}")
            key = None
        elif line.startswith("INSTRUMENTATION_FAILED") or line.startswith("INSTRUMENTATION_ABORTED"):
            problems.append(line)
            key = None
        elif key is not None:
            target[key] += "\n" + line
    if "shortMsg" in result:
        problems.append(f"shortMsg={result['shortMsg'].strip()}")
    if code is None:
        problems.append("no INSTRUMENTATION_CODE: the run didn't finish")
    elif code != -1:
        problems.append(f"INSTRUMENTATION_CODE: {code}")
    return {"tests": tests, "complete": not problems, "problems": problems,
            "stream": result.get("stream", "").strip()}


def read_code(line):
    try:
        return int(line.split(": ", 1)[1].strip())
    except ValueError:
        return None


def outcomes(parsed, names, timed_out=False):
    by_name = {t["name"]: t for t in parsed["tests"]}
    result = {}
    for name in names:
        test = by_name.get(name)
        if test is None or test["codes"][0] != STATUS_START:
            kind = "timeout" if timed_out else "not-run"
            detail = "; ".join(parsed["problems"]) or "the runner didn't start it"
            others = [t for t in parsed["tests"] if t["name"] not in names and len(t["codes"]) > 1]
            if others:
                detail += f"; ran {others[0]['name']}: {first_line(others[0]['stack'])}"
        elif len(test["codes"]) < 2:
            kind = "timeout" if timed_out else "crashed"
            detail = "; ".join(parsed["problems"]) or "started but never ended"
        elif test["codes"][-1] != STATUS_OK:
            kind = STATUS_KINDS.get(test["codes"][-1], f"status {test['codes'][-1]}")
            detail = first_line(test["stack"])
        elif not parsed["complete"]:
            kind = "timeout" if timed_out else "incomplete-run"
            detail = "; ".join(parsed["problems"])
        else:
            kind, detail = "pass", ""
        result[name] = (kind, detail)
    return result


def first_line(text):
    return next((line.strip() for line in text.split("\n") if line.strip()), "")


class Device:
    def __init__(self, serial):
        self.serial = serial
        self.adb_path = shutil.which("adb") or next(
            (str(p) for p in [Path(os.environ.get("ANDROID_HOME", "/nonexistent"), "platform-tools", "adb"),
                              Path.home() / "Android/Sdk/platform-tools/adb"] if p.exists()), None)
        if self.adb_path is None:
            raise HarnessError("adb not found")

    def command(self, *args):
        return [self.adb_path, "-s", self.serial, *args]

    def adb(self, *args, timeout=ADB_TIMEOUT, check=False):
        done = subprocess.run(self.command(*args), capture_output=True, timeout=timeout)
        if check and done.returncode != 0:
            raise HarnessError(f"adb {' '.join(args)} exited {done.returncode}: "
                               f"{(done.stdout + done.stderr).decode(errors='replace').strip()}")
        return done

    def shell(self, command, timeout=ADB_TIMEOUT):
        try:
            return self.adb("shell", command, timeout=timeout).stdout.decode(errors="replace")
        except subprocess.TimeoutExpired:
            return f"adb shell {command} timed out after {timeout} s\n"

    def save(self, path, *args):
        try:
            done = self.adb(*args)
            path.write_bytes(done.stdout + (b"\n[stderr] " + done.stderr if done.stderr.strip() else b""))
        except subprocess.TimeoutExpired:
            path.write_text(f"adb {' '.join(args)} timed out after {ADB_TIMEOUT} s\n")


def kept_lines(log):
    return [line.strip()[:KEPT_LINE_LENGTH] for line in log.splitlines() if KEPT_LINES.search(line)]


def wiped_launch(arguments, launcher, disposable):
    if "-wipe-data" not in arguments and not disposable:
        raise HarnessError("a first run wipes the AVD's data, with -read-only too: outside GitHub Actions, start the emulator "
                           "with -wipe-data, on an AVD whose data can go")
    return [launcher, *([] if "-wipe-data" in arguments else ["-wipe-data"]), *arguments[1:]]


class Emulator:
    def __init__(self, device, package, log_path):
        found = re.fullmatch(r"emulator-(\d+)", device.serial)
        if not found:
            raise HarnessError(f"a first run needs an emulator, got {device.serial}")
        self.device = device
        self.package = package
        self.port = found.group(1)
        self.log_path = log_path
        self.process = None

    def running(self):
        for path in Path("/proc").glob("[0-9]*/cmdline"):
            try:
                arguments = path.read_bytes().decode(errors="replace").rstrip("\0").split("\0")
            except OSError:
                continue
            if Path(arguments[0]).name.startswith(("emulator", "qemu-system-")) and any(
                    pair == ("-port", self.port) for pair in zip(arguments, arguments[1:])):
                return int(path.parent.name), arguments
        raise HarnessError(f"no emulator process with -port {self.port}")

    def gone(self, pid):
        if self.process is not None:
            self.process.poll()
        try:
            stat = Path(f"/proc/{pid}/stat").read_text(errors="replace")
        except OSError:
            return True
        return stat.rpartition(")")[2].split()[0] == "Z"

    def wait_gone(self, pid):
        end = time.time() + KILL_TIMEOUT
        while not self.gone(pid):
            if time.time() > end:
                return False
            time.sleep(0.5)
        return True

    def stop(self, pid):
        self.device.shell("sync")
        try:
            self.device.adb("emu", "kill")
        except subprocess.TimeoutExpired:
            pass
        if self.wait_gone(pid):
            return
        try:
            os.kill(pid, signal.SIGKILL)
        except ProcessLookupError:
            return
        if not self.wait_gone(pid):
            raise HarnessError(f"the emulator's process {pid} was still there {KILL_TIMEOUT} s after SIGKILL")

    def boot_wiped(self):
        before = self.device.shell("cat /proc/sys/kernel/random/boot_id").strip()
        pid, arguments = self.running()
        launcher = Path(self.device.adb_path).resolve().parent.parent / "emulator" / "emulator"
        if not launcher.is_file():
            raise HarnessError(f"no emulator to start again at {launcher}, looked up from {self.device.adb_path}")
        on_actions = os.environ.get("GITHUB_ACTIONS") == "true"
        command = [*([] if on_actions else [str(CAPPED)]), *wiped_launch(arguments, str(launcher), on_actions)]
        self.stop(pid)
        with self.log_path.open("ab") as log:
            self.process = subprocess.Popen(command, stdin=subprocess.DEVNULL, stdout=log, stderr=log, start_new_session=True)
        end = time.time() + BOOT_TIMEOUT
        while self.device.shell("getprop sys.boot_completed", timeout=30).strip() != "1":
            if self.process.poll() is not None:
                raise HarnessError(f"the emulator exited with {self.process.returncode} while it booted")
            if time.time() > end:
                raise HarnessError(f"the emulator didn't boot within {BOOT_TIMEOUT} s")
            time.sleep(2)
        self.device.shell("input keyevent 82")
        for scale in ANIMATION_SCALES:
            self.device.adb("shell", f"settings put global {scale} 0.0", check=True)
        check_first_run(before, self.state(), self.device.shell(f"pm path {self.package}").strip())

    def state(self):
        boot_id, uptime, hint = (self.device.shell(command).strip() for command in (
            "cat /proc/sys/kernel/random/boot_id", "cat /proc/uptime", f"settings get secure {FULL_SCREEN_HINT}"))
        return {"boot_id": boot_id, "uptime": uptime.split(" ")[0], "full_screen_hint": hint}


def check_first_run(boot_id_before, state, installed):
    if not re.fullmatch(r"[0-9a-f-]{36}", state["boot_id"]) or state["boot_id"] == boot_id_before:
        raise HarnessError(f"the emulator didn't boot again: boot id {state['boot_id']}, before {boot_id_before}")
    if state["full_screen_hint"] not in ("", "null") or installed:
        raise HarnessError(f"the emulator's data wasn't wiped: {FULL_SCREEN_HINT} is {state['full_screen_hint'] or 'empty'}, "
                           f"M4 installed: {installed or 'no'}")


class Trace:
    def __init__(self, device):
        self.device = device
        device.shell(f"rm -f {TRACE_PATH}")
        started = subprocess.run(device.command("shell", f"perfetto --background-wait --txt -c - -o {TRACE_PATH}"),
                                 input=TRACE_CONFIG.encode(), capture_output=True, timeout=ADB_TIMEOUT)
        output = (started.stdout + started.stderr).decode(errors="replace").strip()
        self.pid = next((line.strip() for line in output.splitlines() if line.strip().isdigit()), None)
        if self.pid is None:
            raise HarnessError(f"perfetto didn't start: {output}")

    def stop(self):
        done = self.device.shell(f"kill -TERM {self.pid}; for i in $(seq 60); do "
                                 f"[ -s {TRACE_PATH} ] && [ ! -d /proc/{self.pid} ] && echo written && break; sleep 0.5; done")
        if done.strip() != "written":
            print(f"[flake_hunt] perfetto didn't finish its trace: {done.strip()}", flush=True)

    def save(self, path):
        self.device.save(path, "exec-out", "cat", TRACE_PATH)


class LogWatch:
    def __init__(self, pattern):
        self.pattern = re.compile(pattern)
        self.partial = ""

    def feed(self, text):
        lines = (self.partial + text).split("\n")
        self.partial = lines.pop()
        return next((line for line in lines if self.pattern.search(line)), None)


class StallWatch(threading.Thread):
    def __init__(self, log_path, pattern, on_match):
        super().__init__(daemon=True)
        self.log_path = log_path
        self.watch = LogWatch(pattern)
        self.on_match = on_match
        self.stopping = threading.Event()
        self.matched = None

    def run(self):
        offset = 0
        while not self.stopping.wait(2):
            with self.log_path.open("rb") as log:
                log.seek(offset)
                chunk = log.read()
            offset += len(chunk)
            line = self.watch.feed(chunk.decode(errors="replace"))
            if line is not None:
                self.matched = line
                self.on_match(line)
                return

    def stop(self):
        self.stopping.set()
        self.join(timeout=ADB_TIMEOUT * 8)


class Hunt:
    def __init__(self, args):
        self.args = args
        package, self.app_apk, self.test_apk, self.runner = MODULES[args.module]
        self.package = package
        self.test_package = package + ".test"
        self.names = parse_tests(args.tests, package)
        try:
            re.compile(args.watch)
        except re.error as error:
            raise HarnessError(f"--watch isn't a regex: {error}")
        self.out = Path(args.out)
        self.out.mkdir(parents=True, exist_ok=True)
        serial = args.serial or os.environ.get("ANDROID_SERIAL")
        if not serial:
            raise HarnessError("no device: pass --serial or set ANDROID_SERIAL")
        self.device = Device(serial)
        self.emulator = Emulator(self.device, package, self.out / "emulator.log") if args.first_run else None
        self.results = {
            "shard": args.shard, "module": args.module, "mode": args.mode, "serial": serial,
            "tests": self.names, "iterations_asked": args.iterations,
            "counts": {name: {} for name in self.names}, "failures": [], "iterations": [],
            "first_run": args.first_run, "order_differs": 0, "started_at": time.time(), "job_started_at": args.job_start,
            "first_iteration_at": None, "stopped": None,
        }

    def install(self):
        sdk_text = self.device.shell("getprop ro.build.version.sdk").strip()
        if not sdk_text.isdigit():
            raise HarnessError(f"couldn't read the device's API level: {sdk_text}")
        sdk = int(sdk_text)
        self.results["sdk"] = sdk
        bypass = ["--bypass-low-target-sdk-block"] if sdk >= 34 else []
        for package in (self.test_package, self.package):
            self.device.adb("uninstall", package)
        self.device.adb("install", *bypass, "-t", "--user", "0", self.app_apk, check=True, timeout=600)
        self.device.adb("install", *bypass, "-t", "-g", "--user", "0", self.test_apk, check=True, timeout=600)
        self.device.shell(f"mkdir -p {self.output_dir()}")
        if self.args.trace:
            registered = self.device.shell("perfetto --query --long 2>&1")
            for source in TRACE_SOURCES:
                if source not in registered:
                    print(f"[flake_hunt] this device has no {source} data source, so its traces won't hold any", flush=True)

    def output_dir(self):
        return f"/sdcard/Android/media/{self.package}/additional_test_output"

    def instrument(self, names):
        call = ["shell", "am", "instrument", "-r", "-w", "-e", "class", shlex.quote(",".join(names)),
                "-e", "additionalTestOutputDir", self.output_dir(), f"{self.test_package}/{self.runner}"]
        timeout = max(self.args.call_timeout, self.args.call_timeout * len(names) // 2)
        if self.args.deadline:
            left = int(self.args.deadline + DEADLINE_GRACE - time.time())
            timeout = max(MIN_CALL_TIMEOUT, min(timeout, left))
        started = time.time()
        timed_out = False
        try:
            done = subprocess.run(self.device.command(*call), capture_output=True, timeout=timeout)
            output = (done.stdout + done.stderr).decode(errors="replace")
        except subprocess.TimeoutExpired as expired:
            timed_out = True
            output = ((expired.stdout or b"") + (expired.stderr or b"")).decode(errors="replace")
            output += (f"\n[flake_hunt] am instrument timed out after {timeout} s; both packages are force-stopped "
                       "once the evidence is kept\n")
        seconds = time.time() - started
        parsed = parse_instrumentation(output)
        return output, parsed, outcomes(parsed, names, timed_out), seconds, timed_out

    def force_stop(self):
        for package in (self.test_package, self.package):
            self.device.shell(f"am force-stop {package}")

    def past_deadline(self):
        return bool(self.args.deadline) and time.time() > self.args.deadline

    def keep_evidence(self, folder, label):
        folder.mkdir(parents=True, exist_ok=True)
        device = self.device
        device.save(folder / f"screen-{label}.png", "exec-out", "screencap", "-p")
        dump = device.shell("uiautomator dump /data/local/tmp/flake_hunt_ui.xml 2>&1")
        device.save(folder / f"ui-{label}.xml", "exec-out", "cat", "/data/local/tmp/flake_hunt_ui.xml")
        if "dumped to" not in dump:
            (folder / f"ui-{label}.xml").write_text(f"uiautomator dump failed: {dump.strip()}\n")
        device.shell("rm -f /data/local/tmp/flake_hunt_ui.xml")
        for name, service in (("window", "window"), ("input", "input"), ("activities", "activity activities")):
            device.save(folder / f"{name}-{label}.txt", "shell", f"dumpsys {service}")

    def dump_stall(self, folder, line):
        device = self.device
        app = device.shell(f"pidof {self.package}").strip()
        codec = device.shell("pidof media.swcodec").strip()
        sections = [("trigger", None, line), ("build type", "getprop ro.build.type", None),
                    ("su", "su 0 id 2>&1", None), ("pids", None, f"{self.package} {app}, media.swcodec {codec}")]
        for pid, name in ((app, "app"), (codec, "media.swcodec")):
            if not pid.isdigit():
                continue
            sections += [(f"{name} native stacks", f"su 0 debuggerd -b {pid} 2>&1", None),
                         (f"{name} binder state", f"su 0 cat /dev/binderfs/binder_logs/proc/{pid} 2>&1 || "
                                                  f"su 0 cat /sys/kernel/debug/binder/proc/{pid} 2>&1", None)]
        if app.isdigit():
            sections.append(("app java stacks", f"su 0 debuggerd -j {app} 2>&1", None))
        with (folder / "stall-dump.txt").open("w") as out:
            for title, command, text in sections:
                out.write(f"===== {title}" + (f": {command}" if command else "") + "\n")
                out.write((text if command is None else device.shell(command)).rstrip("\n") + "\n")
        print(f"[flake_hunt] shard {self.args.shard}: stall dump kept in {folder.name}, after: {line.strip()[:160]}",
              flush=True)

    def iterate(self, number):
        folder = self.out / f"iteration-{number:04d}"
        folder.mkdir(parents=True, exist_ok=True)
        self.device.shell("logcat -b all -c")
        logcat_file = (folder / "logcat.txt").open("wb")
        logcat = subprocess.Popen(self.device.command("logcat", "-b", "all", "-v", "threadtime"),
                                  stdout=logcat_file, stderr=subprocess.STDOUT)
        watch = None
        if self.args.watch:
            watch = StallWatch(folder / "logcat.txt", self.args.watch, lambda line: self.dump_stall(folder, line))
            watch.start()
        trace = None
        first_run = self.emulator.state() if self.emulator else None
        calls = [self.names] if self.args.mode == "together" else [[name] for name in self.names]
        record = {"iteration": number, "started_at": time.time(), "calls": []}
        if first_run:
            record["first_run"] = first_run
        failed = False
        try:
            if self.args.trace:
                trace = Trace(self.device)
            for index, names in enumerate(calls, start=1):
                if index > 1 and self.past_deadline():
                    self.results["stopped"] = f"deadline reached during iteration {number}, before {names[0]}"
                    break
                output, parsed, results, seconds, timed_out = self.instrument(names)
                (folder / f"instrumentation-{index}.txt").write_text(output)
                record["calls"].append({
                    "tests": names, "seconds": round(seconds, 1),
                    "ran": [t["name"] for t in parsed["tests"] if t["codes"][0] == STATUS_START],
                    "results": {name: kind for name, (kind, _) in results.items()},
                })
                for name, (kind, detail) in results.items():
                    counts = self.results["counts"][name]
                    counts[kind] = counts.get(kind, 0) + 1
                    if kind != "pass":
                        failed = True
                        self.results["failures"].append(
                            {"shard": self.args.shard, "iteration": number, "test": name, "kind": kind,
                             "detail": detail[:500], "evidence": folder.name})
                if any(kind != "pass" for kind, _ in results.values()):
                    self.keep_evidence(folder, str(index))
                if timed_out:
                    self.force_stop()
        finally:
            if trace:
                trace.stop()
            if watch:
                watch.stop()
            time.sleep(1)
            logcat.terminate()
            try:
                logcat.wait(timeout=10)
            except subprocess.TimeoutExpired:
                logcat.kill()
            logcat_file.close()
        record["lines"] = kept_lines((folder / "logcat.txt").read_text(errors="replace"))
        stalled = watch.matched if watch else None
        if stalled is not None:
            record["stall"] = stalled.strip()[:500]
        record["order_run"] = [name for call in record["calls"] for name in call["ran"]]
        record["seconds"] = round(time.time() - record["started_at"], 1)
        listed_run = [name for name in record["order_run"] if name in self.names]
        if listed_run != [name for name in self.names if name in listed_run]:
            self.results["order_differs"] += 1
        self.results["iterations"].append(record)
        if not failed and stalled is None:
            shutil.rmtree(folder)
        elif trace:
            trace.save(folder / "trace.pftrace")
        return failed, record

    def write_results(self):
        temporary = self.out / "results.json.tmp"
        temporary.write_text(json.dumps(self.results, indent=1))
        temporary.replace(self.out / "results.json")

    def prepare_first_run(self, number):
        started = time.time()
        try:
            self.emulator.boot_wiped()
            self.install()
        except (HarnessError, subprocess.TimeoutExpired) as error:
            self.results["stopped"] = f"no first run for iteration {number}: {error}"
            self.finish()
            raise
        print(f"[flake_hunt] shard {self.args.shard} iteration {number}: wiped, booted and installed in "
              f"{time.time() - started:.0f} s", flush=True)

    def run(self):
        if not self.emulator:
            self.install()
        failures = 0
        self.write_results()
        for number in range(1, self.args.iterations + 1):
            if self.past_deadline():
                self.results["stopped"] = self.results["stopped"] or f"deadline reached before iteration {number}"
                break
            if self.args.stop_after_failures and failures >= self.args.stop_after_failures:
                self.results["stopped"] = f"{failures} failing iterations reached before iteration {number}"
                break
            if self.emulator:
                self.prepare_first_run(number)
                if self.past_deadline():
                    self.results["stopped"] = f"deadline reached before iteration {number}, while its first run was prepared"
                    break
            if self.results["first_iteration_at"] is None:
                self.results["first_iteration_at"] = time.time()
            failed, record = self.iterate(number)
            failures += failed
            print(f"[flake_hunt] shard {self.args.shard} iteration {number}: {record['seconds']} s, ran "
                  + ", ".join(f"{n.rsplit('.', 1)[-1]}={k}" for c in record["calls"] for n, k in c["results"].items()),
                  flush=True)
            self.write_results()
        self.finish()
        for package in (self.test_package, self.package):
            self.device.adb("uninstall", package)

    def finish(self):
        self.results["finished_at"] = time.time()
        self.write_results()
        summary = summarize([self.results], expected_shards=1)
        (self.out / "summary.md").write_text(summary)
        print(summary, flush=True)
        if os.environ.get("GITHUB_STEP_SUMMARY"):
            with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as step_summary:
                step_summary.write(summary)


def summarize(shards, expected_shards):
    names = []
    for shard in shards:
        names += [n for n in shard["tests"] if n not in names]
    counts = {name: {} for name in names}
    for shard in shards:
        for name, by_kind in shard["counts"].items():
            for kind, count in by_kind.items():
                counts[name][kind] = counts[name].get(kind, 0) + count
    iterations = [i for shard in shards for i in shard["iterations"]]
    first = shards[0] if shards else {}
    lines = [f"## Flake hunt: {first.get('module', '?')}, API {first.get('sdk', '?')}, mode {first.get('mode', '?')}, "
             f"{len(shards)} of {expected_shards} shards reported, {len(iterations)} iterations run", "",
             "| Test | Passes | Failures | Failure kinds |", "| --- | ---: | ---: | --- |"]
    for name in names:
        passes = counts[name].get("pass", 0)
        failing = {k: v for k, v in counts[name].items() if k != "pass"}
        kinds = ", ".join(f"{k} {v}" for k, v in sorted(failing.items())) or "-"
        lines.append(f"| `{name}` | {passes} | {sum(failing.values())} | {kinds} |")
    lines.append("")
    seconds = [i["seconds"] for i in iterations]
    if seconds:
        ordered = sorted(seconds)
        lines.append(f"Iteration time: median {ordered[len(ordered) // 2]:.1f} s, min {ordered[0]:.1f} s, "
                     f"max {ordered[-1]:.1f} s.")
    first_runs = [i["first_run"] for i in iterations if i.get("first_run")]
    if first_runs:
        uptimes = sorted(float(f["uptime"]) for f in first_runs if re.fullmatch(r"\d+(?:\.\d+)?", f["uptime"]))
        started = f"each iteration started {uptimes[0]:.0f} to {uptimes[-1]:.0f} s after its boot" if uptimes else "no uptime read"
        unread = f", {len(first_runs) - len(uptimes)} uptimes unread" if 0 < len(uptimes) < len(first_runs) else ""
        lines.append(f"First runs: {len({f['boot_id'] for f in first_runs})} boots with wiped data in {len(iterations)} iterations, "
                     f"{started}{unread}.")
    for shard in shards:
        setup = ""
        if shard.get("job_started_at") and shard.get("first_iteration_at"):
            setup = f", setup {(shard['first_iteration_at'] - shard['job_started_at']) / 60:.1f} min before its first iteration"
        stopped = f", stopped: {shard['stopped']}" if shard.get("stopped") else ""
        order = (f", run order differed from the list in {shard['order_differs']} iterations"
                 if shard.get("order_differs") else "")
        lines.append(f"- Shard {shard['shard']}: {len(shard['iterations'])} of {shard['iterations_asked']} "
                     f"iterations{setup}{stopped}{order}.")
    missing = expected_shards - len(shards)
    if missing > 0:
        lines.append(f"- {missing} shard(s) left no results.json: read their job logs.")
    failures = [f for shard in shards for f in shard["failures"]]
    if failures:
        lines += ["", "| Shard | Iteration | Test | Kind | Detail |", "| ---: | ---: | --- | --- | --- |"]
        for f in failures:
            detail = f["detail"].replace("|", "\\|").replace("\n", " ")[:200]
            lines.append(f"| {f['shard']} | {f['iteration']} | `{f['test'].rsplit('.', 1)[-1]}` | {f['kind']} | {detail} |")
        lines += ["", "Evidence: artifact `flake-hunt-shard-<shard>`, folder `iteration-<NNNN>`."]
    return "\n".join(lines) + "\n"


def merge(args):
    shards = []
    for path in sorted(Path(args.inputs).glob("**/results.json")):
        shards.append(json.loads(path.read_text()))
    shards.sort(key=lambda s: s["shard"])
    summary = summarize(shards, args.expect_shards)
    print(summary)
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as step_summary:
            step_summary.write(summary)
    complete = len(shards) == args.expect_shards and all(
        len(s["iterations"]) == s["iterations_asked"] and not s.get("stopped") for s in shards)
    return 0 if complete and not any(s["failures"] for s in shards) else 1


def main():
    parser = argparse.ArgumentParser()
    commands = parser.add_subparsers(dest="command", required=True)
    run = commands.add_parser("run")
    env = os.environ.get
    run.add_argument("--module", default=env("HUNT_MODULE", "app"), choices=sorted(MODULES))
    run.add_argument("--tests", default=env("HUNT_TESTS", ""))
    run.add_argument("--iterations", type=int, default=int(env("HUNT_ITERATIONS", "50")))
    run.add_argument("--mode", default=env("HUNT_MODE", "separate"), choices=["separate", "together"])
    run.add_argument("--shard", type=int, default=int(env("HUNT_SHARD", "1")))
    run.add_argument("--stop-after-failures", type=int, default=int(env("HUNT_STOP_AFTER_FAILURES", "0")))
    run.add_argument("--call-timeout", type=int, default=int(env("HUNT_CALL_TIMEOUT", "900")))
    run.add_argument("--job-start", type=float, default=float(env("HUNT_JOB_START", "0")))
    run.add_argument("--deadline", type=float, default=float(env("HUNT_DEADLINE", "0")))
    run.add_argument("--watch", default=env("HUNT_WATCH", ""))
    run.add_argument("--trace", action="store_true", default=env("HUNT_TRACE", "false") == "true")
    run.add_argument("--first-run", action="store_true", default=env("HUNT_FIRST_RUN", "false") == "true")
    run.add_argument("--out", default=env("HUNT_OUT", "hunt-out"))
    run.add_argument("--serial")
    merged = commands.add_parser("merge")
    merged.add_argument("--inputs", required=True)
    merged.add_argument("--expect-shards", type=int, required=True)
    args = parser.parse_args()
    if args.command == "merge":
        return merge(args)
    if args.iterations < 1:
        print("[flake_hunt] iterations must be at least 1", file=sys.stderr)
        return 2
    try:
        Hunt(args).run()
    except (HarnessError, subprocess.TimeoutExpired) as error:
        print(f"[flake_hunt] {error}", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
