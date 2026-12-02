import React, { useEffect, useState } from 'react';
import { projectService } from '../../services/projectService';
import './ExplorationViewer.css';
import { X } from 'lucide-react';
import { humanize } from '../../utils/format';

const OUTCOME_LABEL = {
  NAVIGATED: 'opened',
  CHANGED: 'changed something on the screen',
  NO_CHANGE: 'no change',
  LEFT_APP: 'left the app',
  TAP_FAILED: 'tap failed',
};

/** Screenshot of one explored screen, fetched with the auth header. */
function ScreenShot({ projectId, versionId, screen }) {
  const [src, setSrc] = useState(null);
  useEffect(() => {
    if (!screen.screenshotRef) return undefined;
    let url = null;
    let cancelled = false;
    projectService.getExplorationScreenshot(projectId, versionId, screen.key)
      .then((blob) => {
        if (cancelled) return;
        url = URL.createObjectURL(blob);
        setSrc(url);
      })
      .catch(() => {});
    return () => {
      cancelled = true;
      if (url) URL.revokeObjectURL(url);
    };
  }, [projectId, versionId, screen.key, screen.screenshotRef]);

  if (!src) {
    return <div className="explore-shot explore-shot-empty">{screen.screenshotRef ? 'Loading…' : 'No screenshot'}</div>;
  }
  return <img className="explore-shot" src={src} alt={`Screen ${screen.key}: ${screen.title}`} />;
}

function elementLabel(el) {
  if (el.text) return `“${el.text.trim()}”`;
  if (el.contentDesc) return `“${el.contentDesc}”`;
  const id = el.resourceId || el.locator;
  const i = id.indexOf(':id/');
  return i >= 0 ? id.substring(i + 4) : id;
}

/**
 * What automatic testing found on the emulator for one app version: every screen it reached, the
 * elements on it and what each tap did. Test cases are written from exactly this.
 */
export default function ExplorationViewer({ projectId, version, onClose }) {
  const [exploration, setExploration] = useState(null);
  const [error, setError] = useState(null);

  useEffect(() => {
    let cancelled = false;
    projectService.getExploration(projectId, version.id)
      .then((data) => { if (!cancelled) setExploration(data); })
      .catch((err) => {
        if (cancelled) return;
        setError(err.message && err.message.includes('[404]')
          ? 'This version has not been explored yet'
          : (err.message || 'Could not load the exploration'));
      });
    return () => { cancelled = true; };
  }, [projectId, version.id]);

  const screens = exploration?.screens || [];
  const taps = exploration?.transitions || [];
  const titleOf = (key) => screens.find((s) => s.key === key)?.title || key;

  return (
    <div className="meta-modal-overlay" onClick={onClose}>
      <div className="meta-modal-card explore-modal" onClick={(e) => e.stopPropagation()}>
        <div className="meta-modal-header">
          <div className="meta-modal-title">
            Screens explored for v{version.version}
          </div>
          <button className="meta-modal-close" onClick={onClose} aria-label="Close"><X size={16} /></button>
        </div>

        {error && <div className="explore-note explore-note-warn">{error}</div>}
        {!error && !exploration && <div className="explore-note">Loading…</div>}

        {exploration && (
          <>
            <div className="explore-summary">
              <span className={`pill ${exploration.status === 'COMPLETED' ? 'pill-clean' : exploration.status === 'RUNNING' ? 'pill-info' : 'pill-threat'}`}>
                {humanize(exploration.status)}
              </span>
              <span><strong>{screens.length}</strong> {screens.length === 1 ? "screen" : "screens"}</span>
              <span><strong>{taps.length}</strong> {taps.length === 1 ? "tap" : "taps"}</span>
              {exploration.device && <span>on <code>{exploration.device}</code></span>}
              {exploration.launchMillis != null && <span>first screen after {(exploration.launchMillis / 1000).toFixed(1)}s</span>}
              {exploration.transientScreens?.length > 0 && (
                <span>waited out: {exploration.transientScreens.join(', ')}</span>
              )}
            </div>
            {exploration.errorMessage && (
              <div className={`explore-note ${exploration.status === 'FAILED' ? 'explore-note-error' : 'explore-note-warn'}`}>
                {exploration.errorMessage}
              </div>
            )}

            <div className="explore-grid">
              {screens.map((s) => (
                <div key={s.key} className="explore-card">
                  <ScreenShot projectId={projectId} versionId={version.id} screen={s} />
                  <div className="explore-card-body">
                    <div className="explore-card-title">
                      <span className="explore-key">{s.key}</span> {s.title}
                    </div>
                    <div className="explore-card-path">
                      {s.depth === 0 ? 'Shown after launch' : `Reached by tapping ${s.path.map((p) => {
                        const t = taps.find((x) => x.locator === p);
                        return t ? `‘${t.label}’` : p;
                      }).join(' › ')}`}
                    </div>
                    <ul className="explore-elements">
                      {(s.elements || []).slice(0, 8).map((el) => (
                        <li key={el.locator}>
                          <span className="explore-el-class">{el.className}</span> {elementLabel(el)}
                          {el.clickable && <span className="explore-tag">tap</span>}
                          {el.editable && <span className="explore-tag">input</span>}
                        </li>
                      ))}
                      {(s.elements || []).length > 8 && <li className="explore-more">+{s.elements.length - 8} more</li>}
                    </ul>
                  </div>
                </div>
              ))}
            </div>

            {taps.length > 0 && (
              <div className="meta-table-wrap explore-taps">
                <table className="meta-table">
                  <thead>
                    <tr><th>On screen</th><th>Tapped</th><th>Result</th></tr>
                  </thead>
                  <tbody>
                    {taps.map((t, i) => (
                      <tr key={i}>
                        <td>{t.fromScreen} {titleOf(t.fromScreen)}</td>
                        <td>‘{t.label}’</td>
                        <td>
                          {OUTCOME_LABEL[t.outcome] || t.outcome}
                          {t.toScreen ? ` ${t.toScreen} ${titleOf(t.toScreen)}` : ''}
                          {t.outcome === 'NAVIGATED' && t.backReturns ? ' (back returns)' : ''}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </>
        )}
      </div>
    </div>
  );
}
