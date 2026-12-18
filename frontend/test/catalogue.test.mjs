import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'

const images = JSON.parse(readFileSync('src/posters.json', 'utf8'))
const seed = readFileSync('../backend/src/main/resources/db/migration/V9__booktix_catalogue.sql', 'utf8')

test('each catalogue addition has its own published poster', () => {
  const titles = [...seed.matchAll(/^ +\('([^']+)',/gm)].map(match => match[1].toLowerCase())
  assert.equal(titles.length, 11)
  assert.equal(new Set(titles.map(title => images[title])).size, titles.length)
  for (const title of titles) {
    assert.match(images[title], /^\/posters\/[a-z]+\.(jpg|webp)$/)
    assert.deepEqual(readFileSync('dist' + images[title]), readFileSync('public' + images[title]))
  }
  assert.deepEqual(readFileSync('dist/booktix.webp'), readFileSync('public/booktix.webp'))
})
