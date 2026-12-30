import { Component, computed, effect, inject } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import {
  SensorControllerService,
  SensorParameterRowResponseDto,
  TilesetControllerService,
} from '@core/generated';
import { skipGlobalErrorToast } from '@core/http/http-context';
import {
  MeasurementsTiles,
  TILESET_URL_PREFIX,
} from '@features/measurements/services/measurements-tiles';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { WorkbenchView } from '@scion/workbench';
import { Giro3d } from '@ui/giro3d/giro3d';
import { TilesFetch } from '@ui/giro3d/tiles-fetch-plugin';
import { InlineMessage } from '@ui/inline-message/inline-message';

/**
 * The scene shows every sensor at once, but `getSensors` is paged and returns one row per sensor
 * parameter - so ask for a page large enough to hold them all.
 */
const SENSOR_ROW_LIMIT = 500;

@Component({
  imports: [Giro3d, InlineMessage, TranslatePipe],
  selector: 'app-measurements-visualization',
  styleUrl: './measurements-visualization.scss',
  templateUrl: './measurements-visualization.html',
})
export default class MeasurementsVisualization {
  private readonly translate = inject(TranslateService);
  private readonly view = inject(WorkbenchView);
  private readonly tiles = inject(MeasurementsTiles);
  private readonly api = inject(SensorControllerService);
  private readonly tilesetApi = inject(TilesetControllerService);

  private readonly currentTileset = rxResource({
    stream: () =>
      this.tilesetApi.getCurrentTileset(undefined, undefined, { context: skipGlobalErrorToast() }),
  });
  /** With the id, so that all tiles come from the same model even if a new one is uploaded. */
  protected readonly tilesetUrl = computed(() =>
    this.currentTileset.hasValue()
      ? `${TILESET_URL_PREFIX}/${this.currentTileset.value().id}/tileset.json`
      : undefined,
  );
  protected readonly fetchTiles: TilesFetch = (url, options) => this.tiles.fetch(url, options);

  // This gets refactored in the follow-up story of MON-195 so once can fetch specifically all sensors with all the required metadata
  private readonly sensorRows = rxResource({
    stream: () => this.api.getSensors(0, SENSOR_ROW_LIMIT),
  });

  /**
   * `getSensors` is the sensor *table* endpoint: its rows carry `sensorId` instead of `id`, and
   * it returns one row per sensor parameter. Collapse those, or the scene stacks a sphere per
   * parameter on the very same spot.
   */
  protected readonly sensors = computed<SensorParameterRowResponseDto[]>(() => {
    const byId = new Map<string, SensorParameterRowResponseDto>();
    for (const row of this.sensorRows.value()?.rows ?? []) {
      if (row.sensorId === undefined || byId.has(row.sensorId)) continue;
      byId.set(row.sensorId, row);
    }
    return [...byId.values()];
  });

  protected readonly error = computed(
    () => this.sensorRows.error() !== undefined || this.currentTileset.error() !== undefined,
  );

  constructor() {
    effect(() => {
      this.view.title = this.translate.translate('tab.measurements-visualization')();
    });
  }
}
