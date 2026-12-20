export const ru = {
  // Language & Settings
  'settings.language.title': 'Язык интерфейса',
  'settings.language.ru': 'Русский',
  'settings.language.uz': 'O‘zbek (Lotin)',
  'settings.pin.set': 'Установить PIN',

  // Common
  'common.back': 'Назад',
  'common.cancel': 'Отмена',
  'common.save': 'Сохранить',
  'common.delete': 'Удалить',
  'common.close': 'Закрыть',
  'common.retry': 'Повторить',
  'common.sum': 'сум',
  'common.done': 'Готово',
  'common.error.generic': 'Произошла ошибка',

  // App
  'app.error.interface': 'Ошибка интерфейса',
  'app.error.renderFailed': 'Не удалось отобразить экран',
  'app.error.openWallet': 'Открыть кошелёк',
  'app.loading.scene3d': 'Загрузка 3D-сцены…',

  // DeviceShell
  'shell.ariaLabel': 'Tiyin Кошелёк',

  // DockedCardScene3D
  'scene3d.dockedAriaLabel': 'Интерактивная 3D банковская карта и монета 1 тийин',

  // NativeNumericKeyboard
  'kbd.field.number': 'Номер карты',
  'kbd.field.expiry': 'Срок действия',
  'kbd.hide': 'Скрыть клавиатуру',
  'kbd.digit': 'Цифра {digit}',
  'kbd.delete': 'Удалить',

  // HoldToConfirmButton
  'hold.completed': 'Выполнено',
  'hold.hint': 'Удерживайте...',

  // SpendingWaveSection
  'wave.opsCount': '{count} операц.',
  'wave.noSpend': 'Нет трат',
  'wave.ariaLabel': 'Траты за период',
  'wave.cardSpend': 'Траты по карте',
} as const;

export type TranslationKey = keyof typeof ru;
export type TranslationDict = Record<TranslationKey, string>;
