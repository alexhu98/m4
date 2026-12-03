---
name: m4-phase
description: How M4 rewrite phases run. Questions are asked once at phase start or resume, each step runs in a fresh subagent and leads straight into the next, judgement calls are logged for review at phase end, and runs stop only for showstoppers or usage limits. Use before any M4 phase or step work: starting, resuming or continuing a phase, "next step", "continue M4", or a handoff file.
---

# Running an M4 phase

Agreed with the user on 2026-12-02. It replaces the per-step "plan, then wait for approval" stop. Approval now happens once per phase start or resume.

## Files

- `docs/PHASE<n>-PLAN.md`: the phase's steps and Progress.
- `docs/PHASE<n>-DECISIONS.md`: judgement calls and parked items.
- `docs/HANDOFF-*.md`: hands work over to a fresh session.

All three are kept out of git through `.git/info/exclude`, because the repo is public. Add each new file there before writing it.

## 1. Phase start or resume (main session, the user is available)

This applies to a new phase, a user resume after a manual stop, and a resume after a showstopper or usage stop.

1. Read the phase plan, its Progress, the decisions file and the handoff. Then read every K4 source the remaining steps port.
2. Send one message containing:
   - a short plan for every remaining step (files, approach, risks);
   - every question the remaining steps will raise, as numbered decisions with lettered options, the recommended option first as A;
   - as the last numbered decision, always: "Start <phase/step>?" with "A. Start now" and "B. Not yet".
3. Don't ask what can be found out, or details the user never sees (see the decide-invisible-details note). Decide those and list them in the plan.
4. Read the user's answers:
   - a bare number means A;
   - a decision the user leaves out, or answers with a question, stays open. Answer it and ask again, with the Start decision last again;
   - the run starts only when the user answers the Start decision with A, or says go in words. Answering the other questions is not a go. If the run later reaches a decision that is still open, take the option that changes nothing (usually: stop before that action) and log it;
   - a reply that could mean two things gets one clarifying line before the run starts.

## 2. The run (main session = orchestrator only)

Repeat for each remaining step:

1. Run `python3 .claude/skills/m4-phase/usage.py`.
   - `GO`: launch the step.
   - `STOP-5H`, `STOP-WEEKLY` or `UNKNOWN`: don't start the step. Go to section 5.
2. Launch one `general-purpose` subagent for the step, named `p<n>-step<k>`, with the brief below. It runs in the background; wait for its report. The main session never edits code itself, so its context stays small across the phase.
3. Start the check-in timer in the background (`run_in_background`): `python3 .claude/skills/m4-phase/watchdog.py <step name>`. It watches the step's transcript and its review's, and exits STALLED when neither has been written for 15 minutes, TIMEOUT after 4 hours, and GONE when no subagent has that name.
   - Pass `--since <the step's start, epoch seconds>` every time, so TIMEOUT counts from the step's start and not from the latest restart.
   - STALLED: read the end of the step's transcript (a few lines only), then message the step (SendMessage to its name) with what it is waiting for, for example the review's result file. Start the timer again. A second STALLED for the same step with nothing new on disk is a showstopper.
   - TIMEOUT: the step has run 4 hours. Showstopper.
   - GONE: check the name and whether the step has already reported. Restart with the right name, or carry on if it reported.
   - A step's `/code-review` runs in the background, and its finish notice reaches the main session, not the step. Forward it to the step right away, without waiting for the timer.
   - When the step reports, stop its timer (TaskStop).
   - Messages to a running step can arrive late or never (seen 2026-12-03: a step never got three messages). Everything a step must do goes in its brief. Work that comes up while it runs goes into a new step after it reports, not into a message. A message may only forward a review's result, and it repeats every open task in full.
   - When a step reports, check its commits against every task it was given before starting the next one.
4. Read the step's report.
   - A showstopper: go to section 5.
   - Otherwise check what is on disk: `git log origin/main -1`, the CI result, and the Progress section. Then start the next step.

### Step brief (fill in the <> parts)

> You are running Phase <n>, step <k> of M4 (/mnt/data/Workspace/M4), with a fresh context. Read docs/PHASE<n>-PLAN.md (the step's row and Progress), docs/PHASE<n>-DECISIONS.md (user answers and earlier calls bind you), and the K4 files this step ports. The user's phase-start answers: <answers>.
> Do: implement the step; build and test (`./gradlew assembleDebug testDebugUnitTest :m4-core:test :remote-protocol:test :test-fixtures:test`); run the Skill `code-review` with args `xhigh --fix`; build and test again; commit with explicit paths; run `python3 .claude/hooks/review-mark.py <the review's transcript .jsonl under ~/.claude/projects/-mnt-data-Workspace-M4/*/subagents/>`; push; watch CI to the end.
> Fixing red CI or a refused mark: at most 3 attempts. A third failure is a showstopper.
> You can't ask the user. For a judgement call, take the recommended option and append it to the decisions file (format in the m4-phase skill). If something needs the user but doesn't block this step, park it there and carry on. Stop only for a showstopper from the m4-phase skill's list.
> At the end, update the plan's Progress. Return at most 15 lines: commits, CI run id and result, decision IDs added, parked IDs, rows tagged @Covers, and "SHOWSTOPPER: <reason>" or "OK".

## 3. Decisions file format

Two sections. IDs run `P<n>-D01`, `P<n>-D02` and so on across the phase.

- **Needs your review**: calls that change what the user sees or does, what something costs, or what gets deleted. Also parked items. Each entry gives:
  - step;
  - question;
  - options, each with what it deletes, reruns or costs;
  - the choice and why;
  - the cost of reversing it later (which steps get reworked);
  - for a parked item, "parked, not applied".
- **Decided, FYI**: details the user never sees. One line each.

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

- **Usage limit:** if `usage.py` gives anything but `GO`, finish nothing new. Report the figures it printed and which step is next. The user resumes the run, which starts at section 1.
- **Showstopper:** report the reason, what is done and the next step. Then ask every pending question in one "What I need from you".
- **No push notifications:** the user said no on 2026-12-02.

## 6. Phase end (review stop)

Phase end is the step where the rest of the phase needs the user. For Phase 1, that is after step 6 and the A50 install; step 7's by-hand checks and week of use follow it.

1. Open with one line on what was done.
2. List the "Needs your review" entries as numbered decisions, with the choice made as A, so the user can answer "3B 7B" to reverse calls.
3. Apply the corrections before the next phase starts.
