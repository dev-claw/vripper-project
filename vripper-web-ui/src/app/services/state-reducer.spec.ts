import { describe, expect, it } from 'vitest';
import {
  applyStateChange,
  applyStateSnapshot,
  createStateModel,
  isStateRevisionGap,
  StateModel,
} from './state-reducer';

interface Item {
  id: number;
  value: string;
}

const keyOf = (item: Item) => item.id;

function values(model: StateModel<Item>): string[] {
  return model.items.map((item) => item.value);
}

describe('lightweight state reducer', () => {
  it('applies snapshots, ordered changes, clears and ignores stale changes', () => {
    let model = applyStateSnapshot(createStateModel<Item>(), 2, [
      { id: 1, value: 'one' },
      { id: 2, value: 'two' },
    ]);
    expect(values(model)).toEqual(['one', 'two']);

    model = applyStateChange(
      model,
      { revision: 3, id: 1, type: 'UPSERT', item: { id: 1, value: 'updated' } },
      keyOf
    );
    expect(values(model)).toEqual(['updated', 'two']);

    expect(
      applyStateChange(
        model,
        { revision: 3, id: 1, type: 'UPSERT', item: { id: 1, value: 'stale' } },
        keyOf
      )
    ).toBe(model);

    model = applyStateChange(model, { revision: 4, id: 2, type: 'DELETED' }, keyOf);
    expect(model.items.map((item) => item.id)).toEqual([1]);

    model = applyStateChange(
      model,
      { revision: 5, id: 3, type: 'UPSERT', item: { id: 3, value: 'three' } },
      keyOf
    );
    expect(values(model)).toEqual(['updated', 'three']);

    model = applyStateChange(model, { revision: 6, id: 0, type: 'CLEARED' }, keyOf);
    expect(model.items).toEqual([]);
    expect(model.lastSeenRevision).toBe(6);
  });

  it('detects revision gaps and ignores stale snapshots within a connection', () => {
    let model = applyStateSnapshot(createStateModel<Item>(), 4, [
      { id: 1, value: 'one' },
    ]);
    expect(isStateRevisionGap(model, { revision: 5, id: 2, type: 'DELETED' })).toBe(false);
    expect(isStateRevisionGap(model, { revision: 6, id: 2, type: 'DELETED' })).toBe(true);

    model = applyStateChange(
      model,
      { revision: 5, id: 2, type: 'UPSERT', item: { id: 2, value: 'live' } },
      keyOf
    );
    const stale = applyStateSnapshot(model, 4, [{ id: 9, value: 'stale' }]);
    expect(stale).toBe(model);
    expect(values(stale)).toEqual(['one', 'live']);
    expect(stale.lastSeenRevision).toBe(5);

    // After a connection reset a restarted server may restart revisions from zero.
    const restarted = applyStateSnapshot(createStateModel<Item>(), 0, [
      { id: 9, value: 'fresh' },
    ]);
    expect(values(restarted)).toEqual(['fresh']);
    expect(restarted.lastSeenRevision).toBe(0);
    expect(isStateRevisionGap(restarted, { revision: 1, id: 9, type: 'DELETED' })).toBe(false);
  });
});
