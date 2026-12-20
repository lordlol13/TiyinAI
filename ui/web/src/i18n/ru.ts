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
} as const;

export type TranslationKey = keyof typeof ru;
export type TranslationDict = Record<TranslationKey, string>;
