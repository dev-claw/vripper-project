import { describe, expect, it } from 'vitest';
import { Post } from '../domain/post.model';
import {
  applyPostChange,
  applyPostSnapshot,
  createPostStateModel,
  isPostRevisionGap,
  PostStateModel,
} from './post-state-reducer';

function post(
  id: number,
  revision: number,
  overrides: Partial<Post> = {}
): Post {
  return {
    id,
    postId: id,
    threadId: 100,
    postTitle: `Post ${id}`,
    threadTitle: 'Thread',
    forum: 'Forum',
    prefixId: '',
    url: `https://example.com/${id}`,
    token: 'token',
    total: 1,
    hosts: [],
    downloadDirectory: '/tmp',
    addedOn: '2026-01-01T00:00:00',
    folderName: `post-${id}`,
    status: 'PENDING',
    done: 0,
    size: -1,
    downloaded: 0,
    resolvedNames: [],
    customFields: [],
    actionState: 'NONE',
    actionError: '',
    missingFields: [],
    author: 'Author',
    userId: -1,
    postDate: '',
    edited: '',
    downloadFolder: `/tmp/post-${id}`,
    revision,
    ...overrides,
  };
}

function postById(model: PostStateModel, id: number): Post | undefined {
  return model.posts.find((candidate) => candidate.id === id);
}

describe('post state reducer', () => {
  it('reduces snapshots, same-revision live batches, tombstones and gaps', () => {
    let model = applyPostSnapshot(
      createPostStateModel(),
      2,
      [post(1, 1), post(2, 2)]
    );
    expect(model.posts.map((p) => p.id)).toEqual([1, 2]);

    expect(isPostRevisionGap(model, { revision: 3, postEntityId: 1 })).toBe(
      false
    );
    expect(isPostRevisionGap(model, { revision: 4, postEntityId: 1 })).toBe(
      true
    );

    // Changes at or below the snapshot watermark are stale.
    model = applyPostChange(model, {
      revision: 2,
      postEntityId: 1,
      post: post(1, 2, { postTitle: 'stale' }),
    });
    expect(postById(model, 1)?.postTitle).toBe('Post 1');

    // One writer transaction emits multiple changes sharing a revision.
    model = applyPostChange(model, {
      revision: 3,
      postEntityId: 1,
      post: post(1, 3, { postTitle: 'live' }),
    });
    model = applyPostChange(model, {
      revision: 3,
      postEntityId: 2,
      post: post(2, 3, { postTitle: 'live 2' }),
    });
    expect(postById(model, 1)?.postTitle).toBe('live');
    expect(postById(model, 2)?.postTitle).toBe('live 2');

    model = applyPostChange(model, {
      revision: 4,
      postEntityId: 2,
      deleted: true,
    });
    expect(postById(model, 2)).toBeUndefined();

    // A late upsert older than the tombstone must not resurrect the post.
    model = applyPostChange(model, {
      revision: 3,
      postEntityId: 2,
      post: post(2, 3, { postTitle: 'resurrected' }),
    });
    expect(postById(model, 2)).toBeUndefined();

    model = applyPostChange(model, {
      revision: 5,
      postEntityId: 2,
      post: post(2, 5, { postTitle: 'recreated' }),
    });
    expect(postById(model, 2)?.postTitle).toBe('recreated');
    expect(isPostRevisionGap(model, { revision: 6, postEntityId: 1 })).toBe(
      false
    );
    expect(isPostRevisionGap(model, { revision: 7, postEntityId: 1 })).toBe(
      true
    );
  });

  it('snapshot resync preserves newer local rows and never regresses', () => {
    let model = applyPostSnapshot(
      createPostStateModel(),
      5,
      [post(1, 5), post(2, 3), post(3, 1)]
    );
    model = applyPostChange(model, {
      revision: 7,
      postEntityId: 2,
      post: post(2, 7, { postTitle: 'newer local' }),
    });
    model = applyPostChange(model, {
      revision: 8,
      postEntityId: 3,
      deleted: true,
    });

    model = applyPostSnapshot(model, 6, [
      post(1, 5, { postTitle: 'snapshot title' }),
      post(2, 3, { postTitle: 'old snapshot' }),
      post(3, 4),
      post(4, 2),
    ]);
    expect(postById(model, 1)?.postTitle).toBe('snapshot title');
    expect(postById(model, 2)?.postTitle).toBe('newer local');
    expect(postById(model, 3)).toBeUndefined();
    expect(postById(model, 4)?.postTitle).toBe('Post 4');

    model = applyPostSnapshot(model, 8, [
      post(1, 8, { postTitle: 'resynced' }),
      post(2, 5, { postTitle: 'older snapshot' }),
    ]);
    expect(postById(model, 1)?.postTitle).toBe('resynced');
    expect(postById(model, 2)?.postTitle).toBe('newer local');
    expect(postById(model, 4)).toBeUndefined();
    expect(model.revision).toBe(8);

    // A stale snapshot with a lower watermark changes nothing.
    model = applyPostSnapshot(model, 2, [
      post(1, 1, { postTitle: 'very old' }),
    ]);
    expect(postById(model, 1)?.postTitle).toBe('resynced');
    expect(model.revision).toBe(8);
  });

  it('rejects a snapshot post with an older per-post revision', () => {
    const model = applyPostSnapshot(
      createPostStateModel(),
      5,
      [post(1, 5, { postTitle: 'local' })]
    );

    const next = applyPostSnapshot(model, 9, [
      post(1, 4, { postTitle: 'regressed' }),
    ]);

    expect(postById(next, 1)?.postTitle).toBe('local');
  });

  it('preserves metadata and action fields on live upserts', () => {
    let model = applyPostSnapshot(createPostStateModel(), 1, [
      post(1, 1, {
        resolvedNames: ['Name'],
        customFields: [{ name: 'field', value: 'value' }],
        actionState: 'RUNNING',
        actionError: 'problem',
        missingFields: ['field'],
      }),
    ]);

    model = applyPostChange(model, {
      revision: 2,
      postEntityId: 1,
      post: post(1, 2, {
        status: 'DOWNLOADING',
        done: 1,
        resolvedNames: [],
        customFields: [],
        actionState: 'NONE',
        actionError: '',
        missingFields: [],
      }),
    });

    const updated = postById(model, 1)!;
    expect(updated.status).toBe('DOWNLOADING');
    expect(updated.done).toBe(1);
    expect(updated.revision).toBe(2);
    expect(updated.resolvedNames).toEqual(['Name']);
    expect(updated.customFields).toEqual([
      { name: 'field', value: 'value' },
    ]);
    expect(updated.actionState).toBe('RUNNING');
    expect(updated.actionError).toBe('problem');
    expect(updated.missingFields).toEqual(['field']);
  });
});
