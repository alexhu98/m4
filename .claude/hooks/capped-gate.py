#!/usr/bin/env python3
import json
import os
import re
import sys

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.realpath(__file__))))
CAPPED = os.path.join(REPO, "scripts", "capped")
ASSIGNMENT = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*=")
DURATION = re.compile(r"[\d.]+[smhd]?")
WRAPPERS = {
    "nohup": set(),
    "setsid": set(),
    "exec": {"-a"},
    "env": {"-u", "-C", "--unset", "--chdir"},
    "time": {"-f", "-o"},
    "command": set(),
    "nice": {"-n", "--adjustment"},
    "ionice": {"-c", "-n", "-p", "-P", "-u", "--class", "--classdata"},
    "stdbuf": {"-i", "-o", "-e"},
    "xvfb-run": {"-n", "-s", "-f", "-e", "-p", "--server-num", "--server-args"},
    "timeout": {"-s", "-k", "--signal", "--kill-after"},
    "sudo": {"-u", "-g", "-h", "-p", "-C", "-D", "-R", "-T", "-U"},
    "xargs": {"-a", "-d", "-E", "-e", "-I", "-i", "-L", "-l", "-n", "-P", "-s"},
}
KEYWORDS = {"{", "}", "!", "if", "then", "elif", "else", "do", "while", "until"}
SHELLS = {"sh", "bash", "dash", "zsh", "ksh"}
HEAVY = {"gradlew", "gradle", "emulator"}
NO_DAEMON = {"--stop", "--status", "--version", "-v", "--help", "-h"}
QUIET = {"-q", "--quiet"}


class Segment:
    def __init__(self):
        self.words = []
        self.heredocs = []


def parse(command):
    segments = [Segment()]
    substitutions = []
    pending_heredocs = []
    word = None
    skip_target = False
    i = 0
    n = len(command)

    def end_word():
        nonlocal word, skip_target
        if word is not None:
            if skip_target:
                skip_target = False
            else:
                segments[-1].words.append(word)
            word = None

    def end_segment():
        nonlocal skip_target
        end_word()
        skip_target = False
        segments.append(Segment())

    while i < n:
        c = command[i]
        if c == "\\" and i + 1 < n:
            if command[i + 1] != "\n":
                word = (word or "") + command[i + 1]
            i += 2
        elif c == "'":
            close = command.find("'", i + 1)
            close = n if close < 0 else close
            word = (word or "") + command[i + 1:close]
            i = close + 1
        elif c == '"':
            j = i + 1
            text = ""
            while j < n and command[j] != '"':
                if command[j] == "\\" and j + 1 < n:
                    text += command[j + 1] if command[j + 1] in '"\\$`' else command[j:j + 2]
                    j += 2
                else:
                    text += command[j]
                    j += 1
            substitutions += [a or b for a, b in re.findall(r"\$\(([^()]*)\)|`([^`]*)`", text)]
            word = (word or "") + text
            i = j + 1
        elif c == "#" and word is None:
            while i < n and command[i] != "\n":
                i += 1
        elif c in " \t\r":
            end_word()
            i += 1
        elif c == "\n":
            end_segment()
            i += 1
            for delimiter, strip_tabs, owner in pending_heredocs:
                body = []
                while i < n:
                    eol = command.find("\n", i)
                    eol = n if eol < 0 else eol
                    line = command[i:eol]
                    i = eol + 1
                    if (line.lstrip("\t") if strip_tabs else line) == delimiter:
                        break
                    body.append(line)
                owner.heredocs.append("\n".join(body))
            pending_heredocs = []
        elif command.startswith("<<<", i):
            end_word()
            skip_target = True
            i += 3
        elif command.startswith("<<", i):
            end_word()
            i += 2
            strip_tabs = i < n and command[i] == "-"
            i += 1 if strip_tabs else 0
            while i < n and command[i] in " \t":
                i += 1
            m = re.match(r"""'([^']*)'|"([^"]*)"|\\?([^\s;&|<>()]+)""", command[i:])
            if m:
                pending_heredocs.append((next(g for g in m.groups() if g is not None), strip_tabs,
                                         segments[-1]))
                i += m.end()
        elif c in "<>" or command.startswith("&>", i):
            if word is not None and word.isdigit():
                word = None
            end_word()
            i += 1
            while i < n and command[i] in "<>&|":
                i += 1
            skip_target = True
        elif command.startswith("$(", i):
            end_segment()
            i += 2
        elif c in ";|&()`":
            end_segment()
            i += 1
        else:
            word = (word or "") + c
            i += 1
    end_word()
    for delimiter, strip_tabs, owner in pending_heredocs:
        owner.heredocs.append("")
    return [s for s in segments if s.words or s.heredocs], substitutions


def starts_no_daemon(args):
    return any(a in NO_DAEMON for a in args) and all(a in NO_DAEMON or a in QUIET for a in args)


def uncapped_in(command, capped=False):
    segments, substitutions = parse(command)
    for text in substitutions:
        found = uncapped_in(text)
        if found:
            return found
    for segment in segments:
        found = uncapped_segment(segment, capped)
        if found:
            return found
    return None


def uncapped_segment(segment, capped):
    words = segment.words
    i = 0
    while i < len(words):
        word = words[i]
        name = os.path.basename(word)
        if ASSIGNMENT.match(word) or word in KEYWORDS:
            i += 1
        elif name == "capped":
            capped = True
            i += 1
        elif name in WRAPPERS:
            takes_value = WRAPPERS[name]
            i += 1
            while i < len(words) and words[i].startswith("-") and words[i] != "--":
                i += 2 if words[i] in takes_value else 1
            if i < len(words) and words[i] == "--":
                i += 1
            if name == "timeout" and i < len(words) and DURATION.fullmatch(words[i]):
                i += 1
            while name == "env" and i < len(words) and ASSIGNMENT.match(words[i]):
                i += 1
        else:
            break
    if i >= len(words):
        return None
    name = os.path.basename(words[i])
    args = words[i + 1:]
    if name in SHELLS:
        return uncapped_shell(args, segment.heredocs, capped)
    if name == "java" and any("GradleWrapperMain" in a or "gradle-launcher" in a for a in args):
        return None if capped else "java GradleWrapperMain"
    if name not in HEAVY:
        return None
    if name != "emulator" and starts_no_daemon(args):
        return None
    return None if capped else words[i]


def uncapped_shell(args, heredocs, capped):
    i = 0
    while i < len(args) and args[i][:1] in "-+" and args[i] != "--":
        option = args[i]
        if option in ("-o", "+o", "-O", "+O"):
            i += 2
            continue
        i += 1
        if option.startswith("-") and not option.startswith("--") and "c" in option[1:]:
            return uncapped_in(args[i], capped) if i < len(args) else None
    if i < len(args) and args[i] == "--":
        i += 1
    if i < len(args):
        script = os.path.basename(args[i])
        if script in HEAVY and not capped:
            rest = args[i + 1:]
            if script == "emulator" or not starts_no_daemon(rest):
                return args[i]
        return None
    for body in heredocs:
        found = uncapped_in(body, capped)
        if found:
            return found
    return None


def main():
    payload = json.load(sys.stdin)
    if payload.get("tool_name") != "Bash":
        return
    command = (payload.get("tool_input") or {}).get("command") or ""
    found = uncapped_in(command)
    if found:
        print(json.dumps({
            "hookSpecificOutput": {
                "hookEventName": "PreToolUse",
                "permissionDecision": "deny",
                "permissionDecisionReason": (
                    f"Blocked: `{found}` would run outside the memory cap. Start every Gradle build and"
                    f" emulator through scripts/capped ({CAPPED}), for example"
                    f" `ANDROID_SERIAL=emulator-5554 scripts/capped ./gradlew …`: an uncapped Gradle daemon"
                    f" or emulator runs in the terminal's memory group, where a memory spike gets the"
                    f" terminal and its Claude sessions killed."
                ),
            }
        }))


main()
