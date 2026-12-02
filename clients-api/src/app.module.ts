import {
  Inject,
  Module,
  RequestMethod,
  type DynamicModule,
  type MiddlewareConsumer,
  type NestModule,
} from '@nestjs/common';
import { APP_FILTER } from '@nestjs/core';
import { ClientsModule } from './clients/clients.module';
import { APP_CONFIG, type AppConfig } from './config/config';
import { FaultsMiddleware } from './faults/faults.middleware';
import { HealthModule } from './health/health.module';
import { AccessLogMiddleware } from './observability/access-log.middleware';
import { ProblemDetailsFilter } from './problem/problem-details.filter';

@Module({})
export class AppModule implements NestModule {
  constructor(@Inject(APP_CONFIG) private readonly config: AppConfig) {}

  static forRoot(config: AppConfig): DynamicModule {
    return {
      module: AppModule,
      imports: [ClientsModule, HealthModule],
      providers: [
        { provide: APP_CONFIG, useValue: config },
        { provide: APP_FILTER, useClass: ProblemDetailsFilter },
      ],
    };
  }

  configure(consumer: MiddlewareConsumer): void {
    consumer
      .apply(AccessLogMiddleware)
      .forRoutes({ path: '{*path}', method: RequestMethod.ALL });
    if (this.config.faultInjection) {
      consumer
        .apply(FaultsMiddleware)
        .forRoutes({ path: 'clients/:clientId', method: RequestMethod.GET });
    }
  }
}
