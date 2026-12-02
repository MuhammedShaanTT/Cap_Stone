import React, { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import {
  ArrowRight, Bug, FileSearch, ListChecks, Menu, Play, ScanSearch, ShieldCheck, Smartphone, Upload, Wrench, X,
} from 'lucide-react';
import { useAuth } from '../context/AuthContext';
import './LandingPage.css';

const TESTING_POINTS = [
  { icon: Smartphone, text: 'Installs the APK on the Android Studio emulator and taps through its real screens' },
  { icon: ListChecks, text: 'Writes test cases from the screens it found, and Gemini can add more' },
  { icon: Play, text: 'Runs every test with Appium and records each step, log and screenshot' },
  { icon: Wrench, text: 'When a locator breaks, suggests a fix you can accept or reject' },
];

const SECURITY_POINTS = [
  { icon: ScanSearch, text: 'Scans the same APK with MobSF, with no second upload' },
  { icon: Bug, text: 'Checks the manifest, permissions, cleartext traffic, crypto and secrets' },
  { icon: FileSearch, text: 'Lists findings by severity and CWE, with a suggested fix for each' },
  { icon: ShieldCheck, text: 'Gives a release verdict: ready, needs review or on hold' },
];

const STEPS = [
  { title: 'Upload an APK', text: 'Drop the file on the App versions page. Its package and launcher are read from the manifest.' },
  { title: 'Explore and test', text: 'The app is explored on the emulator, tests are written from its screens and run straight away.' },
  { title: 'Scan', text: 'Run a security scan on the same version whenever you want, from the Security scans page.' },
  { title: 'Review', text: 'Read results, mark false positives and accept or reject self-healing fixes.' },
];

/** A preview of the real app versions screen, drawn in code with plausible data. */
function ProductPreview() {
  return (
    <div className="lp-preview" aria-hidden="true">
      <div className="lp-preview-bar">
        <span className="lp-preview-crumb">Calculator <span>/</span> App versions</span>
        <span className="lp-live"><span className="lp-live-dot" />emulator-5554 · ready</span>
      </div>
      <div className="lp-preview-body">
        <div className="lp-preview-head">
          <span>Latest exploration</span>
          <span className="lp-mono lp-dim">v2.1.0 · 4 min ago</span>
        </div>
        <div className="lp-screens">
          <div className="lp-phone">
            <div className="lp-phone-screen">
              <span className="lp-key">S1</span>
              <i /><i className="lp-hit" /><i /><i style={{ width: '40%' }} />
              <div className="lp-pad">{Array.from({ length: 12 }).map((_, n) => <b key={n} />)}</div>
            </div>
          </div>
          <div className="lp-link"><span>tap “=”</span></div>
          <div className="lp-phone is-current">
            <div className="lp-phone-screen">
              <span className="lp-key">S2</span>
              <i style={{ width: '70%' }} /><i /><i className="lp-hit" />
              <div className="lp-pad">{Array.from({ length: 12 }).map((_, n) => <b key={n} />)}</div>
            </div>
          </div>
          <div className="lp-link lp-link-last"><span>tap “History”</span></div>
          <div className="lp-phone">
            <div className="lp-phone-screen">
              <span className="lp-key">S3</span>
              <i /><i /><i style={{ width: '50%' }} /><i /><i /><i style={{ width: '60%' }} />
            </div>
          </div>
        </div>
        <div className="lp-stats">
          <div><span>Screens</span><b>6</b></div>
          <div><span>Taps</span><b>15</b></div>
          <div><span>Tests written</span><b>10</b></div>
          <div><span>Passed</span><b className="lp-accent">9 / 10</b></div>
        </div>
        <div className="lp-findings">
          <div className="lp-finding"><span className="lp-sev lp-sev-high">High</span>Cleartext traffic allowed<span className="lp-mono lp-dim">CWE-319</span></div>
          <div className="lp-finding"><span className="lp-sev">Medium</span>Activity exported without a permission<span className="lp-mono lp-dim">CWE-926</span></div>
        </div>
      </div>
    </div>
  );
}

export default function LandingPage() {
  const navigate = useNavigate();
  const { isAuthenticated } = useAuth();
  const [menuOpen, setMenuOpen] = useState(false);
  const start = () => navigate(isAuthenticated ? '/app/projects' : '/login');

  return (
    <div className="lp">
      <header className="lp-nav">
        <div className="lp-container lp-nav-inner">
          <Link to="/" className="lp-brand">
            <span className="meta-brand-mark" aria-hidden="true"><span /></span>
            Aura QA
          </Link>
          <nav className={`lp-links ${menuOpen ? 'open' : ''}`}>
            <a href="#paths" onClick={() => setMenuOpen(false)}>What it does</a>
            <a href="#how" onClick={() => setMenuOpen(false)}>How it works</a>
            <a href="/swagger-ui.html">API docs</a>
            {!isAuthenticated && <Link to="/login" className="lp-signin">Sign in</Link>}
          </nav>
          <div className="lp-nav-actions">
            <button type="button" className="btn btn-primary btn-sm" onClick={start}>
              {isAuthenticated ? 'Open console' : 'Get started'}
            </button>
            <button type="button" className="lp-menu" onClick={() => setMenuOpen(!menuOpen)} aria-label="Menu">
              {menuOpen ? <X size={18} /> : <Menu size={18} />}
            </button>
          </div>
        </div>
      </header>

      <main>
        <section className="lp-hero">
          <div className="lp-container lp-hero-grid">
            <div className="lp-hero-text">
              <h1>Test and scan your Android app from one upload</h1>
              <p>
                Upload an APK once. Aura QA explores it on an emulator, writes and runs tests from its real
                screens, and scans the same file for security issues.
              </p>
              <div className="lp-hero-actions">
                <button type="button" className="btn btn-primary btn-lg" onClick={start}>
                  <Upload size={16} /> Upload an APK
                </button>
                <a href="#paths" className="btn btn-secondary btn-lg">See what it checks</a>
              </div>
            </div>
            <ProductPreview />
          </div>
        </section>

        <section className="lp-section" id="paths">
          <div className="lp-container">
            <div className="lp-section-head">
              <h2>Two ways to check an app</h2>
              <p>Pick software testing, a security scan or both. They share the same upload.</p>
            </div>
            <div className="lp-paths">
              <article className="lp-path">
                <div className="lp-path-head">
                  <span className="lp-path-icon"><ListChecks size={18} /></span>
                  <div>
                    <h3>Software testing</h3>
                    <p>Functional tests that come from the app itself</p>
                  </div>
                </div>
                <ul>
                  {TESTING_POINTS.map(({ icon: Icon, text }) => (
                    <li key={text}><Icon size={16} />{text}</li>
                  ))}
                </ul>
                <button type="button" className="btn btn-secondary" onClick={start}>
                  Start testing <ArrowRight size={16} />
                </button>
              </article>
              <article className="lp-path">
                <div className="lp-path-head">
                  <span className="lp-path-icon"><ShieldCheck size={18} /></span>
                  <div>
                    <h3>Security scan</h3>
                    <p>Static analysis against the OWASP Mobile Top 10</p>
                  </div>
                </div>
                <ul>
                  {SECURITY_POINTS.map(({ icon: Icon, text }) => (
                    <li key={text}><Icon size={16} />{text}</li>
                  ))}
                </ul>
                <button type="button" className="btn btn-secondary" onClick={start}>
                  Scan an app <ArrowRight size={16} />
                </button>
              </article>
            </div>
          </div>
        </section>

        <section className="lp-section" id="how">
          <div className="lp-container">
            <div className="lp-section-head">
              <h2>How it works</h2>
            </div>
            <ol className="lp-steps">
              {STEPS.map((s, i) => (
                <li key={s.title}>
                  <span className="lp-step-num">{i + 1}</span>
                  <h3>{s.title}</h3>
                  <p>{s.text}</p>
                </li>
              ))}
            </ol>
            <p className="lp-stack">
              Built with Spring Boot, React, MongoDB, Appium, MobSF and Gemini. Tests run on the emulator on the
              machine that runs the backend.
            </p>
          </div>
        </section>
      </main>

      <footer className="lp-footer">
        <div className="lp-container lp-footer-inner">
          <span>Aura QA · Mobile AI Quality Platform capstone</span>
          <nav>
            <Link to="/login">Sign in</Link>
            <a href="/swagger-ui.html">API docs</a>
            <a href="/actuator/health">API health</a>
            <a href="https://github.com/MuhammedShaanTT/Cap_Stone" target="_blank" rel="noreferrer">GitHub</a>
          </nav>
        </div>
      </footer>
    </div>
  );
}
