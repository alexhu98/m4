#!/usr/bin/env python3
import json
import os
import re
import shlex
import subprocess
import sys

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.realpath(__file__))))
MARKER = os.path.join(REPO, ".git", "m4-code-review-ok")
MARK_SCRIPT = os.path.join(REPO, ".claude", "hooks", "review-mark.py")
QUOTED_OR_WORD = r"(?:\"[^\"]*\"|'[^']*'|[^\s;&|()\"'])+"
GIT_OPTION_WITH_VALUE = r"(?:-[Cc]|--(?:git-dir|work-tree|namespace|config-env|super-prefix))\s"
GIT_PREFIX = (
    r"\bgit(?:\s+(?=" + GIT_OPTION_WITH_VALUE + r")\S+\s+" + QUOTED_OR_WORD
    + r"|\s+(?!" + GIT_OPTION_WITH_VALUE + r")--?[\w-]+(?:=" + QUOTED_OR_WORD + r")?)*\s+"
)
GIT_PUSH = re.compile(GIT_PREFIX + r"push(?![\w-])")
MOVES_HEAD = re.compile(
    GIT_PREFIX + r"(?:commit|cherry-pick|merge|rebase|revert|am|pull|reset|checkout|switch|update-ref)(?![\w-])"
    + r"|review-mark\.py"
)
PUSH_OPTIONS_WITH_VALUE = {"-o", "--push-option", "--repo", "--receive-pack", "--exec", "--recurse-submodules"}
PUSHES_MORE_THAN_HEAD = ("--all", "--branches", "--mirror", "--tags", "--delete", "--prune")
SEPARATORS = "();<>|&\n"
FD_BEFORE_REDIRECT = re.compile(r"(?<!\S)\d+(?=[<>])")
DIRS = re.compile(r"(?:\bcd|(?<!\S)-C)\s+(" + QUOTED_OR_WORD + ")")


def deny(reason):
    print(json.dumps({
        "hookSpecificOutput": {
            "hookEventName": "PreToolUse",
            "permissionDecision": "deny",
            "permissionDecisionReason": reason,
        }
    }))
    sys.exit(0)


def inside_repo(path):
    path = os.path.realpath(path)
    return path == REPO or path.startswith(REPO + os.sep)


def targets_repo(command, cwd):
    if re.search(re.escape(REPO) + r"(?![\w-])", command) or re.search(r"alexhu98/m4(?![\w-])", command.lower()):
        return True
    base = cwd or "/"
    dirs = [os.path.join(base, os.path.expanduser(d.strip("\"'"))) for d in DIRS.findall(command)]
    return inside_repo(base) or any(inside_repo(d) for d in dirs)


def lex_push_args(text):
    text = FD_BEFORE_REDIRECT.sub("", text.replace("\\\n", " "))
    lexer = shlex.shlex(text, posix=True, punctuation_chars=SEPARATORS)
    lexer.whitespace = " \t\r"
    lexer.whitespace_split = True
    lexer.commenters = ""
    args = []
    for token in lexer:
        if token.startswith("#") or (token and set(token) <= set(SEPARATORS)):
            break
        args.append(token)
    return args


def push_args(rest):
    try:
        return lex_push_args(rest)
    except ValueError:
        if "$'" in rest:
            raise
        return lex_push_args(re.split(r"[\"']", rest, maxsplit=1)[0])


def sources_beyond_head(command):
    branch = subprocess.run(["git", "-C", REPO, "symbolic-ref", "--short", "-q", "HEAD"],
                            capture_output=True, text=True).stdout.strip()
    allowed = {"HEAD", "@"} | ({branch, "refs/heads/" + branch} if branch else set())
    refused = []
    for match in GIT_PUSH.finditer(command):
        args = push_args(command[match.end():])
        positional = []
        skip = False
        for arg in args:
            if skip:
                skip = False
            elif arg in PUSH_OPTIONS_WITH_VALUE:
                skip = True
            elif arg.startswith("--"):
                name = arg.split("=", 1)[0]
                if len(name) > 2 and any(option.startswith(name) for option in PUSHES_MORE_THAN_HEAD):
                    refused.append(arg)
            elif arg.startswith("-"):
                flags, value_flag, value = arg[1:].partition("o")
                if "d" in flags:
                    refused.append(arg)
                skip = bool(value_flag) and not value
            else:
                positional.append(arg)
        for refspec in positional[1:]:
            if refspec.lstrip("+").split(":", 1)[0] not in allowed:
                refused.append(refspec)
    return refused


def main():
    raw = sys.stdin.read()
    try:
        data = json.loads(raw)
        command = str((data.get("tool_input") or {}).get("command") or "")
        pushes = bool(GIT_PUSH.search(command)) and targets_repo(command, data.get("cwd"))
    except Exception as e:
        if "push" not in raw:
            return
        deny(f"Review gate could not read the command ({e}); push blocked.")
    if not pushes:
        return
    if MOVES_HEAD.search(command):
        deny(
            "Push blocked: run git push in its own command. This command also commits, amends,"
            " cherry-picks, merges, rebases, reverts, applies patches (git am), pulls, resets, checks out,"
            " switches or updates a ref, or names review-mark.py, and the review gate checks HEAD before"
            " any of it runs, so it would judge the wrong commit. The match is on the command's text, so"
            " a commit message that quotes a push command counts too."
        )
    try:
        refused = sources_beyond_head(command)
    except Exception as e:
        deny(f"Review gate could not read the push's refspecs ({e}); push blocked.")
    if refused:
        deny(
            f"Push blocked: {' '.join(refused)} would send more than HEAD, and the review gate checks"
            " only HEAD. Push HEAD or the branch you're on (git push, git push origin HEAD:main);"
            " to push another commit, check it out, review it, and push from there."
        )
    try:
        head = subprocess.run(["git", "-C", REPO, "rev-parse", "HEAD"],
                              capture_output=True, text=True, check=True).stdout.strip()
        marked = open(MARKER).read().split()[0] if os.path.exists(MARKER) else ""
    except Exception as e:
        deny(f"Review gate could not check the review marker ({e}); push blocked.")
    if marked != head:
        deny(
            f"Push blocked: no /code-review xhigh --fix recorded for HEAD {head[:7]}"
            f" (marker has {marked[:7] or 'nothing'}). Run /code-review xhigh --fix on the"
            f" unpushed changes, commit its fixes, then run"
            f" `python3 {MARK_SCRIPT} <review transcript .jsonl>` and push again."
        )


main()
