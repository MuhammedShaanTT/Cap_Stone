import { request, requestBlob } from './api';

export const projectService = {
  async getProjects() {
    return await request('/projects', { method: 'GET' });
  },

  async getProject(projectId) {
    return await request(`/projects/${projectId}`, { method: 'GET' });
  },

  async createProject(name, description) {
    return await request('/projects', {
      method: 'POST',
      body: { name, description }
    });
  },

  async getDashboard(projectId) {
    return await request(`/projects/${projectId}/dashboard`, { method: 'GET' });
  },

  async getAppVersions(projectId) {
    return await request(`/projects/${projectId}/app-versions`, { method: 'GET' });
  },

  // The package name is read from the APK when it is uploaded, so it is optional here.
  async createAppVersion(projectId, version, platform = 'ANDROID', packageName = null) {
    return await request(`/projects/${projectId}/app-versions`, {
      method: 'POST',
      body: { version, platform, ...(packageName ? { packageName } : {}) }
    });
  },

  // Automatic testing: explore the app on the emulator, write tests from its real screens, run them.
  async restartAutoTest(projectId, versionId) {
    return await request(`/projects/${projectId}/app-versions/${versionId}/auto-test`, { method: 'POST' });
  },

  async getExploration(projectId, versionId) {
    return await request(`/projects/${projectId}/app-versions/${versionId}/exploration`, { method: 'GET' }, 0);
  },

  async getExplorationScreenshot(projectId, versionId, screenKey) {
    return await requestBlob(`/projects/${projectId}/app-versions/${versionId}/exploration/screens/${screenKey}/screenshot`);
  },

  async getTestCases(projectId) {
    return await request(`/projects/${projectId}/test-cases`, { method: 'GET' });
  },

  async createTestCase(projectId, testCaseData) {
    return await request(`/projects/${projectId}/test-cases`, {
      method: 'POST',
      body: testCaseData
    });
  },

  async getSecurityScans(projectId) {
    return await request(`/projects/${projectId}/security-scans`, { method: 'GET' });
  },

  async createSecurityScan(projectId, scanData = {}) {
    return await request(`/projects/${projectId}/security-scans`, {
      method: 'POST',
      body: scanData
    });
  },

  async getPipelineRuns(projectId) {
    return await request(`/projects/${projectId}/pipeline-runs`, { method: 'GET' });
  },

  async createPipelineRun(projectId, branch = 'main', commitSha = 'HEAD') {
    return await request(`/projects/${projectId}/pipeline-runs`, {
      method: 'POST',
      body: { branch, commitSha }
    });
  },

  async getTestRuns(testCaseId) {
    return await request(`/test-cases/${testCaseId}/test-runs`, { method: 'GET' });
  },

  async createTestRun(testCaseId, runData = {}) {
    return await request(`/test-cases/${testCaseId}/test-runs`, {
      method: 'POST',
      body: runData
    });
  }
};
