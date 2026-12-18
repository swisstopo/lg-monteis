import { Injectable, inject } from '@angular/core';
import { FulcrumMetadataControllerService, FulcrumMetadataResponseDto } from '@core/generated';
import { skipGlobalErrorToast } from '@core/http/http-context';
import { firstValueFrom } from 'rxjs';

@Injectable({ providedIn: 'root' })
export class FulcrumMetadataService {
  private readonly api = inject(FulcrumMetadataControllerService);

  // errors show under the Fulcrum ID field, not as toast
  find(fulcrumId: string): Promise<FulcrumMetadataResponseDto> {
    return firstValueFrom(
      this.api.getFulcrumMetadata(fulcrumId, 'body', false, { context: skipGlobalErrorToast() }),
    );
  }
}
