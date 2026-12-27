import { BehaviorSubject, Subject } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('@angular/core', () => ({
  Injectable: () => (target: unknown) => target,
  Inject: () => () => undefined,
  InjectionToken: class {
    constructor(readonly description?: string) {}
  },
  signal: <T>(initial: T) => {
    let value = initial;
    const sig = (() => value) as (() => T) & { set: (next: T) => void };
    sig.set = (next: T) => {
      value = next;
    };
    return sig;
  },
}));

vi.mock('@stomp/rx-stomp', async () => {
  const { BehaviorSubject, Subject } = await import('rxjs');
  const state = new BehaviorSubject(3);
  const topics = new Map<string, Subject<unknown>>();

  class RxStompConfig {}

  class RxStomp {
    readonly connectionState$ = state;

    configure() {}
    activate() {}
    deactivate() {}

    watch(destination: string) {
      let topic = topics.get(destination);
      if (!topic) {
        topic = new Subject<unknown>();
        topics.set(destination, topic);
      }
      return topic.asObservable();
    }
  }

  return {
    RxStomp,
    RxStompConfig,
    RxStompState: { CONNECTING: 0, OPEN: 1, CLOSING: 2, CLOSED: 3 },
    __test: { state, topics },
  };
});

import { RxStompState } from '@stomp/rx-stomp';
import * as rxStompModule from '@stomp/rx-stomp';
import { ApplicationEndpointService } from './application-endpoint.service';

const stompTest = (
  rxStompModule as unknown as {
    __test: {
      state: BehaviorSubject<number>;
      topics: Map<string, Subject<unknown>>;
    };
  }
).__test;

function thread(threadId: number) {
  return { threadId, title: `T${threadId}`, link: `https://example/${threadId}` };
}

function send(topic: string, message: unknown) {
  stompTest.topics.get(topic)!.next({
    body: JSON.stringify(message),
  });
}

function createService() {
  const getRequests: Array<{ url: string; subject: Subject<unknown> }> = [];
  const httpClient = {
    get: (url: string) => {
      const subject = new Subject<unknown>();
      getRequests.push({ url, subject });
      return subject.asObservable();
    },
    post: () => new Subject<unknown>().asObservable(),
  };
  const service = new ApplicationEndpointService(
    '/ws',
    '',
    httpClient as never
  );
  return {
    service,
    lastRequest: (url: string) =>
      getRequests.filter((request) => request.url === url).at(-1)!,
  };
}

describe('ApplicationEndpointService state streams', () => {
  beforeEach(() => {
    stompTest.state.next(RxStompState.CLOSED);
    stompTest.topics.clear();
  });

  it('ignores stale snapshots and older resync responses while a newer snapshot is current', () => {
    const { service, lastRequest } = createService();
    stompTest.state.next(RxStompState.OPEN);

    send('/topic/threads', { revision: 0, items: [thread(1)] });
    expect(service.threads().map((item) => item.threadId)).toEqual([1]);

    send('/topic/threads', {
      revision: 1,
      id: 2,
      type: 'UPSERT',
      item: thread(2),
    });
    send('/topic/threads', { revision: 0, items: [] });
    expect(service.threads().map((item) => item.threadId)).toEqual([1, 2]);

    send('/topic/threads', {
      revision: 4,
      id: 4,
      type: 'UPSERT',
      item: thread(4),
    });
    const resync = lastRequest('/api/thread/state');

    send('/topic/threads', { revision: 5, items: [thread(9)] });
    expect(service.threads().map((item) => item.threadId)).toEqual([9]);

    resync.subject.next({ revision: 4, items: [thread(4)] });
    expect(service.threads().map((item) => item.threadId)).toEqual([9]);
  });

  it('resets trackers on reconnect and ignores resync responses from the old connection', () => {
    const { service, lastRequest } = createService();
    stompTest.state.next(RxStompState.OPEN);

    send('/topic/threads', { revision: 10, items: [thread(1)] });
    send('/topic/threads', {
      revision: 12,
      id: 2,
      type: 'UPSERT',
      item: thread(2),
    });
    const oldResync = lastRequest('/api/thread/state');

    stompTest.state.next(RxStompState.CLOSED);
    stompTest.state.next(RxStompState.OPEN);
    send('/topic/threads', { revision: 0, items: [thread(9)] });
    expect(service.threads().map((item) => item.threadId)).toEqual([9]);

    oldResync.subject.next({ revision: 12, items: [thread(2)] });
    expect(service.threads().map((item) => item.threadId)).toEqual([9]);
  });
});
