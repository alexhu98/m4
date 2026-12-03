#!/usr/bin/env python3
import argparse
import glob
import json
import os
import sys
import time

PROJECT = os.path.expanduser("~/.claude/projects/-mnt-data-Workspace-M4")


def find_step(name):
    metas = []
    for path in glob.glob(os.path.join(PROJECT, "*", "subagents", "agent-*.meta.json")):
        try:
            with open(path) as f:
                if json.load(f).get("name") == name:
                    metas.append(path)
        except (OSError, ValueError):
            pass
    if not metas:
        return None, None
    meta = max(metas, key=os.path.getmtime)
    agent_id = os.path.basename(meta)[len("agent-"):-len(".meta.json")]
    return agent_id, os.path.dirname(meta)


def transcripts(agent_id, folder):
    files = [os.path.join(folder, f"agent-{agent_id}.jsonl")]
    for path in glob.glob(os.path.join(folder, "agent-*.meta.json")):
        try:
            with open(path) as f:
                if json.load(f).get("parentAgentId") == agent_id:
                    files.append(path[:-len(".meta.json")] + ".jsonl")
        except (OSError, ValueError):
            pass
    return [f for f in files if os.path.isfile(f)]


def last_write(files):
    newest = max(files, key=os.path.getmtime)
    return os.path.getmtime(newest), newest


parser = argparse.ArgumentParser()
parser.add_argument("name", help="the step subagent's name, e.g. p1-step5")
parser.add_argument("--idle", type=float, default=15, help="minutes without a write that count as stalled")
parser.add_argument("--max", type=float, default=240, help="minutes after which the watchdog gives up")
parser.add_argument("--since", type=float, help="epoch seconds the step started; TIMEOUT counts from here")
parser.add_argument("--check", action="store_true", help="print the state once and exit")
args = parser.parse_args()

started = time.time()
step_start = args.since or started
while True:
    agent_id, folder = find_step(args.name)
    if agent_id is None:
        if args.check or time.time() - started > 120:
            print(f"GONE: no subagent named {args.name}")
            sys.exit(2)
        time.sleep(15)
        continue
    files = transcripts(agent_id, folder)
    if not files:
        if args.check:
            print(f"{args.name}: no transcript written yet")
            sys.exit(0)
        files = [os.path.join(folder, f"agent-{agent_id}.meta.json")]
    written, newest = last_write(files)
    idle = (time.time() - written) / 60
    state = f"{args.name}: last write {time.strftime('%H:%M:%S', time.localtime(written))} ({idle:.1f} min ago) in {os.path.basename(newest)}; {len(files)} transcript(s) watched"
    if args.check:
        print(state)
        sys.exit(0)
    if idle >= args.idle:
        print(f"STALLED: {state}")
        sys.exit(1)
    if (time.time() - step_start) / 60 >= args.max:
        print(f"TIMEOUT: {state}")
        sys.exit(3)
    time.sleep(30)
