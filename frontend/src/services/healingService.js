import { request, getAuthToken } from './api';

export const healingService = {
  async listProposals(projectId) {
    return await request(`/projects/${projectId}/healing-proposals`);
  },

  async approve(proposalId, note = '') {
    return await request(`/healing-proposals/${proposalId}/approve`, {
      method: 'POST',
      body: { reason: note || null }
    });
  },

  async reject(proposalId, reason = '') {
    return await request(`/healing-proposals/${proposalId}/reject`, {
      method: 'POST',
      body: { reason: reason || null }
    });
  },

  // --- AI healing agent ---

  async providers() {
    return await request('/ai/providers', { timeoutMs: 20000 });
  },

  async agentAttempts(projectId) {
    return await request(`/projects/${projectId}/healing-agent/attempts`);
  },

  async runAgent(proposalId, provider = null) {
    return await request(`/healing-proposals/${proposalId}/agent/run`, {
      method: 'POST',
      body: { provider: provider || null }
    });
  },

  /** decision: ACCEPT, REJECT or REDO. provider (REDO only): gemini, gemma or null for the other model. */
  async decide(proposalId, decision, note = '', provider = null) {
    return await request(`/healing-proposals/${proposalId}/agent/decision`, {
      method: 'POST',
      body: { decision, note: note || null, provider: provider || null }
    });
  },

  async learned(projectId) {
    return await request(`/projects/${projectId}/healing-memory`);
  },

  /** Downloads the reviewed fixes as a JSONL fine-tuning dataset. */
  async downloadDataset(projectId) {
    const token = getAuthToken();
    const res = await fetch(`/api/v1/projects/${projectId}/healing-memory/export`, {
      headers: token ? { Authorization: `Bearer ${token}` } : {}
    });
    if (!res.ok) throw new Error(`Download failed (${res.status})`);
    const blob = await res.blob();
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = 'maqp-healing-dataset.jsonl';
    a.click();
    URL.revokeObjectURL(url);
  }
};
