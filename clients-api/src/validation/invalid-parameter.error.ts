export interface ParameterViolation {
  readonly parameter: string;
  readonly message: string;
}

export class InvalidParameterError extends Error {
  constructor(readonly violations: readonly ParameterViolation[]) {
    super(
      `Invalid parameters: ${violations.map((v) => `${v.parameter} ${v.message}`).join('; ')}`,
    );
    this.name = 'InvalidParameterError';
  }
}
