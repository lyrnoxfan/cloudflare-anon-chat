import {test} from 'node:test';
import assert from 'node:assert/strict';
import {SEARCH_MAX_QUERY, SEARCH_RESULTS, escapeLike, searchPattern, snippet} from '../src/search.ts';

test('LIKE wildcards and escapes are neutralised before the pattern is bound', () => {
  assert.equal(escapeLike('100%'), '100\\%');
  assert.equal(escapeLike('a_b'), 'a\\_b');
  assert.equal(escapeLike('c\\d'), 'c\\\\d');
  assert.equal(escapeLike('普通文字'), '普通文字');
  assert.equal(searchPattern('%'), '%\\%%');
  assert.equal(searchPattern(''), '%%');
});

test('snippet centres the match and marks truncation on both sides', () => {
  const text = '前'.repeat(80) + '关键字' + '后'.repeat(80);
  const value = snippet(text, '关键字', 10);
  assert.ok(value.includes('关键字'));
  assert.ok(value.startsWith('…') && value.endsWith('…'));
  assert.ok(value.length <= 2 + 10 + 3 + 10);
});

test('snippet keeps the head when nothing matches and never splits surrogate pairs', () => {
  assert.equal(snippet('短消息', '缺失'), '短消息');
  const long = '😀'.repeat(60);
  const value = snippet(long, '缺失', 8);
  assert.equal(value, '😀'.repeat(8) + '…');
  assert.equal([...value].every((ch) => ch === '😀' || ch === '…'), true);
  const emoji = snippet('😀😀命中😀😀', '命中', 1);
  assert.equal(emoji.includes('\uFFFD'), false);
});

test('snippet is case-insensitive for ASCII and keeps the original casing', () => {
  const value = snippet('Hello World from Qingliao', 'world', 6);
  assert.equal(value, 'Hello World from …');
  assert.equal(value.toLowerCase().includes('world'), true);
});

test('search limits stay within the documented bounds', () => {
  assert.equal(SEARCH_MAX_QUERY, 80);
  assert.ok(SEARCH_RESULTS > 0 && SEARCH_RESULTS <= 100);
});
