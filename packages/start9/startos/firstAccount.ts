export const slugOf = (title: string): string =>
  title
    .trim()
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '')
    .slice(0, 48) || 'home'

export const FIRST_ACCOUNT_TASK_REASON = 'Create your account before starting Plop.'

/** Only fresh installs prompt for the first account; updates and restores already have data. */
export const shouldPromptFirstAccount = (kind: string | null | undefined): boolean => kind === 'install'

/** Two-value ActionResult showing Username (visible) and Password (masked), both copyable. */
export const firstAccountResult = (username: string, password: string) => ({
  version: '1' as const,
  title: 'Account created',
  message:
    'Save both in your password manager now, in an entry named Plop. The password is shown only once. Then start Plop, open the Web UI and sign in.',
  result: {
    type: 'group' as const,
    value: [
      {
        name: 'Username',
        description: null,
        type: 'single' as const,
        value: username,
        masked: false,
        copyable: true,
        qr: false,
      },
      {
        name: 'Password',
        description: null,
        type: 'single' as const,
        value: password,
        masked: true,
        copyable: true,
        qr: false,
      },
    ],
  },
})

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
