import { z } from 'zod';

export const LOG_LEVELS = ['debug', 'info', 'warn', 'error'] as const;
export type LogLevel = (typeof LOG_LEVELS)[number];

export interface AppConfig {
  readonly port: number;
  readonly faultInjection: boolean;
  readonly faultSlowDelayMs: number;
  readonly logLevel: LogLevel;
}

export const APP_CONFIG = Symbol('APP_CONFIG');

const emptyAsUnset = (value: unknown): unknown =>
  value === '' ? undefined : value;

const envSchema = z.object({
  PORT: z.preprocess(
    emptyAsUnset,
    z.coerce.number().int().min(1).max(65535).default(8082),
  ),
  FAULT_INJECTION_ENABLED: z.preprocess(
    emptyAsUnset,
    z.enum(['true', 'false']).default('false'),
  ),
  FAULT_SLOW_DELAY_MS: z.preprocess(
    emptyAsUnset,
    z.coerce.number().int().min(0).default(5000),
  ),
  LOG_LEVEL: z.preprocess(emptyAsUnset, z.enum(LOG_LEVELS).default('info')),
});

export function loadConfig(
  env: Readonly<Record<string, string | undefined>>,
): AppConfig {
  const result = envSchema.safeParse(env);
  if (!result.success) {
    const problems = result.error.issues.map(
      (issue) => `${issue.path.map(String).join('.')}: ${issue.message}`,
    );
    throw new Error(`Invalid configuration: ${problems.join('; ')}`);
  }
  const values = result.data;
  return {
    port: values.PORT,
    faultInjection: values.FAULT_INJECTION_ENABLED === 'true',
    faultSlowDelayMs: values.FAULT_SLOW_DELAY_MS,
    logLevel: values.LOG_LEVEL,
  };
}
