import React, { useState, useEffect, useCallback, useRef } from 'react';
import { Link, useParams } from 'react-router-dom';
import { projectService } from '../services/projectService';
import { qualityService } from '../services/qualityService';
import { useToast } from '../context/ToastContext';
import AiPlanViewer from '../components/Console/AiPlanViewer';
import ExplorationViewer from '../components/Console/ExplorationViewer';
import { Check, CircleCheck, Copy, FileCheck2, Plus, RefreshCw, Upload, X } from 'lucide-react';
import './AppVersionsPage.css';
import DeviceStatusBanner from '../components/Device/DeviceStatusBanner';

const AUTOTEST_ACTIVE = ['PENDING', 'WAITING_FOR_DEVICE', 'EXPLORING', 'GENERATING'];
const PIPELINE_ACTIVE = ['PENDING', 'QUEUED', 'RUNNING'];

/** Pill for a version's automatic testing state, using its pipeline run once tests are queued. */
function autoTestPill(v, pipeline) {
  switch (v.autoTestStatus) {
    case 'PENDING':
      return { cls: 'pill-info', label: 'Starting' };
    case 'WAITING_FOR_DEVICE':
      return { cls: 'pill-warning', label: 'Waiting for emulator' };
    case 'EXPLORING':
      return { cls: 'pill-info', label: 'Exploring app' };
    case 'GENERATING':
      return { cls: 'pill-info', label: 'Writing tests' };
    case 'QUEUED':
    case 'COMPLETED': {
      if (!pipeline) {
        return v.autoTestStatus === 'COMPLETED'
          ? { cls: 'pill-info', label: 'Tests finished' }
          : { cls: 'pill-info', label: 'Tests queued' };
      }
      const total = pipeline.testRunCount ?? 0;
      const passed = pipeline.testPassCount ?? 0;
      if (pipeline.status === 'SUCCEEDED') return { cls: 'pill-clean', label: `${passed} of ${total} passed` };
      if (pipeline.status === 'FAILED') return { cls: 'pill-threat', label: `${passed} of ${total} passed` };
      return { cls: 'pill-info', label: `Running ${total} test${total === 1 ? '' : 's'}` };
    }
    case 'FAILED':
      return { cls: 'pill-threat', label: 'Could not test' };
    case 'SKIPPED':
      return { cls: 'pill-warning', label: 'Not tested' };
    default:
      return null;
  }
}

export default function AppVersionsPage() {
  const { projectId } = useParams();
  const { notifySuccess, notifyError, notifyInfo } = useToast();

  const [versions, setVersions] = useState([]);
  const [loading, setLoading] = useState(true);

  // File Upload Dropzone State
  const [dragActive, setDragActive] = useState(false);
  const [selectedFile, setSelectedFile] = useState(null);
  const [versionTarget, setVersionTarget] = useState('auto');
  const [customVersionTag, setCustomVersionTag] = useState('');
  const [autoAiPlan, setAutoAiPlan] = useState(false);
  const [uploading, setUploading] = useState(false);
  const [uploadProgress, setUploadProgress] = useState(0);
  const [uploadSuccessResult, setUploadSuccessResult] = useState(null);

  // AI Plan State
  const [aiPlanResult, setAiPlanResult] = useState(null);
  const [generatingAiPlan, setGeneratingAiPlan] = useState(false);

  // New Version Tag Modal
  const [showAddTagModal, setShowAddTagModal] = useState(false);
  const [newTagInput, setNewTagInput] = useState('');

  // Automatic testing: pipeline runs by id, the exploration being viewed, version being restarted
  const [pipelinesById, setPipelinesById] = useState({});
  const [explorationVersion, setExplorationVersion] = useState(null);
  const [restartingId, setRestartingId] = useState(null);

  // Copy Tooltip state
  const [copiedHash, setCopiedHash] = useState(null);
  const fileInputRef = useRef(null);

  const fetchVersions = useCallback(async (quiet = false) => {
    if (!projectId) return;
    if (!quiet) setLoading(true);
    try {
      const data = await projectService.getAppVersions(projectId);
      const list = Array.isArray(data) ? data : [];
      setVersions(list);
      if (list.some((v) => v.autoTestPipelineRunId)) {
        try {
          const runs = await projectService.getPipelineRuns(projectId);
          const byId = {};
          (Array.isArray(runs) ? runs : []).forEach((r) => { byId[r.id] = r; });
          setPipelinesById(byId);
        } catch (_) {
          // pipeline status is a nice-to-have here
        }
      }
    } catch (err) {
      if (!quiet) notifyError(err.message || 'Could not load app versions');
    } finally {
      if (!quiet) setLoading(false);
    }
  }, [projectId, notifyError]);

  useEffect(() => {
    fetchVersions();
  }, [fetchVersions]);

  // While a version is being explored or its tests are running, refresh every few seconds.
  const anyActive = versions.some((v) =>
    AUTOTEST_ACTIVE.includes(v.autoTestStatus)
    || (v.autoTestStatus === 'QUEUED'
      && (!pipelinesById[v.autoTestPipelineRunId]
        || PIPELINE_ACTIVE.includes(pipelinesById[v.autoTestPipelineRunId].status))));
  useEffect(() => {
    if (!anyActive) return undefined;
    const timer = setInterval(() => fetchVersions(true), 4000);
    return () => clearInterval(timer);
  }, [anyActive, fetchVersions]);

  const restartAutoTest = async (v) => {
    setRestartingId(v.id);
    try {
      await projectService.restartAutoTest(projectId, v.id);
      notifyInfo(`v${v.version} will be installed on the emulator again, explored and tested.`, 'Automatic testing');
      await fetchVersions(true);
    } catch (err) {
      notifyError(err.message || 'Could not start automatic testing');
    } finally {
      setRestartingId(null);
    }
  };

  // Drag and drop handlers
  const handleDrag = (e) => {
    e.preventDefault();
    e.stopPropagation();
    if (e.type === 'dragenter' || e.type === 'dragover') {
      setDragActive(true);
    } else if (e.type === 'dragleave') {
      setDragActive(false);
    }
  };

  const validateAndSetFile = (file) => {
    if (!file) return;
    if (!file.name.toLowerCase().endsWith('.apk')) {
      notifyError('Only Android .apk files can be uploaded', 'Wrong file type');
      return;
    }
    // Max 500MB
    if (file.size > 500 * 1024 * 1024) {
      notifyError('The file is larger than 500 MB', 'File too large');
      return;
    }

    setSelectedFile(file);
    setUploadSuccessResult(null);
    setAiPlanResult(null);

    // Auto-fill version tag if empty
    if (!customVersionTag) {
      const cleanName = file.name.replace(/\.apk$/i, '');
      setCustomVersionTag(cleanName);
    }
  };

  const handleDrop = (e) => {
    e.preventDefault();
    e.stopPropagation();
    setDragActive(false);
    if (e.dataTransfer.files && e.dataTransfer.files[0]) {
      validateAndSetFile(e.dataTransfer.files[0]);
    }
  };

  const handleFileInputChange = (e) => {
    if (e.target.files && e.target.files[0]) {
      validateAndSetFile(e.target.files[0]);
    }
  };

  // Trigger Gemini AI plan generation
  const runAiPlan = async (versionId) => {
    if (!projectId || !versionId) return;
    setGeneratingAiPlan(true);
    notifyInfo('Gemini is writing a test plan for this version', 'Test plan');
    try {
      const plan = await qualityService.generateAiTestPlan(projectId, versionId);
      setAiPlanResult(plan);
      notifySuccess(plan.persistedTestCasesCount ? `${plan.persistedTestCasesCount} test cases added` : 'Test cases added', 'Test plan ready');
    } catch (err) {
      notifyError(err.message || 'Could not write a test plan');
    } finally {
      setGeneratingAiPlan(false);
    }
  };

  // Upload handler
  const handleUploadSubmit = async (e) => {
    e.preventDefault();
    if (!selectedFile) {
      notifyError('Choose an APK first');
      return;
    }

    setUploading(true);
    setUploadProgress(20);

    const progressTimer = setInterval(() => {
      setUploadProgress((prev) => (prev < 85 ? prev + 15 : prev));
    }, 200);

    try {
      const res = await qualityService.uploadApk(
        projectId,
        versionTarget,
        selectedFile,
        customVersionTag || undefined
      );

      clearInterval(progressTimer);
      setUploadProgress(100);

      const checksum = res.sha256Checksum || res.checksum || '';
      const sizeStr = formatSize(res.fileSizeBytes || selectedFile.size);

      setUploadSuccessResult({
        filename: selectedFile.name,
        version: res.version,
        checksum,
        size: sizeStr,
        versionId: res.id
      });

      if (res.autoTestStatus === 'PENDING' || res.autoTestStatus === 'WAITING_FOR_DEVICE') {
        notifySuccess(`${selectedFile.name} will be installed on the emulator, explored and tested`, 'Automatic testing started');
      } else if (res.autoTestStatus === 'SKIPPED') {
        notifyInfo(res.autoTestMessage || 'This file can\'t be tested on a device.', 'Uploaded, not tested');
      } else {
        notifySuccess(`${selectedFile.name} uploaded`, 'Uploaded');
      }
      setSelectedFile(null);
      setCustomVersionTag('');
      if (fileInputRef.current) fileInputRef.current.value = '';

      await fetchVersions();

      if (autoAiPlan && res.id) {
        await runAiPlan(res.id);
      }
    } catch (err) {
      clearInterval(progressTimer);
      notifyError(err.message || 'Upload failed');
    } finally {
      setUploading(false);
    }
  };

  // Copy SHA-256 to clipboard
  const handleCopySha = (hash) => {
    if (!hash) return;
    navigator.clipboard.writeText(hash);
    setCopiedHash(hash);
    notifyInfo('SHA-256 copied');
    setTimeout(() => setCopiedHash(null), 3000);
  };

  // Create Tag
  const handleCreateTag = async (e) => {
    e.preventDefault();
    if (!newTagInput.trim()) return;
    try {
      await projectService.createAppVersion(projectId, newTagInput.trim());
      notifySuccess(`Version ${newTagInput.trim()} added`);
      setNewTagInput('');
      setShowAddTagModal(false);
      await fetchVersions();
    } catch (err) {
      notifyError(err.message || 'Could not add the version');
    }
  };

  const formatSize = (bytes) => {
    if (!bytes) return null;
    return bytes > 1024 * 1024 ? `${(bytes / (1024 * 1024)).toFixed(1)} MB` : `${(bytes / 1024).toFixed(1)} KB`;
  };

  return (
    <div className="meta-versions-page">
      <div className="meta-page-header">
        <div>
          <h1 className="meta-page-title">App versions</h1>
          <p className="meta-page-sub">
            Upload an APK and it is tested automatically. The platform installs it on the emulator, explores its screens, writes test cases from them and runs them.
          </p>
        </div>
        <div className="meta-header-actions">
          <button onClick={() => setShowAddTagModal(true)} className="btn btn-secondary">
            <Plus size={16} /> Add version
          </button>
        </div>
      </div>

      <DeviceStatusBanner />

      <div className="meta-dropzone-card">
        <div className="meta-section-title">
          Upload an APK
          <span className="meta-count">max 500 MB</span>
        </div>

        <form onSubmit={handleUploadSubmit}>
          <div className="meta-dropzone-config-row">
            <div className="meta-form-group">
              <label htmlFor="version-target">Version</label>
              <select
                id="version-target"
                value={versionTarget}
                onChange={(e) => setVersionTarget(e.target.value)}
                className="meta-input"
              >
                <option value="auto">New version from the APK</option>
                {versions.map((v) => (
                  <option key={v.id} value={v.id}>
                    Add to v{v.version}
                  </option>
                ))}
              </select>
            </div>

            {versionTarget === 'auto' && (
              <div className="meta-form-group">
                <label htmlFor="version-tag">Version name (optional)</label>
                <input
                  id="version-tag"
                  type="text"
                  placeholder="2.1.0"
                  value={customVersionTag}
                  onChange={(e) => setCustomVersionTag(e.target.value)}
                  className="meta-input"
                />
              </div>
            )}
          </div>

          <div
            className={`meta-drop-target ${dragActive ? 'drag-active' : ''} ${selectedFile ? 'has-file' : ''}`}
            onDragEnter={handleDrag}
            onDragLeave={handleDrag}
            onDragOver={handleDrag}
            onDrop={handleDrop}
            onClick={() => fileInputRef.current?.click()}
          >
            <input
              ref={fileInputRef}
              type="file"
              accept=".apk"
              onChange={handleFileInputChange}
              style={{ display: 'none' }}
            />
            {selectedFile ? <FileCheck2 size={20} /> : <Upload size={20} />}
            {selectedFile ? (
              <>
                <strong>{selectedFile.name}</strong>
                <span className="meta-drop-sub">{formatSize(selectedFile.size)} · ready to upload</span>
              </>
            ) : (
              <>
                <strong>Drop an .apk file here</strong>
                <span className="meta-drop-sub">or click to choose one</span>
              </>
            )}
          </div>

          <div className="meta-dropzone-action-bar">
            <label className="meta-checkbox-label">
              <input
                type="checkbox"
                checked={autoAiPlan}
                onChange={(e) => setAutoAiPlan(e.target.checked)}
              />
              <span>Also write a Gemini test plan</span>
            </label>
            <div className="meta-dropzone-buttons">
              {selectedFile && (
                <button
                  type="button"
                  onClick={() => {
                    setSelectedFile(null);
                    if (fileInputRef.current) fileInputRef.current.value = '';
                  }}
                  className="btn btn-secondary"
                  disabled={uploading}
                >
                  Cancel
                </button>
              )}
              <button type="submit" disabled={!selectedFile || uploading} className="btn btn-primary">
                {uploading ? `Uploading ${uploadProgress}%` : 'Upload and test'}
              </button>
            </div>
          </div>
        </form>

        {uploadSuccessResult && (
          <div className="meta-upload-success-card">
            <div className="meta-success-head">
              <div className="meta-success-title">
                <CircleCheck size={16} /> v{uploadSuccessResult.version} uploaded
              </div>
              <button
                onClick={() => runAiPlan(uploadSuccessResult.versionId)}
                disabled={generatingAiPlan}
                className="btn btn-secondary btn-sm"
              >
                {generatingAiPlan ? 'Writing…' : 'Write test plan'}
              </button>
            </div>
            <div className="meta-success-details">
              <div>{uploadSuccessResult.filename} · {uploadSuccessResult.size}</div>
              {uploadSuccessResult.checksum && (
                <div className="meta-sha-row">
                  <span>SHA-256</span>
                  <code className="meta-sha-code">{uploadSuccessResult.checksum}</code>
                  <button
                    type="button"
                    onClick={() => handleCopySha(uploadSuccessResult.checksum)}
                    className="meta-copy-btn"
                    title="Copy SHA-256"
                  >
                    {copiedHash === uploadSuccessResult.checksum ? <Check size={14} /> : <Copy size={14} />}
                  </button>
                </div>
              )}
            </div>
          </div>
        )}
      </div>

      {generatingAiPlan && (
        <div className="meta-generating-loader">
          <div className="meta-spinner" />
          <div>
            <div>Gemini is writing a test plan</div>
            <div className="meta-muted" style={{ fontSize: 13 }}>Strategy, device matrix, locators and security notes</div>
          </div>
        </div>
      )}

      {aiPlanResult && (
        <AiPlanViewer planData={aiPlanResult} onClose={() => setAiPlanResult(null)} />
      )}

      <div className="meta-versions-inventory-card">
        <div className="meta-inventory-header">
          <div className="meta-section-title">Versions</div>
          <span className="meta-count-text">{versions.length} {versions.length === 1 ? 'version' : 'versions'}</span>
          <button onClick={() => fetchVersions()} className="btn btn-secondary btn-sm" title="Reload versions">
            <RefreshCw size={14} />
          </button>
        </div>

        {loading ? (
          <div className="meta-loading-box">
            <div className="meta-spinner" />
            <div>Loading versions</div>
          </div>
        ) : versions.length === 0 ? (
          <div className="meta-widget-empty">
            <p>No versions yet. Upload an APK above to add the first one.</p>
          </div>
        ) : (
          <div className="meta-table-wrap">
            <table className="meta-table">
              <thead>
                <tr>
                  <th>Version</th>
                  <th>Package</th>
                  <th>File</th>
                  <th>Automatic testing</th>
                  <th>SHA-256</th>
                  <th aria-label="Actions" />
                </tr>
              </thead>
              <tbody>
                {versions.map((v) => {
                  const hasBinary = Boolean(v.checksum || v.artifactRef);
                  const sizeDisplay = formatSize(v.fileSizeBytes);
                  const pipeline = pipelinesById[v.autoTestPipelineRunId];
                  const pill = autoTestPill(v, pipeline);
                  // "...are queued" is out of date once the run has finished.
                  const staleQueued = v.autoTestStatus === 'QUEUED' && pipeline
                    && !PIPELINE_ACTIVE.includes(pipeline.status);

                  return (
                    <tr key={v.id}>
                      <td className="meta-table-version">v{v.version}</td>
                      <td>
                        <code className="meta-mono">{v.packageName || '–'}</code>
                      </td>
                      <td>
                        {hasBinary ? (
                          <span className="meta-mono">{sizeDisplay || 'Uploaded'}</span>
                        ) : (
                          <span className="pill pill-warning">No APK</span>
                        )}
                      </td>
                      <td className="meta-autotest-cell">
                        {pill ? (
                          <>
                            <span className={`pill ${pill.cls}`}>{pill.label}</span>
                            {v.autoTestMessage && !staleQueued && <div className="meta-autotest-msg">{v.autoTestMessage}</div>}
                            {v.autoTestPipelineRunId && (
                              <Link className="meta-autotest-link" to={`/app/projects/${projectId}/test-runs`}>
                                View test runs
                              </Link>
                            )}
                          </>
                        ) : (
                          <span className="meta-muted">–</span>
                        )}
                      </td>
                      <td>
                        {v.checksum ? (
                          <div className="meta-table-sha-wrap">
                            <code className="meta-mono">{v.checksum.substring(0, 12)}</code>
                            <button
                              onClick={() => handleCopySha(v.checksum)}
                              className="meta-copy-icon-btn"
                              title="Copy SHA-256"
                              aria-label="Copy SHA-256"
                            >
                              {copiedHash === v.checksum ? <Check size={14} /> : <Copy size={14} />}
                            </button>
                          </div>
                        ) : (
                          <span className="meta-muted">–</span>
                        )}
                      </td>
                      <td>
                        <div className="meta-row-actions">
                          {v.autoTestExplorationId && (
                            <button
                              onClick={() => setExplorationVersion(v)}
                              className="btn btn-secondary btn-sm"
                              title="Screens the explorer found on the emulator"
                            >
                              Screens
                            </button>
                          )}
                          {hasBinary && !AUTOTEST_ACTIVE.includes(v.autoTestStatus) && v.autoTestStatus !== 'SKIPPED' && (
                            <button
                              onClick={() => restartAutoTest(v)}
                              className="btn btn-secondary btn-sm"
                              disabled={restartingId === v.id}
                              title="Install on the emulator again, explore and run fresh tests"
                            >
                              {restartingId === v.id ? 'Starting…' : 'Test again'}
                            </button>
                          )}
                          <button
                            onClick={() => runAiPlan(v.id)}
                            className="btn btn-secondary btn-sm"
                            disabled={generatingAiPlan}
                            title="Ask Gemini for a test plan"
                          >
                            Test plan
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

      {explorationVersion && (
        <ExplorationViewer
          projectId={projectId}
          version={explorationVersion}
          onClose={() => setExplorationVersion(null)}
        />
      )}

      {showAddTagModal && (
        <div className="meta-modal-overlay" onClick={() => setShowAddTagModal(false)}>
          <div className="meta-modal-card" onClick={(e) => e.stopPropagation()}>
            <div className="meta-modal-header">
              <div className="meta-modal-title">Add a version</div>
              <button className="meta-modal-close" onClick={() => setShowAddTagModal(false)} aria-label="Close">
                <X size={16} />
              </button>
            </div>
            <form onSubmit={handleCreateTag} className="meta-modal-form">
              <div className="meta-form-group">
                <label htmlFor="new-version">Version name</label>
                <input
                  id="new-version"
                  type="text"
                  placeholder="2.1.0"
                  value={newTagInput}
                  onChange={(e) => setNewTagInput(e.target.value)}
                  required
                  autoFocus
                  className="meta-input"
                />
              </div>
              <div className="meta-modal-footer">
                <button type="button" onClick={() => setShowAddTagModal(false)} className="btn btn-secondary">
                  Cancel
                </button>
                <button type="submit" className="btn btn-primary">
                  Add version
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
}
