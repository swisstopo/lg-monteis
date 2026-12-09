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
  Chart.defaults.font.family = 'Roboto';
  Chart.defaults.font.size = 12;
  Chart.defaults.font.weight = 400;
  Chart.defaults.plugins.tooltip.titleFont = { weight: 400 };
  registered = true;
}
