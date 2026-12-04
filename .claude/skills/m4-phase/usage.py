#!/usr/bin/env python3
import json
import math
import os
import sys
import time

CACHE = os.environ.get("M4_USAGE_CACHE") or os.path.expanduser("~/.claude/statusline-rate-cache.json")
LIMIT = 90
STALE_AFTER = 60 * 60
WAIT_MARGIN = 10 * 60
MAX_RESET_AHEAD = 24 * 60 * 60
REREAD_PAUSE = 2


def verdict(word, reason):
    print(f"{word}: {reason}", flush=True)
    sys.exit(0 if word == "GO" else 1)


def clock(epoch):
    return time.strftime("%H:%M", time.localtime(epoch))


def number(value):
    if isinstance(value, bool) or not isinstance(value, (int, float)) or not math.isfinite(value):
        return None
    return value


def read_cache():
    try:
        with open(CACHE) as f:
            return json.load(f)
    except (OSError, ValueError):
        time.sleep(REREAD_PAUSE)
    with open(CACHE) as f:
        return json.load(f)


def check(waited=0):
    if not os.path.isfile(CACHE):
        return "UNKNOWN", f"no {CACHE}; the status line has not saved usage yet", None
    age = time.time() - os.path.getmtime(CACHE)
    try:
        data = read_cache()
    except (OSError, ValueError) as ex:
        return "UNKNOWN", f"could not read {CACHE}: {ex}", None
    if not isinstance(data, dict):
        return "UNKNOWN", f"{CACHE} holds no usage figures", None

    five_hour = number(data.get("usage_pct"))
    weekly = number(data.get("weekly_pct"))
    resets_at = number(data.get("resets_at"))
    if resets_at is not None and resets_at > time.time() + MAX_RESET_AHEAD:
        resets_at = None
    reset_passed = resets_at is not None and resets_at <= time.time()
    if reset_passed:
        five_hour = 0

    summary = f"5-hour {five_hour}%, weekly {weekly}%, saved {int(age // 60)} min ago"
    if resets_at:
        summary += f", 5-hour window resets {clock(resets_at)}"
    allowed_age = STALE_AFTER + (waited if reset_passed else 0)
    if age > allowed_age:
        return "UNKNOWN", f"{summary}; older than {int(allowed_age // 60)} min", resets_at
    if weekly is not None and weekly >= LIMIT:
        return "STOP-WEEKLY", summary, resets_at
    if five_hour is not None and five_hour >= LIMIT:
        return "STOP-5H", summary, resets_at
    if five_hour is None or weekly is None:
        return "UNKNOWN", f"{summary}; a figure is missing", resets_at
    return "GO", summary, resets_at


def wait_for_reset():
    start = time.time()
    while True:
        word, summary, resets_at = check(time.time() - start)
        if word != "STOP-5H":
            verdict(word, summary)
        if not resets_at:
            verdict("UNKNOWN", f"{summary}; no reset time to wait for")
        wake = resets_at + WAIT_MARGIN
        print(f"WAIT: {summary}; checking again at {clock(wake)}", flush=True)
        while time.time() < wake:
            time.sleep(max(0, min(60, wake - time.time())))


args = sys.argv[1:]
if args == ["--wait"]:
    wait_for_reset()
elif args:
    print("usage: usage.py [--wait]", file=sys.stderr)
    sys.exit(2)
else:
    verdict(*check()[:2])
