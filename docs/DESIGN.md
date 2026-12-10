# WorkAudit design

Target: webMethods Designer 11.1 = Eclipse 4.25 (2022-09), Windows, Java 17 runtime (class files major <= 61).
Bundle `org.brlog.workaudit`, version 0.1.0. Research findings and decisions (sections 1 to 6), the SWT-free core (section 7, Phase 1), the Phase 2
specification (section 8) and its implemented state with the deviations from the specification (section 8.7). Everything is built and unit-tested;
nothing has run inside Designer (section 8.6 is the first-run checklist).

## 0. Evidence levels

- **VERIFIED (jar):** read from the 4.25 jars with `javap -c -p` (`org.eclipse.ui.workbench_3.126.0.v20220823-0718`,
  `org.eclipse.ui.ide_3.19.100`, from the Tycho p2 cache in `~/.m2`). Bytecode offsets are quoted where they matter.
- **VERIFIED (source, newer):** read from the 2024-12 source jars (`org.eclipse.ui.workbench.source_3.134`,
  `org.eclipse.core.jobs.source_3.15.400`). The code involved is old and stable, but it is NOT the 4.25 source. Where a claim rests only on
  this, it says so.
- **VERIFIED (one real sample, SafetyLight):** the flow editor id is `com.softwareag.is.floweditor.MultiPageFlowEditor`; its
  tooltip is `<host>:<port>@<Package>/<ns.path>:<name>`; its input class is `com.softwareag.is.ui.navigator.input.ISAssetEditorInput`
  (not a workspace file).
- **UNVERIFIED:** everything that must run inside Designer (how Designer's own editors save, whether Designer fires `PROP_DIRTY` in
  the standard way, other editor ids, command ids of Designer-specific discard actions).
- No Designer or webMethods jar exists on this machine (searched), so no Designer class was inspected.

## 1. The question: what is "an edit is recorded when the editor is saved"

An editor is saved when its `ISaveablePart.isDirty()` goes from true to false because its content was written. There is no
public "saved" event in Eclipse 4.25. Three kinds of signals exist:

1. the part's own `PROP_DIRTY` property notification;
2. workbench-level command execution events (`org.eclipse.ui.file.save`, `...saveAll`, `...saveAs`, `...revert`);
3. model-level events (e4 `MPart.dirty`, `SaveablesLifecycleEvent.DIRTY_CHANGED`, `IResourceChangeListener`).

The decision (section 3) is: **the dirty flag transition is the signal; the command stream only classifies it** (confirms it
or excludes it). The remaining heuristic cases are listed in section 5.

## 2. Research findings (Eclipse 4.25)

### 2.1 How a dirty change travels (VERIFIED, 3.126 bytecode)

- `EditorReference.initialize(IWorkbenchPart)` ends with `putfield legacyPart` and `invokevirtual addPropertyListeners()` (offset 304).
  `WorkbenchPartReference.addPropertyListeners()` hooks the reference's own listener into the part (`part.addPropertyListener`).
- `WorkbenchPartReference.partPropertyChanged(Object, int)`: first `firePropertyChange(propId)`, which calls every listener added with
  `IWorkbenchPartReference.addPropertyListener(IPropertyListener)` with `source = legacyPart`; then, for `propId == 257`
  (`ISaveablePart.PROP_DIRTY`, `sipush 257` at offset 6), `SaveablesList.dirtyChanged(part)`.
  => A listener added to the **editor reference** receives every `PROP_DIRTY` of the part, without ever calling `getEditor(true)`.
- `CompatibilityPart` (part creation) adds a `PROP_DIRTY` listener to the part that copies `saveable.isDirty()` to
  `MPart.setDirty(..)`. So the e4 model dirty flag is a derived copy of the part flag, one hop later.
- `IWorkbenchPartReference.isDirty()` exists in the 4.25 API (javap). Implementation (3.134 source): `getPart(false)` then
  `SaveableHelper.getSaveable(part).isDirty()`; `false` when no part exists. It never creates the part. `getTitleToolTip()` is read from the
  MPart transient data / localized tooltip (3.134 source), also without creating the part.
- `MultiPageEditorPart` (3.126 bytecode): `isDirty()` loops over `nestedEditors` calling `IEditorPart.isDirty()`; each nested editor has a
  property listener that calls `handlePropertyChange(int)`, which is `firePropertyChange(int)`. So the outer editor (the one the workbench
  knows, e.g. the flow editor) fires `PROP_DIRTY` for every nested page change, and its `isDirty()` is the aggregate. During
  `doSave` of a multi-page editor several `PROP_DIRTY` notifications may arrive; only the aggregate flag matters (repeated notifications
  are `NO_CHANGE`).
- `WorkbenchPage.firePartOpened(CompatibilityPart)` exists in 3.126. From the 3.134 source: it runs when the part has been **created**
  (`getWrappedPart(compatibilityPart)`), calls `SaveablesList.postOpen(part)` and then all `IPartListener2.partOpened(ref)`.
  Editors restored at startup are lazy (an `IEditorReference` whose `getPart(false)` is null until the tab is shown); they
  receive `partOpened` when they are created, and a never-shown restored editor cannot be dirty.
- `WorkbenchPage.firePartInputChanged(ref)` (3.126 and 3.134) fires `IPartListener2.partInputChanged`; `CompatibilityPart` triggers it on `PROP_INPUT`.
- `WorkbenchPage.firePartClosed` (3.134): `SaveablesList.preCloseParts(.., false, ..)` and `postClose` run, no prompting; nothing in this code path changes
  the dirty flag (read in the 3.134 source, not re-checked for 4.25 beyond the method existing).
- `SaveHandler.execute` (command `org.eclipse.ui.file.save`, 3.134 source): `page.saveEditor(editor, false)` or, for model-only parts,
  `EPartService.savePart(mpart, false)` which reaches `CompatibilityPart.doSave()` (exists in 3.126, `@Persist`) and
  `SaveableHelper.savePart`. In all cases the editor's own `doSave` runs and the editor itself fires `PROP_DIRTY`.
- Menu Save All runs `org.eclipse.ui.file.saveAll` (classified SAVE, so confirmed). But save-before-launch and the close/exit prompt go through `WorkbenchPage.saveAll(..)` / `SaveablesList.saveModels(..)`
  (`SaveableHelper.savePart`, 3.126) **without** executing any save command. So requiring a save command would miss real saves.
- Command ids (3.126, `IHandlerService` constants): `org.eclipse.ui.file.save`, `.saveAs`, `.saveAll`, `.revert`, `.close`, `.closeAll`,
  `.closeOthers`, `.exit`, `.restartWorkbench`, `org.eclipse.ui.file.closePart`, `org.eclipse.ui.edit.undo`, `.redo`.
  `ICommandService.addExecutionListener(IExecutionListener)` exists (3.126); `IExecutionListener` has `preExecute`, `postExecuteSuccess`,
  `postExecuteFailure`, `notHandled`.
- `File > Revert` is wired in `WorkbenchActionBuilder` (ide 3.22 source) as `ActionFactory.REVERT` with command id `org.eclipse.ui.file.revert`.
  UNVERIFIED: that a Designer editor supports revert at all, and that its handler runs through the command framework.
- `Job.schedule(long delay)` (jobs 3.15.400 source): "Scheduling a job that is waiting or sleeping has no effect." => cheap throttle, see 4.3.

### 2.2 Alternatives considered and rejected

| Alternative | Why rejected |
|---|---|
| `IResourceChangeListener` / `IResourceDelta` | Designer editors use `ISAssetEditorInput`, not workspace resources; nothing is ever reported. |
| Only `IExecutionListener` for save commands | Misses Save All at exit, close prompt "Yes", save-before-launch (they do not execute the command); also misses saves by Designer actions. Used only as a **classifier**. |
| `ISaveablesLifecycleListener` / `SaveablesList` | It is a sink (the workbench *sends* events to it), listening needs internal API. `DIRTY_CHANGED` is raised from the same `partPropertyChanged`; `Saveable` carries no editor identity. Not better, more internal. |
| e4 `IEventBroker` topic `UIEvents.Dirtyable.DIRTY` on `MPart` | Works with one global subscription, but is the copy of the part flag one hop later, needs `org.eclipse.e4.*` bundles, receives events of every part type (views, handlers), and the `MPart` must be mapped back to the editor. The reference listener is public 3.x API and already filtered to editors. |
| Listener on the part (`IEditorPart.addPropertyListener`) | Requires the part to exist (`getEditor(true)` would force creation of lazy editors, which the task forbids). The reference-level listener is equivalent for realised parts. |
| Polling `isDirty()` (timer) | Forbidden (zero polling) and wasteful. |
| Wrapping or adapting `doSave` | Not possible for third-party editors. |
| Document/file-buffer listeners | Text-editor specific; Designer asset editors are not text editors. |
| Hooking `IWorkbenchListener.preShutdown` to stop recording | A vetoed shutdown (cancel in the save prompt) would leave detection off. Only `postShutdown` is used. |

## 3. Decision: save detection

**Mechanism.** For every realised editor, one shared `IPropertyListener` is added with `IEditorReference.addPropertyListener`. On
`PROP_DIRTY` it reads the part's `isDirty()` and calls `EditTracker.dirtyChanged(part, dirtyNow, identitySupplier)`.
`SaveDetector` keeps per editor one boolean and one timestamp (identity map) and returns a `SaveVerdict`:

| Transition and context | Verdict | Recorded |
|---|---|---|
| clean -> dirty | `NOW_DIRTY` | no |
| same state again (multi-page repeats) | `NO_CHANGE` | no |
| dirty -> clean, `save`/`saveAll`/`saveAs` command in flight | `SAVED_CONFIRMED` | yes |
| dirty -> clean, `revert`/`undo`/`redo` command in flight | `IGNORED_DISCARD` | no (discard wins over save) |
| dirty -> clean within 150 ms of becoming dirty, no save command | `IGNORED_FLICKER` | no |
| dirty -> clean, nothing in flight | `SAVED_HEURISTIC` | yes in LENIENT mode (default), no in STRICT mode |
| clean notification for an editor not tracked | `IGNORED_UNTRACKED` | no |
| after `IWorkbenchListener.postShutdown` | `IGNORED_SHUTDOWN` | no |

- **Just looking** records nothing: opening or activating an editor does not change the dirty flag.
- **Restore at startup** records nothing: the baseline is the current `isDirty()` at attach time (`attach(part, dirtyNow)`), and a
  restored editor that is clean stays clean; a flicker right after creation is covered by the 150 ms rule.
- **Revert** is excluded by the `org.eclipse.ui.file.revert` execution window; **undo/redo back to the clean state** (a real false-positive
  source in text-like editors) by `org.eclipse.ui.edit.undo`/`redo`.
- **Close without saving** produces no dirty change in the standard workbench (`firePartClosed` does not touch the flag; 3.134 source), so nothing is recorded; the editor is
  detached on `partClosed`. **Close with saving** is a real save: the `doSave` flips the flag first and is recorded.
- **Save All with many editors:** one notification per editor, each O(1); all see the same in-flight `saveAll` (50 editors tested).
- **Entity identity and type** are resolved only for a save that counts (a `Supplier`), at event time, from the part (`getTitleToolTip()`, fallback
  `getEditorInput().getToolTipText()`; type via `TypeMappingTable.resolve(ref.getId(), part.getClass().getName(), part.getEditorInput().getClass().getName())`, otherwise every record would be `unknown`). A part that is already being disposed throws or returns nothing -> counted as `unparsed`/`identityError`.
- **Time source:** the instant is taken at the event with the injected `Clock`. Times are stored as epoch millis; the local day is derived
  with `LocalDate.ofInstant(instant, clock.getZone())` (DST cannot split or merge days; a backwards clock step cannot make `first > last`
  because updates are pure min/max).
- **Diagnostics:** every dirty -> clean transition is counted per innermost command id in flight (`(none)` included; ids only, never
  entity names). "Copy diagnostics" therefore shows which Designer commands (if any) accompany clean transitions, which is the data needed to extend the exclusion set.

**Cost.** One notification: a `ref`-listener call, `isDirty()`, one synchronized identity-map lookup, one read of a short command list
(`CommandTracker`, at most a handful of entries, TTL-expiring). `preExecute` is called for every command in the workbench; it is a string
`switch` plus a push/pop on that small list. Measured (Phase 1 core, JDK 17, Apple silicon, 100 editors, 1,000,000 notifications of which 500,000 recorded saves, in a unit test): about **100 ns per notification**; a full day of
5,000 entities encodes in about 1 ms (242 KB), decodes in about 3 ms and exports to CSV (540 K characters) in about 10 ms. These are sanity
figures from `PerformanceSanityTest` (output line `PERF ...`), not a benchmark and not measured inside Designer.

## 4. Decisions on the other mechanisms

### 4.1 Which editors get a listener

- **Only realised editors.** Startup scan: for each window, each page, `page.getEditorReferences()`; attach only when `ref.getPart(false) != null`.
  Never `getEditor(true)`, never `getEditorInput()` on every reference (it can instantiate or throw for lazy refs).
- New editors and restored editors that are created later: `IPartListener2.partOpened(ref)` (fires after the part exists).
- `partClosed(ref)`: remove the listener, `detach`. `partInputChanged(ref)`: nothing to refresh (identity is read at save time); only a diagnostic counter.
- Windows: `IWorkbench.addWindowListener(IWindowListener)`; per window `window.getPartService().addPartListener(IPartListener2)`.
  Listeners are removed on window close and when the bundle stops. One shared `IPropertyListener` instance serves all editors (`source` is the part).
  The map reference -> part (identity, bounded by 4096 like the detector) is needed because the part may be gone when `partClosed` arrives.
- Views and other part types are ignored (`ref instanceof IEditorReference`).

### 4.2 Threading

- All workbench callbacks (property, part, command listeners) arrive on the UI thread. The core is thread-safe anyway (`EditRecorder`,
  `SaveDetector`, `CommandTracker` are synchronized; the writer job runs on another thread).
- On the UI thread an event costs the figures above: no I/O, no allocation beyond the recorded save, no `Display.asyncExec` per event.
- The identity supplier runs on the UI thread (the tooltip is a field read).

### 4.3 Persistence timing

- `EditRecorder.setListener(day -> writerJob.schedule(3000))` (+ view refresh request). `Job.schedule(delay)` on a waiting/sleeping job has
  no effect, so all saves within 3 s of the first change are written together by one run (throttle, worst latency 3 s). A burst such as Save All is one write per changed day.
- `WriterJob extends Job`: `setSystem(true)`, `setPriority(Job.DECORATE)` (lowest), no scheduling rule. `run()` calls `PersistCoordinator.flush()`
  (merge-before-write, write dirty days, retention) and, if `recorder.hasDirty()` afterwards (a write failed), reschedules itself in 30 s.
- Shutdown: `IWorkbenchListener.postShutdown` and `Activator.stop` call `flush()` synchronously (bounded: one small file per dirty day; the io lock makes it safe next to a running job), then `detector.shutdown()`.
- The first write of a day merges with that day's existing file (`mergeLoaded`) before anything is written, so a restart never overwrites earlier data.
  Reading the file happens in the writer job or a view job, never on the UI thread.

### 4.4 Day rollover, no polling

- The day of a save is computed from the event instant: there is no "current day" state that can go stale.
- The view in "today (auto)" mode computes `LocalDate.now(clock)` at every refresh, on `partVisible`/`partActivated` and in `setFocus`.
  If the view is open over midnight with no edits, the tree shows yesterday until the next event or until the user touches the view; nothing is lost.
- Rejected: a timer scheduled for the next midnight (`UIJob.schedule(untilMidnight)`) "only if the view is visible". It would be one wake-up per day, but it must
  be recomputed on DST changes, workstation sleep, clock changes and time-zone changes; the benefit is cosmetic. Documented as an optional later improvement.
- Retention is applied by `flush()` once per local day and whenever the retention setting changes, not by a timer.

### 4.5 Data location

`Platform.getStateLocation(bundle)` is **per workspace** (`<workspace>/.metadata/.plugins/org.brlog.workaudit/`). Different workspaces
therefore have separate logs. Accepted because Designer is normally used with one workspace; the day files are small and can be copied.

## 5. Residual heuristics and risks (be honest)

1. **`SAVED_HEURISTIC`:** a dirty -> clean transition with no command in flight is assumed to be a save. A Designer action that resets the
   flag without saving (e.g. "reload from server", "discard changes", a refresh) would be recorded as a save. Mitigation: STRICT mode
   (confirmed saves only); diagnostics list the command ids of clean transitions so the exclusion set can be extended. UNVERIFIED how Designer behaves.
2. **Close with "Don't save"** produces no notification in the standard workbench; UNVERIFIED for Designer editors that might reset the flag in `dispose`.
   An editor that fires `PROP_DIRTY` false while being disposed would be recorded (heuristic) unless a revert/undo is in flight.
3. **Flicker rule (150 ms)** is a guess. A real edit-and-save faster than 150 ms is impossible by hand, but an automated save loop could be ignored when no save command is in flight; with a save command it is always counted.
4. **Designer may not use `PROP_DIRTY` at all** (e.g. an editor that overrides `isDirty()` and forgets `firePropertyChange(PROP_DIRTY)`): then no save is detected. The diagnostics counters (0 notifications while editing) show it.
   Fallback if that happens: add `IPartListener2.partDeactivated/partHidden` checks of `ref.isDirty()` (event-driven, still no polling) in Phase 3.
5. **Save As** changes the input and the tooltip around the same time; the identity is read at the dirty -> clean event and may still be the old one. Rare; UNVERIFIED for Designer assets.
6. **A save whose server round-trip fails** after `doSave` has cleared the flag is recorded as saved. Cannot be distinguished.
7. **Edit by someone else / other IDE instances** are not seen; only saves in this workbench.
8. **Entity type** mapping: only the flow editor id is verified; all other defaults in `TypeMappingTable` are guesses and fall back to `unknown` when no rule matches.
9. **Nested multi-page editors:** assumed that Designer's flow editor is a `MultiPageEditorPart` (its id says so); it re-fires dirty changes (verified for the Eclipse class).
10. **Early startup can be disabled** (Preferences > General > Startup and Shutdown); then nothing records. Mitigation: `WorkAuditView.createPartControl` also calls `Tracking.install` (idempotent) and the diagnostics print "tracking installed: yes/no". Edits saved before the view is opened are lost in that case.
11. **Transient read errors** (Windows antivirus/backup locks) are not corruption: `DayStore.load` throws `IOException`, the file is left alone, the day stays unloaded and dirty and is retried (metric `unavailable`); only content errors, non-regular files and oversize files are quarantined as `.bad`.
12. **Unverified 4.25 semantics** taken from 3.134 sources: `firePartOpened`, `firePartClosed`, `isDirty`; the menu `locationURI`; the PERF figures come from a unit test, not Designer.
13. **Per-workspace data**, see 4.5. **Clock changes:** moving the system clock back can place a save in an earlier day; handled safely (min/max), but the day is wrong by definition.

## 6. Entity identity and type

- Tooltip format (VERIFIED, one sample, flow editor): `<host>:<port>@<Package>/<ns.path>:<name>` e.g. `dev-is.example.test:6555@MyPackage/my.ns.pub:getThing`.
  `TooltipParser` (adapted from SafetyLight): server = lower-case `host:port` (DNS names, IPv4, bracketed IPv6), package = text up to the first `/`
  after the `@` (may contain spaces), entity = everything after that slash incl. namespace path and name (trimmed, spaces and further slashes allowed).
  Rejected: no `@`, no `/`, empty package or entity, port outside 1..65535, control characters, first line over 1024 chars; only the first line is read.
  Caps: package 256, entity 512, server 261.
- Type: `TypeMappingTable` (rules `target:pattern = label`, targets `id`, `class`, `input`, `any`; case-insensitive glob, first match wins, user
  rules before defaults, no regex). Defaults: flow editor id (VERIFIED) and name-based guesses (`*javaservice*`, `*documenttype*`, `*adapterservice*`,
  `*connection*`, `*trigger*`...) which are UNVERIFIED. No match = `unknown`.
- "Copy diagnostics" (`EditorDiagnostics.format`): one line per open editor with id, class, input class, dirty, realised, resolved type and the tooltip; the
  counters from `Metrics.diagnostics()` follow. It contains what the tab shows (host:port, package, entity names). Two menu items: normal, and "hosts redacted" (`host:port` -> `server1`...).
  Phase 2 reads `ref.getId()`, `part.getClass().getName()`, the input class, `ref.getTitleToolTip()`, `ref.isDirty()` and `ref.getPart(false) != null`; input class and part class need
  the part: for unrealised refs they are printed as `(null)`.

## 7. Phase 1 core (implemented, SWT-free, unit-tested)

| Package | Content |
|---|---|
| `model` | `EntityRef` (record: server, pkg, entity), `EntityType` (validated label), `Node` (server/package/entity with first/last), `DayRecord` (tree, caps 5000 entities / 200 servers, merge, deep copy), `SaveVerdict` |
| `parse` | `TooltipParser` |
| `tracking` | `CommandTracker` (commands in flight, TTL), `SaveDetector` (per-editor state machine), `EditRecorder` (days in memory, local-date bucketing, merge-before-write, listeners), `EditTracker` (glue used by the Phase 2 listeners) |
| `store` | `DayFileCodec` (strict v1 format), `DayStore` (one file per day, owner-only, atomic, NOFOLLOW_LINKS, `.bad` quarantine, retention), `PersistCoordinator` (the writer job body), `PrivateFiles` (technique adapted from VerticalTabs' `StateFileStore`), `StoreLog`, `CorruptDayFileException` |
| `export` | `CsvExporter` |
| `sort` | `SortOrder` (name A-Z, name Z-A, first edit oldest/newest, last edit oldest/newest), `NodeSort` |
| `settings` | `Retention` (1..366, default 30), `DetectionMode` (LENIENT default, STRICT), `TypeMappingTable` |
| `metrics` | `Metrics` (events, verdicts, recorded, drops, writes, write time/bytes, corrupt, pruned, clean transitions by command), `EditorDiagnostics` |

### 7.1 Day file format v1 (`day-yyyy-MM-dd.smd`)

UTF-8, LF, tab separated, hand written. Lines: `WORKAUDIT-DAY<TAB>1`, `DATE<TAB>yyyy-MM-dd`, `ZONE<TAB>id`, then `S<TAB>server`, `P<TAB>package`,
`E<TAB>entity<TAB>type<TAB>firstMillis<TAB>lastMillis` (an `S` starts a server, `P` a package of it, `E` an entity of it), and a final `END<TAB>count`.
Names escape `%`, TAB and control characters as `%hh`. Server/package times are not stored (derived min/max). Strict decoding: size 1 byte..8 MiB,
line <= 4096 chars, valid UTF-8, header/version, DATE equal to the file name, no duplicates, no data after `END`, `END` count equal (detects truncation),
timestamps 0..year 3000 and first <= last, <= 5000 entities, name length caps. Violations -> `CorruptDayFileException` (message never contains data).
An unknown zone id falls back to the system zone; an invalid type label falls back to `unknown`.

### 7.2 Store behaviour

- Directory created owner-only (700 via `PosixFilePermissions`), files 600 (temp file from `Files.createTempFile`: random name, `CREATE_NEW`, 600 on POSIX), `force(true)`, `ATOMIC_MOVE` with plain-move fallback.
  On Windows (no POSIX view) the user-profile ACL of the workspace applies.
- Reads use `readAttributes(NOFOLLOW_LINKS)` (must be a regular file, size cap) and `newByteChannel(.., NOFOLLOW_LINKS)`. A symlink in place of a day file is never followed (treated as corrupt, moved aside).
- Corrupt file -> renamed `<name>.bad` (at most 10 kept, oldest dropped), metric `corruptFiles`, a log line without content, treated as missing. Never throws.
- One file per day: a save rewrites only the current day's file (about 250 KB at the 5000 cap, a few KB typically).
- Retention: keep dates >= today - (N-1) (today counts as day 1); older files deleted, newer-than-today files kept; also pruned from memory. Retention 1..366, default 30.
- Memory is bounded: the recorder holds only days recorded in this session; days opened for display are read from disk and not retained.
- Stale `*.tmp` older than one hour are removed by `cleanStaleTempFiles` (Phase 2 calls it at start).

### 7.3 CSV export

Header and columns exactly `date,server,package,entity,type,first_edit,last_edit`; one row per entity; days ascending, rows in the chosen sort order at every level; CRLF
(RFC 4180); UTF-8 (optional BOM for Excel, off by default); fields with comma, quote, CR, LF or edge blanks are quoted with doubled quotes; text cells that begin with `=`, `+`, `-`, `@`,
TAB or CR get a leading `'` (applied before quoting); date `yyyy-MM-dd`, timestamps `yyyy-MM-dd'T'HH:mm:ss` local in the day's recorded zone, without offset (so the repeated DST hour is ambiguous in the text,
unambiguous in the file). Not handled: look-alike full-width characters.

## 8. Phase 2: Eclipse/UI integration (specification, implemented state in 8.7)

### 8.1 Bundle manifest additions

`Require-Bundle`: `org.eclipse.ui`, `org.eclipse.ui.workbench`, `org.eclipse.core.commands`, `org.eclipse.core.runtime`, `org.eclipse.jface`,
`org.eclipse.core.jobs` (via runtime). `Export-Package` `org.brlog.workaudit.ui;x-internal:=true`. No `com.softwareag.*` dependency, no reflection into Designer.

### 8.2 plugin.xml

- `org.eclipse.ui.startup`: `<startup class="org.brlog.workaudit.ui.StartupHook"/>` (`IStartup.earlyStartup()`): recording must work without opening the view. It hops to the UI thread with `Display.asyncExec` and calls `Tracking.install(workbench)`.
- `org.eclipse.ui.views`: category `org.brlog.workaudit.category`; view `org.brlog.workaudit.view`, class `ui.WorkAuditView`, name "WorkAudit", `restorable="true"`.
- `org.eclipse.ui.commands`: command `org.brlog.workaudit.showView` ("Show WorkAudit") with handler `ui.ShowViewHandler` (`IWorkbenchPage.showView(ID)`);
  `org.eclipse.ui.handlers` binds it. (Alternative: the standard `org.eclipse.ui.views.showView` command with parameter `org.eclipse.ui.views.showView.viewId`.)
- `org.eclipse.ui.menus`: `menuContribution locationURI="menu:window?after=additions"` with a `command` item `commandId=org.brlog.workaudit.showView`, label "WorkAudit". Also listed under Window > Show View through the views extension. UNVERIFIED in Designer's menu structure.
- `org.eclipse.ui.preferencePages`: `ui.WorkAuditPreferencePage`, id `org.brlog.workaudit.ui.preferences`, name "WorkAudit".
- `org.eclipse.core.runtime.preferences` initializer is not needed (defaults in code: `Retention.DEFAULT_DAYS`, LENIENT, defaults text).

### 8.3 Classes (package `org.brlog.workaudit.ui`, all SWT/Eclipse dependent)

| Class | Job |
|---|---|
| `Tracking` | singleton owner of `Clock`, `Metrics`, `EditRecorder`, `SaveDetector`, `EditTracker`, `DayStore(Activator.stateDirectory())`, `PersistCoordinator`, `WriterJob`; `install(workbench)`, `dispose()` (flush + detach everything) |
| `EditorWatcher` | window/part wiring of 4.1 (`IWindowListener`, `IPartListener2`, shared `IPropertyListener`, ref->part map) |
| `CommandWatcher` | `IExecutionListener` registered on `ICommandService`; `preExecute -> tracker.commandStarted(id)`, `postExecuteSuccess/Failure/notHandled -> commandEnded(id)` |
| `WriterJob` | 3 s throttled low-priority job (4.3) |
| `ShiftView` | the view (8.4) |
| `WorkAuditPreferencePage` | 8.5 |
| `ExportDialog`, `Actions`, `StartupHook`, `ShowViewHandler` | export UI, view actions, startup, command handler |

`Tracking.install` order: load preferences, `store.cleanStaleTempFiles`, create objects, register `CommandWatcher` first (so a save in flight is seen), then `EditorWatcher`
(startup scan + listeners), then `IWorkbenchListener` (postShutdown flush). Everything is wrapped in try/catch: a failure disables recording and is logged once (`Activator.log`, exception class only).

### 8.4 View

- `WorkAuditView extends ViewPart` with a `TreeViewer` (columns Name, Type, First edit, Last edit; `ITreeContentProvider` over an immutable `DayRecord` snapshot; labels formatted `HH:mm:ss` in the day's zone).
  A `ViewerComparator` uses `NodeSort.comparator(order)` at every level (the same comparator works for server, package and entity nodes). Sorting is a view-menu radio group of the six `SortOrder`s, persisted in the view memento / preference.
- Toolbar and view menu: day selector (drop-down action; entries from `PersistCoordinator.days()` cached after each flush, newest first, first entry "Today (auto)"), sort drop-down, "Export CSV...", "Clear day...", "Clear all...", "Copy diagnostics", "Copy diagnostics (hosts redacted)", "Preferences...".
- Refresh: `EditRecorder.Listener.dayChanged` sets an `AtomicBoolean pending` and, only if the view is visible (tracked with `partVisible/partHidden/partClosed` of its own site), posts ONE `Display.asyncExec`; when hidden it only marks the view stale and refreshes on the next `partVisible`.
  Today's data comes from `recorder.snapshot(date)` (O(n) copy, n <= 5000); other days are read with `PersistCoordinator.read` in a short job and set on the UI thread.
- Clear actions: `MessageDialog.openConfirm`, then `coordinator.clearDay` / `clearAll` in a job.
- Export: dialog with day or date range (two `DateTime` widgets within the listed days), BOM checkbox, `FileDialog` (SWT.SAVE, overwrite confirm), then a job collects `coordinator.read(day)` for each day and writes `CsvExporter.toBytes(...)` with the same owner-only atomic helper (or a plain `Files.write`). Uses the current sort order.
- Empty states: "Nothing recorded for this day" when the tree is empty.

### 8.5 Preference page

Node `org.brlog.workaudit` in `InstanceScope`: `retentionDays` (text field, `Retention.validate`, range 1..366, default 30), `detectionMode` (radio LENIENT/STRICT), `typeMappings` (multi-line text, initial value `TypeMappingTable.defaultsText()`, validated with `TypeMappingTable.validate`, errors listed, "Restore defaults"). Changes take effect through a preference listener that
swaps the `Supplier` values used by `Tracking` (new `TypeMappingTable`, new retention) and triggers a prune on the next flush.

### 8.6 What Phase 2 must verify in a real Designer (checklist)

1. A saved flow service produces a `dirty -> clean` notification with verdict `SAVED_CONFIRMED` (Ctrl+S) and `SAVED_HEURISTIC` otherwise.
2. The notification count while typing is > 0 (Designer uses `PROP_DIRTY`).
3. Which command ids accompany clean transitions (diagnostics) for revert/undo/discard in Designer.
4. Tooltip at save time equals the tooltip seen by SafetyLight; the identity resolves for all asset kinds.
5. Real editor ids/classes for document types, triggers, adapter services/connections, Java services (from "Copy diagnostics") to fix the defaults.
6. Restart with open editors records nothing.

### 8.7 Implemented state and deviations (Phase 2)

Package `org.brlog.workaudit.ui` (Eclipse/SWT) and `org.brlog.workaudit.logic` (pure, tested). Names differ from 8.3 where noted.

| Spec | Implemented as |
|---|---|
| `ShiftView`, `WorkAuditPreferencePage` | `WorkAuditView`, `WorkAuditPreferencePage` (the `Shift*` names were a leftover) |
| `Tracking`, `EditorWatcher`, `CommandWatcher`, `WriterJob`, `StartupHook`, `ShowViewHandler` | as specified; `Tracking.install` is idempotent and called by the startup hook (UI thread via `asyncExec`) and by the view; `Activator.stop` calls `Tracking.stopIfInstalled()` (cancel + join the writer job, final flush) |
| `ExportDialog`, `Actions` | `ExportDialog` (day / range combos over the recorded days, BOM checkbox), actions are inner `Action`s of the view; `TypeRuleDialog` and `SettingsStore` added |
| Pure helpers | `TooltipCache` (LRU 256, caches negative results), `IdentityResolver`, `EditorRegistry` (ref <-> part, bounded 4096), `RefreshCoalescer`, `TimeLabels`, `DayTreeModel`, `TypeRuleRow` |
| Day selector as toolbar drop-down | a read-only `Combo` at the top of the view (accessible label, no custom toolbar control) |
| `ViewerComparator` over a lazy provider | an `ITreeContentProvider` (children computed when a node is expanded) whose model sorts each node's children once with `NodeSort` and caches them until the order changes (`DayTreeModel`); JFace would not apply a comparator to a purely lazy provider |
| `menu:window?after=additions` entry | NOT added: no sibling plug-in uses that location, so it is unverified for Designer's menu structure. The verified route is the `org.eclipse.ui.views` extension (Window > Show View > Other...). The command `org.brlog.workaudit.showView` and its handler exist (Quick Access, key bindings) |
| `TypeMappingTable.of(text)` (user rules + defaults) | the stored table is `TypeMappingTable.verbatim(text)`: exactly the rules in the table editor, so a user can remove a bad built-in guess; the defaults are the initial value and the "Reset" value (`of()` is unchanged) |
| Preference page icon | the `page` element has no icon attribute; the page shows `icons/workaudit.png` in its header, loaded with `ResourceLocator.imageDescriptorFromBundle` (bundle entry, file backed) and disposed with the page |
| Type mapping editor | a table (look at / match / text / type) with add, edit, remove, reset; per row `equals`, `starts with`, `contains`; wildcards, `=` and control characters are rejected; serialised to `target:pattern = label` lines (max 200 rules, 150 characters of text) |
| Settings | `Settings` / `SettingsCodec` (pure, clamping: retention 1..366 default 30, mode default LENIENT, `csvBom` default false, sort order, mapping text capped at 40,000 characters); `SettingsStore` holds a volatile immutable snapshot, re-read on every preference change; a change schedules the writer job, whose `flush()` prunes when the retention changed |

**Lifecycle.** `earlyStartup` (worker thread) -> `Display.asyncExec` -> `Tracking.install(workbench)` on the UI thread: (1) `ICommandService.addExecutionListener(CommandWatcher)`, (2) the recorder listener
(writer `schedule(3000)` if dirty days exist, plus the view hub), (3) `EditorWatcher.start`: `IWorkbench.addWindowListener`, then for each window `getPartService().addPartListener` and a scan of every page's `getEditorReferences()`
attaching only references whose `getPart(false)` is an `IEditorPart` (baseline `isDirty()`, shared `IPropertyListener` on the reference), (4) `IWorkbenchListener.postShutdown` -> `Tracking.shutdown`, (5) the writer job is scheduled once
after 2 s (loads preferences, removes stale temp files, applies the retention). New editors arrive through `partOpened`, closed ones through `partClosed` (listener removed, detector forgets them), new windows through `windowOpened`.
`shutdown` is idempotent: `detector.shutdown()` first (nothing recorded while the workbench closes), remove listeners, cancel and join the writer job, final synchronous `flush()`.

**Thread model.** Workbench callbacks run on the UI thread, but the code does not assume it: the dirty listener makes no SWT call. `EditRecorder`, `SaveDetector`, `CommandTracker`, `EditorRegistry`, `TooltipCache` are synchronized.
The recorder listener may run on job threads while the store lock is held: it only calls `Job.schedule`, reads `hasDirty()` and sets flags in the view (never `syncExec`, never the coordinator). File I/O only in the writer job (priority DECORATE, system), the view's read job
(`PersistCoordinator.read`, `days()`), the export job and clear jobs. The view refreshes through `RefreshCoalescer`: a change sets a stale flag; when the view is visible one `asyncExec` arms a one-shot `timerExec` (at most one refresh per 500 ms); when hidden nothing is scheduled and the refresh happens on
the next `partVisible` / `partActivated` / `setFocus`. Results of the read job carry a generation number and are dropped when stale or after dispose. Today's data is always read through `coordinator.read(day)` (after a restart the recorder does not know the file's content yet).

**Cost per event** (unchanged from section 3): listener call, `isDirty()`, detector lookup, command-list read; the identity (tooltip, editor id, classes, mapping) is resolved only for a counted save, with the tooltip parse cached.

**View behaviour.** First display of a day expands everything up to 500 entities (levels 1 only above that); a refresh keeps the expanded nodes (by name path across snapshots). Clear actions confirm first; the day list is reloaded after clears and when a change arrives for an unknown day.
"Today (auto)" is recomputed when the view becomes visible or gets focus (no timer, section 4.4).

## 9. Licences

See `NOTICE`. WorkAudit is MIT, Copyright (c) 2026 am93 (Anze Medved), plus the VerticalTabs copyright line (Copyright (c) 2023 Lukasz Pegiel) in `LICENSE`, `feature.xml`
and the one source file derived from VerticalTabs (`store/PrivateFiles.java`). SafetyLight and FuzzyFind both have `LICENSE` and `NOTICE` files (MIT, "contributors" copyright, with the VerticalTabs portions).
