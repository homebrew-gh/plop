import assert from 'node:assert/strict'
import test from 'node:test'
import { mergeOutboundAllow, usableAddresses } from '../startos/addresses.ts'

test('usableAddresses deduplicates, strips trailing slashes, and drops non-http(s) or invalid URLs', () => {
  const input = [
    'https://plop.example.com/',
    'https://plop.example.com',
    'http://plop.local/',
    'http://[fe80::1%2]:3000',
    'tor://abcdef.onion',
    'not-a-url',
    'http://192.168.1.10:3000/',
  ]
  assert.deepEqual(usableAddresses(input), [
    'https://plop.example.com',
    'http://plop.local',
    'http://192.168.1.10:3000',
  ])
})

test('mergeOutboundAllow combines comma-separated hosts with transcription URL hostname', () => {
  assert.equal(
    mergeOutboundAllow(' 192.168.1.42 , 100.64.0.0/10, 192.168.1.42 ', 'http://whisper.local:8000/v1/audio/transcriptions'),
    '192.168.1.42,100.64.0.0/10,whisper.local',
  )
})

test('mergeOutboundAllow strips IPv6 brackets and ignores empty or non-http transcribe URLs', () => {
  assert.equal(
    mergeOutboundAllow('192.168.1.42', 'http://[fd00::1]:8000/v1/audio/transcriptions'),
    '192.168.1.42,fd00::1',
  )
  assert.equal(mergeOutboundAllow('192.168.1.42', ''), '192.168.1.42')
  assert.equal(mergeOutboundAllow('', 'ftp://example.com/model'), '')
  assert.equal(mergeOutboundAllow('192.168.1.42', 'http://192.168.1.42:8000/transcribe'), '192.168.1.42')
})
