import React, { useState, useEffect, useCallback } from 'react';
import { useParams, Link } from 'react-router-dom';
import { projectService } from '../services/projectService';
import { qualityService } from '../services/qualityService';
import { useToast } from '../context/ToastContext';
import { humanize } from '../utils/format';
import './SecurityScansPage.css';

export default function SecurityScansPage() {
  const { projectId } = useParams();
  const { notifySuccess, notifyError } = useToast();

  const [versions, setVersions] = useState([]);
  const [selectedVerId, setSelectedVerId] = useState('');
  const [scanning, setScanning] = useState(false);
  const [scanResult, setScanResult] = useState(null);

  const fetchVersions = useCallback(async () => {
    if (!projectId) return;
    try {
      const data = await projectService.getAppVersions(projectId);
      const list = Array.isArray(data) ? data : [];
      setVersions(list);
      if (list.length > 0) {
        setSelectedVerId(list[0].id);
      }
    } catch (err) {
      console.error(err);
    }
  }, [projectId]);

  useEffect(() => {
    fetchVersions();
  }, [fetchVersions]);

  const handleTriggerScan = async () => {
    if (!projectId) return;
    setScanning(true);
    setScanResult(null);
    try {
      const res = await qualityService.runQualityAnalysis(projectId, selectedVerId || undefined);
      setScanResult(res);
      notifySuccess('The scan finished', 'Scan complete');
    } catch (err) {
      notifyError(err.message || 'Scan failed');
    } finally {
      setScanning(false);
    }
  };

  const isHold = scanResult?.recommendation === 'HOLD';
  const findings = Array.isArray(scanResult?.securityFindings) ? scanResult.securityFindings : [];

  return (
    <div className="meta-scans-page">
      <div className="meta-page-header">
        <div>
          <h1 className="meta-page-title">Security scans</h1>
          <p className="meta-page-sub">
            Scan an uploaded APK with MobSF for OWASP Mobile Top 10 issues. Gemini adds a risk summary and fixes when an API key is set.
          </p>
        </div>
      </div>

      <div className="meta-scan-trigger-card">
        <div className="meta-scan-controls">
          <div className="meta-form-group">
            <label htmlFor="scan-version">Version to scan</label>
            <select
              id="scan-version"
              value={selectedVerId}
              onChange={(e) => setSelectedVerId(e.target.value)}
              className="meta-input"
            >
              {versions.length === 0 ? (
                <option value="">No versions yet</option>
              ) : (
                versions.map((v) => (
                  <option key={v.id} value={v.id}>
                    v{v.version}{v.checksum ? '' : ' (no APK)'}
                  </option>
                ))
              )}
            </select>
          </div>
          <button
            onClick={handleTriggerScan}
            disabled={scanning || versions.length === 0}
            className="btn btn-primary"
          >
            {scanning ? 'Scanning…' : 'Start scan'}
          </button>
        </div>
        {scanning && (
          <div className="meta-scan-progress">
            <div className="meta-spinner" />
            Checking the manifest, permissions, network and crypto settings. This can take a minute.
          </div>
        )}
      </div>

      {scanResult && (
        <div className="meta-scan-results-section">
          <div className="meta-verdict-card">
            <div className="meta-verdict-info">
              <span className={`pill ${isHold ? 'pill-threat' : 'pill-clean'}`}>
                {isHold ? 'Release on hold' : 'No blocking issues'}
              </span>
              <h2 className="meta-verdict-heading">
                {isHold ? 'High severity issues block this release' : 'Nothing blocks this release'}
              </h2>
              <div className="meta-verdict-sub">
                Risk score <strong>{(scanResult.riskScore * 100).toFixed(0)}%</strong>
                {scanResult.riskLevel ? ` · ${humanize(scanResult.riskLevel)} risk` : ''}
                {scanResult.scanId ? <span className="meta-mono"> · {scanResult.scanId}</span> : null}
              </div>
            </div>
            <Link to={`/app/projects/${projectId}/findings`} className="btn btn-secondary">
              All findings
            </Link>
          </div>

          {scanResult.aiQualitySummary && (
            <div className="meta-ai-assessment-card">
              <div className="meta-section-title">Risk summary</div>
              <div className="meta-ai-content">{scanResult.aiQualitySummary}</div>
            </div>
          )}

          {findings.length > 0 && (
            <div className="meta-scan-findings">
              <div className="meta-section-title">
                Findings
                <span className="meta-count">{findings.length}</span>
              </div>
              {findings.map((f) => (
                <div key={f.id || f.title} className="meta-scan-finding">
                  <span className={`pill ${f.severity === 'CRITICAL' || f.severity === 'HIGH' ? 'pill-threat' : 'pill-warning'}`}>
                    {humanize(f.severity)}
                  </span>
                  <div className="meta-scan-finding-main">
                    <div className="meta-scan-finding-title">{f.title}</div>
                    <div className="meta-mono meta-muted">
                      {f.location}{f.cweId ? ` · CWE-${f.cweId}` : ''}
                    </div>
                  </div>
                </div>
              ))}
            </div>
          )}
        </div>
      )}
    </div>
  );
}
