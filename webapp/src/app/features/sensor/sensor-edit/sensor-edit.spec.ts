import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component, input, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { MatDialogRef } from '@angular/material/dialog';
import { By } from '@angular/platform-browser';
import { PermissionsService } from '@core/auth/permissions.service';
import {
  SensorFulcrumMetadataResponseDto,
  SensorParameterResponseDto,
  SensorResponseDto,
} from '@core/generated';
import { ToastService } from '@core/notifications/toast.service';
import { ExperimentService } from '@features/experiment/services/experiment.service';
import { hoursToSeconds, secondsToHours } from '@features/sensor/models/sensor.model';
import { SensorService } from '@features/sensor/services/sensor.service';
import { provideTranslateService } from '@ngx-translate/core';
import { Documents } from '@ui/documents/documents';
import { describe, expect, it, vi } from 'vitest';
import SensorEdit from './sensor-edit';

@Component({ selector: 'app-documents', template: '' })
class DocumentsStub {
  readonly parentId = input.required<string>();
  readonly readOnly = input(false);
}

const SENSOR: SensorResponseDto = {
  id: 'sensor-1',
  name: 'Sensor',
  dasSensorAlias: 'ALIAS',
  das: SensorResponseDto.DasEnum.SolExperts,
  coordinates: { x: 0, y: 0, z: 0 },
  parameters: [],
  canUploadDocuments: false,
};

interface Setup {
  sensorId?: string;
  viewOnly?: boolean;
  canWriteAllExperiments?: boolean;
  sensor?: SensorResponseDto;
}

async function setup({
  sensorId,
  viewOnly = false,
  canWriteAllExperiments = false,
  sensor = SENSOR,
}: Setup) {
  const emptyList = { value: () => [], reload: vi.fn() };
  TestBed.configureTestingModule({
    imports: [SensorEdit],
    providers: [
      provideTranslateService(),
      provideHttpClient(),
      provideHttpClientTesting(),
      {
        provide: SensorService,
        useValue: {
          getSensor: vi.fn(),
          sensor: { value: () => (sensorId ? sensor : undefined), error: () => undefined },
          allFormulas: emptyList,
          allTypes: emptyList,
          error: signal(undefined),
        },
      },
      { provide: ExperimentService, useValue: { allExperiments: emptyList } },
      {
        provide: PermissionsService,
        useValue: { canWriteAllExperiments: () => canWriteAllExperiments },
      },
      { provide: ToastService, useValue: { error: vi.fn(), success: vi.fn() } },
      { provide: MatDialogRef, useValue: { close: vi.fn() } },
    ],
  }).overrideComponent(SensorEdit, {
    remove: { imports: [Documents] },
    add: { imports: [DocumentsStub] },
  });

  const fixture = TestBed.createComponent(SensorEdit);
  if (sensorId) {
    fixture.componentRef.setInput('sensorId', sensorId);
    fixture.componentRef.setInput('viewOnly', viewOnly);
  }
  await fixture.whenStable();
  const element = fixture.nativeElement as HTMLElement;
  const formFieldLabelled = (labelKey: string) =>
    [...element.querySelectorAll('mat-form-field')].find(
      (field) => field.querySelector('mat-label')?.textContent?.trim() === labelKey,
    )!;
  const inputLabelled = (labelKey: string) =>
    formFieldLabelled(labelKey).querySelector<HTMLInputElement>('input')!;
  const fulcrumIdField = () => formFieldLabelled('sensor.fulcrumId.label');
  const typeFulcrumId = (fulcrumId: string) => {
    const fulcrumIdInput = fulcrumIdField().querySelector('input')!;
    fulcrumIdInput.value = fulcrumId;
    fulcrumIdInput.dispatchEvent(new Event('input'));
    return fulcrumIdInput;
  };
  return {
    element,
    httpTesting: TestBed.inject(HttpTestingController),
    nameField: () => inputLabelled('sensor.name.label'),
    coordinateFields: () =>
      ['xLocal', 'yLocal', 'zLocal'].map((axis) =>
        inputLabelled(`sensor.coordinate.${axis}.label`),
      ),
    fulcrumIdField,
    saveButton: () => element.querySelector<HTMLButtonElement>('button[type="submit"]')!,
    typeFulcrumId,
    leaveFulcrumIdWith: async (fulcrumId: string) => {
      typeFulcrumId(fulcrumId).dispatchEvent(new Event('blur'));
      fixture.detectChanges();
      await fixture.whenStable();
    },
    // the answer lands after the awaited request, a macrotask later
    settle: async () => {
      await new Promise((resolve) => setTimeout(resolve));
      fixture.detectChanges();
      await fixture.whenStable();
    },
    documents: () =>
      fixture.debugElement.query(By.directive(DocumentsStub))?.componentInstance as
        DocumentsStub | undefined,
    nameInput: () => element.querySelector<HTMLInputElement>('input[matinput]'),
  };
}

describe('SensorEdit', () => {
  it('shows no documents while a sensor is created', async () => {
    const { documents } = await setup({ canWriteAllExperiments: true });

    expect(documents()).toBeUndefined();
  });

  it('lets an admin edit the sensor', async () => {
    const { element, nameInput } = await setup({
      sensorId: 'sensor-1',
      canWriteAllExperiments: true,
    });

    expect(nameInput()?.disabled).toBe(false);
    expect(element.textContent).toContain('sensor.parameter.addButton');
  });

  it('opens read-only for a user who is no admin, whatever the caller asked for', async () => {
    const { element, nameInput } = await setup({ sensorId: 'sensor-1' });

    expect(nameInput()?.disabled).toBe(true);
    expect(element.textContent).not.toContain('sensor.parameter.addButton');
    expect(element.textContent).toContain('sensor.edit.title.view');
  });

  it('opens read-only for an admin who asked to view', async () => {
    const { nameInput } = await setup({
      sensorId: 'sensor-1',
      viewOnly: true,
      canWriteAllExperiments: true,
    });

    expect(nameInput()?.disabled).toBe(true);
  });

  it('lists the documents of the sensor, read-only without upload permission', async () => {
    const { documents } = await setup({ sensorId: 'sensor-1' });

    expect(documents()?.parentId()).toBe('sensor-1');
    expect(documents()?.readOnly()).toBe(true);
  });

  it('lets a pi upload documents in the read-only dialog', async () => {
    const { documents, nameInput } = await setup({
      sensorId: 'sensor-1',
      sensor: { ...SENSOR, canUploadDocuments: true },
    });

    expect(nameInput()?.disabled).toBe(true);
    expect(documents()?.readOnly()).toBe(false);
  });
});

const FULCRUM_ID = '29d8aee7-d9c6-4459-ac9d-bbd6e10f6518';
const OTHER_FULCRUM_ID = '7a2d3b1f-2e5c-4f9b-8d4a-000000000001';

// valid as it stands, so Save is only held back by the Fulcrum lookup
const SAVABLE_SENSOR: SensorResponseDto = {
  ...SENSOR,
  coordinates: { x: 1, y: 2, z: 3 },
  parameters: [
    {
      id: 'parameter-1',
      version: 1,
      name: 'Temperature',
      type: { name: 'Other' },
      unit: SensorParameterResponseDto.UnitEnum.Meter,
    },
  ],
};

const IN_FULCRUM: SensorFulcrumMetadataResponseDto = {
  fulcrumId: FULCRUM_ID,
  name: 'BFS-2 Piezometer',
  coordinates: { x: 2579321.5, y: 1247865.25, z: 512 },
};

function editSavableSensor(sensor: SensorResponseDto = SAVABLE_SENSOR) {
  return setup({ sensorId: 'sensor-1', canWriteAllExperiments: true, sensor });
}

function lookupOf(httpTesting: HttpTestingController, fulcrumId: string) {
  return httpTesting.expectOne((request) =>
    request.url.endsWith(`/api/fulcrum/sensors/${fulcrumId}`),
  );
}

describe('SensorEdit Fulcrum lookup', () => {
  it('fills name and coordinates from Fulcrum when leaving the Fulcrum ID', async () => {
    const { httpTesting, leaveFulcrumIdWith, settle, nameField, coordinateFields } =
      await editSavableSensor();

    await leaveFulcrumIdWith(FULCRUM_ID);
    lookupOf(httpTesting, FULCRUM_ID).flush(IN_FULCRUM);
    await settle();

    expect(nameField().value).toBe('BFS-2 Piezometer');
    expect(coordinateFields().map((field) => field.value)).toEqual([
      '2579321.5',
      '1247865.25',
      '512',
    ]);
    expect(nameField().disabled).toBe(true);
    expect(coordinateFields().every((field) => field.disabled)).toBe(true);
  });

  it('asks Fulcrum neither on open nor when the Fulcrum ID is left unchanged', async () => {
    const { httpTesting, leaveFulcrumIdWith } = await editSavableSensor({
      ...SAVABLE_SENSOR,
      fulcrumId: FULCRUM_ID,
    });

    await leaveFulcrumIdWith(FULCRUM_ID);

    httpTesting.verify();
  });

  it('asks Fulcrum nothing while the Fulcrum ID is no UUID', async () => {
    const { httpTesting, leaveFulcrumIdWith, fulcrumIdField } = await editSavableSensor();

    await leaveFulcrumIdWith('not-a-uuid');

    httpTesting.verify();
    expect(fulcrumIdField().textContent).toContain('sensor.fulcrumId.validation.invalid');
    expect(fulcrumIdField().textContent).not.toContain('sensor.fulcrumId.lookup.pending');
  });

  it('shows a spinner and a hint, not an error, and disables Save while asking Fulcrum', async () => {
    const { httpTesting, leaveFulcrumIdWith, settle, fulcrumIdField, saveButton } =
      await editSavableSensor();
    expect(saveButton().disabled).toBe(false);

    await leaveFulcrumIdWith(FULCRUM_ID);

    expect(fulcrumIdField().querySelector('mat-progress-spinner')).not.toBeNull();
    expect(fulcrumIdField().querySelector('mat-hint')?.textContent).toContain(
      'sensor.fulcrumId.lookup.running',
    );
    expect(fulcrumIdField().querySelector('mat-error')).toBeNull();
    expect(fulcrumIdField().classList).not.toContain('mat-form-field-invalid');
    expect(saveButton().disabled).toBe(true);

    lookupOf(httpTesting, FULCRUM_ID).flush(IN_FULCRUM);
    await settle();

    expect(fulcrumIdField().querySelector('mat-progress-spinner')).toBeNull();
    expect(saveButton().disabled).toBe(false);
  });

  it.each([
    [404, 'fulcrum.sensor.not-found'],
    [422, 'sensor.fulcrum.coordinatesMissing'],
    [422, 'sensor.fulcrum.nameInvalid'],
    [502, 'error.system.internal'],
    [503, 'fulcrum.disabled'],
  ])(
    'shows a %i %s under the Fulcrum ID, keeps the values and Save disabled',
    async (status, messageKey) => {
      const { httpTesting, leaveFulcrumIdWith, settle, fulcrumIdField, saveButton, nameField } =
        await editSavableSensor();

      await leaveFulcrumIdWith(FULCRUM_ID);
      lookupOf(httpTesting, FULCRUM_ID).flush(
        { target: 'GLOBAL', messageKey, params: {} },
        { status, statusText: 'Error' },
      );
      await settle();

      expect(fulcrumIdField().querySelector('mat-error')?.textContent).toContain(messageKey);
      expect(nameField().value).toBe('Sensor');
      expect(saveButton().disabled).toBe(true);
    },
  );

  it('looks up again and overwrites the values when the Fulcrum ID changes', async () => {
    const { httpTesting, leaveFulcrumIdWith, settle, nameField, saveButton } =
      await editSavableSensor();
    await leaveFulcrumIdWith(FULCRUM_ID);
    lookupOf(httpTesting, FULCRUM_ID).flush(
      { target: 'GLOBAL', messageKey: 'fulcrum.sensor.not-found', params: {} },
      { status: 404, statusText: 'Not Found' },
    );
    await settle();

    await leaveFulcrumIdWith(OTHER_FULCRUM_ID);
    lookupOf(httpTesting, OTHER_FULCRUM_ID).flush({
      ...IN_FULCRUM,
      fulcrumId: OTHER_FULCRUM_ID,
      name: 'Other sensor',
    });
    await settle();

    expect(nameField().value).toBe('Other sensor');
    expect(saveButton().disabled).toBe(false);
  });

  it('drops a late answer for a Fulcrum ID that was changed meanwhile', async () => {
    const { httpTesting, leaveFulcrumIdWith, settle, nameField } = await editSavableSensor();
    await leaveFulcrumIdWith(FULCRUM_ID);
    const late = lookupOf(httpTesting, FULCRUM_ID);
    await leaveFulcrumIdWith(OTHER_FULCRUM_ID);

    lookupOf(httpTesting, OTHER_FULCRUM_ID).flush({ ...IN_FULCRUM, name: 'Current sensor' });
    await settle();
    late.flush({ ...IN_FULCRUM, name: 'Stale sensor' });
    await settle();

    expect(nameField().value).toBe('Current sensor');
  });

  it.each([
    ['cleared', ''],
    ['made invalid', 'not-a-uuid'],
  ])('drops a late answer once the Fulcrum ID was %s', async (_, changedTo) => {
    const { httpTesting, leaveFulcrumIdWith, settle, nameField, coordinateFields } =
      await editSavableSensor();
    await leaveFulcrumIdWith(FULCRUM_ID);
    const late = lookupOf(httpTesting, FULCRUM_ID);
    await leaveFulcrumIdWith(changedTo);

    late.flush(IN_FULCRUM);
    await settle();

    expect(nameField().value).toBe('Sensor');
    expect(coordinateFields().map((field) => field.value)).toEqual(['1', '2', '3']);
  });

  it('keeps Save disabled and shows a hint, not an error, while a changed Fulcrum ID was not looked up yet', async () => {
    const { typeFulcrumId, settle, saveButton, fulcrumIdField } = await editSavableSensor();

    typeFulcrumId(FULCRUM_ID);
    await settle();

    expect(saveButton().disabled).toBe(true);
    expect(fulcrumIdField().querySelector('mat-hint')?.textContent).toContain(
      'sensor.fulcrumId.lookup.pending',
    );
    expect(fulcrumIdField().querySelector('mat-error')).toBeNull();
    expect(fulcrumIdField().classList).not.toContain('mat-form-field-invalid');
  });

  it('enables name and coordinates with their values when the Fulcrum ID is cleared', async () => {
    const {
      httpTesting,
      leaveFulcrumIdWith,
      settle,
      nameField,
      coordinateFields,
      saveButton,
      fulcrumIdField,
    } = await editSavableSensor();
    await leaveFulcrumIdWith(FULCRUM_ID);
    lookupOf(httpTesting, FULCRUM_ID).flush(
      { target: 'GLOBAL', messageKey: 'fulcrum.sensor.not-found', params: {} },
      { status: 404, statusText: 'Not Found' },
    );
    await settle();

    await leaveFulcrumIdWith('');

    httpTesting.verify();
    expect(nameField().disabled).toBe(false);
    expect(nameField().value).toBe('Sensor');
    expect(coordinateFields().every((field) => !field.disabled)).toBe(true);
    expect(fulcrumIdField().querySelector('mat-error')).toBeNull();
    expect(saveButton().disabled).toBe(false);
  });
});

describe('timeout conversion', () => {
  it.each([
    [2.5, 9000],
    [1, 3600],
    [0.25, 900],
    [0.0003, 1],
  ])('stores %s hours as %s seconds', (hours, seconds) => {
    expect(hoursToSeconds(hours)).toBe(seconds);
    expect(secondsToHours(seconds)).toBe(hours);
  });

  it('keeps an empty timeout empty', () => {
    expect(hoursToSeconds(null)).toBeUndefined();
    expect(secondsToHours(undefined)).toBeNull();
  });
});
