import ElementPlus from 'element-plus'
import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import {
  buildValidEvidenceTrace,
  KUBERNETES_REQUIREMENT_ID,
  REDIS_EVIDENCE_ID,
  REDIS_REQUIREMENT_ID,
} from '../test/agentEvidenceFixtures'
import AgentEvidenceTracePanel from './AgentEvidenceTracePanel.vue'

describe('AgentEvidenceTracePanel', () => {
  it('按 JD 条目、证据和结论顺序展示完整追溯关系', () => {
    const wrapper = mount(AgentEvidenceTracePanel, {
      props: { trace: buildValidEvidenceTrace(), loading: false, error: '' },
      global: { plugins: [ElementPlus] },
    })

    const requirements = wrapper.findAll('[data-requirement-id]')
    expect(requirements.map((item) => item.attributes('data-requirement-id'))).toEqual([
      REDIS_REQUIREMENT_ID,
      KUBERNETES_REQUIREMENT_ID,
    ])
    expect(requirements[0].text()).toContain('熟悉 Redis，并能用于高并发缓存场景')
    expect(requirements[0].text()).toContain(REDIS_EVIDENCE_ID)
    expect(requirements[0].text()).toContain('使用 Redis 缓存热点岗位数据')
    expect(requirements[0].text()).toContain('项目经历 · 第 1 页 · 第 12–13 行 · 字符 120–148')
    expect(requirements[0].text()).toContain('有证据支持')

    expect(requirements[1].text()).toContain('当前简历中未找到可引用证据')
    expect(requirements[1].text()).toContain('不代表用户一定不具备该能力')
    expect(requirements[1].text()).toContain('UNKNOWN · 无法判断')
    expect(requirements[1].text()).toContain('NEED_CONFIRMATION')
    expect(wrapper.text()).toContain('在线补充并恢复运行属于 A4')
    expect(wrapper.text()).toContain('A3 不会让 Planner 补造经历')
    expect(wrapper.findAll('button')).toHaveLength(0)
  })

  it('追溯加载失败时只展示安全错误并发出重试事件', async () => {
    const wrapper = mount(AgentEvidenceTracePanel, {
      props: {
        trace: null,
        loading: false,
        error: '依据产物校验失败，已停止展示不可信内容。',
      },
      global: { plugins: [ElementPlus] },
    })

    expect(wrapper.text()).toContain('依据追溯暂不可用')
    expect(wrapper.text()).toContain('已停止展示不可信内容')
    await wrapper.get('button').trigger('click')
    expect(wrapper.emitted('retry')).toHaveLength(1)
  })

  it('加载期间不提前展示尚未校验的内容', () => {
    const wrapper = mount(AgentEvidenceTracePanel, {
      props: { trace: buildValidEvidenceTrace(), loading: true, error: '' },
      global: { plugins: [ElementPlus] },
    })

    expect(wrapper.find('[data-testid="evidence-trace-loading"]').exists()).toBe(true)
    expect(wrapper.find('[data-requirement-id]').exists()).toBe(false)
  })

  it('把证据原文按文本渲染，不执行其中的 HTML', () => {
    const trace = buildValidEvidenceTrace()
    trace.items[0].evidence[0].sourceText = '<img src=x onerror="alert(1)">'
    const wrapper = mount(AgentEvidenceTracePanel, {
      props: { trace, loading: false, error: '' },
      global: { plugins: [ElementPlus] },
    })

    expect(wrapper.find('.evidence-source-card img').exists()).toBe(false)
    expect(wrapper.text()).toContain('<img src=x onerror="alert(1)">')
  })
})
