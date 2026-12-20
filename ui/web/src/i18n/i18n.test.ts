import test from 'node:test';
import assert from 'node:assert/strict';
import { ru } from './ru.ts';
import { uz } from './uz.ts';
import { getLocale, setLocale, t } from './index.ts';

test('ru and uz dictionaries have identical key sets and non-empty values', () => {
  const ruKeys = Object.keys(ru).sort();
  const uzKeys = Object.keys(uz).sort();
  assert.deepEqual(uzKeys, ruKeys);
  for (const key of ruKeys) {
    assert.ok(ru[key as keyof typeof ru].trim().length > 0, `Empty ru value for ${key}`);
    assert.ok(uz[key as keyof typeof uz].trim().length > 0, `Empty uz value for ${key}`);
  }
});

test('t resolves translations for ru and uz and switches locale', () => {
  setLocale('ru');
  assert.equal(getLocale(), 'ru');
  assert.equal(t('common.back'), 'Назад');
  setLocale('uz');
  assert.equal(getLocale(), 'uz');
  assert.equal(t('common.back'), 'Orqaga');
  setLocale('ru');
});
