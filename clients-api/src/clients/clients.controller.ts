import { Controller, Get, Param } from '@nestjs/common';
import { ZodValidationPipe } from '../validation/zod-validation.pipe';
import { ClientsService } from './clients.service';
import { toClientResponse, type ClientResponse } from './dto/client.response';
import {
  getClientParamsSchema,
  type GetClientParams,
} from './dto/get-client.params';

@Controller('clients')
export class ClientsController {
  constructor(private readonly clients: ClientsService) {}

  @Get(':clientId')
  async getClient(
    @Param(new ZodValidationPipe(getClientParamsSchema))
    params: GetClientParams,
  ): Promise<ClientResponse> {
    return toClientResponse(await this.clients.getClient(params.clientId));
  }
}
