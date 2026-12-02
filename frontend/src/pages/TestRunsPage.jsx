import React, { useState, useEffect, useCallback } from 'react';
import { useParams, Link } from 'react-router-dom';
import { projectService } from '../services/projectService';
import { useToast } from '../context/ToastContext';
import './TestRunsPage.css';
import DeviceStatusBanner from '../components/Device/DeviceStatusBanner';

const ACTIVE_STATUSES = new Set(['PENDING', 'RUNNING']);

function pipelineSummary(r) {
  const total = r.testRunCount ?? 0;
  const passed = r.testPassCount ?? 0;
  if (total === 0) return 'No test runs queued.';
  if (r.status === 'PENDING') return `${total} test run${total === 1 ? '' : 's'} waiting for a worker.`;
  if (r.status === 'RUNNING') return `Running ${total} test${total === 1 ? '' : 's'}, ${passed} passed so far.`;
  const secs = r.durationMs != null ? ` in ${(r.durationMs / 1000).toFixed(1)}s` : '';
  return `${passed} of ${total} tests passed${secs}.`;
}

export default function TestRunsPage() {
  const { projectId } = useParams();
  const { notifySuccess, notifyError } = useToast();

  const [runs, setRuns] = useState([]);
  const [loading, setLoading] = useState(true);
  const [triggering, setTriggering] = useState(false);
  const [branchInput, setBranchInput] = useState('main');
  const [showModal, setShowModal] = useState(false);

  const fetchRuns = useCallback(async ({ quiet = false } = {}) => {
    if (!projectId) return;
    if (!quiet) setLoading(true);
    try {
      const data = await projectService.getPipelineRuns(projectId);
      const list = Array.isArray(data) ? data : [];
      list.sort((a, b) => new Date(b.startedAt || 0) - new Date(a.startedAt || 0));
      setRuns(list);
    } catch (err) {
      if (!quiet) notifyError(err.message || 'Could not fetch pipeline runs');
    } finally {
      if (!quiet) setLoading(false);
    }
  }, [projectId, notifyError]);

  useEffect(() => {
    fetchRuns();
  }, [fetchRuns]);

  // Keep refreshing while any pipeline still has queued or running tests.
  const hasActiveRuns = runs.some((r) => ACTIVE_STATUSES.has(r.status));
  useEffect(() => {
    if (!hasActiveRuns) return undefined;
    const timer = setInterval(() => fetchRuns({ quiet: true }), 3000);
    return () => clearInterval(timer);
  }, [hasActiveRuns, fetchRuns]);

  const handleTriggerRun = async (e) => {
    e.preventDefault();
    setTriggering(true);
    try {
      const branch = branchInput.trim() || 'main';
      const created = await projectService.createPipelineRun(projectId, branch);
      const count = created?.testRunCount ?? 0;
      notifySuccess(`Queued ${count} test run${count === 1 ? '' : 's'} for branch "${branch}".`, 'Pipeline started');
      setShowModal(false);
      await fetchRuns();
    } catch (err) {
      notifyError(err.message || 'Failed to trigger pipeline run');
    } finally {
      setTriggering(false);
    }
  };

  return (
    <div className="meta-testruns-page">
      {/* Header */}
      <div className="meta-page-header">
        <div>
          <h1 className="meta-page-title">CI/CD Pipeline Runs & Test Executions</h1>
          <p className="meta-page-sub">
            Continuous delivery execution history, parallel Appium test runner runs, and release gate validations.
          </p>
        </div>
        <div className="meta-header-actions">
          <button onClick={() => setShowModal(true)} className="btn btn-primary">
            ⚡ Trigger New Run
          </button>
          <button onClick={() => fetchRuns()} className="btn btn-secondary">
            ↻ Refresh
          </button>
        </div>
      </div>

      <DeviceStatusBanner />

      {/* Runs Table Card */}
      <div className="meta-runs-card">
        <div className="meta-runs-head">
          <div className="meta-runs-title">
            <span>🔄</span> Pipeline Execution Records ({runs.length})
          </div>
          <span className="pill pill-clean">CI/CD GATE INTEGRATED</span>
        </div>

        {loading ? (
          <div className="meta-loading-box">
            <div className="meta-spinner" />
            <div>Loading execution history...</div>
          </div>
        ) : runs.length === 0 ? (
          <div className="meta-widget-empty">
            <div style={{ fontSize: '2rem', marginBottom: '0.5rem' }}>🔄</div>
            <h3>No pipeline executions recorded</h3>
            <p>
              Trigger your first automated CI/CD pipeline run to execute Appium test suites and evaluate release gates.
            </p>
            <button
              onClick={() => setShowModal(true)}
              className="btn btn-primary btn-sm"
              style={{ marginTop: '1rem' }}
            >
              ⚡ Trigger First Pipeline Run
            </button>
          </div>
        ) : (
          <div className="meta-table-wrap">
            <table className="meta-table">
              <thead>
                <tr>
                  <th>STATUS</th>
                  <th>RUN ID</th>
                  <th>BRANCH / COMMIT</th>
                  <th>STARTED</th>
                  <th>EXECUTION SUMMARY</th>
                  <th>ACTIONS</th>
                </tr>
              </thead>
              <tbody>
                {runs.map((r) => {
                  const isPassed = r.status === 'SUCCEEDED';
                  const isFailed = r.status === 'FAILED';
                  return (
                    <tr key={r.id}>
                      <td>
                        <span className={`pill ${isPassed ? 'pill-clean' : isFailed ? 'pill-threat' : 'pill-warning'}`}>
                          {r.status || 'RUNNING'}
                        </span>
                      </td>
                      <td>
                        <code className="code-font meta-run-id">{r.id}</code>
                      </td>
                      <td>
                        <div className="meta-run-branch">
                          <span>🌿 {r.branch || 'main'}</span>
                          <code className="code-font meta-commit-sha">
                            {r.commitSha ? r.commitSha.substring(0, 7) : 'HEAD'}
                          </code>
                        </div>
                      </td>
                      <td>
                        <span style={{ fontSize: '0.78rem', color: 'var(--meta-text-muted)' }}>
                          {r.startedAt ? new Date(r.startedAt).toLocaleString() : 'Just now'}
                        </span>
                      </td>
                      <td>
                        <span className="meta-run-summary">
                          {pipelineSummary(r)}
                        </span>
                      </td>
                      <td>
                        <Link to={`/app/projects/${projectId}/dashboard`} className="btn btn-outline btn-sm">
                          Telemetry &rarr;
                        </Link>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
      </div>

      {/* Trigger Pipeline Modal */}
      {showModal && (
        <div className="meta-modal-overlay" onClick={() => !triggering && setShowModal(false)}>
          <div className="meta-modal-card" onClick={(e) => e.stopPropagation()}>
            <div className="meta-modal-header">
              <div className="meta-modal-title">
                <span>⚡</span> Trigger CI/CD Pipeline Execution
              </div>
              <button
                className="meta-modal-close"
                onClick={() => !triggering && setShowModal(false)}
              >
                ✕
              </button>
            </div>

            <form onSubmit={handleTriggerRun} className="meta-modal-form">
              <div className="meta-form-group">
                <label>Branch Reference</label>
                <input
                  type="text"
                  placeholder="e.g. main, feature/login-v2"
                  value={branchInput}
                  onChange={(e) => setBranchInput(e.target.value)}
                  required
                  disabled={triggering}
                  className="meta-input"
                />
              </div>

              <p className="meta-page-sub" style={{ marginTop: 0 }}>
                Runs the project&apos;s approved test cases (or all of them if none are approved yet)
                against the latest uploaded app version.
              </p>

              <div className="meta-modal-footer">
                <button
                  type="button"
                  onClick={() => setShowModal(false)}
                  disabled={triggering}
                  className="btn btn-outline"
                >
                  Cancel
                </button>
                <button type="submit" disabled={triggering} className="btn btn-primary">
                  {triggering ? 'Dispatching...' : 'Dispatch Pipeline Run →'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
}
