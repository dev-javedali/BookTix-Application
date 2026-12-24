import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'

const { rewrites } = JSON.parse(readFileSync(new URL('../vercel.json', import.meta.url), 'utf8'))

test('all supported account routes serve the React entry point', () => {
  for (const source of ['/login', '/register', '/account', '/bookings', '/staff/access']) {
    const matches = rewrites.filter(rule => rule.source === source)
    assert.deepEqual(matches, [{ source, destination: '/index.html' }], source)
  }
})

test('API requests retain their Railway proxy and priority', () => {
  assert.deepEqual(rewrites[0], {
    source: '/api/:path*',
    destination: 'https://booktix-backend-production.up.railway.app/api/:path*'
  })
})

test('SPA rewrites are limited to supported pages, not assets or arbitrary URLs', () => {
  assert.deepEqual(rewrites.slice(1).map(rule => rule.source).sort(),
    ['/account', '/bookings', '/login', '/register', '/staff/access'])
})
