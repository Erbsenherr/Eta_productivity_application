---
paths:
  - "app/src/**/data/local/**"
  - "app/schemas/**"
  - "app/src/**/domain/model/**"
---

### The database and its migrations

**Version 43.** When changing an entity, diff the hand-written SQL against the
matching `app/schemas/…/N.json`: Room validates at open time and a mismatch is a
runtime crash, not a compile error. A new *enum value* needs no migration at all —
Room stores enums by name in a TEXT column.

| version (each `MIGRATION_<from>_<to>`) | adds |
| --- | --- |
| 1→2 | `user_setup` |
| 2→3 | recreates it **empty**: the lunch answer moved into the work one and the old row could not be converted, since where the break sits inside the working day simply is not in it |
| 3→4 | `contracts`, `journal_entries` |
| 4→5 | `items.role` |
| 5→6 | the two `note` columns |
| 6→7 | the holiday tables |
| 7→8 | `day_plans.settledAt` |
| 8→9 | the unique index on `planned_blocks(itemId, date)`, after clearing the duplicates it would otherwise choke on |
| 9→10 | `items.weekStartedOn` |
| 10→11 | `user_setup.inflationDay` |
| 11→12 | `user_setup.wakeAlarm`, defaulted to 0 — nobody who has been using the app agreed to be woken by it |
| 12→13 | `travelBefore` / `breakAfter` on both tables, `items.endSound` (`NOT NULL DEFAULT 0`), `contracts.editedAt` |
| 13→14 | `returnAfter` on both tables, `planned_blocks.forceMajeure`, `user_setup.cancellationPenaltyPerHour` (`REAL NOT NULL DEFAULT 1.0`, the rate just agreed) |
| 14→15 | the two Google-Calendar tables |
| 15→16 | `reminders`, the three pomodoro columns on blocks, `user_setup.stillActiveReminder` (0) / `stillActivePerDay` (3) |
| 16→17 | the Extras columns on `items` (pomodoro default, `reminderLeadHours` / `reminderMessage`, the five growth fields, `growthDynamic NOT NULL DEFAULT 0`), `reminders.itemId` / `blockId`, the `conflict_dismissals` table |
| 17→18 | `subtasks` and `subtask_checks` — see *Step 23*. Nothing on `items`: a card with no steps is a group with an empty list |
| 18→19 | `items.growthEvery` (1) / `growthProgress` (0), and the Mengen-Inkrement: `quantity`, `quantityStart`, `quantityIncrement`, `quantityTarget` nullable, `quantityEvery` (1) / `quantityProgress` (0) — see *Step 24* |
| 20→21 | `user_setup.weekendNight` (`TEXT`, nullable): the weekend's own night as one encoded `NightTimes`, null for everyone who upgrades — see *Step 32* |
| 21→22 | `user_setup.weekendDays` (`TEXT NOT NULL DEFAULT 'SATURDAY,SUNDAY'`, weekday names in week order), `items.repeatUntil` and `contracts.probationKeptSince` (both `TEXT`, nullable, ISO dates) — see *Step 33* |
| 22→23 | `items.routineMode` (`INTEGER NOT NULL DEFAULT 0`); the questionnaire's morning rows get it switched on, and those still named "Morgenzeit" are renamed "Morgenroutine" — see *Step 34* |
| 23→24 | `rewards` and `reward_tasks` (`rewardId` cascades, `itemId` is a plain column on purpose), `user_setup.pointsSystem` (`INTEGER NOT NULL DEFAULT 1`) — see *Step 35* |
| 24→25 | `user_setup.growthTasks` / `contracts` / `rewards` (`INTEGER NOT NULL DEFAULT 1` — on for whoever upgrades, off for a new setup), and every waiting ToDo's `targetDate` moved a week earlier, the column having become the unlock day — see *Step 36* |
| 25→26 | `planned_blocks.flexible` (`INTEGER NOT NULL DEFAULT 0`) — see *"Flexibel"* in `day-planner.md` |
| 26→27 | `user_setup.unplannedPenalty` (`INTEGER NOT NULL DEFAULT 1`) and `unplannedPenaltyPerHour` (`REAL NOT NULL DEFAULT 1.5`) — the charge for unplanned time as it stood while it was a constant; see *Step 38* |
| 27→28 | `user_setup.allowPrioritySkip` and `allowTodoBesideWeek` (`INTEGER NOT NULL DEFAULT 0`) — the Flexibilität switches, off for whoever upgrades as well; see *Step 39* |
| 28→29 | `user_setup.nightsByDay` (`TEXT`, nullable: a night per weekday), `breakChecker` (`INTEGER NOT NULL DEFAULT 1`), `breakPerTwoHours` (900) and `breakMaxStretch` (10800, both seconds), and the tables `night_overrides` (keyed by the date a night ends on) and `planner_dismissals` (`date`, `kind`) — see *Step 40* |
| 29→30 | `items.timerTask` (`INTEGER NOT NULL DEFAULT 0`, set to 1 for every growth task) and `timerBuffer`; `planned_blocks.timerGoal` / `timerWorked` / `timerRunningSince`, all nullable; `user_setup.allowPartialTimerGrowth` (0) — see *Step 42* |
| 30→31 | the tables `sleep_logs` (keyed by the day an answer is about) and `notes`; `planned_blocks.timerExtension`, `originalStart`, `originalDuration`, `quantityDone`, all nullable; `user_setup.statistics` (1), `statsHidden` (`TEXT NOT NULL DEFAULT ''`) and `notes` (0) — see *Step 43* |
| 31→32 | `items.color` (`INTEGER`, nullable: a colour of the task's own, null being its category's) — see *Step 46* |
| 32→33 | the table `streaks`; `user_setup.streaks` (`INTEGER NOT NULL DEFAULT 0`) and `punctualTolerance` (`INTEGER NOT NULL DEFAULT 5`); `sleep_logs.tolerance` (`INTEGER`, nullable) — see *Step 48* |
| 33→34 | the item's timer, growth and quantity columns of the same names on `subtasks` (`timerTask`, `growthEvery`, `growthProgress`, `quantityEvery`, `quantityProgress` `NOT NULL` with the item's defaults, the rest nullable) and the table `subtask_timers` — see *Step 49* |
| 34→35 | `rewards.once` (`INTEGER NOT NULL DEFAULT 0`), `condition`, `dueAt`, `achievedAt`, `expiredAt` (nullable); `user_setup.weekendPlanning` (0); every `setup:bedprep` row gets `routineMode` on, and those still named "Bettfertig machen" become "Abendroutine" — see *Step 52* |
| 35→36 | the table `rules` (the Regelwerk); `user_setup.rulebook` (`INTEGER NOT NULL DEFAULT 0`) — see *Step 53* |
| 36→37 | `items.ultraHigh` (`INTEGER NOT NULL DEFAULT 0`) — see *Step 54* |
| 37→38 | `planned_blocks.endedEarly` (`INTEGER NOT NULL DEFAULT 0`), `items.timerMalusBase` (`INTEGER`, nullable seconds) — see *Step 55* |
| 38→39 | the table `stopwatch_times` — see *Step 56* |
| 39→40 | `rules.exception` / `consequence` (`TEXT`, nullable), `consequenceOnFreeTime` (`INTEGER NOT NULL DEFAULT 0`), the table `rule_breaches` — see *Step 57* |
| 40→41 | `user_setup.balancing` (`TEXT NOT NULL DEFAULT ''`) — see *Step 58* |
| 41→42 | `sleep_logs.bedAt` / `bedDue` / `bedTolerance` (`INTEGER`, nullable), `planned_blocks.committedAt` (`INTEGER`) / `committedSettledOn` (`TEXT`), nullable — see *Step 59* |
| 42→43 | `user_setup.planningDuration` (`INTEGER NOT NULL DEFAULT 900`), `rules.evaluationEvery` (`INTEGER`) / `evaluationUnit` (`TEXT`), `items.containerKind` (`TEXT`), `planned_blocks.containerId` (`TEXT`), the tables `container_fills`, `container_steps` (index on `blockId`) and `subject_comments` (index on `subjectId`) — see *Step 60* |
| 19→20 | `user_setup.taskAnnouncement` (`TEXT NOT NULL DEFAULT 'SOUND'`, an enum by name) and `speakNotes` (0) — see *Reading a task's name aloud* |

`items.endSound` defaults to 0 for existing rows on purpose: the setup's frame —
Morgenzeit, Pause, Freizeit — would otherwise start chiming all day, and nobody
agreed to that by upgrading.

