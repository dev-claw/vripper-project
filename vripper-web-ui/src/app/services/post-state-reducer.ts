import { Post } from '../domain/post.model';

export interface PostStateMessage {
  revision: number;
  posts: Post[];
}

export interface PostChangeMessage {
  revision: number;
  postEntityId: number;
  deleted?: boolean;
  post?: Post;
}

export type PostMessage = PostStateMessage | PostChangeMessage;

export interface PostStateModel {
  readonly posts: readonly Post[];
  /** Last snapshot watermark applied to the model. */
  readonly revision: number;
  /** Highest live change revision applied or observed after a snapshot. */
  readonly lastSeenRevision: number;
  readonly postRevisions: ReadonlyMap<number, number>;
  readonly tombstones: ReadonlyMap<number, number>;
}

export function createPostStateModel(): PostStateModel {
  return {
    posts: [],
    revision: 0,
    lastSeenRevision: 0,
    postRevisions: new Map(),
    tombstones: new Map(),
  };
}

export function applyPostSnapshot(
  current: PostStateModel,
  revision: number,
  snapshot: readonly Post[]
): PostStateModel {
  const snapshotById = new Map(snapshot.map((post) => [post.id, post]));
  const byId = new Map(current.posts.map((post) => [post.id, post]));
  const postRevisions = new Map(current.postRevisions);
  const tombstones = new Map(current.tombstones);

  snapshot.forEach((post) => {
    const localRevision = byId.get(post.id)?.revision ?? 0;
    const tombstone = tombstones.get(post.id) ?? 0;
    if (localRevision > revision || tombstone > revision) {
      return;
    }
    // A coherent snapshot should carry each post's latest revision, but dirty overlays
    // can carry the revision of their last flush; never regress a newer local row.
    if (post.revision >= localRevision) {
      byId.set(post.id, post);
      postRevisions.set(post.id, post.revision);
      tombstones.delete(post.id);
    }
  });

  for (const [id, post] of byId.entries()) {
    if (!snapshotById.has(id) && post.revision <= revision) {
      byId.delete(id);
      postRevisions.delete(id);
    }
  }
  for (const [id, tombstone] of tombstones.entries()) {
    if (tombstone <= revision) {
      tombstones.delete(id);
    }
  }

  return {
    posts: [...byId.values()],
    revision: Math.max(current.revision, revision),
    lastSeenRevision: Math.max(current.lastSeenRevision, revision),
    postRevisions,
    tombstones,
  };
}

export function isPostRevisionGap(
  model: PostStateModel,
  change: PostChangeMessage
): boolean {
  return (
    change.revision > Math.max(model.revision, model.lastSeenRevision) + 1
  );
}

export function applyPostChange(
  current: PostStateModel,
  change: PostChangeMessage
): PostStateModel {
  if (change.revision <= current.revision) {
    return current;
  }
  const id = change.postEntityId;
  const localRevision = Math.max(
    current.postRevisions.get(id) ?? 0,
    current.tombstones.get(id) ?? 0
  );
  if (change.revision <= localRevision) {
    return current;
  }

  const postRevisions = new Map(current.postRevisions);
  const tombstones = new Map(current.tombstones);
  const lastSeenRevision = Math.max(
    current.lastSeenRevision,
    change.revision
  );
  if (change.deleted) {
    postRevisions.delete(id);
    tombstones.set(id, change.revision);
    return {
      posts: current.posts.filter((post) => post.id !== id),
      revision: current.revision,
      lastSeenRevision,
      postRevisions,
      tombstones,
    };
  }

  const post = change.post;
  if (!post || post.id !== id) {
    return current;
  }
  const existing = current.posts.find((candidate) => candidate.id === id);
  const updated = existing ? mergePost(existing, post) : post;
  postRevisions.set(id, post.revision);
  tombstones.delete(id);
  return {
    posts: existing
      ? current.posts.map((candidate) =>
          candidate.id === id ? updated : candidate
        )
      : [...current.posts, updated],
    revision: current.revision,
    lastSeenRevision,
    postRevisions,
    tombstones,
  };
}

export function mergePost(existing: Post, updated: Post): Post {
  return {
    ...existing,
    ...updated,
    // Live change payloads carry no metadata/action overlays; keep the snapshot values.
    resolvedNames: existing.resolvedNames,
    customFields: existing.customFields,
    actionState: existing.actionState,
    actionError: existing.actionError,
    missingFields: existing.missingFields,
  };
}

