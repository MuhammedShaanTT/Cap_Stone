# Self-healing locators

PPD Month 4 ("failure diagnosis, locator ranking, confidence-aware repair, verification") and the
*Self-healing* success criterion ("controlled locator change, candidate repair, confidence score
and verification", evidence: before/after and audit record).

## What happens during a run

1. A step fails because its locator matches nothing (`LOCATOR_NOT_FOUND`) and the app is still
   running. Crashes, assertion failures on a found element and timeouts are **not** healed.
2. The executor reads the screen (`driver.getPageSource()`, UiAutomator2 XML) and a screenshot.
3. `LocatorRanker` scores every visible element (deterministic, no LLM):

   | Signal | Weight | Meaning |
   |---|---|---|
   | identity | 0.60 | similarity of the element's resource id, content-desc or text to the old locator (shared word tokens, edit distance; only an exact match scores 1.0; labels count 0.9× an id) |
   | hint | 0.20 | words of the step description found on the element (weight moves to identity when there is no description) |
   | action fit | 0.20 | clickable for CLICK, a text field for TYPE, a labelled element for ASSERT/WAIT |

   Penalties: −0.15 if the new selector is not unique on the screen, −0.10 if only an index-based
   XPath identifies the element, and up to −0.20 when two candidates are within 0.20 of each other
   (the choice would be a guess). Elements with identity and hint both below 0.30 are ignored.
   The new selector is the most stable unique one: resource id, then content-desc, then text, then XPath.
4. Candidates at or above `min-confidence` (0.5) are tried in order, up to `max-attempts` (3).
   A trial is the step itself with the new locator, so CLICK must click, ASSERT must see the
   expected text, etc. The first one that passes is the repair; the step is reported as `HEALED`
   and the run continues. Later steps with the same broken locator reuse the repair.
5. The processor records, per broken locator:
   - evidence artifacts: `UI_HIERARCHY` (`healing-step-N.xml`) and `SCREENSHOT` (`healing-step-N.png`);
   - a `FailureAnalysis` (category `LOCATOR_CHANGE`, model `maqp-locator-ranker`, version `locator-ranker-v1`, top candidates as hypotheses);
   - a `HealingProposal` with every ranked candidate, its confidence, rationale and trial outcome, the patch, and an audit trail.
6. If the run passed, a **verification run** is queued: same test case and app version, healed
   locators applied as `locatorOverrides`, self-healing off. Its result is stored as a
   `RepairVerification` and moves the proposal to `VERIFIED` or `VERIFICATION_FAILED`.
7. The test case changes only when a person approves (`POST /api/v1/healing-proposals/{id}/approve`).
   Approval refuses if the step changed since the proposal was made.

## Proposal statuses

`VERIFYING` → `VERIFIED` | `VERIFICATION_FAILED`; `UNVERIFIED` (healed, but the run failed later or
verification is off); `NO_REPAIR` (no candidate passed); then `APPLIED` or `REJECTED` by a person.
Only `VERIFIED` and `UNVERIFIED` can be applied. Every change is appended to `auditTrail` with the actor.

A run that passed only thanks to healing ends `PASSED` with `healed: true`, and its step results show `HEALED`.

## Configuration (`app.healing.*`)

| Property | Env | Default |
|---|---|---|
| `enabled` | `HEALING_ENABLED` | `true` |
| `min-confidence` | `HEALING_MIN_CONFIDENCE` | `0.5` |
| `max-attempts` | `HEALING_MAX_ATTEMPTS` | `3` |
| `max-candidates` | `HEALING_MAX_CANDIDATES` | `5` |
| `candidate-timeout-seconds` | `HEALING_CANDIDATE_TIMEOUT_SECONDS` | `3` |
| `verify-repairs` | `HEALING_VERIFY_REPAIRS` | `true` |

## For the experiment (PPD §10)

Each proposal holds what the self-healing metrics need: repair success (`VERIFIED` vs
`VERIFICATION_FAILED` / `NO_REPAIR`), false repairs (verified but `REJECTED` by a reviewer),
repair time (in-run trial durations in the run log, verification run duration), and human
intervention (`APPLIED`/`REJECTED` entries in the audit trail). Baseline: run the same controlled
locator change with `HEALING_ENABLED=false`.

## Known limits (v1)

- Only the current screen is searched; an element that moved to another screen is not found.
- No memory of what the element looked like when the test last passed; ranking uses the old
  locator text, the step description and the action. Storing a fingerprint of each element on
  passing runs would make ranking stronger.
- A TYPE trial on a wrong but plausible text field cannot be detected in-session; the verification
  run and the reviewer catch it.
- Not yet exercised on a real device or emulator; covered by unit tests with a recorded page source.

## AI healing agent

The ranker above handles a renamed element on the same screen. The AI agent covers what it cannot:
it reviews every ranker proposal, and it also takes runs that failed with `ASSERTION_FAILED`,
`TIMEOUT`, `CRASH` or an unhealed `LOCATOR_NOT_FOUND` (a `FAILURE` proposal, status `NEEDS_REVIEW`).
For those runs the executor saves the screen's page source (`failure.xml`) next to `failure.png`.

### The loop (`runner/healing/agent/HealingAgent`, prompt version `healing-agent-v1`)

Each turn the model gets the steps, the failure, the ranker's candidates, the saved screen, the most
similar past decisions, earlier attempts and the reviewer's Redo note. It answers with one JSON tool
call:

| Tool | What it returns |
|---|---|
| `list_screen {filter}` | Elements on the saved screen with a locator for each |
| `check_locator {locator}` | How many elements match, which one, whether it suits the action, whether it was rejected before |
| `recall_decisions {query}` | Past Accept / Reject / Redo decisions for the same app |
| `propose_fix {kind, step, …}` | Ends the attempt: `locator`, `value`, `wait` (500–30 000 ms, inserted before the step) or `app_bug` |

The model's answer is never trusted on its own. `FixApplier` refuses a locator that does not match
exactly one element on the screen (or that is not a text field for `TYPE`). It also refuses an
expected text that differs from what the element shows, an over-long wait, and any fix the reviewer
rejected for that step. The refusal goes back to the model, which tries again. After `AGENT_MAX_TURNS`
calls without an acceptable fix, the attempt ends as `FAILED` with the reason.

Providers come from `LlmRouter`: `app.llm.order` (Gemini, then the local Gemma by default), with a
requested provider moved to the front. A provider that throws (offline, HTTP 429, timeout) or gives
two unusable replies in a row hands the same transcript to the next one. Every turn is stored in
`healing_agent_attempts.steps`, so the page can show how the agent reached its answer.

### Verification and decision

The patched step list goes into a clean re-run (`TestRun.stepsOverride`, `verifiesAgentAttemptId`,
healing off). The test case itself is untouched. If the agent picks the same locator as a ranker
repair, the ranker's re-run is reused. An `app_bug` has nothing to re-run. Then the attempt is `READY`
and the reviewer decides:

- **Accept** writes the patched steps into the test case (refused if the test case changed since,
  or if the re-run failed) and sets the proposal to `APPLIED`, or `APP_BUG` for an app bug.
- **Reject** closes the proposal as `REJECTED` without changes.
- **Redo** starts a new attempt with the reviewer's note, on the other model unless one is chosen.
  A re-run of the abandoned fix that has not started yet is cancelled.

### Learning (`HealingMemoryService`, collection `healing_memory`)

Every decision on a ranker or agent fix is stored with the app package, step, failure and the
reviewer's words. Similar past decisions (token overlap on locator, step description, failure and
feedback, plus a bonus for the same broken locator) are put in the prompt as examples. Rejected and
redone fixes for the same target are refused outright.
`GET /api/v1/projects/{projectId}/healing-memory/export` returns the history as JSONL in chat format:
accepted fixes are labelled `good`, the rest `bad`, ready for supervised fine-tuning or preference
tuning of the local model.

### API

| Method | Endpoint | |
|---|---|---|
| `GET` | `/api/v1/ai/providers` | Configured models and whether they answer |
| `GET` | `/api/v1/projects/{projectId}/healing-agent/attempts` | All attempts in the project |
| `GET` | `/api/v1/healing-proposals/{id}/agent` | Attempts on one proposal |
| `POST` | `/api/v1/healing-proposals/{id}/agent/run` | Start the agent (`{"provider": "gemini" \| "gemma"}` optional) |
| `POST` | `/api/v1/healing-proposals/{id}/agent/decision` | `{"decision": "ACCEPT" \| "REJECT" \| "REDO", "note": "…", "provider": "…"}` |
| `GET` | `/api/v1/projects/{projectId}/healing-memory` | Reviewed fixes |
| `GET` | `/api/v1/projects/{projectId}/healing-memory/export` | JSONL dataset |

### For the experiment

Each attempt stores the provider and model, every turn with its duration, the fix, its confidence,
the re-run verdict and the reviewer's decision. That covers repair success per model (Gemini against
local Gemma), turns and time to a fix, false repairs (fixes rejected or sent back), and how often the
examples from past decisions were used (`learnedFrom`).
