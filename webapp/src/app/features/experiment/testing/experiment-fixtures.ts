import { DirectoryUserDto, ExperimentResponseDto } from '@core/generated';

export const ALICE: DirectoryUserDto = {
  id: 'alice',
  firstName: 'Alice',
  lastName: 'Muster',
  email: 'alice@example.com',
};

export const BOB: DirectoryUserDto = {
  id: 'bob',
  firstName: 'Bob',
  lastName: 'Beispiel',
  email: 'bob@example.com',
};

export function anExperiment(
  overrides: Partial<ExperimentResponseDto> = {},
): ExperimentResponseDto {
  return {
    id: 'experiment-1',
    version: 3,
    name: 'Mont Terri Alpha',
    abbreviation: 'HG-A',
    comment: 'borehole',
    period: { start: '2030-01-01', end: '2030-05-05' },
    owners: [ALICE],
    ownersStatus: 'SHOWN',
    ...overrides,
  };
}
