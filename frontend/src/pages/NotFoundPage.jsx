import React from 'react';
import { Link } from 'react-router-dom';

export default function NotFoundPage() {
  return (
    <div style={{ minHeight: '80vh', display: 'grid', placeItems: 'center', padding: 24 }}>
      <div style={{ maxWidth: 400 }}>
        <div className="meta-mono meta-muted" style={{ marginBottom: 8 }}>404</div>
        <h1 className="meta-page-title">This page does not exist</h1>
        <p className="meta-page-sub" style={{ marginBottom: 24 }}>
          The link may be old, or the page has moved.
        </p>
        <Link to="/app/projects" className="btn btn-secondary">
          Go to projects
        </Link>
      </div>
    </div>
  );
}
