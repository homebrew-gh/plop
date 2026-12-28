import assert from 'node:assert/strict'
import test from 'node:test'
import { firstAccountArgs, slugOf } from '../startos/firstAccount.ts'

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
