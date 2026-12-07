import { http } from './http'

/**
 * Сведения о сборке сервера (сервер zhsr-app: BuildInfoController). Входа не требует: версия сервера видна ещё на
 * странице входа.
 */

export interface BuildInfo {
  /** имя приложения (артефакт сборки) */
  appName: string
  /** версия сборки */
  version: string
  /** время сборки, ISO с часовым поясом */
  buildDate: string
  /** ветка git */
  branch: string
  /** короткий id коммита */
  commitId: string
  /** время коммита, ISO с часовым поясом */
  commitDate: string
}

export async function fetchBuildInfo(): Promise<BuildInfo> {
  return (await http.get<BuildInfo>('/buildInfo')).data
}
