#!/usr/bin/env python3
import json
import os
import shutil
import subprocess
import sys
import tempfile
import unittest

HOOK = os.path.join(os.path.dirname(os.path.realpath(__file__)), "review-gate.py")
COMBINED = "Push blocked: run git push in its own command"
UNREVIEWED = "Push blocked: no /code-review xhigh --fix recorded"
BEYOND_HEAD = "would send more than HEAD"


class ReviewGateTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.tmp)
        self.repo = os.path.join(self.tmp, "repo")
        os.makedirs(os.path.join(self.repo, ".claude", "hooks"))
        shutil.copy(HOOK, os.path.join(self.repo, ".claude", "hooks", "review-gate.py"))
        git = ["git", "-C", self.repo, "-c", "user.name=t", "-c", "user.email=t@t"]
        subprocess.run(["git", "init", "-q", "-b", "main", self.repo], check=True)
        subprocess.run(git + ["commit", "-q", "--allow-empty", "-m", "first"], check=True)
        self.head = subprocess.run(git + ["rev-parse", "HEAD"], capture_output=True, text=True,
                                   check=True).stdout.strip()
        self.marker = os.path.join(self.repo, ".git", "m4-code-review-ok")

    def mark(self, sha):
        with open(self.marker, "w") as f:
            f.write(f"{sha}\t2026-12-05T00:00:00\t/x.jsonl\n")

    def run_hook(self, command, cwd=None):
        payload = json.dumps({"tool_name": "Bash", "tool_input": {"command": command},
                              "cwd": cwd or self.repo})
        out = subprocess.run([sys.executable, os.path.join(self.repo, ".claude", "hooks", "review-gate.py")],
                             input=payload, capture_output=True, text=True, check=True).stdout
        if not out.strip():
            return None
        return json.loads(out)["hookSpecificOutput"]["permissionDecisionReason"]

    def test_plain_push_with_the_mark_on_head_is_allowed(self):
        self.mark(self.head)
        self.assertIsNone(self.run_hook("git push"))
        self.assertIsNone(self.run_hook("git push origin main"))
        self.assertIsNone(self.run_hook('git -c user.name="A B" push'))

    def test_plain_push_without_the_mark_on_head_is_refused_as_before(self):
        self.assertIn(UNREVIEWED, self.run_hook("git push") or "")
        self.assertIn(UNREVIEWED, self.run_hook('git -c user.name="A B" push') or "")
        self.mark("0" * 40)
        self.assertIn(UNREVIEWED, self.run_hook("git push") or "")

    def test_each_combined_form_is_refused_even_with_the_mark_on_head(self):
        self.mark(self.head)
        for command in [
            "git commit -m x -- a.txt && git push",
            "git add a && git commit --amend --no-edit && git push",
            "git commit --amend -m y; git push origin main",
            "git cherry-pick abc123 && git push",
            "git merge feature && git push",
            "git rebase origin/main && git push",
            "git revert HEAD --no-edit && git push",
            "git pull --rebase && git push",
            "git am < x.patch && git push",
            "git reset --hard HEAD~1 && git push --force",
            "python3 .claude/hooks/review-mark.py /x/agent-a1.jsonl && git push",
            "python3 /some/where/.claude/hooks/review-mark.py t.jsonl; git push",
            "git push && git commit -m later",
            "git -C . commit -m x && git -C . push",
            "cd /tmp && git -C " + self.repo + " commit -m x && git -C " + self.repo + " push",
            "git checkout other && git push",
            "git switch other && git push",
            "git update-ref HEAD abc123 && git push",
            'git -c user.name="A B" commit -m x && git push',
            'git --work-tree="/a b" commit -m x && git push',
        ]:
            with self.subTest(command=command):
                self.assertIn(COMBINED, self.run_hook(command) or "")

    def test_commit_merge_base_and_mark_without_a_push_are_allowed(self):
        for command in [
            "git commit -m x -- a.txt",
            "git commit --amend --no-edit",
            "python3 .claude/hooks/review-mark.py /x/agent-a1.jsonl",
            "git merge-base HEAD origin/main",
            "git status && git log --oneline -3",
        ]:
            with self.subTest(command=command):
                self.assertIsNone(self.run_hook(command))

    def test_a_push_with_only_merge_base_or_other_reads_is_judged_by_the_mark(self):
        self.mark(self.head)
        self.assertIsNone(self.run_hook("git merge-base HEAD origin/main && git push"))
        self.assertIsNone(self.run_hook("git status && git push"))
        self.assertIsNone(self.run_hook("git log --grep=commit && git push"))

    def test_a_push_of_head_or_the_current_branch_is_judged_by_the_mark(self):
        self.mark(self.head)
        for command in [
            "git push origin HEAD:main",
            "git push origin +HEAD:main",
            "git push -u origin main",
            "git push origin refs/heads/main:refs/heads/main",
            "git push origin @",
            "git push --force-with-lease=main:abc origin main",
            "git push -o ci.skip origin main",
            "git push origin main 2>&1 | tail -3",
            "git push origin HEAD:main && git log -1",
            "git push origin main\ngit log -1",
            "git push \\\n  origin HEAD:main",
            "git push origin HEAD:main # don't",
            "git push -odebug origin main",
            "git push -fo ci.skip origin main",
            "git push --no-tags origin main",
            "git push origin --recurse-submodules on-demand main",
            "git push origin main && cat <<'EOF'\ndon't\nEOF",
        ]:
            with self.subTest(command=command):
                self.assertIsNone(self.run_hook(command))
        self.mark("0" * 40)
        self.assertIn(UNREVIEWED, self.run_hook("git push origin HEAD:main") or "")

    def test_a_push_of_another_ref_or_commit_is_refused_even_with_the_mark_on_head(self):
        self.mark(self.head)
        for command in [
            "git push origin abc1234:main",
            "git push origin +abc1234:main",
            "git push origin other",
            "git push origin main other",
            "git push origin HEAD~1:main",
            "git push origin v1.0",
            'git push origin "$REF:main"',
            "git push origin :main",
            "git push --all origin",
            "git push --tags",
            "git push --mirror origin",
            "git push --delete origin other",
            "git push origin HEAD:main && git push origin abc1234:main",
            'git -c user.name="A B" push origin abc1234:main',
            "git push --tag",
            "git push origin --tag",
            "git push --al origin",
            "git push --branch origin",
            "git push --mirr origin",
            "git push --pru origin main",
            "git push --del origin main",
            "git push -d origin main",
            "git push -fd origin main",
            "git push -ud origin main",
            "git push origin HEAD:main#x abc1234:main",
            "git push \\\n  origin abc1234:main",
            "git push origin HEAD:main\ngit push origin abc1234:main",
            'bash -c "git push origin abc1234:main"',
        ]:
            with self.subTest(command=command):
                self.assertIn(BEYOND_HEAD, self.run_hook(command) or "")

    def test_a_push_quoted_in_another_command_is_judged_by_the_mark(self):
        self.mark(self.head)
        for command in [
            'grep -rn "git push origin" .claude',
            'gh pr create --body "pushed with git push origin HEAD:main"',
        ]:
            with self.subTest(command=command):
                self.assertIsNone(self.run_hook(command))
        self.assertIn("could not read the push's refspecs",
                      self.run_hook("git push origin 'HEAD:main' abc1234:main $'x\\'y'") or "")
        self.mark("0" * 40)
        self.assertIn(UNREVIEWED, self.run_hook('grep -rn "git push origin" .claude') or "")

    def test_a_combined_command_for_another_repo_is_left_alone(self):
        self.assertIsNone(self.run_hook("cd /tmp/other && git commit -m x && git push", cwd="/tmp"))


if __name__ == "__main__":
    unittest.main()
