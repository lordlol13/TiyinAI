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

test('dynamic parser, error, chat, and status keys localize cleanly in ru and uz', () => {
  setLocale('ru');
  assert.match(
    t('wallet.notif.testDryRunOutflow', { amount: '24 737 сум', title: 'HUMOCARD' }),
    /списание/i,
  );
  assert.equal(t('wallet.notif.hiddenBalance'), '[СКРЫТО]');
  assert.equal(t('err.appLocked'), 'Приложение заблокировано. Введите PIN-код.');
  assert.equal(t('tx.status.paid'), 'Оплачено');
  assert.equal(t('settings.voice.decision.OWNER'), 'Владелец');

  setLocale('uz');
  assert.match(
    t('wallet.notif.testDryRunOutflow', { amount: '24 737 so‘m', title: 'HUMOCARD' }),
    /chiqim/i,
  );
  assert.equal(t('wallet.notif.hiddenBalance'), '[YASHIRILGAN]');
  assert.equal(t('err.appLocked'), 'Ilova qulflangan. PIN-kodni kiriting.');
  assert.equal(t('tx.status.paid'), 'To‘landi');
  assert.equal(t('settings.voice.decision.OWNER'), 'Egasi');
  assert.ok(!t('wallet.notif.testDryRunOutflow', { amount: '24 737 so‘m', title: 'HUMOCARD' }).includes('списание'));
  assert.ok(!t('chat.clarify.missingParameter').includes('Уточните'));
  assert.ok(!t('chat.disambiguation.prompt', { alias: 'Ali' }).includes('Найдено'));
  assert.ok(!t('wallet.qr.scanCameraBtn').includes('Сканировать'));
  assert.ok(!t('wallet.topup.quickTitle').includes('Быстрое'));
  assert.ok(!t('welcome.voicePrompt.1').includes('Тийин'));
  assert.ok(!t('chat.pendingPayment.intro', { amount: '1 000 so‘m', recipient: 'Ali' }).includes('Подтвердите'));
  assert.ok(!t('err.qaBankHandoffDisabled').includes('Реальный'));
  assert.ok(!t('err.qaTransferLimitExceeded').includes('максимальная'));
  setLocale('ru');
});
