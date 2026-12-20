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

  // SpendingCategoriesChart
  'spend.cat.groceries': 'Продукты',
  'spend.cat.dining': 'Кафе и еда',
  'spend.cat.diningHint': 'Evos, рестораны',
  'spend.cat.transport': 'Транспорт',
  'spend.cat.transportHint': 'Яндекс Go, такси',
  'spend.cat.telecom': 'Связь и дом',
  'spend.cat.telecomHint': 'Uztelecom, ЖКХ',
  'spend.cat.transfers': 'Переводы',
  'spend.cat.transfersHint': 'Контакты и оплаты',
  'spend.unit.mln': 'млн',
  'spend.unit.ths': 'тыс',
  'spend.ariaLabel': 'Распределение трат по категориям',
  'spend.title': 'Распределение трат',
  'spend.days30': 'За 30 дней',
  'spend.days90': 'За 90 дней',
  'spend.days30Lower': 'за 30 дней',
  'spend.days90Lower': 'за 90 дней',
  'spend.catCount': '{count} катег.',
  'spend.noSpendLower': 'нет трат',
  'spend.periodAriaLabel': 'Период анализа трат',
  'spend.period.month': 'Месяц',
  'spend.period.quarter': 'Квартал',
  'spend.empty.title': 'Трат за период нет',
  'spend.empty.subtitle': 'Совершите перевод или оплату, чтобы увидеть структуру расходов',
  'spend.centerTotal': 'UZS всего',
  'spend.allSpend': 'Все траты',
  'spend.askTiyin': 'Разбор Tiyin',
} as const;

export type TranslationKey = keyof typeof ru;
export type TranslationDict = Record<TranslationKey, string>;
