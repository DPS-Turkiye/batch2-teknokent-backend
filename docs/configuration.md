# Configuration

All settings are environment variables, read by `src/main/resources/application.yml`. Locally they come from
`.env` (copy `.env.example`, which documents each one and holds safe local defaults); in production from the
server's environment. A new setting goes into `.env.example` with a safe default.

Never commit `.env`: it holds real keys.

## Core

| Variable | Purpose |
|---|---|
| `APP_EDITION` | `TEKNOKENT` (default) or `ODTU`. Leave it out rather than blank; blank stops the app. |
| `SPRING_PROFILES_ACTIVE` | `dev` locally (CORS allows any localhost port). |
| `SERVER_PORT`, `APP_PORT` | Port inside the container, and on the host for compose. |
| `SESSION_SIGNING_KEY` | Signs the browser's session cookie (HS256), 32+ bytes. Empty turns sessions off, and the browser cannot sign in. Changing it ends every session once. |
| `SESSION_TTL` | How long a session cookie is good for (default `12h`). |
| `BROWSER_ALLOWED_ORIGINS` | The frontend's exact origins, comma-separated: CORS with credentials, and the Origin check on state-changing calls that use the session cookie. |
| `SWAGGER_ENABLED` | `true` serves the API docs at `/api/docs`. Off in production. |
| `APP_PUBLIC_URL` | The frontend's address, used in e-mail links. |
| `APP_VERSION` | Set by the deploy workflow on released images; turns on the placeholder-secret check. |

## Data

| Variable | Purpose |
|---|---|
| `DATABASE_HOST`, `DATABASE_PORT`, `DATABASE_NAME`, `DATABASE_USERNAME`, `DATABASE_PASSWORD` | PostgreSQL. |
| `DATABASE_POOL_SIZE` | Connections per instance; keep (instances × this) under the database's limit. |
| `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD` | Redis (no password in compose; set one in production). |
| `AWS_REGION`, `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY` | S3 and SES. |
| `MAIL_FROM` | SES sender; empty sends no e-mail. |
| `MATCH_PROPOSAL_MAIL_ENABLED` | `true` also e-mails coordinator matches and meeting proposals; off by default. |
| `ACTIVITY_MAIL_ENABLED`, `ACTIVITY_MAIL_INTERVAL_MS` | `true` e-mails mentors about accepted times, messages unread for 15 minutes and requests unanswered for 2 days, and tells coordinators after 3 days; off by default. |
| `AVAILABILITY_WEEK_MAIL_ENABLED`, `AVAILABILITY_WEEK_MAIL_INTERVAL_MS` | `true` e-mails mentors of running startup programs on Monday at 10:00 Istanbul time to update or confirm their times, and again from 12:00 if they have not; once each per week. Off by default. |
| `NEW_HOURS_MAIL_ENABLED`, `NEW_HOURS_MAIL_INTERVAL_MS` | `true` e-mails the mentees of a mentor's running startup programs when the mentor opens new bookable times: 15 minutes after the mentor's last change, at most once a day per mentor. Hours open before it was turned on are never announced. Keep `AVAILABILITY_HORIZON_ENABLED` on with it. TEKNOKENT only; off by default. |
| `AVAILABILITY_HORIZON_ENABLED`, `AVAILABILITY_HORIZON_INTERVAL_MS` | Extends every mentor's weekly times to eight weeks ahead, every 6 hours by default, so they never run out without a re-save. On by default. |
| `EMAIL_CENTER_ENABLED` | Coordinators' and admins' mails to a program's people. Off by default. |
| `EMAIL_CENTER_ALLOWLIST` | Addresses and domains the email center may write to; `*` is everybody, blank nobody. |
| `EMAIL_CENTER_REPLY_TO` | Reply-To of an admin's mail; a coordinator's mail is answered to the coordinator. |
| `EMAIL_CENTER_HOLD_SECONDS`, `EMAIL_CENTER_MAX_WAIT_MINUTES` | How long a confirmed mail waits before the first one leaves (and can be stopped), and after how long what still waits is cancelled. |
| `EMAIL_CENTER_BOUNCE_SOURCE` | `none` (sending refused), `suppression-list` or `ses-events`. |
| `EMAIL_CENTER_EVENTS_QUEUE_URL` | SQS queue with the SES events, for `ses-events`. |
| `EMAIL_CENTER_CONFIGURATION_SET`, `EMAIL_CENTER_RATE_PER_SECOND`, `EMAIL_CENTER_MAX_RECIPIENTS` | SES configuration set, mails per second, and the longest list. |

## Sign-in

| Variable | Purpose |
|---|---|
| `FIREBASE_PROJECT_ID`, `FIREBASE_CREDENTIALS_JSON` | Firebase Auth and push; the service-account JSON on one line. |
| `REGISTRATION_ALLOWED_EMAIL_DOMAINS` | Comma-separated domains allowed to sign up (subdomains count); empty allows any. |
| `INSTITUTION_LOGIN_DEV_STUB` | `true` replaces the ODTÜ login with a persona picker. Local only. |
| `OTG_LOGIN_ENABLED`, `OTG_ISSUER`, `OTG_USERINFO_URL`, `OTG_CLIENT_ID`, `OTG_CLIENT_SECRET`, `OTG_REDIRECT_URI` | "OTG ile giriş yap". The secret is server-side only. |
| `LTI_PLATFORM_ISSUER`, `LTI_CLIENT_ID`, `LTI_DEPLOYMENT_IDS`, `LTI_PLATFORM_AUTH_URL`, `LTI_PLATFORM_JWKS_URL`, `LTI_TOOL_LAUNCH_URL`, `LTI_TOOL_PRIVATE_KEY` | Office hours from Moodle over LTI 1.3; an empty issuer keeps LTI off. |

## AI

| Variable | Purpose |
|---|---|
| `AI_PROVIDER` | `openai` (default) or `openrouter`; anything else stops start-up. |
| `OPENAI_API_KEY`, `OPENAI_BASE_URL`, `OPENAI_MODEL`, `OPENAI_EMBEDDING_MODEL` | OpenAI. |
| `OPENROUTER_API_KEY`, `OPENROUTER_BASE_URL`, `OPENROUTER_MODEL`, `OPENROUTER_REPORT_MODEL`, `OPENROUTER_PROGRAM_MODEL`, `OPENROUTER_EMBEDDING_MODEL`, `OPENROUTER_APP_NAME` | OpenRouter. `OPENROUTER_REPORT_MODEL` (meeting reports) and `OPENROUTER_PROGRAM_MODEL` (weekly program files) fall back to `OPENROUTER_MODEL` when empty. |
| `AI_PROFILE_PARSING_ENABLED`, `AI_SYLLABUS_ENABLED`, `AI_MATCHING_ENABLED`, `AI_MEETING_REPORT_ENABLED`, `AI_TASK_HANDOVER_ENABLED` | Per-feature switches, all on when unset (see [AI features](ai.md)). |
| `MATCHING_PGVECTOR_ENABLED` | Use the pgvector shortlist before ranking. |
| `TESSERACT_EXECUTABLE`, `TESSERACT_LANGUAGES`, `TESSERACT_TIMEOUT_SECONDS` | Local OCR for scanned PDFs; the image ships Turkish and English. |

## Meetings, realtime and notifications

| Variable | Purpose |
|---|---|
| `MEETING_PROVIDER_BASE_URL`, `MEETING_PROVIDER_API_KEY` | The meeting bot provider. |
| `MEETING_TRANSCRIPT_BOT_ENABLED`, `MEETING_TRANSCRIPT_BOT_INTERVAL_MS`, `MEETING_TRANSCRIPT_BOT_MAX_CONCURRENT` | The transcript bot job and how many bots may run at once. |
| `MEETING_CONSENT_TEXT_VERSION` | Asks everyone in a recorded meeting for consent; the bot joins only if all agree. The value is the version of the approved consent text and privacy notice and must match the web app's. Empty (the default) switches the step off. |
| `GOOGLE_MEET_ENABLED`, `GOOGLE_MEET_CREDENTIALS_JSON`, `GOOGLE_MEET_USER`, `GOOGLE_MEET_ACCESS_TYPE`, `GOOGLE_MEET_INTERVAL_MS` | `true` gives upcoming online meetings without a link a Google Meet link, made by the Workspace account `GOOGLE_MEET_USER`; off by default. |
| `REALTIME_TOKEN_SECRET`, `REALTIME_TOKEN_TTL_SECONDS`, `REALTIME_ALLOWED_ORIGINS` | WebSocket tokens and allowed origins. |
| `REALTIME_DOCUMENT_TTL_HOURS`, `REALTIME_SEED_LOCK_SECONDS` | The live meeting note kept in Redis. |
| `NOTIFICATION_REMINDERS_ENABLED`, `NOTIFICATION_REMINDERS_INTERVAL_MS` | The reminder job. |
