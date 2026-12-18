import { expect, Page, test } from '@playwright/test';
import { openExperimentTable } from '../support/experiment-table';
import { uniqueExperimentName } from '../support/experiments';
import { openAppAs, SEED_USERS } from '../support/login';

async function openExperiments(page: Page): Promise<void> {
  await openAppAs(page, SEED_USERS.admin);
  await openExperimentTable(page);
}

function quickSearchInput(page: Page) {
  return page
    .getByRole('searchbox')
    .or(page.getByPlaceholder(/search/i))
    .or(page.getByLabel(/search/i))
    .first();
}

test('highlights matching terms across columns in the experiments table', async ({ page }) => {
  const uniqueName = uniqueExperimentName('E2E-Search');
  const abbreviation = 'E2EA';
  const comment = 'Alpine ridge highlight check';

  await openExperiments(page);

  await page
    .getByRole('button', { name: /new experiment|create experiment|add experiment/i })
    .click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel(/name/i).fill(uniqueName);
  const abbrInput = dialog.getByLabel(/abbreviation/i);
  if (await abbrInput.count()) {
    await abbrInput.fill(abbreviation);
  }
  const commentInput = dialog.getByLabel(/comment/i);
  if (await commentInput.count()) {
    await commentInput.fill(comment);
  }
  await dialog.getByRole('button', { name: /save|create/i }).click();
  await expect(dialog).toBeHidden();

  const search = quickSearchInput(page);
  await search.fill(`${uniqueName}+alpine`);

  const row = page.getByRole('row', { name: new RegExp(uniqueName) });
  await expect(row).toBeVisible();

  const marks = row.locator('mark.search-highlight');
  await expect(marks.first()).toBeVisible();

  const highlightedTexts = (await marks.allTextContents()).map((t) => t.toLowerCase());
  expect(highlightedTexts.some((t) => t.includes(uniqueName.toLowerCase()))).toBe(true);
  expect(highlightedTexts.some((t) => t.includes('alpine'))).toBe(true);
});

test('ignores short terms and clears highlights when search is cleared', async ({ page }) => {
  await openExperiments(page);

  const search = quickSearchInput(page);
  await search.fill('ab');
  await expect(page.locator('mark.search-highlight')).toHaveCount(0);

  await search.fill('alpine');
  await expect(page.locator('mark.search-highlight').first()).toBeVisible();

  await search.fill('');
  await expect(page.locator('mark.search-highlight')).toHaveCount(0);
});

test('escapes regex metacharacters in search highlighting', async ({ page }) => {
  const nameWithRegexChars = uniqueExperimentName('E2E[1]+(test)');

  await openExperiments(page);

  await page
    .getByRole('button', { name: /new experiment|create experiment|add experiment/i })
    .click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel(/name/i).fill(nameWithRegexChars);
  await dialog.getByRole('button', { name: /save|create/i }).click();
  await expect(dialog).toBeHidden();

  const search = quickSearchInput(page);
  await search.fill('[1]+(test)');

  const row = page.getByRole('row', {
    name: new RegExp(nameWithRegexChars.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')),
  });
  await expect(row).toBeVisible();
  await expect(row.locator('mark.search-highlight')).toContainText('[1]');
});
