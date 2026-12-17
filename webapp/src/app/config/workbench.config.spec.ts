import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { IconComponent } from '@scion/workbench';
import { provideSvgIcons, SVG_ICONS } from '@ui/icons/provide-svg-icons';
import { workbenchConfig } from './workbench.config';

describe('workbenchConfig', () => {
  it.each([
    ['user--avatar', 'user--avatar'],
    ['workbench.minimize', 'side-panel--close'],
  ])('renders the workbench icon %s with %s of public/icons', async (icon, file) => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideSvgIcons(),
        workbenchConfig,
      ],
    });
    const fixture = TestBed.createComponent(IconComponent);
    fixture.componentRef.setInput('icon', icon);
    fixture.detectChanges();

    const http = TestBed.inject(HttpTestingController);
    // the workbench renders its icons in an animation frame
    const request = await vi.waitFor(() => http.expectOne(`/icons/${file}.svg`));
    request.flush('<svg><path d="M0 0" /></svg>');

    expect((fixture.nativeElement as HTMLElement).querySelector('svg path')).not.toBeNull();
  });
});

describe('SVG_ICONS', () => {
  it.each(SVG_ICONS)('has a file for %s', async (icon) => {
    const response = await fetch(`/icons/${icon}.svg`);

    expect(await response.text()).toMatch(/^<svg/);
  });
});
