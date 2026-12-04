import { Page } from '@playwright/test';
import { SEEDED_EXPERIMENTS } from '../support/experiments';
import { expect, test } from '../support/fixtures';
import { label, openAppAs, SEED_USERS } from '../support/login';
import { expectMeasurementTableFilteredTo, firstMeasurementsPage } from '../support/measurements';
import {
  openCloselyMonitoredMenuEntry,
  openCloselyMonitoredPage,
  recipientChips,
  recipientsSection,
  replaceCloselyMonitoredRecipients,
  viewTab,
} from '../support/monitoring';

// sensor parameter 401 of Alpha, closely monitored in db/meta/seed/R__seed_dev_data.sql
const TEMPERATURE = 'monteis-001 – Temperature Param';
const TEMPERATURE_DAS_KEY = 'SOL_EXPERTS__TEMP-1__temperature';
const NO_RECIPIENTS_HINT =
  'No recipients: nobody gets the alarms of Closely monitored sensor parameters.';

test(`${label(SEED_USERS.admin)} opens the page from the menu and the details of a sensor parameter`, async ({
  page,
}) => {
  await openAppAs(page, SEED_USERS.admin);

  await (await openCloselyMonitoredMenuEntry(page)).click();

  await expect(viewTab(page, 'Closely monitored')).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Sensors closely monitored' })).toBeVisible();
  const row = page.locator('.ag-row', { hasText: TEMPERATURE });
  await expect(row).toContainText(SEEDED_EXPERIMENTS.alpha);

  const firstPage = firstMeasurementsPage(page);
  await row.getByRole('button', { name: 'Row actions' }).click();
  await page.getByRole('menuitem', { name: 'Open details' }).click();

  await expectMeasurementTableFilteredTo(page, firstPage, TEMPERATURE_DAS_KEY);
});

// one global list: serial, reset before and after, one browser project only, the projects run
// in parallel and would overwrite each other's list
test.describe.serial('Closely monitored recipients', () => {
  test.skip(({ browserName }) => browserName !== 'chromium', 'one global list');

  test.beforeEach(async ({ adminApi }) => {
    await replaceCloselyMonitoredRecipients(adminApi, []);
  });

  test.afterEach(async ({ adminApi }) => {
    await replaceCloselyMonitoredRecipients(adminApi, []);
  });

  test(`${label(SEED_USERS.admin)} saves a recipient, then empties the list again`, async ({
    page,
  }) => {
    await openAppAs(page, SEED_USERS.admin);
    await openCloselyMonitoredPage(page);
    await expect(recipientsSection(page)).toContainText(NO_RECIPIENTS_HINT);
    await expect(recipientChips(page)).toHaveCount(0);

    await recipientsSection(page).getByRole('combobox', { name: 'Recipient' }).click();
    await page.getByRole('option', { name: /^Admin User/ }).click();
    await saveRecipients(page);
    await page.reload();
    await expect(recipientChips(page)).toHaveText([/Admin User/]);

    await recipientChips(page).getByRole('button', { name: 'Remove recipient' }).click();
    await saveRecipients(page);
    await page.reload();
    await expect(recipientChips(page)).toHaveCount(0);
    await expect(recipientsSection(page)).toContainText(NO_RECIPIENTS_HINT);
  });
});

test(`${label(SEED_USERS.alice)} sees no menu entry and the deep link opens no page`, async ({
  page,
}) => {
  await openAppAs(page, SEED_USERS.alice);

  await expect(await openCloselyMonitoredMenuEntry(page)).toHaveCount(0);
  await page.keyboard.press('Escape');

  await openCloselyMonitoredPage(page);
  await expect(page.getByRole('heading', { name: 'Sensors closely monitored' })).toHaveCount(0);
  await expect(viewTab(page, 'Closely monitored')).toHaveCount(0);
});

async function saveRecipients(page: Page): Promise<void> {
  const saved = page.waitForResponse(
    (response) =>
      response.request().method() === 'PUT' &&
      new URL(response.url()).pathname === '/api/recipients/closely-monitored',
  );
  await recipientsSection(page).getByRole('button', { name: 'Save recipients' }).click();
  expect((await saved).ok()).toBe(true);
}
