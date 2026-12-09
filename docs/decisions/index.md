# Architectural Decision Log

This is the index of Architectural Decision Records (ADRs) for this project, kept in the
[MADR](https://adr.github.io/madr/) format. Each row links to one decision record. New decisions are
appended with the next incrementing ID; accepted records are an immutable historical log — a changed
decision is captured as a new ADR that supersedes the old one.

| ID   | Title                                                                                            | Status   | Date       |
| ---- | ------------------------------------------------------------------------------------------------ | -------- | ---------- |
| 0001 | [Server arbitrates which timer is running, never how long](0001-server-authoritative-active-timer.md) | accepted | 2026-09-22 |
| 0002 | [A server-assigned sequence cursor orders the change feed](0002-sequence-cursor-delta-sync.md)    | accepted | 2026-09-22 |
| 0003 | [The interval merge asks the outbox, not the shape of the row](0003-outbox-driven-interval-merge.md) | accepted | 2026-09-22 |
| 0004 | [The backend is the authority on Pro entitlement](0004-server-enforced-entitlement-via-revenuecat.md) | accepted | 2026-09-22 |
| 0005 | [The client mints the user id, and RevenueCat and the backend share it](0005-client-minted-user-id.md) | accepted | 2026-10-11 |
| 0006 | [A tracked duration is the sum of closed intervals; the stored total is a cache](0006-tracked-duration-derived-from-intervals.md) | accepted | 2026-12-09 |

The first four all come from the cross-device timer sync work (issue 45). 0001–0003 are implemented
and verified against a deployed backend. 0004 was accepted on 2026-10-11, when its backend shipped
together with 0005; the contract script's section F verifies its `402` refusal path.
