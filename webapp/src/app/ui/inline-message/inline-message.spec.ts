import { ComponentFixture, TestBed } from '@angular/core/testing';
import { InlineMessage } from './inline-message';

describe('InlineMessage', () => {
  let fixture: ComponentFixture<InlineMessage>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [InlineMessage],
    }).compileComponents();

    fixture = TestBed.createComponent(InlineMessage);
    fixture.componentRef.setInput('message', 'An error occurred');
    await fixture.whenStable();
  });

  function host(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  it('renders given message as an error by default', () => {
    expect(host().textContent?.trim()).toBe('An error occurred');
    expect(host().classList).toContain('error');
    expect(host().querySelector('[role="alert"]')).not.toBeNull();
  });

  it('renders a warning as a status, not an alert', async () => {
    fixture.componentRef.setInput('severity', 'warning');
    await fixture.whenStable();

    expect(host().classList).toContain('warning');
    expect(host().querySelector('[role="status"]')).not.toBeNull();
    expect(host().querySelector('[role="alert"]')).toBeNull();
  });
});
