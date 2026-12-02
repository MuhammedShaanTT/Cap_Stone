import React, { useState, useEffect, useCallback } from 'react';
import { useParams } from 'react-router-dom';
import { qualityService } from '../services/qualityService';
import { useToast } from '../context/ToastContext';
import { Download, RefreshCw, Search, X } from 'lucide-react';
import { humanize } from '../utils/format';
import './FindingsPage.css';

export default function FindingsPage() {
  const { projectId } = useParams();
  const { notifySuccess, notifyInfo, notifyError } = useToast();

  const [findings, setFindings] = useState([]);
  const [loading, setLoading] = useState(true);
  const [search, setSearch] = useState('');
  const [severityFilter, setSeverityFilter] = useState('ALL');
  const [statusFilter, setStatusFilter] = useState('ALL');
  const [selectedFinding, setSelectedFinding] = useState(null);
  const [falsePositives, setFalsePositives] = useState(new Set());

  const loadFindings = useCallback(async () => {
    if (!projectId) return;
    setLoading(true);
    try {
      const res = await qualityService.runQualityAnalysis(projectId);
      if (res && res.securityFindings) {
        setFindings(res.securityFindings);
      }
    } catch (err) {
      console.error(err);
      notifyError('Failed to fetch findings. Run an analysis first.');
    } finally {
      setLoading(false);
    }
  }, [projectId, notifyError]);

  useEffect(() => {
    loadFindings();
  }, [loadFindings]);

  const toggleFalsePositive = (findingId) => {
    setFalsePositives((prev) => {
      const next = new Set(prev);
      if (next.has(findingId)) {
        next.delete(findingId);
        notifyInfo('Finding reopened');
      } else {
        next.add(findingId);
        notifySuccess('Marked as a false positive', 'Finding updated');
      }
      return next;
    });
  };

  const handleExportCsv = () => {
    if (findings.length === 0) {
      notifyInfo('No findings to export');
      return;
    }

    const headers = ['ID', 'Severity', 'CWE', 'Title', 'Location', 'Status', 'Remediation'];
    const rows = findings.map((f) => [
      `"${f.id || ''}"`,
      `"${f.severity || ''}"`,
      `"CWE-${f.cweId || ''}"`,
      `"${(f.title || '').replace(/"/g, '""')}"`,
      `"${(f.location || '').replace(/"/g, '""')}"`,
      `"${falsePositives.has(f.id) ? 'FALSE_POSITIVE' : 'OPEN'}"`,
      `"${(f.remediation || '').replace(/"/g, '""')}"`
    ]);

    const csvContent = 'data:text/csv;charset=utf-8,' + [headers.join(','), ...rows.map((r) => r.join(','))].join('\n');
    const encodedUri = encodeURI(csvContent);
    const link = document.createElement('a');
    link.setAttribute('href', encodedUri);
    link.setAttribute('download', `security_findings_project_${projectId}.csv`);
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);
    notifySuccess('Findings saved as CSV', 'Exported');
  };

  const filtered = findings.filter((f) => {
    const isFp = falsePositives.has(f.id);
    const matchesSearch =
      !search ||
      f.title?.toLowerCase().includes(search.toLowerCase()) ||
      f.location?.toLowerCase().includes(search.toLowerCase()) ||
      String(f.cweId).includes(search);

    const matchesSev = severityFilter === 'ALL' || f.severity === severityFilter;
    const matchesStatus =
      statusFilter === 'ALL' ||
      (statusFilter === 'FALSE_POSITIVE' && isFp) ||
      (statusFilter === 'OPEN' && !isFp);

    return matchesSearch && matchesSev && matchesStatus;
  });

  return (
    <div className="meta-findings-page">
      {/* Header */}
      <div className="meta-page-header">
        <div>
          <h1 className="meta-page-title">Findings</h1>
          <p className="meta-page-sub">
            Security issues from the scans of this project, with suggested fixes. Mark the ones that do not apply as false positives.
          </p>
        </div>
        <div className="meta-header-actions">
          <button onClick={handleExportCsv} className="btn btn-secondary">
            <Download size={16} /> Export CSV
          </button>
          <button onClick={loadFindings} className="btn btn-secondary" title="Reload findings" aria-label="Reload findings">
            <RefreshCw size={16} />
          </button>
        </div>
      </div>

      {/* Filter and Search Bar */}
      <div className="meta-findings-filter-bar">
        <div className="meta-findings-search">
          <Search size={16} className="meta-search-icon" />
          <input
            type="text"
            placeholder="Search"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            className="meta-input"
          />
        </div>

        <div className="meta-findings-dropdowns">
          <select
            value={severityFilter}
            onChange={(e) => setSeverityFilter(e.target.value)}
            className="meta-input"
          >
            <option value="ALL">All severities</option>
            <option value="CRITICAL">Critical</option>
            <option value="HIGH">High</option>
            <option value="MEDIUM">Medium</option>
            <option value="LOW">Low</option>
          </select>

          <select
            value={statusFilter}
            onChange={(e) => setStatusFilter(e.target.value)}
            className="meta-input"
          >
            <option value="ALL">All statuses</option>
            <option value="OPEN">Open</option>
            <option value="FALSE_POSITIVE">False positive</option>
          </select>
        </div>
      </div>

      {/* Findings Table Card */}
      <div className="meta-findings-card">
        {loading ? (
          <div className="meta-loading-box">
            <div className="meta-spinner" />
            <div>Loading findings</div>
          </div>
        ) : filtered.length === 0 ? (
          <div className="meta-widget-empty">
            <h3>{findings.length === 0 ? 'No findings yet' : 'Nothing matches'}</h3>
            <p style={{ marginTop: '4px' }}>
              {findings.length === 0
                ? 'Run a scan on the Security scans page.'
                : 'Try another search or filter.'}
            </p>
          </div>
        ) : (
          <div className="meta-table-wrap">
            <table className="meta-table">
              <thead>
                <tr>
                  <th>Severity</th>
                  <th>CWE</th>
                  <th>Issue</th>
                  <th>Location</th>
                  <th>Status</th>
                  <th aria-label="Actions" />
                </tr>
              </thead>
              <tbody>
                {filtered.map((f) => {
                  const isFp = falsePositives.has(f.id);
                  return (
                    <tr key={f.id}>
                      <td>
                        <span className={`pill ${f.severity === 'CRITICAL' ? 'pill-threat' : f.severity === 'HIGH' ? 'pill-warning' : 'pill-info'}`}>
                          {humanize(f.severity)}
                        </span>
                      </td>
                      <td>
                        <span className="meta-mono">CWE-{f.cweId}</span>
                      </td>
                      <td>
                        <strong className="meta-finding-table-title">{f.title}</strong>
                      </td>
                      <td>
                        <code className="meta-mono meta-muted">{f.location}</code>
                      </td>
                      <td>
                        {isFp ? (
                          <span className="pill pill-info">False positive</span>
                        ) : (
                          <span className="pill pill-warning">Open</span>
                        )}
                      </td>
                      <td>
                        <div className="meta-row-actions">
                          <button
                            onClick={() => setSelectedFinding(f)}
                            className="btn btn-secondary btn-sm"
                          >
                            Details
                          </button>
                          <button
                            onClick={() => toggleFalsePositive(f.id)}
                            className="btn btn-secondary btn-sm"
                            title={isFp ? 'Unmark false positive' : 'Mark as false positive'}
                          >
                            {isFp ? 'Reopen' : 'False positive'}
                          </button>
                        </div>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
      </div>

      {/* Slide-out Finding Detail Drawer */}
      {selectedFinding && (
        <div className="meta-modal-overlay" onClick={() => setSelectedFinding(null)}>
          <div className="meta-modal-card meta-finding-drawer" onClick={(e) => e.stopPropagation()}>
            <div className="meta-modal-header">
              <div className="meta-modal-title">
                {selectedFinding.title}
              </div>
              <button className="meta-modal-close" onClick={() => setSelectedFinding(null)} aria-label="Close">
                <X size={16} />
              </button>
            </div>

            <div className="meta-drawer-body">
              <div className="meta-drawer-meta-row">
                <span className={`pill ${selectedFinding.severity === 'CRITICAL' ? 'pill-threat' : 'pill-warning'}`}>
                  {humanize(selectedFinding.severity)}
                </span>
                <span className="pill pill-info">CWE-{selectedFinding.cweId}</span>
              </div>

              <div className="meta-drawer-section">
                <h4>Location</h4>
                <code className="meta-drawer-code-loc">{selectedFinding.location}</code>
              </div>

              <div className="meta-drawer-section">
                <h4>What it means</h4>
                <p className="meta-drawer-desc-text">{selectedFinding.description}</p>
              </div>

              <div className="meta-drawer-section">
                <h4>Suggested fix</h4>
                <div className="meta-remediation-box">
                  {selectedFinding.remediation}
                </div>
              </div>
            </div>

            <div className="meta-modal-footer">
              <button
                onClick={() => toggleFalsePositive(selectedFinding.id)}
                className="btn btn-secondary"
              >
                {falsePositives.has(selectedFinding.id) ? 'Reopen' : 'Mark as false positive'}
              </button>
              <button onClick={() => setSelectedFinding(null)} className="btn btn-primary">
                Done
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
