# Vexa EC2 cost report

Updated 3 December 2026. Tracks issue #158. It replaces the 30 October estimate, which assumed the server runs
all month.

## Summary

- Vexa runs on one `t3.xlarge` in Frankfurt (`eu-central-1`) with 4 vCPUs, 16 GiB RAM, an 80 GiB gp3 disk and an
  Elastic IP.
- Start/stop automation already exists: EventBridge Scheduler starts the server at 08:00 and stops it at 21:00
  (Europe/Istanbul), daily since 28 November. That is about **395 server-hours a month** instead of 730.
- Compute at the schedule costs about **$76 a month**, against about $140 for continuous running. The saving is
  about **$64 a month (46%)**. Against November's actual hours it is about **$57 a month (43%)**.
- AWS credits paid almost all of November's bill, so the saving becomes cash only after the credits run out.

## What was checked

| Item | Result | Source |
| --- | --- | --- |
| Instance type and disk | `t3.xlarge`, 80 GiB gp3 (the October report assumed 50 GiB) | AWS CLI, 1 December |
| CPU use, 1 Nov to 1 Dec | 1.14% average; 689 of 691 observed hourly averages below 5%; peak 35.69% | CloudWatch |
| November `t3.xlarge` compute | 694 hours, $133.25 gross, about $0.192 per hour | Cost Explorer |
| Schedule | 08:00 start, 21:00 stop, daily since 28 November | Reported by the account owner |

Limits:

- The November compute figure is the account's `t3.xlarge` line, not a resource-level figure. It is Vexa's cost only
  if Vexa is the account's only `t3.xlarge`. Resource-level data needs to be enabled from the payer account's Cost
  Explorer settings.
- Disk and public IPv4 charges are shared with other resources in the account lines, so Vexa's part is not isolated.
- The schedules themselves could not be listed (`scheduler:ListSchedules` is denied), so the schedule is taken from
  the account owner's description.
- Memory use and simultaneous meeting counts are unmeasured. CPU alone does not justify a smaller instance.
- External transcription costs need the provider's billing records.

## Savings

Compute rate: $133.25 / 694 h = **$0.192 per server-hour**, the same rate the October report derived from its
planning figures.

| Server running hours per month | Compute | Saving versus 730 hours |
| --- | ---: | ---: |
| 730 (continuous) | $140.16 | $0.00 |
| 694 (November actual) | $133.25 | $6.91 |
| 395 (current schedule) | $75.84 | $64.32 (46%) |
| 250 | $48.00 | $92.16 |
| 100 | $19.20 | $120.96 |

Disk and public IPv4 stay chargeable while the server is stopped, so the saving on the whole Vexa bill is a few
points lower than on compute alone (about 40 to 43%).

Against November's actual 694 hours the schedule saves about $57.41 (43%).

Server-hours and bot-hours are different: two bots running together for one hour use two bot-hours but one
server-hour, if the server supports both.

## Credits

November usage was about $260 before credits, and credits covered nearly all of it. The real cash bill was a few
dollars. Ask when the credits expire; from then on the saving is real money.

## Tradeoffs of stopping the server

| Issue | Practical effect | Required handling |
| --- | --- | --- |
| Startup delay | An unexpected meeting may wait for EC2 and Vexa to be ready. The delay is unmeasured. | Start ahead of scheduled meetings and check Vexa readiness before sending a bot. |
| Meetings outside 08:00 to 21:00 | A meeting before 08:00 or after 21:00 has no server. | Compare real meeting times with the window. |
| Overlapping or late meetings | A shutdown could interrupt a recording. | Keep the server on while any bot or required processing is active. |
| Availability while stopped | The Vexa API cannot serve requests, including transcript retrieval. | Keep needed data available elsewhere or start Vexa before those requests. |
| Network address changes | An automatically assigned public IPv4 address can change after a restart. | Use a stable endpoint. The Elastic IP already covers this. |
| Automation and recovery | Start failures and schedule changes need handling. | Retries, alerts and a manual start. |

## Next steps

1. Check whether 08:00 to 21:00 covers the real meeting times.
2. Measure memory use and simultaneous meetings before considering a smaller instance (a `t3.large` costs half as
   much per hour).
3. Enable resource-level data in Cost Explorer, or get a Vexa-only billing breakdown, to confirm the figures above.
4. Compare the December bill with this baseline.
5. Recalculate the break-even against Vexa-managed cloud ($0.50 per bot-hour in the October brief, unverified) for the
   scheduled server.
