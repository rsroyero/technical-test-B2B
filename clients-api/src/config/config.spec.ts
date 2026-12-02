import { loadConfig } from './config';

describe('loadConfig', () => {
  it('uses defaults when nothing is set', () => {
    expect(loadConfig({})).toEqual({
      port: 8082,
      faultInjection: false,
      faultSlowDelayMs: 5000,
      logLevel: 'info',
    });
  });

  it('treats empty variables as unset', () => {
    expect(loadConfig({ PORT: '', LOG_LEVEL: '' })).toMatchObject({
      port: 8082,
      logLevel: 'info',
    });
  });

  it('applies the values that are set', () => {
    expect(
      loadConfig({
        PORT: '9000',
        FAULT_INJECTION_ENABLED: 'true',
        FAULT_SLOW_DELAY_MS: '250',
        LOG_LEVEL: 'debug',
      }),
    ).toEqual({
      port: 9000,
      faultInjection: true,
      faultSlowDelayMs: 250,
      logLevel: 'debug',
    });
  });

  it('reports every invalid value in one error', () => {
    const load = () =>
      loadConfig({
        PORT: 'http',
        FAULT_INJECTION_ENABLED: 'maybe',
        FAULT_SLOW_DELAY_MS: '-1',
        LOG_LEVEL: 'verbose',
      });

    expect(load).toThrow(/PORT/);
    expect(load).toThrow(/FAULT_INJECTION_ENABLED/);
    expect(load).toThrow(/FAULT_SLOW_DELAY_MS/);
    expect(load).toThrow(/LOG_LEVEL/);
  });
});
