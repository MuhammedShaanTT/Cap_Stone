import React, { useState, useEffect, useCallback } from 'react';
import { useParams } from 'react-router-dom';
import { healingService } from '../services/healingService';
import { useToast } from '../context/ToastContext';
import './HealingPage.css';

const STATUS_INFO = {
  VERIFYING: { label: 'Verifying', pill: 'pill-info', help: 'A clean re-run with the healed locator is queued.' },
  VERIFIED: { label: 'Verified', pill: 'pill-clean', help: 'The clean re-run passed. Apply it to update the test case.' },
  VERIFICATION_FAILED: { label: 'Verification failed', pill: 'pill-threat', help: 'The clean re-run failed, so this repair cannot be applied.' },
  UNVERIFIED: { label: 'Not re-run', pill: 'pill-warning', help: 'The step passed with the healed locator, but no clean re-run confirmed it.' },
  NO_REPAIR: { label: 'No repair found', pill: 'pill-threat', help: 'No candidate on the screen made the step pass. Fix this step by hand.' },
  APPLIED: { label: 'Applied', pill: 'pill-clean', help: 'The test case now uses the healed locator.' },
  REJECTED: { label: 'Rejected', pill: 'pill-warning', help: 'The test case was left unchanged.' }
};

const APPROVABLE = new Set(['VERIFIED', 'UNVERIFIED']);
const DECIDED = new Set(['APPLIED', 'REJECTED']);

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

function ProposalCard({ proposal, busy, onApprove, onReject }) {
  const info = STATUS_INFO[proposal.status] || { label: proposal.status, pill: 'pill-info', help: '' };
  const steps = [proposal.stepOrder, ...(proposal.additionalStepOrders || [])].join(', ');
  return (
    <div className="meta-proposal-card">
      <div className="meta-proposal-header">
        <div className="meta-proposal-head-left">
          <span className="meta-proposal-icon">⚡</span>
          <div>
            <h3 className="meta-proposal-title">
              Step {steps} · {proposal.action}
            </h3>
            <div className="meta-proposal-target code-font">
              {proposal.oldLocator} &rarr; {proposal.healedLocator || 'no working replacement'}
            </div>
            <div className="meta-proposal-meta">
              Test run {proposal.testRunId} · {when(proposal.createdAt)}
            </div>
          </div>
        </div>
        <div className="meta-proposal-badges">
          <span className="pill pill-info">{pct(proposal.confidence)} confidence</span>
          <span className={`pill ${info.pill}`}>{info.label}</span>
        </div>
      </div>

      <div className="meta-proposal-body">
        <div className="meta-proposal-hypo-box">
          <strong>{info.help}</strong>
          {proposal.note && <div>{proposal.note}</div>}
          {proposal.rejectionReason && <div>Reason: {proposal.rejectionReason}</div>}
        </div>

        <CandidateTable candidates={proposal.candidates} />

        {proposal.patchDiff && (
          <div className="meta-proposal-diff-box">
            <div className="meta-diff-header">
              <span>CHANGE TO THE TEST CASE</span>
            </div>
            <pre className="code-font meta-diff-pre">{proposal.patchDiff}</pre>
          </div>
        )}

        {proposal.auditTrail?.length > 0 && (
          <details className="meta-audit">
            <summary>Audit trail ({proposal.auditTrail.length})</summary>
            <ol>
              {proposal.auditTrail.map((a, i) => (
                <li key={i}>
                  <span className="meta-audit-when">{when(a.at)}</span>{' '}
                  <strong>{a.event}</strong> by {a.actor}
                  {a.detail && <div className="meta-candidate-element">{a.detail}</div>}
                </li>
              ))}
            </ol>
          </details>
        )}

        {!DECIDED.has(proposal.status) && (
          <div className="meta-proposal-actions">
            {APPROVABLE.has(proposal.status) && (
              <button onClick={() => onApprove(proposal)} disabled={busy} className="btn btn-primary">
                Apply to test case
              </button>
            )}
            <button onClick={() => onReject(proposal)} disabled={busy} className="btn btn-outline">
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
  const [loading, setLoading] = useState(true);
  const [busyId, setBusyId] = useState(null);

  const load = useCallback(async () => {
    if (!projectId) return;
    setLoading(true);
    try {
      setProposals((await healingService.listProposals(projectId)) || []);
    } catch (err) {
      notifyError(err.message || 'Could not load healing proposals');
    } finally {
      setLoading(false);
    }
  }, [projectId, notifyError]);

  useEffect(() => {
    load();
  }, [load]);

  const decide = async (proposal, action) => {
    setBusyId(proposal.id);
    try {
      const updated = action === 'approve'
        ? await healingService.approve(proposal.id)
        : await healingService.reject(proposal.id, window.prompt('Reason for rejecting (optional)') || '');
      setProposals((prev) => prev.map((p) => (p.id === updated.id ? updated : p)));
      notifySuccess(action === 'approve' ? 'Test case updated with the healed locator.' : 'Proposal rejected. Test case unchanged.');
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
          <h1 className="meta-page-title">Self-Healing Locators</h1>
          <p className="meta-page-sub">
            When a test step's locator matches nothing, the runner ranks elements on the current screen,
            tries the most confident ones, and verifies a repair with a clean re-run. Nothing changes in
            your test cases until you apply it.
          </p>
        </div>
        <div className="meta-header-actions">
          <button onClick={load} className="btn btn-primary" disabled={loading}>Refresh</button>
        </div>
      </div>

      <div className="meta-how-healing-works">
        <div className="meta-how-step">
          <div className="meta-how-num">01</div>
          <div className="meta-how-info">
            <strong>Rank candidates</strong>
            <span>Resource id, label and step-description similarity plus action fit, scored 0–100%.</span>
          </div>
        </div>
        <div className="meta-how-divider">&rarr;</div>
        <div className="meta-how-step">
          <div className="meta-how-num">02</div>
          <div className="meta-how-info">
            <strong>Try in the same session</strong>
            <span>The step runs with each confident candidate until one passes.</span>
          </div>
        </div>
        <div className="meta-how-divider">&rarr;</div>
        <div className="meta-how-step">
          <div className="meta-how-num">03</div>
          <div className="meta-how-info">
            <strong>Verify, then you decide</strong>
            <span>A clean re-run with healing off confirms the repair; you apply or reject it.</span>
          </div>
        </div>
      </div>

      <div className="meta-proposals-container">
        {loading ? (
          <div className="meta-loading-box">
            <div className="meta-spinner" />
            <div>Loading healing proposals...</div>
          </div>
        ) : proposals.length === 0 ? (
          <div className="meta-widget-empty">
            <div style={{ fontSize: '2rem', marginBottom: '0.5rem' }}>⚡</div>
            <h3>No broken locators so far</h3>
            <p>Proposals appear here when an Appium test run hits a locator that no longer matches the app.</p>
          </div>
        ) : (
          <>
            <div className="meta-proposals-summary">
              {proposals.length} proposal(s), {open} awaiting a decision
            </div>
            {proposals.map((p) => (
              <ProposalCard
                key={p.id}
                proposal={p}
                busy={busyId === p.id}
                onApprove={(x) => decide(x, 'approve')}
                onReject={(x) => decide(x, 'reject')}
              />
            ))}
          </>
        )}
      </div>
    </div>
  );
}
