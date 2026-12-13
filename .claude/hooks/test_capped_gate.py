#!/usr/bin/env python3
import json
import os
import subprocess
import sys
import unittest

HOOK = os.path.join(os.path.dirname(os.path.realpath(__file__)), "capped-gate.py")


def denied(command, tool="Bash"):
    payload = json.dumps({"tool_name": tool, "tool_input": {"command": command}, "cwd": "/"})
    out = subprocess.run([sys.executable, HOOK], input=payload, capture_output=True, text=True,
                         check=True).stdout
    return bool(out.strip()) and json.loads(out)["hookSpecificOutput"]["permissionDecision"] == "deny"


class CappedGateTest(unittest.TestCase):
    def test_denies_uncapped(self):
        for command in [
            "./gradlew assembleDebug",
            "cd /mnt/data/Workspace/M4 && ./gradlew test",
            "ANDROID_SERIAL=emulator-5554 ./gradlew --continue :app:connectedDebugAndroidTest",
            "timeout 900 ./gradlew -q :app:testDebugUnitTest 2>&1 | tail -30",
            "~/Android/Sdk/emulator/emulator -avd M4_API_27 -port 5556 -no-window &",
            "nohup emulator -avd x &",
            "bash -c './gradlew build'",
            "gradle build",
            "echo hi; ./gradlew build",
            "sh ./gradlew build",
            "bash gradlew build",
            "bash -o pipefail -c './gradlew test | tail'",
            "bash -lc \"cd app && ../gradlew test\"",
            "bash <<'EOF'\n./gradlew build\nEOF",
            "xargs ./gradlew < tasks",
            "sudo -u alex ./gradlew build",
            "timeout -s KILL 900 ./gradlew test",
            "timeout --signal=KILL 900 ./gradlew test",
            "nice -n 5 ./gradlew test",
            "env -u FOO BAR=1 ./gradlew test",
            "java -cp gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain build",
            "cd app; ../gradlew test",
            "scripts/capped true && ./gradlew test",
            "X=$(cat f) ./gradlew test",
            "echo \"$(./gradlew -q properties)\"",
            "scripts/capped echo `./gradlew -q properties`",
            "for t in a b; do ./gradlew $t; done",
            "{ ./gradlew build; }",
            "./gradlew build>log 2>&1",
            "ls\n./gradlew build",
            "./gradlew -q",
            "bash gradlew -q",
        ]:
            with self.subTest(command=command):
                self.assertTrue(denied(command))

    def test_allows_capped_and_unrelated(self):
        for command in [
            "scripts/capped ./gradlew assembleDebug",
            "ANDROID_SERIAL=emulator-5554 scripts/capped ./gradlew --continue :app:connectedDebugAndroidTest",
            "timeout 900 scripts/capped ./gradlew -q test 2>&1 | tail -30",
            "scripts/capped timeout 900 ./gradlew test",
            "/mnt/data/Workspace/M4/scripts/capped ~/Android/Sdk/emulator/emulator -avd M4_API_27 &",
            "setsid nohup scripts/capped emulator -avd x > log 2>&1 &",
            "./gradlew --stop",
            "./gradlew --status",
            "~/Android/Sdk/platform-tools/adb -s emulator-5554 emu kill",
            "grep -n \"Nightly emulator tests\" friction.py",
            "cat gradlew",
            "git commit -m 'Build with scripts/capped ./gradlew'",
            "ls ~/Android/Sdk/emulator/",
            "grep -rn \"gradlew\" docs",
            "grep -rn 'gradle' .",
            "pgrep -f 'qemu|emulator'",
            "git log --grep \"emulator\"",
            "echo \"./gradlew build\"",
            "echo './gradlew build; emulator -avd x'",
            "cat > notes.md <<'EOF'\n./gradlew build\nemulator -avd x\nEOF",
            "cat <<-EOF > notes.md\n\t./gradlew build\n\tEOF\nls",
            "git commit -F - <<EOF\nRun ./gradlew test\n./gradlew build\nEOF",
            "grep gradlew <<< './gradlew build'",
            "scripts/capped bash -c \"./gradlew build\"",
            "scripts/capped bash -o pipefail -c './gradlew test | tail -30'",
            "scripts/capped bash <<'EOF'\n./gradlew build\nEOF",
            "scripts/capped sh ./gradlew build",
            "bash scripts/run-tests.sh",
            "./gradlew --stop -q",
            "bash gradlew --stop -q",
            "# ./gradlew build\nls",
            "ps aux | grep emulator",
            "~/Android/Sdk/platform-tools/adb devices > /tmp/emulator 2>&1",
        ]:
            with self.subTest(command=command):
                self.assertFalse(denied(command))

    def test_ignores_other_tools(self):
        self.assertFalse(denied("./gradlew build", tool="Read"))


if __name__ == "__main__":
    unittest.main()
