import { z } from 'zod';
import { getClientParamsSchema } from '../clients/dto/get-client.params';
import { InvalidParameterError } from './invalid-parameter.error';
import { ZodValidationPipe } from './zod-validation.pipe';

function violationsOf(
  action: () => unknown,
): InvalidParameterError['violations'] {
  try {
    action();
  } catch (error) {
    if (error instanceof InvalidParameterError) {
      return error.violations;
    }
    throw error;
  }
  throw new Error('expected an InvalidParameterError');
}

describe('ZodValidationPipe', () => {
  it('returns the parsed value when the input is valid', () => {
    const pipe = new ZodValidationPipe(getClientParamsSchema);

    expect(pipe.transform({ clientId: 'CLI-99821' })).toEqual({
      clientId: 'CLI-99821',
    });
  });

  it('reports every invalid parameter, not only the first', () => {
    const pipe = new ZodValidationPipe(
      z.object({ a: z.string().min(2), b: z.number() }),
    );

    const violations = violationsOf(() =>
      pipe.transform({ a: 'x', b: 'not a number' }),
    );

    expect(violations.map((v) => v.parameter)).toEqual(['a', 'b']);
  });
});

describe('client identifier rule', () => {
  const pipe = new ZodValidationPipe(getClientParamsSchema);

  it.each([
    ['letters, digits, dash and underscore', 'CLI_99821-a'],
    ['a single character', 'C'],
    ['the maximum length', 'C'.repeat(64)],
  ])('accepts %s', (_case, clientId) => {
    expect(pipe.transform({ clientId })).toEqual({ clientId });
  });

  it.each([
    ['an empty value', ''],
    ['spaces', 'CLI 1'],
    ['a leading dash', '-CLI'],
    ['path characters', '../etc'],
    ['more than 64 characters', 'C'.repeat(65)],
  ])('rejects %s', (_case, clientId) => {
    expect(violationsOf(() => pipe.transform({ clientId }))).toEqual([
      expect.objectContaining({ parameter: 'clientId' }),
    ]);
  });
});
