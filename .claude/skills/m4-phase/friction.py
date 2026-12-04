#!/usr/bin/env python3
import argparse
import datetime
import glob
import json
import os
import subprocess
import sys

PROJECT = os.path.expanduser("~/.claude/projects/-mnt-data-Workspace-M4")
REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(os.path.realpath(__file__)))))
REVIEW_FIX = "Fixed what the /code-review"


def parse_time(stamp):
    return datetime.datetime.fromisoformat(stamp.replace("Z", "+00:00")).timestamp()


def read_transcript(path):
    stats = {"peak": 0, "out": 0, "turns": 0, "first": None, "last": None, "contexts": []}
    with open(path, errors="replace") as f:
        for line in f:
            try:
                entry = json.loads(line)
            except ValueError:
                continue
            if not isinstance(entry, dict):
                continue
            stamp = entry.get("timestamp")
            if stamp:
                at = parse_time(stamp)
                stats["first"] = at if stats["first"] is None else min(stats["first"], at)
                stats["last"] = at if stats["last"] is None else max(stats["last"], at)
            usage = (entry.get("message") or {}).get("usage") if entry.get("type") == "assistant" else None
            if usage and stamp:
                context = (usage.get("input_tokens", 0) + usage.get("cache_read_input_tokens", 0)
                           + usage.get("cache_creation_input_tokens", 0))
                stats["peak"] = max(stats["peak"], context)
                stats["out"] += usage.get("output_tokens", 0)
                stats["turns"] += 1
                stats["contexts"].append((parse_time(stamp), context))
    return stats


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
        reviews = [t for i, t, m in metas if m.get("parentAgentId") == agent_id and os.path.isfile(t)]
        review_out = sum(read_transcript(t)["out"] for t in reviews)
        session = os.path.dirname(os.path.dirname(transcript))
        agents.append({"name": meta["name"], "session": session + ".jsonl", "reviews": len(reviews),
                       "review_out": review_out, **stats})
    return sorted(agents, key=lambda a: a["first"])


def git_commits(since, until):
    out = subprocess.run(
        ["git", "-C", REPO, "log", "origin/main", f"--since=@{int(since)}", f"--until=@{int(until)}", "--format=%h\t%s"],
        capture_output=True, text=True).stdout
    return [line.split("\t", 1) for line in out.splitlines() if "\t" in line]


def ci_runs():
    try:
        out = subprocess.run(
            ["gh", "run", "list", "--limit", "300", "--json", "workflowName,conclusion,createdAt"],
            capture_output=True, text=True, check=True, cwd=REPO).stdout
        return [{**r, "at": parse_time(r["createdAt"])} for r in json.loads(out)]
    except (OSError, subprocess.CalledProcessError, ValueError):
        return None


def main_context_at(session_stats, at):
    before = [c for t, c in session_stats["contexts"] if t <= at]
    return before[-1] if before else None


def k(tokens):
    return f"{tokens / 1000:.0f}k"


def report(phase, metas, runs, sessions):
    agents = phase_agents(phase, metas)
    print(f"## Phase {phase}")
    if not agents:
        print(f"No subagents named p{phase}-* found.\n")
        return
    print("| Subagent | Start | Min | Peak context | Output | Turns | Reviews (output) | Main session +ctx | Commits to next start (review fixes) | CI fails / runs |")
    print("|---|---|---|---|---|---|---|---|---|---|")
    totals = {"commits": 0, "fixes": 0}
    for index, agent in enumerate(agents):
        first, last = agent["first"], agent["last"]
        window_end = last + 900
        if index + 1 < len(agents):
            window_end = min(window_end, agents[index + 1]["first"])
        session = sessions.setdefault(agent["session"], read_transcript(agent["session"]) if os.path.isfile(agent["session"]) else None)
        growth = "-"
        if session:
            start, end = main_context_at(session, first), main_context_at(session, last + 120)
            if start is not None and end is not None:
                growth = f"{(end - start) / 1000:+.0f}k" if end >= start else "compacted"
        commits = git_commits(first, window_end)
        fixes = sum(1 for _, subject in commits if subject.startswith(REVIEW_FIX))
        totals["commits"] += len(commits)
        totals["fixes"] += fixes
        ci = "-"
        if runs is not None:
            window = [r for r in runs if first <= r["at"] < window_end and r["workflowName"] == "CI"]
            ci = f"{sum(1 for r in window if r['conclusion'] == 'failure')} / {len(window)}"
        start_text = datetime.datetime.fromtimestamp(first).strftime("%m-%d %H:%M")
        print(f"| {agent['name']} | {start_text} | {(last - first) / 60:.0f} | {k(agent['peak'])} | {k(agent['out'])}"
              f" | {agent['turns']} | {agent['reviews']} ({k(agent['review_out'])}) | {growth}"
              f" | {len(commits)} ({fixes}) | {ci} |")
    span_start, span_end = agents[0]["first"], agents[-1]["last"]
    print()
    print(f"Peak context over 400k: {sum(1 for a in agents if a['peak'] > 400_000)} of {len(agents)} subagents.")
    print(f"Commits: {totals['commits']}, of which review fixes: {totals['fixes']}.")
    if runs is not None:
        nightly = [r for r in runs if span_start <= r["at"] <= span_end + 900 and r["workflowName"] != "CI"]
        failed = sum(1 for r in nightly if r["conclusion"] == "failure")
        print(f"Nightly emulator runs: {failed} failed of {len(nightly)}.")
    else:
        print("CI: gh could not list runs, so CI columns are blank.")
    print()


parser = argparse.ArgumentParser(description="Per-phase friction figures from subagent transcripts, git and gh.")
parser.add_argument("phases", nargs="+", type=int, help="phase numbers, e.g. 1 2 to compare")
args = parser.parse_args()
if not os.path.isdir(PROJECT):
    sys.exit(f"friction: no transcripts at {PROJECT}")
all_metas = load_metas()
all_runs = ci_runs()
main_sessions = {}
for number in args.phases:
    report(number, all_metas, all_runs, main_sessions)
