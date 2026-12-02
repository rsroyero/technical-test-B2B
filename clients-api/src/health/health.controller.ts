import { Controller, Get } from '@nestjs/common';

export interface HealthResponse {
  readonly status: 'UP' | 'DOWN';
}

@Controller('health')
export class HealthController {
  @Get()
  check(): HealthResponse {
    return { status: 'UP' };
  }
}
