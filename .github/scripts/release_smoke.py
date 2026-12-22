#!/usr/bin/env python3
import argparse
import os
import re
import subprocess
import sys
import time

PACKAGE = "com.prettygoodcomputing.m4"
ACTIVITY = f"{PACKAGE}/.MainActivity"
SETTLE_SECONDS = 5
CRASH_LINE = re.compile(r"^\S+ \S+\s+(?P<pid>\d+)\s+\d+ \w AndroidRuntime: (?P<text>.*)$")
M4_FATE_LINE = re.compile(r" [A-Z] (?:ActivityManager|DEBUG) *: .*" + re.escape(PACKAGE) + r"(?!\w|\.\w)")


class SmokeFailure(Exception):
    pass


def headline(output):
    return next((line for line in reversed(output.splitlines()) if line[:1].strip()), "no output")


def adb(*args, timeout=60, check=True):
    command = f"adb {' '.join(args)}"
    try:
        done = subprocess.run(["adb", *args], stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                              text=True, errors="replace", timeout=timeout)
    except subprocess.TimeoutExpired:
        raise SmokeFailure(f"{command} took more than {timeout} s")
    except OSError as error:
        raise SmokeFailure(f"{command} couldn't run: {error}")
    if check and done.returncode != 0:
        raise SmokeFailure(f"{command} exited {done.returncode}: {headline(done.stdout)}\n{done.stdout.strip()}")
    return done.stdout


def m4_crash(log):
    lines = [match for match in map(CRASH_LINE.match, log.splitlines()) if match]
    fatal = {line["pid"] for line in lines if line["text"].startswith("FATAL EXCEPTION")}
    m4 = {line["pid"] for line in lines if line["text"].startswith(f"Process: {PACKAGE}, ")}
    return "\n".join(line["text"] for line in lines if line["pid"] in fatal & m4)


def m4_fate(log):
    return "".join(f"\n{line}" for line in log.splitlines() if M4_FATE_LINE.search(line))


def problem(first_pid, last_pid, log):
    crash = m4_crash(log)
    if crash:
        exception = next((line for line in crash.splitlines() if not line.startswith(("FATAL EXCEPTION", "Process: "))), "")
        return f"M4 crashed: {exception}\n{crash}"
    if not first_pid:
        return f"M4's process was gone right after the launch{m4_fate(log)}"
    if not last_pid:
        return f"M4's process was gone {SETTLE_SECONDS} s after the launch{m4_fate(log)}"
    if first_pid != last_pid:
        return (f"M4's process restarted within {SETTLE_SECONDS} s of the launch (pid {first_pid}, then {last_pid})"
                f"{m4_fate(log)}")
    return None


def pid():
    output = adb("shell", "pidof", PACKAGE, check=False).strip()
    if output and not output.replace(" ", "").isdigit():
        raise SmokeFailure(f"adb shell pidof {PACKAGE} answered: {output}")
    return output


def launch(apk):
    if not os.environ.get("ANDROID_SERIAL", "").startswith("emulator-"):
        raise SmokeFailure("no emulator: set ANDROID_SERIAL to a running emulator's serial, such as emulator-5554")
    adb("install", "-r", "-g", apk, timeout=180)
    adb("shell", "am", "force-stop", PACKAGE)
    adb("logcat", "-b", "system,crash", "-c")
    started = adb("shell", "am", "start", "-W", "-n", ACTIVITY, timeout=120)
    print(started.strip(), flush=True)
    first_pid = pid()
    time.sleep(SETTLE_SECONDS)
    last_pid = pid()
    return problem(first_pid, last_pid, adb("logcat", "-b", "system,crash", "-d", "-v", "threadtime"))


def report(failure):
    if failure is None:
        summary = f"Release build: launched and still running after {SETTLE_SECONDS} s"
        print(summary)
    else:
        summary = f"Release build: FAILED\n\n```\n{failure}\n```"
        print(failure)
        print(f"::error title=Release build launch::{failure.splitlines()[0]}")
    path = os.environ.get("GITHUB_STEP_SUMMARY")
    if path:
        with open(path, "a") as f:
            f.write(summary + "\n")


def main(argv=None):
    parser = argparse.ArgumentParser(description="Launch M4's release APK on an emulator and fail if it crashes")
    parser.add_argument("apk")
    args = parser.parse_args(argv)
    try:
        failure = launch(args.apk)
    except SmokeFailure as error:
        failure = str(error)
    report(failure)
    return 1 if failure else 0


if __name__ == "__main__":
    sys.exit(main())
