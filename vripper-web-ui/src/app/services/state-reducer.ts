export type StateChangeType = 'UPSERT' | 'DELETED' | 'CLEARED';

export interface StateSnapshotMessage<T> {
  revision: number;
  items: T[];
}

export interface StateChangeMessage<T> {
  revision: number;
  id: number;
  type: StateChangeType;
  item?: T;
}

export type StateStreamMessage<T> = StateSnapshotMessage<T> | StateChangeMessage<T>;

export interface StateModel<T> {
  readonly items: readonly T[];
  readonly revision: number;
  readonly lastSeenRevision: number;
}

export function createStateModel<T>(): StateModel<T> {
  return {
    items: [],
    revision: 0,
    lastSeenRevision: 0,
  };
}

export function isStateSnapshotMessage<T>(
  message: StateStreamMessage<T>
): message is StateSnapshotMessage<T> {
  return Array.isArray((message as StateSnapshotMessage<T>).items);
}

export function applyStateSnapshot<T>(
  current: StateModel<T>,
  revision: number,
  items: readonly T[]
): StateModel<T> {
  const watermark = Math.max(current.revision, current.lastSeenRevision);
  if (revision < watermark) {
    return current;
  }
  return {
    items: [...items],
    revision,
    lastSeenRevision: revision,
  };
}

export function isStateRevisionGap<T>(
  model: StateModel<T>,
  change: StateChangeMessage<T>
): boolean {
  return change.revision > model.lastSeenRevision + 1;
}

export function applyStateChange<T>(
  model: StateModel<T>,
  change: StateChangeMessage<T>,
  keyOf: (item: T) => number
): StateModel<T> {
  if (change.revision <= model.lastSeenRevision) {
    return model;
  }
  if (change.type === 'CLEARED') {
    return {
      items: [],
      revision: model.revision,
      lastSeenRevision: change.revision,
    };
  }
  if (change.type === 'DELETED') {
    return {
      items: model.items.filter((item) => keyOf(item) !== change.id),
      revision: model.revision,
      lastSeenRevision: change.revision,
    };
  }
  const item = change.item;
  if (!item || keyOf(item) !== change.id) {
    return model;
  }
  const byKey = new Map(model.items.map((candidate) => [keyOf(candidate), candidate]));
  byKey.set(change.id, item);
  return {
    items: [...byKey.values()],
    revision: model.revision,
    lastSeenRevision: change.revision,
  };
}
