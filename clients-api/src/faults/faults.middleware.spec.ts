import { EventEmitter } from 'node:events';
import type { Request, Response } from 'express';
import type { AppConfig } from '../config/config';
import { FaultId, FaultsMiddleware } from './faults.middleware';

describe('FaultsMiddleware slow client', () => {
  const config: AppConfig = {
    port: 0,
    faultInjection: true,
    faultSlowDelayMs: 1000,
    logLevel: 'error',
  };
  const request = { originalUrl: `/clients/${FaultId.Slow}` } as Request;

  beforeEach(() => {
    jest.useFakeTimers();
  });

  afterEach(() => {
    jest.useRealTimers();
  });

  it('answers normally after the configured delay', () => {
    const next = jest.fn();
    new FaultsMiddleware(config).use(
      request,
      new EventEmitter() as Response,
      next,
    );

    jest.advanceTimersByTime(999);
    expect(next).not.toHaveBeenCalled();
    jest.advanceTimersByTime(1);
    expect(next).toHaveBeenCalledTimes(1);
  });

  it('stops waiting when the client closes the connection', () => {
    const next = jest.fn();
    const response = new EventEmitter();
    new FaultsMiddleware(config).use(request, response as Response, next);

    response.emit('close');
    jest.advanceTimersByTime(1000);

    expect(next).not.toHaveBeenCalled();
  });
});
