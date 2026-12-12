# OsmAnd Smart — cumulative fork review, 2026-12-12

Baseline: `56ed17f4317f23dd05417a142de00376fa9a503d` (merge base of the official
OsmAnd master and `c980990163`), through build 149.1. The net change covers 409
files (+69,540 / −282 lines) and 285 non-merge commits on the fork side. Review
uses the resulting code, including merge resolutions, rather than author names
or a list of commits. Generated assets, documentation and tests are included in
the inventory; the review prioritizes user-visible behavior and runtime paths.

## Findings and acceptance criteria

1. **Large recordings and imports.** Bearing recovery rescans stationary runs
   for each point and follows repeated leg IDs across breaks. A long wait on the
   ground can make import quadratic. The period editor also detects flights on
   the UI thread. Bound the work on repeated points, keep segments separate and
   move period analysis off the UI thread. Reject invalid coordinates and avoid
   deriving speeds from missing clocks.
2. **Automatic departures after a reboot or time change.** Restoration uses the
   first arrival plus 24 hours, while the actual receiver only checks the start.
   This can launch a stale recorder or drop a long connection. Use the final
   arrival for both checks and show only permissions for the actual start mode.
3. **French flight controls and small screens.** The readiness checklist mixes
   languages and puts a long action next to a narrow description. Recording
   controls use tiny hints, fixed heights and an initially expanded advanced
   form. Keep primary choices readable and let text grow on narrow screens.
4. **Updates and local diagnostics.** Returning from the release page retriggers
   the network check, clearing the available release. A failed parse can look
   like an up-to-date installation. Avoid redundant automatic checks; preserve
   manual refresh. A selectable diagnostic TextView can duplicate a large report
   into saved instance state on rotation; keep the snapshot in the ViewModel.
5. **Preserving local recordings.** Imported and merged journals can contain
   points even with no terminal recorder state. A filtered replay can also
   look empty. Check the original recording before arming or starting GPS,
   keep metadata isolated across journals and avoid redundant full-trace work.
6. **Search and model installation.** A delayed inference could replace newer
   text or reopen a hidden dialog. Failed searches could leak filters, and a
   repeated download or truncated response could replace the model. Bind work
   to an active query, validate before applying filters and check the complete
   download before installation.
7. **Window overview and long tracks.** A thumbnail was enumerating the entire
   satellite store on each scene refresh, then walking every file and every GPS
   point on every draw. Select bounded tile coordinates near the viewport,
   retain the coarse fallback, and prepare sampled track vertices only when the
   trace changes. Preserve explicit gaps and handle the date line.
8. **Camera and photo editing.** Fitting the photograph and enabling guidance
   shared a corner. Long controls squeezed the live preview, and a camera was
   considered ready before the lens had opened. Give controls distinct space,
   reserve the shutter, and validate both touch and volume-key capture.
   Process haze correction in strips rather than two full-image scratch arrays.
9. **Offline readiness and downloads.** The checklist trusted a previous
   success even when the current inventory had missing files. Independent
   repositories could write the same partial file and a permanent download
   failure could block subsequent flights. Check the current inventory and
   manifest, coordinate per-file access and preserve verification for files
   that a paused pass never reached.
10. **Cockpit space and editing.** Several HUD controls competed for the same
    corners. A narrow, fixed replay row and fixed preparation header could leave
    the timeline or form unusable. Reserve separate space for the scene, timeline,
    overlay controls and suggestions; adapt the split to available space.
11. **Map and replay continuity.** Queued viewport changes could win after a
    later resize, and a seek could convert an exact measurement into an estimate.
    Apply the latest bounds, preserve exact fixes and schedule boundaries, and
    avoid generating thousands of idle samples just to draw predicted dashes.
12. **Cloud copies and recovery.** An acknowledged revision alone did not prove
    that the phone could restore all measurements and original photos. Check
    backups before removal, reject conflicting replacements, and keep recovery
    actions reachable when an upload is interrupted.

## What changed and how to verify it

| # | Implemented change | Evidence or remaining device check |
|---|---|---|
| 1 | Linear bearing recovery, worker-side replay/profile preparation before changing the selected journal, asynchronous period analysis. | `FlightAutomaticTimesTest`: 30,000 stationary fixes, recorded headings, breaks and reused leg IDs. |
| 2 | Recheck the whole schedule on restore and delivery, persist the actual rearmed time, refuse to arm a recording. | Synthetic two-day connection and expired schedule. Reboot and permission revocation still need Android. |
| 3 | French checklist and time editing, vertical checklist actions, expandable policy settings, larger readable ranges. | Test manual vs automatic start and large text on device. |
| 4 | Throttle successful automatic checks for 15 minutes, keep explicit refresh, distinguish missing APKs, avoid duplicating diagnostic text in saved state. | `GitHubAppReleaseTest` and local diagnostics source contracts. |
| 5 | Verify recorder continuity, flush landing before terminal state, reuse the saved projection, stream previous manifests, isolate GPX and merged metadata. | Recording metadata, journal operations, summary and connection regression tests. |
| 6 | Invalidate old query callbacks, move model checks to the worker, reject incomplete transfers and honor cancellation during verification. | Check slow query → newer text and cancellation during model replacement on device. |
| 7 | Bound overview tile lookup to 256 candidates per level of detail, reuse sampled track vertices and retain both sides of a break. | `FlightOverviewTilesTest`: high zoom, poles, date line and 60,000 synthetic points. |
| 8 | Gate both shutter paths on CameraX OPEN, use a side panel in landscape, separate photo actions and use a 32-row processing buffer. | `PhotoDehazeTest` checks partial strips, masked interpolation, cancellation and source preservation. Check lens switching on hardware. |
| 9 | Verify file identities as well as counts; replace obsolete requests while retaining saved assets. Coordinate writers, verify before publication, distinguish stored and verified progress. | Synthetic equal-size manifests at different coordinates, interrupted transfers, concurrent writers, size checks and readiness while refreshing. |
| 10 | Adaptive panes, larger targets, full-width timeline, scrollable headers and photo controls, keyboard-aware route editing. | `FlightSplitViewportTest` checks pane selection. Confirm touch regions and keyboard behavior on device. |
| 11 | Synchronize camera restoration, re-anchor after tilt/north-up, coalesce viewport changes, preserve measured seeks and time predictions from scheduled boundaries. | Replay, waypoint, camera and viewport tests. Confirm actual GL alignment on device. |
| 12 | Compare downloaded originals before removal and reject stale publication. Additional server checks reject destructive replacements and expired edits. | JVM archive and multi-phone tests; synthetic WSGI tests. Server changes require separate deployment. |

## Validation scope

Reference phone: Pixel 8 class, approximately 412 × 915 dp before system bars;
also check landscape, longer French labels and increased text scale. Layout
analysis and synthetic tests are separate from physical-device observations.
For example, at an assumed 855 × 352 dp landscape safe area, the two 427.5 dp
panes exceed the 336 dp control budget. With 48 dp navigation and a 48–78 dp
header, the scene still has 178–208 dp after the 48 dp title bar. At 412 dp
portrait width the instrument panel is capped at half the available height.
These are layout constraints, not screenshots or measured frame rates.

Local checks before publication: 448 JVM tests, 28 server tests, 31 release
assertions, 10 local-report checks, six Compose checker tests and three resource
checks passed. The review did not use private journals or connected phones.
