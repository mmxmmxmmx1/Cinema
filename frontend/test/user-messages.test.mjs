import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import test from 'node:test';
import vm from 'node:vm';

const sharedSource = await readFile(new URL('../src/modules/spa-shared.js', import.meta.url), 'utf8');
const pageSource = await readFile(new URL('../src/modules/app-pages.js', import.meta.url), 'utf8');

function loadPages(fetch) {
  const window = {};
  const context = vm.createContext({ window, Vue: { reactive: (value) => value }, fetch });
  vm.runInContext(sharedSource, context);
  vm.runInContext(pageSource, context);
  return window;
}

test('homepage shows a Chinese error for API outages and network failures', async () => {
  for (const fetch of [
    async () => new Response('', { status: 503 }),
    async () => { throw new TypeError('Failed to fetch'); }
  ]) {
    const { CinemaAppPages: { HomePage } } = loadPages(fetch);
    const state = HomePage.data();
    await HomePage.mounted.call(state);
    assert.equal(state.error, '暫時無法載入電影列表，請稍後再試。');
    assert.equal(state.loading, false);
  }
});

test('API errors preserve known business messages and hide raw diagnostics', async () => {
  const { CinemaSpaShared: { readApiErrorMessage } } = loadPages();
  const fallback = '操作失敗，請稍後再試。';
  assert.equal(await readApiErrorMessage(new Response('unexpected proxy response'), fallback), fallback);
  assert.equal(await readApiErrorMessage(Response.json({
    code: 'TICKET_RULE_VIOLATION', message: '付款結果尚待確認，請勿再次付款。'
  }), fallback), '付款結果尚待確認，請勿再次付款。');
  assert.equal(await readApiErrorMessage(Response.json({
    code: 'CSRF_INVALID', message: 'Forbidden'
  }), fallback), '表單驗證無效或已過期，請重新整理後再試。');
  assert.equal(await readApiErrorMessage(Response.json({
    code: 'ILLEGAL_ARGUMENT', message: 'Unexpected argument'
  }), fallback), fallback);
});
