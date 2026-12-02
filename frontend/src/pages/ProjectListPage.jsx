import React, { useState, useEffect } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { useProject } from '../context/ProjectContext';
import { useToast } from '../context/ToastContext';
import { Plus, RefreshCw, Search, X } from 'lucide-react';
import './ProjectListPage.css';

export default function ProjectListPage() {
  const { projects, loading, createProject, refreshProjects, setActiveProject } = useProject();
  const { notifySuccess, notifyError } = useToast();
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();

  const [searchQuery, setSearchQuery] = useState('');
  const [showCreateModal, setShowCreateModal] = useState(false);
  const [newProjectName, setNewProjectName] = useState('');
  const [newProjectDesc, setNewProjectDesc] = useState('');
  const [creating, setCreating] = useState(false);

  // Auto-open create modal if ?create=true in URL
  useEffect(() => {
    if (searchParams.get('create') === 'true') {
      setShowCreateModal(true);
    }
  }, [searchParams]);

  const handleOpenProject = (project) => {
    setActiveProject(project);
    navigate(`/app/projects/${project.id}/dashboard`);
  };

  const handleCreateSubmit = async (e) => {
    e.preventDefault();
    if (!newProjectName.trim()) return;

    setCreating(true);
    try {
      const created = await createProject(newProjectName.trim(), newProjectDesc.trim());
      notifySuccess(`${newProjectName} is ready for its first APK`, 'Project created');
      setShowCreateModal(false);
      setNewProjectName('');
      setNewProjectDesc('');
      setSearchParams({});
      if (created?.id) {
        navigate(`/app/projects/${created.id}/dashboard`);
      }
    } catch (err) {
      notifyError(err.message || 'Could not create the project', 'Not created');
    } finally {
      setCreating(false);
    }
  };

  const filteredProjects = projects.filter((p) => {
    const q = searchQuery.toLowerCase();
    return (
      p.name?.toLowerCase().includes(q) ||
      p.description?.toLowerCase().includes(q) ||
      p.id?.toLowerCase().includes(q)
    );
  });

  return (
    <div className="meta-projects-page">
      <div className="meta-page-header">
        <div>
          <h1 className="meta-page-title">Projects</h1>
          <p className="meta-page-sub">
            One project per Android app. Upload its APK and every version is tested on the emulator and can be scanned for security issues.
          </p>
        </div>
        <div className="meta-header-actions">
          <button onClick={() => refreshProjects()} className="btn btn-secondary" title="Reload projects" aria-label="Reload projects">
            <RefreshCw size={16} />
          </button>
          <button onClick={() => setShowCreateModal(true)} className="btn btn-primary">
            <Plus size={16} /> New project
          </button>
        </div>
      </div>

      {projects.length > 3 && (
        <div className="meta-filter-bar">
          <div className="meta-search-input-wrap">
            <Search size={16} className="meta-search-icon" />
            <input
              type="text"
              placeholder="Search"
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              className="meta-input"
            />
          </div>
        </div>
      )}

      {loading && projects.length === 0 ? (
        <div className="meta-loading-box">
          <div className="meta-spinner" />
          <div>Loading projects</div>
        </div>
      ) : filteredProjects.length === 0 ? (
        <div className="meta-empty-state">
          <h3>{searchQuery ? 'Nothing matches' : 'No projects yet'}</h3>
          <p>
            {searchQuery
              ? `No project matches "${searchQuery}"`
              : 'Create a project for your Android app, then upload its APK.'}
          </p>
          {!searchQuery && (
            <button onClick={() => setShowCreateModal(true)} className="btn btn-primary">
              <Plus size={16} /> New project
            </button>
          )}
        </div>
      ) : (
        <div className="meta-projects-list">
          {filteredProjects.map((p) => (
            <div key={p.id} className="meta-project-row">
              <button type="button" className="meta-project-main" onClick={() => handleOpenProject(p)}>
                <span className="meta-project-name">{p.name}</span>
                {p.description && <span className="meta-project-desc">{p.description}</span>}
              </button>
              <code className="meta-mono meta-muted meta-project-id">{p.id}</code>
              <div className="meta-row-actions">
                <button
                  onClick={() => {
                    setActiveProject(p);
                    navigate(`/app/projects/${p.id}/versions`);
                  }}
                  className="btn btn-secondary btn-sm"
                >
                  Upload APK
                </button>
                <button onClick={() => handleOpenProject(p)} className="btn btn-secondary btn-sm">
                  Open
                </button>
              </div>
            </div>
          ))}
        </div>
      )}

      {showCreateModal && (
        <div className="meta-modal-overlay" onClick={() => !creating && setShowCreateModal(false)}>
          <div className="meta-modal-card" onClick={(e) => e.stopPropagation()}>
            <div className="meta-modal-header">
              <div className="meta-modal-title">New project</div>
              <button
                className="meta-modal-close"
                onClick={() => !creating && setShowCreateModal(false)}
                disabled={creating}
                aria-label="Close"
              >
                <X size={16} />
              </button>
            </div>

            <form onSubmit={handleCreateSubmit} className="meta-modal-form">
              <div className="meta-form-group">
                <label htmlFor="proj-name">App name</label>
                <input
                  id="proj-name"
                  type="text"
                  placeholder="Calculator"
                  value={newProjectName}
                  onChange={(e) => setNewProjectName(e.target.value)}
                  required
                  autoFocus
                  disabled={creating}
                  className="meta-input"
                />
              </div>

              <div className="meta-form-group">
                <label htmlFor="proj-desc">Description (optional)</label>
                <textarea
                  id="proj-desc"
                  rows={3}
                  value={newProjectDesc}
                  onChange={(e) => setNewProjectDesc(e.target.value)}
                  disabled={creating}
                  className="meta-input"
                />
              </div>

              <div className="meta-modal-footer">
                <button
                  type="button"
                  onClick={() => setShowCreateModal(false)}
                  disabled={creating}
                  className="btn btn-secondary"
                >
                  Cancel
                </button>
                <button type="submit" disabled={creating || !newProjectName.trim()} className="btn btn-primary">
                  {creating ? 'Creating…' : 'Create project'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
}
