import { request } from './api';

export const healingService = {
  async listProposals(projectId) {
    return await request(`/projects/${projectId}/healing-proposals`);
  },

  async approve(proposalId, note = '') {
    return await request(`/healing-proposals/${proposalId}/approve`, {
      method: 'POST',
      body: JSON.stringify({ reason: note || null })
    });
  },

  async reject(proposalId, reason = '') {
    return await request(`/healing-proposals/${proposalId}/reject`, {
      method: 'POST',
      body: JSON.stringify({ reason: reason || null })
    });
  }
};
