export const MARKETS = ['MX', 'CO', 'PE'] as const;
export type Market = (typeof MARKETS)[number];

export const CLIENT_STATUSES = ['ACTIVE', 'BLOCKED'] as const;
export type ClientStatus = (typeof CLIENT_STATUSES)[number];

export const SEGMENTS = ['WHOLESALE', 'RETAIL'] as const;
export type Segment = (typeof SEGMENTS)[number];

export const TAX_REGIMES = ['GENERAL', 'SIMPLIFIED', 'EXEMPT'] as const;
export type TaxRegime = (typeof TAX_REGIMES)[number];

export const CLIENT_ID_PATTERN = /^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$/;

export interface Client {
  readonly id: string;
  readonly name: string;
  readonly status: ClientStatus;
  readonly segment: Segment;
  readonly taxRegime: TaxRegime;
  readonly market: Market;
}

export class ClientNotFoundError extends Error {
  constructor(readonly clientId: string) {
    super(`Client ${clientId} does not exist`);
    this.name = 'ClientNotFoundError';
  }
}
