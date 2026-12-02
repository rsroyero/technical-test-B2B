import {
  HttpStatus,
  Inject,
  Injectable,
  type NestMiddleware,
} from '@nestjs/common';
import type { NextFunction, Request, Response } from 'express';
import { APP_CONFIG, type AppConfig } from '../config/config';
import { ErrorCode, sendProblem, type ProblemInput } from '../problem/problem';

export const FaultId = {
  Fail500: 'CLI-FAIL-500',
  Fail503: 'CLI-FAIL-503',
  Fail429: 'CLI-FAIL-429',
  Slow: 'CLI-SLOW',
} as const;

const DETAIL = 'Simulated failure';
const RETRY_AFTER_SECONDS = 1;
const PATH_PREFIX = '/clients/';

const IMMEDIATE_FAILURES: ReadonlyMap<string, ProblemInput> = new Map([
  [
    FaultId.Fail500,
    {
      status: HttpStatus.INTERNAL_SERVER_ERROR,
      code: ErrorCode.InternalError,
      detail: DETAIL,
    },
  ],
  [
    FaultId.Fail503,
    {
      status: HttpStatus.SERVICE_UNAVAILABLE,
      code: ErrorCode.ServiceUnavailable,
      detail: DETAIL,
      retryAfterSeconds: RETRY_AFTER_SECONDS,
    },
  ],
  [
    FaultId.Fail429,
    {
      status: HttpStatus.TOO_MANY_REQUESTS,
      code: ErrorCode.RateLimited,
      detail: DETAIL,
      retryAfterSeconds: RETRY_AFTER_SECONDS,
    },
  ],
]);

@Injectable()
export class FaultsMiddleware implements NestMiddleware {
  constructor(@Inject(APP_CONFIG) private readonly config: AppConfig) {}

  use(req: Request, res: Response, next: NextFunction): void {
    const clientId = clientIdFromUrl(req.originalUrl);

    const failure = IMMEDIATE_FAILURES.get(clientId);
    if (failure !== undefined) {
      sendProblem(req, res, failure);
    } else if (clientId === FaultId.Slow) {
      this.continueAfterDelay(res, next);
    } else {
      next();
    }
  }

  private continueAfterDelay(res: Response, next: NextFunction): void {
    const timer = setTimeout(next, this.config.faultSlowDelayMs);
    res.on('close', () => {
      clearTimeout(timer);
    });
  }
}

function clientIdFromUrl(originalUrl: string): string {
  const path = originalUrl.split('?', 1)[0] ?? '';
  if (!path.startsWith(PATH_PREFIX)) {
    return '';
  }
  try {
    return decodeURIComponent(path.slice(PATH_PREFIX.length));
  } catch {
    return '';
  }
}
