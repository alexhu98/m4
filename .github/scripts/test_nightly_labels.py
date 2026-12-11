import io
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path
from xml.sax.saxutils import escape, quoteattr

from nightly_labels import MESSAGE_LIMIT, cell, is_stuck_status_bar, label_run, main, report

PLAYER = "com.prettygoodcomputing.m4.player"
PIP = f"{PLAYER}.PictureInPictureTest"
LIFECYCLE = f"{PLAYER}.PlayerLifecycleTest"
CODEC_LINE = "12-11 12:00:29.012  2711  4056 W CCodec  : [c2.android.mpeg4.decoder] previous call to flush exceeded timeout\n"
QUIET_LOGCAT = "12-11 12:00:00.000  2711  2711 I TestRunner: started: x(y)\n"
VIDEO_PLAYING = "java.lang.AssertionError: timed out waiting for the video playing null\n\tat Foo.bar(Foo.kt:1)"
PLAYING = "java.lang.AssertionError: timed out waiting for playing null\n\tat Foo.bar(Foo.kt:1)"
STATUS_BAR = "33162b7 StatusBar [NOT_FOCUSABLE | TRUSTED_OVERLAY] frame [1017,0][1080,2400] touchable [1017,0][1080,2400]; "
M4 = "com.prettygoodcomputing.m4/com.prettygoodcomputing.m4.MainActivity"


def touch_wait(bar=STATUS_BAR, window_manager=True, visible="false", focused=M4, rotation="ROT_270", point="1200.0, 26.25"):
    message = (
        f"java.lang.AssertionError: timed out waiting for {M4} to take a touch at ({point}): input rotation {rotation}, windows: "
        "c16d28f ScreenDecorOverlay [NOT_FOCUSABLE | NOT_TOUCHABLE | TRUSTED_OVERLAY | SLIPPERY] frame [0,0][1080,144] touchable [492,0][610,128]; "
        "[Gesture Monitor] swipe-up [NOT_FOCUSABLE | TRUSTED_OVERLAY | SPY] frame [1080,0][1080,0] touchable [-9720,-24000][11880,24000]; "
        "dff3c4 Taskbar [NOT_VISIBLE | NOT_FOCUSABLE | TRUSTED_OVERLAY | SLIPPERY] frame [0,0][63,2400] touchable <empty>; "
        f"{bar}"
        f"d8d601e {M4} [0x0] frame [0,0][1080,2400] touchable [0,0][1080,2400]; "
        "37fbfb4 com.android.systemui.wallpapers.ImageWallpaper [NOT_VISIBLE | NOT_FOCUSABLE | NOT_TOUCHABLE | IS_WALLPAPER] "
        "frame [1200,-54][1200,-54] touchable <empty>"
    )
    if window_manager:
        message += (
            f"; window manager: mFocusedWindow=Window{{d8d601e u0 {focused}}}; "
            f"InsetsSource id=dfb90000 type=statusBars frame=[0,0][2400,63] visible={visible} flags= sideHint=TOP boundingRects=null; "
            f"mSource=InsetsSource id=dfb90000 type=statusBars frame=[0,0][2400,63] visible={visible} flags= sideHint=TOP boundingRects=null; "
            "InsetsPolicy; status: WINDOW_STATE_HIDDEN; nav: WINDOW_STATE_HIDDEN"
        )
    return message


def write_module(results, module, tests):
    debug = Path(results) / module / "build/outputs/androidTest-results/connected/debug"
    logs = debug / "test(AVD) - 16"
    logs.mkdir(parents=True)
    cases = []
    for cls, name, failure, logcat in tests:
        body = "<skipped />" if failure == "skip" else f"<failure>{escape(failure)}</failure>" if failure else ""
        cases.append(f"<testcase name={quoteattr(name)} classname={quoteattr(cls)}>{body}</testcase>")
        if logcat is not None:
            (logs / f"logcat-{cls}-{name}.txt").write_text(logcat)
    (debug / "TEST-test(AVD) - 16.xml").write_text("<testsuites><testsuite>" + "".join(cases) + "</testsuite></testsuites>")


class Run(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.results = self.dir.name

    def tearDown(self):
        self.dir.cleanup()

    def labels(self, modules=("app",)):
        rows, not_run = label_run(self.results, list(modules))
        return {test: label for _, test, label, _ in rows}, not_run


class MediaStallTest(Run):
    def test_the_stall_starts_at_the_playing_timeouts_before_the_first_codec_timeout(self):
        write_module(self.results, "app", [
            (PIP, "quietMode", None, QUIET_LOGCAT),
            (PIP, "theWindowsShape", VIDEO_PLAYING, QUIET_LOGCAT),
            (PIP, "aTurnedVideo", VIDEO_PLAYING, CODEC_LINE),
            (f"{PLAYER}.PlaybackServiceTest", "aStopBefore", None, CODEC_LINE),
            (LIFECYCLE, "backInThePlayer", PLAYING, QUIET_LOGCAT),
            (f"{PLAYER}.PlaybackServiceTest", "playPause",
             "java.lang.AssertionError: timed out waiting for playing state 2, error null", QUIET_LOGCAT),
        ])
        labels, _ = self.labels()
        self.assertEqual(labels, {
            "player.PictureInPictureTest#theWindowsShape": "known: P4-D36",
            "player.PictureInPictureTest#aTurnedVideo": "known: P4-D36",
            "player.PlayerLifecycleTest#backInThePlayer": "known: P4-D36",
            "player.PlaybackServiceTest#playPause": "known: P4-D36",
        })

    def test_a_playing_timeout_without_a_codec_timeout_in_the_run_is_new(self):
        write_module(self.results, "app", [(LIFECYCLE, "backInThePlayer", PLAYING, QUIET_LOGCAT)])
        self.assertEqual(self.labels()[0], {"player.PlayerLifecycleTest#backInThePlayer": "NEW"})

    def test_a_playing_timeout_without_logcats_is_new(self):
        write_module(self.results, "app", [(LIFECYCLE, "backInThePlayer", PLAYING, None)])
        self.assertEqual(self.labels()[0], {"player.PlayerLifecycleTest#backInThePlayer": "NEW"})

    def test_a_playing_timeout_long_before_the_codec_timeout_is_new(self):
        write_module(self.results, "app", [
            (LIFECYCLE, "early", PLAYING, QUIET_LOGCAT),
            (LIFECYCLE, "passes", None, QUIET_LOGCAT),
            (LIFECYCLE, "stalls", PLAYING, CODEC_LINE),
        ])
        labels, _ = self.labels()
        self.assertEqual(labels["player.PlayerLifecycleTest#early"], "NEW")
        self.assertEqual(labels["player.PlayerLifecycleTest#stalls"], "known: P4-D36")

    def test_skipped_tests_dont_end_the_walk_back_to_the_onset(self):
        write_module(self.results, "app", [
            (LIFECYCLE, "first", PLAYING, QUIET_LOGCAT),
            (LIFECYCLE, "skipped", "skip", QUIET_LOGCAT),
            (LIFECYCLE, "second", PLAYING, CODEC_LINE),
        ])
        self.assertEqual(self.labels()[0]["player.PlayerLifecycleTest#first"], "known: P4-D36")

    def test_after_the_onset_a_player_error_or_another_message_is_new(self):
        write_module(self.results, "app", [
            (LIFECYCLE, "stalls", PLAYING, CODEC_LINE),
            (LIFECYCLE, "playerError",
             "java.lang.AssertionError: timed out waiting for playing androidx.media3.common.PlaybackException: Source error", ""),
            (f"{PLAYER}.PlaybackServiceTest", "idle", "java.lang.AssertionError: timed out waiting for playing state 1, error null", ""),
            (LIFECYCLE, "other", "java.lang.AssertionError: timed out waiting for M4 to close", ""),
        ])
        labels, _ = self.labels()
        self.assertEqual(labels["player.PlayerLifecycleTest#stalls"], "known: P4-D36")
        self.assertEqual(labels["player.PlayerLifecycleTest#playerError"], "NEW")
        self.assertEqual(labels["player.PlaybackServiceTest#idle"], "NEW")
        self.assertEqual(labels["player.PlayerLifecycleTest#other"], "NEW")


class StuckStatusBarTest(unittest.TestCase):
    def test_the_status_bar_taking_the_press_while_the_window_manager_hid_it_is_known(self):
        self.assertTrue(is_stuck_status_bar(touch_wait()))

    def test_before_674cf1b_the_message_had_no_window_manager_part(self):
        self.assertTrue(is_stuck_status_bar(touch_wait(window_manager=False)))

    def test_a_status_bar_the_window_manager_shows_is_new(self):
        self.assertFalse(is_stuck_status_bar(touch_wait(visible="true")))

    def test_another_window_focused_is_new(self):
        self.assertFalse(is_stuck_status_bar(touch_wait(focused="com.android.systemui/NotificationShade")))

    def test_m4_taking_the_point_is_new(self):
        hidden = "33162b7 StatusBar [NOT_VISIBLE | NOT_FOCUSABLE | TRUSTED_OVERLAY] frame [1017,0][1080,2400] touchable [1017,0][1080,2400]; "
        self.assertFalse(is_stuck_status_bar(touch_wait(bar=hidden)))

    def test_another_window_on_top_is_new(self):
        shade = "a1b2c3 NotificationShade [NOT_FOCUSABLE] frame [0,0][1080,2400] touchable [0,0][1080,2400]; " + STATUS_BAR
        self.assertFalse(is_stuck_status_bar(touch_wait(bar=shade)))

    def test_the_point_is_turned_with_the_display(self):
        upright = "33162b7 StatusBar [NOT_FOCUSABLE | TRUSTED_OVERLAY] frame [0,0][1080,63] touchable [0,0][1080,63]; "
        self.assertTrue(is_stuck_status_bar(touch_wait(bar=upright, rotation="ROT_0", point="540.0, 26.25")))
        self.assertFalse(is_stuck_status_bar(touch_wait(bar=upright, rotation="ROT_0", point="540.0, 1200.0")))

    def test_a_shown_window_framed_off_the_display_doesnt_move_the_point(self):
        wallpaper = "37fbfb4 com.android.systemui.wallpapers.ImageWallpaper [NOT_FOCUSABLE | IS_WALLPAPER] frame [1200,-54][1200,-54] touchable <empty>; "
        stylus = "stylus-handwriting-event-receiver-0 [NOT_FOCUSABLE | NOT_TOUCHABLE | SPY] frame [0,0][2400,1080] touchable [0,0][2400,1080]; "
        self.assertTrue(is_stuck_status_bar(touch_wait(bar=wallpaper + stylus + STATUS_BAR)))

    def test_another_wait_naming_the_status_bar_is_new(self):
        self.assertFalse(is_stuck_status_bar("java.lang.AssertionError: timed out waiting for the system bars to hide " + STATUS_BAR))


class LabelsTest(Run):
    def test_each_parked_signature_and_new(self):
        write_module(self.results, "app", [
            (f"{PACKAGE_FOLDERS}.FolderPickerTest", "plus",
             "java.lang.AssertionError: no M4's Add folder on screen: [System UI isn't responding, Close app, Wait]", ""),
            (f"{PACKAGE_FOLDERS}.FolderPickerTest", "m4Anr",
             "java.lang.AssertionError: no M4's Add folder on screen: [M4 isn't responding, Close app, Wait]", ""),
            (PIP, "leaving", touch_wait(), ""),
            (LIFECYCLE, "keys", "java.lang.AssertionError: timed out waiting for the player's window to take the keys ", ""),
        ])
        labels, not_run = self.labels()
        self.assertEqual(labels, {
            "folders.FolderPickerTest#plus": "known: P4-D34",
            "folders.FolderPickerTest#m4Anr": "NEW",
            "player.PictureInPictureTest#leaving": "known: P4-D35",
            "player.PlayerLifecycleTest#keys": "NEW",
        })
        self.assertEqual(not_run, [])

    def test_a_module_without_results_after_only_known_failures_is_new(self):
        write_module(self.results, "app", [(LIFECYCLE, "stalls", PLAYING, CODEC_LINE)])
        labels, not_run = self.labels(("app", "remote"))
        self.assertEqual(labels, {"player.PlayerLifecycleTest#stalls": "known: P4-D36", "remote (all tests)": "NEW"})
        self.assertEqual(not_run, ["remote"])

    def test_a_module_without_results_and_no_failure_is_new(self):
        write_module(self.results, "app", [(LIFECYCLE, "passes", None, "")])
        labels, not_run = self.labels(("app", "remote"))
        self.assertEqual(labels, {"remote (all tests)": "NEW"})
        self.assertEqual(not_run, ["remote"])

    def test_a_failed_run_without_a_failed_test_is_new(self):
        write_module(self.results, "app", [(LIFECYCLE, "passes", None, "")])
        (Path(self.results) / "app/build/outputs/androidTest-results/connected/debug/test-result-exit-code.txt").write_text("1\n")
        labels, not_run = self.labels(("app", "remote"))
        self.assertEqual(labels, {"app (test run)": "NEW", "remote (all tests)": "NEW"})
        self.assertEqual(not_run, ["remote"])

    def test_a_failed_run_with_a_failed_test_has_only_the_tests_row(self):
        write_module(self.results, "app", [(LIFECYCLE, "other", "java.lang.AssertionError: boom", "")])
        (Path(self.results) / "app/build/outputs/androidTest-results/connected/debug/test-result-exit-code.txt").write_text("1\n")
        self.assertEqual(self.labels()[0], {"player.PlayerLifecycleTest#other": "NEW"})

    def test_no_results_at_all_is_new(self):
        labels, _ = self.labels(("app", "remote"))
        self.assertEqual(labels, {"app (all tests)": "NEW", "remote (all tests)": "NEW"})


PACKAGE_FOLDERS = "com.prettygoodcomputing.m4.folders"


class ReportTest(Run):
    def test_cells_are_escaped_and_cut(self):
        self.assertEqual(cell("a | <b> & c"), "a \\| &lt;b&gt; &amp; c")
        self.assertEqual(len(cell("x" * 500)), MESSAGE_LIMIT)

    def test_a_green_run_has_no_rows(self):
        markdown, new, note = report("27", [], [])
        self.assertIn("No failed tests.", markdown)
        self.assertNotIn("| Test |", markdown)
        self.assertEqual((new, note), (0, "0 failed: 0 NEW"))

    def test_main_writes_the_summary_and_an_annotation_and_never_fails(self):
        write_module(self.results, "app", [(PIP, "leaving", touch_wait(), ""), (LIFECYCLE, "other", "java.lang.AssertionError: boom", "")])
        root = Path(self.results) / "repo"
        for module in ("app", "remote"):
            (root / module / "src/androidTest").mkdir(parents=True)
        summary = Path(self.results) / "summary.md"
        out = io.StringIO()
        with redirect_stdout(out):
            code = main(["--api-level", "36", "--results", self.results, "--root", str(root), "--summary", str(summary)])
        self.assertEqual(code, 0)
        text = summary.read_text()
        self.assertIn("3 failed: 1 known: P4-D35, 2 NEW.", text)
        self.assertIn("| player.PlayerLifecycleTest#other | NEW | java.lang.AssertionError: boom |", text)
        self.assertIn("| remote (all tests) | NEW | no test results: its tests didn't run |", text)
        self.assertIn("Didn't run: remote", text)
        self.assertIn("::error title=Nightly labels API 36::3 failed: 2 NEW, known: P4-D35 1; didn't run: remote", out.getvalue())


if __name__ == "__main__":
    unittest.main()
