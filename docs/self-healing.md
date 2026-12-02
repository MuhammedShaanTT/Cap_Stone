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
