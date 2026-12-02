import type { INestApplication } from '@nestjs/common';
import type { NestExpressApplication } from '@nestjs/platform-express';
import { Test } from '@nestjs/testing';
import { afterAll, beforeAll, describe, expect, it } from '@jest/globals';
import request from 'supertest';
import type { App } from 'supertest/types';
import { AppModule } from '../src/app.module';
import { configureApp } from '../src/app.setup';
import type { Client } from '../src/clients/client';
import { ClientsRepository } from '../src/clients/clients.repository';
import type { AppConfig } from '../src/config/config';

const baseConfig: AppConfig = {
  port: 0,
  faultInjection: false,
  faultSlowDelayMs: 0,
  logLevel: 'error',
};

async function createApp(
  config: Partial<AppConfig> = {},
  repository?: ClientsRepository,
): Promise<INestApplication<App>> {
  let builder = Test.createTestingModule({
    imports: [AppModule.forRoot({ ...baseConfig, ...config })],
  });
  if (repository !== undefined) {
    builder = builder.overrideProvider(ClientsRepository).useValue(repository);
  }
  const moduleRef = await builder.compile();
  const app = moduleRef.createNestApplication<NestExpressApplication>({
    logger: false,
  });
  configureApp(app);
  await app.init();
  return app;
}

const PROBLEM_JSON = /^application\/problem\+json/;

describe('GET /clients/:clientId', () => {
  let app: INestApplication<App>;

  beforeAll(async () => {
    app = await createApp();
  });

  afterAll(async () => {
    await app.close();
  });

  it('200: returns exactly the contract fields', async () => {
    const response = await request(app.getHttpServer()).get(
      '/clients/CLI-99821',
    );

    expect(response.status).toBe(200);
    expect(response.headers['content-type']).toMatch(/^application\/json/);
    expect(response.body).toStrictEqual({
      clientId: 'CLI-99821',
      name: 'Distribuidora Central',
      status: 'ACTIVE',
      segment: 'WHOLESALE',
      taxRegime: 'GENERAL',
      market: 'MX',
    });
  });

  it('200: a blocked client is data, not an error', async () => {
    const response = await request(app.getHttpServer()).get(
      '/clients/CLI-20417',
    );

    expect(response.status).toBe(200);
    expect(response.body).toMatchObject({ status: 'BLOCKED', market: 'CO' });
  });

  it('404: unknown client, in the platform error format', async () => {
    const response = await request(app.getHttpServer()).get(
      '/clients/CLI-00000',
    );

    expect(response.status).toBe(404);
    expect(response.headers['content-type']).toMatch(PROBLEM_JSON);
    expect(response.body).toStrictEqual({
      type: 'about:blank',
      title: 'Not Found',
      status: 404,
      code: 'CLIENT_NOT_FOUND',
      detail: 'Client CLI-00000 does not exist',
      instance: '/clients/CLI-00000',
    });
  });

  it.each([
    ['spaces', '/clients/CLI%20X'],
    ['more than 64 characters', `/clients/${'C'.repeat(65)}`],
    ['a leading underscore', '/clients/_CLI'],
  ])(
    '400: identifier with %s, listing the invalid parameter',
    async (_case, path) => {
      const response = await request(app.getHttpServer()).get(path);

      expect(response.status).toBe(400);
      expect(response.headers['content-type']).toMatch(PROBLEM_JSON);
      expect(response.body).toMatchObject({
        type: 'about:blank',
        title: 'Bad Request',
        status: 400,
        code: 'INVALID_PARAMETER',
        instance: path,
        errors: [
          { parameter: 'clientId', message: expect.any(String) as unknown },
        ],
      });
    },
  );

  it('404: a path outside the API uses the same error format', async () => {
    const response = await request(app.getHttpServer()).get(
      '/customers/CLI-99821',
    );

    expect(response.status).toBe(404);
    expect(response.headers['content-type']).toMatch(PROBLEM_JSON);
    expect(response.body).toMatchObject({ status: 404, code: 'NOT_FOUND' });
  });

  it('does not reveal the framework in the response headers', async () => {
    const response = await request(app.getHttpServer()).get(
      '/clients/CLI-99821',
    );

    expect(response.headers['x-powered-by']).toBeUndefined();
  });
});

describe('unexpected failures', () => {
  it('500: generic answer, the technical detail never reaches the consumer', async () => {
    const failing = new (class extends ClientsRepository {
      override findById(): Promise<Client | undefined> {
        return Promise.reject(
          new Error('mongodb://admin:s3cret@db-01.internal refused'),
        );
      }
    })();
    const app = await createApp({}, failing);

    const response = await request(app.getHttpServer()).get(
      '/clients/CLI-99821',
    );
    await app.close();

    expect(response.status).toBe(500);
    expect(response.headers['content-type']).toMatch(PROBLEM_JSON);
    expect(response.body).toStrictEqual({
      type: 'about:blank',
      title: 'Internal Server Error',
      status: 500,
      code: 'INTERNAL_ERROR',
      detail: 'Unexpected error',
      instance: '/clients/CLI-99821',
    });
    expect(response.text).not.toMatch(/s3cret|internal|mongodb/);
  });
});

describe('GET /health', () => {
  it('200: UP', async () => {
    const app = await createApp();

    const response = await request(app.getHttpServer()).get('/health');
    await app.close();

    expect(response.status).toBe(200);
    expect(response.body).toStrictEqual({ status: 'UP' });
  });
});

describe('fault injection', () => {
  it('is off by default: special identifiers are just unknown clients', async () => {
    const app = await createApp();

    const response = await request(app.getHttpServer()).get(
      '/clients/CLI-FAIL-503',
    );
    await app.close();

    expect(response.status).toBe(404);
    expect(response.body).toMatchObject({ code: 'CLIENT_NOT_FOUND' });
  });

  describe('when enabled', () => {
    let app: INestApplication<App>;

    beforeAll(async () => {
      app = await createApp({ faultInjection: true, faultSlowDelayMs: 10 });
    });

    afterAll(async () => {
      await app.close();
    });

    it.each([
      ['CLI-FAIL-500', 500, 'INTERNAL_ERROR', false],
      ['CLI-FAIL-503', 503, 'SERVICE_UNAVAILABLE', true],
      ['CLI-FAIL-429', 429, 'RATE_LIMITED', true],
    ])('%s answers %i %s', async (clientId, status, code, hasRetryAfter) => {
      const response = await request(app.getHttpServer()).get(
        `/clients/${clientId}`,
      );

      expect(response.status).toBe(status);
      expect(response.headers['content-type']).toMatch(PROBLEM_JSON);
      expect(response.body).toMatchObject({
        status,
        code,
        instance: `/clients/${clientId}`,
      });
      expect(response.headers['retry-after']).toBe(
        hasRetryAfter ? '1' : undefined,
      );
    });

    it('CLI-SLOW reaches the real lookup after the delay', async () => {
      const response = await request(app.getHttpServer()).get(
        '/clients/CLI-SLOW',
      );

      expect(response.status).toBe(404);
      expect(response.body).toMatchObject({ code: 'CLIENT_NOT_FOUND' });
    });

    it('regular clients are not affected', async () => {
      const response = await request(app.getHttpServer()).get(
        '/clients/CLI-99821',
      );

      expect(response.status).toBe(200);
    });
  });
});
