# Lab app — link contract v1 (Mac feeder ⇄ Android app)

A phone dashboard for an AI lab: account usage, burn rate, live sessions and system state, fed from the owner's own Mac over Genie Link.

## Names (Genie Link renames, per the genie-link-apk skill)
| thing | value |
|---|---|
| ALPN | `labapp/1` |
| share line | `LAB-APP <node-id-hex>:<CODE>` |
| prefs file | `labapp.binding` |
| applicationId | `com.fire17.labapp` |
| ping `app` field | `labapp` |
| controller dir | `~/.labapp/<slug>/` (0700, files 0600) |
| app label | `מעבדה` |

## Transport
Exactly Storage Genie's: the phone listens, the Mac dials, auth frame first, `u32 BE len ‖ JSON` requests, `u32 BE len ‖ 0x00 ‖ JSON` replies, 1,000,000-byte frame cap. Pairing, token, Forget, the 30-minute code lifetime and the 5-miss rotation are unchanged.

## Verbs (Mac → phone)
| cmd | body | phone reply |
|---|---|---|
| `ping` | — | `{ok, app:"labapp", version, genie, have_seq}` (`have_seq` = last stored snapshot seq or null) |
| `snapshot` | `{seq:int, data:<snapshot v1>}` | `{ok:true, seq}` after it is stored; `{error:"stale", have_seq}` if seq ≤ have_seq |

- The Mac sends `snapshot` ONLY when the content visibly changed: timestamps are ignored, session cost counts in $5 steps and context in 5% steps (`coarse()` in `feeder/labapp-link.py`). With APIPlan writing every 5 min that comes to at most ~12 frames per hour, and 0 when nothing moved. The phone never polls.
- `data` is exactly the output of `feeder/snapshot.py` (synthetic sample: `feeder/tests/fixture/`). The phone stores the latest one durably (file in filesDir) plus a ring of the last 500 snapshots for "then vs now".
- Data age on screen = now − `data.generated_at`, always visible. Show it amber after 15 min and red after 30 min.
- v1 is READ-ONLY: no verb changes anything on the Mac.

## Snapshot v1 fields the UI uses
`pool{accounts,capped,left_pct,burn_pct_per_h,runway_h,next_reset_at}`, `active_account`,
`accounts[]{label,active,weekly_pct,weekly_resets_at,five_hour_pct,capped_until,burn_pct_per_h{1h,3h},full_in_h,full_before_reset,history[[t,pct]],five_hour_coverage}`,
`sessions[]{name,model,effort,ctx_pct,cost_usd,seen_at}`, `system{tier_counts{cat:[T1..T5]},skills_live,skills_archived,archived_on}`, `alerts[]{level,text}`, `spend{…}`.
Times are epoch seconds. Null means unknown: show "—", never 0.

## Phone notifications (v1)
A local notification when `pool.runway_h` drops below 6, and when a new `alerts[]` entry with level `bad` appears. Notify once per state change; no repeats.
