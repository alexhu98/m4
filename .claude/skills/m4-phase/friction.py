#!/usr/bin/env python3
import argparse
import datetime
import glob
import json
import math
import os
import subprocess
import sys

PROJECT = os.path.expanduser("~/.claude/projects/-mnt-data-Workspace-M4")
REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(os.path.realpath(__file__)))))
REVIEW_FIX = "Fixed what the /code-review"
TEAMMATE_MESSAGE = "<teammate-message"
IDLE = 15 * 60
CI_WORKFLOW = "CI"
NIGHTLY_WORKFLOW = "Nightly emulator tests"
RED = {"failure", "timed_out", "startup_failure"}


def parse_time(stamp):
    return datetime.datetime.fromisoformat(stamp.replace("Z", "+00:00")).timestamp()


def message_text(message):
    content = message.get("content")
    if isinstance(content, list) and content and isinstance(content[0], dict):
        content = content[0].get("text")
    return content if isinstance(content, str) else ""


def read_transcript(path):
    stats = {"peak": 0, "first": None, "last": None, "events": [], "contexts": []}
    outputs = {}
    prompted = False
    with open(path, errors="replace") as f:
        for number, line in enumerate(f):
            try:
                entry = json.loads(line)
            except ValueError:
                continue
            if not isinstance(entry, dict) or not entry.get("timestamp"):
                continue
            at = parse_time(entry["timestamp"])
            message = entry.get("message") if isinstance(entry.get("message"), dict) else {}
            from_main = entry.get("type") == "user" and message_text(message).startswith(TEAMMATE_MESSAGE)
            prompted = prompted or entry.get("type") == "user"
            if prompted:
                stats["events"].append((at, from_main))
            usage = message.get("usage") if entry.get("type") == "assistant" else None
            if usage:
                context = (usage.get("input_tokens", 0) + usage.get("cache_read_input_tokens", 0)
                           + usage.get("cache_creation_input_tokens", 0))
                stats["peak"] = max(stats["peak"], context)
                outputs[message.get("id") or number] = usage.get("output_tokens", 0)
                stats["contexts"].append((at, context))
    stats["events"].sort()
    stats["contexts"].sort()
    if stats["events"]:
        stats["first"], stats["last"] = stats["events"][0][0], stats["events"][-1][0]
    stats["out"] = sum(outputs.values())
    stats["turns"] = len(outputs)
    return stats


def active_and_wait(events):
    active = wait = 0
    for (earlier, _), (later, from_main) in zip(events, events[1:]):
        if later - earlier > IDLE and from_main:
            wait += later - earlier
        else:
            active += later - earlier
    return active, wait


def load_metas():
    metas = []
    for path in glob.glob(os.path.join(PROJECT, "*", "subagents", "agent-*.meta.json")):
        try:
            with open(path) as f:
                meta = json.load(f)
        except (OSError, ValueError):
            continue
        agent_id = os.path.basename(path)[len("agent-"):-len(".meta.json")]
        metas.append((agent_id, path[:-len(".meta.json")] + ".jsonl", meta))
    return metas


def phase_agents(phase, metas):
    prefix = f"p{phase}-"
    agents = []
    for agent_id, transcript, meta in metas:
        if not (meta.get("name") or "").startswith(prefix) or not os.path.isfile(transcript):
            continue
        stats = read_transcript(transcript)
        if stats["first"] is None:
            continue
        reviews = [read_transcript(t) for i, t, m in metas if m.get("parentAgentId") == agent_id and os.path.isfile(t)]
        active, wait = active_and_wait(sorted(stats["events"] + [e for r in reviews for e in r["events"]]))
        session = os.path.dirname(os.path.dirname(transcript))
        agents.append({"name": meta["name"], "session": session + ".jsonl", "reviews": len(reviews),
                       "review_out": sum(r["out"] for r in reviews), "active": active, "wait": wait, **stats})
    return sorted(agents, key=lambda a: a["first"])


def git_commits(since, until):
    out = subprocess.run(
        ["git", "-C", REPO, "log", "origin/main", f"--since=@{math.ceil(since)}", f"--until=@{math.ceil(until) - 1}",
         "--format=%h\t%s"],
        capture_output=True, text=True).stdout
    return [line.split("\t", 1) for line in out.splitlines() if "\t" in line]


def ci_runs(since):
    created = datetime.datetime.fromtimestamp(since, datetime.timezone.utc).strftime("%Y-%m-%d")
    try:
        out = subprocess.run(
            ["gh", "run", "list", "--limit", "1000", "--created", f">={created}",
             "--json", "workflowName,conclusion,createdAt"],
            capture_output=True, text=True, check=True, cwd=REPO).stdout
        return [{**r, "at": parse_time(r["createdAt"])} for r in json.loads(out)]
    except (OSError, subprocess.CalledProcessError, ValueError):
        return None


def main_growth(contexts, start_at, end_at):
    head = sum(1 for t, _ in contexts if t <= start_at)
    window = [c for t, c in contexts if t <= end_at][max(head - 1, 0):]
    if head == 0 or not window:
        return "-"
    if any(later < earlier / 2 for earlier, later in zip(window, window[1:])):
        return "compacted"
    return f"{(window[-1] - window[0]) / 1000:+.0f}k"


def k(tokens):
    return f"{tokens / 1000:.0f}k"


def report(phase, agents, runs, sessions):
    print(f"## Phase {phase}")
    if not agents:
        print(f"No subagents named p{phase}-* found.\n")
        return
    print("| Subagent | Start | Min (wait) | Peak context | Output | Turns | Reviews (output) | Main session +ctx | Commits (review fixes) | CI fails / runs |")
    print("|---|---|---|---|---|---|---|---|---|---|")
    totals = {"commits": 0, "fixes": 0}
    for index, agent in enumerate(agents):
        first, last = agent["first"], agent["last"]
        window_end = last + 900
        if index + 1 < len(agents):
            window_end = min(window_end, agents[index + 1]["first"])
        if agent["session"] not in sessions:
            sessions[agent["session"]] = read_transcript(agent["session"]) if os.path.isfile(agent["session"]) else None
        session = sessions[agent["session"]]
        growth = main_growth(session["contexts"], first, last + 120) if session else "-"
        commits = git_commits(first, window_end)
        fixes = sum(1 for _, subject in commits if subject.startswith(REVIEW_FIX))
        totals["commits"] += len(commits)
        totals["fixes"] += fixes
        ci = "-"
        if runs is not None:
            window = [r for r in runs if first <= r["at"] < window_end and r["workflowName"] == CI_WORKFLOW]
            ci = f"{sum(1 for r in window if r['conclusion'] in RED)} / {len(window)}"
        start_text = datetime.datetime.fromtimestamp(first).strftime("%m-%d %H:%M")
        print(f"| {agent['name']} | {start_text} | {agent['active'] / 60:.0f} ({agent['wait'] / 60:.0f}) | {k(agent['peak'])}"
              f" | {k(agent['out'])} | {agent['turns']} | {agent['reviews']} ({k(agent['review_out'])}) | {growth}"
              f" | {len(commits)} ({fixes}) | {ci} |")
    span_start, span_end = agents[0]["first"], max(a["last"] for a in agents)
    print()
    print(f"Peak context over 400k: {sum(1 for a in agents if a['peak'] > 400_000)} of {len(agents)} subagents.")
    print(f"Commits: {totals['commits']}, of which review fixes: {totals['fixes']}.")
    if runs is not None:
        nightly = [r for r in runs if span_start <= r["at"] <= span_end + 900 and r["workflowName"] == NIGHTLY_WORKFLOW]
        failed = sum(1 for r in nightly if r["conclusion"] in RED)
        print(f"Nightly emulator runs: {failed} failed of {len(nightly)}.")
    else:
        print("CI: gh could not list runs, so the CI column shows -.")
    print()


parser = argparse.ArgumentParser(description="Per-phase friction figures from subagent transcripts, git and gh.")
parser.add_argument("phases", nargs="+", type=int, help="phase numbers, e.g. 1 2 to compare")
args = parser.parse_args()
if not os.path.isdir(PROJECT):
    sys.exit(f"friction: no transcripts at {PROJECT}")
all_metas = load_metas()
phases = {number: phase_agents(number, all_metas) for number in args.phases}
starts = [agent["first"] for agents in phases.values() for agent in agents]
all_runs = ci_runs(min(starts)) if starts else None
main_sessions = {}
for number, agents in phases.items():
    report(number, agents, all_runs, main_sessions)
