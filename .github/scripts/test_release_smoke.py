import io
import os
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path
from unittest import mock

import release_smoke
from release_smoke import PACKAGE, SmokeFailure, m4_crash, main, problem

STARTED = f"Starting: Intent {{ cmp={PACKAGE}/.MainActivity }}\nStatus: ok\nActivity: {PACKAGE}/.MainActivity\nComplete\n"


def crash_log(process, pid="4242"):
    head = f"12-22 12:00:00.000  {pid}  {pid} E AndroidRuntime: "
    return (
        "--------- beginning of crash\n"
        f"{head}FATAL EXCEPTION: main\n"
        f"{head}Process: {process}, PID: {pid}\n"
        f"{head}java.lang.IllegalStateException: boom\n"
    )


class ProblemTest(unittest.TestCase):
    def test_a_running_app_passes(self):
        self.assertIsNone(problem(STARTED, "10", "10", ""))

    def test_a_slow_start_passes(self):
        self.assertIsNone(problem(STARTED.replace("Status: ok", "Status: timeout"), "10", "10", ""))

    def test_an_m4_crash_fails_with_its_stack(self):
        found = problem(STARTED, "10", "10", crash_log(PACKAGE))
        self.assertEqual("M4 crashed: java.lang.IllegalStateException: boom", found.split("\n")[0])
        self.assertIn("FATAL EXCEPTION: main", found)

    def test_other_apps_crashes_are_ignored(self):
        for process in ("com.android.systemui", f"{PACKAGE}.remote", f"{PACKAGE}remote"):
            self.assertIsNone(problem(STARTED, "10", "10", crash_log(process)), process)

    def test_only_m4s_stack_is_reported(self):
        log = crash_log("com.android.systemui", "77").replace("boom", "other") + crash_log(PACKAGE)
        self.assertNotIn("other", m4_crash(log))

    def test_a_shell_tools_runtime_lines_are_ignored(self):
        log = "12-22 12:00:00.000  99  99 D AndroidRuntime: Calling main entry com.android.commands.am.Am\n"
        self.assertIsNone(problem(STARTED, "10", "10", log))

    def test_a_missing_process_fails(self):
        self.assertIn("right after the launch", problem(STARTED, "", "", ""))
        self.assertIn("5 s after the launch", problem(STARTED, "10", "", ""))

    def test_a_restarted_process_fails(self):
        self.assertIn("restarted", problem(STARTED, "10", "11", ""))

    def test_a_start_error_fails(self):
        self.assertIn("did not start", problem("Error type 3\nError: Activity class does not exist.", "10", "10", ""))


class MainTest(unittest.TestCase):
    def run_main(self, **launch):
        with tempfile.TemporaryDirectory() as folder:
            summary = Path(folder) / "summary.md"
            out = io.StringIO()
            with mock.patch.dict(os.environ, {"GITHUB_STEP_SUMMARY": str(summary)}), \
                    mock.patch.object(release_smoke, "launch", **launch), redirect_stdout(out):
                code = main(["app.apk"])
            return code, out.getvalue(), summary.read_text()

    def test_success(self):
        code, out, summary = self.run_main(return_value=None)
        self.assertEqual(0, code)
        self.assertNotIn("::error", out)
        self.assertIn("still running", summary)

    def test_a_crash_exits_1_and_is_annotated(self):
        code, out, summary = self.run_main(return_value="M4 crashed: boom\nstack")
        self.assertEqual(1, code)
        self.assertIn("::error title=Release build launch::M4 crashed: boom\n", out)
        self.assertIn("stack", summary)

    def test_an_adb_failure_exits_1(self):
        code, out, _ = self.run_main(side_effect=SmokeFailure("adb install exited 1: no space"))
        self.assertEqual(1, code)
        self.assertIn("no space", out)


if __name__ == "__main__":
    unittest.main()
