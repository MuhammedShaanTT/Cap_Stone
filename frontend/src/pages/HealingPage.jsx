import React, { useState, useEffect, useCallback } from 'react';
import { useParams } from 'react-router-dom';
import { healingService } from '../services/healingService';
import { useToast } from '../context/ToastContext';
import { RefreshCw, Download } from 'lucide-react';
import { humanize } from '../utils/format';
import './HealingPage.css';

const STATUS_INFO = {
  VERIFYING: { label: 'Verifying', pill: 'pill-info', help: 'A clean re-run with the healed locator is queued.' },
  VERIFIED: { label: 'Verified', pill: 'pill-clean', help: 'The clean re-run passed. Apply it to update the test case.' },
  VERIFICATION_FAILED: { label: 'Verification failed', pill: 'pill-threat', help: 'The clean re-run failed, so this repair cannot be applied.' },
  UNVERIFIED: { label: 'Not re-run', pill: 'pill-warning', help: 'The step passed with the healed locator, but no clean re-run confirmed it.' },
  NO_REPAIR: { label: 'No repair found', pill: 'pill-threat', help: 'No candidate on the screen made the step pass. Fix this step by hand.' },
  NEEDS_REVIEW: { label: 'Needs review', pill: 'pill-warning', help: 'The run failed for a reason other than a missing element. The AI agent suggests a fix.' },
  APPLIED: { label: 'Applied', pill: 'pill-clean', help: 'The test case now has the fix.' },
  APP_BUG: { label: 'App bug', pill: 'pill-threat', help: 'Confirmed: the test is right and the app is wrong. The test case was left unchanged.' },
  REJECTED: { label: 'Rejected', pill: 'pill-warning', help: 'The test case was left unchanged.' }
};

const APPROVABLE = new Set(['VERIFIED', 'UNVERIFIED']);
const DECIDED = new Set(['APPLIED', 'REJECTED', 'APP_BUG']);
const BUSY_ATTEMPT = new Set(['RUNNING', 'VERIFYING']);

const ERROR_LABEL = {
  ASSERTION_FAILED: 'Wrong text',
  TIMEOUT: 'Timed out',
  CRASH: 'App crashed',
  LOCATOR_NOT_FOUND: 'Element missing'
};

const PROVIDER_LABEL = { gemini: 'Gemini', gemma: 'Gemma (local)' };

const ATTEMPT_INFO = {
  RUNNING: { label: 'Thinking', pill: 'pill-info' },
  VERIFYING: { label: 'Checking with a re-run', pill: 'pill-info' },
  READY: { label: 'Waiting for you', pill: 'pill-warning' },
  FAILED: { label: 'No fix found', pill: 'pill-threat' }
};

const FIX_LABEL = {
  LOCATOR: 'New locator',
  VALUE: 'New expected value',
  WAIT: 'Add a wait',
  APP_BUG: 'App bug, not a test problem'
};

const pct = (v) => `${Math.round((v || 0) * 100)}%`;
const when = (iso) => (iso ? new Date(iso).toLocaleString() : '');

function CandidateTable({ candidates }) {
  if (!candidates?.length) return null;
  return (
    <table className="meta-candidates-table">
      <thead>
        <tr>
          <th>#</th>
          <th>Candidate locator</th>
          <th>Confidence</th>
          <th>Trial</th>
          <th>Why</th>
        </tr>
      </thead>
      <tbody>
        {candidates.map((c, i) => (
          <tr key={`${c.newLocator}-${i}`} className={c.trialOutcome === 'PASSED' ? 'is-chosen' : ''}>
            <td>{i + 1}</td>
            <td>
              <div className="code-font">{c.newLocator}</div>
              {c.element && <div className="meta-candidate-element">{c.element}</div>}
            </td>
            <td>
              <div className="meta-confidence">
                <div className="meta-confidence-bar"><span style={{ width: pct(c.confidence) }} /></div>
                <span>{pct(c.confidence)}</span>
              </div>
            </td>
            <td>
              <span className={`meta-trial meta-trial-${(c.trialOutcome || 'NOT_TRIED').toLowerCase()}`}>
                {c.trialOutcome === 'NOT_TRIED' ? 'not tried' : (c.trialOutcome || '').toLowerCase()}
              </span>
              {c.trialMessage && <div className="meta-candidate-element">{c.trialMessage}</div>}
            </td>
            <td className="meta-candidate-why">{c.rationale}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}


function AiModelsBar({ info }) {
  if (!info) return null;
  const order = (info.order || []).map((id) => PROVIDER_LABEL[id] || id);
  return (
    <div className="meta-ai-models">
      <span className="meta-ai-models-title">AI models</span>
      {(info.providers || []).map((p) => (
        <span key={p.id} className="meta-ai-model" title={p.detail}>
          <span className={`meta-ai-dot ${p.reachable ? 'is-on' : p.configured ? 'is-warn' : ''}`} />
          {p.label} <span className="meta-mono meta-muted">{p.model}</span>
          {!p.reachable && <span className="meta-ai-model-detail">{p.detail}</span>}
        </span>
      ))}
      <span className="meta-ai-models-order">
        {order.length ? `Order: ${order.join(', then ')}` : 'No model set up'}
        {info.autoRun ? ' · suggests fixes automatically' : ''}
      </span>
    </div>
  );
}

function AgentSteps({ steps }) {
  if (!steps?.length) return null;
  return (
    <details className="meta-audit">
      <summary>How the agent worked it out ({steps.length} {steps.length === 1 ? 'step' : 'steps'})</summary>
      <ol className="meta-agent-steps">
        {steps.map((s, i) => (
          <li key={i}>
            <div>
              <strong>{s.tool}</strong>
              <span className="meta-muted"> · {PROVIDER_LABEL[s.provider] || s.provider} · {(s.durationMs / 1000).toFixed(1)} s</span>
            </div>
            {s.thought && <div className="meta-agent-thought">{s.thought}</div>}
            {s.args && s.args !== '{}' && <div className="meta-candidate-element code-font">{s.args}</div>}
            {s.observation && <pre className="meta-agent-observation">{s.observation}</pre>}
          </li>
        ))}
      </ol>
    </details>
  );
}

function AttemptBody({ attempt, rankerDiff }) {
  const info = ATTEMPT_INFO[attempt.status] || { label: attempt.status, pill: 'pill-info' };
  const by = attempt.provider ? `${PROVIDER_LABEL[attempt.provider] || attempt.provider} (${attempt.model})` : null;
  return (
    <>
      <div className="meta-agent-head">
        <div>
          <strong>Attempt {attempt.number}</strong>
          {by && <span className="meta-muted"> · {by}</span>}
          {attempt.confidence != null && <span className="meta-muted"> · {pct(attempt.confidence)} sure</span>}
        </div>
        <span className={`pill ${info.pill}`}>
          {info.label}
        </span>
      </div>
      {attempt.feedback && <div className="meta-agent-feedback">You asked: “{attempt.feedback}”</div>}
      {attempt.status === 'RUNNING' && (
        <div className="meta-muted meta-agent-line">
          The agent is reading the screen and past decisions. Gemma on a laptop CPU can take a few minutes.
        </div>
      )}
      {attempt.status === 'FAILED' && <div className="meta-agent-error">{attempt.error}</div>}
      {attempt.fixKind && (
        <div className="meta-agent-fix">
          <div className="meta-agent-fix-kind">{FIX_LABEL[attempt.fixKind] || attempt.fixKind}</div>
          <div className="meta-agent-explanation">{attempt.explanation}</div>
          {attempt.patchDiff && attempt.fixKind !== 'APP_BUG' && attempt.patchDiff !== rankerDiff && (
            <pre className="meta-diff-pre">{attempt.patchDiff}</pre>
          )}
          {attempt.patchDiff && attempt.patchDiff === rankerDiff && (
            <div className="meta-muted meta-agent-line">Same change as the ranker's repair above.</div>
          )}
          {attempt.verificationMessage && (
            <div className={`meta-agent-verify meta-agent-verify-${(attempt.verification || 'pending').toLowerCase()}`}>
              {attempt.verification === 'PASSED' ? 'Re-run passed. ' : attempt.verification === 'FAILED' ? 'Re-run failed. ' : ''}
              {attempt.verificationMessage}
            </div>
          )}
        </div>
      )}
      <AgentSteps steps={attempt.steps} />
      {attempt.learnedFrom?.length > 0 && (
        <details className="meta-audit">
          <summary>Learned from {attempt.learnedFrom.length} past {attempt.learnedFrom.length === 1 ? 'decision' : 'decisions'}</summary>
          <ul className="meta-agent-learned">
            {attempt.learnedFrom.map((l, i) => <li key={i}>{l}</li>)}
          </ul>
        </details>
      )}
    </>
  );
}

function AgentPanel({ proposal, attempts, busy, onRun, onDecide }) {
  const [redoOpen, setRedoOpen] = useState(false);
  const [note, setNote] = useState('');
  const [provider, setProvider] = useState('');
  const sorted = [...(attempts || [])].sort((a, b) => a.number - b.number);
  const latest = sorted[sorted.length - 1];
  const earlier = sorted.slice(0, -1);
  const closed = DECIDED.has(proposal.status);

  if (!latest) {
    if (closed) return null;
    return (
      <div className="meta-agent-panel">
        <div className="meta-agent-title">AI healing agent</div>
        <div className="meta-agent-line meta-muted">The agent has not looked at this one yet.</div>
        <div className="meta-proposal-actions">
          <button className="btn btn-primary" disabled={busy} onClick={() => onRun(proposal, '')}>Ask the AI agent</button>
          <button className="btn btn-secondary" disabled={busy} onClick={() => onRun(proposal, 'gemma')}>Ask Gemma (local)</button>
        </div>
      </div>
    );
  }

  const canAccept = !closed && latest.status === 'READY' && latest.fixKind && latest.verification !== 'FAILED';
  const canDecide = !closed && latest.status !== 'RUNNING';
  const acceptLabel = latest.fixKind === 'APP_BUG' ? 'Accept: mark as app bug' : 'Accept';

  return (
    <div className="meta-agent-panel">
      <div className="meta-agent-title">AI healing agent</div>
      <AttemptBody attempt={latest} rankerDiff={proposal.patchDiff} />

      {latest.decision && (
        <div className="meta-agent-line meta-muted">
          You chose {latest.decision.toLowerCase()}{latest.decisionNote ? `: “${latest.decisionNote}”` : ''}
        </div>
      )}

      {canDecide && (
        <div className="meta-agent-decision">
          <div className="meta-agent-question">
            {latest.status === 'FAILED' ? 'The agent could not find a fix. Try again or reject it.'
              : latest.status === 'VERIFYING' ? 'The fix is being checked on the emulator. You can still redo or reject it.'
              : latest.verification === 'FAILED' ? 'The re-run with this fix failed, so it cannot be accepted.'
              : 'Do you want to apply this fix?'}
          </div>
          <div className="meta-proposal-actions">
            <button className="btn btn-primary" disabled={busy || !canAccept} onClick={() => onDecide(proposal, 'ACCEPT')}
              title={canAccept ? '' : 'Only a fix whose re-run passed can be accepted'}>
              {acceptLabel}
            </button>
            <button className="btn btn-secondary" disabled={busy} onClick={() => onDecide(proposal, 'REJECT')}>Reject</button>
            <button className="btn btn-secondary" disabled={busy} onClick={() => setRedoOpen((v) => !v)}>Redo</button>
          </div>
          {redoOpen && (
            <div className="meta-agent-redo">
              <textarea className="meta-input" value={note} onChange={(e) => setNote(e.target.value)}
                placeholder="What should the agent do differently? (optional) e.g. “Wrong button, it is the start arrow”" />
              <div className="meta-agent-redo-row">
                <select className="meta-input" value={provider} onChange={(e) => setProvider(e.target.value)}>
                  <option value="">Other model (second opinion)</option>
                  <option value="gemini">Gemini</option>
                  <option value="gemma">Gemma (local)</option>
                </select>
                <button className="btn btn-primary" disabled={busy} onClick={() => {
                  onDecide(proposal, 'REDO', note, provider);
                  setRedoOpen(false);
                  setNote('');
                }}>Run the agent again</button>
              </div>
            </div>
          )}
        </div>
      )}

      {earlier.length > 0 && (
        <details className="meta-audit">
          <summary>Earlier attempts ({earlier.length})</summary>
          <div className="meta-agent-earlier">
            {earlier.map((a) => (
              <div key={a.id} className="meta-agent-earlier-item">
                <AttemptBody attempt={a} rankerDiff={proposal.patchDiff} />
                {a.decision && <div className="meta-muted meta-agent-line">You chose {a.decision.toLowerCase()}{a.decisionNote ? `: “${a.decisionNote}”` : ''}</div>}
              </div>
            ))}
          </div>
        </details>
      )}
    </div>
  );
}

function LearnedPanel({ items, onDownload }) {
  const counts = items.reduce((acc, m) => ({ ...acc, [m.decision]: (acc[m.decision] || 0) + 1 }), {});
  return (
    <div className="meta-learned">
      <div>
        <strong>What the agent has learned</strong>
        <div className="meta-muted">
          {items.length === 0
            ? 'Nothing yet. Every Accept, Reject and Redo is remembered and shown to the agent on similar failures.'
            : `${items.length} reviewed ${items.length === 1 ? 'fix' : 'fixes'}: ${counts.ACCEPTED || 0} accepted, ${counts.REJECTED || 0} rejected, ${counts.REDO || 0} sent back. The agent sees the most similar ones as examples and never repeats a rejected fix.`}
        </div>
      </div>
      <button className="btn btn-secondary" disabled={items.length === 0} onClick={onDownload} title="JSONL dataset for fine-tuning a model later">
        <Download size={16} /> Export dataset
      </button>
    </div>
  );
}

function ProposalCard({ proposal, attempts, busy, onApprove, onReject, onRun, onDecide }) {
  const info = STATUS_INFO[proposal.status] || { label: proposal.status, pill: 'pill-info', help: '' };
  const steps = [proposal.stepOrder, ...(proposal.additionalStepOrders || [])].join(', ');
  return (
    <div className="meta-proposal-card">
      <div className="meta-proposal-header">
        <div className="meta-proposal-head-left">
          <div>
            <h3 className="meta-proposal-title">
              Step {steps} · {humanize(proposal.action)}
              {proposal.kind === 'FAILURE' && <> · {ERROR_LABEL[proposal.errorType] || humanize(proposal.errorType)}</>}
            </h3>
            <div className="meta-proposal-target">
              {proposal.kind === 'FAILURE'
                ? `${proposal.oldLocator || ''}${proposal.oldLocator ? ': ' : ''}${proposal.errorMessage || ''}`
                : `${proposal.oldLocator} → ${proposal.healedLocator || 'no working replacement'}`}
            </div>
            <div className="meta-proposal-meta">
              Test run {proposal.testRunId} · {when(proposal.createdAt)}
            </div>
          </div>
        </div>
        <div className="meta-proposal-badges">
          {proposal.kind !== 'FAILURE' && <span className="meta-mono meta-muted">{pct(proposal.confidence)} confidence</span>}
          <span className={`pill ${info.pill}`}>{info.label}</span>
        </div>
      </div>

      <div className="meta-proposal-body">
        <div className="meta-proposal-hypo-box">
          <strong>{info.help}</strong>
          {proposal.note && proposal.kind !== 'FAILURE' && <div>{proposal.note}</div>}
          {proposal.rejectionReason && <div>Reason: {proposal.rejectionReason}</div>}
        </div>

        <CandidateTable candidates={proposal.candidates} />

        {proposal.patchDiff && (
          <div className="meta-proposal-diff-box">
            <div className="meta-diff-header">
              <span>Change to the test case</span>
            </div>
            <pre className="meta-diff-pre">{proposal.patchDiff}</pre>
          </div>
        )}

        {proposal.auditTrail?.length > 0 && (
          <details className="meta-audit">
            <summary>Audit trail ({proposal.auditTrail.length})</summary>
            <ol>
              {proposal.auditTrail.map((a, i) => (
                <li key={i}>
                  <span className="meta-audit-when">{when(a.at)}</span>{' '}
                  <strong>{humanize(a.event)}</strong> by {a.actor}
                  {a.detail && <div className="meta-candidate-element">{a.detail}</div>}
                </li>
              ))}
            </ol>
          </details>
        )}

        <AgentPanel proposal={proposal} attempts={attempts} busy={busy} onRun={onRun} onDecide={onDecide} />

        {!DECIDED.has(proposal.status) && !(attempts?.length) && proposal.kind !== 'FAILURE' && (
          <div className="meta-proposal-actions">
            {APPROVABLE.has(proposal.status) && (
              <button onClick={() => onApprove(proposal)} disabled={busy} className="btn btn-primary">
                Apply to test case
              </button>
            )}
            <button onClick={() => onReject(proposal)} disabled={busy} className="btn btn-secondary">
              Reject
            </button>
          </div>
        )}
      </div>

    </div>
  );
}

export default function HealingPage() {
  const { projectId } = useParams();
  const { notifySuccess, notifyError } = useToast();

  const [proposals, setProposals] = useState([]);
  const [attempts, setAttempts] = useState([]);
  const [learned, setLearned] = useState([]);
  const [models, setModels] = useState(null);
  const [loading, setLoading] = useState(true);
  const [busyId, setBusyId] = useState(null);

  const refresh = useCallback(async () => {
    if (!projectId) return;
    const [p, a, l] = await Promise.all([
      healingService.listProposals(projectId),
      healingService.agentAttempts(projectId).catch(() => []),
      healingService.learned(projectId).catch(() => [])
    ]);
    setProposals(p || []);
    setAttempts(a || []);
    setLearned(l || []);
  }, [projectId]);

  const load = useCallback(async () => {
    if (!projectId) return;
    setLoading(true);
    try {
      await refresh();
    } catch (err) {
      notifyError(err.message || 'Could not load healing proposals');
    } finally {
      setLoading(false);
    }
    healingService.providers().then(setModels).catch(() => setModels(null));
  }, [projectId, refresh, notifyError]);

  useEffect(() => {
    load();
  }, [load]);

  // While the agent is thinking or a fix is being re-run, keep the page up to date.
  const agentBusy = attempts.some((a) => BUSY_ATTEMPT.has(a.status));
  useEffect(() => {
    if (!agentBusy) return undefined;
    const t = setInterval(() => refresh().catch(() => {}), 4000);
    return () => clearInterval(t);
  }, [agentBusy, refresh]);

  const byProposal = attempts.reduce((acc, a) => {
    (acc[a.proposalId] = acc[a.proposalId] || []).push(a);
    return acc;
  }, {});

  const runAgent = async (proposal, provider) => {
    setBusyId(proposal.id);
    try {
      await healingService.runAgent(proposal.id, provider);
      await refresh();
      notifySuccess('The AI agent is looking at it');
    } catch (err) {
      notifyError(err.message || 'Could not start the agent');
    } finally {
      setBusyId(null);
    }
  };

  const decideAgent = async (proposal, decision, note = '', provider = '') => {
    setBusyId(proposal.id);
    try {
      await healingService.decide(proposal.id, decision, note, provider);
      await refresh();
      notifySuccess(decision === 'ACCEPT' ? 'Fix applied'
        : decision === 'REJECT' ? 'Rejected, test case unchanged'
        : 'The agent is trying again with your note');
    } catch (err) {
      notifyError(err.message || 'Action failed');
    } finally {
      setBusyId(null);
    }
  };

  const decide = async (proposal, action) => {
    setBusyId(proposal.id);
    try {
      const updated = action === 'approve'
        ? await healingService.approve(proposal.id)
        : await healingService.reject(proposal.id, window.prompt('Reason for rejecting (optional)') || '');
      setProposals((prev) => prev.map((p) => (p.id === updated.id ? updated : p)));
      healingService.learned(projectId).then((l) => setLearned(l || [])).catch(() => {});
      notifySuccess(action === 'approve' ? 'Test case now uses the healed locator' : 'Rejected, test case unchanged');
    } catch (err) {
      notifyError(err.message || 'Action failed');
    } finally {
      setBusyId(null);
    }
  };

  const open = proposals.filter((p) => !DECIDED.has(p.status)).length;

  return (
    <div className="meta-healing-page">
      <div className="meta-page-header">
        <div>
          <h1 className="meta-page-title">Self-healing</h1>
          <p className="meta-page-sub">
            When a test step fails, the runner and the AI agent (Gemini, with Gemma on this computer as a
            backup) look at the screen, propose one fix and check it with a clean re-run. Nothing changes
            in your test cases until you accept it.
          </p>
        </div>
        <div className="meta-header-actions">
          <button onClick={load} className="btn btn-secondary" disabled={loading} title="Reload proposals" aria-label="Reload proposals"><RefreshCw size={16} /></button>
        </div>
      </div>

      <AiModelsBar info={models} />

      <div className="meta-how-healing-works">
        <div className="meta-how-step">
          <div className="meta-how-num">1</div>
          <div className="meta-how-info">
            <strong>Rank and try</strong>
            <span>A broken locator is repaired from the elements on screen, tried in the same session.</span>
          </div>
        </div>
        <div className="meta-how-step">
          <div className="meta-how-num">2</div>
          <div className="meta-how-info">
            <strong>AI agent suggests</strong>
            <span>It reads the screen and your past decisions, then proposes a new locator, text, wait or an app bug.</span>
          </div>
        </div>
        <div className="meta-how-step">
          <div className="meta-how-num">3</div>
          <div className="meta-how-info">
            <strong>Verify, then you decide</strong>
            <span>A clean re-run checks the fix; you accept, reject or ask for a redo. It learns from each answer.</span>
          </div>
        </div>
      </div>

      <div className="meta-proposals-container">
        {loading ? (
          <div className="meta-loading-box">
            <div className="meta-spinner" />
            <div>Loading proposals</div>
          </div>
        ) : proposals.length === 0 ? (
          <div className="meta-widget-empty">
            <h3>No failures to heal so far</h3>
            <p>Proposals appear here when an Appium test run fails: a missing element, wrong text, a timeout or a crash.</p>
          </div>
        ) : (
          <>
            <div className="meta-proposals-summary">
              {proposals.length} {proposals.length === 1 ? 'proposal' : 'proposals'}, {open} waiting for a decision
            </div>
            {proposals.map((p) => (
              <ProposalCard
                key={p.id}
                proposal={p}
                attempts={byProposal[p.id]}
                busy={busyId === p.id}
                onApprove={(x) => decide(x, 'approve')}
                onReject={(x) => decide(x, 'reject')}
                onRun={runAgent}
                onDecide={decideAgent}
              />
            ))}
          </>
        )}
      </div>

      {!loading && (
        <LearnedPanel items={learned} onDownload={() => healingService.downloadDataset(projectId).catch((e) => notifyError(e.message))} />
      )}
    </div>
  );
}
