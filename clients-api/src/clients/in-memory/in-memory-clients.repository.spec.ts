import {
  CLIENT_ID_PATTERN,
  CLIENT_STATUSES,
  MARKETS,
  SEGMENTS,
  TAX_REGIMES,
} from '../client';
import { InMemoryClientsRepository } from './in-memory-clients.repository';
import { SEED_CLIENTS } from './seed';

describe('InMemoryClientsRepository', () => {
  const repository = new InMemoryClientsRepository(SEED_CLIENTS);

  it('finds a client by its identifier', async () => {
    await expect(repository.findById('CLI-99821')).resolves.toMatchObject({
      id: 'CLI-99821',
      market: 'MX',
    });
  });

  it('returns undefined for an unknown identifier', async () => {
    await expect(repository.findById('CLI-00000')).resolves.toBeUndefined();
  });

  it('is case sensitive, like every business identifier', async () => {
    await expect(repository.findById('cli-99821')).resolves.toBeUndefined();
  });
});

describe('seed data', () => {
  const distinct = <K extends keyof (typeof SEED_CLIENTS)[number]>(key: K) =>
    new Set(SEED_CLIENTS.map((client) => client[key]));

  it('has at least 6 clients with unique, valid identifiers', () => {
    expect(SEED_CLIENTS.length).toBeGreaterThanOrEqual(6);
    expect(distinct('id').size).toBe(SEED_CLIENTS.length);
    for (const client of SEED_CLIENTS) {
      expect(client.id).toMatch(CLIENT_ID_PATTERN);
    }
  });

  it('covers every market, status, segment and tax regime', () => {
    expect([...distinct('market')].sort()).toEqual([...MARKETS].sort());
    expect([...distinct('status')].sort()).toEqual([...CLIENT_STATUSES].sort());
    expect([...distinct('segment')].sort()).toEqual([...SEGMENTS].sort());
    expect([...distinct('taxRegime')].sort()).toEqual([...TAX_REGIMES].sort());
  });

  it('includes the clients used by the exam statement and the contract examples', () => {
    expect(SEED_CLIENTS).toContainEqual({
      id: 'CLI-99821',
      name: 'Distribuidora Central',
      status: 'ACTIVE',
      segment: 'WHOLESALE',
      taxRegime: 'GENERAL',
      market: 'MX',
    });
    expect(SEED_CLIENTS).toContainEqual(
      expect.objectContaining({
        id: 'CLI-20417',
        status: 'BLOCKED',
        market: 'CO',
      }),
    );
  });
});
