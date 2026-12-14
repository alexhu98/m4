---
name: m4-phase
description: How M4 rewrite phases run. Questions are asked once at phase start or resume, each step runs in a fresh subagent and leads straight into the next, judgement calls are logged for review at phase end, and runs stop only for showstoppers or usage limits. Use before any M4 phase or step work: starting, resuming or continuing a phase, "next step", "continue M4", or a handoff file.
---

# Running an M4 phase

Agreed with the user on 2026-12-02. It replaces the per-step "plan, then wait for approval" stop. Approval now happens once per phase start or resume. Context rules added 2026-12-03.

## Files

- `docs/PHASE<n>-PLAN.md`: the phase's steps and Progress.
- `docs/PHASE<n>-DECISIONS.md`: judgement calls and parked items.
- `docs/PHASE<n>-START.md`: the phase-start plan and questions, written by the start subagent.
- `docs/HANDOFF-*.md`: hands work over to a fresh session.
- `docs/FRICTION.md`: the friction log, one file across all phases (section 7).

All of them are kept out of git through `.git/info/exclude`, because the repo is public. Add each new file there before writing it.

The planning page holds the user's picks, the source of truth for each row's pick and phase (an artifact DB, collection `picks`, docs `f<n>`, field `phase`). Its slug is in `docs/HANDOFF-*.md`, every new handoff carries it, and it stays out of this public repo.

State lives on disk. The plan's Progress and the decisions file are the only record of the run. After a context compaction, re-read Progress and `git log origin/main --oneline -10` and carry on from them, not from the summary. Before launching the next step, run `python3 .claude/skills/m4-phase/watchdog.py <its name> --check`: if a subagent of that name wrote in the last 15 minutes, it is still running, so start its timer again (`--since` is `date -d <the timestamp on its transcript's first line> +%s`) and wait for its report instead of launching it again. Nothing stops for context size.

## 1. Phase start or resume (main session, the user is available)

This applies to a new phase, a user resume after a manual stop, and a resume after a showstopper or usage stop.

1. The main session doesn't read K4 sources or the full plan, and reads the decisions file only at a stop (section 5) or phase end (section 6). Reading K4 code in the main session cost about 80k tokens in Phase 1. On a resume after a stop, first append the user's answers to the stop's questions to the decisions file, as in step 3. Add `docs/PHASE<n>-START.md` to `.git/info/exclude`, then launch one `general-purpose` subagent named `p<n>-start`. Its brief says, in full:
   - you are `p<n>-start`: do the reading and writing below yourself. Don't launch subagents or ask the user, even where the handoff or the m4-phase skill's section 1 says to;
   - read the phase plan, its Progress, the decisions file, the handoff and the picks on the planning page, then every K4 source the remaining steps port;
   - for a new phase with no `docs/PHASE<n>-PLAN.md` yet: add it and `docs/PHASE<n>-DECISIONS.md` to `.git/info/exclude`, then write the plan in `docs/PHASE1-PLAN.md`'s shape with an empty Progress section, and the decisions file in the m4-phase skill's section 3 format, as the handoff describes;
   - write to `docs/PHASE<n>-START.md` a short plan for every remaining step (files, approach, risks), and every question the remaining steps will raise, as numbered decisions with lettered options, the recommended option first as A;
   - make the last numbered decision always "Start <phase/step>?" with "A. Start now" and "B. Not yet";
   - keep one area per step: split a step in two when it would change two areas (a screen and the lifecycle, say), or more than about 6 files. Phase 1 steps 5 and 6 peaked at 631k and 517k tokens, and 13 of Phase 4's 27 subagents passed 400k. Write a split into the plan's order of steps in place and renumber the later steps, so step names, briefs and Progress follow it;
   - don't ask what can be found out, or details the user never sees (see the decide-invisible-details note). Decide those and list them in the plan;
   - K4 is the spec: never ask a question whose answer is what K4 does. Read K4's code and do what it does. When a row depends on a K4 behaviour whose row sits in a later phase, match K4 by pulling that row in if it costs under about half a day, counting the rows it brings with it; ask only when it costs more, or K4 has no answer. A row depends on a later row only when, without it, M4 would have to invent a stopgap K4 never has (volume keys need something that shows the volume, and K4's is the volume bar); a K4 part that simply waits for its own later row (a Phase 2 row ported without its Phase 5 bounce) needs no stopgap and follows the user's picks, so port the row without it, name the left-out part in the step's section of `docs/PHASE<n>-PLAN.md`, and don't ask. The user's picks and answers are decisions: carry out what they imply, such as pulling in the rows an answer brings, and never ask again what a pick or answer already settles, apart from section 1, step 3's one clarifying line for a reply that could mean two things. A pulled-in row, whether K4 or an answer brings it in, goes into the plan's rows for the step that ports it, as a split does; that step, which runs after the go, moves the row's phase in `docs/features.json` and on the planning page; it is logged under "Decided, FYI" once the run starts (section 1, step 3). A row pulled in to match K4 is the one change to the user's picks made without an answer of theirs behind it. Give the phase's total for pulled-in rows in `docs/PHASE<n>-START.md`'s plan. At the Phase 2 start, about half the questions were answerable from K4 this way. The only questions left for the user: changes to their picks that no answer of theirs already implies, things K4 doesn't do, deliberate differences from K4 (a K4 bug fix), costs and risks, and actions only the user can do. List each dropped question and pulled-in row in `docs/PHASE<n>-START.md` in one line as decided ("matches K4: …, read <file:line>", "per answer <a>: …", "per pick of row <r>: …" or "waits for row <r>, Phase <m>: …");
   - return at most 40 lines.
2. Check that `docs/PHASE<n>-START.md` was written after the launch (`ls -l --time-style=+%H:%M docs/PHASE<n>-START.md`). If it wasn't, the start failed: tell the user instead of sending an older plan. Otherwise read only that file. If a question's recommended option is "as K4 does", the file says K4's behaviour settles it, or it may ask again about something an answer or pick of the user's already settles (such as moving the rows an answer pulled in), and it isn't one of the kinds the K4 bullet above leaves for the user, ask `p<n>-start` (SendMessage) to check it against K4, the decisions file and the picks, which the main session doesn't read, and if they settle it, to move it to the file's decided list with its K4 file:line or the answer or pick that settles it, and renumber the rest, then read the file again. Send its plan and questions in one message, numbered as in the file.
3. Read the user's answers:
   - a bare number means A;
   - a decision the user leaves out, or answers with a question, stays open. Answer it from `docs/PHASE<n>-START.md`, or ask `p<n>-start` (SendMessage) when the answer needs K4 code or the decisions file. Then ask again, with the Start decision last again;
   - the run starts only when the user answers the Start decision with A, or says go in words. Answering the other questions is not a go. If the run later reaches a decision that is still open, take the option that changes nothing (usually: stop before that action) and log it;
   - a reply that could mean two things gets one clarifying line before the run starts;
   - once the run starts, first ask `p<n>-start` (SendMessage) to write the rows the answers pull in that aren't in the plan's rows yet into them, as the K4 bullet above says, and to add them to `docs/PHASE<n>-START.md`'s decided list ("per answer <a>: …") and its pulled-in total, and wait for its report. Then append the answers to the decisions file under `## User answers at the <phase/step> start (<date>)`, as Phase 1 did, with the decided list from `docs/PHASE<n>-START.md`; pulled-in rows go under "Decided, FYI". Where a decided line changes an earlier entry's choice, change that entry too. After a compaction, step briefs point at that section instead of quoting the answers.

## 2. The run (main session = orchestrator only)

The main session stays thin: about 10k tokens per step, where Phase 1 cost about 29k. Per step it only runs `usage.py`, launches the step, starts the timer, forwards the review notice, reads the step's report (at most 15 lines), checks the result with `git log --oneline <origin/main at the step's start>..origin/main` and `gh run view <id> --json conclusion,headSha`, and writes the friction lines step 3 below lists. It doesn't read the decisions file during the run. It reads a transcript only when STALLED fires, and then only its last entries' types (see STALLED below). When the user asks for status, answer with `python3 .claude/skills/m4-phase/watchdog.py <name> --check` and the latest step entry in Progress (`grep -n '^- \*\*Step ' docs/PHASE<n>-PLAN.md | tail -n 1`), or, while `usage.py --wait` runs (step 1 below), with its latest `WAIT` line.

Repeat for each remaining step:

1. Run `python3 .claude/skills/m4-phase/usage.py`.
   - `GO`: launch the step.
   - `STOP-5H`: don't start the step. Start `python3 .claude/skills/m4-phase/usage.py --wait` in the background (`run_in_background`) and end your turn. It sleeps until the 5-hour window resets, checks again, and waits again on a new `STOP-5H`. Its last line is the verdict: on `GO`, launch the step; on `STOP-WEEKLY` or `UNKNOWN`, go to section 5. While it waits, start nothing else. No step runs, so no watchdog timer runs either.
   - `STOP-WEEKLY` or `UNKNOWN`: don't start the step. Go to section 5.
2. Note origin/main's head (`git rev-parse --short origin/main`) and the time (`date +%s`), the step's start. Launch one `general-purpose` subagent for the step, named `p<n>-step<k>`, with the brief below. It runs in the background; wait for its report. The main session never edits code itself, so its context stays small across the phase.
3. Start the check-in timer in the background (`run_in_background`): `python3 .claude/skills/m4-phase/watchdog.py <step name>`. It watches the step's transcript and its review's, and exits STALLED when neither has been written for 15 minutes, TIMEOUT after 4 hours, and GONE when no subagent has that name.
   - Pass `--since <the step's start, epoch seconds>` every time, so TIMEOUT counts from the step's start and not from the latest restart.
   - STALLED: read the types of the step's last entries, not their contents, since one raw transcript line can be hundreds of KB: `tail -n 20 <transcript> | jq -c '{type, at: .timestamp, stop: .message.stop_reason, err: .error}'`, where the transcript is the newest `~/.claude/projects/-mnt-data-Workspace-M4/*/subagents/agent-a<step name>-????????????????.jsonl`. A last `assistant` entry with `err` `rate_limit` means the step reached the 5-hour limit: that is a usage stop (section 5), not a stall. A message reaches the step only if it is idle or waiting, for example on a review's result: its last `assistant` entry has `stop` `end_turn`. If it is, message it (SendMessage to its name) with what it is waiting for, for example the review's result file, unless it waits on its review and that review's `agent-<id>.meta.json` (the newest whose `parentAgentId` is the step's) has no `"finished": true` yet: the review is still running, so send nothing. If that entry has `stop` `tool_use` and no `user` entry follows it, the step is busy in a tool call: a message would only arrive after it ends its turn, so don't send one. Start the timer again. A second STALLED for the same step with nothing new on disk is a showstopper.
   - TIMEOUT: the step has run 4 hours. Showstopper.
   - GONE: check the name and whether the step has already reported. Restart with the right name, or carry on if it reported.
   - A step's `/code-review` runs in the background, and its finish notice reaches the main session, not the step. Forward it to the step right away, without waiting for the timer, naming the review's task id: its `agent-<id>.jsonl` is the transcript the step gives `review-mark.py`. A step that ends its turn while its review runs, with one line saying it waits on the review, hasn't reported: keep its timer running.
   - When the step reports, stop its timer (TaskStop).
   - Messages reach a busy step only after it ends its turn; it then resumes on them. A message reaches a step in time only when it is idle or waiting, for example on a review's result. Everything a step must do goes in its brief. Work that comes up while it runs goes into a new step after it reports, not into a message. A message may only forward a review's result, or answer a STALLED check for a step that is idle or waiting, and it repeats every open task in full.
   - When a step reports, check its commits against every task it was given before starting the next one.
   - A STALLED, a TIMEOUT, a GONE, a showstopper and a question to the user mid-phase each get a line in `docs/FRICTION.md`, written by the main session.
4. Read the step's report.
   - A showstopper, or the "You've hit your session limit" error in place of a report: go to section 5.
   - Otherwise check what is on disk: every commit the step pushed (`git log --oneline <origin/main at the step's start>..origin/main`), the CI run for origin/main's head (`gh run view <id> --json conclusion,headSha`, its `headSha` matching `git rev-parse origin/main`), and the step's Progress entry (`grep -n '^- \*\*Step ' docs/PHASE<n>-PLAN.md | tail -n 1`). Then start the next step.

### Step brief (fill in the <> parts)

> You are running Phase <n>, step <k> of M4 (/mnt/data/Workspace/M4), with a fresh context. Read docs/PHASE<n>-PLAN.md (the step's row and Progress), docs/PHASE<n>-DECISIONS.md (user answers and earlier calls bind you), and the K4 files this step ports. The user's phase-start answers: <answers>.
> (Only in the brief of a step whose rows include a row pulled in from a later phase; leave this line out otherwise.) Rows <the pulled-in rows> come from a later phase: move each one's phase to <n> in docs/features.json and on the planning page (artifact slug <the slug from docs/HANDOFF-*.md>, DB collection `picks`, doc `f<row>`, field `phase`). Never write the slug into a tracked file or a commit.
> (Only in the brief of a step whose actions delete or flag files or post to a server; leave this line out otherwise.) This step's actions delete or flag files or post to a server: every test and every try-out stays on a local mock server and fake files or the fake documents provider; never send a request to a real server or touch real media files.
> Do: implement the step; build and test (`scripts/capped ./gradlew assembleDebug testDebugUnitTest :m4-core:test :remote-protocol:test :test-fixtures:test :app:assembleDebugAndroidTest :remote:assembleDebugAndroidTest`; start every `./gradlew` and emulator through `scripts/capped`, which runs it in a memory-capped systemd slice so a memory spike can't get the terminal and its Claude sessions killed); run emulator tests, and any other adb or connected Gradle command, only on a local emulator, never on an attached phone, with `ANDROID_SERIAL=<the emulator's serial>` (or `adb -s <the emulator's serial>`) in that same command, since a variable exported in an earlier command doesn't carry over; before the review, run only the emulator test classes your step adds or changes (`-Pandroid.testInstrumentationRunnerArguments.class=<fully qualified classes, comma-separated>` with only the connected task of the module that holds them, one module per command, since the filter reaches every module's run and a module without a named class fails; none, no run), on both the local API 27 and API 36 emulators, never the full suites; after the review, run the full app and remote suites once, on the API 36 emulator only (below), as the nightly covers API 27; run the emulators, one emulator at a time (after one's tests, stop it with `~/Android/Sdk/platform-tools/adb -s <its serial> emu kill` if you started it, before starting the other), in the foreground with a long timeout (a background run's finish notice may not wake you), with Gradle's `--continue` so a failure in one module doesn't skip the other's tests: API 27 is AVD `M4_API_27` on emulator-5556 (the nightly's API 27 profile on the x86_64 default image; start it, if `~/Android/Sdk/platform-tools/adb devices` doesn't list it, with `scripts/capped ~/Android/Sdk/emulator/emulator -avd M4_API_27 -port 5556 -no-window -gpu swiftshader_indirect -no-snapshot -noaudio -no-boot-anim &`), API 36 is AVD `Medium_Phone_API_36.1` on emulator-5554 (start it likewise with `scripts/capped ~/Android/Sdk/emulator/emulator -avd Medium_Phone_API_36.1 -port 5554 -no-window -no-snapshot-save -noaudio &`); after starting one, wait until `~/Android/Sdk/platform-tools/adb -s <its serial> shell getprop sys.boot_completed` prints 1 before running anything on it; put back any change you make to an emulator's settings, orientation or display before running the emulator tests and before you report; if your step adds emulator tests, mind that the nightly's API 36 emulator runs with `-gpu swiftshader_indirect`; in JVM tests that drive the player, use bounded waits, no idle() with only a repeating tick pending, and timing checked against FakeClock events, not real time (as Phase 3's Fix 1 found); never pkill or kill processes you didn't start; commit the step's work with explicit paths before the review; run the Skill `code-review` with args `xhigh --fix`. It runs in the background and its finish notice reaches the main session, not you: end your turn while it runs with one line saying you are waiting on the review (that line is not your report), and the main session forwards its result. Don't watch the review's transcript. Then build and run the JVM tests again, and run the full app and remote emulator suites on the API 36 emulator, even when the review changed nothing: this is the step's one full emulator run, and its fix of a failure there is a new commit that needs its own `code-review xhigh --fix` before the push; commit the review's fixes with explicit paths, the subject starting "Fixed what the /code-review xhigh --fix pass found in" (no fix commit if nothing changed); run `python3 .claude/hooks/review-mark.py <the review's transcript: the agent-<id>.jsonl under ~/.claude/projects/-mnt-data-Workspace-M4/*/subagents/ for the task id the main session's forward names, or else the newest whose agent-<id>.meta.json has your agent id (a<your name>-…) as parentAgentId and "finished": true; every review is named code-review>`; push, in a separate command from both review-mark.py and any commit (the push hook refuses a command that pushes and also commits, pulls, rebases, merges, cherry-picks, reverts, resets, checks out or switches, or names review-mark.py, reading the command's text, so a commit message that quotes a push command counts too; it also refuses a push that would send anything but HEAD or the branch you're on, such as `<sha>:main`, another branch, a tag, `--all` or `--tags`); every commit you push must be covered by a review; watch CI in the foreground to the end, and never end your turn while CI runs. Dispatch the nightly on your head and watch it to the end too, whether or not you added emulator tests: it is the step's only full API 27 run. The nightly's bar: no NEW labels (P4-D39). Before treating a NEW failure as code you didn't touch, check the nightlies on origin/main's head at your start: if they passed that case, it is your failure to fix (it counts toward the 3 attempts) unless a run on the old code shows it failing there too. A NEW failure that also fails on the old code gets one rerun and a watch item under "Needs your review". Apply the bar yourself and never hand it back to the main session.
> Fixing red CI or a refused mark: at most 3 attempts. A third failure is a showstopper.
> You can't ask the user. K4 is the spec: where K4's code settles a behaviour in this step's rows, do what it does, unless the plan or the decisions file says otherwise. For any other judgement call, take the recommended option and append it to the decisions file (format in the m4-phase skill). If something needs the user but doesn't block this step, park it there and carry on. Stop only for a showstopper from the m4-phase skill's list.
> When something costs you a retry, a red CI run, a test or build you had to chase, or about 15 minutes, append one line to docs/FRICTION.md (format in the m4-phase skill, section 7).
> At the end, update the plan's Progress. Return at most 15 lines: commits, CI run id and result, decision IDs added, parked IDs, rows tagged @Covers, friction lines added, and "SHOWSTOPPER: <reason>" or "OK".

## 3. Decisions file format

Two sections. IDs run `P<n>-D01`, `P<n>-D02` and so on across the phase.

- **Needs your review**: calls that change what the user sees or does, what something costs, or what gets deleted. Also parked items. Each entry gives:
  - step;
  - question;
  - options, each with what it deletes, reruns or costs;
  - the choice and why;
  - the cost of reversing it later (which steps get reworked);
  - for a parked item, "parked, not applied".
- **Decided, FYI**: details the user never sees, rows pulled in from a later phase to match K4 or by an answer, and K4 parts left out until their own later row (section 1). One line each.

Review findings that come back as questions are logged the same way.

## 4. Showstoppers: the only mid-phase stops

1. CI or the review mark is still failing after 3 fix attempts.
2. The next step needs a change in K4 or to the shared protocol, which means committing or pushing to Bitbucket.
3. The next step would touch the S26 while K4 is in use there.
4. A secret, a private address or `google-services.json` would have to go into the public repo.
5. The plan turns out to be wrong, so the phase can't be finished as planned.
6. Something is hard to undo: deleting data, a force-push, rewriting history.
7. The next step needs the user at a phone, or something only the user can do.
8. Nothing else in the phase can go ahead without the user's answer.

Before stopping, finish all the safe work and make sure Progress and the decisions file are up to date.

## 5. Stopping

- **Usage limit:** the check runs only before each step. A `STOP-5H` there doesn't stop the run: it waits for the window's reset and resumes on its own (section 2, step 1). A step already running carries on past 90%, but one that reaches the 5-hour limit itself stops on it (its report, or its transcript's last entry, is the "You've hit your session limit" error), and so does the main session, since the limit is the account's; nothing resumes them until the user comes back. That, the weekly limit and an `UNKNOWN` are hard stops: finish nothing new. Report the figures `usage.py` printed and which step is next. The user resumes the run, which starts at section 1.
- **Showstopper:** report the reason, what is done and the next step. Then ask every pending question in one "What I need from you".
- **No push notifications:** the user said no on 2026-12-02.

## 6. Phase end (review stop)

Phase end is the step where the rest of the phase needs the user. For Phase 1, that is after step 6 and the A50 install; step 7's by-hand checks and week of use follow it.

1. Open with one line on what was done.
2. List the "Needs your review" entries as numbered decisions, with the choice made as A, so the user can answer "3B 7B" to reverse calls.
3. Friction review (section 7): run `python3 .claude/skills/m4-phase/friction.py <n-1> <n>` and read `docs/FRICTION.md`. Under the review entries, show the figures that changed against the previous phase in at most 5 lines, how each fix marked `fixed` in the log did, and the top 1–2 open items as numbered decisions, numbered on from the review entries: "A. Fix: <what>, <cost> (recommended)" and "B. Don't fix: the friction stays, and later phase ends stop listing it".
4. Apply the corrections and the chosen friction fixes before the next phase starts.
5. When phase end needs the user at a phone, add `docs/HANDOFF-PHASE<n>-PHONES.md` to `.git/info/exclude`, write the phone work to it, and stop. Its first line says the phone session skips section 1 and does only the phone work and the friction lines section 7 asks for. The user starts a new session for the phone work. Phone work cost about 97k tokens in Phase 1's main session. In the phone session:
   - downscale screenshots to a third before viewing them, for example `convert in.png -resize 33% out.png`. Measure sizes and positions (look checks within a few pixels) on the full-size image or a full-size crop;
   - cut adb and logcat output with `tail` or `grep` before reading it.

## 7. Friction loop

Agreed with the user on 2026-12-03: find what slows the phases down, fix one or two things per phase, and check the next phase's figures to see whether the fix worked. Add `docs/FRICTION.md` to `.git/info/exclude` before its first write.

- **Capture.** One line per occurrence, appended at the end of `docs/FRICTION.md`:
  `- <date> P<n> <step or "main"> | <infra, execution or human> | <what happened, in one sentence> | <cost: tokens, minutes, retries, questions to the user or challenges> | open`
  Infra: CI, emulators, builds, tools, token use. Execution: the workflow itself (reviews, briefs, step size, messages). Human: questions to the user, waits on the user, phone work.
  Whenever the user challenges a question or a claim (calls it unnecessary or wrong, or asks why it was asked), at any point (phase start, the run, phase end, a phone session), the session the user is talking to writes a human line for it in the same turn, with the number of questions or claims challenged as the cost.
- **Measure.** `friction.py <phases>` prints, per subagent named `p<n>-*`: minutes at work and, in brackets, minutes waiting on a message from the main session (a gap over 15 minutes in its and its reviews' transcripts that such a message ends), peak context, output tokens (each API call counted once), the reviews it ran, the main session's context growth during it, commits from its start until the next subagent's start or 15 minutes after its last entry, whichever comes first (and how many fix a review's findings, by the subject the step brief gives them) and red CI runs (failure, timed_out or startup_failure). Below that it prints the phase's red nightly runs. It reads only the transcripts, git and `gh`, so it adds no work to a step.
- **Rank.** At phase end (section 6), group the open lines that describe the same thing and rank the groups by how often × how costly.
- **Fix.** A chosen fix goes into this skill, a hook, CI, the step brief or a script, as earlier friction fixes did. When it is committed, change the group's status from `open` to `fixed <commit>`, or to `dropped` when the user picks B.
- **Check.** At the next phase end, compare the figures a `fixed` item should have moved. If they didn't move, set its status back to `open` with a note.
