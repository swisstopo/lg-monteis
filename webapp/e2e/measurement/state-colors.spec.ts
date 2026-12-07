import { expect, test, type Page } from '@playwright/test';
import { openAppAs, SEED_USERS } from '../support/login';

const COLORS = {
  alarm: 'rgb(194, 0, 9)', // #c20009
  timeout: 'rgb(128, 58, 219)', // #803adb
  exceedsRange: 'rgb(178, 98, 0)', // #b26200
};

function measurement(dasKey: string, overrides: Record<string, unknown>) {
  return {
    dasKey,
    experimentName: 'Experiment 1',
    sensorName: 'Sensor 1',
    sensorParameterName: 'Temperature',
    newestMeasurement: '2026-09-23T10:00:00Z',
    measureValue: 30,
    unit: 'KELVIN',
    sensorType: 'Temperature',
    coordinates: { x: 1, y: 2, z: 3 },
    alarmLimits: { lower: 10, upper: 50 },
    notificationActive: true,
    closelyMonitored: true,
    active: true,
    comment: null,
    trend: [],
    alarmStatus: 'CORRECT',
    specialAlarmStatus: 'CORRECT',
    rangeStatus: 'CORRECT',
    timeoutStatus: false,
    ...overrides,
  };
}

const CASES = [
  {
    dasKey: 'E2E__ALARM__value',
    why: 'above the alarm limits',
    overrides: { alarmStatus: 'TOO_HIGH' },
    rowClass: 'measurement-row-alarm',
    color: COLORS.alarm,
    tooltip: 'Exceeded Alarm limit',
  },
  {
    dasKey: 'E2E__TIMEOUT__value',
    why: 'past the timeout',
    overrides: { timeoutStatus: true },
    rowClass: 'measurement-row-timeout',
    color: COLORS.timeout,
    tooltip: 'Sensor timeout',
  },
  {
    dasKey: 'E2E__EXCEEDS_RANGE__value',
    why: 'above the sensor range',
    overrides: { rangeStatus: 'TOO_HIGH' },
    rowClass: 'measurement-row-exceeds-range',
    color: COLORS.exceedsRange,
    tooltip: 'Exceeded sensor range',
  },
];

const OK_DAS_KEY = 'E2E__OK__value';

const MEASUREMENTS = [
  ...CASES.map(({ dasKey, overrides }) => measurement(dasKey, overrides)),
  measurement(OK_DAS_KEY, {}),
].map((row, i) => ({ ...row, sensorParameterId: `00000000-0000-7000-8000-00000000040${i}` }));

// Ag-grid tags every cell with its column's col-id, which is the only stable hook on a cell.
// The DAS key is the 2nd column, on screen without scrolling: the row class colours every cell
// of the row, so its colour stands for the whole row.
const dasKeyCell = (page: Page, dasKey: string) =>
  page.locator('.ag-cell[col-id="dasKey"]', { hasText: dasKey });

const row = (page: Page, dasKey: string) =>
  page.locator('.ag-row', { has: dasKeyCell(page, dasKey) });

// ag-grid renders the tooltip in a popup outside the grid, so it is looked up on the page.
const stateTooltip = (page: Page) => page.locator('.state-tooltip');

const WHITE = 'rgb(255, 255, 255)';

test.beforeEach(async ({ page }) => {
  await page.route('**/api/measurements*', (route) =>
    route.fulfill({
      json: { rows: MEASUREMENTS, totalCount: MEASUREMENTS.length },
      contentType: 'application/json',
    }),
  );

  await openAppAs(page, SEED_USERS.admin);

  await page.getByTitle('Measurements').click();
  await page.getByRole('link', { name: 'Table' }).click();
});

for (const { dasKey, why, rowClass, color } of CASES) {
  test(`colours the row of a reading ${why}`, async ({ page }) => {
    await expect(row(page, dasKey)).toHaveClass(new RegExp(rowClass));
    await expect(dasKeyCell(page, dasKey)).toHaveCSS('color', color);
  });
}

test('leaves the row of a reading within all limits in the default colour', async ({ page }) => {
  await expect(row(page, OK_DAS_KEY)).toHaveCount(1);
  await expect(row(page, OK_DAS_KEY)).not.toHaveClass(/measurement-row-/);

  const color = await dasKeyCell(page, OK_DAS_KEY).evaluate((el) => getComputedStyle(el).color);
  expect(Object.values(COLORS)).not.toContain(color);
});

for (const { dasKey, why, color, tooltip } of CASES) {
  test(`shows a tooltip in the row colour for a reading ${why}`, async ({ page }) => {
    await dasKeyCell(page, dasKey).hover();

    await expect(stateTooltip(page)).toHaveText(tooltip);
    await expect(stateTooltip(page)).toHaveCSS('background-color', color);
    await expect(stateTooltip(page)).toHaveCSS('color', WHITE);
  });
}

test('shows no tooltip for a reading within all limits', async ({ page }) => {
  await dasKeyCell(page, OK_DAS_KEY).hover();
  // give ag-grid's 300 ms tooltip delay time to pass, so a wrongly shown tooltip would be there
  await page.waitForTimeout(1000);

  await expect(page.locator('.ag-tooltip, .ag-tooltip-custom')).toHaveCount(0);
});
