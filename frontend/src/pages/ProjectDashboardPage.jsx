import React, { useState, useEffect, useCallback } from 'react';
import { useParams, useNavigate, Link } from 'react-router-dom';
import { projectService } from '../services/projectService';
import { qualityService } from '../services/qualityService';
import { useToast } from '../context/ToastContext';
import { useProject } from '../context/ProjectContext';
import { Upload } from 'lucide-react';
import { useCountUp } from '../hooks/useCountUp';
import './ProjectDashboardPage.css';

export default function ProjectDashboardPage() {
  const { projectId } = useParams();
  const navigate = useNavigate();
  const { activeProject } = useProject();
  const { notifySuccess, notifyError, notifyInfo } = useToast();

  const [metrics, setMetrics] = useState(null);
  const [loading, setLoading] = useState(true);
  const [analyzing, setAnalyzing] = useState(false);
  const [latestAnalysis, setLatestAnalysis] = useState(null);

  const loadDashboardData = useCallback(async () => {
    if (!projectId) return;
    setLoading(true);
    try {
      const data = await projectService.getDashboard(projectId);
      setMetrics(data);
    } catch (err) {
      console.error('Failed to load dashboard:', err);
      if (!err.message?.includes('401') && !err.message?.includes('403')) {
        notifyError(err.message || 'Could not load the overview');
      }
    } finally {
      setLoading(false);
    }
  }, [projectId, notifyError]);

  useEffect(() => {
    loadDashboardData();
  }, [loadDashboardData]);

  const handleRunAnalysis = async () => {
    setAnalyzing(true);
    notifyInfo('Scanning the latest APK', 'Analysis started');
    try {
      const res = await qualityService.runQualityAnalysis(projectId);
      setLatestAnalysis(res);
      notifySuccess('Verdict and remediation notes are ready', 'Analysis complete');
      await loadDashboardData();
    } catch (err) {
      notifyError(err.message || 'Analysis did not finish');
    } finally {
      setAnalyzing(false);
    }
  };

  const verCount = metrics?.appVersionCount ?? metrics?.totalAppVersions ?? 0;
  const testCount = metrics?.testCaseCount ?? metrics?.totalTestCases ?? 0;
  const scanCount = metrics?.securityScanCount ?? metrics?.totalSecurityScans ?? 0;

  const shownVer = useCountUp(verCount);
  const shownTests = useCountUp(testCount);
  const shownScans = useCountUp(scanCount);

  // Determine current posture verdict
  const verdict = latestAnalysis?.recommendation || (scanCount > 0 ? 'NEEDS REVIEW' : 'AWAITING SCAN');
  const isHold = verdict === 'HOLD';
  const isApproved = verdict === 'APPROVED';
  const verdictLabel = isHold ? 'Release on hold' : isApproved ? 'Ready to release' : scanCount > 0 ? 'Needs review' : 'Not scanned yet';

  return (
    <div className="meta-dashboard">
      {/* 1. Header & Security Posture Verdict Banner */}
      <div className="meta-posture-banner">
        <div className="meta-posture-left">
          <div className="meta-posture-badge-row">
            <span className={`pill ${isHold ? 'pill-threat' : isApproved ? 'pill-clean' : 'pill-warning'}`}>
              {verdictLabel}
            </span>
          </div>
          <h1 className="meta-page-title">{activeProject?.name || 'Overview'}</h1>
          <p className="meta-page-sub">
            {isHold
              ? 'Findings or failed tests block this release. Review them and the self-healing suggestions below.'
              : 'Run an analysis to scan the latest APK with MobSF and get remediation notes from Gemini.'}
          </p>
        </div>
        <div className="meta-posture-actions">
          <button
            onClick={() => navigate(`/app/projects/${projectId}/versions`)}
            className="btn btn-secondary"
          >
            <Upload size={16} /> Upload APK
          </button>
          <button onClick={handleRunAnalysis} disabled={analyzing} className="btn btn-primary">
            {analyzing ? 'Analysing…' : 'Run analysis'}
          </button>
        </div>
      </div>

      <div className="meta-metrics-grid">
        <Link to={`/app/projects/${projectId}/versions`} className="meta-metric-card">
          <span className="meta-metric-label">App versions</span>
          <span className="meta-metric-val">{loading ? '–' : shownVer}</span>
        </Link>
        <Link to={`/app/projects/${projectId}/test-cases`} className="meta-metric-card">
          <span className="meta-metric-label">Test cases</span>
          <span className="meta-metric-val">{loading ? '–' : shownTests}</span>
        </Link>
        <Link to={`/app/projects/${projectId}/scans`} className="meta-metric-card">
          <span className="meta-metric-label">Security scans</span>
          <span className="meta-metric-val">{loading ? '–' : shownScans}</span>
        </Link>
        <Link to={`/app/projects/${projectId}/findings`} className="meta-metric-card">
          <span className="meta-metric-label">Risk score</span>
          <span className={`meta-metric-val ${latestAnalysis ? (isHold ? 'is-bad' : 'is-good') : ''}`}>
            {latestAnalysis ? `${(latestAnalysis.riskScore * 100).toFixed(0)}%` : '–'}
          </span>
        </Link>
      </div>

      {/* 3. Latest AI Executive Quality Assessment (if available) */}
      {latestAnalysis && latestAnalysis.aiQualitySummary && (
        <div className="meta-ai-assessment-card">
          <div className="meta-ai-card-header">
            <div className="meta-ai-header-left">
              <div>
                <h3 className="meta-ai-title">Quality summary</h3>
                <div className="meta-ai-sub">Written by Gemini from the scan and test results</div>
              </div>
            </div>
            
          </div>
          <div className="meta-ai-content">
            {latestAnalysis.aiQualitySummary}
          </div>
        </div>
      )}

      {/* 4. Dual Section: Security Findings + Self-Healing Proposal */}
      <div className="meta-dashboard-dual">
        {/* Left: Security Defects */}
        <div className="meta-widget-box">
          <div className="meta-widget-header">
            <div className="meta-widget-title">
              Security findings
            </div>
            <Link to={`/app/projects/${projectId}/findings`} className="btn btn-outline btn-sm">
              All findings
            </Link>
          </div>

          {latestAnalysis?.securityFindings && latestAnalysis.securityFindings.length > 0 ? (
            <div className="meta-findings-list">
              {latestAnalysis.securityFindings.slice(0, 4).map((f) => (
                <div key={f.id} className={`meta-finding-item severity-${f.severity}`}>
                  <div className="meta-finding-head">
                    <strong className="meta-finding-title">{f.title}</strong>
                    <span className={`pill ${f.severity === 'CRITICAL' ? 'pill-threat' : 'pill-warning'}`}>
                      {f.severity}
                    </span>
                  </div>
                  <div className="meta-finding-loc code-font">
                    {f.location} · CWE-{f.cweId}
                  </div>
                  <div className="meta-finding-remed">
                    <strong>Fix</strong> {f.remediation}
                  </div>
                </div>
              ))}
            </div>
          ) : (
            <div className="meta-widget-empty">
              <p>No findings yet. Run an analysis to scan the latest APK.</p>
            </div>
          )}
        </div>

        {/* Right: AI Self-Healing Locators */}
        <div className="meta-widget-box">
          <div className="meta-widget-header">
            <div className="meta-widget-title">
              Self-healing
            </div>
            <Link to={`/app/projects/${projectId}/healing`} className="btn btn-outline btn-sm">
              Open
            </Link>
          </div>

          {latestAnalysis?.healingProposal ? (
            <div className="meta-healing-preview">
              <div className="meta-healing-meta">
                <span className="pill pill-clean">
                  {(latestAnalysis.healingProposal.confidence * 100).toFixed(0)}% confidence
                </span>
                
              </div>
              <div className="meta-healing-hypo">
                <strong>Likely cause</strong> {latestAnalysis.failureAnalysis?.hypothesis || 'UI element identifier renamed in updated APK version.'}
              </div>
              <div className="meta-diff-box code-font">
                
                <pre>{latestAnalysis.healingProposal.patchDiff}</pre>
              </div>
            </div>
          ) : (
            <div className="meta-widget-empty">
              <p>When a test fails because a locator changed, a suggested fix shows up here.</p>
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
