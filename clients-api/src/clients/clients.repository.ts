import type { Client } from './client';

// Abstract class instead of interface: Nest needs a runtime token to inject the implementation.
export abstract class ClientsRepository {
  abstract findById(clientId: string): Promise<Client | undefined>;
}
