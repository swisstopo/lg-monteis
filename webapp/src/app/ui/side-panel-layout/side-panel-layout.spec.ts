import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { SidePanelLayout } from './side-panel-layout';

@Component({
  imports: [SidePanelLayout],
  template: `
    <app-side-panel-layout heading="Title">
      <p id="main">main</p>
      <p id="side" sidePanel>side</p>
    </app-side-panel-layout>
  `,
})
class Host {}

describe('SidePanelLayout', () => {
  it('puts the heading on top, the content in main and the sidePanel content aside', async () => {
    const fixture = TestBed.createComponent(Host);
    await fixture.whenStable();
    const element = fixture.nativeElement as HTMLElement;

    expect(element.querySelector('h2')?.textContent?.trim()).toBe('Title');
    expect(element.querySelector('.side-panel-layout_main #main')).not.toBeNull();
    expect(element.querySelector('.side-panel-layout_side #side')).not.toBeNull();
  });
});
