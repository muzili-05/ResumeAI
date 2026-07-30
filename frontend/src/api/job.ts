import { apiRequest } from './http'
import type { BrowserImportToken, ImportedJob } from './types'

export function createBrowserImportToken(): Promise<BrowserImportToken> {
  return apiRequest({ method: 'POST', url: '/browser/import-token' })
}

export function listImportedJobs(): Promise<ImportedJob[]> {
  return apiRequest({ method: 'GET', url: '/job-imports' })
}

export function getImportedJob(id: number): Promise<ImportedJob> {
  return apiRequest({ method: 'GET', url: `/job-imports/${id}` })
}
