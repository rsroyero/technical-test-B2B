import { Injectable } from '@nestjs/common';
import { ClientNotFoundError, type Client } from './client';
import { ClientsRepository } from './clients.repository';

@Injectable()
export class ClientsService {
  constructor(private readonly repository: ClientsRepository) {}

  async getClient(clientId: string): Promise<Client> {
    const client = await this.repository.findById(clientId);
    if (client === undefined) {
      throw new ClientNotFoundError(clientId);
    }
    return client;
  }
}
