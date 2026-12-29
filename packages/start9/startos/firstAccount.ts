export const slugOf = (title: string): string =>
  title
    .trim()
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '')
    .slice(0, 48) || 'home'

/** `plop bootstrap` args for creating the first admin account. Password is sent via stdin. */
export const firstAccountArgs = (a: {
  username: string
  household: string
  npub?: string | null
}): string[] => [
  'bootstrap',
  '--username',
  a.username,
  '--household',
  slugOf(a.household),
  '--title',
  a.household.trim() || 'Home',
  '--password-stdin',
  ...(a.npub ? ['--npub', a.npub] : []),
]
