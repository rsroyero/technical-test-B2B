import { ClientNotFoundError, type Client } from './client';
import { ClientsRepository } from './clients.repository';
import { ClientsService } from './clients.service';

const client: Client = {
  id: 'CLI-1',
  name: 'Test client',
  status: 'ACTIVE',
  segment: 'RETAIL',
  taxRegime: 'GENERAL',
  market: 'CO',
};

class StubRepository extends ClientsRepository {
  constructor(private readonly stored: Client | undefined) {
    super();
  }

  override findById(): Promise<Client | undefined> {
    return Promise.resolve(this.stored);
  }
}

describe('ClientsService', () => {
  it('returns the client when it exists', async () => {
    const service = new ClientsService(new StubRepository(client));

    await expect(service.getClient('CLI-1')).resolves.toEqual(client);
  });

  it('throws ClientNotFoundError when the client does not exist', async () => {
    const service = new ClientsService(new StubRepository(undefined));

    const result = service.getClient('CLI-404');

    await expect(result).rejects.toBeInstanceOf(ClientNotFoundError);
    await expect(result).rejects.toMatchObject({ clientId: 'CLI-404' });
  });

  it('lets storage failures through instead of reporting them as "not found"', async () => {
    const failing = new (class extends ClientsRepository {
      override findById(): Promise<Client | undefined> {
        return Promise.reject(new Error('connection refused'));
      }
    })();
    const service = new ClientsService(failing);

    await expect(service.getClient('CLI-1')).rejects.toThrow(
      'connection refused',
    );
  });
});
