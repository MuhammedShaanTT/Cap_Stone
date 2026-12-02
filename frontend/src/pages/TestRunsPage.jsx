import React, { useState, useEffect, useCallback } from 'react';
import { useParams } from 'react-router-dom';
import { projectService } from '../services/projectService';
import { useToast } from '../context/ToastContext';
import { Play, RefreshCw, X } from 'lucide-react';
import { humanize } from '../utils/format';
import './TestRunsPage.css';
import DeviceStatusBanner from '../components/Device/DeviceStatusBanner';

const ACTIVE_STATUSES = new Set(['PENDING', 'RUNNING']);

function pipelineSummary(r) {
  const total = r.testRunCount ?? 0;
  const passed = r.testPassCount ?? 0;
  if (total === 0) return 'No tests queued';
  if (r.status === 'PENDING') return `${total} test run${total === 1 ? '' : 's'} waiting for a worker`;
  if (r.status === 'RUNNING') return `Running ${total} test${total === 1 ? '' : 's'}, ${passed} passed so far`;
  const secs = r.durationMs != null ? ` in ${(r.durationMs / 1000).toFixed(1)}s` : '';
  return `${passed} of ${total} tests passed${secs}`;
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
      if (!quiet) notifyError(err.message || 'Could not load test runs');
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
      notifySuccess(`Queued ${count} test run${count === 1 ? '' : 's'} on ${branch}`, 'Run started');
      setShowModal(false);
      await fetchRuns();
    } catch (err) {
      notifyError(err.message || 'Could not start the run');
    } finally {
      setTriggering(false);
    }
  };

  return (
    <div className="meta-testruns-page">
      {/* Header */}
      <div className="meta-page-header">
        <div>
          <h1 className="meta-page-title">Test runs</h1>
          <p className="meta-page-sub">
            Every pipeline run with its tests. Uploading an APK starts one automatically, and you can start one by hand.
          </p>
        </div>
        <div className="meta-header-actions">
          <button onClick={() => setShowModal(true)} className="btn btn-secondary">
            <Play size={16} /> New run
          </button>
          <button onClick={() => fetchRuns()} className="btn btn-secondary" title="Reload runs" aria-label="Reload runs">
            <RefreshCw size={16} />
          </button>
        </div>
      </div>

      <DeviceStatusBanner />

      {/* Runs Table Card */}
      <div className="meta-runs-card">
        <div className="meta-runs-head">
          <div className="meta-section-title">Runs</div>
          <span className="meta-count-text">{runs.length} {runs.length === 1 ? 'run' : 'runs'}</span>
        </div>

        {loading ? (
          <div className="meta-loading-box">
            <div className="meta-spinner" />
            <div>Loading runs</div>
          </div>
        ) : runs.length === 0 ? (
          <div className="meta-widget-empty">
            <h3>No runs yet</h3>
            <p>
              Upload an APK to start one automatically, or start a run by hand.
            </p>
            <button
              onClick={() => setShowModal(true)}
              className="btn btn-primary btn-sm"
              style={{ marginTop: '1rem' }}
            >
              Start a run
            </button>
          </div>
        ) : (
          <div className="meta-table-wrap">
            <table className="meta-table">
              <thead>
                <tr>
                  <th>Status</th>
                  <th>Run</th>
                  <th>Branch</th>
                  <th>Started</th>
                  <th>Result</th>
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
                          {humanize(r.status || 'RUNNING')}
                        </span>
                      </td>
                      <td>
                        <code className="meta-mono meta-muted">{r.id.slice(-8)}</code>
                      </td>
                      <td>
                        <div className="meta-run-branch">
                          <span>{r.branch || 'main'}</span>
                          <code className="meta-mono meta-muted">
                            {r.commitSha ? r.commitSha.substring(0, 7) : 'HEAD'}
                          </code>
                        </div>
                      </td>
                      <td>
                        <span className="meta-muted">
                          {r.startedAt ? new Date(r.startedAt).toLocaleString([], { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' }) : 'Just now'}
                        </span>
                      </td>
                      <td>
                        <span className="meta-run-summary">
                          {pipelineSummary(r)}
                        </span>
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
                Start a test run
              </div>
              <button
                className="meta-modal-close"
                onClick={() => !triggering && setShowModal(false)}
                aria-label="Close"
              >
                <X size={16} />
              </button>
            </div>

            <form onSubmit={handleTriggerRun} className="meta-modal-form">
              <div className="meta-form-group">
                <label htmlFor="run-branch">Branch</label>
                <input
                  id="run-branch"
                  type="text"
                  placeholder="main"
                  value={branchInput}
                  onChange={(e) => setBranchInput(e.target.value)}
                  required
                  disabled={triggering}
                  className="meta-input"
                />
              </div>

              <p className="meta-page-sub" style={{ marginBottom: 16 }}>
                Runs the project&apos;s approved test cases (or all of them if none are approved yet)
                against the latest uploaded app version.
              </p>

              <div className="meta-modal-footer">
                <button
                  type="button"
                  onClick={() => setShowModal(false)}
                  disabled={triggering}
                  className="btn btn-secondary"
                >
                  Cancel
                </button>
                <button type="submit" disabled={triggering} className="btn btn-primary">
                  {triggering ? 'Starting…' : 'Start run'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
}
