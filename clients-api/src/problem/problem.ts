import { STATUS_CODES } from 'node:http';
import type { Request, Response } from 'express';
import type { ParameterViolation } from '../validation/invalid-parameter.error';

export const ErrorCode = {
  InvalidParameter: 'INVALID_PARAMETER',
  ClientNotFound: 'CLIENT_NOT_FOUND',
  RateLimited: 'RATE_LIMITED',
  InternalError: 'INTERNAL_ERROR',
  ServiceUnavailable: 'SERVICE_UNAVAILABLE',
  NotFound: 'NOT_FOUND',
} as const;
export type ErrorCode = (typeof ErrorCode)[keyof typeof ErrorCode];

export interface Problem {
  readonly type: 'about:blank';
  readonly title: string;
  readonly status: number;
  readonly code: ErrorCode;
  readonly detail: string;
  readonly instance: string;
  readonly errors?: readonly ParameterViolation[];
}

export const PROBLEM_CONTENT_TYPE = 'application/problem+json';

export interface ProblemInput {
  readonly status: number;
  readonly code: ErrorCode;
  readonly detail: string;
  readonly errors?: readonly ParameterViolation[];
  readonly retryAfterSeconds?: number;
}

export function sendProblem(
  req: Request,
  res: Response,
  input: ProblemInput,
): void {
  if (res.headersSent) {
    return;
  }
  const problem: Problem = {
    type: 'about:blank',
    title: STATUS_CODES[input.status] ?? 'Error',
    status: input.status,
    code: input.code,
    detail: input.detail,
    instance: req.originalUrl,
    ...(input.errors !== undefined && { errors: input.errors }),
  };
  if (input.retryAfterSeconds !== undefined) {
    res.setHeader('Retry-After', String(input.retryAfterSeconds));
  }
  res.status(input.status).type(PROBLEM_CONTENT_TYPE).json(problem);
}
