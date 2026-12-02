import { z } from 'zod';
import { CLIENT_ID_PATTERN } from '../client';

export const getClientParamsSchema = z.object({
  clientId: z
    .string()
    .regex(
      CLIENT_ID_PATTERN,
      "must be 1-64 characters: letters, digits, '-' or '_', starting with a letter or digit",
    ),
});

export type GetClientParams = z.infer<typeof getClientParamsSchema>;
