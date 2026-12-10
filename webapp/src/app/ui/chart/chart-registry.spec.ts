import { Chart } from 'chart.js';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { registerChartJs, whenChartFontReady } from './chart-registry';

describe('registerChartJs', () => {
  it('renders charts in the styleguide font, 12/400', () => {
    registerChartJs();

    expect(Chart.defaults.font).toEqual(
      expect.objectContaining({ family: 'Roboto, sans-serif', size: 12, weight: 400 }),
    );
  });

  it('renders the tooltip title in the same weight as its body', () => {
    registerChartJs();

    expect(Chart.defaults.plugins.tooltip.titleFont).toEqual(
      expect.objectContaining({ weight: 400 }),
    );
  });
});

describe('whenChartFontReady', () => {
  const stubFonts = (fonts: Partial<FontFaceSet>) =>
    Object.defineProperty(document, 'fonts', { value: fonts, configurable: true });

  afterEach(() => {
    delete (document as { fonts?: FontFaceSet }).fonts;
  });

  it('renders at once without a font API', () => {
    stubFonts(undefined as unknown as FontFaceSet);
    const render = vi.fn();

    whenChartFontReady(render);

    expect(render).toHaveBeenCalledOnce();
  });

  it('renders at once when Roboto is already loaded', () => {
    const load = vi.fn();
    stubFonts({ check: () => true, load });
    const render = vi.fn();

    whenChartFontReady(render);

    expect(render).toHaveBeenCalledOnce();
    expect(load).not.toHaveBeenCalled();
  });

  it('renders once Roboto has loaded', async () => {
    let loaded!: () => void;
    stubFonts({
      check: () => false,
      load: () => new Promise<FontFace[]>((resolve) => (loaded = () => resolve([]))),
    });
    const render = vi.fn();

    whenChartFontReady(render);
    await Promise.resolve();
    expect(render).not.toHaveBeenCalled();

    loaded();
    await vi.waitFor(() => expect(render).toHaveBeenCalledOnce());
  });

  it('renders with the fallback font when Roboto fails to load', async () => {
    stubFonts({ check: () => false, load: () => Promise.reject(new Error('offline')) });
    const render = vi.fn();

    whenChartFontReady(render);

    await vi.waitFor(() => expect(render).toHaveBeenCalledOnce());
  });
});
