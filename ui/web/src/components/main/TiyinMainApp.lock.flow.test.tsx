import { act, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { setLocale } from '../../i18n/index.ts';
import type { ArgonWalletState } from '../../api/argonClient';
import { TiyinMainApp } from './TiyinMainApp';

const MOCK_STATE: ArgonWalletState = {
  demo_mode: true,
  rail_mode: 'DEMO',
  privacy_context_shared: false,
  total_balance_tiyin: 25_000_000,
  cards: [
    {
      id: 'card_1',
      pan_masked: '8600 **** **** 4242',
      card_last4: '4242',
      network: 'Uzcard',
      issuer_name: 'Uzum Bank',
      balance_tiyin: 25_000_000,
      is_default: true,
    },
  ],
  contacts: [],
  transactions: [],
  recurring_bills: [],
};

const MOCK_ANALYTICS = {
  categories: [],
  total_income_tiyin: 0,
  total_spend_tiyin: 0,
  weekly_spend: [],
};

describe('TiyinMainApp deterministic native PIN lock sync', () => {
  let lockedFlag = true;
  let stateCalls = 0;

  beforeEach(() => {
    setLocale('ru');
    lockedFlag = true;
    stateCalls = 0;

    window.__TIYIN_NATIVE__ = {
      isLocked: () => lockedFlag,
      request: (reqId, _method, path) => {
        if (lockedFlag) {
          queueMicrotask(() => {
            window.__tiyinNativeResolve?.(
              reqId,
              423,
              JSON.stringify({
                error_code: 'APP_LOCKED',
                error: 'Приложение заблокировано. Введите PIN-код.',
              }),
            );
          });
          return;
        }
        if (path === '/api/state') {
          stateCalls += 1;
          queueMicrotask(() => {
            window.__tiyinNativeResolve?.(reqId, 200, JSON.stringify(MOCK_STATE));
          });
        } else if (path === '/api/analytics') {
          queueMicrotask(() => {
            window.__tiyinNativeResolve?.(reqId, 200, JSON.stringify(MOCK_ANALYTICS));
          });
        } else {
          queueMicrotask(() => {
            window.__tiyinNativeResolve?.(reqId, 200, JSON.stringify({ items: [] }));
          });
        }
      },
    };
  });

  afterEach(() => {
    delete window.__TIYIN_NATIVE__;
    window.__tiyinLockStateChanged = undefined;
    window.__tiyinVaultUpdated = undefined;
    vi.restoreAllMocks();
  });

  it('waits cleanly while locked on cold start and immediately loads wallet on unlock without error', async () => {
    render(
      <TiyinMainApp
        active
        platform="android"
        isNativeAndroid
        onStatusBarToneChange={() => {}}
        onOpenAddCard={() => {}}
        onReplayOnboarding={() => {}}
      />,
    );

    expect(screen.queryByText('Ошибка подключения')).toBeNull();
    expect(screen.queryByText('Приложение заблокировано. Введите PIN-код.')).toBeNull();
    expect(stateCalls).toBe(0);

    await act(async () => {
      lockedFlag = false;
      window.__tiyinLockStateChanged?.(false);
    });

    await waitFor(() => {
      expect(stateCalls).toBeGreaterThanOrEqual(1);
    });
    expect(screen.queryByText('Ошибка подключения')).toBeNull();
    expect(screen.queryByText('Повторить')).toBeNull();
  });

  it('suppresses APP_LOCKED 423 race error and recovers automatically on unlock event', async () => {
    lockedFlag = false;
    window.__TIYIN_NATIVE__ = {
      isLocked: () => lockedFlag,
      request: (reqId, _method, path) => {
        if (stateCalls === 0 && path === '/api/state') {
          stateCalls += 1;
          lockedFlag = true;
          queueMicrotask(() => {
            window.__tiyinNativeResolve?.(
              reqId,
              423,
              JSON.stringify({
                error_code: 'APP_LOCKED',
                error: 'Приложение заблокировано. Введите PIN-код.',
              }),
            );
          });
          return;
        }
        if (path === '/api/state') {
          stateCalls += 1;
          queueMicrotask(() => {
            window.__tiyinNativeResolve?.(reqId, 200, JSON.stringify(MOCK_STATE));
          });
        } else {
          queueMicrotask(() => {
            window.__tiyinNativeResolve?.(reqId, 200, JSON.stringify(MOCK_ANALYTICS));
          });
        }
      },
    };

    render(
      <TiyinMainApp
        active
        platform="android"
        isNativeAndroid
        onStatusBarToneChange={() => {}}
        onOpenAddCard={() => {}}
        onReplayOnboarding={() => {}}
      />,
    );

    await waitFor(() => {
      expect(stateCalls).toBe(1);
    });
    expect(screen.queryByText('Ошибка подключения')).toBeNull();

    await act(async () => {
      lockedFlag = false;
      window.__tiyinLockStateChanged?.(false);
    });

    await waitFor(() => {
      expect(stateCalls).toBe(2);
    });
    expect(screen.queryByText('Ошибка подключения')).toBeNull();
  });

  it('handles repeated lock and unlock cycles cleanly', async () => {
    lockedFlag = false;
    render(
      <TiyinMainApp
        active
        platform="android"
        isNativeAndroid
        onStatusBarToneChange={() => {}}
        onOpenAddCard={() => {}}
        onReplayOnboarding={() => {}}
      />,
    );

    await waitFor(() => {
      expect(stateCalls).toBe(1);
    });

    await act(async () => {
      lockedFlag = true;
      window.__tiyinLockStateChanged?.(true);
    });
    expect(screen.queryByText('Ошибка подключения')).toBeNull();

    await act(async () => {
      lockedFlag = false;
      window.__tiyinLockStateChanged?.(false);
    });
    await waitFor(() => {
      expect(stateCalls).toBe(2);
    });
    expect(screen.queryByText('Ошибка подключения')).toBeNull();
  });

  it('loads immediately in unlocked demo mode', async () => {
    lockedFlag = false;
    render(
      <TiyinMainApp
        active
        platform="android"
        isNativeAndroid
        onStatusBarToneChange={() => {}}
        onOpenAddCard={() => {}}
        onReplayOnboarding={() => {}}
      />,
    );

    await waitFor(() => {
      expect(stateCalls).toBeGreaterThanOrEqual(1);
    });
    expect(screen.queryByText('Ошибка подключения')).toBeNull();
  });

  it('unlock before a delayed 423 response triggers a fresh wallet load instead of staying locked', async () => {
    let firstStateReqId: string | null = null;
    lockedFlag = false;

    window.__TIYIN_NATIVE__ = {
      isLocked: () => lockedFlag,
      request: (reqId, _method, path) => {
        if (path === '/api/state') {
          stateCalls += 1;
          if (stateCalls === 1) {
            firstStateReqId = reqId;
            return;
          }
          queueMicrotask(() => {
            window.__tiyinNativeResolve?.(reqId, 200, JSON.stringify(MOCK_STATE));
          });
          return;
        }
        queueMicrotask(() => {
          window.__tiyinNativeResolve?.(reqId, 200, JSON.stringify(MOCK_ANALYTICS));
        });
      },
    };

    render(
      <TiyinMainApp
        active
        platform="android"
        isNativeAndroid
        onStatusBarToneChange={() => {}}
        onOpenAddCard={() => {}}
        onReplayOnboarding={() => {}}
      />,
    );

    await waitFor(() => {
      expect(stateCalls).toBe(1);
      expect(firstStateReqId).not.toBeNull();
    });

    // Native unlock event arrives while the earlier /api/state request is still in flight.
    await act(async () => {
      lockedFlag = false;
      window.__tiyinLockStateChanged?.(false);
    });

    // Earlier request finishes late with HTTP 423 APP_LOCKED.
    await act(async () => {
      window.__tiyinNativeResolve?.(
        firstStateReqId!,
        423,
        JSON.stringify({
          error_code: 'APP_LOCKED',
          error: 'Приложение заблокировано. Введите PIN-код.',
        }),
      );
    });

    await waitFor(() => {
      expect(stateCalls).toBe(2);
    });
    expect(screen.queryByText('Ошибка подключения')).toBeNull();
    expect(screen.queryByText('Приложение заблокировано. Введите PIN-код.')).toBeNull();
  });

  it('handles locking during an active wallet request and discards delayed 200 payload', async () => {
    let firstStateReqId: string | null = null;
    lockedFlag = false;

    window.__TIYIN_NATIVE__ = {
      isLocked: () => lockedFlag,
      request: (reqId, _method, path) => {
        if (path === '/api/state') {
          stateCalls += 1;
          if (stateCalls === 1) {
            firstStateReqId = reqId;
            return;
          }
          queueMicrotask(() => {
            window.__tiyinNativeResolve?.(reqId, 200, JSON.stringify(MOCK_STATE));
          });
          return;
        }
        queueMicrotask(() => {
          window.__tiyinNativeResolve?.(reqId, 200, JSON.stringify(MOCK_ANALYTICS));
        });
      },
    };

    render(
      <TiyinMainApp
        active
        platform="android"
        isNativeAndroid
        onStatusBarToneChange={() => {}}
        onOpenAddCard={() => {}}
        onReplayOnboarding={() => {}}
      />,
    );

    await waitFor(() => {
      expect(stateCalls).toBe(1);
      expect(firstStateReqId).not.toBeNull();
    });

    // Lock arrives before the active /api/state request returns.
    await act(async () => {
      lockedFlag = true;
      window.__tiyinLockStateChanged?.(true, 1);
    });

    // Stale 200 payload arrives while locked — must be discarded and wallet hidden.
    await act(async () => {
      window.__tiyinNativeResolve?.(firstStateReqId!, 200, JSON.stringify(MOCK_STATE));
    });

    expect(screen.queryByTestId('wallet-card-stack')).toBeNull();
    expect(screen.queryByText('Ошибка подключения')).toBeNull();
    expect(screen.getByText('Загрузка защищённого ядра…')).toBeTruthy();

    // Unlock cleanly loads fresh state.
    await act(async () => {
      lockedFlag = false;
      window.__tiyinLockStateChanged?.(false, 2);
    });

    await waitFor(() => {
      expect(stateCalls).toBe(2);
    });
    expect(screen.queryByText('Ошибка подключения')).toBeNull();
  });

  it('prevents duplicate concurrent state requests and discards stale vault updates across epochs', async () => {
    const pendingStateIds: string[] = [];
    let currentEpoch = 0;
    lockedFlag = false;

    window.__TIYIN_NATIVE__ = {
      isLocked: () => lockedFlag,
      getLockEpoch: () => currentEpoch,
      request: (reqId, _method, path) => {
        if (path === '/api/state') {
          stateCalls += 1;
          pendingStateIds.push(reqId);
          return;
        }
        queueMicrotask(() => {
          window.__tiyinNativeResolve?.(reqId, 200, JSON.stringify(MOCK_ANALYTICS));
        });
      },
    };

    render(
      <TiyinMainApp
        active
        platform="android"
        isNativeAndroid
        onStatusBarToneChange={() => {}}
        onOpenAddCard={() => {}}
        onReplayOnboarding={() => {}}
      />,
    );

    await waitFor(() => {
      expect(stateCalls).toBe(1);
    });

    // Simultaneous vault update fires alongside in-flight state load.
    await act(async () => {
      window.__tiyinVaultUpdated?.('{}');
    });
    expect(stateCalls).toBe(2);

    // Out-of-order lock epoch event is ignored; newer epoch invalidates both prior requests.
    await act(async () => {
      currentEpoch = 2;
      lockedFlag = true;
      window.__tiyinLockStateChanged?.(true, 2);
      window.__tiyinLockStateChanged?.(false, 1); // older epoch must be ignored
    });

    expect(screen.getByText('Загрузка защищённого ядра…')).toBeTruthy();

    // Resolve stale in-flight requests from epoch 0 — must not unlock or leak data.
    await act(async () => {
      for (const reqId of pendingStateIds) {
        window.__tiyinNativeResolve?.(reqId, 200, JSON.stringify(MOCK_STATE));
      }
    });
    expect(screen.getByText('Загрузка защищённого ядра…')).toBeTruthy();
  });

  it('handles multiple rapid lock/unlock cycles without infinite retries or stale 423 lockout', async () => {
    let currentEpoch = 0;
    let firstLocked423Req: string | null = null;
    lockedFlag = false;

    window.__TIYIN_NATIVE__ = {
      isLocked: () => lockedFlag,
      getLockEpoch: () => currentEpoch,
      request: (reqId, _method, path) => {
        if (path === '/api/state') {
          stateCalls += 1;
          if (stateCalls === 1) {
            firstLocked423Req = reqId;
            return;
          }
          queueMicrotask(() => {
            window.__tiyinNativeResolve?.(reqId, 200, JSON.stringify(MOCK_STATE));
          });
          return;
        }
        queueMicrotask(() => {
          window.__tiyinNativeResolve?.(reqId, 200, JSON.stringify(MOCK_ANALYTICS));
        });
      },
    };

    render(
      <TiyinMainApp
        active
        platform="android"
        isNativeAndroid
        onStatusBarToneChange={() => {}}
        onOpenAddCard={() => {}}
        onReplayOnboarding={() => {}}
      />,
    );

    await waitFor(() => {
      expect(stateCalls).toBe(1);
    });

    await act(async () => {
      lockedFlag = true;
      currentEpoch = 1;
      window.__tiyinLockStateChanged?.(true, 1);
      lockedFlag = false;
      currentEpoch = 2;
      window.__tiyinLockStateChanged?.(false, 2);
      lockedFlag = true;
      currentEpoch = 3;
      window.__tiyinLockStateChanged?.(true, 3);
      lockedFlag = false;
      currentEpoch = 4;
      window.__tiyinLockStateChanged?.(false, 4);
    });

    // Delayed 423 from epoch 0 arrives after final unlock (epoch 4).
    await act(async () => {
      window.__tiyinNativeResolve?.(
        firstLocked423Req!,
        423,
        JSON.stringify({ error_code: 'APP_LOCKED', error: 'Приложение заблокировано. Введите PIN-код.' }),
      );
    });

    await waitFor(() => {
      expect(stateCalls).toBe(2);
    });
    expect(screen.queryByText('Ошибка подключения')).toBeNull();
    expect(screen.queryByText('Загрузка защищённого ядра…')).toBeNull();
  });

  it('stops after a single retry if bridge keeps returning 423 while reporting unlocked (no infinite loop)', async () => {
    lockedFlag = false;
    window.__TIYIN_NATIVE__ = {
      isLocked: () => false,
      getLockEpoch: () => 1,
      request: (reqId, _method, path) => {
        if (path === '/api/state') stateCalls += 1;
        queueMicrotask(() => {
          window.__tiyinNativeResolve?.(
            reqId,
            423,
            JSON.stringify({ error_code: 'APP_LOCKED', error: 'Приложение заблокировано. Введите PIN-код.' }),
          );
        });
      },
    };

    render(
      <TiyinMainApp
        active
        platform="android"
        isNativeAndroid
        onStatusBarToneChange={() => {}}
        onOpenAddCard={() => {}}
        onReplayOnboarding={() => {}}
      />,
    );

    await waitFor(() => {
      expect(stateCalls).toBe(2);
    });
    await new Promise((r) => setTimeout(r, 30));
    expect(stateCalls).toBe(2);
  });
});
