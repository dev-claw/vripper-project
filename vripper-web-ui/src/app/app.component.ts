import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  signal,
} from '@angular/core';
import { MatBadgeModule } from '@angular/material/badge';
import {
  MatDialog,
  MatDialogModule,
  MatDialogRef,
} from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatTabsModule } from '@angular/material/tabs';
import { RxStompState } from '@stomp/rx-stomp';
import { EMPTY, mergeMap } from 'rxjs';
import { AboutComponent } from './about/about.component';
import {
  ConfirmComponent,
  ConfirmDialogData,
} from './confirm/confirm.component';
import { Post } from './domain/post.model';
import { Settings } from './domain/settings.model';
import { DownloadTableComponent } from './download-table/download-table.component';
import { LogTableComponent } from './log-table/log-table.component';
import {
  RenameDialogComponent,
  RenameDialogData,
  RenameDialogResult,
} from './rename-dialog/rename-dialog.component';
import { ApplicationEndpointService } from './services/application-endpoint.service';
import { SettingsComponent } from './settings/settings.component';
import { StatusBarComponent } from './status-bar/status-bar.component';
import { SubscriptionTableComponent } from './subscription-table/subscription-table.component';
import { TasksComponent } from './tasks/tasks.component';
import { ThreadTableComponent } from './thread-table/thread-table.component';
import { ToolbarComponent } from './toolbar/toolbar.component';

@Component({
  selector: 'app-root',
  imports: [
    MatTabsModule,
    MatIconModule,
    MatBadgeModule,
    DownloadTableComponent,
    ThreadTableComponent,
    SubscriptionTableComponent,
    LogTableComponent,
    TasksComponent,
    ToolbarComponent,
    MatDialogModule,
    StatusBarComponent,
  ],
  templateUrl: './app.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: true,
})
export class AppComponent {
  private readonly endpoint = inject(ApplicationEndpointService);
  private readonly dialog = inject(MatDialog);

  readonly selectedPosts = signal<Post[]>([]);
  readonly selectedPost = signal<Post | null>(null);
  readonly tabIndex = signal(0);

  readonly noPostSelected = computed(() => this.selectedPosts().length === 0);
  readonly loading = computed(
    () => this.endpoint.connectionState() !== RxStompState.OPEN
  );
  readonly downloadCount = computed(() => this.endpoint.posts().length);
  readonly threadCount = computed(() => this.endpoint.threads().length);
  readonly subscriptionCount = computed(
    () => this.endpoint.subscriptions().length
  );
  readonly logCount = computed(() => this.endpoint.logs().length);
  readonly taskCount = computed(() => this.endpoint.tasks().length);

  onTabChange = (index: number) => this.tabIndex.set(index);

  onPostsSelectionChange = (selectedPosts: Post[]) =>
    this.selectedPosts.set(selectedPosts);

  onPostSelectionChange = (selectedPost: Post | null) =>
    this.selectedPost.set(selectedPost);

  onStartSelected = () => {
    if (this.selectedPosts().length > 0) {
      this.endpoint.startPosts(this.selectedPosts()).subscribe();
    }
  };

  onStopSelected = () => {
    if (this.selectedPosts().length > 0) {
      this.endpoint.stopPosts(this.selectedPosts()).subscribe();
    }
  };

  onStartDownload = () => this.endpoint.startDownload().subscribe();

  onStopDownload = () => this.endpoint.stopDownload().subscribe();

  onLinks = (links: string) => this.endpoint.links(links).subscribe();

  onDragOver = (event: DragEvent) => {
    if (event.dataTransfer?.types.includes('text/plain')) {
      event.preventDefault();
    }
  };

  onDrop = (event: DragEvent) => {
    event.preventDefault();
    const links = event.dataTransfer?.getData('text');
    if (links?.trim()) {
      this.onLinks(links.trim());
    }
  };

  onSettings = () => {
    this.endpoint
      .fetchSettings()
      .subscribe((settings) =>
        this.dialog.open<SettingsComponent, Settings>(SettingsComponent, {
          data: settings,
          maxWidth: '100vw',
          maxHeight: '100vh',
          width: '80vw',
          height: '80vh',
        })
      );
  };

  onAbout = () => {
    this.dialog.open(AboutComponent, {
      maxWidth: '100vw',
      maxHeight: '100vh',
    });
  };

  onDeleteSelected = () => {
    const posts = this.selectedPosts();
    const confirmDialog: MatDialogRef<ConfirmComponent, ConfirmDialogData> =
      this.dialog.open<ConfirmComponent, ConfirmDialogData>(ConfirmComponent, {
        data: {
          message: `Confirm removal of ${posts.length} post${
            posts.length > 1 ? 's' : ''
          }`,
          optionLabel: 'Also delete the downloaded images from disk',
          confirmCallback: (deleteImages) =>
            this.endpoint
              .deletePosts(posts, deleteImages)
              .subscribe(() => confirmDialog.close()),
        },
      });
  };

  onRenameSelected = () => {
    const post = this.selectedPost();
    if (post?.postId == null || post?.folderName == null) {
      return;
    }
    const dialog: MatDialogRef<RenameDialogComponent, RenameDialogResult> =
      this.dialog.open<
        RenameDialogComponent,
        RenameDialogData,
        RenameDialogResult
      >(RenameDialogComponent, {
        data: {
          postId: post.id,
          name: post.folderName,
        },
      });
    dialog
      .afterClosed()
      .pipe(
        mergeMap((result) =>
          result ? this.endpoint.renamePost(result) : EMPTY
        )
      )
      .subscribe();
  };

  onClearDownloads = () => {
    const confirmDialog: MatDialogRef<ConfirmComponent, ConfirmDialogData> =
      this.dialog.open<ConfirmComponent, ConfirmDialogData>(ConfirmComponent, {
        data: {
          message: 'Confirm removal of finished posts',
          optionLabel: 'Also delete the downloaded images from disk',
          confirmCallback: (deleteImages) =>
            this.endpoint
              .clearDownloads(deleteImages)
              .subscribe(() => confirmDialog.close()),
        },
      });
  };

  onClearLogs = () => {
    const confirmDialog: MatDialogRef<ConfirmComponent, ConfirmDialogData> =
      this.dialog.open<ConfirmComponent, ConfirmDialogData>(ConfirmComponent, {
        data: {
          message: 'Confirm removal of logs',
          confirmCallback: () => {
            this.endpoint.logs.set([]);
            confirmDialog.close();
          },
        },
      });
  };

  onRefreshSubscriptions = () =>
    this.endpoint.refreshSubscriptions().subscribe();

  onClearSubscriptions = () => {
    const confirmDialog: MatDialogRef<ConfirmComponent, ConfirmDialogData> =
      this.dialog.open<ConfirmComponent, ConfirmDialogData>(ConfirmComponent, {
        data: {
          message: 'Confirm clearing all subscriptions?',
          confirmCallback: () =>
            this.endpoint.clearSubscriptions().subscribe(() => {
              this.endpoint.subscriptions.set([]);
              confirmDialog.close();
            }),
        },
      });
  };

  onClearThreads = () => {
    const confirmDialog: MatDialogRef<ConfirmComponent, ConfirmDialogData> =
      this.dialog.open<ConfirmComponent, ConfirmDialogData>(ConfirmComponent, {
        data: {
          message: 'Confirm clearing the Thread Library?',
          confirmCallback: () =>
            this.endpoint.clearThreads().subscribe(() => {
              this.endpoint.threads.set([]);
              confirmDialog.close();
            }),
        },
      });
  };
}
