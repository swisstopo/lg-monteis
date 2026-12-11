import {
  Chart,
  Decimation,
  Legend,
  LinearScale,
  LineController,
  LineElement,
  PointElement,
  ScatterController,
  SubTitle,
  TimeScale,
  Title,
  Tooltip,
} from 'chart.js';
import 'chartjs-adapter-date-fns';
import zoomPlugin from 'chartjs-plugin-zoom';

const CHART_FONT_FAMILY = 'Roboto, sans-serif';
// what has to be loaded before drawing: Roboto is one variable font file for all weights
const CHART_FONT = '400 12px Roboto';

let registered = false;

/**
 * Register only the necessary chart.js components for tree shaking the chart.js library.
 */
export function registerChartJs(): void {
  if (registered) {
    return;
  }
  Chart.register(
    Decimation,
    LineController,
    ScatterController,
    LinearScale,
    PointElement,
    LineElement,
    Tooltip,
    Legend,
    TimeScale,
    Title,
    SubTitle,
    zoomPlugin,
  );
  // MON-181: canvas does not inherit CSS fonts
  Chart.defaults.font.family = CHART_FONT_FAMILY;
  Chart.defaults.font.size = 12;
  Chart.defaults.font.weight = 400;
  Chart.defaults.plugins.tooltip.titleFont = { weight: 400 };
  registered = true;
}

/**
 * Runs `render` once Roboto is loaded, synchronously if it already is. Canvas text drawn in the
 * fallback font stays that way: the canvas is not redrawn when the web font arrives, and Chart.js
 * keeps the measured label widths. If the font fails to load, `render` still runs with the fallback.
 */
export function whenChartFontReady(render: () => void): void {
  const fonts = typeof document === 'undefined' ? undefined : document.fonts;
  if (!fonts || fonts.check(CHART_FONT)) {
    render();
    return;
  }
  fonts
    .load(CHART_FONT)
    .catch(() => undefined)
    .then(render);
}
