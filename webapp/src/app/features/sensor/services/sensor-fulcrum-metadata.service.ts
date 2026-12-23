import { Injectable, inject } from '@angular/core';
import {
  SensorFulcrumMetadataControllerService,
  SensorFulcrumMetadataResponseDto,
} from '@core/generated';
import { skipGlobalErrorToast } from '@core/http/http-context';
import { firstValueFrom } from 'rxjs';

@Injectable({ providedIn: 'root' })
export class SensorFulcrumMetadataService {
  private readonly api = inject(SensorFulcrumMetadataControllerService);

  // errors show under the Fulcrum ID field, not as toast
  find(fulcrumId: string): Promise<SensorFulcrumMetadataResponseDto> {
    return firstValueFrom(
      this.api.getSensorFulcrumMetadata(fulcrumId, 'body', false, {
        context: skipGlobalErrorToast(),
      }),
    );
  }
}
