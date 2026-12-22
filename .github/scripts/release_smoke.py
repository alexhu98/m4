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


class SmokeFailure(Exception):
    pass


def adb(*args, timeout=60, check=True):
    try:
        done = subprocess.run(["adb", *args], stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                              text=True, errors="replace", timeout=timeout)
    except subprocess.TimeoutExpired:
        raise SmokeFailure(f"adb {' '.join(args)} took more than {timeout} s")
    if check and done.returncode != 0:
        raise SmokeFailure(f"adb {' '.join(args)} exited {done.returncode}: {done.stdout.strip()}")
    return done.stdout


def m4_crash(log):
    lines = [match for match in map(CRASH_LINE.match, log.splitlines()) if match]
    fatal = {line["pid"] for line in lines if line["text"].startswith("FATAL EXCEPTION")}
    m4 = {line["pid"] for line in lines if line["text"].startswith(f"Process: {PACKAGE}, ")}
    return "\n".join(line["text"] for line in lines if line["pid"] in fatal & m4)


def problem(started, first_pid, last_pid, log):
    crash = m4_crash(log)
    if crash:
        exception = next((line for line in crash.splitlines() if not line.startswith(("FATAL EXCEPTION", "Process: "))), "")
        return f"M4 crashed: {exception}\n{crash}"
    if re.search(r"^Error\b", started, re.MULTILINE):
        return f"M4 did not start:\n{started.strip()}"
    if not first_pid:
        return "M4's process was gone right after the launch"
    if not last_pid:
        return f"M4's process was gone {SETTLE_SECONDS} s after the launch"
    if first_pid != last_pid:
        return f"M4's process restarted within {SETTLE_SECONDS} s of the launch (pid {first_pid}, then {last_pid})"
    return None


def pid():
    return adb("shell", "pidof", PACKAGE, check=False).strip()


def launch(apk):
    adb("install", "-r", "-g", apk, timeout=180)
    adb("shell", "am", "force-stop", PACKAGE)
    adb("logcat", "-b", "crash", "-c")
    started = adb("shell", "am", "start", "-W", "-n", ACTIVITY, timeout=120)
    print(started.strip(), flush=True)
    first_pid = pid()
    time.sleep(SETTLE_SECONDS)
    last_pid = pid()
    return problem(started, first_pid, last_pid, adb("logcat", "-b", "crash", "-d", "-v", "threadtime"))


def report(failure):
    if failure is None:
        summary = f"Release build: launched and still running after {SETTLE_SECONDS} s"
        print(summary)
    else:
        headline = failure.split("\n", 1)[0]
        summary = f"Release build: FAILED\n\n```\n{failure}\n```"
        print(failure)
        print(f"::error title=Release build launch::{headline}")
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
