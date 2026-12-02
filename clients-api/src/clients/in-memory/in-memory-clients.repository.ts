import type { Client } from '../client';
import { ClientsRepository } from '../clients.repository';

export class InMemoryClientsRepository extends ClientsRepository {
  private readonly clients: ReadonlyMap<string, Client>;

  constructor(clients: readonly Client[]) {
    super();
    this.clients = new Map(clients.map((client) => [client.id, client]));
  }

  override findById(clientId: string): Promise<Client | undefined> {
    return Promise.resolve(this.clients.get(clientId));
  }
}
