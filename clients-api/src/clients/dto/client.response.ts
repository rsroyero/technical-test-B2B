import type {
  Client,
  ClientStatus,
  Market,
  Segment,
  TaxRegime,
} from '../client';

export interface ClientResponse {
  readonly clientId: string;
  readonly name: string;
  readonly status: ClientStatus;
  readonly segment: Segment;
  readonly taxRegime: TaxRegime;
  readonly market: Market;
}

export function toClientResponse(client: Client): ClientResponse {
  return {
    clientId: client.id,
    name: client.name,
    status: client.status,
    segment: client.segment,
    taxRegime: client.taxRegime,
    market: client.market,
  };
}
