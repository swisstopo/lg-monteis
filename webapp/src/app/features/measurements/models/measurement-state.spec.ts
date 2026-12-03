import { MeasurementResponseDto } from '@core/generated';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  measurementRowClass,
  measurementRowState,
  measurementStateClass,
} from './measurement-state';

const TOO_LOW = 'TOO_LOW';
const CORRECT = 'CORRECT';
const TOO_HIGH = 'TOO_HIGH';

const NOW = Date.parse('2026-12-03T12:00:00Z');
const HOUR = 3600;
const hoursAgo = (hours: number) => new Date(NOW - hours * HOUR * 1000).toISOString();

// newest reading older than the one hour timeout of row()
const OVERDUE = { newestMeasurement: hoursAgo(2) };

function row(overrides: Partial<MeasurementResponseDto> = {}): MeasurementResponseDto {
  return {
    notificationActive: true,
    closelyMonitored: true,
    measurementStatus: CORRECT,
    specialAlarmStatus: CORRECT,
    rangeStatus: CORRECT,
    timeout: HOUR,
    newestMeasurement: hoursAgo(0.5),
    ...overrides,
  };
}

beforeEach(() => {
  vi.useFakeTimers();
  vi.setSystemTime(NOW);
});

afterEach(() => {
  vi.useRealTimers();
});

describe('measurementRowState', () => {
  it('is ok when every status is correct and in time', () => {
    expect(measurementRowState(row())).toBe('ok');
  });

  it('is ok for a row that is still loading', () => {
    expect(measurementRowState(undefined)).toBe('ok');
  });

  it('is ok while the new statuses are not delivered yet', () => {
    expect(
      measurementRowState(row({ specialAlarmStatus: undefined, rangeStatus: undefined })),
    ).toBe('ok');
  });

  describe('alarm limits', () => {
    it.each([TOO_LOW, TOO_HIGH] as const)('is alarm for %s', (measurementStatus) => {
      expect(measurementRowState(row({ measurementStatus }))).toBe('alarm');
    });

    it('is alarm while notifications are off', () => {
      expect(
        measurementRowState(row({ measurementStatus: TOO_HIGH, notificationActive: false })),
      ).toBe('alarm');
    });
  });

  describe('special alarm limits', () => {
    it.each([TOO_LOW, TOO_HIGH] as const)('is alarm for %s', (specialAlarmStatus) => {
      expect(measurementRowState(row({ specialAlarmStatus }))).toBe('alarm');
    });

    it('is alarm with notifications off', () => {
      expect(
        measurementRowState(row({ specialAlarmStatus: TOO_HIGH, notificationActive: false })),
      ).toBe('alarm');
    });

    it('is alarm while not closely monitored', () => {
      expect(
        measurementRowState(row({ specialAlarmStatus: TOO_HIGH, closelyMonitored: false })),
      ).toBe('alarm');
    });
  });

  describe('timeout', () => {
    it('is timeout while notification active', () => {
      expect(measurementRowState(row({ ...OVERDUE, closelyMonitored: false }))).toBe('timeout');
    });

    it('is timeout while closely monitored', () => {
      expect(measurementRowState(row({ ...OVERDUE, notificationActive: false }))).toBe('timeout');
    });

    it('is ok while the newest reading is within the timeout', () => {
      expect(measurementRowState(row({ newestMeasurement: hoursAgo(0.99) }))).toBe('ok');
    });

    it('is ok without a timeout', () => {
      expect(measurementRowState(row({ ...OVERDUE, timeout: undefined }))).toBe('ok');
    });

    it('is ok without any reading', () => {
      expect(measurementRowState(row({ newestMeasurement: undefined }))).toBe('ok');
    });

    it('is ok while neither notification active nor closely monitored', () => {
      expect(
        measurementRowState(
          row({ ...OVERDUE, notificationActive: false, closelyMonitored: false }),
        ),
      ).toBe('ok');
    });
  });

  describe('sensor range', () => {
    it.each([TOO_LOW, TOO_HIGH] as const)('is exceeds-range for %s', (rangeStatus) => {
      expect(measurementRowState(row({ rangeStatus }))).toBe('exceeds-range');
    });

    it('ignores the notification flags', () => {
      expect(
        measurementRowState(
          row({ rangeStatus: TOO_HIGH, notificationActive: false, closelyMonitored: false }),
        ),
      ).toBe('exceeds-range');
    });
  });

  describe('priority', () => {
    it('shows alarm over timeout and exceeds-range', () => {
      expect(
        measurementRowState(
          row({ measurementStatus: TOO_HIGH, ...OVERDUE, rangeStatus: TOO_HIGH }),
        ),
      ).toBe('alarm');
    });

    it('shows timeout over exceeds-range', () => {
      expect(measurementRowState(row({ ...OVERDUE, rangeStatus: TOO_HIGH }))).toBe('timeout');
    });
  });
});

describe('measurementRowClass', () => {
  it.each([
    [row({ measurementStatus: TOO_HIGH }), 'measurement-row-alarm'],
    [row(OVERDUE), 'measurement-row-timeout'],
    [row({ rangeStatus: TOO_LOW }), 'measurement-row-exceeds-range'],
    [row(), undefined],
  ])('maps the row state to its class', (measurement, expected) => {
    expect(measurementRowClass(measurement)).toBe(expected);
  });
});

describe('measurementStateClass', () => {
  it.each([
    [TOO_LOW, 'measurement-state-alarm'],
    [TOO_HIGH, 'measurement-state-alarm'],
    [CORRECT, ''],
    [undefined, ''],
  ] as const)('maps %s to %j', (status, expected) => {
    expect(measurementStateClass(status)).toBe(expected);
  });
});
