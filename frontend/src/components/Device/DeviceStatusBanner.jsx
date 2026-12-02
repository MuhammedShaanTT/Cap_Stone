import React, { useCallback, useEffect, useState } from 'react';
import { request } from '../../services/api';
import './DeviceStatusBanner.css';

const POLL_MS = 10000;

/**
 * Shows whether uploaded APKs can be tested right now: is the Android Studio emulator running
 * on the backend machine, and is Appium up. Queued tests wait until both are ready.
 */
export default function DeviceStatusBanner() {
  const [status, setStatus] = useState(null);
  const [error, setError] = useState(null);
  const [checking, setChecking] = useState(false);

  const load = useCallback(async (refresh = false) => {
    if (refresh) setChecking(true);
    try {
      const data = await request(`/runner/device${refresh ? '?refresh=true' : ''}`);
      setStatus(data);
      setError(null);
    } catch (err) {
      setError(err.message || 'Could not check the test device');
    } finally {
      if (refresh) setChecking(false);
    }
  }, []);

  useEffect(() => {
    load();
    const timer = setInterval(() => load(), POLL_MS);
    return () => clearInterval(timer);
  }, [load]);

  if (error) {
    return (
      <div className="device-banner device-banner-warn" role="status">
        <span className="device-banner-dot" />
        <div className="device-banner-text">
          <strong>Test device status unavailable.</strong> {error}
        </div>
      </div>
    );
  }
  if (!status) return null;

  if (status.executor && status.executor.toLowerCase().startsWith('dry')) {
    return (
      <div className="device-banner device-banner-info" role="status">
        <span className="device-banner-dot" />
        <div className="device-banner-text">
          <strong>Dry-run mode.</strong> Test steps are validated without a device (RUNNER_EXECUTOR=dry-run).
        </div>
      </div>
    );
  }

  if (status.ready) {
    return (
      <div className="device-banner device-banner-ok" role="status">
        <span className="device-banner-dot" />
        <div className="device-banner-text">
          <strong>Test device ready.</strong> Uploaded APKs are installed fresh on{' '}
          <code>{status.serial}</code> and tested one at a time
          {status.appiumVersion ? ` (Appium ${status.appiumVersion})` : ''}.
        </div>
      </div>
    );
  }

  return (
    <div className="device-banner device-banner-warn" role="alert">
      <span className="device-banner-dot" />
      <div className="device-banner-text">
        <strong>{status.problem}</strong>{' '}
        {status.waitingForDevice ? 'Queued tests will wait and start on their own. ' : ''}
        <span className="device-banner-fix">{status.fix}</span>
      </div>
      <button type="button" className="btn btn-secondary device-banner-btn"
              onClick={() => load(true)} disabled={checking}>
        {checking ? 'Checking…' : 'Check again'}
      </button>
    </div>
  );
}
