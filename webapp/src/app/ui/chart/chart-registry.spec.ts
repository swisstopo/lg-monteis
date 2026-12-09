import { Chart } from 'chart.js';
import { describe, expect, it } from 'vitest';
import { registerChartJs } from './chart-registry';

describe('registerChartJs', () => {
  it('renders charts in the styleguide font, 12/400', () => {
    registerChartJs();

    expect(Chart.defaults.font).toEqual(
      expect.objectContaining({ family: 'Roboto', size: 12, weight: 400 }),
    );
  });

  it('renders the tooltip title in the same weight as its body', () => {
    registerChartJs();

    expect(Chart.defaults.plugins.tooltip.titleFont).toEqual(
      expect.objectContaining({ weight: 400 }),
    );
  });
});
