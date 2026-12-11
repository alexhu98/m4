import argparse
import os
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

PACKAGE = "com.prettygoodcomputing.m4"
M4_WINDOW = f"{PACKAGE}/{PACKAGE}.MainActivity"
RESULTS = Path("build/outputs/androidTest-results/connected")
MESSAGE_LIMIT = 200

NEW = "NEW"
SYSTEM_UI_DIALOG = "known: P4-D34"
STUCK_STATUS_BAR = "known: P4-D35"
MEDIA_STALL = "known: P4-D36"

SYSTEM_UI_NOT_RESPONDING = re.compile(r"System UI isn['’]t responding")
PLAYING_WAIT = re.compile(
    r"^java\.lang\.AssertionError: timed out waiting for (?:the video )?playing(?: again)?(?: null| state 2, error null)?$"
)
CODEC_STALL = re.compile(r"\bCCodec\s*: \[[^\]]+\] previous call to \w+ exceeded timeout")
TOUCH_WAIT = re.compile(
    r"^java\.lang\.AssertionError: timed out waiting for (?P<target>\S+) to take a touch at "
    r"\((?P<x>-?[\d.]+), (?P<y>-?[\d.]+)\): input rotation (?P<rotation>\S+), windows: (?P<windows>.*?)"
    r"(?:; window manager: (?P<window_manager>.*))?$"
)
INPUT_WINDOW = re.compile(
    r"^(?P<name>.*) \[(?P<flags>[^\]]*)\] frame \[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\] touchable (?P<touchable>.*)$"
)
RECT = re.compile(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")
STATUS_BAR_WINDOW = re.compile(r"[0-9a-f]+ StatusBar")
STATUS_BAR_SOURCE = re.compile(r"type=statusBars [^;]*?visible=(true|false)")
M4_FOCUSED = re.compile(r"mFocusedWindow=Window\{[0-9a-f]+ u\d+ " + re.escape(M4_WINDOW) + r"\}")


def first_line(text):
    return next((line.strip() for line in (text or "").split("\n") if line.strip()), "")


def window_taking_touch(x, y, rotation, windows_text):
    windows = []
    for entry in windows_text.split("; "):
        match = INPUT_WINDOW.match(entry)
        if match is None:
            return None
        flags = {flag.strip() for flag in match["flags"].split("|")}
        frame = [int(match.group(i)) for i in range(3, 7)]
        windows.append((match["name"], flags, frame, match["touchable"]))
    shown = [frame for _, flags, frame, _ in windows if "NOT_VISIBLE" not in flags]
    if not shown:
        return None
    width = max(frame[2] for frame in shown)
    height = max(frame[3] for frame in shown)
    physical = {
        "ROT_0": (x, y),
        "ROT_90": (y, height - x),
        "ROT_180": (width - x, height - y),
        "ROT_270": (width - y, x),
    }.get(rotation)
    if physical is None:
        return None
    px, py = physical
    for name, flags, _, touchable in windows:
        if flags & {"NOT_VISIBLE", "NOT_TOUCHABLE", "SPY"}:
            continue
        for left, top, right, bottom in RECT.findall(touchable):
            if int(left) <= px < int(right) and int(top) <= py < int(bottom):
                return name
    return None


def is_stuck_status_bar(line):
    match = TOUCH_WAIT.match(line)
    if match is None or match["target"] != M4_WINDOW:
        return False
    try:
        x, y = float(match["x"]), float(match["y"])
    except ValueError:
        return False
    taker = window_taking_touch(x, y, match["rotation"], match["windows"])
    if taker is None or not STATUS_BAR_WINDOW.fullmatch(taker):
        return False
    window_manager = match["window_manager"]
    if window_manager is None:
        return True
    shown = STATUS_BAR_SOURCE.findall(window_manager)
    return bool(shown) and all(visible == "false" for visible in shown) and bool(M4_FOCUSED.search(window_manager))


def read_module(xml_paths):
    tests = []
    for xml_path in xml_paths:
        logcats = {path.name: path for path in xml_path.parent.rglob("logcat-*.txt")}
        for case in ET.parse(xml_path).getroot().iter("testcase"):
            cls, name = case.get("classname", ""), case.get("name", "")
            problem = next((child for child in case if child.tag in ("failure", "error")), None)
            skipped = any(child.tag == "skipped" for child in case)
            text = None
            if problem is not None:
                text = problem.text or problem.get("message") or ""
            logcat = logcats.get(f"logcat-{cls}-{name}.txt")
            tests.append({
                "class": cls,
                "name": name,
                "failed": problem is not None,
                "skipped": skipped,
                "text": text,
                "first": first_line(text) if text is not None else "",
                "logcat": logcat,
            })
    return tests


def logcat_has_codec_stall(path):
    if path is None:
        return False
    with open(path, encoding="utf-8", errors="replace") as f:
        return any(CODEC_STALL.search(line) for line in f)


def stall_onset(tests):
    first_stall = next((i for i, test in enumerate(tests) if logcat_has_codec_stall(test["logcat"])), None)
    if first_stall is None:
        return None
    onset = first_stall
    for i in range(first_stall - 1, -1, -1):
        if tests[i]["skipped"]:
            continue
        if tests[i]["failed"] and PLAYING_WAIT.match(tests[i]["first"]):
            onset = i
        else:
            break
    return onset


def label_tests(tests):
    onset = stall_onset(tests)
    labelled = []
    for i, test in enumerate(tests):
        if not test["failed"]:
            continue
        if SYSTEM_UI_NOT_RESPONDING.search(test["text"]):
            label = SYSTEM_UI_DIALOG
        elif is_stuck_status_bar(test["first"]):
            label = STUCK_STATUS_BAR
        elif onset is not None and i >= onset and PLAYING_WAIT.match(test["first"]):
            label = MEDIA_STALL
        else:
            label = NEW
        labelled.append((test, label))
    return labelled


def android_test_modules(root):
    return sorted(path.parent.parent.name for path in Path(root).glob("*/src/androidTest") if path.is_dir())


def short_name(test):
    cls = test["class"]
    if cls.startswith(PACKAGE + "."):
        cls = cls[len(PACKAGE) + 1:]
    return f"{cls}#{test['name']}"


def cell(text):
    if len(text) > MESSAGE_LIMIT:
        text = text[:MESSAGE_LIMIT - 1] + "…"
    return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("|", "\\|")


def failed_exit_code(xml_paths):
    for folder in sorted({path.parent for path in xml_paths}):
        code_file = folder / "test-result-exit-code.txt"
        if code_file.is_file():
            code = code_file.read_text(encoding="utf-8", errors="replace").strip()
            if code not in ("", "0"):
                return code
    return None


def label_run(results, modules):
    rows = []
    ran = []
    missing = []
    for module in modules:
        xml_paths = sorted((Path(results) / module / RESULTS).rglob("TEST-*.xml"))
        if not xml_paths:
            missing.append(module)
            continue
        ran.append(module)
        labelled = label_tests(read_module(xml_paths))
        for test, label in labelled:
            rows.append((module, short_name(test), label, test["first"]))
        code = failed_exit_code(xml_paths)
        if not labelled and code is not None:
            rows.append((module, f"{module} (test run)", NEW, f"the test run failed (exit code {code}) with no failed test in its results"))
    failed_modules = sorted({module for module, _, _, _ in rows})
    not_run = []
    for module in missing:
        if failed_modules:
            not_run.append(module)
        else:
            reason = "no test results: none of the modules ran" if not ran else "no test results, and no other module failed"
            rows.append((module, f"{module} (all tests)", NEW, reason))
    return rows, not_run, failed_modules


def report(api_level, rows, not_run, failed_modules):
    counts = {}
    for _, _, label, _ in rows:
        counts[label] = counts.get(label, 0) + 1
    new = counts.get(NEW, 0)
    known = sorted((label, count) for label, count in counts.items() if label != NEW)
    lines = [f"### Nightly failure labels, API {api_level} (P4-D39)", ""]
    if not rows:
        lines.append("No failed tests.")
    else:
        parts = [f"{count} {label}" for label, count in known] + [f"{new} NEW"]
        lines.append(f"{len(rows)} failed: " + ", ".join(parts) + ". The run's result is unchanged.")
        lines += ["", "| Test | Label | First line of the message |", "|---|---|---|"]
        lines += [f"| {cell(test)} | {label} | {cell(message)} |" for _, test, label, message in rows]
    if not_run:
        lines += ["", f"Didn't run: {', '.join(not_run)} (no test results: Gradle stops after a module with failing tests, "
                      f"here {', '.join(failed_modules)})."]
    lines.append("")
    summary = ", ".join(f"{label} {count}" for label, count in known)
    note = f"{len(rows)} failed: {new} NEW" + (f", {summary}" if summary else "")
    if not_run:
        note += f"; didn't run: {', '.join(not_run)}"
    return "\n".join(lines), new, note


def main(argv=None):
    parser = argparse.ArgumentParser(description="Label the nightly's failed emulator tests (P4-D39).")
    parser.add_argument("--api-level", required=True)
    parser.add_argument("--results", default=".", help="the folder holding <module>/build/outputs/androidTest-results")
    parser.add_argument("--root", default=".", help="the repo, to find the modules with androidTest sources")
    parser.add_argument("--summary", default=os.environ.get("GITHUB_STEP_SUMMARY"))
    args = parser.parse_args(argv)
    rows, not_run, failed_modules = label_run(args.results, android_test_modules(args.root))
    markdown, new, note = report(args.api_level, rows, not_run, failed_modules)
    print(markdown)
    level = "error" if new else "notice"
    print(f"::{level} title=Nightly labels API {args.api_level}::{note}")
    if args.summary:
        with open(args.summary, "a", encoding="utf-8") as f:
            f.write(markdown + "\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
