import React, { useState } from 'react';
import { useNavigate, useLocation, Link } from 'react-router-dom';
import { useAuth } from '../context/AuthContext';
import { useToast } from '../context/ToastContext';
import { ArrowLeft, CircleAlert } from 'lucide-react';
import './LoginPage.css';

export default function LoginPage() {
  const { login, loading } = useAuth();
  const { notifySuccess, notifyError } = useToast();
  const navigate = useNavigate();
  const location = useLocation();

  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [errorMsg, setErrorMsg] = useState('');

  const redirectPath = location.state?.from?.pathname || '/app/projects';

  const handleQuickSignIn = async (demoEmail) => {
    setErrorMsg('');
    try {
      await login(demoEmail, 'password123');
      notifySuccess(`Signed in as ${demoEmail}`, 'Signed in');
      navigate(redirectPath, { replace: true });
    } catch (err) {
      const msg = err.message || 'Failed to authenticate demo user';
      setErrorMsg(msg);
      notifyError(msg, 'Not signed in');
    }
  };

  const handleSubmit = async (e) => {
    e.preventDefault();
    if (!email.trim() || !password.trim()) {
      setErrorMsg('Please enter both email and password.');
      return;
    }
    setErrorMsg('');

    try {
      await login(email.trim(), password);
      notifySuccess(`Signed in as ${email}`, 'Signed in');
      navigate(redirectPath, { replace: true });
    } catch (err) {
      let msg = err.message || 'Could not sign in';
      if (msg.includes('401')) {
        msg = 'Wrong email or password';
      } else if (msg.includes('403')) {
        msg = 'This account cannot sign in right now';
      }
      setErrorMsg(msg);
      notifyError(msg, 'Not signed in');
    }
  };

  return (
    <div className="meta-login-page">
      <div className="meta-login-card">
        <Link to="/" className="meta-login-brand">
          <span className="meta-brand-mark" aria-hidden="true"><span /></span>
          <span>Aura QA</span>
        </Link>
        <h1 className="meta-login-title">Sign in</h1>
        <p className="meta-login-tagline">Automatic testing and security scans for Android apps</p>

        {errorMsg && (
          <div className="meta-login-error" role="alert">
            <CircleAlert size={16} />
            <span>{errorMsg}</span>
          </div>
        )}

        <form onSubmit={handleSubmit} className="meta-login-form">
          <div className="meta-form-group">
            <label htmlFor="login-email">Email</label>
            <input
              id="login-email"
              type="email"
              autoComplete="email"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              required
              disabled={loading}
              className="meta-input"
            />
          </div>

          <div className="meta-form-group">
            <div className="meta-label-row">
              <label htmlFor="login-password">Password</label>
              <button
                type="button"
                onClick={() => setShowPassword(!showPassword)}
                className="meta-pwd-toggle"
                tabIndex={-1}
              >
                {showPassword ? 'Hide' : 'Show'}
              </button>
            </div>
            <input
              id="login-password"
              type={showPassword ? 'text' : 'password'}
              autoComplete="current-password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              required
              disabled={loading}
              className="meta-input"
            />
          </div>

          <button type="submit" disabled={loading} className="btn btn-primary btn-lg meta-login-submit">
            {loading ? 'Signing in…' : 'Sign in'}
          </button>
        </form>

        <div className="meta-demo-box">
          <div className="meta-demo-title">Demo accounts</div>
          <div className="meta-demo-buttons">
            <button
              type="button"
              disabled={loading}
              onClick={() => handleQuickSignIn('admin@example.com')}
              className="meta-demo-btn"
            >
              <span>Admin</span>
              <span className="meta-demo-sub">admin@example.com</span>
            </button>
            <button
              type="button"
              disabled={loading}
              onClick={() => handleQuickSignIn('developer@example.com')}
              className="meta-demo-btn"
            >
              <span>Developer</span>
              <span className="meta-demo-sub">developer@example.com</span>
            </button>
          </div>
        </div>

        <Link to="/" className="meta-back-link">
          <ArrowLeft size={14} /> Back to home
        </Link>
      </div>
    </div>
  );
}
