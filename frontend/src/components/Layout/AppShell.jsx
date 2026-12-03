import React, { useState, useEffect } from 'react';
import { Outlet, NavLink, useNavigate, useParams, useLocation, Link } from 'react-router-dom';
import { useAuth } from '../../context/AuthContext';
import { useProject } from '../../context/ProjectContext';
import { useToast } from '../../context/ToastContext';
import {
  ChevronsUpDown, CircleAlert, FolderOpen, LayoutDashboard, ListChecks, LogOut, Menu, Play,
  Settings, Shield, Smartphone, Wrench, X,
} from 'lucide-react';
import DeviceStatusBanner from '../Device/DeviceStatusBanner';
import './AppShell.css';

export default function AppShell() {
  const { user, logout } = useAuth();
  const { projects, activeProject, setActiveProject } = useProject();
  const { notifyInfo } = useToast();
  const navigate = useNavigate();
  const location = useLocation();
  const { projectId } = useParams();

  const [mobileMenuOpen, setMobileMenuOpen] = useState(false);
  const [apiOnline, setApiOnline] = useState(true);

  // Sync activeProject if route contains projectId
  useEffect(() => {
    if (projectId && (!activeProject || activeProject.id !== projectId)) {
      const found = projects.find((p) => p.id === projectId);
      if (found) {
        setActiveProject(found);
      }
    }
  }, [projectId, projects, activeProject, setActiveProject]);

  // A new page starts at the top, like a normal page load.
  useEffect(() => {
    window.scrollTo(0, 0);
  }, [location.pathname]);

  // Periodic health ping to /actuator/health
  useEffect(() => {
    const checkHealth = async () => {
      try {
        const res = await fetch('/actuator/health', { method: 'GET' });
        setApiOnline(res.ok);
      } catch {
        setApiOnline(false);
      }
    };
    checkHealth();
    const interval = setInterval(checkHealth, 30000);
    return () => clearInterval(interval);
  }, []);

  const handleProjectSelect = (e) => {
    const targetId = e.target.value;
    if (targetId === '__NEW__') {
      navigate('/app/projects?create=true');
      return;
    }
    const selected = projects.find((p) => p.id === targetId);
    if (selected) {
      setActiveProject(selected);
      const parts = location.pathname.split('/');
      const currentTab = parts[4] || 'dashboard';
      navigate(`/app/projects/${selected.id}/${currentTab}`);
    }
  };

  const handleSignOut = () => {
    logout();
    notifyInfo('You are signed out', 'Signed out');
    navigate('/login');
  };

  const currentProjectId = activeProject?.id || projectId || (projects.length > 0 ? projects[0].id : '');

  // Dynamic breadcrumb generation
  const pathParts = location.pathname.split('/').filter((p) => p && p !== 'app');
  const getBreadcrumbName = (part) => {
    switch (part) {
      case 'app': return 'Console';
      case 'projects': return 'Projects';
      case 'dashboard': return 'Overview';
      case 'versions': return 'App versions';
      case 'test-cases': return 'Test cases';
      case 'test-runs': return 'Test runs';
      case 'scans': return 'Security scans';
      case 'findings': return 'Findings';
      case 'healing': return 'Self-healing';
      case 'settings': return 'Settings';
      default:
        if (part === currentProjectId && activeProject) return activeProject.name;
        return part;
    }
  };

  const projectPath = (tab) => (currentProjectId ? `/app/projects/${currentProjectId}/${tab}` : '/app/projects');
  const navClass = ({ isActive }) => `meta-nav-item ${isActive ? 'active' : ''}`;
  const closeMenu = () => setMobileMenuOpen(false);

  return (
    <div className="meta-shell">
      <aside className={`meta-sidebar ${mobileMenuOpen ? 'open' : ''}`}>
        <div className="meta-sidebar-header">
          <Link to="/" className="meta-brand-logo">
            <span className="meta-brand-mark" aria-hidden="true"><span /></span>
            <span className="meta-brand-name">Aura QA</span>
          </Link>
          <button className="meta-sidebar-close-mobile" onClick={closeMenu} aria-label="Close menu">
            <X size={16} />
          </button>
        </div>

        {projects.length > 0 && (
          <div className="meta-project-switcher">
            <select value={currentProjectId} onChange={handleProjectSelect} className="meta-switcher-select" aria-label="Project">
              {projects.map((p) => (
                <option key={p.id} value={p.id}>{p.name}</option>
              ))}
              <option value="__NEW__">New project…</option>
            </select>
            <ChevronsUpDown size={14} className="meta-switcher-chevron" />
          </div>
        )}

        <nav className="meta-sidebar-nav">
          <div className="meta-nav-group-title">Project</div>
          <NavLink to={projectPath('dashboard')} className={navClass} onClick={closeMenu}>
            <LayoutDashboard size={16} /><span>Overview</span>
          </NavLink>
          <NavLink to={projectPath('versions')} className={navClass} onClick={closeMenu}>
            <Smartphone size={16} /><span>App versions</span>
          </NavLink>
          <NavLink to={projectPath('test-cases')} className={navClass} onClick={closeMenu}>
            <ListChecks size={16} /><span>Test cases</span>
          </NavLink>
          <NavLink to={projectPath('test-runs')} className={navClass} onClick={closeMenu}>
            <Play size={16} /><span>Test runs</span>
          </NavLink>

          <div className="meta-nav-group-title">Security</div>
          <NavLink to={projectPath('scans')} className={navClass} onClick={closeMenu}>
            <Shield size={16} /><span>Security scans</span>
          </NavLink>
          <NavLink to={projectPath('findings')} className={navClass} onClick={closeMenu}>
            <CircleAlert size={16} /><span>Findings</span>
          </NavLink>
          <NavLink to={projectPath('healing')} className={navClass} onClick={closeMenu}>
            <Wrench size={16} /><span>Self-healing</span>
          </NavLink>

          <div className="meta-nav-group-title">Workspace</div>
          <NavLink to="/app/projects" end className={navClass} onClick={closeMenu}>
            <FolderOpen size={16} /><span>All projects</span>
          </NavLink>
          {currentProjectId && (
            <NavLink to={projectPath('settings')} className={navClass} onClick={closeMenu}>
              <Settings size={16} /><span>Settings</span>
            </NavLink>
          )}
        </nav>

        <div className="meta-sidebar-footer">
          <div className="meta-api-status">
            <span className={`status-dot ${apiOnline ? 'online' : 'offline'}`} />
            <span>{apiOnline ? 'API connected' : 'API not reachable'}</span>
          </div>
          <div className="meta-user-card">
            <div className="meta-user-avatar">{user?.email?.charAt(0).toUpperCase() || 'U'}</div>
            <div className="meta-user-details">
              <div className="meta-user-email" title={user?.email}>{user?.email || 'Signed in'}</div>
            </div>
            <button onClick={handleSignOut} className="meta-signout-btn" title="Sign out" aria-label="Sign out">
              <LogOut size={16} />
            </button>
          </div>
        </div>
      </aside>

      <div className="meta-main-content">
        <header className="meta-topbar">
          <div className="meta-topbar-left">
            <button className="meta-hamburger" onClick={() => setMobileMenuOpen(true)} aria-label="Open menu">
              <Menu size={18} />
            </button>
            <div className="meta-breadcrumbs">
              {pathParts.map((part, index) => (
                <React.Fragment key={index}>
                  {index > 0 && <span className="meta-crumb-divider">/</span>}
                  <span className={`meta-crumb ${index === pathParts.length - 1 ? 'current' : ''}`}>
                    {getBreadcrumbName(part)}
                  </span>
                </React.Fragment>
              ))}
            </div>
          </div>

        </header>

        <main className="meta-page-body">
          {/* The device status sits outside the animated page so it stays put between the pages that run tests */}
          {/\/(versions|test-runs)$/.test(location.pathname) && (
            <div className="meta-shell-device"><DeviceStatusBanner /></div>
          )}
          {/* Keyed by path so each page change replays the short fade and rise */}
          <div key={location.pathname} className="meta-page-enter">
            <Outlet />
          </div>
        </main>
      </div>

      {mobileMenuOpen && <div className="meta-sidebar-backdrop" onClick={closeMenu} />}
    </div>
  );
}
