import ElementPlus from 'element-plus'
import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import {
  buildRejectedAgentExecutionTrace,
  buildValidAgentExecutionTrace,
} from '../test/agentExecutionTraceFixtures'
import AgentExecutionTracePanel from './AgentExecutionTracePanel.vue'

describe('AgentExecutionTracePanel', () => {
  it('按计划顺序展示六个工具、依赖、预算和脱敏调用轨迹', () => {
    const wrapper = mount(AgentExecutionTracePanel, {
      props: {
        trace: buildValidAgentExecutionTrace(),
        loading: false,
        error: '',
      },
      global: { plugins: [ElementPlus] },
    })

    expect(wrapper.findAll('[data-plan-node-id]')).toHaveLength(6)
    expect(
      wrapper.findAll('[data-plan-node-id]').map((item) => item.attributes('data-plan-node-id')),
    ).toEqual([
      'analyze-jd',
      'extract-evidence',
      'analyze-gap',
      'rewrite-resume',
      'fact-check',
      'generate-report',
    ])
    expect(wrapper.findAll('[data-tool-call-id]')).toHaveLength(6)
    expect(wrapper.text()).toContain('6 / 8')
    expect(wrapper.text()).toContain('6 / 12')
    expect(wrapper.text()).toContain('1 / 2')
    expect(wrapper.text()).toContain('jd-analyzer@1.0.0')
    expect(wrapper.text()).toContain('career-agent.jd-analysis-input')
    expect(wrapper.text()).toContain('analyze-jd、extract-evidence')
    expect(wrapper.text()).toContain('计划已通过')
    expect(wrapper.text()).toContain('输入哈希')
    expect(wrapper.text()).not.toContain('requestJson')
    expect(wrapper.text()).not.toContain('responseJson')
  })

  it('计划被拒绝时只展示固定安全原因，不展示未知原始错误', () => {
    const known = mount(AgentExecutionTracePanel, {
      props: {
        trace: buildRejectedAgentExecutionTrace('PLAN_UNKNOWN_TOOL'),
        loading: false,
        error: '',
      },
      global: { plugins: [ElementPlus] },
    })
    expect(known.text()).toContain('候选计划包含未授权工具')
    expect(known.find('[data-testid="plan-rejected"]').exists()).toBe(true)
    expect(known.find('[data-plan-node-id]').exists()).toBe(false)

    const unknown = mount(AgentExecutionTracePanel, {
      props: {
        trace: buildRejectedAgentExecutionTrace('AGENT_PLAN_PRIVATE_DETAIL'),
        loading: false,
        error: '',
      },
      global: { plugins: [ElementPlus] },
    })
    expect(unknown.text()).toContain('候选计划未通过安全策略')
    expect(unknown.text()).not.toContain('AGENT_PLAN_PRIVATE_DETAIL')
  })

  it('加载期间不展示旧轨迹，契约错误时提供显式重试', async () => {
    const wrapper = mount(AgentExecutionTracePanel, {
      props: {
        trace: buildValidAgentExecutionTrace(),
        loading: true,
        error: '',
      },
      global: { plugins: [ElementPlus] },
    })
    expect(wrapper.find('[data-testid="execution-trace-loading"]').exists()).toBe(true)
    expect(wrapper.find('[data-plan-node-id]').exists()).toBe(false)

    await wrapper.setProps({
      trace: null,
      loading: false,
      error: '执行轨迹校验失败，已停止展示不可信的计划和工具调用。',
    })
    expect(wrapper.text()).toContain('执行轨迹暂不可用')
    expect(wrapper.find('[data-plan-node-id]').exists()).toBe(false)
    await wrapper.get('button').trigger('click')
    expect(wrapper.emitted('retry')).toHaveLength(1)
  })

  it('把服务端字符串按文本渲染，不执行 HTML', () => {
    const trace = buildValidAgentExecutionTrace()
    trace.calls[0].resultSource = '<img src=x onerror="alert(1)">'
    const wrapper = mount(AgentExecutionTracePanel, {
      props: { trace, loading: false, error: '' },
      global: { plugins: [ElementPlus] },
    })

    expect(wrapper.find('.tool-call-card img').exists()).toBe(false)
    expect(wrapper.text()).toContain('<img src=x onerror="alert(1)">')
  })
})
