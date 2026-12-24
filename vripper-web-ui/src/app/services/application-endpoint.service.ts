import { HttpClient } from '@angular/common/http';
import { Inject, Injectable, signal, WritableSignal } from '@angular/core';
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
import { QueueState } from '../domain/queue-state.model';
import { ServerInfo } from '../domain/server-info.model';
import { Settings } from '../domain/settings.model';
import { Task } from '../domain/task.model';
import { Thread } from '../domain/thread.model';

const asArray = <T>(value: unknown): T[] =>
  Array.isArray(value) ? (value as T[]) : value == null ? [] : [value as T];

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
  readonly queueState = signal<QueueState>(new QueueState(0, 0));
  readonly downloadSpeed = signal<DownloadSpeed>(new DownloadSpeed(0));
  readonly vgUsername = signal('');
  readonly errorCount = signal<ErrorCount>(new ErrorCount(0));
  readonly settings = signal<Settings | null>(null);
  readonly posts = signal<Post[]>([]);
  readonly threads = signal<Thread[]>([]);
  readonly subscriptions = signal<Thread[]>([]);
  readonly logs = signal<Log[]>([]);
  readonly tasks = signal<Task[]>([]);

  init() {
    this.connect();
    this.prepareTopics();
    this.loadSettings();
    this.loadTasks();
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
    this.rxStomp.connectionState$.subscribe((state) =>
      this.connectionState.set(state)
    );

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
      .watch('/topic/queue-state')
      .subscribe((e) => {
        const state = JSON.parse(e.body) as QueueState;
        // Progress-only updates omit the rank list; only structural changes (start,
        // stop, move, clear) carry it. While work is still remaining, keep the last
        // known ranks so queue positions do not disappear during downloads. When the
        // queue is drained (remaining === 0) the empty rank list is accepted so stale
        // positions are cleared.
        this.queueState.update((current) =>
          (!state.rank || state.rank.length === 0) &&
          state.remaining > 0
            ? new QueueState(state.running, state.remaining, current.rank)
            : state
        );
      });
    this.rxStomp
      .watch('/topic/loading')
      .subscribe((e) => this.tasksRunning.set(e.body === 'true'));
    this.rxStomp
      .watch('/topic/settings/update')
      .subscribe((e) => this.settings.set(JSON.parse(e.body)));

    this.rxStomp
      .watch('/topic/posts/new')
      .subscribe((e) => this.upsertPosts(asArray(JSON.parse(e.body))));
    this.rxStomp
      .watch('/topic/posts/updated')
      .subscribe((e) => this.upsertPosts(asArray(JSON.parse(e.body)), true));
    this.rxStomp
      .watch('/topic/posts/deleted')
      .subscribe((e) => {
        const ids = new Set<number>(asArray<number>(JSON.parse(e.body)));
        this.posts.update((posts) => posts.filter((post) => !ids.has(post.id)));
      });

    this.rxStomp
      .watch('/topic/threads')
      .subscribe((e) => this.upsertThreads(this.threads, asArray(JSON.parse(e.body))));
    this.rxStomp
      .watch('/topic/threads/deleted')
      .subscribe((e) => {
        const threadId = parseInt(e.body, 10);
        this.threads.update((threads) =>
          threads.filter((thread) => thread.threadId !== threadId)
        );
      });
    this.rxStomp
      .watch('/topic/threads/deletedAll')
      .subscribe(() => this.threads.set([]));

    this.rxStomp
      .watch('/topic/subscriptions')
      .subscribe((e) =>
        this.upsertThreads(this.subscriptions, asArray(JSON.parse(e.body)))
      );
    this.rxStomp
      .watch('/topic/subscriptions/deleted')
      .subscribe((e) => {
        const threadId = parseInt(e.body, 10);
        this.subscriptions.update((threads) =>
          threads.filter((thread) => thread.threadId !== threadId)
        );
      });
    this.rxStomp
      .watch('/topic/subscriptions/deletedAll')
      .subscribe(() => this.subscriptions.set([]));

    this.rxStomp.watch('/topic/logs/new').subscribe((e) => {
      const log: Log = JSON.parse(e.body);
      const max = this.settings()?.systemSettings.maxEventLog ?? -1;
      this.logs.update((logs) => {
        const next = [...logs, log];
        return max > 0 && next.length > max ? next.slice(next.length - max) : next;
      });
    });

    this.rxStomp
      .watch('/topic/tasks')
      .subscribe((e) => this.upsertTasks(asArray(JSON.parse(e.body))));
    this.rxStomp.watch('/topic/tasks/deleted').subscribe((e) => {
      const id = parseInt(e.body, 10);
      this.tasks.update((tasks) => tasks.filter((task) => task.id !== id));
    });
    this.rxStomp
      .watch('/topic/tasks/cleared')
      .subscribe(() => this.tasks.set([]));
  }

  private upsertPosts(updated: Post[], mergeExisting = false) {
    this.posts.update((posts) => {
      const byId = new Map(posts.map((post) => [post.id, post]));
      updated.forEach((post) => {
        const existing = byId.get(post.id);
        byId.set(post.id, existing && mergeExisting ? this.mergePost(existing, post) : post);
      });
      return [...byId.values()];
    });
  }

  private mergePost(existing: Post, updated: Post): Post {
    return {
      ...existing,
      ...updated,
      resolvedNames: existing.resolvedNames,
      customFields: existing.customFields,
      actionState: existing.actionState,
      actionError: existing.actionError,
      missingFields: existing.missingFields,
    };
  }

  private upsertThreads(target: WritableSignal<Thread[]>, updated: Thread[]) {
    target.update((threads) => {
      const byId = new Map(threads.map((thread) => [thread.id, thread]));
      updated.forEach((thread) => byId.set(thread.id, thread));
      return [...byId.values()];
    });
  }

  private upsertTasks(updated: Task[]) {
    this.tasks.update((tasks) => {
      const byId = new Map(tasks.map((task) => [task.id, task]));
      updated.forEach((task) => byId.set(task.id, task));
      return [...byId.values()];
    });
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

  loadTasks() {
    this.httpClient
      .get<Task[]>(this.baseUrl + '/api/tasks')
      .subscribe((tasks) => this.tasks.set(tasks));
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
