import { Component, computed, effect, inject, input, linkedSignal, signal } from '@angular/core';
import {
  applyEach,
  applyWhen,
  disabled,
  type Field,
  FieldTree,
  form,
  FormField,
  FormRoot,
  maxLength,
  min,
  minLength,
  type PathKind,
  required,
  type SchemaPathTree,
  submit,
  TreeValidationResult,
  validate,
} from '@angular/forms/signals';
import { MatAutocomplete, MatAutocompleteTrigger } from '@angular/material/autocomplete';
import { MatButton } from '@angular/material/button';
import { ErrorStateMatcher, MatOption } from '@angular/material/core';
import { MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIcon } from '@angular/material/icon';
import { MatError, MatFormField, MatInput, MatLabel } from '@angular/material/input';
import { MatDivider } from '@angular/material/list';
import { MatProgressSpinner } from '@angular/material/progress-spinner';
import { MatSelect } from '@angular/material/select';
import { MatSlideToggle } from '@angular/material/slide-toggle';
import { PermissionsService } from '@core/auth/permissions.service';
import {
  ErrorDto,
  ExperimentResponseDto,
  FormulaResponseDto,
  SensorFulcrumMetadataResponseDto,
  SensorResponseDto,
  SensorTypeResponseDto,
  WriteSensorDto,
  WriteSensorParameterDto,
} from '@core/generated';
import { toErrorDtos } from '@core/http/api-error.model';
import { ToastService } from '@core/notifications/toast.service';
import { FormErrorService } from '@core/utils/form-error.service';
import { ExperimentService } from '@features/experiment/services/experiment.service';
import {
  Das,
  getDasMetadata,
  getUnitMetadata,
  hoursToSeconds,
  secondsToHours,
  Unit,
} from '@features/sensor/models/sensor.model';
import { SensorDocumentSource } from '@features/sensor/services/sensor-document.source';
import { SensorFulcrumMetadataService } from '@features/sensor/services/sensor-fulcrum-metadata.service';
import { SensorService } from '@features/sensor/services/sensor.service';
import { translate, TranslatePipe, TranslateService } from '@ngx-translate/core';
import { DialogLayout, DialogMode } from '@ui/dialog/dialog-layout';
import { SubmitButton } from '@ui/dialog/submit-button';
import { DismissButton } from '@ui/dismiss-button/dismiss-button';
import { DocumentSource } from '@ui/documents/document-source';
import { Documents } from '@ui/documents/documents';
import { FieldErrors } from '@ui/field-errors/field-errors';

// Canonical 8-4-4-4-12 form, the only shape java.util.UUID round-trips. Deliberately not
// version-restricted: the backend accepts any UUID here, and Fulcrum owns the ids we store.
const UUID_PATTERN =
  /^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/;

// lookup not done => validation error to block Save, but no mistake of the admin: hint, not red
const FULCRUM_LOOKUP_HINT_KINDS = ['fulcrumLookupPending', 'fulcrumLookupRunning'];

class FulcrumIdErrorStateMatcher extends ErrorStateMatcher {
  override isSignalErrorState(field: Field<unknown> | null): boolean {
    if (!field) return false;
    const state = field();
    return (
      state.touched() &&
      state.errors().some((error) => !FULCRUM_LOOKUP_HINT_KINDS.includes(error.kind))
    );
  }
}

// TODO: MON-145 refactor sensor parameter into own component
interface SensorParameterFormData {
  // Component-local synthetic key, never sent to the backend. Needed as a stable @for track
  // identity because a parameter's real id is undefined until first saved, and array index is
  // unsafe to track by once removal-from-the-middle is possible.
  clientKey: string;
  // Backend id: populated from the loaded sensor for existing parameters, left undefined for
  // parameters added client-side via "+ Add Parameter". Carried through unchanged into the
  // submitted payload so updateSensor can tell which array items are existing vs new.
  id: string | undefined;
  // Backend optimistic-locking version, mirroring id: populated for existing parameters, left
  // undefined for new ones. Required by WriteSensorParameterDto on update - omitting it fails
  // bean validation (@NotNull(groups = Update.class)) for every parameter in the request.
  version: number | undefined;
  name: string;
  dasParameterAlias: string;
  unit: Unit;
  type: {
    name: string;
  };
  formula: {
    expression: string;
  };
  alarmLimits: OptionalLimits;
  rangeLimits: OptionalLimits;
  notificationActive: boolean;
  timeout: number | null;
  notificationTriggerCount: number | null;
  closelyMonitored: boolean;
  specialAlarmLimits: OptionalLimits;
  active: boolean;
}

type FulcrumLookup =
  { status: 'none' } | { status: 'loading' } | { status: 'failed'; error: ErrorDto | undefined };

interface OptionalLimits {
  lower: number | null;
  upper: number | null;
}

interface SensorFormData {
  name: string;
  dasSensorAlias: string;
  das: Das;
  fulcrumId: string;
  comment: string;
  active: boolean;
  coordinates: {
    x: number;
    y: number;
    z: number;
  };
  mainExperiment: {
    name: string;
  };
  parameters: SensorParameterFormData[];
}

function blankParameter(): SensorParameterFormData {
  return {
    clientKey: crypto.randomUUID(),
    id: undefined,
    version: undefined,
    name: '',
    dasParameterAlias: '',
    unit: WriteSensorParameterDto.UnitEnum.Ampere,
    type: { name: '' },
    formula: { expression: '' },
    alarmLimits: { lower: null, upper: null },
    rangeLimits: { lower: null, upper: null },
    notificationActive: false,
    timeout: null,
    notificationTriggerCount: null,
    closelyMonitored: false,
    specialAlarmLimits: { lower: null, upper: null },
    active: true,
  };
}

function toLimitsDto(limits: OptionalLimits): { lower: number; upper: number } | undefined {
  if (limits.lower === null || limits.upper === null) return undefined;
  return { lower: Number(limits.lower), upper: Number(limits.upper) };
}

function domainModelToFormModel(domainModel: SensorResponseDto): SensorFormData {
  const parameters: SensorParameterFormData[] =
    domainModel.parameters && domainModel.parameters.length > 0
      ? domainModel.parameters.map((parameter) => ({
          clientKey: crypto.randomUUID(),
          id: parameter.id,
          version: parameter.version,
          name: parameter.name ?? '',
          dasParameterAlias: parameter.dasParameterAlias ?? '',
          unit: parameter.unit ?? WriteSensorParameterDto.UnitEnum.Ampere,
          type: { name: parameter.type?.name ?? '' },
          formula: { expression: parameter.formula?.expression ?? '' },
          alarmLimits: {
            lower: parameter.alarmLimits?.lower ?? null,
            upper: parameter.alarmLimits?.upper ?? null,
          },
          rangeLimits: {
            lower: parameter.rangeLimits?.lower ?? null,
            upper: parameter.rangeLimits?.upper ?? null,
          },
          notificationActive: parameter.notificationActive ?? false,
          timeout: secondsToHours(parameter.timeout),
          notificationTriggerCount: parameter.notificationTriggerCount ?? null,
          closelyMonitored: parameter.closelyMonitored ?? false,
          specialAlarmLimits: {
            lower: parameter.specialAlarmLimits?.lower ?? null,
            upper: parameter.specialAlarmLimits?.upper ?? null,
          },
          active: parameter.active ?? true,
        }))
      : [blankParameter()];

  return {
    active: domainModel.active ?? true,
    dasSensorAlias: domainModel.dasSensorAlias ?? '',
    name: domainModel.name ?? '',
    comment: domainModel.comment ?? '',
    das: domainModel.das ?? WriteSensorDto.DasEnum.SolExperts,
    fulcrumId: domainModel.fulcrumId ?? '',
    coordinates: {
      x: domainModel.coordinates?.x ?? 0,
      y: domainModel.coordinates?.y ?? 0,
      z: domainModel.coordinates?.z ?? 0,
    },
    mainExperiment: {
      name: domainModel.mainExperiment?.name ?? '',
    },
    parameters,
  };
}

@Component({
  selector: 'app-sensor-edit',
  standalone: true,
  providers: [{ provide: DocumentSource, useExisting: SensorDocumentSource }],
  imports: [
    FieldErrors,
    MatError,
    MatFormField,
    MatFormFieldModule,
    MatLabel,
    MatInput,
    MatButton,
    MatSelect,
    MatSlideToggle,
    MatOption,
    FormField,
    FormRoot,
    DialogLayout,
    SubmitButton,
    DismissButton,
    MatIcon,
    MatAutocomplete,
    MatAutocompleteTrigger,
    TranslatePipe,
    MatDivider,
    MatProgressSpinner,
    Documents,
  ],
  templateUrl: './sensor-edit.html',
  styleUrl: './sensor-edit.scss',
})
export default class SensorEdit {
  private readonly sensorService = inject(SensorService);
  private readonly sensorFulcrumMetadataService = inject(SensorFulcrumMetadataService);
  private readonly experimentService = inject(ExperimentService);
  private readonly toastService = inject(ToastService);
  private readonly translateService = inject(TranslateService);
  private readonly formErrorService = inject(FormErrorService);
  readonly dialogRef = inject<MatDialogRef<SensorEdit>>(MatDialogRef, {
    optional: true,
  });
  private readonly permissions = inject(PermissionsService);
  readonly sensorId = input<string | undefined>(undefined);
  readonly viewOnly = input(false);

  readonly unitValues = Object.values(WriteSensorParameterDto.UnitEnum) as Unit[];
  readonly unitMetadata = getUnitMetadata();
  readonly dasValues = Object.values(WriteSensorDto.DasEnum) as Das[];
  readonly dasMetadata = getDasMetadata();
  readonly allFormulas = this.sensorService.allFormulas;
  readonly allTypes = this.sensorService.allTypes;
  readonly allExperiments = this.experimentService.allExperiments;
  selectedExperiment = signal<ExperimentResponseDto | null>(null);

  readonly saveError = this.sensorService.error;
  sensor = signal<SensorResponseDto | undefined>(undefined);
  // without admin rights it is view whatever the caller asked for, the backend would reject a save
  protected readonly mode = computed<DialogMode>(() => {
    if (!this.sensorId()) return 'create';
    if (this.viewOnly()) return 'view';
    return this.permissions.canWriteAllExperiments() ? 'edit' : 'view';
  });
  protected readonly readOnly = computed(() => this.mode() === 'view');
  title = computed(() => this.translateService.translate(`sensor.edit.title.${this.mode()}`)());
  // a PI may upload to a sensor of their experiment without being allowed to edit it
  protected readonly canUploadDocuments = computed(
    () => this.sensor()?.canUploadDocuments ?? false,
  );

  private readonly syncSelectedSensor = effect(() => {
    this.sensorService.getSensor(this.sensorId());
  });

  private readonly applyLoadedSensor = effect(() => {
    try {
      this.sensor.set(this.sensorService.sensor.value());
      if (this.sensor() !== undefined) {
        this.domainModel.set(this.sensor()!);
        this.selectedExperiment.set(this.sensor()?.mainExperiment ?? null);
        this.sensorForm().markAsTouched();
      }
    } catch {
      const errors = toErrorDtos(this.sensorService.sensor.error());
      errors.forEach((err) =>
        this.toastService.error(
          translate(err?.messageKey ?? 'sensor.error.unspecified.message')(),
          translate('sensor.error.unspecified.title')(),
        ),
      );
    }
  });

  readonly domainModel = signal<SensorResponseDto>({});
  private readonly formModel = linkedSignal({
    source: this.domainModel,
    computation: (domainModel) =>
      domainModel ? domainModelToFormModel(domainModel) : this.initSensorModel(),
  });

  // saved ID counts as looked up: opening a sensor asks Fulcrum nothing
  private readonly lookedUpFulcrumId = linkedSignal({
    source: this.domainModel,
    computation: (domainModel) => domainModel.fulcrumId ?? '',
  });
  protected readonly fulcrumLookup = linkedSignal<SensorResponseDto, FulcrumLookup>({
    source: this.domainModel,
    computation: () => ({ status: 'none' }),
  });
  protected readonly fulcrumIdErrorStateMatcher = new FulcrumIdErrorStateMatcher();
  protected readonly fulcrumLookupHint = computed(
    () =>
      this.sensorForm
        .fulcrumId()
        .errors()
        .find((error) => FULCRUM_LOOKUP_HINT_KINDS.includes(error.kind))?.message,
  );
  private latestLookup = 0;

  private initSensorModel(): SensorFormData {
    return {
      dasSensorAlias: '',
      name: '',
      das: WriteSensorDto.DasEnum.SolExperts,
      fulcrumId: '',
      comment: '',
      active: true,
      coordinates: {
        x: 0,
        y: 0,
        z: 0,
      },
      mainExperiment: { name: '' },
      parameters: [blankParameter()],
    };
  }

  readonly sensorForm = form(
    this.formModel,
    (schema) => {
      disabled(schema, this.readOnly);
      required(schema.dasSensorAlias, {
        message: translate('sensor.dasSensorAlias.validation.required')(),
      });
      maxLength(schema.dasSensorAlias, 255, {
        message: translate('sensor.dasSensorAlias.validation.maxLength')(),
      });
      required(schema.name, { message: translate('sensor.name.validation.required')() });
      minLength(schema.name, 2, { message: translate('sensor.name.validation.minLength')() });
      maxLength(schema.name, 50, { message: translate('sensor.name.validation.maxLength')() });
      required(schema.das, { message: translate('sensor.das.validation.required')() });
      validate(schema.fulcrumId, ({ value }) => {
        const fulcrumId = value().trim();
        if (!fulcrumId || UUID_PATTERN.test(fulcrumId)) return undefined;
        return {
          kind: 'invalidUuid',
          message: this.translateService.translate('sensor.fulcrumId.validation.invalid')(),
        };
      });
      // name and coordinates must come from Fulcrum while there is an ID: no save before that.
      // Enter submits without blur, a changed ID must not save the old values
      validate(schema.fulcrumId, ({ value }) => {
        const fulcrumId = value().trim();
        const lookup = this.fulcrumLookup();
        // malformed: the UUID error above already blocks the save
        if (!UUID_PATTERN.test(fulcrumId)) return undefined;
        if (fulcrumId !== this.lookedUpFulcrumId()) {
          return {
            kind: 'fulcrumLookupPending',
            message: this.translateService.translate('sensor.fulcrumId.lookup.pending')(),
          };
        }
        if (lookup.status === 'none') return undefined;
        if (lookup.status === 'loading') {
          return {
            kind: 'fulcrumLookupRunning',
            message: this.translateService.translate('sensor.fulcrumId.lookup.running')(),
          };
        }
        return {
          kind: 'fulcrumLookupFailed',
          message: this.translateService.translate(
            lookup.error?.messageKey ?? 'error.system.generic',
            lookup.error?.params,
          )(),
        };
      });
      disabled(schema.name, {
        when: ({ valueOf }) => valueOf(schema.fulcrumId).trim().length > 0,
      });
      maxLength(schema.comment, 4096, {
        message: translate('sensor.comment.validation.maxLength')(),
      });
      disabled(schema.coordinates, {
        when: ({ valueOf }) => valueOf(schema.fulcrumId).trim().length > 0,
      });
      required(schema.coordinates.x, {
        message: translate('sensor.coordinate.xLocal.validation.required')(),
      });
      required(schema.coordinates.y, {
        message: translate('sensor.coordinate.yLocal.validation.required')(),
      });
      required(schema.coordinates.z, {
        message: translate('sensor.coordinate.zLocal.validation.required')(),
      });
      validate(schema.mainExperiment.name, ({ value }) => {
        const name = value();
        if (!name) return undefined;
        if (this.selectedExperiment()?.name !== name) {
          return {
            kind: 'notSelected',
            message: this.translateService.translate(
              'sensor.mainExperiment.validation.notSelected',
            )(),
          };
        }
        return undefined;
      });

      applyEach(schema.parameters, (parameter) => {
        required(parameter.name, {
          message: translate('sensor.parameter.name.validation.required')(),
        });
        minLength(parameter.name, 2, {
          message: translate('sensor.parameter.name.validation.minLength')(),
        });
        maxLength(parameter.name, 255, {
          message: translate('sensor.parameter.name.validation.maxLength')(),
        });
        maxLength(parameter.dasParameterAlias, 255, {
          message: translate('sensor.parameter.dasParameterAlias.validation.maxLength')(),
        });
        required(parameter.unit);
        required(parameter.type.name, {
          message: translate('sensor.type.validation.required')(),
        });
        minLength(parameter.type.name, 2, {
          message: translate('sensor.type.validation.minLength')(),
        });
        maxLength(parameter.type.name, 100, {
          message: translate('sensor.type.validation.maxLength')(),
        });
        maxLength(parameter.formula.expression, 1024, {
          message: translate('sensor.formula.validation.maxLength')(),
        });
        required(parameter.alarmLimits.lower, {
          when: ({ valueOf }) => valueOf(parameter.notificationActive),
          message: translate('sensor.alarmLimit.validation.requiredForNotification')(),
        });
        required(parameter.alarmLimits.upper, {
          when: ({ valueOf }) => valueOf(parameter.notificationActive),
          message: translate('sensor.alarmLimit.validation.requiredForNotification')(),
        });
        required(parameter.alarmLimits.lower, {
          when: ({ valueOf }) =>
            !valueOf(parameter.notificationActive) && valueOf(parameter.alarmLimits.upper) !== null,
          message: translate('sensor.alarmLimit.validation.bothRequired')(),
        });
        required(parameter.alarmLimits.upper, {
          when: ({ valueOf }) =>
            !valueOf(parameter.notificationActive) && valueOf(parameter.alarmLimits.lower) !== null,
          message: translate('sensor.alarmLimit.validation.bothRequired')(),
        });
        this.validateLimitBounds(parameter.alarmLimits, 'sensor.alarmLimit');

        validate(parameter.timeout, ({ value }) =>
          value() === null || hoursToSeconds(value())! > 0
            ? undefined
            : {
                kind: 'positive',
                message: this.translateService.translate(
                  'sensor.parameter.timeout.validation.positive',
                )(),
              },
        );
        min(parameter.notificationTriggerCount, 1, {
          message: translate('sensor.parameter.notificationTriggerCount.validation.min')(),
        });
        for (const count of [parameter.notificationTriggerCount]) {
          validate(count, ({ value }) =>
            value() === null || Number.isInteger(value())
              ? undefined
              : {
                  kind: 'wholeNumber',
                  message: this.translateService.translate('sensor.validation.wholeNumber')(),
                },
          );
        }

        required(parameter.rangeLimits.lower, {
          when: ({ valueOf }) => valueOf(parameter.rangeLimits.upper) !== null,
          message: translate('sensor.rangeLimit.validation.bothRequired')(),
        });
        required(parameter.rangeLimits.upper, {
          when: ({ valueOf }) => valueOf(parameter.rangeLimits.lower) !== null,
          message: translate('sensor.rangeLimit.validation.bothRequired')(),
        });
        this.validateLimitBounds(parameter.rangeLimits, 'sensor.rangeLimit');

        applyWhen(
          parameter.specialAlarmLimits,
          ({ valueOf }) => valueOf(parameter.closelyMonitored),
          (limits) => {
            required(limits.lower, {
              message: translate('sensor.specialAlarmLimit.low.validation.required')(),
            });
            required(limits.upper, {
              message: translate('sensor.specialAlarmLimit.high.validation.required')(),
            });
            this.validateLimitBounds(limits, 'sensor.specialAlarmLimit');
          },
        );
      });
    },
    {
      submission: { action: () => this.save(() => this.dialogRef?.close()) },
    },
  );

  private validateLimitBounds<TPathKind extends PathKind>(
    limits: SchemaPathTree<OptionalLimits, TPathKind>,
    translationPrefix: string,
  ): void {
    const outOfOrder = (lower: number | null, upper: number | null) =>
      lower !== null && upper !== null && lower > upper;
    validate(limits.lower, ({ value, valueOf }) =>
      outOfOrder(value(), valueOf(limits.upper))
        ? {
            kind: 'bounds',
            message: this.translateService.translate(
              `${translationPrefix}.low.validation.bounds`,
            )(),
          }
        : undefined,
    );
    validate(limits.upper, ({ value, valueOf }) =>
      outOfOrder(valueOf(limits.lower), value())
        ? {
            kind: 'bounds',
            message: this.translateService.translate(
              `${translationPrefix}.high.validation.bounds`,
            )(),
          }
        : undefined,
    );
  }

  async lookUpSensorFulcrumMetadata(): Promise<void> {
    const fulcrumId = this.sensorForm.fulcrumId().value().trim();
    if (fulcrumId === this.lookedUpFulcrumId()) return;

    // any other ID drops the answer still on its way
    const lookup = ++this.latestLookup;
    if (!fulcrumId || !UUID_PATTERN.test(fulcrumId)) {
      this.lookedUpFulcrumId.set('');
      this.fulcrumLookup.set({ status: 'none' });
      return;
    }

    this.lookedUpFulcrumId.set(fulcrumId);
    this.fulcrumLookup.set({ status: 'loading' });
    try {
      const metadata = await this.sensorFulcrumMetadataService.find(fulcrumId);
      if (lookup !== this.latestLookup) return;
      this.takeOverSensorFulcrumMetadata(metadata);
      this.fulcrumLookup.set({ status: 'none' });
    } catch (err) {
      if (lookup !== this.latestLookup) return;
      this.fulcrumLookup.set({ status: 'failed', error: toErrorDtos(err)[0] });
    }
  }

  private takeOverSensorFulcrumMetadata(metadata: SensorFulcrumMetadataResponseDto): void {
    this.formModel.update((data) => ({
      ...data,
      name: metadata.name ?? data.name,
      coordinates: {
        x: metadata.coordinates?.x ?? data.coordinates.x,
        y: metadata.coordinates?.y ?? data.coordinates.y,
        z: metadata.coordinates?.z ?? data.coordinates.z,
      },
    }));
  }

  filteredTypesFor(parameter: FieldTree<SensorParameterFormData>): SensorTypeResponseDto[] {
    const search = parameter.type.name().value();
    const list = this.allTypes.value() ?? [];
    if (!search) return list;
    return list.filter((type) => (type.name ?? '').toLowerCase().includes(search.toLowerCase()));
  }

  selectType(parameter: FieldTree<SensorParameterFormData>, type: SensorTypeResponseDto): void {
    parameter.type.name().value.set(type.name ?? '');
  }

  filteredFormulasFor(parameter: FieldTree<SensorParameterFormData>): FormulaResponseDto[] {
    const search = parameter.formula.expression().value();
    const list = this.allFormulas.value() ?? [];
    if (!search) return list;
    return list.filter((formula) =>
      (formula.expression ?? '').toLowerCase().includes(search.toLowerCase()),
    );
  }

  selectFormula(parameter: FieldTree<SensorParameterFormData>, formula: FormulaResponseDto): void {
    parameter.formula.expression().value.set(formula.expression ?? '');
  }

  readonly filteredExperiments = computed(() => {
    const search = this.sensorForm.mainExperiment.name().value();
    const list = this.allExperiments.value() ?? [];
    if (!search) return list;
    return list.filter((experiment) =>
      (experiment.name ?? '').toLowerCase().includes(search.toLowerCase()),
    );
  });

  selectExperiment(experiment: ExperimentResponseDto): void {
    this.sensorForm.mainExperiment.name().value.set(experiment.name ?? '');
    this.selectedExperiment.set(experiment);
  }

  addParameter(): void {
    this.formModel.update((data) => ({
      ...data,
      parameters: [...data.parameters, blankParameter()],
    }));
  }

  removeParameter(index: number): void {
    this.formModel.update((data) => ({
      ...data,
      parameters: data.parameters.filter((_, i) => i !== index),
    }));
  }

  canRemoveParameter(): boolean {
    return this.formModel().parameters.length > 1;
  }

  // The @for template tracks parameter rows by this plain (non-FieldTree) key array rather
  // than reading the clientKey through the form field itself. Angular's @for re-evaluates the
  // track expression against the *live* FieldTree reference of a just-removed row while
  // reconciling the DOM, and a FieldTree for a row no longer present in the array throws
  // (NG01904 "Orphan field") instead of returning a stable value - reading the key from the
  // plain underlying model sidesteps that entirely while still keying by identity (not index),
  // so a row's DOM/focus/touched state still tracks the same logical parameter across reorders.
  parameterKeys(): string[] {
    return this.formModel().parameters.map((parameter) => parameter.clientKey);
  }

  saveAndCreateNew(): Promise<boolean> {
    return submit(this.sensorForm, () => this.save(() => this.resetForm()));
  }

  private async save(afterSave: () => void): Promise<TreeValidationResult> {
    try {
      await this.saveSensor(this.buildPayload(this.formModel()));
    } catch {
      return this.formErrorService.mapApiErrorsToFormErrors(
        this.saveError(),
        this.sensorForm,
        'sensor.error.unspecified.message',
      );
    }
    this.allFormulas.reload();
    this.allTypes.reload();
    this.toastService.success(this.translateService.translate('sensor.success')());
    afterSave();
    return undefined;
  }

  private resetForm(): void {
    this.domainModel.set({});
    this.selectedExperiment.set(null);
    this.sensorService.getSensor(undefined);
    this.sensorForm().reset();
  }

  private buildPayload(formData: SensorFormData): WriteSensorDto {
    // Trim whitespace and convert empty comments to undefined
    const cleanedComment = formData.comment?.trim() || undefined;
    const cleanedFulcrumId = formData.fulcrumId?.trim() || undefined;

    const selected = this.selectedExperiment();
    const mainExperimentId =
      selected?.name === formData.mainExperiment.name ? selected.id : undefined;

    return {
      id: this.sensor()?.id ?? undefined,
      name: formData.name,
      dasSensorAlias: formData.dasSensorAlias,
      das: formData.das,
      fulcrumId: cleanedFulcrumId,
      mainExperimentId,
      comment: cleanedComment,
      coordinates: {
        x: Number(formData.coordinates.x),
        y: Number(formData.coordinates.y),
        z: Number(formData.coordinates.z),
      },
      active: Boolean(formData.active),
      version: this.sensor()?.version ?? undefined,
      parameters: formData.parameters.map((parameter) => ({
        id: parameter.id,
        version: parameter.version,
        name: parameter.name,
        dasParameterAlias: parameter.dasParameterAlias?.trim() || undefined,
        unit: parameter.unit,
        type: { name: parameter.type.name },
        alarmLimits: toLimitsDto(parameter.alarmLimits),
        rangeLimits: toLimitsDto(parameter.rangeLimits),
        notificationActive: parameter.notificationActive,
        timeout: hoursToSeconds(parameter.timeout),
        notificationTriggerCount: parameter.notificationTriggerCount ?? undefined,
        closelyMonitored: parameter.closelyMonitored,
        specialAlarmLimits: parameter.closelyMonitored
          ? toLimitsDto(parameter.specialAlarmLimits)
          : undefined,
        active: Boolean(parameter.active),
        formula: parameter.formula.expression
          ? { expression: parameter.formula.expression }
          : undefined,
      })),
    };
  }

  private async saveSensor(sensor: WriteSensorDto) {
    if (sensor.id) {
      return await this.sensorService.updateSensor(sensor.id, sensor);
    } else {
      return await this.sensorService.createSensor(sensor);
    }
  }
}
