import type { PipeTransform } from '@nestjs/common';
import type { ZodType } from 'zod';
import { InvalidParameterError } from './invalid-parameter.error';

export class ZodValidationPipe<T> implements PipeTransform<unknown, T> {
  constructor(private readonly schema: ZodType<T>) {}

  transform(value: unknown): T {
    const result = this.schema.safeParse(value);
    if (!result.success) {
      throw new InvalidParameterError(
        result.error.issues.map((issue) => ({
          parameter: issue.path.map(String).join('.'),
          message: issue.message,
        })),
      );
    }
    return result.data;
  }
}
