import type { BuildInfo } from '@/api/buildInfo'
import { fetchBuildInfo } from '@/api/buildInfo'

/**
 * Сведения о сборке фронта и сервера: ветка, время сборки, время и id коммита.
 * Фронт: значения подставляет сборка (quasar.config.ts > makeBuildEnv). Сервер: читается один раз, дальше отдаётся
 * прочитанное; не прочиталось — следующий вызов читает снова.
 */

/** Сведения о сборке фронта. */
export const frontendBuild: Pick<BuildInfo, 'branch' | 'buildDate' | 'commitId' | 'commitDate'> = {
  branch: import.meta.env.ZHSR_BUILD_BRANCH,
  buildDate: import.meta.env.ZHSR_BUILD_DATE,
  commitId: import.meta.env.ZHSR_BUILD_COMMIT_ID,
  commitDate: import.meta.env.ZHSR_BUILD_COMMIT_DATE,
}

let backendPromise: Promise<BuildInfo> | null = null

/** Сведения о сборке сервера. */
export async function backendBuild(): Promise<BuildInfo> {
  backendPromise ??= fetchBuildInfo()
  try {
    return await backendPromise
  } catch (e) {
    backendPromise = null
    throw e
  }
}
