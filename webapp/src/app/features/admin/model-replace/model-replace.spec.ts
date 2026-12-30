import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ToastService } from '@core/notifications/toast.service';
import { TilingWorkerResponse } from '@features/visualization/tiling/tiling.worker';
import { provideTranslateService } from '@ngx-translate/core';
import { WorkbenchView } from '@scion/workbench';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import ModelReplace from './model-replace';

/** Answers every request with the given response, the real worker needs web-ifc. */
function stubWorker(response: TilingWorkerResponse): void {
  vi.stubGlobal(
    'Worker',
    class {
      onmessage?: (event: { data: TilingWorkerResponse }) => void;
      postMessage() {
        this.onmessage?.({ data: response });
      }
      terminate() {}
    },
  );
}

async function render() {
  const toast = { success: vi.fn() };
  TestBed.configureTestingModule({
    providers: [
      provideHttpClient(),
      provideHttpClientTesting(),
      { provide: ToastService, useValue: toast },
      provideTranslateService(),
      { provide: WorkbenchView, useValue: { title: undefined } },
    ],
  });
  const fixture = TestBed.createComponent(ModelReplace);
  await fixture.whenStable();
  const element: HTMLElement = fixture.nativeElement;
  const find = <T extends HTMLElement>(selector: string) => element.querySelector<T>(selector);

  return {
    find,
    toast,
    http: TestBed.inject(HttpTestingController),
    text: () => element.textContent,
    stable: () => fixture.whenStable(),
    dropZone: find('.drop-zone')!,
    submit: find<HTMLButtonElement>('button[type="submit"]')!,
    async selectFile() {
      const input = find<HTMLInputElement>('input[type="file"]')!;
      Object.defineProperty(input, 'files', { value: [new File(['ifc'], 'lab.ifc')] });
      input.dispatchEvent(new Event('change'));
      await fixture.whenStable();
    },
  };
}

async function submitted() {
  const view = await render();
  await view.selectFile();
  view.find('input[type="checkbox"]')!.click();
  await view.stable();
  view.submit.click();
  return view;
}

describe('ModelReplace', () => {
  beforeEach(() => vi.spyOn(console, 'error').mockImplementation(() => undefined));

  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it('enables the upload only with a file and the consent', async () => {
    const view = await render();
    expect(view.submit.disabled).toBe(true);

    await view.selectFile();
    expect(view.find('.file-name')?.textContent).toBe('lab.ifc');
    expect(view.submit.disabled).toBe(true);

    view.find('input[type="checkbox"]')!.click();
    await view.stable();
    expect(view.submit.disabled).toBe(false);
  });

  it('disables the upload again once the file is removed', async () => {
    const view = await render();
    await view.selectFile();
    view.find('input[type="checkbox"]')!.click();
    await view.stable();

    view.find('button[aria-label="modelReplace.form.filepicker-remove"]')!.click();
    await view.stable();

    expect(view.find('.file-name')).toBeNull();
    expect(view.submit.disabled).toBe(true);
  });

  it('opens the file dialog with a click on the drop zone', async () => {
    const { find, dropZone } = await render();
    const open = vi.spyOn(find<HTMLInputElement>('input[type="file"]')!, 'click');
    open.mockImplementation(() => undefined);

    dropZone.click();

    expect(open).toHaveBeenCalledOnce();
  });

  it('takes a dropped IFC file and refuses any other', async () => {
    const view = await render();
    const drop = async (name: string) => {
      const event = new Event('drop', { cancelable: true });
      Object.defineProperty(event, 'dataTransfer', { value: { files: [new File([''], name)] } });
      view.dropZone.dispatchEvent(event);
      await view.stable();
      expect(event.defaultPrevented).toBe(true);
    };

    await drop('lab.pdf');
    expect(view.find('.file-name')).toBeNull();
    expect(view.text()).toContain('modelReplace.error.fileType');

    await drop('LAB.IFC');
    expect(view.find('.file-name')?.textContent).toBe('LAB.IFC');
    expect(view.text()).not.toContain('modelReplace.error.fileType');
  });

  it.each([
    [0, 'modelReplace.status.done'],
    [2, 'modelReplace.status.done-with-skipped'],
  ])('toasts the finished upload with %i skipped elements', async (skippedCount, message) => {
    stubWorker({ type: 'done', files: [], skippedCount });
    const view = await submitted();

    (await vi.waitFor(() => view.http.expectOne('/api/tilesets'))).flush(null);

    await vi.waitFor(() => expect(view.toast.success).toHaveBeenCalledExactlyOnceWith(message));
    await vi.waitFor(() => expect(view.submit.disabled).toBe(false));
    expect(view.text()).not.toContain('modelReplace.status');
  });

  it('shows only the error when the tiling fails', async () => {
    stubWorker({ type: 'error', message: 'no geometry' });
    const view = await submitted();

    await vi.waitFor(() => expect(view.text()).toContain('modelReplace.error.tiling'));
    expect(view.text()).not.toContain('no geometry');
    expect(view.text()).not.toContain('modelReplace.status');
    expect(view.submit.disabled).toBe(false);
    expect(view.toast.success).not.toHaveBeenCalled();
  });

  it('shows only the error when the upload fails', async () => {
    stubWorker({ type: 'done', files: [], skippedCount: 0 });
    const view = await submitted();

    (await vi.waitFor(() => view.http.expectOne('/api/tilesets'))).flush(null, {
      status: 500,
      statusText: 'Server Error',
    });

    await vi.waitFor(() => expect(view.text()).toContain('modelReplace.error.upload'));
    expect(view.text()).not.toContain('modelReplace.status');
    expect(view.toast.success).not.toHaveBeenCalled();
  });
});
