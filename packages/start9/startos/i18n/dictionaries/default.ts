export const DEFAULT_LANG = 'en_US'

const dict = {
  'Starting Plop': 0,
  'Web UI': 1,
  'The Plop web UI is ready': 2,
  'The Plop web UI is not ready': 3,
  'Plop web interface': 4,
} as const

export type I18nKey = keyof typeof dict
export type LangDict = Record<(typeof dict)[I18nKey], string>
export default dict
