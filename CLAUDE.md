# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

Eta is a productivity app: a smart to-do list / week planner with a reward-points
system. `Eta_doc/` holds the German concept documents and is the **source of truth
for behaviour** — `Konzept.md` is the root, the rest hang off it. Read the relevant
doc before implementing a feature; the point values, timeouts and phase mechanics
are all specified there and are easy to get subtly wrong.
`Eta_doc/Paint Draft Dayplanner.png` is the layout sketch for the day planner.

**The app was called ERIK** (project `ERIK_Iteration_2`) until it was renamed to
Eta. Three things keep the old name on purpose, and must not be "finished":

- **`applicationId = "com.example.erik_iteration_2"`**, while the `namespace` and
  the Kotlin package are `com.example.eta`. Android identifies the installed app
  by the id; a new one would install as a second, empty app beside the old one,
  and the Google Calendar OAuth client is registered for that package name.
- **`EtaDatabase.NAME = "erik.db"`** — the file on the phone, and the entry name
  inside every backup zip made so far.
- The repository folder `Erik_2` and the old `erik-debug-…` APKs in `dist/`. The
  GitHub repository was `ERIK_It2` until it was renamed to
  `Eta_productivity_application`; the old address only redirects.

## Build

The Gradle wrapper needs a JDK, and `JAVA_HOME` is not set globally on this
machine. AGP also needs the SDK: opening the project in Android Studio writes a
`local.properties` with `sdk.dir`, which is untracked and easily absent on a fresh
clone — without it the build fails at *configuration* time with "SDK location not
found", which reads like a project fault and is not one. Either open the project
once, or hand both in:

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
$env:ANDROID_HOME = "C:\Users\paul_\AppData\Local\Android\Sdk"
```

- Build: `.\gradlew.bat assembleDebug`
- Unit tests: `.\gradlew.bat testDebugUnitTest`
- Single test class: `.\gradlew.bat testDebugUnitTest --tests "*.YieldTest"`
- Lint: `.\gradlew.bat lint`

Test results land in `app/build/test-results/testDebugUnitTest/*.xml`; the Gradle
console does not print the pass count. **`lint` is green** — no errors, only
warnings and hints — since step 18, when every `notify` started going through
`postNotification` in `alarm/EtaSound.kt`, which checks the permission
explicitly. A new error is therefore yours; findings live in
`app/build/reports/lint-results-debug.xml`.

**Almost nothing in this app has been seen running by whoever wrote it.** The
user tests on an emulator and on the phone themselves, and has said so plainly:
**do not install on, drive or otherwise touch the emulator unless asked to** —
no `adb install`, no `am force-stop`, no `input tap`. An install over the running
app and a force-stop land in the middle of whatever they are testing. It was
used once, to find and confirm the settings crash of step 44 (the crash buffer,
`adb logcat -b crash -d`, named the line); that is the whole of what has been
seen: the settings tab opens, its Design and Navigation pages draw, and the menu
keeps its scroll position. Everything else is still verified by compilation, the unit suite (804 tests
as of step 61), `assembleRelease` and `lint` — and the sounds not at all: channel
setup, stream choice and whether an alarm really fires can only be judged on
hardware. Assume that of every screen, colour and sound described below unless it
says otherwise, and check them on the phone before trusting them.

### An APK in `dist/` at the end of every session

**Every session that changed code ends with a fresh APK in `dist/`**, without being
asked — it is how the user gets the work onto the phone. Once the suite,
`assembleRelease` and `lint` are green:

```powershell
$stamp = .\tools\build-apk.ps1    # builds with that stamp, signs into dist\, prints it
```

The script builds the release with `-PetaStamp=<stamp>` — the build's
`versionName`, from which its `versionCode` is worked out — and signs it into
`dist\eta-release-<stamp>.apk`. **Build through the script**, not with a bare
`assembleRelease` and apksigner: without the stamp handed in, the APK's version
and its file name disagree, and the app's update check compares against the
version. See *Step 50*.

- **The release build, signed with the debug keystore.** `assembleRelease` leaves
  `app-release-unsigned.apk`, which a phone refuses; there is no release signing
  config in the build. Every APK in `dist/` so far carries the debug key, and it
  has to stay that one: Android only installs an update over an app signed with
  the same key, so another key means uninstalling first — and losing the database.
  The Google Calendar grant is matched against that key's SHA-1 as well.
- The name is `eta-release-<stamp>.apk`, the stamp `yyyy-MM-dd-HHmm`; the `.idsig` beside it is
  apksigner's and can be ignored. Old APKs stay — `dist/` is the history.
- Say in the closing message which file it is. A session that only touched
  documentation builds none.

### …and patch notes

**Every session that changed something a user can see also writes a file into
`patchnotes/`**, without being asked: `patchnotes/<date>-<time>.md`, the same stamp
the APK carries, written after signing so the two match. It is also the text of
the session's GitHub release, which the app's "App-Update" page shows. It is **for the people
using the app** — the user hands it to their testers — so it is in German, says what
changed and where to find it, and leaves out everything about how it was built.
Sections as they apply: *Neu*, *Geändert*, *Behoben*, *Gut zu wissen*.

**Do not read `patchnotes/` for context.** Nothing in it is a source of truth: the
rules live in `Eta_doc/` and `.claude/rules/`, and the notes are a retelling for
another audience. Write the new file and leave the old ones alone.

### …and a push

**Every session that changed something ends with a commit pushed to `main`**, without
being asked, unless the user says otherwise for that session — after the APK, as
the very last step. One commit for the session, with a message that says what
changed; documentation-only sessions push too.

- **Commit on `main` directly.** This is a one-person repository with no branches,
  and switching branches is not harmless here: `git switch` to a commit that still
  tracked `local.properties` and `dist/` overwrote the ignored copies on disk, and
  the merge back then deleted them — the build broke with "SDK location not found"
  and eight APKs were gone until restored from history.
- `dist/`, `build/` and `local.properties` are ignored, so the APK itself is never
  pushed. Look at `git status` before committing all the same.

### …and a release

**Every session that built an APK publishes it as a GitHub release**, after the
push, as the very last step: `.\tools\publish-release.ps1 $stamp`. The tag is the
stamp, the text the patch notes, the APK attached — this is where the app's
"App-Update" button finds it. The APK goes into the release, **never into git**.
Needs `gh`, signed in as `Erbsenherr` (`gh auth status`). See *Step 50*.

## Toolchain notes that will bite you

- **AGP 9 uses built-in Kotlin.** There is no `kotlin-android` plugin in the build.
  It rejects the `kotlin.sourceSets` DSL, which KSP still uses, so
  `android.disallowKotlinSourceSets=false` is set in `gradle.properties`. Remove it
  once KSP moves to `android.sourceSets`.
- **Room 3 (`androidx.room3`), not Room 2.** The API differs from every Room tutorial:
  - `@ColumnTypeConverter` / `@ColumnTypeConverters` — *not* `@TypeConverter`.
  - `@Relation(parentColumns = ["x"], entityColumns = ["y"])` takes **arrays**.
  - A wrong Room 3 import surfaces as the useless
    `[MissingType]: Element '...' references a type that is not present`.
    Temporarily removing `@ColumnTypeConverters` makes Room emit the real error.
  - Inspect the real API rather than guessing:
    `javap -cp <room3-common jar> androidx.room3.Relation`.
- **Computed properties on entities need `@get:Ignore`**, or Room treats them as
  columns and fails with "must have a usable public constructor".
- `kotlin.time.Instant` is still experimental in Kotlin 2.2.10; the project opts in
  globally via `freeCompilerArgs` in `app/build.gradle.kts`.
- **Incremental compilation hides errors in files it does not revisit.** A broken
  `OnSetupChange` usage compiled green three times and only surfaced on
  `assembleRelease`, which compiles from scratch. When a change touches a shared
  type, check it with `compileDebugKotlin --rerun-tasks` or a release build before
  believing the green.
- **Do not declare a callback as `(T.() -> R) -> Unit`** where the rest of the
  code uses the plain `(T) -> R` shape. One such parameter in `SettingsScreen`
  made every `onChange { it.copy(…) }` in `SetupSteps.kt` fail with the
  unhelpful "Unresolved reference 'it'", pointing at the innocent file.
- **A new schema version can fail its first full build** with KSP's
  `JsonDecodingException: Expected start of the object '{', but had 'EOF'`: the
  debug and the release KSP task both export `schemas/…/N.json`, and run in one
  Gradle invocation one can read the file while the other is still writing it.
  Nothing is wrong with the code — run the tests first and the release build after.
- **A property a coroutine in `init` writes to must be declared above `init`.**
  `viewModelScope.launch` runs on the main thread *at once*, up to its first real
  suspension — and a Room query can answer without suspending. The write then
  happens while the class is still being constructed, when everything declared
  further down is still null. `SettingsViewModel` crashed the settings tab on
  opening that way (`_openDays`, declared a hundred lines under the `init` that
  set it); it compiles clean and no unit test sees it.
- **Core library desugaring is required**, not optional: `kotlinx-datetime` resolves
  to `java.time`, which `minSdk 24` does not have. Without it the app compiles fine
  and crashes on Android 7/8 at runtime.

### Compose traps, each earned the hard way

- **Nothing may be read from the enclosing composition inside a `pointerInput`
  lambda.** `Modifier.pointerInput(keys)` does not restart its block on
  recomposition, so the lambdas keep whatever they closed over at launch time.
  State goes through its `State` object, callbacks through `rememberUpdatedState`,
  and identity through a value that cannot go stale — which is why `move` takes a
  block **id** and looks the row up itself. This cost a moved block snapping back
  (step 11) and then a drag silently writing back a pre-edit row, deleting its
  margins (step 12). Every gesture since — long-press, drag-to-reorder, the
  pomodoro long press — obeys it.
- **A list of cards with state needs `key(item.id)`.** A plain `forEach` gives
  every `remember` a *slot*, not an identity, so deleting a card moved its
  neighbour into the slot with the "Wirklich?" already armed (step 14).
- **`contentDescription` inside a `semantics { … }` lambda is the receiver's own
  extension property, whose getter throws.** A parameter of that name assigned to
  itself compiles clean and crashes at runtime; call it `label`.
- **`androidx.compose.material:material` (Material 1) is on the *debug* classpath**
  because `ui-tooling` needs it for previews, so a stray
  `import androidx.compose.material.*` compiles in debug and breaks only in
  release. Run `assembleRelease` before trusting a UI change. M3 is gone entirely,
  so those imports fail immediately.

## Architecture

### Layers

`domain/` is pure Kotlin and holds the rules worth testing without a database.
`data/local/` has the Room DAOs, `data/repository/` the repositories, and
`di/AppContainer.kt` wires them manually — no DI framework, since the graph is
small and it keeps another annotation processor out of the build. **There can be
two containers**: the tutorial builds a second one over an in-memory database
(`sandbox = true`) and runs the app's own screens on it, which is how it never
touches the user's data — see *Step 38*. Every repository, service and view model
therefore takes its `clock` from the container rather than reading `Clock.System`. The model
classes carry Room annotations directly rather than having entity classes plus
mappers: `Konzept.md` asks for the simplest thing that works, and mappers would
cost ~250 lines for no current benefit.

### Model: definition vs. occurrence

The central split, and the thing to understand first:

- **`Item`** is the *definition* of a card — ToDo, Deadline, Recurring or Spend.
  It says what a thing is, never when it happens.
- **`PlannedBlock`** is one *occurrence* of an item on one day, and is what the
  user actually checks off. A weekly recurring item produces one block per week,
  each with its own completion and its own yield. Without this split, recurring
  tasks cannot work, since one row cannot hold many completions.
- **`DayPlan`** holds only the confirmation state of a day.

`BlockOrigin` on a block (`RECURRING` / `DRAGGED` / `CALENDAR_IMPORT`) drives the
day-planner visuals the draft calls for: square corners and immovable for recurring
and imported blocks, rounded and draggable for ToDos. One recurring occurrence can
be made draggable by hand (`PlannedBlock.flexible`); `isMovable` asks whether a block
can be dragged, `isHandPlaced` whether the user put it there — see *"Flexibel"* in
`day-planner.md`.

**`ScheduleMaintenance.topUp` keeps the schedule laid down ahead of today**, and
something has to call it: it runs on every app start, at the top of both planning
phases, on leaving every flow, and after every growth increment or edit to a
standing task. Before it existed, only the setup materialized anything — a
fortnight — so two weeks after the questionnaire the planner, the free-hour maths
and the "now" box all went empty with no error to explain it. Expansion is cheap
and idempotent, so call it more often rather than less.

`domain/recurrence/RecurrenceExpansion.kt` turns definitions into blocks.
`expandRecurring` is **idempotent** — it takes the already-materialized item/date
pairs and skips them. A definition missing its start time or duration is skipped,
never guessed at, which is what makes a bare recurring note inert by construction
rather than by a guard someone has to remember.

**What that idempotence does *not* buy:** a block the user deleted is no longer
among the materialized pairs, so expanding a range that still covers its date
creates it again. Ranges run forward from today, which is why a deleted *past*
occurrence stays deleted — but deleting a **future** block is not a way to
suppress an occurrence. Anything that needs to suppress one durably has to be
consulted by expansion itself (see *Vacation mode*), or to set `discardedAt`, so
the row stays and expansion leaves it alone.

`RecurrenceRule.Daily` is the one rule without a weekday. It exists because the
setup questionnaire's daily routines would otherwise need seven definitions each.

### One occurrence per item per day, enforced

`planned_blocks` carries a **unique index on (itemId, date)**, and materialization
inserts with `IGNORE` rather than upserting. This is not belt and braces — it is
the only thing that makes the invariant true. `materializeRecurring` reads what
exists, works out what is missing, then writes; two overlapping runs both read
"nothing there" and both wrote, and with a random-UUID primary key two rows for
one item on one day were perfectly legal. Finishing the questionnaire used to
start three materializations within milliseconds, so every recurring task appeared
three times — and when the writes happened to land first it looked fine, which is
why it read as random.

### Closing a day

A block has three states, not two: completed (`completedAt`), consciously dropped
(`discardedAt`), and still open. The third field matters — without it the evening
reevaluation would keep re-asking about occurrences the user already dismissed.

`DayClosingService` settles a day. Dropping a block applies `consequenceOf(item)`:

- **ToDo** → back to `Stage.COLLECTION`, and `enteredCollectionAt` is *kept*, not
  reset. A ToDo repeatedly planned and dropped is precisely what the Sperrliste is
  for; resetting the clock would make the ban evadable by planning something once a
  month and abandoning it.
- **Recurring** → the caller asks whether to catch up. `makeUp()` then creates
  `Item.newMakeUpTodo`: named "Nachholen von …", priority `MUST` ("Muss geschehen"),
  category, duration and margins inherited, **no target date** so it can be planned
  at once. It skips the Sperrliste check on purpose — it follows from a commitment
  the user still holds. Idempotent via `PlannedBlock.makeUpItemId`. From there it
  is an ordinary ToDo, so completing it reaches the Erfolgsliste with no special
  handling.
- **Deadline / Spend** → nothing further.

A null `targetDate` means "available immediately" — use `Item.isAvailableOn(date)`
rather than comparing against `availableFrom` directly. Since step 36 `targetDate`
*is* the unlock day ("Freigeschaltet ab"), no longer a day aimed at — see *Step 36*.

### Erfolgsliste comes from blocks, not from `Stage.DONE`

A recurring item is never retired, so it can never reach `Stage.DONE` — checking
one off would otherwise delete it forever. The Erfolgsliste is therefore the view
over *completed blocks* (`observeErfolgsliste`), which is also what gives it the
"Name, Datum und Uhrzeit" the docs ask for: name from the item, date and time from
the block. **Standing tasks are excluded since step 23**, at the user's request: a
list filling up with Morgenroutine, Pause and Freizeit every day is one nobody reads. `Stage.DONE` still retires one-shot ToDos so they leave the active
lists — `ItemRepository.retireCompletedTodos` runs at settlement, the moment a day
is accounted for. Nothing used to set that stage at all.

### The six lists are five stages

`Stage` has `COLLECTION`, `LOCKED`, `WEEK`, `DAY`, `DONE`. The sixth list from
`Konzept.md`, "Liste für Morgen", is **not** a stage — it is the view of tomorrow's
blocks when that `DayPlan` is confirmed. Long-pressing clears `confirmedAt`, which
reopens editing and brings the revolver back out.

### Points

The **balance is a ledger sum**, not a stored number: `PointsTransaction` rows are
summed by `PointsDao.observeBalance()`. Weekly inflation, contract payouts and
spends therefore stay auditable instead of overwriting one another, and a manual
correction (`PointsReason.MANUAL`, from a long press on `PointsBox`, positive or
negative with a note) is a row like any other.

Checking a task off does **not** credit points. Per `Tägliche Reevaluation.md` the
harvest happens in the evening, so the dashboard shows the balance alongside
today's *pending* yield, labelled as not yet credited. **`ReevaluationService` is
the only thing that writes `HARVEST` rows**, `harvestLate` included — see *Step 22*.
It is also the only thing that fills a Belohn-o-mat reward, from the same blocks —
see *Step 35*.

**The points system can be put out of sight** (`UserSetup.pointsSystem`), which
hides every figure and books everything exactly as before. A screen that shows a
figure in points reads `LocalPointsVisible` — see *Step 35*. It is one of four
"Advanced Features" — **the points on for a new setup since step 38, the other
three off**; Timer-Tasks (the Growth-Tasks until step 42), Verträge and the
Belohn-o-mat are the others and are read through `LocalFeatures` — see *Step 36*.

`yieldOf(item, block)` in `domain/reward/Yield.kt` is the single place points are
computed. It keys off the block, bills `actualDuration` when the user corrected it
and `plannedDuration` otherwise, and never sees the margins. `yieldOf(category,
duration)` is the same arithmetic without a block, for a screen that has to show
what an answer would be worth. `plannedYield` is the day's forecast — every block
not called off, done or not — shown as "geplant" in `PointsBox` and as "Prognose"
in the planner header, where a rate is chosen. `formatSignedPoints` is the one
place a points *change* gets its sign; a negative harvest once printed as a green
"+-5".

Category multipliers: Fokus 1.0, Nebenbei 0.5, **Achtsam 1.0** (the docs have a
copy-paste error here; 1.0 is the confirmed value). **Since step 58 these and
every other point value are defaults** that the debug page's Punkte-Balancing
can tune (`BalanceKey`, `Balancing`) — see *Step 58*. Imported calendar events pay
per *full* hour and ignore the category.

### `ItemRole`: what a block is *for*

`Item.role` is a nullable, closed enum saying what part an item plays in the day —
`FREE_TIME`, `BED_PREP`, `MORNING`, `BREAK`, `WORK`, `MEAL`, `HOUSEKEEPING`,
`SPORT`, `MINDFULNESS`. The setup stamps it on everything it generates.

It exists because rules have to **recognise a kind of block**, and identity is the
wrong handle for that. Free time used to be found by the literal id
`setup:freetime`, so retiring or replacing that one row silently switched the
forfeit payout off, and a free-time block made by hand was never recognised at
all. `Belohnungssystem.md` says "des *Freizeit* (o.ä.) Punktes" — the "o.ä." was
always describing a category.

Deliberately **not** free-form tags: this is the app's own vocabulary, needed so
its rules can fire. `Category` (Fokus/Nebenbei/Achtsam) is the classification the
user makes. `SETUP_ITEM_ID_PREFIX` does only what it was for — idempotent
regeneration.

**Known limit:** nothing lets the user *set* a role. A block they create by hand
carries none, so it counts as neither free time nor anything else. The block edit
dialog is where that belongs when it matters.

## Where the rest of the documentation lives

This file holds only what every task needs. Everything about one subject sits in
`.claude/rules/`, each file carrying a `paths:` header so it loads by itself when
a matching source file is touched. **If a task concerns a subject below and its
file has not loaded, read it before changing anything** — the globs are a
convenience, not a guarantee. A cross-reference like "see *The Heute tab*" or
"see *Step 23*" names a section heading in one of these files.

| file in `.claude/rules/` | sections it holds |
| --- | --- |
| `setup.md` | *The setup questionnaire* · *Step 32*: page order, "Überspringen", the weekend night (`NightTimes`), which days the weekend is (`weekendDays`), a bedtime after midnight, defaults that do not collide |
| `database.md` | *The database and its migrations* — the version and the migration table |
| `contracts.md` | *Contracts and the evening settlement*, *Breaking a contract without giving it up (step 17)* — with the two kept weeks that put it back into force (step 33) —, *Contracts can be changed once (step 11)* |
| `lists.md` | *The "Smart toDos" (Listen) tab* |
| `streak-reevaluation.md` | *The streak, and what keeps a day honest*, *Reevaluation: every block answered before moving on* |
| `alarms.md` | *The planning alarm, and why one can be silent*, *Android 17 silences a sound played from the background (step 61)* (`AudioHold`, `AudioHoldService`), *Sounds, and the alarms that announce a task*, *Reading a task's name aloud (step 28)*, *The wake alarm* |
| `week-planning.md` | *The weekly planning phase*, *The week list, and taking on new goals* |
| `day-planner.md` | *The day planner*, *A block that brings its own margins*, *The third revolver: Pause (step 29)* |
| `ui-foundation.md` | *UI: Foundation only*, *Navigation: tabs and flows* |
| `quickadd-attributes.md` | *Quick-Add, and what a bare note becomes*, *One attribute form, used everywhere* |
| `dashboard.md` | *Notes, priorities and the "now" box*, *The Heute tab* |
| `settings.md` | *The settings tab* — the menu and its pages (`SettingsPage`, `dirty`), backup and debug reset included |
| `google-calendar.md` | *Google Calendar, read-only (step 15)* — step 16's conflict answers included |
| `vacation.md` | *Vacation mode* |
| `steps-10-14.md` | *Step 10* (replanning today, cancelling is discarding), *Step 11*, *Step 12*, *Step 13* (the Rückweg, what a cancellation costs, Höhere Gewalt), *Step 14* |
| `step-18-standing-schedule.md` | *Step 18*: the standing schedule on the Listen tab, overlap warnings, Erinnerungen, the still-active question, Pomodoro |
| `step-19-24-growth.md` | *Step 19*: Growth-Tasks, dynamic time setting, the Growth-Tasks tab, the reminder extra · *Step 24*: growth to the second, update condition, Mengen-Inkrement |
| `step-20-22.md` | *Step 20* (a finished task gives its time back), *Step 21* (finishing a card early, the wastebasket), *Step 22* (pricing an early completion, deadlines, the block underneath) |
| `step-23-subtasks.md` | *Step 23*: subtasks, the builder, merging in the planner, the follow-up question, the drawn signature |
| `step-25-wochenschema.md` | *Step 25*: the Wochenschema |
| `step-26-small-ones.md` | *Step 26*: the hidden "Gruppieren" button, tap to unfold a name, free pomodoro phases, the red mark in the Wochenschema, "Nächster freier Slot" |
| `step-30-designs.md` | *Step 30*: designs (`AppDesign`: Eta, Legacy) and `Brightness`, `applyDesignToWindow`, the widget's colours · *The launch screen* |
| `step-33-small-ones.md` | *Step 33*: the long press in "Heute anstehend", holding "Absagen" for höhere Gewalt (`EtaHoldButton`), "Wiederholen bis" (`Item.repeatUntil`) |
| `step-34-routine.md` | *Step 34*: the Routine-Modus (`Item.routineMode`, `RoutineSteps`), the Morgenroutine and where its steps are edited, the Einstellungen tab last, and the multi-weekday steps bug (`matchedTo`) |
| `step-35-belohnomat.md` | *Step 35*: the Belohn-o-mat (`Reward`, `pourInto`, Aufgabenbindung, the evening's fill page, placeholder sounds), the points system out of sight (`UserSetup.pointsSystem`, `LocalPointsVisible`), the long press on three list headings |
| `step-36-advanced-features.md` | *Step 36*: Advanced Features (`LocalFeatures`, the four switches, applied at once), "Freigeschaltet ab" (`targetDate`'s new meaning, `collectionClockStart`, `EtaDatePickerDialog`), Abweichende Uhrzeiten (`rulesWithTimes`), the Sperrliste last, the free-time info button |
| `step-38-tutorial.md` | *Step 38*: the tutorial — a practice `AppContainer` over an in-memory database (`sandbox`, `TutorialSession`), the simulated day (`TutorialClock`, `LocalEtaClock`), the tutorials there are (`TutorialId`: Quickstart, Listen — offered once on the Listen tab —, Extras, Growth-Tasks, Verträge, Belohn-o-mat) and their scripts (`TEXT`/`TASK`/`FOLLOW`, `tutorialFacts`), the gates that keep a screen's buttons shut until their step (`TutorialGate`, `tutorialAllows`), the hooks in the real screens (`tutorialSpot`, `ReportToTutorial`), when it is shown (`TutorialStore`), and the two rules that came with it: the adjustable charge for unplanned time (`unplannedRate`) and Custom Spend needing a balance (`canSpend`) |
| `step-39-week-tab.md` | *Step 39*: the dashboard's own tabs (`DashboardPage`: Heute · Morgen · Woche, tapped), the week timetable (`ui/week/`, `WeekView` Aktuell / Generell, the lock, `standingBlocksOn`, `reschedule` → `rescheduleRows`, the two questions in `PendingReschedule`), a box held into an empty stretch (`TimelineDraft`, `onEmptyLongPress`) and the pinch (`pinchTarget`, `pinchedSpan`), the revolver that folds away (`RevolverFold`), the Flexibilität settings (`allowPrioritySkip`, `allowTodoBesideWeek`) and a priority tier passed by itself (`priorityTier(…, fits)`) |
| `step-40-nights-breaks.md` | *Step 40*: three ways of answering the nights (`NightMode`, `nightsByDay`, the weekend fixed to Friday and Saturday evening again), the advice about the sleep rhythm (`rhythmSpread`, `RHYTHM_ADVICE`), a long press on the shaded night (`onSleepLongPress`, `NightEditDialog`) — one night in the day planner (`NightOverride`, `NightService.overrideNight`, what moves with it), the weekday's standing night on the week timetable (`saveWeekdayNight`) — and the Pausenchecker (`checkBreaks`, `breakKind`, `PlannerWarning`, `PlannerDismissal`) |
| `step-41-overlap-kinds.md` | *Step 41*: something new on occupied time asks (`OverlapPrompt`, `PlacementSpan`, `fittedSpan`, `planRelief`, `removalFate`), one revolver — a box asks what it is (`NewEntryKindDialog`: Neues ToDo · Pause · Custom), and a note when a card is made |
| `step-42-timer-tasks.md` | *Step 42*: Timer-Tasks (`Item.timerTask`, `timerBuffer` inside `estimatedDuration`, `timerDuration`, `withBufferAdded`, `ItemExtras.timer`), the timer on the block (`TaskTimer.kt`: `timerGoal` / `timerWorked` / `timerRunningSince`, `timerPhase`, `timerSignals`, `workedInFull`), its buttons on the dashboard (`TimerControls`, the late start, ticking one off by hand), a Growth-Task as a Timer-Task with a "Zielzeit", and the "Ziele" tab |
| `step-43-sleep-stats-notes.md` | *Step 43*: getting up and going to bed (`SleepLog`, `sleepPrompts`, "Guten Morgen!" / "Gute Nacht!" in the "Gerade" box, the two half points in the settlement), a late timer that lengthens its block (`timerExtension`), what is stamped for the statistics (`originalStart` / `originalDuration`, `quantityDone`), the Statistiken tab (`StatRange`, `StatSection`, `overview`, `taskStats`, `PensumChart`) and the Notiz-Merger (`Note`, Taskify) |
| `step-44-clock-accent-navigation.md` | *Step 44*: a muted phone silences Eta (`isRingerMuted`), scroll positions that survive (`menuScroll`, `rememberSaveableStateHolder`), the morning alarm handed to the clock app (`ClockAppAlarms`, `clockAlarms`, `ClockApp`), an accent of one's own (`DesignChoice.accent`, `withAccent`), and names, icons or both in the tab bar (`TabStyle`, `EtaIcon`) |
| `step-46-setup-rhythm-audio.md` | *Step 46*: the setup rebuilt (`SetupPage`, the checklist, `CustomTask`, "Folgetag", `SetupWeekReview`), every other week (`ItemExtras.rhythm`, `RhythmField`, the hatching), a task's own colour (`Item.color`, `colorOf(item)`, the Wochenschema's bars), "Termine anzeigen" and the timetable on any seven days (`WeekTabViewModel(from)`, `weekAdjust`), and the audio modes (`AudioMode`) |
| `step-47-rewards-fixed-stats-look.md` | *Step 47*: a reward is made and deleted, never changed (no `RewardRepository.update`, a tap does nothing), and the Statistiken page's three grounds (`StatCard`, `StatTile`, `ShareBar`) |
| `step-48-streaks-tolerance.md` | *Step 48*: Streaks (`HabitStreak`, `streakOutcomes`, `seriesOutcome`, the evening's `Step.STREAKS`, the tab, `resumeSeries`), the Tagesabschluss-Serie as a streak, what counts as on time (`punctualTolerance`, `SleepLog.tolerance`), a breach that costs 10 (`CONTRACT_BREACH_PENALTY`), the sleep bonuses in the Belohn-o-mat (`SleepBonus`), "Menü umsortieren" (`tabOrder`, `orderTabs`, `reorderVisible`), ignoring every overlap at once, "Guten Morgen" ended by the routine (`morningDone`) |
| `step-49-routine-step-goals.md` | *Step 49*: a routine's steps as Timer-Tasks with "Zielzeit" and with a Mengen-Inkrement (`StepExtras`, `asItem` / `withItemFields`, `withStepExtras`, `StepFamily`, `SubtaskTimer` and `asBlock`, `StepTimerActions`, `stepTimerEntries`), and "Subtask von …" in the "Ziele" tab |
| `step-50-app-update.md` | *Step 50*: the build stamp (`-PetaStamp`, `versionCodeOf`, `tools/build-apk.ps1`), releases on GitHub (`tools/publish-release.ps1`), and the "App-Update" page (`UpdateService`, `UpdateViewModel`, `isNewer`) — the browser downloads, never Eta: Play Protect flags an app that does |
| `step-51-sounds-red.md` | *Step 51*: a sound per moment (`SoundEvent`, `SoundChoice`, `EtaSoundFile`, `EtaSound.play(SoundEvent)` / `uriOf` / `preview`, the fallback to the default, `SoundChoicesBox` on the Audio page, the wake alarm's own), and a negative balance in red by night (`EtaColors.alertRed`) |
| `step-52-evening-once-sound-groups.md` | *Step 52*: Alarme and Benachrichtigungen (`SoundGroup`, `GroupAudio`, `mayPlay`, `playbackVolume`, `AlarmStreamVolume`, `SoundGroupFields`, the "Benachrichtigungen" page), the Abendroutine (`SetupRoutine`, `saveRoutineSteps`), a routine ticked in "Heute anstehend" (`RoutineTickDialog`), one-off rewards (`Reward.once`, `achievedAt` / `expiredAt`, `RewardDueDialog`), unplanned hours in the planner (`unplannedMinutes`, `weekendPlanning`), the Termin (`BlockOrigin.APPOINTMENT`), "Ausnahmen, Sonderfälle" |
| `step-53-undo-kinds-rulebook.md` | *Step 53*: "Rückgängig" in the day planner (`PlanSnapshot`, `planRestore`, `undoable`, `forgetUndo`), a move onto occupied time asks (`MovePrompt`, `MoveDialog`), a routine's steps on a tap (`RoutineDetailDialog`), a routine's rest "Erledigt" / "Verfallen", one Quick-Add and the switch "Einmalig · Wiederkehrend" (`KindSwitch`, `Item.asKind`), notifications that replace one another (`clearEarlierNotifications`), the Regelwerk (`Rule`, `EtaTab.Rules`) |
| `step-54-fixes-ultra-high.md` | *Step 54*: the planning alarm past midnight (`planningWindowOpen`), "Anfahr-/Vorbereitungszeit", reordering steps (`key`), a start time in "Heute anstehend" always written (`BlockEditFeedback.Overlapping`), help for a block in a conflict (`blockConflict`, `ConflictHelp`), pulling forward from an empty "Gerade" (`offerPullForward`), Ultra-High (`Item.ultraHigh`) |
| `step-55-timer-malus.md` | *Step 55*: "Vorzeitig beenden" (`EarlyEndDialog`, `TimerActions.onEndEarly`, `PlannedBlock.endedEarly`), the malus and its recovery (`withEarlyEndMalus`, `recoveredFromMalus`, `advancedBySitting`, `Item.timerMalusBase`), the three-answer `TimerTickDialog` |
| `step-56-stopwatch.md` | *Step 56*: the stopwatch in "Gerade" (`StopwatchTime`, `StopwatchRepository`, `StopwatchActions`, `StopwatchLines`, the explanation once) and "Gestoppte Zeiten" in Statistiken (`stopwatchSummaries`, `StatSection.STOPWATCH`, `StopwatchEditDialog`) |
| `step-57-rule-breaches.md` | *Step 57*: a rule's Ausnahmesituation and Konsequenz (`RuleDraft`, `consequenceOnFreeTime`), "Regelverstoß melden" (`RuleBreach`, `ReportBreachButton`, `ReportBreachDialog`), the red box (`ConsequenceBox`), free time hatched red (`LocalFreeTimeConsequence`, `underConsequence`, `consequenceHatch`, the note), the morning's reminder (`rulesToWatch`, `WatchReminderBox`) |
| `step-58-review-balancing.md` | *Step 58*: the Wochenrückblick (`weekReview`, `accuracy`, `Trend`, `ReviewSources`, `Step.REVIEW`) and the Punkte-Balancing (`BalanceKey`, `Balancing.values`, `encodeBalancing`, `UserSetup.balancing`, Debug → Balancing → Punkte-Balancing) |
| `step-59-sleep-grading-commitments.md` | *Step 59*: "Stand setzen" in the "Ziele" tab (`withTimeSetTo`, `withQuantitySetTo`, `GrowthService.setStand`), graded points for getting up and going to bed (`sleepPoints`, `SleepLog.bedAt`, `wakePoints` / `bedPoints`, the two-hour evening), affirmations (`Mood`, `moodOf`, `dayReview`, `AffirmationBox`), and "Sich der Task verschreiben" (`committedAt`, `owedCommitments`, "Verzögerte Tasks", `DeferredTask`, `PointsReason.DEFERRED_TASK`) |
| `step-60-containers-lanes-cycles.md` | *Step 60*: Container-Tasks (`ContainerKind`, `containerId`, `ContainerRepository`, the planner's gate and `ContainerBar`), blocks side by side (`laneLayout`), a ToDo pulled at its edges (`resize`), the priority revolver cycled with "höhere Gewalt", "Ultra-High ToDo" from the box, the frame shown while dragging (`dropPreview`), margins as lines in "Heute anstehend", the planning as blocks (`planningDuration`, `ItemRole.PLANNING`), snoozes (planning alarm lengths, `TimerNudge`), a rule's evaluation cycle and comments on rules and contracts (`SubjectComment`) |
| `step-27-early-billing.md` | *Step 27*: what a task finished early is billed at — the question in the follow-up dialog, capped at twice the time used |

**When writing up a new round**, put each item into the file its subject belongs
to, or a new `step-N-….md` with its own `paths:` — and add it to this table.
Only something every task needs goes in this file.

## Confirmed design decisions

These came out of discussion with the user and are not all derivable from `Eta_doc`:

- **The Eta design is the default, and both designs follow the phone's dark mode**
  unless the user fixes them light or dark — one button in the Design card that
  steps through the three. Legacy is the same thing in indigo. See *Step 30*.
- **Eta may play through "Nicht stören"**, off by default — see *Sounds, and the
  alarms that announce a task*. **A phone on silent or vibrate silences it**
  (step 44), the wake alarm excepted. Since step 52 both are switches of
  their own for each of two groups, Alarme and Benachrichtigungen, each with
  a volume bound to the phone or constant — see *Step 52*.
- **An accent of the user's own, and icons in the tab bar**, both beside the
  design in `DesignStore` (step 44). See *Step 44*.
- **The strict rules are the default, and loosening one is a setting**
  (Flexibilität, step 39): skipping a priority tier by hand, and making a ToDo
  in the planner while the week list still holds one that could be planned.
  Both off for everyone, upgrades included. See *Step 39*.
- **A Timer-Task is worked, not ticked** (step 42): standing tasks only, billed
  at what its timer counted — pomodoro pauses and the buffer included, pauses by
  hand not — and a "Zielzeit" grows only after a sitting worked in full, unless
  Flexibilität says otherwise. See *Step 42*. **Ending one early costs 10 % of
  its time**, won back 2 % at a time by full sittings (step 55).
- **Getting up and going to bed on time pay half a point each, on the user's
  word**, booked with the evening's settlement — the bedtime's with the
  settlement of the day after (step 43). See *Step 43*. **Since step 59 it
  is graded**: within the tolerance in full, five minutes nothing, then −0.5
  per quarter begun up to two hours. See *Step 59*.
- **Breaking costs 10 points** (step 48): a slot contract answered "gebrochen",
  and a streak that goes out — the Tagesabschluss-Serie included, which runs
  as a streak while the Streaks feature is on. Off, no streak is counted at all.
  See *Step 48*.
- **UI: Compose Foundation only, no Material3.** The revolver, drag-and-drop timeline
  and custom card shapes fight Material components.
- **Persistence:** local Room only, but sync-friendly — UUID string keys and
  `updatedAt` on every row, so a sync layer can be added without a schema rewrite.
- **Google Calendar:** read-only, a step inside each planning phase rather than a
  screen. Overlapping imported events count **once** toward free time (interval
  merge) — `plannedMinutes` and `occupiedMinutesOfWeek` merge per day, and always did.
- **Sperrliste identity:** normalized name (trimmed, lowercased).
- **Spend covers both** Custom Spend and Custom Earn via a signed `pointsPerHour`.
  The neutral third entry, "Social", went with the second revolver in step 41 —
  an hour that neither earns nor costs is a Custom entry with its rate set to 0. The weekly
  "Soziale Interaktion" budget is **gone** as well (step 38): not asked, not
  shown, and `socialTimePerWeek` — the column stays — is read by nothing.
- **Something new put on occupied time is asked about, never slid** (step 41):
  "Dennoch setzen", "ToDo anpassen", "Plan anpassen". A block *moved* there
  still slides. See *Step 41*.
- **The questionnaire's framework blocks carry no category** and therefore no yield;
  "Arbeit / Uni" is the exception and counts as Fokus **for now** — the Listen tab is
  where that provisional choice gets corrected.
- The questionnaire asks for a **start time** wherever `Setup-Questionaire.md` only
  names a duration (Hausputz, Sport, Kochen). Without one, `expandRecurring` would skip
  the definition rather than guess.
- **The Mittagspause is not its own question**, contrary to `Setup-Questionaire.md`:
  asked separately it collided with the working day every time. Someone who answers
  "keine festen Zeiten" for work therefore gets no scheduled break.

## Build order

1. Data model · 2. Room persistence + list logic · 2b. Foundations design system ·
3. Dashboard · 4. Setup questionnaire · 5. Revolver day planner · 6. Contracts +
rewards · 6b. Weekly planning phase · 6c. Planning alarms + daily flow closed ·
6d. "Smart toDos" tab · 8. Settings tab · 9. Vacation mode · 10. Same-day replanning,
quick-add swipe + widget · 11–14. Four rounds of real use · 7/15. Google Calendar,
read-only (parked last at the user's request) · 16. Calendar's own first round ·
17. Breaking a contract without giving it up · 18–22. Five more rounds ·
23. Subtasks, groups and a drawn signature · 24. Growth to the second, update
condition, Mengen-Inkrement · 25. The Wochenschema · 26. Five conveniences and a
hidden button · 27. Billing a task finished early · 28. Task names read aloud ·
29. A Pause revolver in the day planner · 30. Designs to choose from, and a launch
screen · 31. Folds that are remembered, and a "Gerade" box as tall as its text ·
32. The questionnaire reordered, skippable pages and a weekend night ·
33. A weekend of one's own choosing, "Wiederholen bis", höhere Gewalt by holding,
and a broken contract's way back · 34. The Routine-Modus, and a morning that
is one · 35. The Belohn-o-mat, points out of sight, and three long presses ·
36. Advanced Features, "Freigeschaltet ab", and hours of their own · 37. "Flexibel" ·
38. The tutorial · 39. A dashboard with tabs, the week as a timetable, and
Flexibilität · 40. Nights changed by hand, a night per weekday, and the
Pausenchecker · 41. An overlap that is asked about, one revolver, and a note at
creation · 42. Timer-Tasks, and the "Ziele" tab · 43. Getting up and going to bed,
Statistiken, and the Notiz-Merger · 44. Silence, the clock app, an accent of one's
own, and icons · 45. "Aktuell" on the week timetable changes one
occurrence · 46. The setup rebuilt, every other week, a task's own colour, and
audio modes · 47. Rewards that are not changed, and a Statistiken page easier
to read · 48. Streaks, a tolerance for "on time", a breach that costs, and a
menu of one's own order · 49. A routine's steps as Timer-Tasks and with a count · 50. Updates from
GitHub releases · 51. Every sound chosen, and a negative balance in red ·
52. Alarms and notifications apart, an evening routine, one-off rewards,
unplanned hours in sight, and the Termin · 53. Rückgängig, a move onto
occupied time asked about, a routine shown on a tap, one Quick-Add, and the
Regelwerk · 54. Four bugfixes, help for a conflict, and Ultra-High ·
55. "Vorzeitig beenden", and the time it costs · 56. The stopwatch ·
57. A rule broken, and what follows · 58. The Wochenrückblick, and the
Punkte-Balancing · 59. Graded sleep points, "Stand setzen", affirmations,
and "Sich der Task verschreiben" · 60. Container-Tasks, blocks side by side,
a rule's evaluation cycle, and snoozes · 61. Sounds again on Android 17.

**The list is finished**; what follows are rounds of real use, each written up from an
`update.txt` in the repo root. Every screen the concept names exists. Steps 11–14 and
16–17 are documented where their rules belong rather than under their own heading —
step 16's two items in *Google Calendar*, step 17's in *Contracts*; the `step…` files in
`.claude/rules/` carry what is left, and are also where a cross-reference to "step N"
lands.

## Open questions

- **The planning times** are stored and the alarm rings; what remains open from the setup
  step is nothing more than that.
- **`MIGRATION_1_2` is verified only by diffing against the exported schema.** A real
  migration test needs `MigrationTestHelper` with a JVM SQLite driver; `room3-testing` is
  already on the test classpath for it.
- **Nothing lets the user set an `ItemRole`** — see *`ItemRole`*.
- **After a debug reset, steps added to the morning routine are reported not to
  be saved** (they are back after restoring a backup). Parked by the user in
  step 46; the save path reads correct and the cause is not known.
- **A deadline on a card already planned into a day** has nowhere to be asked for
  yet. (A note at creation time is asked in the planner's forms since step 41;
  Quick-Add stays name-only.)
- **A second Google account** needs a second grant — see *Google Calendar*.

Both parked reward questions were decided with the user at step 6: the legacy cap is
**hard**, with the surplus forfeited and the crown shown when the gross exceeds it; and
the weekly inflation applies to the balance **including** the closing week's yields —
what stands on the account on the planning day loses 30%.
