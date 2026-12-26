import { HttpClient } from '@angular/common/http';
import { Inject, Injectable, signal } from '@angular/core';
import { RxStomp, RxStompConfig, RxStompState } from '@stomp/rx-stomp';
import { Observable } from 'rxjs';
import { map, share } from 'rxjs/operators';
import { BASE_URL, WS_BASE_URL } from '../base-url.token';
import { DownloadSpeed } from '../domain/download.speed';
import { ErrorCount } from '../domain/error.count';
import { Image } from '../domain/image.model';
import { Log } from '../domain/log.model';
import { PostItem } from '../domain/post-item.model';
import { CustomField, Post } from '../domain/post.model';
import { QueueProgress, QueueRanks } from '../domain/queue-state.model';
import { ServerInfo } from '../domain/server-info.model';
import { Settings } from '../domain/settings.model';
import { Task } from '../domain/task.model';
import { Thread } from '../domain/thread.model';
import {
  applyPostChange,
  applyPostSnapshot,
  createPostStateModel,
  isPostRevisionGap,
  PostChangeMessage,
  PostMessage,
  PostStateModel,
} from './post-state-reducer';
import {
  applyStateChange,
  applyStateSnapshot,
  createStateModel,
  isStateRevisionGap,
  isStateSnapshotMessage,
  StateChangeMessage,
  StateModel,
  StateStreamMessage,
} from './state-reducer';

const asArray = <T>(value: unknown): T[] =>
  Array.isArray(value) ? (value as T[]) : value == null ? [] : [value as T];

interface StateTracker<T> {
  model: StateModel<T>;
  resyncInFlight: boolean;
  pending: StateChangeMessage<T>[];
  keyOf: (item: T) => number;
  resyncPath: string;
  publish: (items: T[]) => void;
  epoch: number;
}

@Injectable({
  providedIn: 'root',
})
export class ApplicationEndpointService {
  constructor(
    @Inject(WS_BASE_URL) private wsBaseUrl: string,
    @Inject(BASE_URL) private baseUrl: string,
    private httpClient: HttpClient
  ) {
    this.init();
  }

  private rxStomp!: RxStomp;

  readonly connectionState = signal(RxStompState.CLOSED);
  readonly tasksRunning = signal(false);
  readonly queueProgress = signal<QueueProgress>({ running: 0, remaining: 0 });
  readonly queueRanks = signal<number[]>([]);
  readonly downloadSpeed = signal<DownloadSpeed>(new DownloadSpeed(0));
  readonly vgUsername = signal('');
  readonly errorCount = signal<ErrorCount>(new ErrorCount(0));
  readonly settings = signal<Settings | null>(null);
  readonly posts = signal<Post[]>([]);
  private postStateModel: PostStateModel = createPostStateModel();
  private postResyncInFlight = false;
  private pendingPostChanges: PostChangeMessage[] = [];
  readonly threads = signal<Thread[]>([]);
  readonly subscriptions = signal<Thread[]>([]);
  readonly logs = signal<Log[]>([]);
  readonly tasks = signal<Task[]>([]);

  private readonly threadState = this.createStateTracker<Thread>(
    (thread) => thread.threadId,
    '/api/thread/state',
    (items) => this.threads.set(items)
  );
  private readonly subscriptionState = this.createStateTracker<Thread>(
    (subscription) => subscription.threadId,
    '/api/subscription/state',
    (items) => this.subscriptions.set(items)
  );
  private readonly taskState = this.createStateTracker<Task>(
    (task) => task.id,
    '/api/task/state',
    (items) => this.tasks.set(items)
  );

  init() {
    this.connect();
    this.prepareTopics();
    this.loadSettings();
  }

  destroy() {
    this.rxStomp.deactivate();
  }

  private connect() {
    const stompConfig: RxStompConfig = {
      brokerURL: this.wsBaseUrl + '/ws',
      reconnectDelay: 200,
    };
    this.rxStomp = new RxStomp();
    this.rxStomp.configure(stompConfig);
    this.rxStomp.activate();
  }

  private prepareTopics() {
    this.rxStomp.connectionState$.subscribe((state) => {
      this.connectionState.set(state);
      if (state === RxStompState.OPEN) {
        this.resetStateTrackers();
      }
    });

    this.rxStomp
      .watch('/topic/download-speed')
      .subscribe((e) => this.downloadSpeed.set(JSON.parse(e.body)));
    this.rxStomp
      .watch('/topic/vg-username')
      .subscribe((e) => this.vgUsername.set(e.body));
    this.rxStomp
      .watch('/topic/error-count')
      .subscribe((e) => this.errorCount.set(JSON.parse(e.body)));
    this.rxStomp
      .watch('/topic/queue-progress')
      .subscribe((e) =>
        this.queueProgress.set(JSON.parse(e.body) as QueueProgress)
      );
    this.rxStomp
      .watch('/topic/queue-ranks')
      .subscribe((e) => {
        const ranks = JSON.parse(e.body) as QueueRanks;
        this.queueRanks.set(ranks.postEntityIds ?? []);
      });
    this.rxStomp
      .watch('/topic/loading')
      .subscribe((e) => this.tasksRunning.set(e.body === 'true'));
    this.rxStomp
      .watch('/topic/settings/update')
      .subscribe((e) => this.settings.set(JSON.parse(e.body)));

    this.rxStomp.watch('/topic/posts').subscribe((e) => {
      const message = JSON.parse(e.body) as PostMessage;
      if ('posts' in message) {
        this.applyPostSnapshot(message.revision, asArray<Post>(message.posts));
      } else {
        this.handlePostChange(message);
      }
    });

    this.watchState('/topic/threads', this.threadState);
    this.watchState('/topic/subscriptions', this.subscriptionState);

    this.rxStomp.watch('/topic/logs/new').subscribe((e) => {
      const log: Log = JSON.parse(e.body);
      const max = this.settings()?.systemSettings.maxEventLog ?? -1;
      this.logs.update((logs) => {
        const next = [...logs, log];
        return max > 0 && next.length > max ? next.slice(next.length - max) : next;
      });
    });

    this.watchState('/topic/tasks', this.taskState);
  }

  private createStateTracker<T>(
    keyOf: (item: T) => number,
    resyncPath: string,
    publish: (items: T[]) => void
  ): StateTracker<T> {
    return {
      model: createStateModel<T>(),
      resyncInFlight: false,
      pending: [],
      keyOf,
      resyncPath,
      publish,
      epoch: 0,
    };
  }

  private resetStateTrackers() {
    this.resetStateTracker(this.threadState);
    this.resetStateTracker(this.subscriptionState);
    this.resetStateTracker(this.taskState);
  }

  private resetStateTracker<T>(tracker: StateTracker<T>) {
    tracker.epoch += 1;
    tracker.model = createStateModel<T>();
    tracker.resyncInFlight = false;
    tracker.pending = [];
  }

  private watchState<T>(topic: string, tracker: StateTracker<T>) {
    this.rxStomp.watch(topic).subscribe((e) => {
      const message = JSON.parse(e.body) as StateStreamMessage<T>;
      if (isStateSnapshotMessage(message)) {
        this.applyStateStreamSnapshot(
          tracker,
          message.revision ?? 0,
          asArray<T>(message.items)
        );
      } else {
        this.handleStateChange(tracker, message);
      }
    });
  }

  private applyStateStreamSnapshot<T>(
    tracker: StateTracker<T>,
    revision: number,
    items: readonly T[]
  ) {
    const next = applyStateSnapshot(tracker.model, revision, items);
    if (next === tracker.model) {
      return;
    }
    tracker.model = next;
    tracker.publish([...next.items]);
  }

  private handleStateChange<T>(
    tracker: StateTracker<T>,
    change: StateChangeMessage<T>
  ) {
    if (tracker.resyncInFlight) {
      tracker.pending.push(change);
      return;
    }
    if (change.revision <= tracker.model.lastSeenRevision) {
      return;
    }
    if (isStateRevisionGap(tracker.model, change)) {
      tracker.pending.push(change);
      this.resyncState(tracker);
      return;
    }
    tracker.model = applyStateChange(tracker.model, change, tracker.keyOf);
    tracker.publish([...tracker.model.items]);
  }

  private resyncState<T>(tracker: StateTracker<T>) {
    if (tracker.resyncInFlight) {
      return;
    }
    tracker.resyncInFlight = true;
    const epoch = tracker.epoch;
    this.httpClient
      .get<{ revision: number; items: T[] }>(
        this.baseUrl + tracker.resyncPath
      )
      .subscribe({
        next: (state) => {
          if (epoch !== tracker.epoch) {
            return;
          }
          this.applyStateStreamSnapshot(
            tracker,
            state.revision ?? 0,
            asArray<T>(state.items)
          );
          tracker.resyncInFlight = false;
          const pending = tracker.pending.splice(0);
          pending.forEach((change) => this.handleStateChange(tracker, change));
        },
        error: () => {
          if (epoch !== tracker.epoch) {
            return;
          }
          tracker.resyncInFlight = false;
          tracker.pending = [];
        },
      });
  }

  private publishPostState() {
    this.posts.set([...this.postStateModel.posts]);
  }

  private applyPostSnapshot(revision: number, snapshot: Post[]) {
    this.postStateModel = applyPostSnapshot(
      this.postStateModel,
      revision,
      snapshot
    );
    this.publishPostState();
  }

  private handlePostChange(change: PostChangeMessage) {
    if (this.postResyncInFlight) {
      this.pendingPostChanges.push(change);
      return;
    }
    if (isPostRevisionGap(this.postStateModel, change)) {
      this.pendingPostChanges.push(change);
      this.resyncPostState();
      return;
    }
    this.postStateModel = applyPostChange(this.postStateModel, change);
    this.publishPostState();
  }

  private resyncPostState() {
    if (this.postResyncInFlight) {
      return;
    }
    this.postResyncInFlight = true;
    this.httpClient
      .get<{ revision: number; posts: Post[] }>(
        this.baseUrl + '/api/post/state'
      )
      .subscribe({
        next: (state) => {
          this.applyPostSnapshot(
            state.revision ?? 0,
            asArray<Post>(state.posts)
          );
          this.postResyncInFlight = false;
          const pending = this.pendingPostChanges.splice(0);
          pending.forEach((change) => this.handlePostChange(change));
        },
        error: () => {
          // Keep the last coherent state; the next live revision gap retries.
          this.postResyncInFlight = false;
          this.pendingPostChanges = [];
        },
      });
  }


  queueRank(postId: number): number | null {
    const index = this.queueRanks().indexOf(postId);
    return index < 0 ? null : index + 1;
  }

  imageUrl(postId: number, imageId: number): string {
    return this.baseUrl + `/api/posts/${postId}/images/${imageId}`;
  }

  postPreviews$(postId: number): Observable<string[]> {
    return this.httpClient.get<string[]>(
      this.baseUrl + `/api/post/${postId}/previews`
    );
  }

  postImages$(postId: number): Observable<Image[]> {
    return this.rxStomp.watch('/topic/images/' + postId).pipe(
      map((e) => asArray<Image>(JSON.parse(e.body))),
      share()
    );
  }

  startPosts(posts: Post[]) {
    return this.httpClient.post<void>(
      this.baseUrl + '/api/post/restart',
      posts.map((e) => e.id)
    );
  }

  stopPosts(posts: Post[]) {
    return this.httpClient.post<void>(
      this.baseUrl + '/api/post/stop',
      posts.map((e) => e.id)
    );
  }

  getThreadPosts(threadId: number) {
    return this.httpClient.get<PostItem[]>(
      this.baseUrl + `/api/grab/${threadId}`
    );
  }

  startDownload() {
    return this.httpClient.post<void>(
      this.baseUrl + '/api/post/restart/all',
      {}
    );
  }

  stopDownload() {
    return this.httpClient.post<void>(this.baseUrl + '/api/post/stop/all', {});
  }

  links(links: string) {
    return this.httpClient.post<void>(this.baseUrl + '/api/post', { links });
  }

  fetchSettings() {
    return this.httpClient.get<Settings>(this.baseUrl + '/api/settings');
  }

  loadSettings() {
    this.fetchSettings().subscribe((settings) => this.settings.set(settings));
  }

  newSettings(settings: Settings) {
    return this.httpClient.post<Settings>(
      this.baseUrl + '/api/settings',
      settings
    );
  }

  proxies() {
    return this.httpClient.get<string[]>(this.baseUrl + '/api/settings/proxies');
  }

  serverInfo() {
    return this.httpClient.get<ServerInfo>(this.baseUrl + '/api/server-info');
  }

  download(items: PostItem[]) {
    return this.httpClient.post<void>(
      this.baseUrl + '/api/post/add',
      items.map((e) => ({ threadId: e.threadId, postId: e.postId }))
    );
  }

  deletePosts(posts: Post[], deleteImages = false) {
    return this.httpClient.post<void>(
      this.baseUrl + '/api/post/remove?deleteImages=' + deleteImages,
      posts.map((e) => e.id)
    );
  }

  deleteThreads(threads: Thread[]) {
    return this.httpClient.post<void>(
      this.baseUrl + '/api/grab/remove',
      threads.map((e) => e.threadId)
    );
  }

  clearDownloads(deleteImages = false) {
    return this.httpClient.post<void>(
      this.baseUrl + '/api/post/clear/all?deleteImages=' + deleteImages,
      {}
    );
  }

  clearThreads() {
    return this.httpClient.get<void>(this.baseUrl + '/api/grab/clear');
  }

  deleteSubscriptions(subscriptions: Thread[]) {
    return this.httpClient.post<void>(
      this.baseUrl + '/api/subscriptions/remove',
      subscriptions.map((e) => e.threadId)
    );
  }

  clearSubscriptions() {
    return this.httpClient.get<void>(this.baseUrl + '/api/subscriptions/clear');
  }

  refreshSubscriptions() {
    return this.httpClient.post<void>(
      this.baseUrl + '/api/grab/subscriptions',
      {}
    );
  }

  renamePost(data: { postId: number; name: string }) {
    return this.httpClient.post<void>(this.baseUrl + '/api/post/rename', data);
  }

  runPostAction(postId: number) {
    return this.httpClient.post<void>(this.baseUrl + '/api/post/action/run', {
      postId,
    });
  }

  retryPostAction(postId: number) {
    return this.httpClient.post<void>(this.baseUrl + '/api/post/action/retry', {
      postId,
    });
  }

  skipPostAction(postId: number) {
    return this.httpClient.post<void>(this.baseUrl + '/api/post/action/skip', {
      postId,
    });
  }

  updateCustomFields(postId: number, customFields: CustomField[]) {
    return this.httpClient.post<void>(
      this.baseUrl + '/api/post/custom-fields',
      { postId, customFields }
    );
  }

  clearTasks() {
    return this.httpClient.post<void>(this.baseUrl + '/api/tasks/clear', {});
  }

  dismissTask(taskId: number) {
    return this.httpClient.post<void>(this.baseUrl + '/api/tasks/dismiss', {
      taskId,
    });
  }
}
