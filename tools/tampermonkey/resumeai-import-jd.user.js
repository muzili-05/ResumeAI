// ==UserScript==
// @name         ResumeAI - 导入当前职位 JD
// @namespace    https://resumeai.local
// @version      1.0.1
// @description  用户主动点击后，将当前职位详情页中已展示的岗位信息导入本地 ResumeAI。
// @match        https://www.zhipin.com/*
// @match        https://m.zhipin.com/*
// @grant        GM_xmlhttpRequest
// @grant        GM_getValue
// @grant        GM_setValue
// @grant        GM_registerMenuCommand
// @connect      localhost
// ==/UserScript==

(() => {
  'use strict'

  const CONFIG_KEY = 'resumeai-import-config'
  const DEFAULT_CONFIG = { apiBaseUrl: 'http://localhost:8080', importToken: '' }

  function config() {
    return { ...DEFAULT_CONFIG, ...(GM_getValue(CONFIG_KEY, {}) || {}) }
  }

  function configure() {
    const current = config()
    const apiBaseUrl = window.prompt('ResumeAI 后端地址：', current.apiBaseUrl)
    if (!apiBaseUrl) return
    const importToken = window.prompt('粘贴 ResumeAI 页面生成的导入令牌：', current.importToken)
    if (!importToken) return
    GM_setValue(CONFIG_KEY, { apiBaseUrl: apiBaseUrl.replace(/\/$/, ''), importToken: importToken.trim() })
    window.alert('ResumeAI 导入配置已保存。')
  }

  function isVisible(element) {
    const style = window.getComputedStyle(element)
    const rect = element.getBoundingClientRect()
    return style.display !== 'none' && style.visibility !== 'hidden' && rect.width > 0 && rect.height > 0
  }

  function findVisibleElement(selectors, root = document) {
    for (const selector of selectors) {
      const element = Array.from(root.querySelectorAll(selector))
        .filter(isVisible)
        .at(-1)
      if (element) return element
    }
    return null
  }

  function textFrom(selectors, root = document) {
    return findVisibleElement(selectors, root)?.innerText?.trim() || ''
  }

  function findDetailHeading() {
    return Array.from(document.querySelectorAll('h1, h2, h3'))
      .filter(isVisible)
      .find((element) => element.innerText?.trim() === '职位描述') || null
  }

  function findDetailScope(anchor) {
    let scope = anchor?.parentElement
    for (let depth = 0; scope && depth < 8; depth += 1, scope = scope.parentElement) {
      const className = typeof scope.className === 'string' ? scope.className : ''
      if (className.includes('job-detail')) return scope
    }
    return anchor?.parentElement || document
  }

  function normalizeText(element) {
    return (element.innerText || '').replace(/\s+/g, ' ').trim()
  }

  function readTitleFromDetail(detailHeading) {
    if (!detailHeading) return ''

    const headingRect = detailHeading.getBoundingClientRect()
    const ignored = new Set(['职位描述', '收藏', '立即沟通', '举报', '工作地址', '查看更多信息', '去App'])
    const candidates = Array.from(document.querySelectorAll('h1, h2, div, span, a'))
      .filter(isVisible)
      .map((element) => {
        const text = normalizeText(element)
        const rect = element.getBoundingClientRect()
        const fontSize = Number.parseFloat(window.getComputedStyle(element).fontSize) || 0
        const fontWeight = Number.parseInt(window.getComputedStyle(element).fontWeight, 10) || 400
        return { element, text, rect, fontSize, fontWeight }
      })
      .filter(({ text, rect }) => {
        if (text.length < 2 || text.length > 80 || ignored.has(text)) return false
        if (/^[\d.,]+[kK元/天月-]+$/.test(text)) return false
        // 只考虑“职位描述”标题正上方、同一详情面板横向区域的短文本。
        return rect.bottom <= headingRect.top + 8
          && rect.bottom >= headingRect.top - 420
          && rect.left >= headingRect.left - 80
          && rect.left <= headingRect.left + 260
          && rect.width <= 620
          && rect.height <= 90
      })
      .map((candidate) => ({
        ...candidate,
        score: candidate.fontSize * 5
          + (candidate.fontWeight >= 600 ? 12 : 0)
          - Math.abs(candidate.rect.left - headingRect.left) * 0.05
          - (headingRect.top - candidate.rect.bottom) * 0.08,
      }))
      .sort((left, right) => right.score - left.score)

    return candidates[0]?.text || ''
  }

  function readCurrentJob() {
    // 仅读取用户当前打开且已显示的页面内容；不请求列表、不翻页、不执行账号操作。
    const jobDescriptionElement = findVisibleElement([
      '.job-sec-text',
      '.job-detail-section',
      '[class*="job-detail"]',
      '[class*="job-description"]',
    ])
    const jobDescription = jobDescriptionElement?.innerText?.trim() || ''
    const detailHeading = findDetailHeading()
    const detailScope = findDetailScope(detailHeading || jobDescriptionElement)
    const jobTitleSelectors = [
      '.job-name',
      '[class*="job-name"]',
      '[class*="position-name"]',
      '[class*="job-title"]',
      'h1',
    ]
    // 优先按“职位描述”标题定位右侧详情栏；不要从整个 document 取第一个岗位卡片。
    const jobTitle = readTitleFromDetail(detailHeading) || textFrom(jobTitleSelectors, detailScope)
    const companyName = textFrom([
      '.company-name',
      '[class*="company-name"]',
      '[class*="company-title"]',
    ], detailScope)
    return { jobTitle, companyName, jobDescription, sourceUrl: window.location.href }
  }

  function notify(message, isError = false) {
    const old = document.getElementById('resumeai-import-toast')
    old?.remove()
    const toast = document.createElement('div')
    toast.id = 'resumeai-import-toast'
    toast.textContent = message
    toast.style.cssText = [
      'position:fixed', 'right:24px', 'bottom:24px', 'z-index:2147483647',
      'padding:12px 16px', 'border-radius:8px', 'color:#fff',
      `background:${isError ? '#d93025' : '#1677ff'}`, 'box-shadow:0 4px 16px rgba(0,0,0,.18)',
      'font-size:14px',
    ].join(';')
    document.body.appendChild(toast)
    window.setTimeout(() => toast.remove(), 3200)
  }

  function importCurrentJob() {
    const { apiBaseUrl, importToken } = config()
    if (!importToken) {
      configure()
      return
    }
    const job = readCurrentJob()
    if (!job.jobTitle || !job.jobDescription) {
      notify('未识别到岗位名称或 JD。请打开职位详情页后再点击导入。', true)
      return
    }
    const confirmedTitle = window.prompt('确认或修改当前岗位名称：', job.jobTitle)
    if (!confirmedTitle?.trim()) {
      return
    }
    job.jobTitle = confirmedTitle.trim()
    notify(`正在导入：${job.jobTitle}`)
    GM_xmlhttpRequest({
      method: 'POST',
      url: `${apiBaseUrl}/api/browser/job-imports`,
      headers: {
        'Content-Type': 'application/json',
        'X-ResumeAI-Import-Token': importToken,
      },
      data: JSON.stringify(job),
      onload: (response) => {
        try {
          const body = JSON.parse(response.responseText)
          if (response.status >= 200 && response.status < 300 && body.success) {
            notify('岗位 JD 已导入 ResumeAI，可回到“岗位导入”页面匹配简历。')
            return
          }
          notify(body.message || '导入失败，请重新生成导入令牌。', true)
        } catch {
          notify('导入响应无法识别，请确认 ResumeAI 后端已启动。', true)
        }
      },
      onerror: () => notify('无法连接 ResumeAI 后端，请确认 8080 服务已启动。', true),
    })
  }

  function mountButton() {
    if (document.getElementById('resumeai-import-jd-button')) return
    const button = document.createElement('button')
    button.id = 'resumeai-import-jd-button'
    button.type = 'button'
    button.textContent = '导入 ResumeAI'
    button.title = '导入当前页面已展示的岗位 JD'
    button.style.cssText = [
      'position:fixed', 'right:24px', 'bottom:78px', 'z-index:2147483646',
      'border:0', 'border-radius:999px', 'padding:11px 16px', 'cursor:pointer',
      'background:#1677ff', 'color:#fff', 'font-weight:600', 'box-shadow:0 4px 16px rgba(22,119,255,.32)',
    ].join(';')
    button.addEventListener('click', importCurrentJob)
    document.body.appendChild(button)
  }

  GM_registerMenuCommand('配置 ResumeAI 导入', configure)
  mountButton()
  new MutationObserver(mountButton).observe(document.documentElement, { childList: true, subtree: true })
})()
