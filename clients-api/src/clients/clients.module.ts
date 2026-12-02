import { Module } from '@nestjs/common';
import { ClientsController } from './clients.controller';
import { ClientsRepository } from './clients.repository';
import { ClientsService } from './clients.service';
import { InMemoryClientsRepository } from './in-memory/in-memory-clients.repository';
import { SEED_CLIENTS } from './in-memory/seed';

@Module({
  controllers: [ClientsController],
  providers: [
    ClientsService,
    {
      provide: ClientsRepository,
      useFactory: () => new InMemoryClientsRepository(SEED_CLIENTS),
    },
  ],
})
export class ClientsModule {}
