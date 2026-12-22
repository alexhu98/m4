import io
import os
import subprocess
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path
from unittest import mock

import release_smoke
from release_smoke import PACKAGE, SmokeFailure, m4_crash, main, problem

STARTED = f"Starting: Intent {{ cmp={PACKAGE}/.MainActivity }}\nStatus: ok\nActivity: {PACKAGE}/.MainActivity\nComplete\n"
EMULATOR = {"ANDROID_SERIAL": "emulator-5554"}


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
        self.assertIsNone(problem("10", "10", ""))

    def test_an_m4_crash_fails_with_its_stack(self):
        found = problem("10", "10", crash_log(PACKAGE))
        self.assertEqual("M4 crashed: java.lang.IllegalStateException: boom", found.split("\n")[0])
        self.assertIn("FATAL EXCEPTION: main", found)

    def test_other_apps_crashes_are_ignored(self):
        for process in ("com.android.systemui", f"{PACKAGE}.remote", f"{PACKAGE}remote"):
            self.assertIsNone(problem("10", "10", crash_log(process)), process)

    def test_only_m4s_stack_is_reported(self):
        log = crash_log("com.android.systemui", "77").replace("boom", "other") + crash_log(PACKAGE)
        self.assertNotIn("other", m4_crash(log))

    def test_a_shell_tools_runtime_lines_are_ignored(self):
        log = "12-22 12:00:00.000  99  99 D AndroidRuntime: Calling main entry com.android.commands.am.Am\n"
        self.assertIsNone(problem("10", "10", log))

    def test_a_missing_process_fails(self):
        self.assertIn("right after the launch", problem("", "", ""))
        self.assertIn("5 s after the launch", problem("10", "", ""))

    def test_a_restarted_process_fails(self):
        self.assertIn("restarted", problem("10", "11", ""))

    def test_a_missing_process_shows_what_the_log_says_of_m4(self):
        killed = f"12-22 12:00:00.000   764   800 I ActivityManager: Killing 10:{PACKAGE}/u0a239 (adj 0): bg anr"
        other = "12-22 12:00:00.000   764   800 I ActivityManager: Killing 11:com.android.systemui/u0a1 (adj 0): bg anr"
        remote = f"12-22 12:00:00.000   764   800 I ActivityManager: Killing 12:{PACKAGE}.remote/u0a240 (adj 0): bg anr"
        noise = f"12-22 12:00:00.000   764   800 V WindowManager: Transition requested: {PACKAGE}"
        found = problem("10", "", f"{other}\n{remote}\n{noise}\n{killed}\n")
        self.assertEqual("M4's process was gone 5 s after the launch", found.split("\n")[0])
        self.assertIn(killed, found)
        self.assertNotIn("systemui", found)
        self.assertNotIn(f"{PACKAGE}.remote", found)
        self.assertNotIn("WindowManager", found)


class LaunchTest(unittest.TestCase):
    def launch(self, environ, *answers):
        done = [subprocess.CompletedProcess([], code, output) for code, output in answers]
        with mock.patch.dict(os.environ, environ, clear=True), mock.patch.object(release_smoke.time, "sleep"), \
                mock.patch.object(release_smoke.subprocess, "run", side_effect=done) as run, redirect_stdout(io.StringIO()):
            try:
                return release_smoke.launch("app.apk"), run
            except SmokeFailure as error:
                return str(error), run

    def test_only_an_emulator_is_touched(self):
        for environ in ({}, {"ANDROID_SERIAL": ""}, {"ANDROID_SERIAL": "R5CX123ABC"}):
            failure, run = self.launch(environ)
            self.assertIn("no emulator", failure, environ)
            run.assert_not_called()

    def test_a_slow_start_passes(self):
        slow = STARTED.replace("Status: ok", "Status: timeout")
        failure, _ = self.launch(EMULATOR, (0, ""), (0, ""), (0, ""), (0, slow), (0, "10\n"), (0, "10\n"), (0, ""))
        self.assertIsNone(failure)

    def test_a_refused_install_is_headed_by_its_reason(self):
        refused = "Performing Streamed Install\nadb: failed to install app.apk: Failure [INSTALL_FAILED_X]\n"
        failure, _ = self.launch(EMULATOR, (1, refused))
        self.assertIn("INSTALL_FAILED_X", failure.split("\n")[0])

    def test_a_start_error_is_headed_by_its_reason(self):
        for output, reason in (
            ("Starting: Intent { }\nError type 3\nError: Activity class does not exist.\n", "does not exist"),
            ("\nException occurred while executing 'start':\njava.lang.SecurityException: no\n\tat a.b(C.java:1)\n",
             "SecurityException"),
        ):
            failure, _ = self.launch(EMULATOR, (0, ""), (0, ""), (0, ""), (1, output))
            self.assertIn(reason, failure.split("\n")[0])

    def test_an_adb_error_is_not_a_pid(self):
        failure, _ = self.launch(EMULATOR, (0, ""), (0, ""), (0, ""), (0, STARTED), (1, "adb: device offline\n"))
        self.assertIn("device offline", failure)

    def test_a_missing_adb_is_a_failure(self):
        with mock.patch.dict(os.environ, EMULATOR), \
                mock.patch.object(release_smoke.subprocess, "run", side_effect=FileNotFoundError("adb")):
            with self.assertRaises(SmokeFailure):
                release_smoke.launch("app.apk")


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
