#!/usr/bin/env python3
import datetime
import os
import subprocess
import sys

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.realpath(__file__))))
MARKER = os.path.join(REPO, ".git", "m4-code-review-ok")


def git(*args):
    return subprocess.run(["git", "-C", REPO, *args], capture_output=True, text=True, check=True).stdout.strip()


def fail(message):
    print(f"review-mark: {message}", file=sys.stderr)
    sys.exit(1)


if len(sys.argv) != 2:
    fail("usage: review-mark.py <review transcript .jsonl>")
transcript = os.path.realpath(sys.argv[1])
if not os.path.isfile(transcript):
    fail(f"no transcript at {transcript}")

with open(transcript) as f:
    first = f.readline()
    rest = f.read()
if "xhigh effort" not in first:
    fail("transcript does not start with an xhigh /code-review prompt")
if '"attributionSkill":"code-review"' not in rest:
    fail("transcript has no code-review turns")
if REPO not in first and REPO not in rest:
    fail(f"transcript never mentions {REPO}, so it reviewed another repo")

if git("status", "--porcelain", "--untracked-files=no"):
    fail("the repo has uncommitted changes; commit the review's fixes first")

try:
    last_push = int(git("log", "-1", "--format=%ct", "origin/main"))
except subprocess.CalledProcessError:
    fail("there is no origin/main to compare the transcript with; fetch first")
if os.path.getmtime(transcript) <= last_push:
    fail("transcript is older than the last commit on origin/main")

head = git("rev-parse", "HEAD")
if os.path.exists(MARKER):
    with open(MARKER) as f:
        marked = f.read().split()[:1]
    if marked != [head] and os.path.getmtime(transcript) <= os.path.getmtime(MARKER):
        fail("transcript is older than the last review mark; review the commits made since then")
stamp = datetime.datetime.now().isoformat(timespec="seconds")
with open(MARKER, "w") as f:
    f.write(f"{head}\t{stamp}\t{transcript}\n")
print(f"marked {head[:7]} as reviewed ({transcript})")
