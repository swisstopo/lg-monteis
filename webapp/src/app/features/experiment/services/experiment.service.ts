import { Injectable, inject, resource, signal } from '@angular/core';
import {
  DirectoryUserDto,
  ExperimentControllerService,
  ExperimentOwnerControllerService,
  ExperimentResponseDto,
  PagedResultExperimentResponseDto,
  WriteExperimentDto,
} from '@core/generated';
import { skipGlobalErrorToast } from '@core/http/http-context';
import { toPagedRequestParams } from '@ui/table/paged-request.mapper';
import { IGetRowsParams } from 'ag-grid-community';
import { Observable, firstValueFrom } from 'rxjs';

function normalizeSearchParam(search?: string): string | undefined {
  const trimmed = search?.trim();
  return trimmed ? trimmed : undefined;
}

@Injectable({ providedIn: 'root' })
export class ExperimentService {
  private readonly api = inject(ExperimentControllerService);
  private readonly ownerApi = inject(ExperimentOwnerControllerService);
  private readonly saveCount = signal(0);
  /**
   * Grows with every saved experiment. The experiment table refreshes its rows on each change, its
   * ag-grid infinite row model cannot notice a save on its own. A counter, not a flag: the table
   * only reads it, nothing has to reset it.
   */
  readonly experimentsSaved = this.saveCount.asReadonly();

  readonly allExperiments = resource({
    loader: () => firstValueFrom(this.api.getAllExperiments()),
  });

  findWritableExperiments(): Promise<ExperimentResponseDto[]> {
    return firstValueFrom(this.api.getAllExperiments('WRITE'));
  }

  getExperiment(id: string): Promise<ExperimentResponseDto> {
    return firstValueFrom(this.api.getExperiment(id));
  }

  /** Creates the experiment, or updates it when it already has an id. */
  async saveExperiment(experiment: WriteExperimentDto): Promise<ExperimentResponseDto> {
    const saved = await firstValueFrom(
      experiment.id
        ? this.api.updateExperiment(experiment.id, experiment)
        : this.api.createExperiment(experiment),
    );
    this.saveCount.update((count) => count + 1);
    this.allExperiments.reload();
    return saved;
  }

  findOwnerCandidatesForExperiment(id: string): Promise<DirectoryUserDto[]> {
    // the owner picker shows the failure itself
    return firstValueFrom(
      this.ownerApi.findOwnerCandidatesForExperiment(id, 'body', false, {
        context: skipGlobalErrorToast(),
      }),
    );
  }

  findAllVisibleOwners(): Promise<DirectoryUserDto[]> {
    return firstValueFrom(this.ownerApi.findAllVisibleOwners());
  }

  getExperiments(
    params: IGetRowsParams,
    search?: string,
  ): Promise<PagedResultExperimentResponseDto> {
    const { startRow, endRow, sortModel, filterModel } = toPagedRequestParams(params);
    const normalizedSearch = normalizeSearchParam(search);
    const request$ = (
      this.api.getExperiments as (
        startRow: number,
        endRow: number,
        sortModel?: string,
        filterModel?: string,
        search?: string,
        observe?: 'body',
        reportProgress?: boolean,
      ) => Observable<PagedResultExperimentResponseDto>
    )(startRow, endRow, sortModel, filterModel, normalizedSearch, 'body', false);
    return firstValueFrom(request$);
  }

  getExperimentsCsv(sortModel?: string, filterModel?: string, search?: string): Promise<Blob> {
    const normalizedSearch = normalizeSearchParam(search);
    const request$ = (
      this.api.getExperimentsCsv as (
        sortModel?: string,
        filterModel?: string,
        search?: string,
        observe?: 'body',
        reportProgress?: boolean,
        options?: { context?: ReturnType<typeof skipGlobalErrorToast> },
      ) => Observable<Blob>
    )(sortModel, filterModel, normalizedSearch, 'body', false, {
      context: skipGlobalErrorToast(),
    });
    return firstValueFrom(request$);
  }
}
