#!/usr/bin/env python3
import json
import os
import sys
import time

CACHE = os.path.expanduser("~/.claude/statusline-rate-cache.json")
LIMIT = 90
STALE_AFTER = 60 * 60


def verdict(word, reason):
    print(f"{word}: {reason}")
    sys.exit(0 if word == "GO" else 1)


if not os.path.isfile(CACHE):
    verdict("UNKNOWN", f"no {CACHE}; the status line has not saved usage yet")
age = time.time() - os.path.getmtime(CACHE)
try:
    with open(CACHE) as f:
        data = json.load(f)
except (OSError, ValueError) as ex:
    verdict("UNKNOWN", f"could not read {CACHE}: {ex}")

five_hour = data.get("usage_pct")
weekly = data.get("weekly_pct")
resets_at = data.get("resets_at")
if resets_at and resets_at <= time.time():
    five_hour = 0

summary = f"5-hour {five_hour}%, weekly {weekly}%, saved {int(age // 60)} min ago"
if resets_at:
    summary += f", 5-hour window resets {time.strftime('%H:%M', time.localtime(resets_at))}"
if age > STALE_AFTER:
    verdict("UNKNOWN", f"{summary}; older than {STALE_AFTER // 60} min")
if weekly is not None and weekly >= LIMIT:
    verdict("STOP-WEEKLY", summary)
if five_hour is not None and five_hour >= LIMIT:
    verdict("STOP-5H", summary)
if five_hour is None or weekly is None:
    verdict("UNKNOWN", f"{summary}; a figure is missing")
verdict("GO", summary)
