import signal
import subprocess
import unittest
from unittest import mock

from flake_hunt import (Emulator, HarnessError, LogWatch, check_first_run, kept_lines, outcomes, parse_instrumentation,
                        parse_tests, summarize, wiped_launch)

A = "com.prettygoodcomputing.m4.ListLandscapeTest#theListIsLockedToLandscapeEitherSide"
B = "com.prettygoodcomputing.m4.player.ScreenBrightnessTest#aSwipe"


def status(name, code, stack=None):
    cls, test = name.split("#")
    lines = [f"INSTRUMENTATION_STATUS: class={cls}", "INSTRUMENTATION_STATUS: current=1",
             "INSTRUMENTATION_STATUS: id=AndroidJUnitRunner", "INSTRUMENTATION_STATUS: numtests=2"]
    if stack:
        lines += [f"INSTRUMENTATION_STATUS: stack={stack[0]}", *stack[1:]]
    lines += ["INSTRUMENTATION_STATUS: stream=", f"INSTRUMENTATION_STATUS: test={test}",
              f"INSTRUMENTATION_STATUS_CODE: {code}"]
    return "\r\n".join(lines) + "\r\n"


FINISHED = "INSTRUMENTATION_RESULT: stream=\r\n\r\nTime: 9.1\r\n\r\nOK (2 tests)\r\n\r\n\r\nINSTRUMENTATION_CODE: -1\r\n"


class ParseTest(unittest.TestCase):
    def test_passes_need_a_start_and_an_ok_in_a_finished_run(self):
        output = status(A, 1) + status(A, 0) + status(B, 1) + status(B, 0) + FINISHED
        parsed = parse_instrumentation(output)
        self.assertTrue(parsed["complete"])
        self.assertEqual([t["name"] for t in parsed["tests"]], [A, B])
        self.assertEqual(outcomes(parsed, [A, B]), {A: ("pass", ""), B: ("pass", "")})

    def test_a_failure_keeps_its_stack_across_lines(self):
        stack = ["java.lang.AssertionError: timed out waiting for M4 to close", "\tat Foo.bar(Foo.kt:1)"]
        output = status(A, 1) + status(A, -2, stack) + FINISHED
        parsed = parse_instrumentation(output)
        self.assertEqual(outcomes(parsed, [A])[A], ("failure", "java.lang.AssertionError: timed out waiting for M4 to close"))
        self.assertIn("Foo.kt:1", parsed["tests"][0]["stack"])

    def test_a_crash_fails_the_running_test_and_the_ones_never_started(self):
        output = (status(A, 1) + "INSTRUMENTATION_RESULT: shortMsg=Process crashed.\r\n"
                  "INSTRUMENTATION_RESULT: longMsg=boom\r\nINSTRUMENTATION_CODE: 0\r\n")
        parsed = parse_instrumentation(output)
        self.assertFalse(parsed["complete"])
        result = outcomes(parsed, [A, B])
        self.assertEqual(result[A][0], "crashed")
        self.assertIn("Process crashed", result[A][1])
        self.assertEqual(result[B][0], "not-run")

    def test_a_cut_off_run_is_not_a_pass_even_after_an_ok(self):
        parsed = parse_instrumentation(status(A, 1) + status(A, 0) + status(B, 1))
        result = outcomes(parsed, [A, B])
        self.assertEqual(result[A][0], "incomplete-run")
        self.assertEqual(result[B][0], "crashed")
        self.assertEqual(outcomes(parsed, [A, B], timed_out=True)[B][0], "timeout")

    def test_an_unknown_class_is_not_run_and_names_the_runners_error(self):
        unknown = "com.prettygoodcomputing.m4.NoSuchTest#nothing"
        error = "com.prettygoodcomputing.m4.NoSuchTest#initializationError"
        output = status(error, 1) + status(error, -2, ["java.lang.RuntimeException: Failed loading"]) + FINISHED
        kind, detail = outcomes(parse_instrumentation(output), [unknown])[unknown]
        self.assertEqual(kind, "not-run")
        self.assertIn("Failed loading", detail)

    def test_an_assumption_failure_or_ignored_test_is_not_a_pass(self):
        output = status(A, 1) + status(A, -4) + status(B, -3) + FINISHED
        result = outcomes(parse_instrumentation(output), [A, B])
        self.assertEqual(result[A][0], "assumption-failure")
        self.assertEqual(result[B][0], "not-run")

    def test_instrumentation_failed_marks_the_run_incomplete(self):
        parsed = parse_instrumentation("INSTRUMENTATION_FAILED: com.x.test/androidx.test.runner.AndroidJUnitRunner\r\n"
                                       "INSTRUMENTATION_CODE: -1\r\n")
        self.assertFalse(parsed["complete"])

    def test_a_cut_off_code_line_marks_the_run_incomplete(self):
        parsed = parse_instrumentation(status(A, 1) + status(A, 0) + "INSTRUMENTATION_STATUS_CODE: \r\nINSTRUMENTATION_CODE: -")
        self.assertFalse(parsed["complete"])
        self.assertEqual(outcomes(parsed, [A])[A][0], "incomplete-run")


class TestListTest(unittest.TestCase):
    def test_names_are_split_on_commas_and_spaces_and_a_leading_dot_takes_the_package(self):
        self.assertEqual(parse_tests(" .ListLandscapeTest#theListIsLockedToLandscapeEitherSide,\n" + B, "com.prettygoodcomputing.m4"),
                         [A, B])

    def test_bad_or_repeated_names_are_refused(self):
        for text in ["", "Foo", "Foo#bar;rm", f"{A} {A}"]:
            with self.assertRaises(HarnessError):
                parse_tests(text, "com.prettygoodcomputing.m4")


class SummaryTest(unittest.TestCase):
    def shard(self, number, counts, failures=(), done=2, asked=2):
        return {"shard": number, "module": "app", "mode": "separate", "sdk": 36, "tests": [A],
                "iterations_asked": asked, "counts": {A: counts}, "failures": list(failures),
                "iterations": [{"seconds": 8.0}] * done, "order_differs": 0,
                "job_started_at": 100.0, "first_iteration_at": 700.0, "stopped": None}

    def test_shards_add_up_and_a_missing_shard_is_named(self):
        failure = {"shard": 2, "iteration": 1, "test": A, "kind": "failure", "detail": "a|b", "evidence": "iteration-0001"}
        text = summarize([self.shard(1, {"pass": 2}), self.shard(2, {"pass": 1, "failure": 1}, [failure])], 3)
        self.assertIn(f"| `{A}` | 3 | 1 | failure 1 |", text)
        self.assertIn("1 shard(s) left no results.json", text)
        self.assertIn("setup 10.0 min", text)
        self.assertIn("a\\|b", text)
        self.assertNotIn("First runs", text)

    def test_first_runs_are_counted_by_their_boots(self):
        shard = self.shard(1, {"pass": 2})
        shard["iterations"] = [{"seconds": 40.0, "first_run": {"boot_id": boot, "uptime": uptime, "full_screen_hint": "null"}}
                               for boot, uptime in (("a", "71.52"), ("b", "103.10"))]
        self.assertIn("First runs: 2 boots with wiped data in 2 iterations, each iteration started 72 to 103 s after its boot.",
                      summarize([shard], 1))

    def test_an_unread_uptime_keeps_the_summary(self):
        shard = self.shard(1, {"pass": 3})
        shard["iterations"] = [{"seconds": 40.0, "first_run": {"boot_id": boot, "uptime": uptime, "full_screen_hint": "null"}}
                               for boot, uptime in (("a", "71.52"), ("b", ""), ("c", "adb"))]
        self.assertIn("each iteration started 72 to 72 s after its boot, 2 uptimes unread.", summarize([shard], 1))
        shard["iterations"] = shard["iterations"][1:]
        self.assertIn("2 boots with wiped data in 2 iterations, no uptime read.", summarize([shard], 1))


class FirstRunTest(unittest.TestCase):
    RUNNING = ["/sdk/emulator/qemu/linux-x86_64/qemu-system-x86_64-headless", "-port", "5554", "-avd", "test", "-no-window"]
    BOOT, NEXT_BOOT = "8a5f0a3e-3f43-4f0e-9a3b-0a7f0c1f9f11", "1c9d2f54-77aa-4a43-8f6e-5f2b8f2f4e0d"

    def test_the_emulator_starts_again_with_its_own_options_and_wiped_data(self):
        self.assertEqual(wiped_launch(self.RUNNING, "/sdk/emulator/emulator", True),
                         ["/sdk/emulator/emulator", "-wipe-data", "-port", "5554", "-avd", "test", "-no-window"])
        again = ["/sdk/emulator/emulator", *self.RUNNING[1:], "-wipe-data"]
        self.assertEqual(wiped_launch(again, "/sdk/emulator/emulator", True), again)
        self.assertEqual(wiped_launch([*self.RUNNING, "-qemu", "-m", "4096"], "/sdk/emulator/emulator", True)[-4:],
                         ["-no-window", "-qemu", "-m", "4096"])

    def test_a_kept_emulators_data_is_never_wiped(self):
        for kept in (self.RUNNING, [*self.RUNNING, "-read-only"]):
            with self.assertRaises(HarnessError):
                wiped_launch(kept, "/sdk/emulator/emulator", False)
        wiped = ["/sdk/emulator/emulator", *self.RUNNING[1:], "-wipe-data"]
        self.assertEqual(wiped_launch(wiped, "/sdk/emulator/emulator", False), wiped)

    def test_an_emulator_that_ignores_emu_kill_is_killed(self):
        device = mock.Mock(serial="emulator-5554")
        device.adb.side_effect = subprocess.TimeoutExpired("adb", 1)
        emulator = Emulator(device, "com.prettygoodcomputing.m4", None)
        with subprocess.Popen(["sleep", "60"]) as process, mock.patch("flake_hunt.KILL_TIMEOUT", 0.1):
            emulator.stop(process.pid)
            self.assertTrue(emulator.gone(process.pid))
        self.assertEqual(process.returncode, -signal.SIGKILL)

    def test_a_first_run_needs_a_new_boot_and_wiped_data(self):
        for hint in ("null", ""):
            check_first_run(self.BOOT, {"boot_id": self.NEXT_BOOT, "uptime": "40.1", "full_screen_hint": hint}, "")
        for boot, hint, installed in ((self.BOOT, "null", ""), ("", "null", ""), (self.NEXT_BOOT, "confirmed", ""),
                                      (self.NEXT_BOOT, "null", "package:/data/app/base.apk")):
            with self.assertRaises(HarnessError):
                check_first_run(self.BOOT, {"boot_id": boot, "uptime": "40.1", "full_screen_hint": hint}, installed)


class LogWatchTest(unittest.TestCase):
    def test_a_line_split_across_reads_matches_once_whole(self):
        watch = LogWatch("flush exceeded timeout")
        self.assertIsNone(watch.feed("12-11 W CCodec  : [c2] previous call to flush exc"))
        self.assertEqual(watch.feed("eeded timeout\nnext"), "12-11 W CCodec  : [c2] previous call to flush exceeded timeout")
        self.assertIsNone(watch.feed(" line\n"))

    def test_a_line_still_being_written_waits_for_its_end(self):
        watch = LogWatch("timed out waiting for playing")
        self.assertIsNone(watch.feed("E TestRunner: java.lang.AssertionError: timed out waiting for playing"))
        self.assertIsNotNone(watch.feed(" state 2\n"))


class KeptLinesTest(unittest.TestCase):
    def test_only_the_rotation_and_test_lines_are_kept(self):
        timeout = "01-01 19:31:52.094   684   712 I AsyncRotation: Async rotation timeout: unfinished windows {}"
        create = "01-01 19:31:59.042  9976  9976 I wm_on_create_called: [72991940,com.prettygoodcomputing.m4.MainActivity,performCreate,12]"
        other = "01-01 19:31:59.042  3848  3848 I wm_on_create_called: [1,androidx.test.core.app.EmptyActivity,performCreate,1]"
        remote = "01-01 19:31:59.042  9976  9976 I wm_on_create_called: [72991940,com.prettygoodcomputing.m4.remote.RemoteActivity,performCreate,12]"
        rotation = ("01-01 16:21:11.944   693  1012 I WindowManager: Display id=0 rotation changed to 1 from 0, lastOrientation=6 "
                    "userRotationMode=0 userRotation=0 lastSensorRotation=0")
        pip = "12-11 09:31:56.117   617   768 I wm_enter_pip: [0,68459976,com.prettygoodcomputing.m4/.MainActivity,false]"
        started = "01-01 16:21:11.096 15314 15662 I TestRunner: started: aSwipe(com.prettygoodcomputing.m4.player.ScreenBrightnessTest)"
        run_started = "01-01 16:21:11.095 15314 15662 I TestRunner: run started: 2 tests"
        log = "\r\n".join([run_started, started, timeout, other, create, remote, rotation, pip])
        self.assertEqual(kept_lines(log), [started, timeout, create, remote, rotation, pip])

    def test_a_rotation_timeout_keeps_every_window_it_names(self):
        windows = ", ".join(f"WindowToken{{{token} type={kind} android.os.BinderProxy@1c790c2}}=Operation{{a=2 pending=false}}"
                            for token, kind in (("34616d9", 2019), ("62209f6", 2024), ("dab802c", 2024), ("db78266", 2000)))
        timeout = f"12-11 07:37:22.391   617   677 I AsyncRotation: Async rotation timeout: unfinished windows {{{windows}}}"
        self.assertGreater(timeout.index("type=2000"), 300)
        self.assertEqual(kept_lines(timeout), [timeout])

    def test_a_sleep_and_wake_keeps_the_lock_screens_transitions_and_the_package_searches(self):
        prefix = "12-12 01:26:17.065  7337  7350 "
        off = prefix + "D UiDevice: Turning off screen."
        gone = (prefix + "D KeyguardTransitionRepository: (Internal) Setting current transition info: TransitionInfo("
                "ownerName=FromDozingTransitionInteractor(canDismissLockscreen()), from=DOZING, to=GONE, animated)")
        canceled = prefix + "I KeyguardTransitionRepository: CANCELED transition: TransitionStep(from=GONE, to=OCCLUDED)"
        step = prefix + "I KeyguardTransitionRepository: STARTED transition: TransitionStep(from=DOZING, to=GONE)"
        finished = prefix + "I KeyguardTransitionRepository: FINISHED transition: TransitionStep(from=DOZING, to=GONE)"
        package = prefix + "D UiDevice: Searching for node with selector: BySelector [PKG='\\Qcom.prettygoodcomputing.m4.remote\\E']."
        text = prefix + "D UiDevice: Searching for node with selector: BySelector [TEXT='\\QM4\\E']."
        self.assertEqual(kept_lines("\n".join([off, gone, canceled, step, finished, package, text])),
                         [off, gone, canceled, finished, package])


class SwipeLinesTest(unittest.TestCase):
    def test_a_swipes_delays_and_the_full_screen_hints_focus_are_kept(self):
        swipe = "01-02 02:21:17.907  7469  7498 I ScreenBrightnessTest: swipe injected [true +27, true +59]"
        hint = "01-02 02:21:17.432   762   863 I input_focus: [Focus entering 30694ad ImmersiveModeConfirmation,reason=Window became focusable]"
        other = "01-02 02:21:17.432   762   863 I input_focus: [Focus entering 1 com.prettygoodcomputing.m4/.MainActivity,reason=x]"
        self.assertEqual(kept_lines("\n".join([swipe, hint, other])), [swipe, hint])


if __name__ == "__main__":
    unittest.main()
