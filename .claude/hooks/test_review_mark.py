#!/usr/bin/env python3
import json
import os
import shutil
import subprocess
import sys
import tempfile
import time
import unittest

HOOK = os.path.join(os.path.dirname(os.path.realpath(__file__)), "review-mark.py")
NOT_A_REVIEW = "transcript does not start with an xhigh /code-review prompt"


class ReviewMarkTest(unittest.TestCase):
    def setUp(self):
        self.tmp = os.path.realpath(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.tmp)
        self.repo = os.path.join(self.tmp, "repo")
        hooks = os.path.join(self.repo, ".claude", "hooks")
        os.makedirs(hooks)
        self.script = shutil.copy(HOOK, hooks)
        git = ["git", "-C", self.repo, "-c", "user.name=t", "-c", "user.email=t@t"]
        subprocess.run(["git", "init", "-q", "-b", "main", self.repo], check=True)
        subprocess.run(git + ["add", "."], check=True)
        subprocess.run(git + ["commit", "-q", "-m", "first"], check=True)
        subprocess.run(git + ["update-ref", "refs/remotes/origin/main", "HEAD"], check=True)
        self.head = subprocess.run(git + ["rev-parse", "HEAD"], capture_output=True, text=True,
                                   check=True).stdout.strip()
        self.marker = os.path.join(self.repo, ".git", "m4-code-review-ok")
        self.background = {"type": "attachment", "attachment": {"type": "queued_command", "prompt": "xhigh effort"}}
        self.prompt = {"type": "user", "message": {"content": f"`xhigh effort` review of {self.repo}"}}
        self.turn = {"type": "assistant", "attributionSkill": "code-review"}

    def run_mark(self, *entries):
        transcript = os.path.join(self.tmp, "agent-a1.jsonl")
        with open(transcript, "w", encoding="utf-8") as f:
            f.writelines(json.dumps(e, separators=(",", ":"), ensure_ascii=False) + "\n" for e in entries)
        later = time.time() + 60
        os.utime(transcript, (later, later))
        return subprocess.run([sys.executable, self.script, transcript], capture_output=True, text=True)

    def assert_marked(self, result):
        self.assertEqual(result.returncode, 0, result.stderr)
        with open(self.marker) as f:
            self.assertEqual(f.read().split()[0], self.head)

    def assert_refused(self, result, reason):
        self.assertEqual(result.returncode, 1)
        self.assertIn(reason, result.stderr)
        self.assertFalse(os.path.exists(self.marker))

    def test_a_review_whose_prompt_is_the_first_line_is_marked(self):
        self.assert_marked(self.run_mark(self.prompt, self.turn))

    def test_a_review_whose_prompt_follows_background_entries_is_marked(self):
        self.assert_marked(self.run_mark(self.background, self.background, self.prompt, self.turn))

    def test_a_prompt_holding_unicode_line_breaks_is_marked(self):
        self.prompt["message"]["content"] += " one\u2028two\u2029three\u0085four"
        self.assert_marked(self.run_mark(self.background, self.prompt, self.turn))

    def test_a_transcript_whose_first_user_entry_is_another_prompt_is_refused(self):
        other = {"type": "user", "message": {"content": "You are p9-step2"}}
        self.assert_refused(self.run_mark(self.background, other, self.prompt, self.turn), NOT_A_REVIEW)

    def test_a_transcript_with_only_background_entries_is_refused(self):
        self.assert_refused(self.run_mark(self.background, self.turn), NOT_A_REVIEW)

    def test_a_prompt_without_review_turns_is_refused(self):
        self.assert_refused(self.run_mark(self.background, self.prompt), "no code-review turns")

    def test_a_review_of_another_repo_is_refused(self):
        self.prompt["message"]["content"] = "`xhigh effort` review of /another/repo"
        self.assert_refused(self.run_mark(self.background, self.prompt, self.turn), "never mentions")


if __name__ == "__main__":
    unittest.main()
