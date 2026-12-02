import React, { useState, useEffect, useCallback } from 'react';
import { useParams, Link } from 'react-router-dom';
import { projectService } from '../services/projectService';
import { useToast } from '../context/ToastContext';
import { RefreshCw, Search, X } from 'lucide-react';
import { humanize } from '../utils/format';
import './TestCasesPage.css';

export default function TestCasesPage() {
  const { projectId } = useParams();
  const { notifyError } = useToast();

  const [testCases, setTestCases] = useState([]);
  const [loading, setLoading] = useState(true);
  const [search, setSearch] = useState('');
  const [categoryFilter, setCategoryFilter] = useState('ALL');
  const [priorityFilter, setPriorityFilter] = useState('ALL');
  const [selectedCase, setSelectedCase] = useState(null);

  const loadTestCases = useCallback(async () => {
    if (!projectId) return;
    setLoading(true);
    try {
      const data = await projectService.getTestCases(projectId);
      setTestCases(Array.isArray(data) ? data : []);
    } catch (err) {
      notifyError(err.message || 'Could not fetch test cases');
    } finally {
      setLoading(false);
    }
  }, [projectId, notifyError]);

  useEffect(() => {
    loadTestCases();
  }, [loadTestCases]);

  const filteredCases = testCases.filter((tc) => {
    const matchesSearch =
      !search ||
      tc.name?.toLowerCase().includes(search.toLowerCase()) ||
      tc.description?.toLowerCase().includes(search.toLowerCase()) ||
      tc.steps?.some((s) => s.target?.toLowerCase().includes(search.toLowerCase()));

    const matchesCat = categoryFilter === 'ALL' || tc.category?.toUpperCase() === categoryFilter;
    const matchesPri = priorityFilter === 'ALL' || tc.priority?.toUpperCase() === priorityFilter;

    return matchesSearch && matchesCat && matchesPri;
  });

  return (
    <div className="meta-testcases-page">
      {/* Header */}
      <div className="meta-page-header">
        <div>
          <h1 className="meta-page-title">Test cases</h1>
          <p className="meta-page-sub">
            Tests written from your app's real screens after each upload, plus any Gemini adds. Each one runs through Appium on the emulator.
          </p>
        </div>
        <div className="meta-header-actions">
          <Link to={`/app/projects/${projectId}/versions`} className="btn btn-secondary">
            Upload a new version
          </Link>
          <button onClick={loadTestCases} className="btn btn-secondary" title="Reload test cases" aria-label="Reload test cases">
            <RefreshCw size={16} />
          </button>
        </div>
      </div>

      {/* Filter and Search Bar */}
      <div className="meta-tc-filter-bar">
        <div className="meta-tc-search">
          <Search size={16} className="meta-search-icon" />
          <input
            type="text"
            placeholder="Search"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            className="meta-input"
          />
        </div>

        <div className="meta-tc-dropdowns">
          <select
            value={categoryFilter}
            onChange={(e) => setCategoryFilter(e.target.value)}
            className="meta-input"
          >
            <option value="ALL">All categories</option>
            <option value="SECURITY">Security</option>
            <option value="SMOKE">Smoke</option>
            <option value="FUNCTIONAL">Functional</option>
            <option value="PERFORMANCE">Performance</option>
          </select>

          <select
            value={priorityFilter}
            onChange={(e) => setPriorityFilter(e.target.value)}
            className="meta-input"
          >
            <option value="ALL">All priorities</option>
            <option value="CRITICAL">Critical</option>
            <option value="HIGH">High</option>
            <option value="MEDIUM">Medium</option>
            <option value="LOW">Low</option>
          </select>
        </div>
      </div>

      {/* Test Cases Table */}
      <div className="meta-tc-card">
        {loading ? (
          <div className="meta-loading-box">
            <div className="meta-spinner" />
            <div>Loading test cases</div>
          </div>
        ) : filteredCases.length === 0 ? (
          <div className="meta-widget-empty">
            <h3>No test cases found</h3>
            <p style={{ marginTop: '4px' }}>
              {testCases.length === 0
                ? 'Upload an APK and tests are written from its screens automatically.'
                : 'Nothing matches this search or filter.'}
            </p>
            {testCases.length === 0 && (
              <Link
                to={`/app/projects/${projectId}/versions`}
                className="btn btn-primary btn-sm"
                style={{ marginTop: '1rem' }}
              >
                Upload an APK
              </Link>
            )}
          </div>
        ) : (
          <div className="meta-table-wrap">
            <table className="meta-table">
              <thead>
                <tr>
                  <th>Priority</th>
                  <th>Category</th>
                  <th>Name</th>
                  <th>Steps</th>
                  <th aria-label="Actions" />
                </tr>
              </thead>
              <tbody>
                {filteredCases.map((tc) => (
                  <tr key={tc.id || tc.name}>
                    <td>
                      <span className={`pill ${tc.priority === 'CRITICAL' ? 'pill-threat' : tc.priority === 'HIGH' ? 'pill-warning' : 'pill-info'}`}>
                        {humanize(tc.priority || 'HIGH')}
                      </span>
                    </td>
                    <td>
                      <span className="meta-muted">{humanize(tc.category || 'FUNCTIONAL')}</span>
                    </td>
                    <td>
                      <div className="meta-tc-name-cell">
                        <strong className="meta-tc-title">{tc.name}</strong>
                        {tc.description && (
                          <span className="meta-tc-desc">{tc.description}</span>
                        )}
                      </div>
                    </td>
                    <td>
                      <span className="meta-mono meta-muted">
                        {tc.steps?.length || 0} steps
                      </span>
                    </td>
                    <td>
                      <button
                        onClick={() => setSelectedCase(tc)}
                        className="btn btn-secondary btn-sm"
                      >
                        Steps
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>

      {/* Step Inspector Drawer / Modal */}
      {selectedCase && (
        <div className="meta-modal-overlay" onClick={() => setSelectedCase(null)}>
          <div className="meta-modal-card meta-tc-drawer" onClick={(e) => e.stopPropagation()}>
            <div className="meta-modal-header">
              <div className="meta-modal-title">
                {selectedCase.name}
              </div>
              <button className="meta-modal-close" onClick={() => setSelectedCase(null)} aria-label="Close">
                <X size={16} />
              </button>
            </div>

            <div className="meta-drawer-body">
              <div className="meta-drawer-meta-row">
                <span className={`pill ${selectedCase.priority === 'CRITICAL' ? 'pill-threat' : 'pill-warning'}`}>
                  {humanize(selectedCase.priority)}
                </span>
                <span className="pill pill-info">{humanize(selectedCase.category)}</span>
                <span className="meta-mono meta-muted">
                  {selectedCase.id}
                </span>
              </div>

              {selectedCase.description && (
                <p className="meta-drawer-desc">{selectedCase.description}</p>
              )}

              {/* Steps Table */}
              <h4 className="meta-drawer-heading">
                Steps ({selectedCase.steps?.length || 0})
              </h4>
              <div className="meta-steps-list">
                {selectedCase.steps?.map((st, i) => (
                  <div key={i} className="meta-step-card">
                    <div className="meta-step-num">{st.order || i + 1}</div>
                    <div className="meta-step-main">
                      <div className="meta-step-action-row">
                        <span className="meta-step-action">{humanize(st.action)}</span>
                        <code className="code-font meta-step-target">{st.target}</code>
                      </div>
                      <div className="meta-step-desc">{st.description}</div>
                    </div>
                  </div>
                ))}
              </div>

              {selectedCase.expectedResults && selectedCase.expectedResults.length > 0 && (
                <div className="meta-expected-box">
                  <strong>Expected result</strong>
                  <ul>
                    {selectedCase.expectedResults.map((er, idx) => (
                      <li key={idx}>{er}</li>
                    ))}
                  </ul>
                </div>
              )}
            </div>

            <div className="meta-modal-footer">
              <button onClick={() => setSelectedCase(null)} className="btn btn-secondary">
                Close
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
