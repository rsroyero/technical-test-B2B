import type { NestExpressApplication } from '@nestjs/platform-express';

export function configureApp(
  app: NestExpressApplication,
): NestExpressApplication {
  app.disable('x-powered-by');
  return app;
}
