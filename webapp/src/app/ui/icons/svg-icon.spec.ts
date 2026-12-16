import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideSvgIcons } from './provide-svg-icons';
import { SvgIcon } from './svg-icon';

describe('SvgIcon', () => {
  it('renders the file of public/icons with its name', async () => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideSvgIcons()],
    });
    const fixture = TestBed.createComponent(SvgIcon);
    fixture.componentRef.setInput('name', 'user--avatar');
    fixture.detectChanges();

    TestBed.inject(HttpTestingController)
      .expectOne('/icons/user--avatar.svg')
      .flush('<svg><path d="M0 0" /></svg>');
    await fixture.whenStable();

    expect(
      (fixture.nativeElement as HTMLElement).querySelector('mat-icon svg path'),
    ).not.toBeNull();
  });
});
