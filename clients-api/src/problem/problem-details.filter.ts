import {
  Catch,
  HttpStatus,
  Logger,
  NotFoundException,
  type ArgumentsHost,
  type ExceptionFilter,
} from '@nestjs/common';
import type { Request, Response } from 'express';
import { ClientNotFoundError } from '../clients/client';
import { InvalidParameterError } from '../validation/invalid-parameter.error';
import { ErrorCode, sendProblem, type ProblemInput } from './problem';

@Catch()
export class ProblemDetailsFilter implements ExceptionFilter {
  private readonly logger = new Logger(ProblemDetailsFilter.name);

  catch(exception: unknown, host: ArgumentsHost): void {
    const http = host.switchToHttp();
    sendProblem(
      http.getRequest<Request>(),
      http.getResponse<Response>(),
      this.toProblem(exception),
    );
  }

  private toProblem(exception: unknown): ProblemInput {
    if (exception instanceof InvalidParameterError) {
      return {
        status: HttpStatus.BAD_REQUEST,
        code: ErrorCode.InvalidParameter,
        detail: 'One or more parameters are invalid',
        errors: exception.violations,
      };
    }
    if (exception instanceof ClientNotFoundError) {
      return {
        status: HttpStatus.NOT_FOUND,
        code: ErrorCode.ClientNotFound,
        detail: exception.message,
      };
    }
    if (exception instanceof NotFoundException) {
      return {
        status: HttpStatus.NOT_FOUND,
        code: ErrorCode.NotFound,
        detail: 'No resource at this path',
      };
    }

    this.logger.error(
      exception instanceof Error ? exception.message : 'Non-error value thrown',
      exception instanceof Error ? exception.stack : undefined,
    );
    return {
      status: HttpStatus.INTERNAL_SERVER_ERROR,
      code: ErrorCode.InternalError,
      detail: 'Unexpected error',
    };
  }
}
