import { expect, Page, Request } from '@playwright/test';
import { gridCell } from './grid';

const MEASUREMENTS_PATH = '/api/measurements';

// start before opening the table, else its first page is missed
export function firstMeasurementsPage(page: Page): Promise<Request> {
  return page.waitForRequest((request) => new URL(request.url()).pathname === MEASUREMENTS_PATH);
}

export async function expectMeasurementTableFilteredTo(
  page: Page,
  firstPage: Promise<Request>,
  dasKey: string,
): Promise<void> {
  // the unfiltered table must never flash up
  const filterModel = new URL((await firstPage).url()).searchParams.get('filterModel') ?? '';
  expect(filterModel).toContain(dasKey);
  await expect(page.getByRole('textbox', { name: 'DAS Key Filter Input' })).toHaveValue(dasKey);
  await expect(gridCell(page, dasKey)).toBeVisible();
}
