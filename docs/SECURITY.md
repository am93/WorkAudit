# WorkAudit security and privacy notes

WorkAudit records which Integration Server assets you saved in the IDE and when. These statements describe the source code of this
repository; they are not an external audit.

- **No network.** No `java.net`, no sockets, no HTTP, no DNS lookups, no update check, no telemetry, no URL anywhere in the code. Host names
  found in tooltips are only text in the log; they are never resolved or contacted. Nothing is sent anywhere, ever.
- **No processes, no reflection into Designer.** No `Process`/`ProcessBuilder`/`Runtime.exec`, no `Desktop.browse`, no `java.lang.reflect`, no `Class.forName` in production code (checked by grep over `WorkAudit/src`, `plugin.xml`, `MANIFEST.MF`: no hit; the test fragment uses `Class.forName(name, false, ..)` only to verify plugin.xml classes and `java.net.URL` only as the type of a bundle entry);
  no dependency on `com.softwareag.*` / `com.wm.*`; only public Eclipse API is used (part reference property notifications, part and window listeners, command execution events, preferences, JFace/SWT). The part is never created (`getPart(false)` only).
- **No credentials.** WorkAudit never reads Designer or Integration Server preferences, secure storage or passwords.
- **What is stored.** Per local calendar day one file `day-yyyy-MM-dd.smd` in the bundle's state location
  (`<workspace>/.metadata/.plugins/org.brlog.workaudit/`): server `host:port`, package, entity name, type label and two timestamps (first and last save) per
  entity, plus the time-zone id. No file content, no tooltips beyond those names, no user name. A few settings (retention days, detection mode, CSV BOM, sort order, type mapping rules) live in
  the Eclipse instance preferences node `org.brlog.workaudit`.
- **Retention.** Day files older than N days (1..366, default 30) are deleted; "Clear day" / "Clear all" delete immediately after a confirmation.
- **File safety.** The directory is created owner-only (700) and files owner-only (600) where the file system supports POSIX permissions (on Windows the
  user-profile ACL applies, nothing is changed). Writes use a random temp file (`CREATE_NEW`), `force`, then an atomic move. Reads and writes never follow
  symlinks (`NOFOLLOW_LINKS`); a symlink in place of a day file is moved aside, not read. Reads are size capped (8 MiB), the format is strictly validated
  (see DESIGN.md 7.1), at most 5,000 entities and 200 servers per day. A corrupt file is kept as `<name>.bad` (at most 10) and never crashes the IDE.
- **Input handling.** The tooltip parser is a hand-written single pass without regular expressions, parses only the first line, caps lengths and rejects
  control characters. The type mapping uses glob patterns (linear matcher, no regex, no ReDoS), at most 200 rules.
- **CSV export.** Cells starting with `=`, `+`, `-`, `@`, TAB or CR are prefixed with `'` so that a spreadsheet does not evaluate them as formulas (CSV injection).
  The exported file is written where you choose; it contains host names, packages and entity names of your work: treat it as internal data.
- **Logging and clipboard.** Failures are logged as a short status with the exception class only (max 5 entries per session), never with names. "Copy diagnostics"
  copies counters, timings and command ids, plus one line per open editor with editor id, class, tooltip and type, which contain the same host:port, package and
  entity names the tab shows. Use the "hosts redacted" variant when sharing outside your organisation. Nothing is copied unless you choose the action.
- **Data at rest.** Day files are plain text, not encrypted; protect the workspace directory like any project data. Eclipse "Export Preferences" includes the settings only, not the day files.
- **Threads and resources.** Listeners do O(1) work on the calling thread (no file I/O, no SWT calls in the dirty notification). All file access runs in low priority system jobs (writer: 3 s throttle;
  readers for the view and the export). Memory is bounded (tracked editors 4096, tooltip cache 256, entities 5000 per day, one export at most 250,000 rows). No polling, no background timers.
- **Export file.** The CSV is written to the path you choose in the file dialog (overwrite is confirmed by the dialog) with default permissions of the target directory; it is not encrypted. The preference-page icon is read from the bundle, nothing else is read from outside the state location.
- **Early startup.** The bundle starts at IDE start-up (extension `org.eclipse.ui.startup`) so that saves are recorded without the view being open; the hook only registers listeners.
