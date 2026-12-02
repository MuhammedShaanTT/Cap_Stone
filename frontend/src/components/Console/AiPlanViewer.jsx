import React, { useState } from 'react';
import { CircleCheck, X } from 'lucide-react';

export default function AiPlanViewer({ planData, onClose }) {
  const [activeTab, setActiveTab] = useState('plan'); // 'plan' | 'cases' | 'improvements'
  const [expandedCase, setExpandedCase] = useState(null);

  if (!planData) return null;

  const {
    appName,
    packageName,
    version,
    testPlan,
    generatedTestCases = [],
    applicationImprovements,
    modelUsed,
    persistedTestCasesCount
  } = planData;

  const getPriorityStyle = (priority) => {
    switch ((priority || '').toUpperCase()) {
      case 'CRITICAL':
        return { background: 'var(--negative-soft)', color: 'var(--negative)', border: '1px solid var(--negative)' };
      case 'HIGH':
        return { background: 'var(--caution-soft)', color: 'var(--caution)', border: '1px solid var(--caution)' };
      case 'MEDIUM':
        return { background: 'var(--caution-soft)', color: 'var(--caution)', border: '1px solid var(--caution)' };
      default:
        return { background: 'var(--hairline)', color: 'var(--text-primary)', border: '1px solid var(--text-primary)' };
    }
  };

  const getCategoryStyle = (category) => {
    switch ((category || '').toUpperCase()) {
      case 'SECURITY':
        return { background: 'rgba(168, 85, 247, 0.2)', color: 'var(--text-primary)', border: '1px solid #a855f7' };
      case 'SMOKE':
        return { background: 'var(--positive-soft)', color: 'var(--positive)', border: '1px solid var(--positive)' };
      case 'PERFORMANCE':
        return { background: 'rgba(236, 72, 153, 0.2)', color: '#f472b6', border: '1px solid #ec4899' };
      default:
        return { background: 'var(--hairline)', color: 'var(--text-primary)', border: '1px solid var(--text-primary)' };
    }
  };

  return (
    <div style={{
      marginTop: '1.25rem',
      background: 'var(--surface-raised)',
      border: '1px solid var(--text-primary)',
      borderRadius: '10px',
      padding: '1.25rem',
      boxShadow: 'none',
      color: 'var(--text-primary)',
      animation: 'fadeIn 0.3s ease-out'
    }}>
      {/* Header */}
      <div style={{
        display: 'flex',
        justifyContent: 'space-between',
        alignItems: 'flex-start',
        borderBottom: '1px solid var(--hairline-strong)',
        paddingBottom: '0.85rem',
        marginBottom: '1rem'
      }}>
        <div>
          <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', marginBottom: '0.25rem' }}>
            
            <h3 style={{ fontSize: '1.05rem', fontWeight: 600, margin: 0, color: 'var(--text-primary)' }}>
              Test plan
            </h3>
            <span className="meta-mono meta-muted">{modelUsed || 'Gemini'}</span>
          </div>
          <div style={{ fontSize: '0.78rem', color: 'var(--text-secondary)' }}>
            {appName} · <code className="meta-mono">{packageName}</code> · v{version}
          </div>
        </div>

        {onClose && (
          <button
            onClick={onClose}
            style={{
              background: 'transparent',
              border: 'none',
              color: 'var(--text-secondary)',
              cursor: 'pointer',
              fontSize: '1.1rem',
              lineHeight: 1
            }}
            title="Close" aria-label="Close"
          ><X size={16} /></button>
        )}
      </div>

      {/* Persistence Notice */}
      <div style={{
        display: 'flex',
        alignItems: 'center',
        gap: '0.6rem',
        background: 'var(--positive-soft)',
        border: '1px solid var(--positive-soft)',
        padding: '0.6rem 0.85rem',
        borderRadius: '6px',
        fontSize: '0.78rem',
        color: 'var(--positive)',
        marginBottom: '1rem'
      }}>
        <CircleCheck size={16} />
        <span>
          {persistedTestCasesCount} test cases were added to this project and can run on the emulator
        </span>
      </div>

      {/* Tabs */}
      <div style={{
        display: 'flex',
        gap: '0.5rem',
        borderBottom: '1px solid var(--hairline-strong)',
        paddingBottom: '0.5rem',
        marginBottom: '1.15rem'
      }}>
        <button
          type="button"
          onClick={() => setActiveTab('plan')}
          style={{
            background: activeTab === 'plan' ? 'var(--surface-raised)' : 'transparent',
            color: activeTab === 'plan' ? 'var(--text-primary)' : 'var(--text-secondary)',
            border: 'none',
            borderRadius: '6px',
            padding: '0.45rem 0.85rem',
            fontSize: '0.8rem',
            fontWeight: 600,
            cursor: 'pointer',
            transition: 'background-color 150ms var(--ease), color 150ms var(--ease)'
          }}
        >
          Strategy
        </button>

        <button
          type="button"
          onClick={() => setActiveTab('cases')}
          style={{
            background: activeTab === 'cases' ? 'var(--surface-raised)' : 'transparent',
            color: activeTab === 'cases' ? 'var(--text-primary)' : 'var(--text-secondary)',
            border: 'none',
            borderRadius: '6px',
            padding: '0.45rem 0.85rem',
            fontSize: '0.8rem',
            fontWeight: 600,
            cursor: 'pointer',
            transition: 'background-color 150ms var(--ease), color 150ms var(--ease)'
          }}
        >
          Test cases ({generatedTestCases.length})
        </button>

        <button
          type="button"
          onClick={() => setActiveTab('improvements')}
          style={{
            background: activeTab === 'improvements' ? 'var(--surface-raised)' : 'transparent',
            color: activeTab === 'improvements' ? 'var(--text-primary)' : 'var(--text-secondary)',
            border: 'none',
            borderRadius: '6px',
            padding: '0.45rem 0.85rem',
            fontSize: '0.8rem',
            fontWeight: 600,
            cursor: 'pointer',
            transition: 'background-color 150ms var(--ease), color 150ms var(--ease)'
          }}
        >
          Improvements
        </button>
      </div>

      {/* TAB 1: TEST PLAN */}
      {activeTab === 'plan' && testPlan && (
        <div style={{ display: 'flex', flexDirection: 'column', gap: '1rem', fontSize: '0.82rem' }}>
          {/* Executive Summary */}
          <div style={{
            background: 'var(--surface-card)',
            border: '1px solid var(--hairline)',
            padding: '0.85rem 1rem',
            borderRadius: '10px',
            lineHeight: 1.55
          }}>
            <h4 style={{ margin: '0 0 0.35rem 0', color: 'var(--text-primary)', fontSize: '0.9rem' }}>
              {testPlan.title || 'Test strategy'}
            </h4>
            <p style={{ margin: 0, color: 'var(--text-primary)' }}>{testPlan.executiveSummary}</p>
          </div>

          {/* Scope */}
          {testPlan.scope && (
            <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '0.85rem' }}>
              <div style={{ background: 'var(--surface-deep)', padding: '0.75rem', borderRadius: '6px', border: '1px solid var(--hairline-strong)' }}>
                <div style={{ fontWeight: 500, color: 'var(--text-primary)', marginBottom: '0.35rem' }}>In scope</div>
                <ul style={{ margin: 0, paddingLeft: '1.1rem', color: 'var(--text-secondary)' }}>
                  {testPlan.scope.inScope?.map((item, idx) => (
                    <li key={idx} style={{ marginBottom: '0.2rem' }}>{item}</li>
                  ))}
                </ul>
              </div>

              <div style={{ background: 'var(--surface-deep)', padding: '0.75rem', borderRadius: '6px', border: '1px solid var(--hairline-strong)' }}>
                <div style={{ fontWeight: 500, color: 'var(--text-primary)', marginBottom: '0.35rem' }}>Out of scope</div>
                <ul style={{ margin: 0, paddingLeft: '1.1rem', color: 'var(--text-secondary)' }}>
                  {testPlan.scope.outOfScope?.map((item, idx) => (
                    <li key={idx} style={{ marginBottom: '0.2rem' }}>{item}</li>
                  ))}
                </ul>
              </div>
            </div>
          )}

          {/* Device Matrix */}
          {testPlan.deviceMatrix && testPlan.deviceMatrix.length > 0 && (
            <div style={{ background: 'var(--surface-deep)', padding: '0.85rem', borderRadius: '6px', border: '1px solid var(--hairline-strong)' }}>
              <div style={{ fontWeight: 600, color: 'var(--text-primary)', marginBottom: '0.5rem', display: 'flex', alignItems: 'center', gap: '0.4rem' }}>
                <span>Devices</span>
              </div>
              <div style={{ display: 'flex', flexDirection: 'column', gap: '0.4rem' }}>
                {testPlan.deviceMatrix.map((dev, idx) => (
                  <div key={idx} style={{
                    display: 'flex',
                    alignItems: 'center',
                    gap: '0.5rem',
                    background: 'var(--surface-raised)',
                    padding: '0.4rem 0.75rem',
                    borderRadius: '4px',
                    color: 'var(--text-primary)'
                  }}>
                    <span style={{ color: 'var(--text-primary)' }}>•</span>
                    <span>{dev}</span>
                  </div>
                ))}
              </div>
            </div>
          )}

          {/* Testing Phases */}
          {testPlan.testingPhases && testPlan.testingPhases.length > 0 && (
            <div style={{ background: 'var(--surface-deep)', padding: '0.85rem', borderRadius: '6px', border: '1px solid var(--hairline-strong)' }}>
              <div style={{ fontWeight: 600, color: 'var(--text-primary)', marginBottom: '0.6rem' }}>
                Phases
              </div>
              <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))', gap: '0.65rem' }}>
                {testPlan.testingPhases.map((phase, idx) => (
                  <div key={idx} style={{
                    background: 'var(--surface-raised)',
                    border: '1px solid var(--hairline-strong)',
                    borderRadius: '6px',
                    padding: '0.65rem'
                  }}>
                    <div style={{ fontWeight: 600, color: 'var(--text-primary)', marginBottom: '0.25rem' }}>
                      {phase.phase}
                    </div>
                    <div style={{ fontSize: '0.76rem', color: 'var(--text-secondary)', lineHeight: 1.4 }}>
                      {phase.description}
                    </div>
                  </div>
                ))}
              </div>
            </div>
          )}

          {/* Exit Criteria */}
          {testPlan.exitCriteria && testPlan.exitCriteria.length > 0 && (
            <div style={{ background: 'var(--surface-deep)', padding: '0.85rem', borderRadius: '6px', border: '1px solid var(--hairline-strong)' }}>
              <div style={{ fontWeight: 600, color: 'var(--text-primary)', marginBottom: '0.4rem' }}>
                Exit criteria
              </div>
              <ul style={{ margin: 0, paddingLeft: '1.2rem', color: 'var(--text-secondary)' }}>
                {testPlan.exitCriteria.map((crit, idx) => (
                  <li key={idx} style={{ marginBottom: '0.25rem' }}>{crit}</li>
                ))}
              </ul>
            </div>
          )}
        </div>
      )}

      {/* TAB 2: TEST CASES */}
      {activeTab === 'cases' && (
        <div style={{ display: 'flex', flexDirection: 'column', gap: '0.75rem', fontSize: '0.82rem' }}>
          {generatedTestCases.length === 0 ? (
            <div style={{ color: 'var(--text-secondary)', textAlign: 'center', padding: '1rem' }}>
              No test cases generated.
            </div>
          ) : (
            generatedTestCases.map((tc, idx) => {
              const isExpanded = expandedCase === idx;
              return (
                <div key={tc.id || idx} style={{
                  background: 'var(--surface-deep)',
                  border: '1px solid var(--hairline-strong)',
                  borderRadius: '6px',
                  padding: '0.75rem',
                  transition: 'border 0.15s ease'
                }}>
                  {/* Test Case Header */}
                  <div
                    onClick={() => setExpandedCase(isExpanded ? null : idx)}
                    style={{
                      display: 'flex',
                      justifyContent: 'space-between',
                      alignItems: 'center',
                      cursor: 'pointer'
                    }}
                  >
                    <div style={{ display: 'flex', alignItems: 'center', gap: '0.6rem' }}>
                      <span style={{
                        fontSize: '0.7rem',
                        fontWeight: 600,
                        padding: '2px 6px',
                        borderRadius: '4px',
                        ...getPriorityStyle(tc.priority)
                      }}>
                        {tc.priority || 'HIGH'}
                      </span>

                      <span style={{
                        fontSize: '0.7rem',
                        fontWeight: 600,
                        padding: '2px 6px',
                        borderRadius: '4px',
                        ...getCategoryStyle(tc.category)
                      }}>
                        {tc.category || 'FUNCTIONAL'}
                      </span>

                      <span style={{ fontWeight: 600, color: 'var(--text-primary)' }}>
                        {tc.name}
                      </span>
                    </div>

                    <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', color: 'var(--text-secondary)', fontSize: '0.75rem' }}>
                      <span>{tc.steps?.length || 0} steps</span>
                      <span>{isExpanded ? '▲' : '▼'}</span>
                    </div>
                  </div>

                  {/* Expanded Details */}
                  {isExpanded && (
                    <div style={{ marginTop: '0.75rem', borderTop: '1px solid var(--surface-raised)', paddingTop: '0.75rem' }}>
                      {/* Preconditions */}
                      {tc.preconditions && tc.preconditions.length > 0 && (
                        <div style={{ marginBottom: '0.6rem', fontSize: '0.76rem', color: 'var(--text-secondary)' }}>
                          <strong style={{ color: 'var(--text-secondary)' }}>Preconditions:</strong> {tc.preconditions.join('; ')}
                        </div>
                      )}

                      {/* Steps Table */}
                      <div style={{
                        background: 'var(--surface-raised)',
                        borderRadius: '4px',
                        overflow: 'hidden',
                        marginBottom: '0.6rem'
                      }}>
                        <table style={{ width: '100%', borderCollapse: 'collapse', fontSize: '0.76rem' }}>
                          <thead>
                            <tr style={{ background: 'var(--surface-deep)', color: 'var(--text-secondary)', textAlign: 'left' }}>
                              <th style={{ padding: '0.35rem 0.5rem', width: '35px' }}>#</th>
                              <th style={{ padding: '0.35rem 0.5rem', width: '75px' }}>Action</th>
                              <th style={{ padding: '0.35rem 0.5rem' }}>Target / Locator</th>
                              <th style={{ padding: '0.35rem 0.5rem' }}>Description</th>
                            </tr>
                          </thead>
                          <tbody>
                            {tc.steps?.map((st, sIdx) => (
                              <tr key={sIdx} style={{ borderTop: '1px solid var(--hairline-strong)' }}>
                                <td style={{ padding: '0.35rem 0.5rem', color: 'var(--text-muted)' }}>{st.order || sIdx + 1}</td>
                                <td style={{ padding: '0.35rem 0.5rem' }}>
                                  <span style={{
                                    background: 'var(--surface-deep)',
                                    color: 'var(--text-primary)',
                                    padding: '1px 5px',
                                    borderRadius: '3px',
                                    fontWeight: 600,
                                    fontSize: '0.7rem'
                                  }}>
                                    {st.action}
                                  </span>
                                </td>
                                <td style={{ padding: '0.35rem 0.5rem', color: 'var(--text-primary)', fontFamily: 'monospace' }}>
                                  {st.target}
                                </td>
                                <td style={{ padding: '0.35rem 0.5rem', color: 'var(--text-secondary)' }}>
                                  {st.description}
                                </td>
                              </tr>
                            ))}
                          </tbody>
                        </table>
                      </div>

                      {/* Expected Results */}
                      {tc.expectedResults && tc.expectedResults.length > 0 && (
                        <div style={{ fontSize: '0.76rem', color: 'var(--positive)' }}>
                          <strong>Expected Outcome:</strong> {tc.expectedResults.join('; ')}
                        </div>
                      )}
                    </div>
                  )}
                </div>
              );
            })
          )}
        </div>
      )}

      {/* TAB 3: APP IMPROVEMENTS */}
      {activeTab === 'improvements' && applicationImprovements && (
        <div style={{
          display: 'grid',
          gridTemplateColumns: 'repeat(auto-fit, minmax(280px, 1fr))',
          gap: '1rem',
          fontSize: '0.82rem'
        }}>
          {/* Security */}
          <div style={{
            background: 'var(--surface-deep)',
            border: '1px solid var(--negative-soft)',
            borderRadius: '8px',
            padding: '0.85rem'
          }}>
            <div style={{ fontWeight: 600, color: 'var(--negative)', marginBottom: '0.5rem', display: 'flex', alignItems: 'center', gap: '0.4rem' }}>
              <span>Security</span>
            </div>
            <ul style={{ margin: 0, paddingLeft: '1.2rem', color: 'var(--text-secondary)' }}>
              {applicationImprovements.security?.map((item, idx) => (
                <li key={idx} style={{ marginBottom: '0.4rem', lineHeight: 1.45 }}>{item}</li>
              ))}
            </ul>
          </div>

          {/* Performance */}
          <div style={{
            background: 'var(--surface-deep)',
            border: '1px solid var(--hairline)',
            borderRadius: '8px',
            padding: '0.85rem'
          }}>
            <div style={{ fontWeight: 600, color: 'var(--text-primary)', marginBottom: '0.5rem', display: 'flex', alignItems: 'center', gap: '0.4rem' }}>
              <span>Performance and battery</span>
            </div>
            <ul style={{ margin: 0, paddingLeft: '1.2rem', color: 'var(--text-secondary)' }}>
              {applicationImprovements.performance?.map((item, idx) => (
                <li key={idx} style={{ marginBottom: '0.4rem', lineHeight: 1.45 }}>{item}</li>
              ))}
            </ul>
          </div>

          {/* UI/UX & Accessibility */}
          <div style={{
            background: 'var(--surface-deep)',
            border: '1px solid rgba(168, 85, 247, 0.4)',
            borderRadius: '8px',
            padding: '0.85rem'
          }}>
            <div style={{ fontWeight: 600, color: 'var(--text-primary)', marginBottom: '0.5rem', display: 'flex', alignItems: 'center', gap: '0.4rem' }}>
              <span>UI and accessibility</span>
            </div>
            <ul style={{ margin: 0, paddingLeft: '1.2rem', color: 'var(--text-secondary)' }}>
              {applicationImprovements.uiUx?.map((item, idx) => (
                <li key={idx} style={{ marginBottom: '0.4rem', lineHeight: 1.45 }}>{item}</li>
              ))}
            </ul>
          </div>

          {/* Architecture */}
          <div style={{
            background: 'var(--surface-deep)',
            border: '1px solid var(--positive-soft)',
            borderRadius: '8px',
            padding: '0.85rem'
          }}>
            <div style={{ fontWeight: 500, color: 'var(--text-primary)', marginBottom: '0.5rem', display: 'flex', alignItems: 'center', gap: '0.4rem' }}>
              <span>Architecture</span>
            </div>
            <ul style={{ margin: 0, paddingLeft: '1.2rem', color: 'var(--text-secondary)' }}>
              {applicationImprovements.architecture?.map((item, idx) => (
                <li key={idx} style={{ marginBottom: '0.4rem', lineHeight: 1.45 }}>{item}</li>
              ))}
            </ul>
          </div>
        </div>
      )}
    </div>
  );
}
