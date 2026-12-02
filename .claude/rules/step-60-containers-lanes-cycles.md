---
paths:
  - "app/src/**/ui/planner/**"
  - "app/src/**/domain/planning/Lanes.kt"
  - "app/src/**/domain/planning/Containers.kt"
  - "app/src/**/domain/planning/TaskStart.kt"
  - "app/src/**/domain/planning/PlanningSchedule.kt"
  - "app/src/**/domain/model/Container.kt"
  - "app/src/**/domain/model/SubjectComment.kt"
  - "app/src/**/domain/rules/RuleEvaluation.kt"
  - "app/src/**/data/repository/ContainerRepository.kt"
  - "app/src/**/data/repository/RuleRepository.kt"
  - "app/src/**/alarm/TimerNudge.kt"
  - "app/src/**/alarm/Planning*.kt"
  - "app/src/**/ui/rules/**"
  - "app/src/**/ui/reevaluation/**"
  - "app/src/**/domain/setup/SetupItems.kt"
---

### Step 60: Container-Tasks, blocks side by side, a rule's cycle, and snoozes

Eleven items from `update.txt`, eight questions put first; the answers are
marked. Database **version 43**: `user_setup.planningDuration` (900 s),
`rules.evaluationEvery` / `evaluationUnit`, `items.containerKind`,
`planned_blocks.containerId`, the tables `container_fills`, `container_steps`
and `subject_comments`. Pinned in `Step60Test` (9).

#### The day planner

- **A ToDo's edges are pulled** like the box's: `DayPlannerScreen` now passes
  `onBlockResized = viewModel::resize` (not on the confirmed list), so the
  timeline's pinch reaches every **movable** block — a hand-placed card and a
  flexible standing occurrence. `resize` writes start and `plannedDuration`
  as pulled, undoable; onto occupied time it simply overlaps. This overrules
  step 39's "in the day planner only the draft is".
- **The priority revolver cycles, always** (asked: with a question). `‹` / `›`
  on `PriorityBar` replace "Überspringen" / "Von vorn"; the first step past a
  tier that still holds something that fits asks **"Höhere Gewalt?"** once per
  sitting (`TierChoice.excused`), unless Flexibilität's `allowPrioritySkip`
  waives it. `priorityTier` gets `skipped` always now.
- **"Ultra-High ToDo"** in `NewEntryKindDialog` (`NewEntryKind.ULTRA_HIGH`):
  `NewTodoDialog(ultraHigh = true)` with the flag ticked. Never refused by the
  week-first rule.
- **A card from the revolver shows its frame while it is dragged**
  (`DayTimeline.dropPreview`, `PreviewFrame`): journey, task, way back and
  break at the minute it would land.
- **Colliding blocks stand side by side** (`laneLayout` in
  `domain/planning/Lanes.kt`): containers that overlap, directly or by a
  chain, form a cluster, each takes the leftmost free column, the cluster is
  drawn at its width; a block that touches nothing keeps the whole width.
  `LaneBox` / `inLane` place the block and its margin frame. The long press
  therefore always reaches the block meant, and the planner opens it straight
  away — `BlockChoiceDialog` is no longer reached from the planner (the week
  tab is drawn by the same timeline and gets the columns too).

#### "Heute anstehend"

Journey, way back and break are **lines of their own** in the day's order
(`MarginRow` in `DashboardBoxes.kt`): hour, label, length, task — indented,
nothing to tick.

#### Snoozes

- **The planning alarm** (asked: several lengths): the notification carries
  "10 Min" and "30 Min" (`PLANNING_SNOOZE_ON_NOTIFICATION`) beside "NOTFALL" —
  three actions is all a notification shows, a tap on it is "Los". The
  NOTFALL window (`DeferDialog(onSnooze = …)`) offers every length in
  `PLANNING_SNOOZE_CHOICES` (5/10/15/30/60) above the hours. The minutes travel
  as `EXTRA_SNOOZE_MINUTES`; `snoozedFrom(now, minutes)`.
- **A Timer-Task not started** (asked: every 5 minutes, snooze 10):
  `TaskEventKind.TIMER_NUDGE` from `timerNudges` — every `TIMER_NUDGE_EVERY`
  after the block's start until its planned end, none once `timerGoal` is set.
  `TimerNudge` (`alarm/TimerNudge.kt`) posts it on its own channel
  (`timer_nudge`) with "Starten …" (opens the app: a late start asks what to do
  with the time) and "Snooze 10 Min", which writes `blockId → until` into
  `SharedPreferences` ("timer_nudge") and re-aims the task alarm. Sound:
  the still-active one.

#### The planning as a stretch of time

**Asked: a block in the plan.** `UserSetup.planningDuration` (15 min, a
`EtaDurationPicker` on the "Planungsphasen" page, 0 = none) and
`planningItems`: `setup:planning` "Tagesplanung" daily at its hour,
`setup:planning-weekly` "Wochenplanung" on its weekday — no category,
`ItemRole.PLANNING`, **owned by the settings** (`SETTINGS_OWNED_KEYS`), so a
saved hour moves them. `SetupRepository.syncPlanningItems` lays them down for
a setup stored before they existed, on every app start (`RootViewModel`).

- **Not announced** (`eventsOf` skips START for the role) — the planning alarm
  rings. **Not reported** by the Überschneidung box (`conflictsOf` skips the
  role): the evening's free time at the same hour is how the evening goes.
  Neutral to the Pausenchecker.
- **Ticked by itself** when the evening's reevaluation loads the day
  (`ReevaluationService.blocksOf`): it is what is happening, and asks nothing.
- Off in the tutorial's practice setup.

#### Container-Tasks

**Asked: standing tasks only; the ToDos pay, the container does not; the pool
is the week list, with a way to fill it.** `Item.containerKind`
(`ContainerKind.TODOS` "ToDos" / `FREE` "Frei"), carried in
`ItemExtras.container` and asked by `ContainerRow` in the Extras box of a
standing task. `domain/planning/Containers.kt` holds the rules.

- **A "ToDos" container is filled with ToDos that become blocks inside it**:
  `ContainerRepository.assign` makes a `PlannedBlock` with `containerId`, laid
  out one after the other from the container's start, journeys first
  (`layoutInside`), and moves the card to `Stage.DAY`. So the ToDo is ticked in
  "Heute anstehend", harvested, listed in the Erfolgsliste and asked about in
  the evening **as any block**, without a line of its own.
- **`PlannedBlock.overlaps` ignores a container and what is inside it** — the
  one exception, and it is what keeps placement, the conflict box and the
  relief arithmetic quiet about them.
- **What is offered** (`containerCandidates`): concretized ToDos of the
  revolver's pool (week list, Ultra-High of the Sammelliste), unlocked, whose
  span — duration, journeys, break — fits what is left (`containerRemaining`).
  One priority at a time (`containerTiers`), the highest first, `‹` `›` to
  switch. "Wochenliste füllen" in the dialog is the shortcut (asked).
  "Leer lassen" only when nothing at all is offered.
- **A container pays nothing** (`yieldOf` → 0 for `TODOS`) and is neutral to
  the Pausenchecker; its ToDos pay as they always would.
- **Not done in the evening → back to the week list** (`DayClosingService
  .discard` for a block with `containerId`), and **no cancellation charge**
  (`cancellationCharged`): the container held the time.
- **"Frei"**: `ContainerFill.description` and optional `ContainerStep`s, with
  Routine-Modus (`routine`) showing one step at a time. Ticked in
  `ContainerDetailDialog`, opened by a tap on the row in "Heute anstehend"
  (through the routine tap). The steps are not asked about in the evening.
- **The gate**: `PlannerUiState.unfilled` — an open container of the day
  without a `ContainerFill` — greys "Bestätigen" on tomorrow's planner and
  `confirm()` refuses. `ContainerBar` above the footer lists the day's
  containers with "Füllen" / "Ändern"; the block's edit window has
  "Container füllen". Today's planner shows the bar and does not gate.
- **In the planner the ToDos inside are not blocks** but the container's
  lines (`drawnSteps` / `drawnChecked`, synthesised `Subtask`s keyed by the
  container's item); the real `subtasks` still go to `BlockEditDialog`.

**Known limits.** Calling the container off, or "Ganzen Tag absagen", leaves
the ToDos inside it standing. A container moved (flexible) does not take its
ToDos along. The week timetable draws them beside their container.

#### The Regelwerk's cycle and comments

- **`Rule.evaluationEvery` / `evaluationUnit`** (asked: N days / weeks /
  months), in `RuleEditDialog`. `nextEvaluation`: one period after the last
  evaluation given, or after the rule was written; `evaluationDue` on or
  after it.
- **`SubjectComment`** (`subject_comments`: `subject` RULE / CONTRACT,
  `subjectId` plain, `date`, `text`, `evaluation`). `RuleRepository
  .comment` / `deleteComment`; deleting a rule deletes its comments.
- **The Regelwerk tab**: an unfolded rule shows its cycle and when it is due,
  the last five comments, and "Feedback anhängen" (`RuleFeedbackDialog`) —
  counted as the evaluation unless unticked, which starts the next cycle.
- **The journal page** (`CommentsStep`, under the questions): a field per rule
  (Regelwerk on) and per running contract (Verträge on), due rules first and
  said so. Written with the settlement (`saveComments`); a due rule's comment
  is its evaluation. Not in the tutorial.

**Verified by the compiler, the suite (803; 9 in `Step60Test`),
`assembleRelease`, `lint` and the schema against `43.json`.** Nobody has seen
any of it — the side-by-side columns and the drop preview least of all, and
whether the nudge's snooze arrives from a notification can only be judged on
the phone.

#### A second round the same day: sub-settings set in

**What a ticked extra asks further is indented** (`SubSettings` in
`ItemAttributes.kt`): past the checkbox, with a thin line down its left edge, so
it reads as part of the option above. Used by every extra that has more to
ask — the margins' length, deadline, pomodoro, reminder, colour, Mengen-Inkrement
(the Zielanzahl one level further), container kind — and nested in the
Timer-Task: buffer and "Zielzeit" in under it, the Zielzeit's fields in under
that (`TimerDetails`, `GrowthDetails`). A new extra with sub-settings uses it.
