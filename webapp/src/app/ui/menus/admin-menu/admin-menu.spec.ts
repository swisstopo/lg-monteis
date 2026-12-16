import { Component, input } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideTranslateService } from '@ngx-translate/core';
import { RouteButton } from '@ui/buttons/route-button/route-button';
import { describe, expect, it } from 'vitest';
import AdminMenu from './admin-menu';

/** Stands in for RouteButton, whose workbench router link needs a running SCION workbench. */
@Component({
  selector: 'app-route-button',
  template: '{{ route().join("/") }}',
})
class RouteButtonStub {
  route = input.required<string[]>();
  icon = input<string | null>(null);
  label = input.required<string>();
}

describe('AdminMenu', () => {
  async function render(): Promise<HTMLElement> {
    TestBed.configureTestingModule({
      imports: [AdminMenu],
      providers: [provideTranslateService()],
    });
    TestBed.overrideComponent(AdminMenu, {
      remove: { imports: [RouteButton] },
      add: { imports: [RouteButtonStub] },
    });
    const fixture = TestBed.createComponent(AdminMenu);
    await fixture.whenStable();
    return fixture.nativeElement as HTMLElement;
  }

  it('links to the organisation table', async () => {
    const element = await render();

    const entry = element.querySelector('[data-testid="admin-menu-organisation-entry"]');
    expect(entry?.textContent).toContain('/organisation-table');
  });

  it('links to replacing the 3D model', async () => {
    const element = await render();

    const entry = element.querySelector('[data-testid="admin-menu-model-replace-entry"]');
    expect(entry?.textContent).toContain('/3d-model-replace');
  });
});
