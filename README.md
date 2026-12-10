# WorkAudit

<img src="WorkAudit/icons/workaudit-large.png" alt="WorkAudit icon" align="right" width="64">

An Eclipse plug-in for webMethods Designer 11.1 (Eclipse 4.25, Windows, Java 17) that keeps a per-day log of the Integration Server
assets you **saved** in the IDE: the **WorkAudit** view shows a tree server -> package -> entity with the first and last save time of each
node, a day selector, six sort orders, CSV export and a configurable retention (default 30 days). Nothing is recorded by merely looking
at an asset; reverted or discarded changes and editors closed without saving are not recorded (see the residual heuristics in
`docs/DESIGN.md` section 5). All data stays on your machine, see `docs/SECURITY.md`: no network access of any kind.

**Status: Phase 2 (integration implemented). It has been built and unit-tested (core, listener logic, descriptors, icons) but has NOT yet been run
inside a real Designer.** Which Designer editors fire the standard dirty notification, which commands accompany their saves, and the editor ids
of asset kinds other than the flow editor are unverified; section "Unverified in Designer" below and `docs/DESIGN.md` list what to check first.

## Install

1. Build (`BUILD.md`) or take the zipped p2 repository. 2. Help > Install New Software > Add > Local... > `WorkAuditRepository/target/repository`.
3. Untick "Group items by category", tick **WorkAudit**, finish, restart.
Recording starts at IDE start-up (early startup hook); the view does not have to be open.

## Usage

- **Window > Show View > Other... > WorkAudit > WorkAudit** (or Quick Access: "Show WorkAudit").
- **Day**: the combo lists the recorded days; "Today (auto)" (default) follows the calendar. Today shows times only, other days date and time.
- **Tree**: server -> package -> entity, columns Name, Type, First edit, Last edit. View menu > Sort: name A-Z / Z-A, first edit oldest / newest, last edit oldest / newest
  (applies at every level, remembered). Expand All / Collapse All in the toolbar and menu. Tooltips show the full names and times.
- **Export CSV...**: the shown day or a range of recorded days, optional Excel BOM, then a file dialog.
- **Clear Day... / Clear All...**: delete the log (asks for confirmation).
- **Copy Diagnostics** (also "hosts redacted"): counters plus one line per open editor with its editor id, class, input class and tooltip. Use it to correct the type mapping and to see
  which commands accompany saves.
- **Preferences > WorkAudit**: retention days (1..366, default 30), save detection (Lenient default / Strict), "Excel-friendly UTF-8 BOM" for CSV (off by default), and the
  type mapping table (look at editor id / class / input class / any; equals / starts with / contains; type label; add, edit, remove, reset to defaults). No wildcards or regular expressions can be entered.

## What counts as an edit

An edit is recorded when an editor's dirty flag goes from dirty to clean because it was saved (Ctrl+S, Save All, Save As, save on close, save before launch). Revert, undo and redo back to
the clean state are excluded; opening, activating and restoring editors at start-up record nothing; a dirty->clean change within 150 ms of becoming dirty is ignored.
*Lenient* mode also counts a dirty->clean change when no command explains it; *Strict* only counts it while a save command is running. Details and risks: `docs/DESIGN.md` sections 3 and 5.

## Privacy

Local only. One small text file per day in `<workspace>/.metadata/.plugins/org.brlog.workaudit/` (server host:port, package, entity, type, first/last time), owner-only permissions where
supported, deleted after the retention. No network, no telemetry, no processes, no reflection. See `docs/SECURITY.md`.

## CSV format

UTF-8 (no BOM unless enabled), CRLF, header `date,server,package,entity,type,first_edit,last_edit`, one row per entity, days ascending, rows in the view's sort order; timestamps are local
`yyyy-MM-dd'T'HH:mm:ss` without offset; cells that start with `= + - @` are prefixed with `'` (spreadsheet formula injection).

## Limits

5,000 entities and 200 servers per day; 8 MiB per day file; 366 days maximum retention; one export of at most 250,000 rows; the data is per workspace (state location); times use the time zone of the IDE session.
Edits made outside this IDE, or saves that do not clear the editor's dirty flag, are not seen.

## Unverified in Designer

Verified only against the Eclipse 4.25 jars and one real tooltip sample. Check first, in this order: (1) save a flow service (Ctrl+S) -> it appears in the view; (2) edit and then Revert / undo to clean -> not recorded;
(3) open an asset without editing -> not recorded; (4) Copy Diagnostics: "PROP_DIRTY notifications" must grow while you type, and "clean transitions by command" shows whether saves arrive during `org.eclipse.ui.file.save` or as `(none)`
(if `(none)`, Strict mode would record nothing; use Lenient); (5) the editor ids of other asset kinds, to correct the type mapping.

- Design and research: `docs/DESIGN.md`; build: `BUILD.md`; security: `docs/SECURITY.md`; icons: `tools/GenerateIcons.java`; licence: MIT, `LICENSE`, `NOTICE`.

## Icons

`java -Djava.awt.headless=true tools/GenerateIcons.java WorkAudit/icons` regenerates `workaudit.png` (16), `workaudit@1.5x.png` (24), `workaudit@2x.png` (32) and `workaudit-large.png` (64) deterministically (plain
`java.awt`/`ImageIO`, no anti-aliasing, each size designed separately). The view references `icons/workaudit.png` from `plugin.xml`; Eclipse 4.25 picks the `@1.5x` / `@2x` files at 150 % / 200 % zoom.
