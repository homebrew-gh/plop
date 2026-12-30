import assert from 'node:assert/strict'
import test from 'node:test'
import {
  FIRST_ACCOUNT_TASK_REASON,
  firstAccountArgs,
  firstAccountResult,
  shouldPromptFirstAccount,
  slugOf,
} from '../startos/firstAccount.ts'

test('slugOf normalizes household titles and falls back to home', () => {
  assert.equal(slugOf('  The Lake House!! '), 'the-lake-house')
  assert.equal(slugOf('   ***   '), 'home')
  assert.equal(slugOf('a'.repeat(80)).length, 48)
})

test('firstAccountArgs builds plop bootstrap flags with optional npub', () => {
  assert.deepEqual(firstAccountArgs({ username: 'sam', household: 'My Home', npub: null }), [
    'bootstrap',
    '--username',
    'sam',
    '--household',
    'my-home',
    '--title',
    'My Home',
    '--password-stdin',
  ])

  assert.deepEqual(
    firstAccountArgs({
      username: 'sam',
      household: 'Home',
      npub: 'a'.repeat(64),
    }),
    [
      'bootstrap',
      '--username',
      'sam',
      '--household',
      'home',
      '--title',
      'Home',
      '--password-stdin',
      '--npub',
      'a'.repeat(64),
    ],
  )
})

test('shouldPromptFirstAccount triggers only on fresh install', () => {
  assert.equal(shouldPromptFirstAccount('install'), true)
  assert.equal(shouldPromptFirstAccount('update'), false)
  assert.equal(shouldPromptFirstAccount('restore'), false)
  assert.equal(shouldPromptFirstAccount(null), false)
  assert.equal(shouldPromptFirstAccount(undefined), false)
  assert.equal(FIRST_ACCOUNT_TASK_REASON, 'Create your account before starting Plop.')
})

test('firstAccountResult returns a two-value copyable group with shared wording', () => {
  const res = firstAccountResult('alex', 'pw-example-value')
  assert.equal(res.version, '1')
  assert.equal(res.title, 'Account created')
  assert.equal(
    res.message,
    'Save both in your password manager now, in an entry named Plop. The password is shown only once. Then start Plop, open the Web UI and sign in.',
  )
  assert.equal(res.result.type, 'group')
  assert.deepEqual(res.result.value, [
    {
      name: 'Username',
      description: null,
      type: 'single',
      value: 'alex',
      masked: false,
      copyable: true,
      qr: false,
    },
    {
      name: 'Password',
      description: null,
      type: 'single',
      value: 'pw-example-value',
      masked: true,
      copyable: true,
      qr: false,
    },
  ])
})
