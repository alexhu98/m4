# M4

Compose + Media3 rewrite of K4. Before any phase or step work (starting, resuming, "continue", "next step", a handoff file), load the `m4-phase` skill (`.claude/skills/m4-phase/SKILL.md`) and follow it.

Run emulator tests and every adb or connected Gradle command that reaches a device only on a local emulator, with `ANDROID_SERIAL=<the emulator's serial>` or `adb -s <serial>` inside the same command; never on an attached phone, except in a phone session the user started for phone work (the m4-phase skill's section 6, a `docs/HANDOFF-PHASE<n>-PHONES.md`).

On this machine, start every `./gradlew` and emulator through `scripts/capped` (for example `ANDROID_SERIAL=emulator-5554 scripts/capped ./gradlew …`), which runs it in a memory-capped systemd slice so a memory spike can't get the terminal and its Claude sessions killed; run one emulator at a time, stopping one you started before you start the other.
