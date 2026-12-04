# Menton / İŞKUR — AI feature inventory

**Date:** 8 November 2026  
**Scope:** Every AI-backed product capability found in the current merged frontend/backend code, including the meeting assistant. This is a source inventory, not a fresh production acceptance test.

## What “current” means

This inventory was checked against immutable snapshots of fetched `origin/main`, rather than the older root working-tree checkouts:

- Backend: `4131cce28edbb45638e4dc6418c6dd371bb975cc` (the v1.6.35 release commit).
- Frontend: `a1c50fa061a9c7b8acaaa1d1519c616ca06ffb47`.
- Some later PRs may merge after this snapshot. Presence in merged code does not establish that a provider is configured, a flag is enabled, or the complete feature has passed production testing.
- No secrets or deployed environment values were read. Model names below are code/configuration defaults, not a claim about the live deployment.
- Meeting-assistant code was inspected read-only; its separate ownership was respected.

## Feature checklist

| # | Feature | Where the user encounters it | What uses AI |
|---|---|---|---|
| 1 | Startup/company profile extraction | Pitch-deck/company-profile upload and profile review | LLM converts document text into a structured startup profile |
| 2 | Individual mentee CV extraction | Individual profile/onboarding parsing paths | LLM extracts professional background, skills, projects and support needs |
| 3 | Mentor CV extraction, including student mentors | Mentor signup/onboarding and profile editing | LLM extracts professional history, education, expertise and student-specific studies |
| 4 | Mentor recommendations and matching | Mentee request flow, profile-analysis recommendations, coordinator matching | Embedding model + pgvector semantic search; rules provide explanations and a fallback |
| 5 | Syllabus → program phases | Program launch/curriculum workflows | LLM proposes ordered phases, expected outputs and supported dates |
| 6 | Meeting transcription | Assistant and meetings requesting a transcript bot | External meeting provider produces speech-to-text segments |
| 7 | Transcript correction | Automatic finished-meeting processing | LLM corrects recognition errors in transcript text |
| 8 | Meeting reports | Assistant/report view and automatic finished-meeting processing | LLM generates summary, decisions, actions, blockers and next steps |
| 9 | AI-report actions → notebook tasks | Meeting notebook’s Yapılacaklar list | AI-generated action items become editable tasks; conversion itself is deterministic |
| 10 | Task handover after a team member leaves | Team-change/leave workflow and task-owner notifications | LLM suggests remaining owners based on job fit and current workload |

## 1. Startup/company profile extraction

**Purpose:** Turn a PDF pitch deck or company profile into information the founder can review and use for matching.

- Input: PDF, selected profile type, processing consent, and OCR mode (`off`, `auto`, `force`).
- AI output: startup name/summary, stage, business model, sectors, target markets, team size, technologies, bottlenecks, goals and support needs, plus missing fields and warnings.
- Evidence-bearing claims carry short source quotes, page references, and an explicit/inferred label where the schema requests them.
- Flow: PDF text extraction → optional local OCR → local PII redaction → structured model request → rule-based technology enrichment → review/confirmation.
- The persisted analysis and explicit confirmation are separate operations. Model output is not automatically a confirmed profile merely because extraction succeeded.
- Backend: `ProfileAnalysisService`, `NativeProfileParserService`, `AiProviderClient`.
- Main API family: `/api/profile-analyses`, including confirmation and recommendations.

**Failure/limits:** Unsupported/invalid PDFs, missing consent, unreadable extraction and provider errors are surfaced. Manual profile entry exists as an alternative; it is not an AI feature.

## 2. Individual mentee CV extraction

**Purpose:** Extract an individual's professional profile rather than describing them as a company.

- Uses parser profile type `individual_mentee`.
- Output includes professional summary, current/desired role, functions, industries, experience level/years, technologies, projects, achievements, languages, career goals, skills to develop and support needs.
- Shares the PDF/OCR/redaction/provider pipeline with other profile types.
- The preview APIs return extracted data without creating a `profile_analysis` record or storing the uploaded document through that preview operation. Separate document uploads and later form submissions have their own persistence.
- Existing, owned CV documents can also be parsed again without uploading the bytes a second time.
- Backend APIs: `POST /api/profile-analyses/preview` and `POST /api/profile-analyses/preview/documents/{documentId}`.
- Frontend parsing integration includes `hooks/use-cv-parse.ts`.

**Scope note:** An individual-mentee parser schema is not proof that every redesigned student screen already has live integration. The newer fixture-backed workspace remains a separate delivery item.

## 3. Mentor CV extraction and student-study autofill

**Purpose:** Reduce typing during mentor registration and profile updates, including İŞKUR student mentors.

- Professional output: summary, current role/company, functions, industries, technologies, languages, experience and work history.
- Work history explicitly covers internships, part-time work, student clubs/societies and volunteering when supported by the CV.
- Education output: school, degree/department and period; exchange semesters can be included when present.
- Student output: department, study year, strong courses, student projects and exchange/Erasmus experience.
- These results feed profile fields and the student studies/Eğitim sections; the user can review and edit them.
- Backend: the `mentor` schema in `NativeProfileParserService`; the same preview/stored-CV paths.
- Frontend: `use-cv-parse`, `use-mentor-onboarding`, and mentor profile parsing/form helpers.

**Limits:** The prompt requests source-supported facts and empty/null values when information is absent. This is an instruction to the model, not a guarantee of extraction accuracy; review remains necessary.

## 4. Mentor recommendations, including coordinator matching

**Purpose:** Find relevant mentors using the support request and profile context.

**Surfaces sharing this engine:**

1. Mentee-facing mentor recommendations when preparing a request.
2. Recommendations from a profile analysis.
3. Coordinator suggestions within a program's mentor pool.

**AI path:**

- Build mentor descriptions from title, company, sectors, specialties and confirmed evidence; student mentors add study/course/project/exchange context.
- Generate embeddings for mentor descriptions; cache them by mentor/provider/model and a content fingerprint.
- Embed the request context and retrieve similar mentors with pgvector cosine distance, limited to the permitted pool.
- The service requests a shortlist of up to 15 and returns up to five recommendations.

**Rule-based parts:** Explanations such as “Neden önerildi?” and course/project/Erasmus evidence are assembled in Java. They are not separately generated by a chat model. If semantic retrieval fails or is disabled, keyword/evidence overlap provides deterministic recommendations.

- `MATCHING_PGVECTOR_ENABLED` controls the semantic route.
- Result metadata distinguishes `PGVECTOR_SEMANTIC` from `DETERMINISTIC`.
- Recommendation snapshots can be stored with mentorship requests for later inspection.
- Backend: `MentorRecommendationService`, `PgVectorMentorRetrievalService`, `ProgramMatchingService`.
- APIs: `/api/mentor-recommendations`, profile-analysis recommendations, and `/api/coordinator/programs/{id}/matching/{organizationId}/suggestions`.

**Limits:** A recommendation is not an automatic assignment or approval. A person still chooses/assigns the mentor. Semantic ranking depends on provider configuration and available profile evidence.

## 5. Syllabus extraction into program phases

**Purpose:** Draft a program's curriculum phases from its syllabus PDF.

- Input: readable syllabus document plus optional program start/end dates.
- Processing: retrieve stored PDF → automatic OCR when needed → local PII redaction → structured model extraction.
- Output: up to 12 ordered phase names, expected outputs and dates supported by the document. Relative weeks/months may be anchored to the supplied start date.
- Frontend presents proposed phases for review/editing before saving. Manual phase entry and extraction retry are also available.
- The backend normalizes malformed/missing dates and discards invalid entries rather than blindly persisting the raw model answer.
- Backend: `SyllabusPhaseService`; `POST /api/coordinator/programs/syllabus/phases`.
- Frontend: `use-program-launch`, `use-program-curriculum`, paired API/client wrappers.

**Limits:** Access is restricted to an authorized coordinator/admin and readable syllabus. Extraction does not itself publish or launch a program. No invented schedule should be treated as authoritative.

## 6. Meeting transcription through an external bot

**Purpose:** Capture a meeting as a timestamped, speaker-labelled transcript.

- A user can request a bot from the assistant; scheduled meetings can request transcription through their meeting setup.
- Backend dispatch/capacity logic controls when bots join and how many can run; the watchdog handles lifecycle and finished-meeting processing.
- `MeetingProviderClient` sends bot requests and retrieves transcript segments from a separately configured provider. The code contains Vexa-specific compatibility handling.
- The assistant displays transcripts; meeting notebooks can receive stored/shared transcripts.
- APIs: `/api/assistant/bots`, `/api/assistant/transcripts/{platform}/{nativeMeetingId}`, and bot stop/status integration.
- `MEETING_TRANSCRIPT_BOT_ENABLED`, provider URL/key and capacity configuration affect operation.

**Important boundary:** Speech recognition occurs in the external provider. This repository does not establish its currently deployed speech model, hosting arrangement or language accuracy. Do not describe transcription as an OpenAI call merely because other AI features use OpenAI-compatible APIs.

## 7. AI transcript correction

**Purpose:** Improve words misheard by speech recognition, including accents, technical terms and mixed Turkish/English speech.

- Runs in the automatic finished-meeting path before storing the transcript and generating the report.
- Sends line IDs/text to the report-model path and asks it to preserve language, meaning and line boundaries rather than summarize or translate.
- Lines whose text contains locally detected PII are omitted from this correction request and retained as originally recognized.
- Rebuilds the transcript by existing segment IDs; missing corrections leave original text in place.
- Provider failure returns the original transcript.
- Backend: `TranscriptCleanupService`, called by `MeetingTranscriptBotWatchdog`.

**Limits:** The source preserves speaker/timing fields while changing text. PII filtering is based on the local detector and does not prove all sensitive information has been removed. The manual transcript-fetch endpoint itself returns the provider transcript; it does not call this cleanup service.

## 8. AI meeting reports

**Purpose:** Convert the transcript into a structured meeting record.

Output fields:

- Title, meeting date when available, and topic.
- Summary and topics discussed.
- Decisions.
- Action items with task, owner and due text where available.
- Risks/blockers and next steps.
- Model identifier.

Reports can be requested/regenerated in the assistant. The finished-meeting watchdog can also generate and store a report automatically. The frontend supports editing transcript lines and sharing the transcript/report with the meeting notebook.

- Input transcript text is locally redacted before the report model call.
- The prompt asks for narrative in the meeting's language and facts drawn only from the transcript.
- Backend: `MeetingReportService`, `AssistantService`, `AiProviderClient`.
- API: `POST /api/assistant/bots/{platform}/{nativeMeetingId}/report`.
- Frontend: `use-meeting-assistant`, `components/assistant/meeting-report-view.tsx`, and notebook assistant-share panel.

**Limits:** An empty transcript cannot produce a report. Model/provider failure is surfaced or logged depending on the manual/automatic path. Structured output and prompts reduce ambiguity but do not eliminate hallucination. Publishing/sharing is separate from manual generation; the backend automatic path also stores generated results.

## 9. Meeting-report actions become notebook tasks

**Purpose:** Make report follow-ups actionable in the meeting notebook.

- When a report is stored/published, its `actionItems` can populate the notebook's Yapılacaklar list.
- Generated tasks are marked with source `AI` and remain editable.
- Task titles can include the model-returned owner/due text; this text is not equivalent to automatically resolving a real user account or calendar deadline.
- Duplicate task titles already present are skipped to reduce repeated imports.
- Backend: `MeetingAssistantShareService`, `MeetingNoteService.addReportActionItems`, `MeetingTodo`.

**Classification:** This is a user-visible use of AI output, but importing it is ordinary code. It does not make another model call, and should not be counted as a separate AI generation workload.

## 10. AI-assisted task handover when someone leaves a team

**Purpose:** Reassign a departing member's open action items to remaining team members.

- Triggered by the team-change/leave workflow after the departure transaction commits.
- Model input: pseudonymous member/task IDs, remaining members' job titles, their open-task counts, lead status, and redacted/truncated task titles/descriptions.
- The model suggests an owner for each task based on job fit and load.
- Backend accepts only known task/member IDs. Invalid/missing assignments fall back to the remaining founder/team lead, or a remaining member.
- The assignments are actually saved and recipients receive task-assigned notifications. This is automated handover, not merely a suggestion screen.
- If the AI call fails, the fallback ownership path still handles the tasks; the original departure is not undone.
- Backend: `TaskHandoverService`, triggered from `TeamChangeService`.

## Providers, models and configuration

| Workload | Configuration/default in source |
|---|---|
| LLM provider selection | `AI_PROVIDER`; application YAML defaults to `openai` |
| Profile parsing and syllabus extraction, OpenAI | `OPENAI_MODEL`, default `gpt-4o-mini` |
| Profile parsing and syllabus extraction, OpenRouter | `OPENROUTER_MODEL`, default `openai/gpt-4o-mini` |
| Reports, transcript cleanup, task handover via OpenRouter | `OPENROUTER_REPORT_MODEL`, default falling back to `OPENROUTER_MODEL` |
| Reports/cleanup/handover via OpenAI | Same configured OpenAI profile model; no separate OpenAI report-model property in this code |
| Semantic matching, OpenAI | `OPENAI_EMBEDDING_MODEL`, default `text-embedding-3-small` |
| Semantic matching, OpenRouter | `OPENROUTER_EMBEDDING_MODEL`, default `openai/text-embedding-3-small` |
| Speech-to-text provider | `MEETING_PROVIDER_BASE_URL` / `MEETING_PROVIDER_API_KEY`; recognizer model managed outside this repository |
| Local OCR | Tesseract, default languages `tur+eng`; `TESSERACT_*` settings |

Model calls use server-side provider credentials. Frontend wrappers call the backend/proxies; profile document upload/parsing also supports direct authenticated backend upload to work around frontend upload limits. A meeting-report request supports a model override. Report-style calls include compatibility fallbacks for provider output-format/reasoning support; these are not a general fallback to another provider or an offline model.

**Configuration nuance:** `MentorRecommendationService` reads `AI_PROVIDER` with an `openrouter` fallback while application YAML/AiProviderClient default to `openai`. Set `AI_PROVIDER` explicitly; do not assume all default paths select the same provider. Mismatch/failure can put recommendations onto the deterministic fallback.

## Supporting features that are not additional LLM calls

- PDFBox text extraction and Tesseract OCR prepare document text. OCR is local recognition, not an OpenAI/OpenRouter generation request.
- `LocalPiiRedactionService` uses local detection/replacement; it is not an AI anonymization guarantee.
- `TechnologyInferenceService` uses explicit Java evidence rules to enrich technology tags; it is not an extra model.
- “Neden önerildi?” reasons, matching fallback scores and mentor comparison presentation use deterministic logic or existing recommendation output.
- Notebook synchronization/collaborative notes use Yjs, STOMP, Redis and ordinary persistence, not AI writing.
- Sharing, S3 storage, exporting reports, bot capacity checks and notifications support AI workflows without making their own generation calls.
- Program session/hour totals, exports, dashboards, account permissions, badges, Office Hours and basic scheduling are not AI features merely because they sit beside these workflows.
- The fixture-based redesigned student workspace is not evidence of a new working AI endpoint. No separate general-purpose chatbot, image generation, or AI video/quiz grading feature was found in the inspected merged code.

## Source map

The following immutable backend links point to the exact snapshot used for the inventory:

- [AiProviderClient](https://github.com/DPS-Turkiye/batch2-teknokent-backend/blob/4131cce28edbb45638e4dc6418c6dd371bb975cc/src/main/java/com/dps/teknokent/service/AiProviderClient.java)
- [NativeProfileParserService](https://github.com/DPS-Turkiye/batch2-teknokent-backend/blob/4131cce28edbb45638e4dc6418c6dd371bb975cc/src/main/java/com/dps/teknokent/service/NativeProfileParserService.java)
- [ProfileAnalysisService](https://github.com/DPS-Turkiye/batch2-teknokent-backend/blob/4131cce28edbb45638e4dc6418c6dd371bb975cc/src/main/java/com/dps/teknokent/service/ProfileAnalysisService.java)
- [PgVectorMentorRetrievalService](https://github.com/DPS-Turkiye/batch2-teknokent-backend/blob/4131cce28edbb45638e4dc6418c6dd371bb975cc/src/main/java/com/dps/teknokent/service/PgVectorMentorRetrievalService.java)
- [MentorRecommendationService](https://github.com/DPS-Turkiye/batch2-teknokent-backend/blob/4131cce28edbb45638e4dc6418c6dd371bb975cc/src/main/java/com/dps/teknokent/service/MentorRecommendationService.java)
- [ProgramMatchingService](https://github.com/DPS-Turkiye/batch2-teknokent-backend/blob/4131cce28edbb45638e4dc6418c6dd371bb975cc/src/main/java/com/dps/teknokent/service/ProgramMatchingService.java)
- [SyllabusPhaseService](https://github.com/DPS-Turkiye/batch2-teknokent-backend/blob/4131cce28edbb45638e4dc6418c6dd371bb975cc/src/main/java/com/dps/teknokent/service/SyllabusPhaseService.java)
- [AssistantService](https://github.com/DPS-Turkiye/batch2-teknokent-backend/blob/4131cce28edbb45638e4dc6418c6dd371bb975cc/src/main/java/com/dps/teknokent/service/AssistantService.java)
- [MeetingProviderClient](https://github.com/DPS-Turkiye/batch2-teknokent-backend/blob/4131cce28edbb45638e4dc6418c6dd371bb975cc/src/main/java/com/dps/teknokent/service/MeetingProviderClient.java)
- [MeetingTranscriptBotWatchdog](https://github.com/DPS-Turkiye/batch2-teknokent-backend/blob/4131cce28edbb45638e4dc6418c6dd371bb975cc/src/main/java/com/dps/teknokent/service/MeetingTranscriptBotWatchdog.java)
- [TranscriptCleanupService](https://github.com/DPS-Turkiye/batch2-teknokent-backend/blob/4131cce28edbb45638e4dc6418c6dd371bb975cc/src/main/java/com/dps/teknokent/service/TranscriptCleanupService.java)
- [MeetingReportService](https://github.com/DPS-Turkiye/batch2-teknokent-backend/blob/4131cce28edbb45638e4dc6418c6dd371bb975cc/src/main/java/com/dps/teknokent/service/MeetingReportService.java)
- [MeetingAssistantShareService](https://github.com/DPS-Turkiye/batch2-teknokent-backend/blob/4131cce28edbb45638e4dc6418c6dd371bb975cc/src/main/java/com/dps/teknokent/service/MeetingAssistantShareService.java)
- [MeetingNoteService](https://github.com/DPS-Turkiye/batch2-teknokent-backend/blob/4131cce28edbb45638e4dc6418c6dd371bb975cc/src/main/java/com/dps/teknokent/service/MeetingNoteService.java)
- [TaskHandoverService](https://github.com/DPS-Turkiye/batch2-teknokent-backend/blob/4131cce28edbb45638e4dc6418c6dd371bb975cc/src/main/java/com/dps/teknokent/service/TaskHandoverService.java)
- [TechnologyInferenceService](https://github.com/DPS-Turkiye/batch2-teknokent-backend/blob/4131cce28edbb45638e4dc6418c6dd371bb975cc/src/main/java/com/dps/teknokent/service/TechnologyInferenceService.java)

Frontend integration references at the inspected frontend snapshot:

- [hooks/use-cv-parse.ts](https://github.com/DPS-Turkiye/batch-2-teknokent-web/blob/a1c50fa061a9c7b8acaaa1d1519c616ca06ffb47/src/hooks/use-cv-parse.ts)
- [hooks/use-mentor-onboarding.ts](https://github.com/DPS-Turkiye/batch-2-teknokent-web/blob/a1c50fa061a9c7b8acaaa1d1519c616ca06ffb47/src/hooks/use-mentor-onboarding.ts)
- [hooks/use-meeting-assistant.ts](https://github.com/DPS-Turkiye/batch-2-teknokent-web/blob/a1c50fa061a9c7b8acaaa1d1519c616ca06ffb47/src/hooks/use-meeting-assistant.ts)
- [hooks/use-program-launch.ts](https://github.com/DPS-Turkiye/batch-2-teknokent-web/blob/a1c50fa061a9c7b8acaaa1d1519c616ca06ffb47/src/hooks/use-program-launch.ts)
- [hooks/use-program-curriculum.ts](https://github.com/DPS-Turkiye/batch-2-teknokent-web/blob/a1c50fa061a9c7b8acaaa1d1519c616ca06ffb47/src/hooks/use-program-curriculum.ts)
- [components/assistant/meeting-report-view.tsx](https://github.com/DPS-Turkiye/batch-2-teknokent-web/blob/a1c50fa061a9c7b8acaaa1d1519c616ca06ffb47/src/components/assistant/meeting-report-view.tsx)
- [components/notes/meeting-assistant-share-panel.tsx](https://github.com/DPS-Turkiye/batch-2-teknokent-web/blob/a1c50fa061a9c7b8acaaa1d1519c616ca06ffb47/src/components/notes/meeting-assistant-share-panel.tsx)

## Verification performed for this document

Read the graph map and confirmed the features in fetched main-branch source, traced every AiProviderClient consumer, checked the external transcription client, automatic post-meeting pipeline, controllers and frontend callers. No AI requests, new tests, production mutations, source-code edits or secret reads were performed. This document remains local in Reports.
